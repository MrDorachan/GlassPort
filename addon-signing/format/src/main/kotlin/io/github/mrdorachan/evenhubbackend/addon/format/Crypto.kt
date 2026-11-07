package io.github.mrdorachan.evenhubbackend.addon.format

import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.EncryptedPrivateKeyInfo
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.PBEParameterSpec

/**
 * 署名の計算。すべて Java の標準（java.security）だけで書く。
 *
 * - 鍵：ECDSA の P-256（secp256r1）。Android のすべての版と、PC の Java で使える。
 * - 署名：SHA256withECDSA。結果は DER の形のバイト列。
 * - 公開鍵の受け渡し：X.509 の SubjectPublicKeyInfo（DER）を Base64 にした 1 行の文字列。
 * - 公開鍵の SHA-256：公開鍵の DER の SHA-256。人に見せるときは 4 文字ずつ区切った 16 進数。
 */
object Crypto {

    private const val CURVE = "secp256r1"
    private const val SIG_ALG = "SHA256withECDSA"

    fun generateKeyPair(random: SecureRandom = SecureRandom()): KeyPair =
        KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec(CURVE), random) }.generateKeyPair()

    fun sign(data: ByteArray, key: PrivateKey): ByteArray =
        Signature.getInstance(SIG_ALG).run {
            initSign(key)
            update(data)
            sign()
        }

    /** 署名が合えば true。署名の形が壊れているときも false（例外にしない） */
    fun verify(data: ByteArray, signature: ByteArray, key: PublicKey): Boolean =
        try {
            Signature.getInstance(SIG_ALG).run {
                initVerify(key)
                update(data)
                verify(signature)
            }
        } catch (e: java.security.SignatureException) {
            false
        }

    fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

    fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    fun encodePublicKey(key: PublicKey): String = Base64.getEncoder().encodeToString(key.encoded)

    fun decodePublicKey(text: String): PublicKey {
        val der = try {
            Base64.getDecoder().decode(text.trim())
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException("公開鍵が Base64 ではありません", e)
        }
        val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(der))
        // P-256 以外の鍵は受けない
        val params = (key as java.security.interfaces.ECPublicKey).params
        require(params.curve.field.fieldSize == 256) { "P-256 の公開鍵ではありません" }
        return key
    }

    /** 公開鍵の SHA-256（16 進数、区切りなし、小文字）。失効の一覧などで使う */
    fun fingerprint(key: PublicKey): String = hex(sha256(key.encoded))

    /** 人に見せる形：大文字で 4 文字ずつ区切る（例 `3A7F 1C90 …`） */
    fun displayFingerprint(fp: String): String = fp.uppercase().chunked(4).joinToString(" ")

    // ── 秘密鍵のファイル ─────────────────────────────────────────────

    private const val PBE_ALG = "PBEWithHmacSHA256AndAES_256"

    /** PBKDF2 の繰り返しの回数（2023 年の OWASP の目安は SHA-256 で 600,000 回） */
    const val PBE_ITERATIONS = 600_000

    /**
     * 秘密鍵を、パスワードで暗号化した PKCS#8（PEM の `ENCRYPTED PRIVATE KEY`）にする。
     * OpenSSL でも読める標準の形（PBES2・PBKDF2-HMAC-SHA256・AES-256-CBC）。
     */
    fun encryptPrivateKey(
        key: PrivateKey,
        password: CharArray,
        iterations: Int = PBE_ITERATIONS,
        random: SecureRandom = SecureRandom(),
    ): String {
        val salt = ByteArray(16).also { random.nextBytes(it) }
        val iv = ByteArray(16).also { random.nextBytes(it) }
        val pbeKey = SecretKeyFactory.getInstance(PBE_ALG).generateSecret(PBEKeySpec(password))
        val cipher = Cipher.getInstance(PBE_ALG)
        cipher.init(Cipher.ENCRYPT_MODE, pbeKey, PBEParameterSpec(salt, iterations, IvParameterSpec(iv)))
        val encrypted = cipher.doFinal(key.encoded)
        // 暗号の名前のままでは EncryptedPrivateKeyInfo が形を引けないので、標準の名前「PBES2」の形に入れ直す
        val params = java.security.AlgorithmParameters.getInstance("PBES2").apply { init(cipher.parameters.encoded) }
        val info = EncryptedPrivateKeyInfo(params, encrypted)
        return pem("ENCRYPTED PRIVATE KEY", info.encoded)
    }

    class WrongPasswordException : Exception("パスワードが違うか、鍵のファイルが壊れています")

    fun decryptPrivateKey(pemText: String, password: CharArray): PrivateKey {
        val der = unpem("ENCRYPTED PRIVATE KEY", pemText)
        val info = EncryptedPrivateKeyInfo(der)
        val pbeKey = SecretKeyFactory.getInstance(PBE_ALG).generateSecret(PBEKeySpec(password))
        val cipher = Cipher.getInstance(PBE_ALG)
        cipher.init(Cipher.DECRYPT_MODE, pbeKey, info.algParameters)
        val spec: PKCS8EncodedKeySpec = try {
            info.getKeySpec(cipher)
        } catch (e: java.security.GeneralSecurityException) {
            throw WrongPasswordException()
        }
        return KeyFactory.getInstance("EC").generatePrivate(spec)
    }

    private fun pem(label: String, der: ByteArray): String {
        val b64 = Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(der)
        return "-----BEGIN $label-----\n$b64\n-----END $label-----\n"
    }

    private fun unpem(label: String, text: String): ByteArray {
        val begin = "-----BEGIN $label-----"
        val end = "-----END $label-----"
        val a = text.indexOf(begin)
        val b = text.indexOf(end)
        require(a >= 0 && b > a) { "$label の PEM ではありません" }
        return Base64.getMimeDecoder().decode(text.substring(a + begin.length, b))
    }
}
