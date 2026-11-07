package io.github.mrdorachan.evenhubbackend.addon.format

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * アドオンのファイル（`<id>-<版>.addon`）の中身。zip で、次の 5 つのファイルだけを持つ。
 *
 * | ファイル | 中身 | 誰の署名 |
 * | --- | --- | --- |
 * | `manifest.json` | 名前・版・入口のクラスなど | 下の `addon.sig` |
 * | `classes.dex` | アドオンのコード | 下の `addon.sig` |
 * | `developer.cert.json` | 開発者の証明書 | 下の `developer.cert.sig` |
 * | `developer.cert.sig` | 証明書へのルート鍵の署名 | — |
 * | `addon.sig` | 中身の SHA-256 の一覧（[digestText]）への開発者の鍵の署名 | — |
 *
 * 署名を中身と別のファイルにするのは、署名は中身から計算するので、中身に入れると中身が変わってしまうため。
 * これ以外のファイルが入っているもの、どれかが欠けているもの、同じ名前が 2 つあるものは受けない。
 */
class AddonPackage(
    val manifestBytes: ByteArray,
    val dexBytes: ByteArray,
    val certBytes: ByteArray,
    val certSig: ByteArray,
    val addonSig: ByteArray,
) {
    /** 開発者が署名する文字列：中身のファイルの SHA-256 の一覧 */
    fun digestText(): ByteArray = digestText(manifestBytes, dexBytes)

    /** zip のバイト列にする。並び順と日時を固定するので、同じ中身からは同じファイルができる */
    fun toZip(): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, bytes) in listOf(
                MANIFEST to manifestBytes,
                DEX to dexBytes,
                CERT to certBytes,
                CERT_SIG to certSig,
                ADDON_SIG to addonSig,
            )) {
                zip.putNextEntry(ZipEntry(name).apply { time = FIXED_TIME })
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    companion object {
        const val MANIFEST = "manifest.json"
        const val DEX = "classes.dex"
        const val CERT = "developer.cert.json"
        const val CERT_SIG = "developer.cert.sig"
        const val ADDON_SIG = "addon.sig"

        val CONTENT_FILES = listOf(MANIFEST, DEX)
        val ALL_FILES = setOf(MANIFEST, DEX, CERT, CERT_SIG, ADDON_SIG)

        /** 1 つのアドオンの大きさの上限（展開したあとの合計） */
        const val MAX_TOTAL_BYTES = 32L * 1024 * 1024

        private const val FIXED_TIME = 1_767_225_600_000L // 2026-01-01T00:00:00Z

        fun digestText(manifest: ByteArray, dex: ByteArray): ByteArray =
            buildString {
                append("evenhub-addon-digests-v1\n")
                append(Crypto.hex(Crypto.sha256(manifest))).append("  ").append(MANIFEST).append('\n')
                append(Crypto.hex(Crypto.sha256(dex))).append("  ").append(DEX).append('\n')
            }.toByteArray(Charsets.UTF_8)

        /** zip を読む。形が違えば [FormatException] */
        fun read(zipBytes: ByteArray): AddonPackage {
            val files = HashMap<String, ByteArray>()
            var total = 0L
            ZipInputStream(ByteArrayInputStream(zipBytes)).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    val name = e.name
                    if (e.isDirectory || name !in ALL_FILES) throw FormatException("アドオンに知らないファイルがあります：$name")
                    if (files.containsKey(name)) throw FormatException("アドオンに同じ名前のファイルが 2 つあります：$name")
                    val buf = ByteArrayOutputStream()
                    val chunk = ByteArray(64 * 1024)
                    while (true) {
                        val n = zip.read(chunk)
                        if (n < 0) break
                        total += n
                        if (total > MAX_TOTAL_BYTES) throw FormatException("アドオンが大きすぎます")
                        buf.write(chunk, 0, n)
                    }
                    files[name] = buf.toByteArray()
                }
            }
            val missing = ALL_FILES - files.keys
            if (missing.isNotEmpty()) throw FormatException("アドオンに足りないファイルがあります：${missing.sorted().joinToString()}")
            return AddonPackage(
                manifestBytes = files.getValue(MANIFEST),
                dexBytes = files.getValue(DEX),
                certBytes = files.getValue(CERT),
                certSig = files.getValue(CERT_SIG),
                addonSig = files.getValue(ADDON_SIG),
            )
        }
    }
}
