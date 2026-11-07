package io.github.mrdorachan.evenhubbackend.addon.format

import java.security.PublicKey
import java.time.LocalDate

/**
 * 信頼する提供元のルートの公開鍵。
 *
 * - 公式（[official] = true）：本体に埋め込む主と予備の 2 本。
 * - ほかの開発者：開発者向けオプションで、利用者が公開鍵の SHA-256 を見て登録したもの。
 */
data class TrustedRoot(
    val id: String,
    val publicKey: PublicKey,
    val official: Boolean,
    val publisher: String,
) {
    val fingerprint: String get() = Crypto.fingerprint(publicKey)
}

/** 確かめた結果 */
sealed class Verdict {
    data class Accepted(val manifest: AddonManifest, val cert: DeveloperCert, val root: TrustedRoot) : Verdict()
    data class Rejected(val reason: Reason, val detail: String) : Verdict()
}

/** 受けない理由。画面の文言は本体が理由ごとに決める */
enum class Reason {
    /** ファイルの形が違う（知らないファイル・足りないファイル・JSON が読めない） */
    MALFORMED,
    /** 証明書を出したルートを知らない */
    UNKNOWN_ROOT,
    /** そのルートは失効の一覧で止められている */
    ROOT_REVOKED,
    /** 証明書の署名が、ルートの公開鍵で合わない */
    CERT_SIGNATURE_INVALID,
    /** 証明書の期限がまだ始まっていない */
    CERT_NOT_YET_VALID,
    /** 証明書の期限が切れている */
    CERT_EXPIRED,
    /** 証明書が失効の一覧で止められている */
    CERT_REVOKED,
    /** アドオンの署名が、証明書の公開鍵で合わない（書き換えられた・別の鍵で署名された） */
    ADDON_SIGNATURE_INVALID,
    /** 証明書に、このアドオンを作ってよいと書かれていない／名前の決まりに合わない */
    ID_NOT_ALLOWED,
    /** 求めたアドオンと名前が違う（目録の `id` と中身の `id` が違う） */
    ID_MISMATCH,
    /** 受け持つ URL の先頭が決まりに合わない */
    PREFIX_NOT_ALLOWED,
    /** このアドオンの版は失効の一覧で止められている */
    ADDON_REVOKED,
    /** 入っている版より古い */
    DOWNGRADE,
    /** 本体が宣言していない権限を使おうとしている */
    PERMISSION_NOT_ALLOWED,
}

/**
 * アドオンを確かめる。インストール・アップデートのときと、読み込むたびに使う。
 *
 * 確かめること：
 * 1. 証明書の署名が、本体が信頼するルートの公開鍵で合う
 * 2. 証明書が期限の中にある（インストール・アップデートのときだけ。入っているものは期限が切れても動かす）
 * 3. 証明書・ルート・アドオンの版が失効の一覧に入っていない
 * 4. アドオンの名前が、証明書の「作ってよい」に入っている
 * 5. アドオンの署名が、証明書の公開鍵で合う（中身の SHA-256 の一覧に対して）
 * 6. アップデートのとき、版の番号が下がっていない
 * 7. 使う権限が、本体が宣言しているものの中にある
 *
 * 1 つでも合わなければ [Verdict.Rejected]。確かめずに通す道は作らない。
 */
class AddonVerifier(
    private val roots: List<TrustedRoot>,
    private val revocation: RevocationList = RevocationList.EMPTY,
    /** 本体が前もって宣言している受け口（例 `notification-access`） */
    private val allowedPermissions: Set<String>,
) {
    enum class Mode {
        /** インストール・アップデート：証明書の期限も確かめる */
        INSTALL,
        /** 入っているものを読み込む：期限は見ない（失効は見る） */
        LOAD,
    }

    fun verify(
        zipBytes: ByteArray,
        mode: Mode,
        today: LocalDate,
        expectedId: String? = null,
        installedVersionCode: Long? = null,
    ): Verdict {
        val pkg = try {
            AddonPackage.read(zipBytes)
        } catch (e: FormatException) {
            return reject(Reason.MALFORMED, e.message)
        } catch (e: java.util.zip.ZipException) {
            return reject(Reason.MALFORMED, "zip が壊れています：${e.message}")
        }
        return verify(pkg, mode, today, expectedId, installedVersionCode)
    }

    fun verify(
        pkg: AddonPackage,
        mode: Mode,
        today: LocalDate,
        expectedId: String? = null,
        installedVersionCode: Long? = null,
    ): Verdict {
        // 1. 証明書とルート
        val cert = try {
            DeveloperCert.parse(pkg.certBytes)
        } catch (e: FormatException) {
            return reject(Reason.MALFORMED, e.message)
        }
        val root = roots.firstOrNull { it.id == cert.issuedBy }
            ?: return reject(Reason.UNKNOWN_ROOT, "証明書を出したルート「${cert.issuedBy}」を、このアプリは信頼していません")
        if (root.fingerprint in revocation.roots) return reject(Reason.ROOT_REVOKED, "ルート「${root.id}」は止められています")
        if (!Crypto.verify(pkg.certBytes, pkg.certSig, root.publicKey)) {
            return reject(Reason.CERT_SIGNATURE_INVALID, "証明書の署名が、ルート「${root.id}」の公開鍵で合いません")
        }

        // 3. 証明書の失効
        if (cert.fingerprint in revocation.certs) return reject(Reason.CERT_REVOKED, "開発者「${cert.developer}」の証明書は止められています")

        // 2. 期限（インストール・アップデートのときだけ）
        if (mode == Mode.INSTALL) {
            if (today.isBefore(cert.notBefore)) return reject(Reason.CERT_NOT_YET_VALID, "証明書の期限は ${cert.notBefore} からです")
            if (today.isAfter(cert.notAfter)) return reject(Reason.CERT_EXPIRED, "証明書の期限は ${cert.notAfter} で切れています")
        }

        // 5. アドオンの署名（中身を読む前に確かめる）
        if (!Crypto.verify(pkg.digestText(), pkg.addonSig, cert.publicKey)) {
            return reject(Reason.ADDON_SIGNATURE_INVALID, "アドオンの署名が、開発者「${cert.developer}」の公開鍵で合いません")
        }

        val manifest = try {
            AddonManifest.parse(pkg.manifestBytes)
        } catch (e: FormatException) {
            return reject(Reason.MALFORMED, e.message)
        }

        // 4. 名前
        if (manifest.id !in cert.addons) return reject(Reason.ID_NOT_ALLOWED, "証明書に「${manifest.id}」を作ってよいと書かれていません")
        if (!idAllowed(manifest.id, root.official)) {
            return reject(
                Reason.ID_NOT_ALLOWED,
                if (root.official) "公式のアドオンの名前の決まりに合いません：${manifest.id}"
                else "ほかの開発者のアドオンの名前は「提供元.名前」の形にしてください：${manifest.id}",
            )
        }
        if (expectedId != null && manifest.id != expectedId) return reject(Reason.ID_MISMATCH, "「$expectedId」を求めましたが、中身は「${manifest.id}」でした")
        if (!prefixAllowed(manifest, root.official)) return reject(Reason.PREFIX_NOT_ALLOWED, "受け持つ URL「${manifest.prefixes.joinToString()}」は使えません")

        // 3. 版の失効
        if ("${manifest.id}@${manifest.versionCode}" in revocation.addons) {
            return reject(Reason.ADDON_REVOKED, "「${manifest.id}」の版 ${manifest.version} は止められています")
        }

        // 6. 版の番号
        if (installedVersionCode != null && manifest.versionCode < installedVersionCode) {
            return reject(Reason.DOWNGRADE, "入っている版（$installedVersionCode）より古い版（${manifest.versionCode}）です")
        }

        // 7. 権限
        val extra = manifest.permissions.filter { it !in allowedPermissions }
        if (extra.isNotEmpty()) return reject(Reason.PERMISSION_NOT_ALLOWED, "このアプリが用意していない権限です：${extra.joinToString()}")

        return Verdict.Accepted(manifest, cert, root)
    }

    private fun reject(reason: Reason, detail: String?) = Verdict.Rejected(reason, detail ?: reason.name)

    /**
     * 入っているアドオンに署名したルートと証明書（アップデートのとき、入れ替える前と後で比べるため）。
     * 証明書の署名だけを確かめ、期限と失効は見ない（止めたルートの版から、予備のルートの版へ移れるように）。
     * 信頼するルートで確かめられなければ null。
     */
    fun signerOf(zipBytes: ByteArray): Pair<TrustedRoot, DeveloperCert>? = try {
        val pkg = AddonPackage.read(zipBytes)
        val cert = DeveloperCert.parse(pkg.certBytes)
        roots.firstOrNull { it.id == cert.issuedBy }
            ?.takeIf { Crypto.verify(pkg.certBytes, pkg.certSig, it.publicKey) }
            ?.let { it to cert }
    } catch (e: Exception) {
        null
    }

    companion object {
        /**
         * アップデートを受けてよいか：入っている版と同じ開発者で、同じルートの署名のときだけ。
         * 公式のルート（主と予備）は同じ提供元なので、公式から公式へは受ける（主を止めて予備に移るため）。
         * ほかの開発者は、ルートの公開鍵の SHA-256 が同じときだけ（別の提供元が同じ名前のアドオンで入れ替えられないように）。
         */
        fun sameSigner(oldRoot: TrustedRoot, oldCert: DeveloperCert, newRoot: TrustedRoot, newCert: DeveloperCert): Boolean =
            oldCert.developer == newCert.developer &&
                (oldRoot.fingerprint == newRoot.fingerprint || (oldRoot.official && newRoot.official))

        private val OFFICIAL_ID = Regex("^[a-z][a-z0-9-]{1,31}$")
        private val THIRD_PARTY_ID = Regex("^[a-z][a-z0-9-]{0,31}(\\.[a-z][a-z0-9-]{0,31})+$")

        /** 本体が自分で受け持つ URL。アドオンは名乗れない */
        val RESERVED_PREFIXES = setOf("/health", "/addons", "/x")

        /**
         * 名前の決まり：公式は `tuneglance` のように点を含まない名前、
         * ほかの開発者は `example.weather` のように点を含む名前（公式の名前を名乗れないように）。
         */
        fun idAllowed(id: String, official: Boolean): Boolean =
            id.length <= 64 && if (official) OFFICIAL_ID.matches(id) else THIRD_PARTY_ID.matches(id)

        /** URL の先頭の決まり：ほかの開発者は `/x/<id>` の 1 つだけ。公式は `/x` と本体の URL 以外の 1 段の名前（重なりなし） */
        fun prefixAllowed(m: AddonManifest, official: Boolean): Boolean =
            if (official) m.prefixes.isNotEmpty() && m.prefixes.distinct().size == m.prefixes.size &&
                m.prefixes.all { Regex("^/[a-z][a-z0-9-]*$").matches(it) && it !in RESERVED_PREFIXES }
            else m.prefixes == listOf("/x/${m.id}")

        /**
         * 新しく取った失効の一覧を確かめて、前の一覧と合わせたものを返す。
         *
         * - 公式のルートのどれかで署名が合うこと。ただし、前の一覧で止めたルートの署名は受けない
         *   （漏れた鍵で「止めたこと」を取り消されないように）。
         * - 公式のルートを止められるのは、[officialRoots] の並びでそのルートより後ろのルート（予備）の署名だけ。
         *   予備の root-2 が署名した一覧で主の root-1 を止められるが、root-1 の署名で root-2 や root-1 自身は止められない
         *   （漏れた主の鍵で、予備の鍵を止められないように）。そういう一覧は丸ごと受けない。
         * - 通し番号が前の一覧より小さくないこと（古い一覧に戻されないように）。ただし、前の一覧に署名したルートを
         *   止めた（または止めてある）ときは比べない（漏れた鍵が大きな通し番号の一覧を出しても、予備の鍵の一覧を受けられるように）。
         * - 止めたものは取り消さない：前の一覧に入っていたものは、新しい一覧に無くても残す。
         *
         * 合わないときは null（前の一覧を使い続ける）。
         */
        fun acceptRevocation(json: ByteArray, sig: ByteArray, officialRoots: List<TrustedRoot>, previous: RevocationList): RevocationList? {
            val list = try {
                RevocationList.parse(json)
            } catch (e: FormatException) {
                return null
            }
            val official = officialRoots.filter { it.official }
            val signerIndex = official.indexOfFirst { it.id == list.signedBy }
            if (signerIndex < 0) return null
            val signer = official[signerIndex]
            if (signer.fingerprint in previous.roots) return null
            if (!Crypto.verify(json, sig, signer.publicKey)) return null
            // 公式のルートを止めるのは、後ろのルート（予備）の署名だけ
            val stopsOfficial = official.withIndex().filter { (_, r) -> r.fingerprint in list.roots }
            if (stopsOfficial.any { (i, _) -> i >= signerIndex }) return null
            val prevSigner = official.firstOrNull { it.id == previous.signedBy }
            val prevSignerStopped = prevSigner != null && (prevSigner.fingerprint in previous.roots || prevSigner.fingerprint in list.roots)
            if (!prevSignerStopped && list.seq < previous.seq) return null
            return list.copy(
                roots = (previous.roots + list.roots).distinct(),
                certs = (previous.certs + list.certs).distinct(),
                addons = (previous.addons + list.addons).distinct(),
            )
        }
    }
}
