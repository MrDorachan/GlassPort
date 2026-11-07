package io.github.mrdorachan.evenhubbackend.addon.format

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CryptoTest {

    @Test fun `秘密鍵で署名し、組の公開鍵で確かめられる`() {
        val k = Crypto.generateKeyPair()
        val data = "hello".toByteArray()
        val sig = Crypto.sign(data, k.private)
        assertTrue(Crypto.verify(data, sig, k.public))
        assertFalse(Crypto.verify("hellp".toByteArray(), sig, k.public))
        assertFalse(Crypto.verify(data, sig, Crypto.generateKeyPair().public))
        assertFalse(Crypto.verify(data, byteArrayOf(1, 2, 3), k.public))
    }

    @Test fun `公開鍵は文字にして戻せ、公開鍵の SHA-256 は変わらない`() {
        val k = Crypto.generateKeyPair()
        val back = Crypto.decodePublicKey(Crypto.encodePublicKey(k.public))
        assertEquals(Crypto.fingerprint(k.public), Crypto.fingerprint(back))
        assertEquals(64, Crypto.fingerprint(k.public).length)
        assertEquals(16, Crypto.displayFingerprint(Crypto.fingerprint(k.public)).split(" ").size)
    }

    @Test fun `秘密鍵のファイルはパスワードで開け、違うパスワードでは開けない`() {
        val k = Crypto.generateKeyPair()
        // 試験では繰り返しの回数を減らす（本番は 600,000 回）
        val pem = Crypto.encryptPrivateKey(k.private, "correct horse".toCharArray(), iterations = 1000)
        assertTrue(pem.startsWith("-----BEGIN ENCRYPTED PRIVATE KEY-----"))
        val back = Crypto.decryptPrivateKey(pem, "correct horse".toCharArray())
        val data = "x".toByteArray()
        assertTrue(Crypto.verify(data, Crypto.sign(data, back), k.public))
        assertFailsWith<Crypto.WrongPasswordException> { Crypto.decryptPrivateKey(pem, "wrong".toCharArray()) }
    }

    @Test fun `JSONを読み書きできる`() {
        val m = MiniJson.parseObject("""{"a": "x\"y\\z\u3042", "n": 12, "l": ["p", "q"], "o": {"b": true, "c": null}}""")
        assertEquals("x\"y\\zあ", m["a"])
        assertEquals(12L, m["n"])
        assertEquals(m, MiniJson.parseObject(MiniJson.write(m)))
        assertFailsWith<MiniJson.ParseException> { MiniJson.parse("""{"a": 1, "a": 2}""") }
        assertFailsWith<MiniJson.ParseException> { MiniJson.parse("""{"a": 1} x""") }
    }
}
