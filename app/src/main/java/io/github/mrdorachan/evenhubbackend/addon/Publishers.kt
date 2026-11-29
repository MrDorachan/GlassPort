package io.github.mrdorachan.evenhubbackend.addon

import android.content.Context
import io.github.mrdorachan.evenhubbackend.addon.format.Crypto
import io.github.mrdorachan.evenhubbackend.addon.format.TrustedRoot
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.InetAddress
import java.net.URL

/**
 * 開発者向けオプション。
 * オンのときだけ、登録した提供元（ほかの開発者）のアドオンを入れて読み込む。オフにすると、ほかの開発者のアドオンは読み込まない。
 */
object DevOptions {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("dev_options", Context.MODE_PRIVATE)

    fun enabled(ctx: Context): Boolean = prefs(ctx).getBoolean("on", false)

    fun setEnabled(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean("on", on).commit()
    }

    /**
     * http で取りに行ってよいか。開発者向けオプションがオンのときの、同じ Wi‑Fi の中（プライベートの IPv4）の PC だけ
     * （PC で `python -m http.server` を動かして試すため）。debug 版と rc 版は、エミュレーターから見た PC（10.0.2.2）と、
     * rc 版の検証用の一覧の場所（BuildTrust.catalogUrl）も。
     * 中身は署名で確かめるので、http でも書き換えられたものは入らない。
     */
    /** 検証用の一覧の場所（http のときだけ。release と debug は null） */
    private val testCatalogHost: String? by lazy {
        runCatching { URL(BuildTrust.catalogUrl).takeIf { it.protocol == "http" }?.host }.getOrNull()
    }

    fun httpAllowed(ctx: Context, url: URL): Boolean {
        if (url.protocol != "http") return false
        if (BuildTrust.allowTestCatalog && (url.host == "10.0.2.2" || url.host == testCatalogHost)) return true
        if (!enabled(ctx)) return false
        if (!Regex("^\\d{1,3}(\\.\\d{1,3}){3}$").matches(url.host)) return false // 名前は引かない（IP の数字だけ）
        return try {
            InetAddress.getByName(url.host).isSiteLocalAddress
        } catch (_: Exception) {
            false
        }
    }
}

/** 提供元（ほかの開発者）。そのルートの公開鍵で、開発者の証明書を確かめる */
class Publisher(val name: String, val rootId: String, val publicKey: String) {
    val fingerprint: String get() = Crypto.fingerprint(Crypto.decodePublicKey(publicKey))

    fun toJson(): JSONObject = JSONObject().put("name", name).put("rootId", rootId).put("publicKey", publicKey)

    companion object {
        fun fromJson(j: JSONObject) = Publisher(j.getString("name"), j.getString("rootId"), j.getString("publicKey"))
    }
}

/** 登録した提供元の一覧（利用者が公開鍵の SHA-256 を見て認めたもの）。`files/catalog/publishers.json` */
object Publishers {
    private fun file(ctx: Context) = File(File(ctx.filesDir, "catalog").apply { mkdirs() }, "publishers.json")

    @Synchronized
    fun all(ctx: Context): List<Publisher> {
        val f = file(ctx)
        if (!f.isFile) return emptyList()
        return try {
            val a = JSONArray(f.readText())
            (0 until a.length()).map { Publisher.fromJson(a.getJSONObject(it)) }
        } catch (_: Exception) {
            emptyList()
        }
    }

    sealed class AddResult {
        object Ok : AddResult()
        /** 鍵の名前が、公式やほかの提供元と同じ */
        object Conflict : AddResult()
    }

    @Synchronized
    fun add(ctx: Context, p: Publisher): AddResult {
        val list = all(ctx)
        if (list.any { it.fingerprint == p.fingerprint }) return AddResult.Ok
        if (TrustStore.officialRoots.any { it.id == p.rootId } || list.any { it.rootId == p.rootId }) return AddResult.Conflict
        save(ctx, list + p)
        return AddResult.Ok
    }

    @Synchronized
    fun remove(ctx: Context, fingerprint: String) = save(ctx, all(ctx).filter { it.fingerprint != fingerprint })

    private fun save(ctx: Context, list: List<Publisher>) {
        file(ctx).writeText(JSONArray(list.map { it.toJson() }).toString())
    }

    fun registered(ctx: Context, fingerprint: String) = all(ctx).any { it.fingerprint == fingerprint }

    /** 確かめに使うルート（開発者向けオプションがオンのときだけ） */
    fun roots(ctx: Context): List<TrustedRoot> =
        if (!DevOptions.enabled(ctx)) emptyList()
        else all(ctx).mapNotNull { p ->
            runCatching { TrustedRoot(p.rootId, Crypto.decodePublicKey(p.publicKey), official = false, publisher = p.name) }.getOrNull()
        }
}

/** ほかの開発者のアドオンを、どの目録から入れたか（アップデートを確かめるため） */
object AddonSources {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("addon_sources", Context.MODE_PRIVATE)

    fun get(ctx: Context, id: String): String? = prefs(ctx).getString(id, null)

    fun set(ctx: Context, id: String, url: String?) {
        prefs(ctx).edit().apply { if (url == null) remove(id) else putString(id, url) }.apply()
    }

    private const val LAST = "@last"

    /** 前に使った目録の URL（最後に探した物を先頭に、重ねない） */
    fun recentUrls(ctx: Context): List<String> {
        val p = prefs(ctx)
        val last = p.getString(LAST, null)
        val fromAddons = p.all.filterKeys { it != LAST }.values.filterIsInstance<String>()
        return (listOfNotNull(last) + fromAddons).filter { it.isNotBlank() }.distinct()
    }

    /** 最後に探した目録の URL を覚える */
    fun setLast(ctx: Context, url: String) {
        prefs(ctx).edit().putString(LAST, url).apply()
    }
}
