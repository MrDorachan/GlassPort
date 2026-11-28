package io.github.mrdorachan.evenhubbackend.addon

import android.content.Context
import android.util.Log
import io.github.mrdorachan.evenhubbackend.addon.format.AddonManifest
import io.github.mrdorachan.evenhubbackend.addon.format.AddonVerifier
import io.github.mrdorachan.evenhubbackend.addon.format.DeveloperCert
import io.github.mrdorachan.evenhubbackend.addon.format.TrustedRoot
import io.github.mrdorachan.evenhubbackend.addon.sdk.Addon
import io.github.mrdorachan.evenhubbackend.core.Modules
import org.json.JSONArray
import org.json.JSONObject

/**
 * 読み込んだアドオンの一覧。HTTP の振り分け（[io.github.mrdorachan.evenhubbackend.core.BridgeHttpServer]）と画面が見る。
 *
 * - サービスが動き出すときと、アドオンを入れた・消した・有効と無効を切り替えたときに [reload] で読み込み直す
 *   （読み込むたびに署名を確かめる）。
 * - アドオンが例外を投げたら、そのアドオンだけを「エラーで停止」（[State.FAILED]）にする。本体とほかのアドオンは動き続ける。
 */
object AddonRegistry {
    private const val TAG = "AddonRegistry"

    enum class State {
        /** 動いている */
        RUNNING,
        /** 無効にしている（署名は確かめるが、コードは動かさない） */
        DISABLED,
        /** 動いている途中でエラーになり、止めた */
        FAILED,
        /** 読み込まなかった（署名が合わない・本体の版が足りない など） */
        REJECTED,
        /** 提供元によって無効にされた（失効の一覧に入っている） */
        REVOKED,
        /** 受け持つ URL が、本体やほかのアドオンとぶつかる */
        CONFLICT,
        /** ほかの開発者のアドオンで、開発者向けオプションがオフ（読み込まない） */
        DEV_OFF,
    }

    class Entry(
        val id: String,
        val versionCode: Long,
        /** 確かめた中身。署名が合わないときは null */
        val manifest: AddonManifest?,
        val cert: DeveloperCert?,
        val root: TrustedRoot?,
        val addon: Addon?,
        state: State,
        detail: String?,
    ) {
        val version: String? get() = manifest?.version
        val prefixes: List<String> get() = manifest?.prefixes.orEmpty()
        val official: Boolean get() = root?.official == true

        @Volatile var state: State = state
            private set
        @Volatile var detail: String? = detail
            private set

        internal fun fail(e: Throwable) {
            state = State.FAILED
            detail = "${e.javaClass.simpleName} ${e.message ?: ""}".trim()
        }
    }

    /** URL を受け持つアドオンと、どの先頭に来たか、その後ろの部分 */
    class Route(val entry: Entry, val prefix: String, val path: String)

    @Volatile
    private var entries: List<Entry>? = null

    /** 変わったら増える（画面が作り直すかを決めるため） */
    @Volatile
    var generation = 0
        private set

    fun entries(ctx: Context): List<Entry> = entries ?: reload(ctx)

    fun entry(ctx: Context, id: String): Entry? = entries(ctx).firstOrNull { it.id == id }

    /** 動いているアドオン（無い・止まっているときは null） */
    fun running(ctx: Context, id: String): Entry? =
        entries(ctx).firstOrNull { it.id == id && it.state == State.RUNNING }

    private val REVOKED_REASONS = setOf("CERT_REVOKED", "ADDON_REVOKED", "ROOT_REVOKED")

    /** 入っているアドオンをすべて読み込み直す */
    @Volatile
    private var trustLoaded = false

    @Synchronized
    fun reload(ctx: Context): List<Entry> {
        if (!trustLoaded) {
            TrustStore.load(ctx) // 前に受けた失効の一覧（止めたアドオンを読み込まないため）
            trustLoaded = true
        }
        // PC 連携の受け手は、読み込み直すアドオンが登録し直す
        io.github.mrdorachan.evenhubbackend.pc.PcOffers.clearHandlers()
        entries?.forEach { e ->
            try {
                e.addon?.onUnload()
            } catch (t: Throwable) {
                Log.w(TAG, "onUnload failed: ${e.id}", t)
            }
        }
        val builtIn = Modules.all.map { it.prefix }.toSet()
        val taken = HashSet<String>()
        val devOn = DevOptions.enabled(ctx)
        val out = AddonStore.installed(ctx).map { inst ->
            // ほかの開発者のアドオン（名前に点を含む）は、開発者向けオプションがオンのときだけ読み込む
            if ('.' in inst.id && !devOn) {
                return@map Entry(inst.id, inst.versionCode, null, null, null, null, State.DEV_OFF, null)
            }
            val enabled = AddonStore.enabled(ctx, inst.id)
            when (val r = AddonLoader.load(ctx, inst, instantiate = enabled)) {
                is AddonLoader.Result.Failed -> {
                    Log.w(TAG, "rejected ${inst.id}: ${r.reason} ${r.detail}")
                    val state = if (r.reason in REVOKED_REASONS) State.REVOKED else State.REJECTED
                    Entry(inst.id, inst.versionCode, r.manifest, null, null, null, state, "${r.reason}：${r.detail}")
                }
                is AddonLoader.Result.Ok -> {
                    val l = r.loaded
                    val m = l.manifest
                    val clash = m.prefixes.filter { it in builtIn || it in AddonVerifier.RESERVED_PREFIXES || it in taken }
                    when {
                        clash.isNotEmpty() -> {
                            try { l.addon?.onUnload() } catch (_: Throwable) {}
                            Entry(m.id, m.versionCode, m, l.cert, l.root, null, State.CONFLICT, "受け持つ URL「${clash.joinToString()}」がほかとぶつかります")
                        }
                        l.addon == null -> Entry(m.id, m.versionCode, m, l.cert, l.root, null, State.DISABLED, null)
                        else -> {
                            taken.addAll(m.prefixes)
                            Entry(m.id, m.versionCode, m, l.cert, l.root, l.addon, State.RUNNING, null)
                        }
                    }
                }
            }
        }
        entries = out
        generation++
        return out
    }

    /** URL を受け持つアドオン（読み込んだもの。止めたものも含む） */
    fun route(ctx: Context, uri: String): Route? {
        for (e in entries(ctx)) {
            if (e.state != State.RUNNING && e.state != State.FAILED) continue
            val p = e.prefixes.firstOrNull { uri == it || uri.startsWith("$it/") } ?: continue
            return Route(e, p, uri.removePrefix(p))
        }
        return null
    }

    /**
     * `/health` の `modules` に出す名前：動いている公式のアドオンが受け持つ URL の名前（`/media` なら `media`）。
     * 受け持つ機能の名前が並ぶ。鍵なしで読めるので、ほかの開発者のものは出さない。
     */
    fun healthIds(ctx: Context): List<String> =
        entries(ctx).filter { it.state == State.RUNNING && it.official }
            .flatMap { e -> e.prefixes.map { it.removePrefix("/") } }

    /** 画面からアドオンを呼んで例外になったとき：そのアドオンだけを止める */
    fun fail(e: Entry, t: Throwable) {
        Log.w(TAG, "add-on ${e.id} failed", t)
        e.fail(t)
        generation++
    }

    /** 動いている公式のアドオンの `/health` の項目を足す */
    fun health(ctx: Context, out: JSONObject) {
        entries(ctx).filter { it.state == State.RUNNING && it.official }.forEach { e ->
            try {
                e.addon?.health(out)
            } catch (t: Throwable) {
                Log.w(TAG, "health failed: ${e.id}", t)
                e.fail(t)
            }
        }
    }

    /** `GET /addons`（鍵が要る）の中身 */
    fun toJson(ctx: Context): JSONObject {
        val catalog = CatalogClient.cached(ctx)
        return JSONObject().put(
            "addons",
            JSONArray(
                entries(ctx).map { e ->
                    val latest = catalog?.addon(e.id)
                    JSONObject()
                        .put("id", e.id)
                        .put("version", e.version ?: JSONObject.NULL)
                        .put("versionCode", e.versionCode)
                        .put("prefixes", JSONArray(e.prefixes))
                        .put("official", e.official)
                        .put("enabled", e.state != State.DISABLED)
                        .put("state", e.state.name.lowercase())
                        .put("updateAvailable", latest != null && latest.versionCode > e.versionCode)
                        .put("detail", e.detail ?: JSONObject.NULL)
                },
            ),
        )
    }
}
