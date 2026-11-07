package io.github.mrdorachan.evenhubbackend.addon

import android.app.Activity
import android.os.Bundle
import android.util.Base64
import android.util.Log
import io.github.mrdorachan.evenhubbackend.addon.sdk.FormResult
import io.github.mrdorachan.evenhubbackend.addon.sdk.FormValues

/**
 * 試験用（debug 版にだけ入る。src/debug）：adb から、動いているアドオンの設定の画面の操作（submit）を呼ぶ。
 *   adb shell am start -n <パッケージ>/.addon.DebugSubmitActivity --es addon <id> --es action <操作> --es json 'b64:<JSON を base64>'
 * 値は `json` の 1 つだけを渡す（アドオンの試験で、設定を画面を押さずに入れるため）。
 * 公開する版（release）には含まれない。
 */
class DebugSubmitActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 実機に debug 版を入れることもあるので、エミュレーターの中でだけ受け付ける
        // （ほかのアプリからアドオンの設定を書き換えられないように）
        val emulator = isEmulator()
        val id = intent.getStringExtra("addon")
        val action = intent.getStringExtra("action")
        val raw = intent.getStringExtra("json")
        val addon = id?.let { AddonRegistry.running(this, it)?.addon }
        if (emulator && addon != null && action != null && raw != null) {
            val json = if (raw.startsWith("b64:")) String(Base64.decode(raw.substring(4), Base64.DEFAULT)) else raw
            val r = addon.submit(null, action, FormValues(mapOf("json" to json)))
            if (r is FormResult.Error) Log.w("DebugSubmit", r.message)
        } else if (addon == null) {
            Log.w("DebugSubmit", "add-on $id is not running")
        }
        finish()
    }
}

/** エミュレーターの中で動いているか（試験用の入口は、エミュレーターの中でだけ受け付ける） */
internal fun isEmulator(): Boolean =
    android.os.Build.HARDWARE in setOf("ranchu", "goldfish") || android.os.Build.FINGERPRINT.startsWith("generic")
