package io.github.mrdorachan.evenhubbackend.pc

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * アドオンが PC に渡すと預けたファイル（[io.github.mrdorachan.evenhubbackend.addon.sdk.AddonPc.offer]）と、
 * アドオンごとの「受け取られたあとに消す時期」、PC から届いた物の受け手。
 *
 * 置き場所は本体の `files/pc/offers.json`（アドオンの設定とは別。アドオンを入れ直しても消す時期は残る）。
 *
 *   { "<アドオンの id>": { "keep": "now|7d|never", "takenCount": 3, "lastTaken": ミリ秒, "lastReceived": ミリ秒,
 *                         "files": { "<フルパス>": { "name", "size", "mtime", "takenAt", "takenSize", "takenMtime" } } } }
 */
object PcOffers {
    const val KEEP_NOW = "now"
    const val KEEP_7D = "7d"
    const val KEEP_NEVER = "never"
    val KEEPS = listOf(KEEP_NOW, KEEP_7D, KEEP_NEVER)

    /** PC が付ける名前（ブリッジの決まりと同じ） */
    val NAME_RULE = Regex("^[A-Za-z0-9][A-Za-z0-9_-]{0,63}\\.[a-z0-9]{1,8}$")

    /** PC に渡す物の一覧の 1 行 */
    class Pending(val addonId: String, val file: File, val name: String, val size: Long)

    private var root: JSONObject? = null
    private lateinit var store: File

    private val takenListeners = HashMap<String, (File) -> Unit>()
    private val receivers = HashMap<String, HashMap<String, (ByteArray) -> Unit>>()

    @Synchronized
    private fun data(ctx: Context): JSONObject {
        root?.let { return it }
        store = File(File(ctx.filesDir, "pc").apply { mkdirs() }, "offers.json")
        val j = runCatching { JSONObject(store.readText()) }.getOrDefault(JSONObject())
        root = j
        return j
    }

    private fun save() {
        val tmp = File(store.path + ".tmp")
        tmp.writeText(root.toString())
        tmp.renameTo(store)
    }

    private fun addon(ctx: Context, id: String): JSONObject {
        val d = data(ctx)
        return d.optJSONObject(id) ?: JSONObject().also { d.put(id, it) }
    }

    private fun files(a: JSONObject): JSONObject = a.optJSONObject("files") ?: JSONObject().also { a.put("files", it) }

    @Synchronized
    fun offer(ctx: Context, addonId: String, file: File, name: String) {
        require(NAME_RULE.matches(name)) { "name: $name" }
        val a = addon(ctx, addonId)
        a.put("offers", true)
        val fs = files(a)
        val key = file.canonicalPath
        val e = fs.optJSONObject(key) ?: JSONObject()
        e.put("name", name).put("size", file.length()).put("mtime", file.lastModified())
        fs.put(key, e)
        save()
        PcConnection.wake()
    }

    @Synchronized
    fun withdraw(ctx: Context, addonId: String, file: File) {
        val fs = files(addon(ctx, addonId))
        if (fs.remove(file.canonicalPath) != null) save()
    }

    /** 今の中身を PC が受け取った日時（まだなら 0） */
    @Synchronized
    fun takenAt(ctx: Context, addonId: String, file: File): Long {
        val e = files(addon(ctx, addonId)).optJSONObject(file.canonicalPath) ?: return 0
        val at = e.optLong("takenAt")
        if (at <= 0) return 0
        return if (e.optLong("takenSize") == file.length() && e.optLong("takenMtime") == file.lastModified()) at else 0
    }

    /** PC に渡していない物（ファイルが無くなった行は消す） */
    @Synchronized
    fun pending(ctx: Context): List<Pending> {
        val out = ArrayList<Pending>()
        var changed = false
        val d = data(ctx)
        for (id in d.keys().asSequence().toList()) {
            val fs = files(d.getJSONObject(id))
            for (path in fs.keys().asSequence().toList()) {
                val f = File(path)
                if (!f.exists()) {
                    fs.remove(path)
                    changed = true
                    continue
                }
                val e = fs.getJSONObject(path)
                val done = e.optLong("takenAt") > 0 && e.optLong("takenSize") == f.length() && e.optLong("takenMtime") == f.lastModified()
                if (!done) out.add(Pending(id, f, e.getString("name"), f.length()))
            }
        }
        if (changed) save()
        return out.sortedBy { it.file.lastModified() }
    }

    /** PC が受け取り終えた（[size]・[mtime] は送った中身） */
    fun markTaken(ctx: Context, p: Pending, size: Long, mtime: Long) {
        val listener: ((File) -> Unit)?
        synchronized(this) {
            val a = addon(ctx, p.addonId)
            val fs = files(a)
            val e = fs.optJSONObject(p.file.canonicalPath) ?: return
            val base = p.name.substringBeforeLast('.')
            // 録音の数：同じ名前の頭（.opus と .json）のうち、初めて受け取ったときに 1 つ数える
            val already = fs.keys().asSequence().any { k ->
                val o = fs.getJSONObject(k)
                k != p.file.canonicalPath && o.optLong("takenAt") > 0 && o.optString("name").substringBeforeLast('.') == base
            }
            val firstTime = e.optLong("takenAt") <= 0
            val now = System.currentTimeMillis()
            e.put("takenAt", now).put("takenSize", size).put("takenMtime", mtime)
            if (firstTime && !already) a.put("takenCount", a.optInt("takenCount") + 1)
            a.put("lastTaken", now)
            save()
            listener = takenListeners[p.addonId]
        }
        runCatching { listener?.invoke(p.file) }
    }

    @Synchronized
    fun keep(ctx: Context, addonId: String): String =
        addon(ctx, addonId).optString("keep").takeIf { it in KEEPS } ?: KEEP_NOW

    @Synchronized
    fun setKeep(ctx: Context, addonId: String, keep: String) {
        require(keep in KEEPS)
        addon(ctx, addonId).put("keep", keep)
        save()
    }

    /** 「PC 連携」の欄に出す数（PC が受け取った数・最後に受け取った日時・PC から最後に届いた日時・ファイルを預けたことがあるか） */
    class Summary(val offers: Boolean, val takenCount: Int, val lastTaken: Long, val lastReceived: Long)

    @Synchronized
    fun summary(ctx: Context, addonId: String): Summary {
        val a = addon(ctx, addonId)
        return Summary(a.optBoolean("offers"), a.optInt("takenCount"), a.optLong("lastTaken"), a.optLong("lastReceived"))
    }

    // ── 受け手（アドオンを読み込み直すたびに登録し直す） ──────────────

    @Synchronized
    fun clearHandlers() {
        takenListeners.clear()
        receivers.clear()
    }

    @Synchronized
    fun onTaken(addonId: String, l: (File) -> Unit) {
        takenListeners[addonId] = l
    }

    @Synchronized
    fun onReceive(addonId: String, kind: String, h: (ByteArray) -> Unit) {
        receivers.getOrPut(addonId) { HashMap() }[kind] = h
        PcConnection.wake()
    }

    /** PC から届いた物を受け取れるアドオンと種類（待ち受けのたびに PC に伝える） */
    @Synchronized
    fun receivers(): Map<String, Set<String>> = receivers.mapValues { it.value.keys.toSet() }

    /** PC から届いた物を渡す。受け手がいなければ false */
    fun deliver(ctx: Context, addonId: String, kind: String, payload: ByteArray): Boolean {
        val h = synchronized(this) { receivers[addonId]?.get(kind) } ?: return false
        h(payload)
        synchronized(this) {
            addon(ctx, addonId).put("lastReceived", System.currentTimeMillis())
            save()
        }
        return true
    }

    /** 連携を解除したとき：受け取った記録を消す（消す時期の設定は残す） */
    @Synchronized
    fun forgetTaken(ctx: Context) {
        val d = data(ctx)
        for (id in d.keys()) {
            val a = d.getJSONObject(id)
            a.remove("lastTaken"); a.remove("lastReceived"); a.put("takenCount", 0)
        }
        save()
    }
}
