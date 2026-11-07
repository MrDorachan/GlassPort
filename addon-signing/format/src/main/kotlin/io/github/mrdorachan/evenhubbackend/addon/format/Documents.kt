package io.github.mrdorachan.evenhubbackend.addon.format

import java.security.PublicKey
import java.time.LocalDate

/**
 * 署名の対象になる 3 つの文書（開発者の証明書・アドオンのマニフェスト・失効の一覧）。
 *
 * どれも JSON のファイルで、署名は「ファイルのバイト列」に対して行う。
 * 証明書と失効の一覧はどちらもルート鍵で署名するので、取り違えられないよう `type` で見分ける。
 */
class FormatException(message: String) : Exception(message)

private fun Map<String, Any?>.str(key: String): String =
    this[key] as? String ?: throw FormatException("\"$key\" がありません（文字列）")

private fun Map<String, Any?>.long(key: String): Long =
    this[key] as? Long ?: throw FormatException("\"$key\" がありません（整数）")

private fun Map<String, Any?>.strList(key: String): List<String> {
    val v = this[key] ?: return emptyList()
    val l = v as? List<*> ?: throw FormatException("\"$key\" は配列にしてください")
    return l.map { it as? String ?: throw FormatException("\"$key\" の中身は文字列にしてください") }
}

private fun Map<String, Any?>.date(key: String): LocalDate =
    try {
        LocalDate.parse(str(key))
    } catch (e: java.time.format.DateTimeParseException) {
        throw FormatException("\"$key\" は YYYY-MM-DD の日付にしてください")
    }

private fun Map<String, Any?>.texts(key: String): Map<String, String> {
    val v = this[key] ?: return emptyMap()
    val m = v as? Map<*, *> ?: throw FormatException("\"$key\" は {\"en\": …, \"ja\": …} にしてください")
    return m.entries.associate { (k, x) -> k.toString() to (x as? String ?: throw FormatException("\"$key\" の中身は文字列にしてください")) }
}

private fun parse(bytes: ByteArray, what: String): Map<String, Any?> =
    try {
        MiniJson.parseObject(String(bytes, Charsets.UTF_8))
    } catch (e: MiniJson.ParseException) {
        throw FormatException("$what の JSON が読めません：${e.message}")
    }

private fun checkType(m: Map<String, Any?>, type: String) {
    if (m["schema"] != 1L) throw FormatException("schema が 1 ではありません")
    if (m["type"] != type) throw FormatException("type が \"$type\" ではありません")
}

/** 開発者の証明書：「この公開鍵の人は、このアドオンを作ってよい」。ルート鍵で署名する */
data class DeveloperCert(
    val developer: String,
    val name: String,
    val publicKey: PublicKey,
    val addons: List<String>,
    val notBefore: LocalDate,
    val notAfter: LocalDate,
    val issuedBy: String,
) {
    val fingerprint: String get() = Crypto.fingerprint(publicKey)

    fun toJson(): ByteArray = MiniJson.write(
        linkedMapOf(
            "schema" to 1L,
            "type" to TYPE,
            "developer" to developer,
            "name" to name,
            "publicKey" to Crypto.encodePublicKey(publicKey),
            "addons" to addons,
            "notBefore" to notBefore.toString(),
            "notAfter" to notAfter.toString(),
            "issuedBy" to issuedBy,
        ),
    ).toByteArray(Charsets.UTF_8)

    companion object {
        const val TYPE = "developer-cert"

        fun parse(bytes: ByteArray): DeveloperCert {
            val m = parse(bytes, "証明書")
            checkType(m, TYPE)
            val key = try {
                Crypto.decodePublicKey(m.str("publicKey"))
            } catch (e: Exception) {
                throw FormatException("証明書の公開鍵が読めません：${e.message}")
            }
            return DeveloperCert(
                developer = m.str("developer"),
                name = m.str("name"),
                publicKey = key,
                addons = m.strList("addons"),
                notBefore = m.date("notBefore"),
                notAfter = m.date("notAfter"),
                issuedBy = m.str("issuedBy"),
            )
        }
    }
}

/** アドオンのマニフェスト（`manifest.json`）。アドオンの中に入り、開発者の鍵で署名される */
data class AddonManifest(
    val id: String,
    val version: String,
    val versionCode: Long,
    val minBackend: String,
    /**
     * 受け持つ URL の先頭（1 つ以上）。公式は `/media` など（1 つのアドオンが `/media` と `/device` を受け持つこともある）、
     * ほかの開発者は `/x/<id>` だけ。`manifest.json` では `"prefixes": [...]`（1 つだけなら `"prefix": "..."` でもよい）。
     */
    val prefixes: List<String>,
    /** `Addon` を実装したクラスの名前 */
    val entry: String,
    /** 使う権限（本体が前もって宣言している受け口の名前） */
    val permissions: List<String>,
    val name: Map<String, String>,
    val summary: Map<String, String>,
) {
    fun toJson(): ByteArray = MiniJson.write(
        linkedMapOf(
            "schema" to 1L,
            "type" to TYPE,
            "id" to id,
            "version" to version,
            "versionCode" to versionCode,
            "minBackend" to minBackend,
            "prefixes" to prefixes,
            "entry" to entry,
            "permissions" to permissions,
            "name" to name,
            "summary" to summary,
        ),
    ).toByteArray(Charsets.UTF_8)

    companion object {
        const val TYPE = "addon-manifest"

        fun parse(bytes: ByteArray): AddonManifest {
            val m = parse(bytes, "マニフェスト")
            checkType(m, TYPE)
            return AddonManifest(
                id = m.str("id"),
                version = m.str("version"),
                versionCode = m.long("versionCode"),
                minBackend = m.str("minBackend"),
                prefixes = (if (m.containsKey("prefixes")) m.strList("prefixes") else listOf(m.str("prefix")))
                    .also { if (it.isEmpty()) throw FormatException("\"prefixes\" に受け持つ URL を 1 つ以上書いてください") },
                entry = m.str("entry"),
                permissions = m.strList("permissions"),
                name = m.texts("name"),
                summary = m.texts("summary"),
            )
        }
    }
}

/**
 * 失効の一覧（`revoked.json`）。ルート鍵で署名する。
 *
 * - [roots]：使わなくなったルート鍵の公開鍵の SHA-256（主の鍵が漏れたとき、予備の鍵で署名した一覧で止める）
 * - [certs]：止めた開発者の公開鍵の SHA-256
 * - [addons]：止めたアドオンの版（`<id>@<versionCode>`）
 * - [seq]：一覧の通し番号。本体は、前に読んだものより小さい番号の一覧を受けない（古い一覧に戻す攻撃を防ぐ）
 */
data class RevocationList(
    val seq: Long,
    val issued: LocalDate,
    val signedBy: String,
    val roots: List<String> = emptyList(),
    val certs: List<String> = emptyList(),
    val addons: List<String> = emptyList(),
) {
    fun toJson(): ByteArray = MiniJson.write(
        linkedMapOf(
            "schema" to 1L,
            "type" to TYPE,
            "seq" to seq,
            "issued" to issued.toString(),
            "signedBy" to signedBy,
            "roots" to roots,
            "certs" to certs,
            "addons" to addons,
        ),
    ).toByteArray(Charsets.UTF_8)

    companion object {
        const val TYPE = "revocation-list"

        val EMPTY = RevocationList(seq = 0, issued = LocalDate.of(2026, 1, 1), signedBy = "")

        fun parse(bytes: ByteArray): RevocationList {
            val m = parse(bytes, "失効の一覧")
            checkType(m, TYPE)
            return RevocationList(
                seq = m.long("seq"),
                issued = m.date("issued"),
                signedBy = m.str("signedBy"),
                roots = m.strList("roots"),
                certs = m.strList("certs"),
                addons = m.strList("addons"),
            )
        }
    }
}
