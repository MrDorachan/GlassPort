package io.github.mrdorachan.testaddon

import io.github.mrdorachan.evenhubbackend.addon.sdk.Addon
import io.github.mrdorachan.evenhubbackend.addon.sdk.AddonHost
import io.github.mrdorachan.evenhubbackend.addon.sdk.AddonRequest
import io.github.mrdorachan.evenhubbackend.addon.sdk.AddonResponse
import org.json.JSONObject

/**
 * 試験用のアドオン。
 *
 *   GET  /hello        -> {"ok":true,"addon":"hello","message":"hello from add-on","count":N}
 *   POST /hello/count  -> 数を 1 つ増やして保存する（GET 以外なので本体が鍵を求める）
 *   GET  /hello/boom   -> 例外を投げる（本体がこのアドオンだけを止めるかの試験）
 */
class HelloAddon : Addon {
    private lateinit var host: AddonHost

    override fun onLoad(host: AddonHost) {
        this.host = host
        host.log("loaded (backend ${host.backendVersion})")
    }

    override fun handle(request: AddonRequest): AddonResponse? = when {
        request.path == "" && request.method == "GET" -> AddonResponse.json(
            JSONObject()
                .put("ok", true)
                .put("addon", host.addonId)
                .put("message", "hello from add-on")
                .put("count", count()),
        )
        request.path == "/count" && request.method == "POST" -> {
            host.settings.putString("count", (count() + 1).toString())
            AddonResponse.json(JSONObject().put("ok", true).put("count", count()))
        }
        request.path == "/boom" -> throw IllegalStateException("boom")
        else -> null
    }

    override fun health(out: JSONObject) {
        out.put("hello", true)
    }

    private fun count(): Int = host.settings.getString("count")?.toIntOrNull() ?: 0
}
