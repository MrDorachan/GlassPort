package io.github.mrdorachan.evenhubbackend.addon.format

import java.security.PrivateKey
import java.security.PublicKey
import java.time.LocalDate

/** 署名を作る側（PC の道具）の計算。確かめる側は [AddonVerifier] */
object Signing {

    /** 署名付きの文書（JSON のバイト列と、その署名） */
    class Signed(val json: ByteArray, val sig: ByteArray)

    /** ルート鍵で、開発者の証明書を出す */
    fun issueCert(cert: DeveloperCert, rootKey: PrivateKey): Signed {
        val json = cert.toJson()
        return Signed(json, Crypto.sign(json, rootKey))
    }

    /** ルート鍵で、失効の一覧に署名する */
    fun signRevocation(list: RevocationList, rootKey: PrivateKey): Signed {
        val json = list.toJson()
        return Signed(json, Crypto.sign(json, rootKey))
    }

    /**
     * 開発者の鍵で、アドオンに署名して `.addon` の中身を作る。
     * 証明書の公開鍵と [developerKey] が組でないときは、作る前に止める（出してから入らないことに気づかないように）。
     */
    fun signAddon(
        manifest: ByteArray,
        dex: ByteArray,
        cert: Signed,
        developerKey: PrivateKey,
        developerPublicKey: PublicKey,
    ): AddonPackage {
        val parsedCert = DeveloperCert.parse(cert.json)
        require(Crypto.fingerprint(parsedCert.publicKey) == Crypto.fingerprint(developerPublicKey)) {
            "この証明書は、この開発者の鍵のものではありません"
        }
        val m = AddonManifest.parse(manifest)
        require(m.id in parsedCert.addons) { "証明書に、このアドオン（${m.id}）を作ってよいと書かれていません" }
        val digest = AddonPackage.digestText(manifest, dex)
        val sig = Crypto.sign(digest, developerKey)
        require(Crypto.verify(digest, sig, developerPublicKey)) { "この秘密鍵と公開鍵は組ではありません" }
        return AddonPackage(manifest, dex, cert.json, cert.sig, sig)
    }

    /** 失効の一覧に 1 件足した新しい一覧（通し番号を 1 つ上げる） */
    fun nextRevocation(
        current: RevocationList,
        signedBy: String,
        today: LocalDate,
        addRoot: String? = null,
        addCert: String? = null,
        addAddon: String? = null,
    ): RevocationList = current.copy(
        seq = current.seq + 1,
        issued = today,
        signedBy = signedBy,
        roots = (current.roots + listOfNotNull(addRoot)).distinct(),
        certs = (current.certs + listOfNotNull(addCert)).distinct(),
        addons = (current.addons + listOfNotNull(addAddon)).distinct(),
    )
}
