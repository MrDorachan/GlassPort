package io.github.mrdorachan.evenhubbackend.ui

import android.content.Context
import io.github.mrdorachan.evenhubbackend.R
import io.github.mrdorachan.evenhubbackend.addon.AddonRegistry
import io.github.mrdorachan.evenhubbackend.addon.AddonSources
import io.github.mrdorachan.evenhubbackend.addon.Catalog
import io.github.mrdorachan.evenhubbackend.addon.CatalogAddon
import io.github.mrdorachan.evenhubbackend.addon.CatalogClient
import io.github.mrdorachan.evenhubbackend.addon.pick
import io.github.mrdorachan.evenhubbackend.addon.format.Crypto
import io.github.mrdorachan.evenhubbackend.addon.sdk.Addon
import io.github.mrdorachan.evenhubbackend.addon.sdk.AddonStatus

/** 画面に出すアドオン 1 つぶんの中身（入っているものと目録のものをそろえる） */
class AddonInfo(
    val id: String,
    val name: String,
    val summary: String,
    val icon: Int,
    val color: Int,
    val version: String?,
    val versionCode: Long,
    val permissions: List<String>,
    val prefixes: List<String>,
    /** 入っているもの（目録だけのものは null） */
    val entry: AddonRegistry.Entry?,
    /** 目録のもの（目録に無いものは null） */
    val latest: CatalogAddon?,
) {
    val installed: Boolean get() = entry != null
    val enabled: Boolean get() = entry != null && entry.state != AddonRegistry.State.DISABLED
    val updateAvailable: Boolean get() = entry != null && latest != null && latest.versionCode > entry.versionCode

    /** 動いているアドオン（動いていなければ null） */
    val running: Addon? get() = entry?.takeIf { it.state == AddonRegistry.State.RUNNING }?.addon

    /** アドオンが返す画面の中身（動いていない・エラーのときは null） */
    fun status(): AddonStatus? = guard { running?.status() }

    /** アドオンを呼ぶ。例外を投げたら、そのアドオンを「エラーで停止」にして null */
    fun <T> guard(f: () -> T?): T? = try {
        f()
    } catch (t: Throwable) {
        entry?.let { AddonRegistry.fail(it, t) }
        null
    }

    /**
     * あとから SDK に足した呼び出し（[Addon.sections] など）。その前の SDK で作ったアドオンは
     * 実装を持たないことがあるので、無いときはエラーにせず null を返す。
     */
    fun <T> optional(f: () -> T?): T? = try {
        f()
    } catch (e: AbstractMethodError) {
        null
    } catch (e: NoSuchMethodError) {
        null
    } catch (t: Throwable) {
        entry?.let { AddonRegistry.fail(it, t) }
        null
    }

    fun signer(ctx: Context): String? {
        val root = entry?.root ?: return null
        val fp = Crypto.displayFingerprint(root.fingerprint).split(" ")
        val short = "${fp.take(2).joinToString(" ")} … ${fp.last()}"
        // かっこは言語ごとに文字列の側で持つ（英語は半角、日本語は全角）
        return if (root.official) ctx.getString(R.string.sig_official, short) else short
    }

    companion object {
        /** 公式のアドオンのアイコンと色（アドオンは画像を持てないので本体が持つ） */
        private fun look(id: String): Pair<Int, Int> = when (id) {
            // 記号の色はアドオンのイメージの色。TunePort はグラスの画面の緑
            "tuneglance" -> R.drawable.ic_addon_music to 0xFF1F9D55.toInt()
            else -> R.drawable.ic_addon_puzzle to 0xFF5C6270.toInt()
        }

        fun of(entry: AddonRegistry.Entry, catalog: Catalog?): AddonInfo {
            val latest = catalog?.addon(entry.id)
            val m = entry.manifest
            val (icon, color) = look(entry.id)
            return AddonInfo(
                id = entry.id,
                name = m?.name?.pick()?.ifBlank { null } ?: latest?.name?.pick()?.ifBlank { null } ?: entry.id,
                summary = m?.summary?.pick() ?: latest?.summary?.pick() ?: "",
                icon = icon, color = color,
                version = entry.version, versionCode = entry.versionCode,
                permissions = m?.permissions ?: latest?.permissions.orEmpty(),
                prefixes = entry.prefixes,
                entry = entry, latest = latest,
            )
        }

        fun of(a: CatalogAddon): AddonInfo {
            val (icon, color) = look(a.id)
            return AddonInfo(a.id, a.name.pick().ifBlank { a.id }, a.summary.pick(), icon, color, a.version, a.versionCode, a.permissions, emptyList(), null, a)
        }

        /** そのアドオンの目録：公式は公式の目録、ほかの開発者のものは入れたときの目録 */
        private fun catalogFor(ctx: Context, id: String): Catalog? =
            if ('.' in id) AddonSources.get(ctx, id)?.let { CatalogClient.externalCached(ctx, it) } else CatalogClient.cached(ctx)

        /** 入っているもの */
        fun installed(ctx: Context): List<AddonInfo> =
            AddonRegistry.entries(ctx).map { of(it, catalogFor(ctx, it.id)) }

        fun find(ctx: Context, id: String): AddonInfo? =
            AddonRegistry.entry(ctx, id)?.let { of(it, catalogFor(ctx, id)) }
                ?: CatalogClient.cached(ctx)?.addon(id)?.let { of(it) }
    }
}
