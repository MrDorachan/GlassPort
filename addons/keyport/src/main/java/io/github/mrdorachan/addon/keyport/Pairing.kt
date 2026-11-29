package io.github.mrdorachan.addon.keyport

import android.os.SystemClock
import io.github.mrdorachan.evenhubbackend.addon.sdk.AddonSettings
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * 接続したアプリ（ペアリングで許したアプリ）。キーそのものは持たず、SHA-256 だけを持つ。
 * [apis] は使ってよい登録 API の呼び出し名（許可はアプリ × 登録 API ごと）。
 * [lastUsed] は 0 なら、まだ使っていない。
 */
data class PairedApp(
    val id: String,
    val name: String,
    val keyHash: String,
    val created: Long,
    val lastUsed: Long = 0,
    val apis: List<String> = emptyList(),
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("keyHash", keyHash).put("created", created).put("lastUsed", lastUsed)
        .put("apis", JSONArray(apis))

    companion object {
        fun fromJson(j: JSONObject) = PairedApp(
            id = j.getString("id"),
            name = j.optString("name"),
            keyHash = j.optString("keyHash"),
            created = j.optLong("created"),
            lastUsed = j.optLong("lastUsed"),
            // 許可の項目の無い前の形のアプリは、どの登録 API も使えない（もう一度ペアリングしてもらう）
            apis = j.optJSONArray("apis")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList(),
        )
    }
}

/** 接続したアプリの保存場所。本体の秘密の保存場所（暗号化）のキー `apps` に、1 つの JSON で置く */
class AppStore(private val secrets: AddonSettings) {
    @Volatile private var cached: List<PairedApp>? = null

    @Synchronized
    fun all(): List<PairedApp> {
        cached?.let { return it }
        val list = try {
            val arr = JSONArray(secrets.getString(KEY) ?: "[]")
            (0 until arr.length()).map { PairedApp.fromJson(arr.getJSONObject(it)) }
        } catch (_: Exception) {
            emptyList()
        }
        cached = list
        return list
    }

    fun get(id: String): PairedApp? = all().firstOrNull { it.id == id }

    /** 渡されたキーに合うアプリ。合わなければ null */
    fun findByKey(key: String?): PairedApp? {
        if (key.isNullOrEmpty()) return null
        val h = Pairing.hash(key).toByteArray()
        return all().firstOrNull { MessageDigest.isEqual(it.keyHash.toByteArray(), h) }
    }

    /**
     * 足す。同じ表示名のアプリがあれば、前の許可に [app] の許可を足して置き換える（前のキーは使えなくなる）。
     * 保存したアプリ（足したあとの許可つき）を返す
     */
    @Synchronized
    fun add(app: PairedApp): PairedApp {
        val before = all().firstOrNull { it.name.equals(app.name, ignoreCase = true) }
        val merged = app.copy(apis = ((before?.apis ?: emptyList()) + app.apis).distinct())
        save(all().filter { !it.name.equals(app.name, ignoreCase = true) } + merged)
        return merged
    }

    @Synchronized
    fun remove(id: String) = save(all().filter { it.id != id })

    /** 1 つのアプリから、1 つの登録 API の許可を外す */
    @Synchronized
    fun revoke(appId: String, api: String) = save(all().map { if (it.id == appId) it.copy(apis = it.apis - api) else it })

    /** 登録 API の呼び出し名を変えた・消したときに、許可を合わせる（[to] が null なら外す） */
    @Synchronized
    fun renameApi(from: String, to: String?) {
        if (all().none { from in it.apis }) return
        save(all().map { a -> a.copy(apis = a.apis.mapNotNull { if (it == from) to else it }.distinct()) })
    }

    /** 最後に使った時刻を書く（日が変わったときだけ保存する。書き込みのたびに保存し直さないため） */
    @Synchronized
    fun touch(id: String, now: Long) {
        val a = get(id) ?: return
        if (a.lastUsed / DAY == now / DAY && a.lastUsed != 0L) return
        save(all().map { if (it.id == id) it.copy(lastUsed = now) else it })
    }

    private fun save(list: List<PairedApp>) {
        secrets.putString(KEY, JSONArray(list.sortedBy { it.created }.map { it.toJson() }).toString())
        cached = list.sortedBy { it.created }
    }

    private companion object {
        const val KEY = "apps"
        const val DAY = 86_400_000L
    }
}

/**
 * ペアリング（アプリにキーを 1 回だけ渡し、使う登録 API を許可する）。求めは保存せず、メモリーにだけ置く。
 *
 *   start(表示名, 呼び出し名の一覧) -> 6 桁の番号と受け取り用の札（ticket）。スマホの画面に確認待ちを 1 件出す
 *   poll(ticket)  -> pending / approved（キーを 1 回だけと、使ってよい登録 API。受け取ったときに保存する）/ denied / expired
 *
 * - 期限は起動からの経過時間（elapsedRealtime）で測る（壁時計は起動のあとの合わせ直しで飛ぶことがあるため）。
 * - 求めは [TTL_MS]（2 分）で切れる。許可したあとは、そこから [PICKUP_MS] のあいだに受け取らなければ切れる
 *   （受け取られなかったキーは保存しない）。
 * - 同時に出せる確認待ちは [MAX_PENDING] 件まで。断った表示名は [DENY_BLOCK_MS]（1 分）受け付けない。
 */
class Pairing(private val apps: AppStore, private val clock: () -> Long = SystemClock::elapsedRealtime) {

    class Ticket(val ticket: String, val code: String, val app: String, val apis: List<String>, val created: Long) {
        var state = PENDING
        var key: String? = null
        var decidedAt = 0L
    }

    sealed class Started {
        class Ok(val code: String, val ticket: String) : Started()
        class Refused(val status: Int, val error: String) : Started()
    }

    private val tickets = LinkedHashMap<String, Ticket>()
    private val denied = HashMap<String, Long>()

    @Synchronized
    fun start(app: String, apis: List<String>): Started {
        val name = app.trim()
        if (name.isEmpty() || name.length > MAX_NAME || name.any { it.isISOControl() }) return Started.Refused(400, "bad app name")
        if (apis.isEmpty() || apis.size > MAX_APIS) return Started.Refused(400, "apis required")
        purge()
        val now = clock()
        denied[name.lowercase()]?.let { if (now - it < DENY_BLOCK_MS) return Started.Refused(429, "denied recently") }
        if (tickets.values.count { it.state == PENDING } >= MAX_PENDING) return Started.Refused(429, "too many pending")
        val t = Ticket(random(32), "%06d".format(rng.nextInt(1_000_000)), name, apis.distinct(), now)
        tickets[t.ticket] = t
        return Started.Ok(t.code, t.ticket)
    }

    @Synchronized
    fun poll(ticket: String): JSONObject {
        purge()
        val t = tickets[ticket] ?: return state(EXPIRED)
        return when (t.state) {
            APPROVED -> {
                val key = t.key ?: return state(EXPIRED)
                // 受け取ったときに保存する。札はここで消すので、2 回目からは expired
                val saved = apps.add(PairedApp(random(8), t.app, hash(key), System.currentTimeMillis(), apis = t.apis))
                tickets.remove(ticket)
                state(APPROVED).put("key", key).put("apis", JSONArray(saved.apis))
            }
            else -> state(t.state)
        }
    }

    /** スマホの画面の［許可する］［拒否］ */
    @Synchronized
    fun answer(ticket: String, allow: Boolean) {
        purge()
        val t = tickets[ticket] ?: return
        if (t.state != PENDING) return
        t.decidedAt = clock()
        if (allow) {
            t.state = APPROVED
            t.key = random(32)
        } else {
            t.state = DENIED
            denied[t.app.lowercase()] = t.decidedAt
        }
    }

    /** 確認待ち（古い順） */
    @Synchronized
    fun pending(): List<Ticket> {
        purge()
        return tickets.values.filter { it.state == PENDING }.sortedBy { it.created }
    }

    private fun purge() {
        val now = clock()
        tickets.values.removeIf {
            when (it.state) {
                PENDING -> now - it.created >= TTL_MS
                APPROVED -> now - it.decidedAt >= PICKUP_MS
                else -> now - it.decidedAt >= TTL_MS
            }
        }
        denied.values.removeIf { now - it >= DENY_BLOCK_MS }
    }

    private fun state(s: String) = JSONObject().put("state", s)

    companion object {
        const val TTL_MS = 120_000L
        const val PICKUP_MS = 60_000L
        const val DENY_BLOCK_MS = 60_000L
        const val MAX_PENDING = 3
        const val MAX_NAME = 40
        const val MAX_APIS = 20
        const val PENDING = "pending"
        const val APPROVED = "approved"
        const val DENIED = "denied"
        const val EXPIRED = "expired"

        private val rng = SecureRandom()

        fun random(bytes: Int): String =
            Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(bytes).also { rng.nextBytes(it) })

        fun hash(key: String): String =
            MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }
}
