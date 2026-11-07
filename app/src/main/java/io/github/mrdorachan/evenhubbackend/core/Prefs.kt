package io.github.mrdorachan.evenhubbackend.core

import android.content.Context

/** 設定（SharedPreferences） */
object Prefs {
    private const val NAME = "backend_prefs"
    private const val KEY_BRIDGE_ENABLED = "bridge_enabled"

    private fun prefs(ctx: Context) =
        ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    /** ブリッジ全体のスイッチ（再起動しても覚えている） */
    fun bridgeEnabled(ctx: Context): Boolean =
        prefs(ctx).getBoolean(KEY_BRIDGE_ENABLED, false)

    fun setBridgeEnabled(ctx: Context, value: Boolean) =
        prefs(ctx).edit().putBoolean(KEY_BRIDGE_ENABLED, value).apply()

    private const val KEY_SETUP_DONE = "setup_done"

    /** 最初の案内を終えたか */
    fun setupDone(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_SETUP_DONE, false)

    fun setSetupDone(ctx: Context, value: Boolean) =
        prefs(ctx).edit().putBoolean(KEY_SETUP_DONE, value).apply()

    private const val KEY_TOKEN = "token"

    /**
     * 鍵（トークン）。書き込み・操作のリクエスト（GET 以外）は、これを付けた
     * リクエストだけ受け付ける。初めて使うときに作る。
     */
    @Synchronized
    fun token(ctx: Context): String =
        prefs(ctx).getString(KEY_TOKEN, null) ?: newToken(ctx)

    /** 鍵を作り直す（前の鍵は使えなくなる） */
    @Synchronized
    fun newToken(ctx: Context): String {
        val bytes = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
        val t = bytes.joinToString("") { "%02x".format(it) }
        prefs(ctx).edit().putString(KEY_TOKEN, t).apply()
        return t
    }
}
