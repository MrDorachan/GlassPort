package io.github.mrdorachan.addon.keyport

import io.github.mrdorachan.evenhubbackend.addon.sdk.AddonSettings
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64

/** 認証の種類（なし・API キー・Bearer トークン・Basic 認証） */
enum class AuthType(val key: String) {
    NONE("none"),
    API_KEY("apikey"),
    BEARER("bearer"),
    BASIC("basic");

    companion object {
        fun of(key: String?) = entries.firstOrNull { it.key == key } ?: NONE
    }
}

/**
 * 付けるヘッダー（鍵ではない決まった値。例 `Notion-Version: 2026-03-11`）。KeyPort が毎回相手に付ける。
 * 値は秘密ではないので画面に出してよい。
 */
data class FixedHeader(val name: String, val value: String) {
    fun toJson(): JSONObject = JSONObject().put("name", name).put("value", value)

    companion object {
        const val MAX = 8
        const val MAX_VALUE = 512

        /** 付けるヘッダーに使えない名前（認証・通信の下回りが決めるもの） */
        val RESERVED = setOf("authorization", "host", "content-length", "connection", "transfer-encoding", "cookie", "proxy-authorization")

        fun list(a: JSONArray?): List<FixedHeader> =
            a?.let { arr -> (0 until arr.length()).map { arr.getJSONObject(it) } }
                ?.map { FixedHeader(it.optString("name").trim(), it.optString("value")) }
                ?.filter { it.name.isNotEmpty() } ?: emptyList()

        /** 付けるヘッダーの確認。問題があれば理由（headerName・headerValue・headerReserved）、無ければ null */
        fun check(list: List<FixedHeader>, keys: List<ApiKey>): String? {
            if (list.size > MAX) return "headers"
            val keyNames = keys.filter { it.where == ApiKey.HEADER }.map { it.name.lowercase() }.toSet()
            for (h in list) {
                if (!ApiKey.NAME_RULE.matches(h.name)) return "headerName"
                if (h.value.length > MAX_VALUE || h.value.any { it.isISOControl() }) return "headerValue"
                if (h.name.lowercase() in RESERVED || h.name.lowercase() in keyNames) return "headerReserved"
            }
            return null
        }
    }
}

/**
 * アプリから渡してよいヘッダーの名前（登録 API ごと）。`X-GitHub-*` のように、終わりの `*` で頭が同じ名前をまとめて書ける。
 * 一覧にある名前だけ、プラグインアプリが送ったヘッダーを相手に渡す。
 */
object PassHeaders {
    const val MAX = 16

    /** 前の決め打ち（Accept・Content-Type・X-GitHub- で始まるもの）。この項目の無い前の登録 API に使う */
    val LEGACY = listOf("Accept", "Content-Type", "X-GitHub-*")

    /** 渡せない名前（認証・通信の下回り・KeyPort のキーが使うもの） */
    private val RESERVED = FixedHeader.RESERVED + setOf("x-relay-key", "x-backend-token", "origin", "referer")

    fun list(a: JSONArray?): List<String>? =
        a?.let { arr -> (0 until arr.length()).map { arr.getString(it).trim() }.filter { it.isNotEmpty() } }

    fun matches(patterns: List<String>, name: String): Boolean = patterns.any { p ->
        if (p.endsWith("*")) name.startsWith(p.dropLast(1), ignoreCase = true) else name.equals(p, ignoreCase = true)
    }

    /** 確認。問題があれば理由（passName・passReserved）、無ければ null */
    fun check(list: List<String>, keys: List<ApiKey>): String? {
        if (list.size > MAX) return "passHeaders"
        val keyNames = keys.filter { it.where == ApiKey.HEADER }.map { it.name.lowercase() }.toSet()
        for (p in list) {
            val base = p.removeSuffix("*")
            if (base.isEmpty() || !ApiKey.NAME_RULE.matches(base)) return "passName"
            if (RESERVED.any { r -> if (p.endsWith("*")) r.startsWith(base.lowercase()) else r == base.lowercase() }) return "passReserved"
            if (keyNames.any { k -> if (p.endsWith("*")) k.startsWith(base.lowercase()) else k == base.lowercase() }) return "passReserved"
        }
        return null
    }
}

/**
 * アプリに返すヘッダーの名前（登録 API ごと）。書き方は [PassHeaders] と同じ。
 * 相手の応答のヘッダーのうち、一覧にある名前だけをアプリに返す。
 */
object ReturnHeaders {
    const val MAX = 16

    /** 返せない名前（クッキー・通信の下回り・CORS・KeyPort が付けるもの） */
    private val RESERVED = setOf(
        "set-cookie", "set-cookie2", "content-length", "transfer-encoding", "connection", "content-encoding", "keep-alive",
        "access-control-allow-origin", "access-control-allow-headers", "access-control-allow-methods",
        "access-control-expose-headers", "access-control-allow-credentials", "x-relay-cache", "x-relay-fetched-at", "x-relay-error",
    )

    fun check(list: List<String>): String? {
        if (list.size > MAX) return "returnHeaders"
        for (p in list) {
            val base = p.removeSuffix("*")
            if (base.isEmpty() || !ApiKey.NAME_RULE.matches(base)) return "returnName"
            if (RESERVED.any { r -> if (p.endsWith("*")) r.startsWith(base.lowercase()) else r == base.lowercase() }) return "returnReserved"
        }
        return null
    }
}

/** 応答を待つ時間と大きさの上限（登録 API ごと）。範囲の外の値は断る */
object Limits {
    const val CONNECT_DEFAULT = 10
    const val READ_DEFAULT = 15
    const val MB_DEFAULT = 5
    val CONNECT_RANGE = 1..30
    val READ_RANGE = 1..120
    val MB_RANGE = 1..20
    val CACHE_RANGE = 0..86_400
}

/** API キー 1 つ。[where] は `header`（ヘッダー）か `query`（クエリ）。[value] は秘密 */
data class ApiKey(val where: String, val name: String, val value: String) {
    fun toJson(): JSONObject = JSONObject().put("in", where).put("name", name).put("value", value)

    companion object {
        const val HEADER = "header"
        const val QUERY = "query"
        val NAME_RULE = Regex("^[A-Za-z0-9!#$%&'*+.^_`|~-]{1,64}$")

        fun fromJson(j: JSONObject) = ApiKey(if (j.optString("in") == QUERY) QUERY else HEADER, j.optString("name").trim(), j.optString("value"))

        fun list(a: JSONArray?): List<ApiKey> =
            a?.let { arr -> (0 until arr.length()).map { fromJson(arr.getJSONObject(it)) } }?.filter { it.name.isNotEmpty() } ?: emptyList()
    }
}

/**
 * 登録 API（もとの「接続先」。0.3.1 の本体の relay の接続先もそのまま読める）。
 * 秘密（[secret]・[certP12]・[certPassword]）を含むので、本体の秘密の保存場所（暗号化）にだけ置く。
 *
 * [id] は呼び出し名（URL に入る。プラグインアプリはこれで呼ぶ）。[label] は表示名（空なら呼び出し名）、
 * [description] は何をするか、[methods] は使える方法（既定は GET だけ）。
 *
 * 認証：API キーは [keys]（ヘッダーかクエリ、複数可）、Bearer トークンは [secret]、Basic 認証は
 * [authName]（ユーザー名）と [secret]（パスワード）。前の種類（任意のヘッダー・Cloudflare Access）は
 * 読み込むときに API キーへ移す（[fromJson]）。
 *
 */
data class Connection(
    val id: String,
    val baseUrl: String,
    val label: String = "",
    val description: String = "",
    val methods: List<String> = listOf("GET"),
    val auth: AuthType = AuthType.NONE,
    val authName: String = "",
    val secret: String = "",
    val keys: List<ApiKey> = emptyList(),
    val headers: List<FixedHeader> = emptyList(),
    val passHeaders: List<String> = emptyList(),
    val returnHeaders: List<String> = emptyList(),
    val connectSec: Int = Limits.CONNECT_DEFAULT,
    val readSec: Int = Limits.READ_DEFAULT,
    val maxMb: Int = Limits.MB_DEFAULT,
    val certP12: ByteArray? = null,
    val certPassword: String = "",
    val certLabel: String = "",
    val caPem: String = "",
    val caLabel: String = "",
    val cacheSec: Int = 300,
    /** どこで作ったか（空：このスマホ、[SOURCE_PC]：KeyPort Setup から受け取った。スマホでは直せない） */
    val source: String = "",
) {
    /** 画面に出す名前 */
    val displayName get() = label.ifBlank { id }

    val fromPc get() = source == SOURCE_PC

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("baseUrl", baseUrl)
        .put("label", label).put("description", description).put("methods", JSONArray(methods))
        .put("auth", auth.key)
        .put("authName", authName).put("secret", secret).put("keys", JSONArray(keys.map { it.toJson() }))
        .put("headers", JSONArray(headers.map { it.toJson() })).put("passHeaders", JSONArray(passHeaders))
        .put("returnHeaders", JSONArray(returnHeaders)).put("connectSec", connectSec).put("readSec", readSec).put("maxMb", maxMb)
        .put("certP12", certP12?.let { Base64.getEncoder().encodeToString(it) } ?: "")
        .put("certPassword", certPassword).put("certLabel", certLabel)
        .put("caPem", caPem).put("caLabel", caLabel)
        .put("cacheSec", cacheSec).put("source", source)

    companion object {
        /** 呼び出し名の決まり。`_` で始まる名前は KeyPort が使う（/_pair、/_apis）ので、ここでは作れない */
        val ID_RULE = Regex("^[a-z0-9][a-z0-9-]{0,39}$")

        /** 中継できる方法 */
        val ALL_METHODS = listOf("GET", "POST", "PUT", "PATCH", "DELETE")

        /** 前の種類を新しい形に移す：任意のヘッダー → API キー（ヘッダー 1 つ）、Cloudflare Access → API キー（ヘッダー 2 つ） */
        fun fromJson(j: JSONObject): Connection {
            val c = fromJsonRaw(j)
            return when (j.optString("auth")) {
                "header" -> c.copy(
                    auth = AuthType.API_KEY, authName = "", secret = "",
                    keys = listOf(ApiKey(ApiKey.HEADER, c.authName.trim(), c.secret)).filter { it.name.isNotEmpty() },
                )
                "cf-access" -> c.copy(
                    auth = AuthType.API_KEY, authName = "", secret = "",
                    keys = listOf(
                        ApiKey(ApiKey.HEADER, "CF-Access-Client-Id", c.authName.trim()),
                        ApiKey(ApiKey.HEADER, "CF-Access-Client-Secret", c.secret.trim()),
                    ),
                )
                else -> c
            }
        }

        private fun fromJsonRaw(j: JSONObject) = Connection(
            id = j.getString("id"),
            baseUrl = j.optString("baseUrl"),
            label = j.optString("label"),
            description = j.optString("description"),
            methods = j.optJSONArray("methods")?.let { a -> (0 until a.length()).map { a.getString(it).uppercase() } }
                ?.filter { it in ALL_METHODS }?.distinct()?.ifEmpty { null } ?: listOf("GET"),
            auth = AuthType.of(j.optString("auth")),
            authName = j.optString("authName"),
            secret = j.optString("secret"),
            keys = ApiKey.list(j.optJSONArray("keys")),
            headers = FixedHeader.list(j.optJSONArray("headers")),
            // この項目の無い前の登録 API は、前の決め打ちと同じ名前を渡す
            passHeaders = PassHeaders.list(j.optJSONArray("passHeaders")) ?: PassHeaders.LEGACY,
            returnHeaders = PassHeaders.list(j.optJSONArray("returnHeaders")) ?: emptyList(),
            connectSec = j.optInt("connectSec", Limits.CONNECT_DEFAULT).coerceIn(Limits.CONNECT_RANGE),
            readSec = j.optInt("readSec", Limits.READ_DEFAULT).coerceIn(Limits.READ_RANGE),
            maxMb = j.optInt("maxMb", Limits.MB_DEFAULT).coerceIn(Limits.MB_RANGE),
            certP12 =j.optString("certP12").takeIf { it.isNotEmpty() }?.let { Base64.getMimeDecoder().decode(it) },
            certPassword = j.optString("certPassword"),
            certLabel = j.optString("certLabel"),
            caPem = j.optString("caPem"),
            caLabel = j.optString("caLabel"),
            cacheSec = j.optInt("cacheSec", 300),
            source = j.optString("source"),
        )

        const val SOURCE_PC = "pc"
    }
}

/** 登録 API の一覧の保存場所。本体の秘密の保存場所（暗号化）のキー `connections` に、1 つの JSON で置く */
class ConnectionStore(private val secrets: AddonSettings) {
    @Volatile private var cached: List<Connection>? = null

    @Synchronized
    fun all(): List<Connection> {
        cached?.let { return it }
        val raw = secrets.getString(KEY) ?: "[]"
        val list = try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { Connection.fromJson(arr.getJSONObject(it)) }
        } catch (_: Exception) {
            emptyList()
        }
        // 前の種類（任意のヘッダー・Cloudflare Access）が残っていたら、新しい形で保存し直す
        if (raw.contains("\"auth\":\"header\"") || raw.contains("\"auth\":\"cf-access\"")) save(list)
        cached = list
        return list
    }

    fun get(id: String): Connection? = all().firstOrNull { it.id == id }

    /** 追加・更新。[oldId] は名前を変えたときの元の名前 */
    @Synchronized
    fun put(c: Connection, oldId: String? = null) {
        save((all().filter { it.id != c.id && it.id != oldId } + c).sortedBy { it.id })
    }

    @Synchronized
    fun remove(id: String) = save(all().filter { it.id != id })

    private fun save(list: List<Connection>) {
        secrets.putString(KEY, JSONArray(list.map { it.toJson() }).toString())
        cached = list
    }

    private companion object {
        const val KEY = "connections"
    }
}
