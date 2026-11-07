package io.github.mrdorachan.evenhubbackend.addon.format

import java.security.KeyPair
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 署名の確かめの試験。正しいものが通ることと、[AddonVerifier] が確かめる 7 つが
 * それぞれ止まることを確かめる。鍵はすべてこの試験の中で作る使い捨てのもの。
 */
class AddonVerifierTest {

    private val today = LocalDate.of(2026, 11, 1)
    private val perms = setOf("notification-access", "package-names", "network")

    private val rootMain: KeyPair = Crypto.generateKeyPair()
    private val rootBackup: KeyPair = Crypto.generateKeyPair()
    private val dev: KeyPair = Crypto.generateKeyPair()

    private val roots = listOf(
        TrustedRoot("root-1", rootMain.public, official = true, publisher = "GlassPort"),
        TrustedRoot("root-2", rootBackup.public, official = true, publisher = "GlassPort"),
    )

    private fun cert(
        addons: List<String> = listOf("tuneglance", "hello"),
        key: KeyPair = dev,
        notBefore: LocalDate = LocalDate.of(2026, 10, 1),
        notAfter: LocalDate = LocalDate.of(2027, 10, 1),
        issuedBy: String = "root-1",
        rootKey: KeyPair = rootMain,
    ): Signing.Signed = Signing.issueCert(
        DeveloperCert("mrdorachan", "MrDorachan", key.public, addons, notBefore, notAfter, issuedBy),
        rootKey.private,
    )

    private fun manifest(
        id: String = "tuneglance",
        versionCode: Long = 2,
        prefix: String = "/media",
        permissions: List<String> = listOf("notification-access", "package-names"),
        prefixes: List<String> = listOf(prefix),
    ): ByteArray = AddonManifest(
        id = id, version = "1.1.0", versionCode = versionCode, minBackend = "1.0.0", prefixes = prefixes,
        entry = "io.github.mrdorachan.evenhubbackend.addon.tuneglance.TuneGlanceAddon",
        permissions = permissions,
        name = mapOf("en" to "TunePort", "ja" to "TunePort"),
        summary = mapOf("en" to "Sends the song playing to Tune Glance.", "ja" to "再生中の曲を、Tune Glance に送ります。"),
    ).toJson()

    private val dex = ByteArray(4096) { (it * 31 % 251).toByte() }

    private fun pkg(
        manifest: ByteArray = manifest(),
        dexBytes: ByteArray = dex,
        signed: Signing.Signed = cert(),
        devKey: KeyPair = dev,
    ): ByteArray = Signing.signAddon(manifest, dexBytes, signed, devKey.private, devKey.public).toZip()

    private fun verifier(revocation: RevocationList = RevocationList.EMPTY, r: List<TrustedRoot> = roots) =
        AddonVerifier(r, revocation, perms)

    private fun rejected(v: Verdict): Reason = assertIs<Verdict.Rejected>(v).reason

    // ── 通るもの ─────────────────────────────────────────────

    @Test fun `正しく署名したものは通る`() {
        val v = verifier().verify(pkg(), AddonVerifier.Mode.INSTALL, today, expectedId = "tuneglance", installedVersionCode = 1)
        val ok = assertIs<Verdict.Accepted>(v)
        assertEquals("tuneglance", ok.manifest.id)
        assertEquals("root-1", ok.root.id)
    }

    @Test fun `予備のルートで出した証明書も通る`() {
        val v = verifier().verify(pkg(signed = cert(issuedBy = "root-2", rootKey = rootBackup)), AddonVerifier.Mode.INSTALL, today)
        assertIs<Verdict.Accepted>(v)
    }

    @Test fun `同じ中身からは同じファイルができる`() {
        val c = cert()
        val a = Signing.signAddon(manifest(), dex, c, dev.private, dev.public)
        val zip1 = a.toZip()
        val zip2 = AddonPackage.read(zip1).toZip()
        assertTrue(zip1.contentEquals(zip2))
    }

    // ── 1. 証明書とルート ─────────────────────────────────────

    @Test fun `知らないルートの証明書は止まる`() {
        val stranger = Crypto.generateKeyPair()
        val v = verifier().verify(pkg(signed = cert(issuedBy = "root-9", rootKey = stranger)), AddonVerifier.Mode.INSTALL, today)
        assertEquals(Reason.UNKNOWN_ROOT, rejected(v))
    }

    @Test fun `ルートの名前を名乗っても、別の鍵で署名した証明書は止まる`() {
        val stranger = Crypto.generateKeyPair()
        val v = verifier().verify(pkg(signed = cert(issuedBy = "root-1", rootKey = stranger)), AddonVerifier.Mode.INSTALL, today)
        assertEquals(Reason.CERT_SIGNATURE_INVALID, rejected(v))
    }

    @Test fun `証明書を書き換えると止まる`() {
        // 作ってよいアドオンを勝手に増やす
        val c = cert()
        val text = String(c.json, Charsets.UTF_8).replace("\"hello\"", "\"hello\", \"weather\"")
        val forged = Signing.Signed(text.toByteArray(Charsets.UTF_8), c.sig)
        val p = AddonPackage(manifest(), dex, forged.json, forged.sig, Crypto.sign(AddonPackage.digestText(manifest(), dex), dev.private))
        assertEquals(Reason.CERT_SIGNATURE_INVALID, rejected(verifier().verify(p, AddonVerifier.Mode.INSTALL, today)))
    }

    @Test fun `自分で作ったルートで自分に証明書を出しても止まる`() {
        // 本体が信頼していないルートは、名前が同じでも公開鍵が違う
        val fakeRoot = Crypto.generateKeyPair()
        val fakeDev = Crypto.generateKeyPair()
        val c = cert(key = fakeDev, rootKey = fakeRoot)
        val v = verifier().verify(pkg(signed = c, devKey = fakeDev), AddonVerifier.Mode.INSTALL, today)
        assertEquals(Reason.CERT_SIGNATURE_INVALID, rejected(v))
    }

    // ── 2. 期限 ─────────────────────────────────────────────

    @Test fun `期限切れの証明書はインストールで止まるが、読み込みでは止まらない`() {
        val old = cert(notBefore = LocalDate.of(2025, 1, 1), notAfter = LocalDate.of(2026, 1, 1))
        assertEquals(Reason.CERT_EXPIRED, rejected(verifier().verify(pkg(signed = old), AddonVerifier.Mode.INSTALL, today)))
        assertIs<Verdict.Accepted>(verifier().verify(pkg(signed = old), AddonVerifier.Mode.LOAD, today))
    }

    @Test fun `期限の前の証明書はインストールで止まる`() {
        val future = cert(notBefore = LocalDate.of(2027, 1, 1), notAfter = LocalDate.of(2028, 1, 1))
        assertEquals(Reason.CERT_NOT_YET_VALID, rejected(verifier().verify(pkg(signed = future), AddonVerifier.Mode.INSTALL, today)))
    }

    // ── 3. 失効 ─────────────────────────────────────────────

    @Test fun `失効した証明書は、読み込みでも止まる`() {
        val rev = RevocationList(seq = 1, issued = today, signedBy = "root-1", certs = listOf(Crypto.fingerprint(dev.public)))
        assertEquals(Reason.CERT_REVOKED, rejected(verifier(rev).verify(pkg(), AddonVerifier.Mode.LOAD, today)))
    }

    @Test fun `失効した版は止まり、ほかの版は通る`() {
        val rev = RevocationList(seq = 1, issued = today, signedBy = "root-1", addons = listOf("tuneglance@2"))
        assertEquals(Reason.ADDON_REVOKED, rejected(verifier(rev).verify(pkg(), AddonVerifier.Mode.LOAD, today)))
        assertIs<Verdict.Accepted>(verifier(rev).verify(pkg(manifest = manifest(versionCode = 3)), AddonVerifier.Mode.LOAD, today))
    }

    @Test fun `失効したルートの証明書は止まる`() {
        val rev = RevocationList(seq = 1, issued = today, signedBy = "root-2", roots = listOf(Crypto.fingerprint(rootMain.public)))
        assertEquals(Reason.ROOT_REVOKED, rejected(verifier(rev).verify(pkg(), AddonVerifier.Mode.LOAD, today)))
    }

    // ── 4. 名前と URL ───────────────────────────────────────

    @Test fun `証明書に無いアドオンは止まる`() {
        // 署名の道具はこれを作らないので、手で組み立てる
        val c = cert(addons = listOf("hello"))
        val p = AddonPackage(manifest(), dex, c.json, c.sig, Crypto.sign(AddonPackage.digestText(manifest(), dex), dev.private))
        assertEquals(Reason.ID_NOT_ALLOWED, rejected(verifier().verify(p, AddonVerifier.Mode.INSTALL, today)))
        assertFailsWith<IllegalArgumentException> { Signing.signAddon(manifest(), dex, c, dev.private, dev.public) }
    }

    @Test fun `目録と中身の名前が違うと止まる`() {
        val v = verifier().verify(pkg(), AddonVerifier.Mode.INSTALL, today, expectedId = "hello")
        assertEquals(Reason.ID_MISMATCH, rejected(v))
    }

    @Test fun `ほかの開発者は公式の名前とURLを名乗れない`() {
        val exRoot = Crypto.generateKeyPair()
        val exDev = Crypto.generateKeyPair()
        val r = roots + TrustedRoot("example", exRoot.public, official = false, publisher = "Example Dev")
        // 公式の名前
        val c1 = cert(addons = listOf("tuneglance"), key = exDev, issuedBy = "example", rootKey = exRoot)
        assertEquals(Reason.ID_NOT_ALLOWED, rejected(verifier(r = r).verify(pkg(signed = c1, devKey = exDev), AddonVerifier.Mode.INSTALL, today)))
        // 名前は正しいが URL が公式のもの
        val c2 = cert(addons = listOf("example.weather"), key = exDev, issuedBy = "example", rootKey = exRoot)
        val m2 = manifest(id = "example.weather", prefix = "/media", permissions = listOf("network"))
        assertEquals(Reason.PREFIX_NOT_ALLOWED, rejected(verifier(r = r).verify(pkg(manifest = m2, signed = c2, devKey = exDev), AddonVerifier.Mode.INSTALL, today)))
        // 決まりどおり
        val m3 = manifest(id = "example.weather", prefix = "/x/example.weather", permissions = listOf("network"))
        val ok = verifier(r = r).verify(pkg(manifest = m3, signed = c2, devKey = exDev), AddonVerifier.Mode.INSTALL, today)
        assertEquals(false, assertIs<Verdict.Accepted>(ok).root.official)
    }

    @Test fun `公式でも本体のURLは名乗れない`() {
        val v = verifier().verify(pkg(manifest = manifest(prefix = "/health")), AddonVerifier.Mode.INSTALL, today)
        assertEquals(Reason.PREFIX_NOT_ALLOWED, rejected(v))
        val v2 = verifier().verify(pkg(manifest = manifest(prefixes = listOf("/media", "/addons"))), AddonVerifier.Mode.INSTALL, today)
        assertEquals(Reason.PREFIX_NOT_ALLOWED, rejected(v2))
    }

    @Test fun `公式は複数のURLを受け持てる（重なりは不可）`() {
        val ok = verifier().verify(pkg(manifest = manifest(prefixes = listOf("/media", "/device"))), AddonVerifier.Mode.INSTALL, today)
        assertEquals(listOf("/media", "/device"), assertIs<Verdict.Accepted>(ok).manifest.prefixes)
        val dup = verifier().verify(pkg(manifest = manifest(prefixes = listOf("/media", "/media"))), AddonVerifier.Mode.INSTALL, today)
        assertEquals(Reason.PREFIX_NOT_ALLOWED, rejected(dup))
        // 受け持つ URL が無いものは、署名の道具が作る前に止める
        val e = runCatching { pkg(manifest = manifest(prefixes = emptyList())) }.exceptionOrNull()
        assertIs<FormatException>(e)
    }

    @Test fun `prefix が 1 つの書き方も読める`() {
        val json = String(manifest()).replace(Regex("\"prefixes\":\\s*\\[\"/media\"\\]"), "\"prefix\": \"/media\"")
        check(json.contains("\"prefix\": \"/media\"")) { json }
        assertEquals(listOf("/media"), AddonManifest.parse(json.toByteArray()).prefixes)
    }

    // ── 5. アドオンの署名 ────────────────────────────────────

    @Test fun `コードを1バイト書き換えると止まる`() {
        val good = AddonPackage.read(pkg())
        val tampered = good.dexBytes.copyOf().also { it[100] = (it[100] + 1).toByte() }
        val p = AddonPackage(good.manifestBytes, tampered, good.certBytes, good.certSig, good.addonSig)
        assertEquals(Reason.ADDON_SIGNATURE_INVALID, rejected(verifier().verify(p, AddonVerifier.Mode.LOAD, today)))
    }

    @Test fun `マニフェストを書き換えると止まる`() {
        val good = AddonPackage.read(pkg())
        val m = String(good.manifestBytes, Charsets.UTF_8).replace("\"package-names\"", "\"package-names\", \"network\"").toByteArray()
        val p = AddonPackage(m, good.dexBytes, good.certBytes, good.certSig, good.addonSig)
        assertEquals(Reason.ADDON_SIGNATURE_INVALID, rejected(verifier().verify(p, AddonVerifier.Mode.LOAD, today)))
    }

    @Test fun `証明書と違う開発者の鍵で署名すると止まる`() {
        val other = Crypto.generateKeyPair()
        val c = cert()
        val p = AddonPackage(manifest(), dex, c.json, c.sig, Crypto.sign(AddonPackage.digestText(manifest(), dex), other.private))
        assertEquals(Reason.ADDON_SIGNATURE_INVALID, rejected(verifier().verify(p, AddonVerifier.Mode.INSTALL, today)))
    }

    @Test fun `署名の道具は、証明書と組でない鍵では署名しない`() {
        val other = Crypto.generateKeyPair()
        assertFailsWith<IllegalArgumentException> { Signing.signAddon(manifest(), dex, cert(), other.private, other.public) }
    }

    // ── 6. 版の番号 ─────────────────────────────────────────

    @Test fun `古い版へのアップデートは止まる`() {
        val v = verifier().verify(pkg(manifest = manifest(versionCode = 1)), AddonVerifier.Mode.INSTALL, today, installedVersionCode = 2)
        assertEquals(Reason.DOWNGRADE, rejected(v))
    }

    // ── 7. 権限 ─────────────────────────────────────────────

    @Test fun `本体が宣言していない権限を使うものは止まる`() {
        val v = verifier().verify(pkg(manifest = manifest(permissions = listOf("camera"))), AddonVerifier.Mode.INSTALL, today)
        assertEquals(Reason.PERMISSION_NOT_ALLOWED, rejected(v))
    }

    // ── ファイルの形 ─────────────────────────────────────────

    @Test fun `知らないファイルが入っていると止まる`() {
        val zip = java.io.ByteArrayOutputStream().also { out ->
            java.util.zip.ZipOutputStream(out).use { z ->
                val good = AddonPackage.read(pkg())
                for ((n, b) in listOf(
                    "manifest.json" to good.manifestBytes, "classes.dex" to good.dexBytes, "developer.cert.json" to good.certBytes,
                    "developer.cert.sig" to good.certSig, "addon.sig" to good.addonSig, "classes2.dex" to byteArrayOf(1, 2, 3),
                )) { z.putNextEntry(java.util.zip.ZipEntry(n)); z.write(b); z.closeEntry() }
            }
        }.toByteArray()
        assertEquals(Reason.MALFORMED, rejected(verifier().verify(zip, AddonVerifier.Mode.INSTALL, today)))
    }

    @Test fun `zipでないものは止まる`() {
        assertEquals(Reason.MALFORMED, rejected(verifier().verify("not a zip".toByteArray(), AddonVerifier.Mode.INSTALL, today)))
    }

    // ── 失効の一覧そのもの ───────────────────────────────────

    @Test fun `失効の一覧は公式のルートの署名が合うときだけ受け、止めたものは消えない`() {
        val l1 = RevocationList(seq = 1, issued = today, signedBy = "root-1", certs = listOf("aa"))
        val s1 = Signing.signRevocation(l1, rootMain.private)
        val got1 = assertNotNull(AddonVerifier.acceptRevocation(s1.json, s1.sig, roots, RevocationList.EMPTY))
        assertEquals(listOf("aa"), got1.certs)

        // 書き換えたものは受けない
        val forged = String(s1.json, Charsets.UTF_8).replace("\"aa\"", "\"bb\"").toByteArray()
        assertNull(AddonVerifier.acceptRevocation(forged, s1.sig, roots, RevocationList.EMPTY))

        // 古い通し番号は受けない
        val l0 = RevocationList(seq = 0, issued = today, signedBy = "root-1")
        val s0 = Signing.signRevocation(l0, rootMain.private)
        assertNull(AddonVerifier.acceptRevocation(s0.json, s0.sig, roots, got1))

        // 新しい一覧に無くても、前に止めたものは残る
        val l2 = RevocationList(seq = 2, issued = today, signedBy = "root-1", certs = listOf("cc"))
        val s2 = Signing.signRevocation(l2, rootMain.private)
        assertEquals(listOf("aa", "cc"), assertNotNull(AddonVerifier.acceptRevocation(s2.json, s2.sig, roots, got1)).certs)
    }

    @Test fun `主のルートが漏れたら予備で止め、そのあとは主の署名の一覧を受けない`() {
        val stop = RevocationList(seq = 5, issued = today, signedBy = "root-2", roots = listOf(Crypto.fingerprint(rootMain.public)))
        val s = Signing.signRevocation(stop, rootBackup.private)
        val after = assertNotNull(AddonVerifier.acceptRevocation(s.json, s.sig, roots, RevocationList.EMPTY))

        // 漏れた主の鍵で「止めたこと」を消した一覧を作っても受けない
        val undo = RevocationList(seq = 6, issued = today, signedBy = "root-1")
        val su = Signing.signRevocation(undo, rootMain.private)
        assertNull(AddonVerifier.acceptRevocation(su.json, su.sig, roots, after))
    }

    @Test fun `漏れた主のルートで、予備のルートや主のルート自身は止められない`() {
        val stopBackup = RevocationList(seq = 1, issued = today, signedBy = "root-1", roots = listOf(Crypto.fingerprint(rootBackup.public)))
        val s1 = Signing.signRevocation(stopBackup, rootMain.private)
        assertNull(AddonVerifier.acceptRevocation(s1.json, s1.sig, roots, RevocationList.EMPTY))

        val stopSelf = RevocationList(seq = 1, issued = today, signedBy = "root-1", roots = listOf(Crypto.fingerprint(rootMain.public)))
        val s2 = Signing.signRevocation(stopSelf, rootMain.private)
        assertNull(AddonVerifier.acceptRevocation(s2.json, s2.sig, roots, RevocationList.EMPTY))

        // 予備のルートも、自分自身は止められない
        val backupSelf = RevocationList(seq = 1, issued = today, signedBy = "root-2", roots = listOf(Crypto.fingerprint(rootBackup.public)))
        val s3 = Signing.signRevocation(backupSelf, rootBackup.private)
        assertNull(AddonVerifier.acceptRevocation(s3.json, s3.sig, roots, RevocationList.EMPTY))

        // ほかの開発者のルート（公式でないもの）は、主のルートの署名でも止められる
        val other = Crypto.fingerprint(Crypto.generateKeyPair().public)
        val stopOther = RevocationList(seq = 1, issued = today, signedBy = "root-1", roots = listOf(other))
        val s4 = Signing.signRevocation(stopOther, rootMain.private)
        assertEquals(listOf(other), assertNotNull(AddonVerifier.acceptRevocation(s4.json, s4.sig, roots, RevocationList.EMPTY)).roots)
    }

    @Test fun `漏れた主のルートが大きな通し番号の一覧を出しても、予備のルートで止められる`() {
        val huge = RevocationList(seq = 1_000_000, issued = today, signedBy = "root-1", certs = listOf("aa"))
        val sh = Signing.signRevocation(huge, rootMain.private)
        val prev = assertNotNull(AddonVerifier.acceptRevocation(sh.json, sh.sig, roots, RevocationList.EMPTY))

        val stop = RevocationList(seq = 2, issued = today, signedBy = "root-2", roots = listOf(Crypto.fingerprint(rootMain.public)))
        val ss = Signing.signRevocation(stop, rootBackup.private)
        val after = assertNotNull(AddonVerifier.acceptRevocation(ss.json, ss.sig, roots, prev))
        assertEquals(listOf(Crypto.fingerprint(rootMain.public)), after.roots)
        assertEquals(listOf("aa"), after.certs)
        assertEquals(2, after.seq)

        // 予備のルートの一覧どうしは、通し番号を比べる
        val older = RevocationList(seq = 1, issued = today, signedBy = "root-2")
        val so = Signing.signRevocation(older, rootBackup.private)
        assertNull(AddonVerifier.acceptRevocation(so.json, so.sig, roots, after))
    }

    // ── アップデートの提供元 ─────────────────────────────────

    @Test fun `アップデートは同じ開発者・同じ提供元のときだけ受ける`() {
        val v = verifier()
        val (oldRoot, oldCert) = assertNotNull(v.signerOf(pkg()))
        // 同じ証明書
        val same = assertIs<Verdict.Accepted>(v.verify(pkg(manifest = manifest(versionCode = 3)), AddonVerifier.Mode.INSTALL, today))
        assertTrue(AddonVerifier.sameSigner(oldRoot, oldCert, same.root, same.cert))
        // 公式の主から予備へ（同じ開発者）
        val viaBackup = assertIs<Verdict.Accepted>(
            v.verify(pkg(manifest = manifest(versionCode = 3), signed = cert(issuedBy = "root-2", rootKey = rootBackup)), AddonVerifier.Mode.INSTALL, today),
        )
        assertTrue(AddonVerifier.sameSigner(oldRoot, oldCert, viaBackup.root, viaBackup.cert))
        // 開発者が違う
        val otherDev = Crypto.generateKeyPair()
        val c2 = Signing.issueCert(
            DeveloperCert("someone", "Someone", otherDev.public, listOf("tuneglance"), LocalDate.of(2026, 10, 1), LocalDate.of(2027, 10, 1), "root-1"),
            rootMain.private,
        )
        val byOther = assertIs<Verdict.Accepted>(v.verify(pkg(manifest = manifest(versionCode = 3), signed = c2, devKey = otherDev), AddonVerifier.Mode.INSTALL, today))
        assertEquals(false, AddonVerifier.sameSigner(oldRoot, oldCert, byOther.root, byOther.cert))
    }

    @Test fun `ほかの開発者のアドオンは、別の提供元のルートの版で入れ替えられない`() {
        val exRoot = Crypto.generateKeyPair()
        val evilRoot = Crypto.generateKeyPair()
        val exDev = Crypto.generateKeyPair()
        val r = roots + TrustedRoot("example", exRoot.public, official = false, publisher = "Example Dev") +
            TrustedRoot("evil", evilRoot.public, official = false, publisher = "Evil")
        val m = manifest(id = "example.weather", prefix = "/x/example.weather", permissions = listOf("network"))
        val c1 = cert(addons = listOf("example.weather"), key = exDev, issuedBy = "example", rootKey = exRoot)
        val c2 = cert(addons = listOf("example.weather"), key = exDev, issuedBy = "evil", rootKey = evilRoot)
        val v = verifier(r = r)
        val (oldRoot, oldCert) = assertNotNull(v.signerOf(pkg(manifest = m, signed = c1, devKey = exDev)))
        val evil = assertIs<Verdict.Accepted>(v.verify(pkg(manifest = m, signed = c2, devKey = exDev), AddonVerifier.Mode.INSTALL, today))
        assertEquals(false, AddonVerifier.sameSigner(oldRoot, oldCert, evil.root, evil.cert))
        val again = assertIs<Verdict.Accepted>(v.verify(pkg(manifest = m, signed = c1, devKey = exDev), AddonVerifier.Mode.INSTALL, today))
        assertTrue(AddonVerifier.sameSigner(oldRoot, oldCert, again.root, again.cert))
    }

    @Test fun `入っている版の署名者は、期限切れでも分かり、知らないルートなら分からない`() {
        val old = cert(notBefore = LocalDate.of(2025, 1, 1), notAfter = LocalDate.of(2026, 1, 1))
        assertEquals("root-1", assertNotNull(verifier().signerOf(pkg(signed = old))).first.id)
        val stranger = Crypto.generateKeyPair()
        assertNull(verifier().signerOf(pkg(signed = cert(issuedBy = "root-1", rootKey = stranger))))
        assertNull(verifier().signerOf("not a zip".toByteArray()))
    }
}
