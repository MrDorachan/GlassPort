package io.github.mrdorachan.evenhubbackend.addon

import android.content.Context
import io.github.mrdorachan.evenhubbackend.addon.format.AddonManifest
import io.github.mrdorachan.evenhubbackend.addon.format.AddonVerifier
import io.github.mrdorachan.evenhubbackend.addon.format.Reason
import io.github.mrdorachan.evenhubbackend.addon.format.Verdict
import java.io.File
import java.time.LocalDate

/**
 * 入っているアドオンのファイルの置き場所：`files/addons/<id>/<versionCode>/addon.zip`（読み取り専用）。
 *
 * - アプリの中だけの場所なので、ほかのアプリからは読み書きできない。バックアップの対象からも外している
 *   （戻したときに、確かめていないファイルが読み込まれないように。res/xml の backup_rules・data_extraction_rules）。
 * - 古い版は、新しい版を書き終えてから消す（途中で失敗したら前の版のまま動く）。
 * - 署名はインストールのときにここで確かめ、読み込むたびに [AddonLoader] でもう一度確かめる。
 */
object AddonStore {
    private const val FILE_NAME = "addon.zip"

    /** 失敗の理由：入っている版と、提供元か開発者が違う */
    const val SIGNER_CHANGED = "SIGNER_CHANGED"

    /** アドオンの名前の決まり（公式とほかの開発者の両方。[AddonVerifier.idAllowed] と同じ） */
    private fun validId(id: String) = AddonVerifier.idAllowed(id, official = true) || AddonVerifier.idAllowed(id, official = false)

    class Installed(val id: String, val versionCode: Long, val file: File)

    sealed class Result {
        class Ok(val manifest: AddonManifest) : Result()
        class Rejected(val reason: String, val detail: String) : Result()
    }

    private fun root(ctx: Context) = File(ctx.filesDir, "addons")

    /** 入っているアドオン（id ごとにいちばん新しい版） */
    fun installed(ctx: Context): List<Installed> =
        root(ctx).listFiles().orEmpty().filter { it.isDirectory }.sortedBy { it.name }.mapNotNull { idDir ->
            idDir.listFiles().orEmpty()
                .mapNotNull { v -> v.name.toLongOrNull()?.let { it to File(v, FILE_NAME) } }
                .filter { it.second.isFile }
                .maxByOrNull { it.first }
                ?.let { (vc, f) -> Installed(idDir.name, vc, f) }
        }

    /**
     * アドオンのファイルを確かめて入れる（アップデートも同じ）。
     * 1 つでも合わなければ入れない（[AddonVerifier] の 7 つと、本体の版が足りるか）。
     */
    @Synchronized
    fun install(ctx: Context, bytes: ByteArray, expectedId: String? = null): Result {
        val verifier = TrustStore.verifier(ctx)
        val verdict = verifier.verify(
            bytes, AddonVerifier.Mode.INSTALL, LocalDate.now(),
            expectedId = expectedId,
        )
        val accepted = when (verdict) {
            is Verdict.Rejected -> return Result.Rejected(verdict.reason.name, verdict.detail)
            is Verdict.Accepted -> verdict
        }
        val m = accepted.manifest
        // 版の番号が下がっていないか（名前は中身を確かめてから分かるので、ここで比べる）
        val prev = installed(ctx).firstOrNull { it.id == m.id }
        val installedVc = prev?.versionCode
        if (installedVc != null && m.versionCode < installedVc) {
            return Result.Rejected(Reason.DOWNGRADE.name, "入っている版（$installedVc）より古い版（${m.versionCode}）です")
        }
        // アップデートは、入っている版と同じ提供元・同じ開発者の署名のときだけ受ける
        if (prev != null) {
            val old = try {
                verifier.signerOf(prev.file.readBytes())
            } catch (e: java.io.IOException) {
                null
            }
            if (old == null || !AddonVerifier.sameSigner(old.first, old.second, accepted.root, accepted.cert)) {
                return Result.Rejected(SIGNER_CHANGED, "入っている「${m.id}」と、提供元または開発者が違います")
            }
        }
        backendTooOld(ctx, m)?.let { return Result.Rejected("BACKEND_TOO_OLD", it) }

        val idDir = File(root(ctx), m.id)
        val dir = File(idDir, m.versionCode.toString())
        dir.deleteRecursively()
        dir.mkdirs()
        val tmp = File(dir, "$FILE_NAME.tmp")
        tmp.writeBytes(bytes)
        tmp.setReadOnly()
        if (!tmp.renameTo(File(dir, FILE_NAME))) {
            dir.deleteRecursively()
            return Result.Rejected("IO", "ファイルを保存できませんでした")
        }
        idDir.listFiles().orEmpty().filter { it.name != dir.name }.forEach { it.deleteRecursively() }
        return Result.Ok(m)
    }

    /** アドオンを消す（ファイルと、そのアドオンの設定） */
    @Synchronized
    fun remove(ctx: Context, id: String): Boolean {
        // 名前の決まりに合わないもの（`..` や `/` を含むなど）は、ファイルの場所を作る前に止める
        if (!validId(id)) return false
        val idDir = File(root(ctx), id)
        if (!idDir.isDirectory || idDir.parentFile != root(ctx)) return false
        idDir.deleteRecursively()
        ctx.deleteSharedPreferences(HostImpl.prefsName(id))
        SecretStore.remove(ctx, id)
        state(ctx).edit().remove("off.$id").apply()
        return true
    }

    private fun state(ctx: Context) = ctx.getSharedPreferences("addon_state", Context.MODE_PRIVATE)

    /** 有効か（入れたときは有効。アドオン管理のスイッチで切り替える） */
    fun enabled(ctx: Context, id: String): Boolean = !state(ctx).getBoolean("off.$id", false)

    fun setEnabled(ctx: Context, id: String, on: Boolean) {
        state(ctx).edit().putBoolean("off.$id", !on).commit()
    }

    /** 本体の版が `minBackend` に足りなければ、その説明。足りていれば null */
    fun backendTooOld(ctx: Context, m: AddonManifest): String? {
        val mine = HostImpl.backendVersion(ctx)
        return if (compareVersions(mine, m.minBackend) < 0) "本体の版 $mine では使えません（${m.minBackend} 以上が要ります）" else null
    }

    /** `1.2.3` の形の版を比べる（数字の部分だけ。`-dev` などの後ろは見ない） */
    fun compareVersions(a: String, b: String): Int {
        fun parts(v: String) = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val x = parts(a)
        val y = parts(b)
        for (i in 0 until maxOf(x.size, y.size)) {
            val c = (x.getOrElse(i) { 0 }).compareTo(y.getOrElse(i) { 0 })
            if (c != 0) return c
        }
        return 0
    }
}
