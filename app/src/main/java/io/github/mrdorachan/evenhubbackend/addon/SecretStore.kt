package io.github.mrdorachan.evenhubbackend.addon

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * アドオンの秘密の保存場所（[io.github.mrdorachan.evenhubbackend.addon.sdk.AddonHost.secrets]）。
 *
 * アドオンごとに、キーと値を 1 つの JSON にして Android Keystore の AES-GCM の鍵で暗号化し、
 * バックアップされないフォルダ（noBackupFilesDir/addon-secrets/）に置く。鍵は端末の外に出せないので、
 * ファイルだけを持ち出しても読めない。
 */
object SecretStore {
    private const val KEY_ALIAS = "addon_secrets_v1"
    private val cache = HashMap<String, MutableMap<String, String>>()

    private fun file(ctx: Context, id: String) = File(File(ctx.noBackupFilesDir, "addon-secrets").apply { mkdirs() }, "$id.enc")

    @Synchronized
    private fun load(ctx: Context, id: String): MutableMap<String, String> {
        cache[id]?.let { return it }
        val f = file(ctx, id)
        val map = HashMap<String, String>()
        if (f.isFile) {
            try {
                val j = JSONObject(String(Crypt.decrypt(KEY_ALIAS, f.readBytes()), Charsets.UTF_8))
                j.keys().forEach { k -> map[k] = j.getString(k) }
            } catch (e: Exception) {
                Log.w("SecretStore", "cannot read secrets of $id", e) // 鍵が消えた等：無いものとして扱う
            }
        }
        cache[id] = map
        return map
    }

    @Synchronized
    fun get(ctx: Context, id: String, key: String): String? = load(ctx, id)[key]

    @Synchronized
    fun put(ctx: Context, id: String, key: String, value: String?) {
        val map = load(ctx, id)
        if (value == null) map.remove(key) else map[key] = value
        val json = JSONObject(map as Map<*, *>).toString().toByteArray(Charsets.UTF_8)
        val f = file(ctx, id)
        val tmp = File(f.parentFile, "${f.name}.tmp")
        tmp.writeBytes(Crypt.encrypt(KEY_ALIAS, json))
        tmp.renameTo(f)
    }

    /** アンインストールのとき */
    @Synchronized
    fun remove(ctx: Context, id: String) {
        cache.remove(id)
        file(ctx, id).delete()
    }
}

/** Android Keystore の AES-GCM（先頭 12 バイトが IV、残りが暗号文） */
internal object Crypt {
    private fun key(alias: String): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    fun encrypt(alias: String, plain: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key(alias))
        return c.iv + c.doFinal(plain)
    }

    fun decrypt(alias: String, data: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(alias), GCMParameterSpec(128, data, 0, 12))
        return c.doFinal(data, 12, data.size - 12)
    }
}
