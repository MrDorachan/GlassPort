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
 * action が `ask:allow`・`ask:deny` のときは、確認待ち（AddonAsk）に答える。`json` に確認待ちの id を渡す。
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
        if (emulator && id == "@pc" && action != null) {
            pcAction(action, raw?.let { if (it.startsWith("b64:")) String(Base64.decode(it.substring(4), Base64.DEFAULT)) else it } ?: "{}")
            finish()
            return
        }
        val addon = id?.let { AddonRegistry.running(this, it)?.addon }
        if (emulator && addon != null && action != null && raw != null) {
            val json = if (raw.startsWith("b64:")) String(Base64.decode(raw.substring(4), Base64.DEFAULT)) else raw
            if (action == "ask:allow" || action == "ask:deny") {
                addon.answer(json, action == "ask:allow")
            } else {
                val r = addon.submit(null, action, FormValues(mapOf("json" to json)))
                if (r is FormResult.Error) Log.w("DebugSubmit", r.message)
            }
        } else if (addon == null) {
            Log.w("DebugSubmit", "add-on $id is not running")
        }
        finish()
    }
}

/**
 * 本体の PC 連携の試験の入口（addon が `@pc`）。結果は logcat の「pc-test: <操作>: ok|ng …」。
 *   pair {"code"} ・ unlink ・ keep {"addon","keep"}
 */
private fun DebugSubmitActivity.pcAction(action: String, json: String) {
    val ctx = applicationContext
    val j = runCatching { org.json.JSONObject(json) }.getOrDefault(org.json.JSONObject())
    kotlin.concurrent.thread {
        val r = runCatching {
            when (action) {
                "pair" -> "ok " + io.github.mrdorachan.evenhubbackend.pc.PcConnection.pair(ctx, j.optString("code"), "Emulator").pcName
                "unlink" -> { io.github.mrdorachan.evenhubbackend.pc.PcConnection.unlink(ctx); "ok" }
                "keep" -> { io.github.mrdorachan.evenhubbackend.pc.PcOffers.setKeep(ctx, j.optString("addon"), j.optString("keep")); "ok" }
                else -> "ng unsupported"
            }
        }.getOrElse { "ng " + ((it as? io.github.mrdorachan.evenhubbackend.pc.PcConnection.Failure)?.reason ?: it.javaClass.simpleName) }
        Log.i("DebugSubmit", "pc-test: $action: $r")
    }
}

/** エミュレーターの中で動いているか（試験用の入口は、エミュレーターの中でだけ受け付ける） */
internal fun isEmulator(): Boolean =
    android.os.Build.HARDWARE in setOf("ranchu", "goldfish") || android.os.Build.FINGERPRINT.startsWith("generic")
