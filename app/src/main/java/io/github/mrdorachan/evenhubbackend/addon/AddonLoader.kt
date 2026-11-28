package io.github.mrdorachan.evenhubbackend.addon

import android.content.Context
import android.util.Log
import dalvik.system.InMemoryDexClassLoader
import io.github.mrdorachan.evenhubbackend.addon.format.AddonManifest
import io.github.mrdorachan.evenhubbackend.addon.format.AddonPackage
import io.github.mrdorachan.evenhubbackend.addon.format.AddonVerifier
import io.github.mrdorachan.evenhubbackend.addon.format.DeveloperCert
import io.github.mrdorachan.evenhubbackend.addon.format.TrustedRoot
import io.github.mrdorachan.evenhubbackend.addon.format.FormatException
import io.github.mrdorachan.evenhubbackend.addon.format.Verdict
import io.github.mrdorachan.evenhubbackend.addon.sdk.Addon
import io.github.mrdorachan.evenhubbackend.addon.sdk.AddonHost
import io.github.mrdorachan.evenhubbackend.addon.sdk.AddonSettings
import io.github.mrdorachan.evenhubbackend.addon.sdk.DeviceState
import io.github.mrdorachan.evenhubbackend.addon.sdk.NotificationAccess
import android.media.session.MediaController
import java.nio.ByteBuffer
import java.time.LocalDate

/**
 * 入っているアドオンを、署名をもう一度確かめてから読み込む。
 *
 * 確かめたバイト列の `classes.dex` を、そのままメモリから読み込む（InMemoryDexClassLoader、Android 8 から）。
 * ファイルを確かめてから読み直すと、その間に差し替えられる隙ができるので、確かめたものと読み込むものを同じにする。
 * アドオンのクラスの親は本体なので、addon-sdk と Kotlin の標準ライブラリは本体の中のものを使う。
 */
object AddonLoader {

    /** 確かめて読み込んだもの。[addon] は、無効にしているとき（クラスを作らないとき）は null */
    class Loaded(
        val manifest: AddonManifest,
        val cert: DeveloperCert,
        val root: TrustedRoot,
        val addon: Addon?,
    ) {
        val official: Boolean get() = root.official
    }

    sealed class Result {
        class Ok(val loaded: Loaded) : Result()
        class Failed(val reason: String, val detail: String, val manifest: AddonManifest? = null) : Result()
    }

    /**
     * 署名を確かめ、[instantiate] が true なら入口のクラスを作って [Addon.onLoad] を呼ぶ。
     * 無効にしているアドオンは、確かめるだけでコードは動かさない（画面に名前と版を出すため）。
     */
    fun load(ctx: Context, installed: AddonStore.Installed, instantiate: Boolean = true): Result {
        val bytes = try {
            installed.file.readBytes()
        } catch (e: Exception) {
            return Result.Failed("IO", "ファイルを読めません：${e.message}")
        }
        val pkg = try {
            AddonPackage.read(bytes)
        } catch (e: FormatException) {
            return Result.Failed("MALFORMED", e.message ?: "")
        } catch (e: java.util.zip.ZipException) {
            return Result.Failed("MALFORMED", "zip が壊れています：${e.message}")
        }
        val verdict = TrustStore.verifier(ctx).verify(pkg, AddonVerifier.Mode.LOAD, LocalDate.now(), expectedId = installed.id)
        val accepted = when (verdict) {
            is Verdict.Rejected -> return Result.Failed(verdict.reason.name, verdict.detail)
            is Verdict.Accepted -> verdict
        }
        val m = accepted.manifest
        if (m.versionCode != installed.versionCode) {
            return Result.Failed("MALFORMED", "置き場所の版（${installed.versionCode}）と中身の版（${m.versionCode}）が違います", m)
        }
        AddonStore.backendTooOld(ctx, m)?.let { return Result.Failed("BACKEND_TOO_OLD", it, m) }
        if (!instantiate) return Result.Ok(Loaded(m, accepted.cert, accepted.root, null))

        val addon = try {
            val loader = InMemoryDexClassLoader(ByteBuffer.wrap(pkg.dexBytes), AddonLoader::class.java.classLoader)
            val cls = Class.forName(m.entry, true, loader)
            cls.getDeclaredConstructor().newInstance() as? Addon
                ?: return Result.Failed("BAD_ENTRY", "入口のクラス ${m.entry} が Addon を実装していません", m)
        } catch (e: Throwable) {
            Log.w("AddonLoader", "cannot load ${m.id}", e)
            return Result.Failed("BAD_ENTRY", "入口のクラス ${m.entry} を作れません：${e.javaClass.simpleName} ${e.message ?: ""}", m)
        }
        try {
            addon.onLoad(HostImpl(ctx.applicationContext, m.id, m.permissions))
        } catch (e: Throwable) {
            Log.w("AddonLoader", "onLoad failed: ${m.id}", e)
            return Result.Failed("FAILED", "読み込みの途中でエラーになりました：${e.javaClass.simpleName} ${e.message ?: ""}", m)
        }
        return Result.Ok(Loaded(m, accepted.cert, accepted.root, addon))
    }
}

/** 本体がアドオンに渡す道具。権限の要る道具は、`manifest.json` の `permissions` に書いたときだけ使える */
internal class HostImpl(
    private val ctx: Context,
    override val addonId: String,
    private val permissions: List<String>,
) : AddonHost {

    override val backendVersion: String = backendVersion(ctx)

    override val features: Set<String> = setOf(
        io.github.mrdorachan.evenhubbackend.addon.sdk.AddonFeatures.SECTIONS,
        io.github.mrdorachan.evenhubbackend.addon.sdk.AddonFeatures.FILES,
        io.github.mrdorachan.evenhubbackend.addon.sdk.AddonFeatures.OWN_AUTH,
        io.github.mrdorachan.evenhubbackend.addon.sdk.AddonFeatures.PC,
        io.github.mrdorachan.evenhubbackend.addon.sdk.AddonFeatures.FILES_OPEN,
    )

    override val language: String
        get() = if (java.util.Locale.getDefault().language == "ja") "ja" else "en"

    private fun need(permission: String) {
        if (permission !in permissions) {
            throw SecurityException("アドオン「$addonId」の manifest.json の permissions に $permission を書いてください")
        }
    }

    override val notificationAccess: NotificationAccess = object : NotificationAccess {
        override val granted: Boolean
            get() = need("notification-access").let { NotificationPort.granted(ctx) }

        override fun activeMediaSessions(): List<MediaController> {
            need("notification-access")
            return NotificationPort.activeMediaSessions(ctx)
        }
    }

    override val device: DeviceState = DevicePort(ctx)

    override val secrets: AddonSettings = object : AddonSettings {
        override fun getString(key: String): String? = SecretStore.get(ctx, addonId, key)
        override fun putString(key: String, value: String?) = SecretStore.put(ctx, addonId, key, value)
    }

    override fun openHttp(url: String): java.net.HttpURLConnection {
        need("network")
        val u = java.net.URL(url)
        val debuggable = (ctx.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        val testHost = u.protocol == "http" && debuggable && u.host == "10.0.2.2"
        require(u.protocol == "https" || testHost) { "https の URL だけ使えます" }
        return u.openConnection() as java.net.HttpURLConnection
    }

    override fun appLabel(packageName: String): String? {
        need("package-names")
        return PackagePort.appLabel(ctx, packageName)
    }

    override val settings: AddonSettings = object : AddonSettings {
        private val prefs = ctx.getSharedPreferences(prefsName(addonId), Context.MODE_PRIVATE)
        override fun getString(key: String): String? = prefs.getString(key, null)
        override fun putString(key: String, value: String?) {
            prefs.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply()
        }
    }

    override fun log(message: String) {
        Log.i("Addon:$addonId", message)
    }

    override val files: io.github.mrdorachan.evenhubbackend.addon.sdk.AddonFiles
        get() = need("files").let { FilesPort(ctx, addonId) }

    override val pc: io.github.mrdorachan.evenhubbackend.addon.sdk.AddonPc
        get() = need("pc").let { PcPort(ctx, addonId) }

    companion object {
        fun prefsName(id: String) = "addon.$id"

        @Suppress("DEPRECATION")
        fun backendVersion(ctx: Context): String = try {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "0"
        } catch (_: Exception) {
            "0"
        }
    }
}
