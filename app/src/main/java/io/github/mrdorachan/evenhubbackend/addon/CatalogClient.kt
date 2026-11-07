package io.github.mrdorachan.evenhubbackend.addon

import android.content.Context
import android.util.Log
import io.github.mrdorachan.evenhubbackend.addon.format.AddonVerifier
import io.github.mrdorachan.evenhubbackend.addon.format.RevocationList
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/** 目録（`catalog.json`）の中のアドオン 1 つ */
class CatalogAddon(
    val id: String,
    val name: Map<String, String>,
    val summary: Map<String, String>,
    val version: String,
    val versionCode: Long,
    /** 取得する URL（目録からの相対でもよい。[CatalogClient] が絶対の URL にしておく） */
    val url: String,
    val sha256: String,
    val size: Long,
    val developer: String,
    val permissions: List<String>,
    val minBackend: String,
)

/** 目録の中の Even Hub のアプリ（最初の案内と、アドオンの画面の「使っている Even Hub のアプリ」に使う） */
class CatalogApp(
    val id: String,
    val name: String,
    val summary: Map<String, String>,
    val addons: List<String>,
)

/**
 * 目録の提供元（ほかの開発者の目録だけに書く）。開発者向けオプションで、公開鍵の SHA-256 を見て登録する。
 * 公式の目録には書かない（公式のルートは本体に埋め込んである）。
 */
class Catalog(val addons: List<CatalogAddon>, val apps: List<CatalogApp>, val publisher: Publisher? = null) {
    fun addon(id: String) = addons.firstOrNull { it.id == id }
    fun appsUsing(addonId: String) = apps.filter { addonId in it.addons }
}

/** 英語と日本語の文から、いまの言葉のものを選ぶ */
fun Map<String, String>.pick(): String {
    val lang = if (Locale.getDefault().language == "ja") "ja" else "en"
    return this[lang] ?: this["en"] ?: values.firstOrNull() ?: ""
}

/**
 * 公式の目録と失効の一覧を取る。
 *
 * - 置き場所は公開リポジトリの main の `catalog/`（release 版）。debug 版は、アプリに同梱した試験用の目録
 *   （試験用の鍵で署名したアドオン）を読む。debug 版だけ、PC から試験用の目録の URL に切り替えられる。
 * - https だけ（debug 版はエミュレーターから見た PC の http も受ける）。自動で確かめるのは 1 日 1 回まで。
 * - 最後に取れた目録を保存し、取れないとき（圏外など）はそれを使う。
 * - 目録は署名しない（書き換えられても、アドオンの署名が合わなければ入らない）。失効の一覧はルート鍵の署名を確かめる。
 */
object CatalogClient {
    private const val TAG = "CatalogClient"
    private const val DAY_MS = 24L * 60 * 60 * 1000
    private const val MAX_CATALOG = 1L * 1024 * 1024

    class FetchException(message: String) : Exception(message)

    @Volatile
    private var memo: Catalog? = null

    private fun dir(ctx: Context) = File(ctx.filesDir, "catalog").apply { mkdirs() }
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("catalog", Context.MODE_PRIVATE)

    /** 目録の場所（最後は `/` で終わる） */
    fun baseUrl(ctx: Context): String =
        (prefs(ctx).getString("url", null)?.takeIf { BuildTrust.allowTestCatalog } ?: BuildTrust.catalogUrl)
            .let { if (it.endsWith("/")) it else "$it/" }

    /** debug 版だけ：目録の場所を切り替える（null で元に戻す）。切り替えたら保存した目録は捨てる */
    fun setBaseUrl(ctx: Context, url: String?) {
        if (!BuildTrust.allowTestCatalog) return
        prefs(ctx).edit().putString("url", url).putLong("lastCheck", 0).commit()
        File(dir(ctx), "catalog.json").delete()
        memo = null
    }

    /** debug 版に同梱した試験用の目録を読んでいるか */
    fun bundledTestCatalog(ctx: Context): Boolean = baseUrl(ctx).startsWith("asset:")

    /** 表示用の場所（`github.com/…` など） */
    fun sourceLabel(ctx: Context): String {
        val b = baseUrl(ctx)
        val m = Regex("^https://raw\\.githubusercontent\\.com/([^/]+/[^/]+)/").find(b)
        return m?.let { "github.com/${it.groupValues[1]}" } ?: b.removeSuffix("/")
    }

    fun lastCheckMs(ctx: Context): Long = prefs(ctx).getLong("lastCheck", 0)

    /** 保存した目録（無ければ null） */
    fun cached(ctx: Context): Catalog? {
        memo?.let { return it }
        val f = File(dir(ctx), "catalog.json")
        if (!f.isFile) return null
        return try {
            parse(f.readBytes(), baseUrl(ctx)).also { memo = it }
        } catch (e: Exception) {
            Log.w(TAG, "cached catalog is broken", e)
            null
        }
    }

    /** 1 日 1 回まで：前に確かめてから 1 日たっていれば取り直す */
    fun refreshIfDue(ctx: Context): Catalog? =
        if (System.currentTimeMillis() - lastCheckMs(ctx) < DAY_MS && cached(ctx) != null) cached(ctx)
        else try {
            refresh(ctx)
        } catch (e: Exception) {
            Log.w(TAG, "refresh failed", e)
            cached(ctx)
        }

    /** 目録と失効の一覧を取り直す。取れなければ [FetchException] */
    @Synchronized
    fun refresh(ctx: Context): Catalog {
        val base = baseUrl(ctx)
        val bytes = get(ctx, base + "catalog.json", MAX_CATALOG, null)
        val catalog = try {
            parse(bytes, base)
        } catch (e: Exception) {
            throw FetchException("目録の形が違います：${e.message}")
        }
        File(dir(ctx), "catalog.json").writeBytes(bytes)
        memo = catalog
        prefs(ctx).edit().putLong("lastCheck", System.currentTimeMillis()).apply()
        refreshRevocation(ctx, base)
        return catalog
    }

    /** 失効の一覧を取り、ルート鍵の署名が合えば使う。止めたものが増えたら、アドオンを読み込み直す */
    private fun refreshRevocation(ctx: Context, base: String) {
        val json = try {
            get(ctx, base + "revoked.json", MAX_CATALOG, null)
        } catch (e: Exception) {
            return // 無い・取れない：前の一覧を使い続ける
        }
        val sig = try {
            get(ctx, base + "revoked.json.sig", 4096, null)
        } catch (e: Exception) {
            return
        }
        val prev = TrustStore.revocation
        val next = AddonVerifier.acceptRevocation(json, sig, TrustStore.officialRoots, prev) ?: run {
            Log.w(TAG, "revocation list rejected")
            return
        }
        if (next == prev) return
        TrustStore.saveRevocation(ctx, next)
        if (next.roots != prev.roots || next.certs != prev.certs || next.addons != prev.addons) AddonRegistry.reload(ctx)
    }

    /**
     * URL の中身を取る（`asset:` は debug 版に同梱した試験用の目録）。
     * [cancel] が立ったら途中でやめる。[onProgress] は 0〜100。
     */
    fun get(ctx: Context, url: String, max: Long, cancel: AtomicBoolean?, onProgress: ((Int) -> Unit)? = null): ByteArray {
        if (url.startsWith("asset:")) {
            if (!BuildTrust.allowTestCatalog) throw FetchException("このアプリでは使えない場所です：$url")
            return try {
                ctx.assets.open(url.removePrefix("asset:")).use { it.readBytes() }.also { onProgress?.invoke(100) }
            } catch (e: java.io.IOException) {
                throw FetchException("ファイルがありません：$url")
            }
        }
        var u = URL(url)
        if (u.protocol != "https" && !DevOptions.httpAllowed(ctx, u)) {
            throw FetchException("https の URL だけ使えます：$url")
        }
        // リダイレクトは自分でたどる：http の URL はたどらない。https は https の行き先だけをたどる（http へは落とさない）
        var c = open(u)
        try {
            var hops = 0
            while (c.responseCode in 300..399) {
                val loc = c.getHeaderField("Location")
                if (u.protocol != "https" || loc == null || hops >= 5) {
                    throw FetchException("取得できませんでした（HTTP ${c.responseCode}）：$url")
                }
                val next = URL(u, loc)
                if (next.protocol != "https") throw FetchException("https でない場所へのリダイレクトです：$next")
                c.disconnect()
                u = next
                c = open(u)
                hops++
            }
            val code = c.responseCode
            if (code !in 200..299) throw FetchException("取得できませんでした（HTTP $code）：$url")
            val len = c.contentLengthLong
            if (len > max) throw FetchException("ファイルが大きすぎます")
            val out = ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            c.inputStream.use { input ->
                while (true) {
                    if (cancel?.get() == true) throw InterruptedException()
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > max) throw FetchException("ファイルが大きすぎます")
                    if (len > 0) onProgress?.invoke((out.size() * 100 / len).toInt())
                }
            }
            onProgress?.invoke(100)
            return out.toByteArray()
        } catch (e: java.io.IOException) {
            throw FetchException("ネットワークにつながりません：${e.message}")
        } finally {
            c.disconnect()
        }
    }

    private fun open(u: URL): HttpURLConnection = (u.openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
        instanceFollowRedirects = false
    }

    private fun JSONObject.texts(key: String): Map<String, String> {
        val o = optJSONObject(key) ?: return emptyMap()
        return o.keys().asSequence().associateWith { o.getString(it) }
    }

    private fun JSONArray?.strings(): List<String> =
        if (this == null) emptyList() else (0 until length()).map { getString(it) }

    /** 目録からの相対の URL を絶対にする（`asset:` は URI として相対を解けないので、つなぐだけ） */
    private fun resolve(base: String, url: String): String = when {
        Regex("^[a-z]+:").containsMatchIn(url) -> url
        base.startsWith("asset:") -> base + url.removePrefix("./")
        else -> URI(base).resolve(url).toString()
    }

    fun parse(bytes: ByteArray, base: String): Catalog {
        val j = JSONObject(String(bytes, Charsets.UTF_8))
        require(j.getInt("schema") == 1) { "schema が 1 ではありません" }
        val addons = j.optJSONArray("addons") ?: JSONArray()
        val apps = j.optJSONArray("apps") ?: JSONArray()
        return Catalog(
            addons = (0 until addons.length()).map { i ->
                val a = addons.getJSONObject(i)
                CatalogAddon(
                    id = a.getString("id"),
                    name = a.texts("name"),
                    summary = a.texts("summary"),
                    version = a.getString("version"),
                    versionCode = a.getLong("versionCode"),
                    url = resolve(base, a.getString("url")),
                    sha256 = a.getString("sha256").lowercase(),
                    size = a.optLong("size", -1),
                    developer = a.optString("developer"),
                    permissions = a.optJSONArray("permissions").strings(),
                    minBackend = a.optString("minBackend", "0"),
                )
            },
            apps = (0 until apps.length()).map { i ->
                val a = apps.getJSONObject(i)
                CatalogApp(a.getString("id"), a.getString("name"), a.texts("summary"), a.optJSONArray("addons").strings())
            },
            publisher = j.optJSONObject("publisher")?.let { p ->
                Publisher(p.getString("name"), p.getString("rootId"), p.getString("rootKey"))
                    .also { it.fingerprint } // 鍵が読めなければここで止める
            },
        )
    }

    // ── ほかの開発者の目録（開発者向けオプション） ─────────────────

    private val external = java.util.concurrent.ConcurrentHashMap<String, Catalog>()

    /**
     * 入力（`owner/repo` か URL）から、目録の URL を作る。
     * `owner/repo` は、公開リポジトリの main の `catalog/catalog.json`（公式と同じ置き方）。
     */
    fun externalUrl(input: String): String {
        val s = input.trim()
        if (Regex("^[A-Za-z0-9-]+/[A-Za-z0-9._-]+$").matches(s)) {
            return "https://raw.githubusercontent.com/$s/main/catalog/catalog.json"
        }
        return if (s.endsWith(".json")) s else s.trimEnd('/') + "/catalog.json"
    }

    /** ほかの開発者の目録を取る。提供元の鍵が無い目録は受けない */
    fun fetchExternal(ctx: Context, url: String): Catalog {
        val bytes = get(ctx, url, MAX_CATALOG, null)
        val base = url.substringBeforeLast('/') + "/"
        val c = try {
            parse(bytes, base)
        } catch (e: Exception) {
            throw FetchException("目録の形が違います：${e.message}")
        }
        if (c.publisher == null) throw FetchException("提供元の鍵がありません")
        external[url] = c
        File(dir(ctx), "ext-" + io.github.mrdorachan.evenhubbackend.addon.format.Crypto.hex(
            io.github.mrdorachan.evenhubbackend.addon.format.Crypto.sha256(url.toByteArray()),
        ).take(16) + ".json").writeBytes(bytes)
        return c
    }

    /** 前に取ったほかの開発者の目録（無ければ null） */
    fun externalCached(ctx: Context, url: String): Catalog? {
        external[url]?.let { return it }
        val f = File(dir(ctx), "ext-" + io.github.mrdorachan.evenhubbackend.addon.format.Crypto.hex(
            io.github.mrdorachan.evenhubbackend.addon.format.Crypto.sha256(url.toByteArray()),
        ).take(16) + ".json")
        if (!f.isFile) return null
        return try {
            parse(f.readBytes(), url.substringBeforeLast('/') + "/").also { external[url] = it }
        } catch (_: Exception) {
            null
        }
    }
}
