package io.github.mrdorachan.evenhubbackend.addon

import android.content.Context
import io.github.mrdorachan.evenhubbackend.addon.sdk.AddonFiles
import java.io.File

/**
 * アドオンのファイルの置き場（permissions の `files`）。
 *
 * [dir] は本体の中の `files/addon-files/<id>`。ほかのアドオン・ほかのアプリからは読めず、アンインストールで消える。
 */
internal class FilesPort(private val ctx: Context, private val addonId: String) : AddonFiles {

    override val dir: File
        get() = File(File(ctx.filesDir, "addon-files"), addonId).apply { mkdirs() }

    override fun freeBytes(): Long = dir.usableSpace

    /** ほかのアプリで開く（FileProvider の content:// で、読むことだけを許す） */
    override fun open(file: File, mimeType: String): Boolean {
        val f = file.canonicalFile
        require(f.path.startsWith(dir.canonicalPath + File.separator)) { "the file must be in this add-on's folder" }
        if (!f.isFile) return false
        val uri = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".addonfiles", f)
        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW)
            .setDataAndType(uri, mimeType)
            .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            ctx.startActivity(android.content.Intent.createChooser(intent, null).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: android.content.ActivityNotFoundException) {
            false
        }
    }
}

/** PC 連携の入口（permissions の `pc`）。預けられるのは、このアドオンのファイルの置き場の中のファイルだけ */
internal class PcPort(private val ctx: Context, private val addonId: String) : io.github.mrdorachan.evenhubbackend.addon.sdk.AddonPc {
    private val offers = io.github.mrdorachan.evenhubbackend.pc.PcOffers
    private val link = io.github.mrdorachan.evenhubbackend.pc.PcConnection

    private fun own(file: File): File {
        val dir = FilesPort(ctx, addonId).dir.canonicalFile
        val f = file.canonicalFile
        require(f.path.startsWith(dir.path + File.separator)) { "the file must be in this add-on's folder" }
        return f
    }

    override val connected: Boolean get() = link.link(ctx) != null
    override fun offer(file: File, name: String) = offers.offer(ctx, addonId, own(file), name)
    override fun withdraw(file: File) = offers.withdraw(ctx, addonId, own(file))
    override fun taken(file: File): Boolean = takenAt(file) > 0
    override fun takenAt(file: File): Long = offers.takenAt(ctx, addonId, own(file))
    override val keepAfterTaken: String get() = offers.keep(ctx, addonId)
    override fun onTaken(listener: (File) -> Unit) = offers.onTaken(addonId, listener)
    override fun onReceive(kind: String, handler: (ByteArray) -> Unit) = offers.onReceive(addonId, kind, handler)
}
