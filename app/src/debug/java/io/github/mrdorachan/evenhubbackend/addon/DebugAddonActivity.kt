package io.github.mrdorachan.evenhubbackend.addon

import android.app.Activity
import android.os.Bundle
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 試験用（debug 版にだけ入る。src/debug）：PC から送った `.addon` を入れる入口。
 *
 *   adb push x.addon /data/local/tmp/x.addon
 *   adb shell "run-as <パッケージ> sh -c 'mkdir -p files/addon-inbox && cat /data/local/tmp/x.addon > files/addon-inbox/x.addon'"
 *   adb shell am start -n <パッケージ>/.addon.DebugAddonActivity --es cmd install
 *
 * - `cmd`：`install`（addon-inbox の .addon をすべて入れる）・`remove`（`--es id <id>`）・`reload`・
 *   `catalog`（目録の場所を `--es url http://10.0.2.2:8000/` に切り替えて取り直す。`--es url default` で同梱の試験用の目録に戻す）・
 *   `refresh`（目録と失効の一覧を取り直す）
 * - 結果は `files/addon-inbox/result.json`（run-as で読む）と logcat（タグ DebugAddon）。
 *
 * addon-inbox には run-as（USB デバッグで PC からつないだときだけ使える）でしか書けないので、
 * ほかのアプリがこの入口を呼んでも、PC から送ったもの以外は入らない。
 * 入れるときも、ふだんと同じく署名をすべて確かめる（確かめずに入れる道は作らない）。
 * エミュレーターの中でだけ受け付ける。
 */
class DebugAddonActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 実機に debug 版を入れることもあるので、エミュレーターの中でだけ受け付ける（DebugSubmitActivity と同じ）
        if (!isEmulator()) {
            Log.w("DebugAddon", "not an emulator")
            finish()
            return
        }
        val inbox = File(filesDir, "addon-inbox").apply { mkdirs() }
        val results = JSONArray()
        when (intent.getStringExtra("cmd") ?: "install") {
            "install" -> inbox.listFiles().orEmpty().filter { it.name.endsWith(".addon") }.sortedBy { it.name }.forEach { f ->
                val r = AddonStore.install(this, f.readBytes())
                f.delete()
                results.put(
                    when (r) {
                        is AddonStore.Result.Ok -> JSONObject().put("file", f.name).put("ok", true)
                            .put("id", r.manifest.id).put("versionCode", r.manifest.versionCode)
                        is AddonStore.Result.Rejected -> JSONObject().put("file", f.name).put("ok", false)
                            .put("reason", r.reason).put("detail", r.detail)
                    },
                )
            }
            "remove" -> {
                val id = intent.getStringExtra("id") ?: ""
                results.put(JSONObject().put("remove", id).put("ok", AddonStore.remove(this, id)))
            }
            "reload" -> results.put(JSONObject().put("reload", true).put("ok", true))
            "catalog", "refresh" -> {
                if (intent.getStringExtra("cmd") == "catalog") {
                    CatalogClient.setBaseUrl(this, intent.getStringExtra("url")?.takeIf { it != "default" })
                }
                // ネットワークは画面の処理の外で
                Thread {
                    val r = try {
                        val c = CatalogClient.refresh(this)
                        JSONObject().put("catalog", CatalogClient.baseUrl(this)).put("ok", true).put("addons", c.addons.size)
                    } catch (e: Exception) {
                        JSONObject().put("catalog", CatalogClient.baseUrl(this)).put("ok", false).put("detail", e.message)
                    }
                    File(inbox, "result.json").writeText(JSONArray().put(r).toString(2))
                    Log.i("DebugAddon", r.toString())
                    runOnUiThread { finish() }
                }.start()
                return
            }
        }
        AddonRegistry.reload(this)
        File(inbox, "result.json").writeText(results.toString(2))
        Log.i("DebugAddon", results.toString())
        finish()
    }
}
