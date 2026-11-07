package example.hello

import io.github.mrdorachan.evenhubbackend.addon.sdk.Addon
import io.github.mrdorachan.evenhubbackend.addon.sdk.AddonHost
import io.github.mrdorachan.evenhubbackend.addon.sdk.AddonRequest
import io.github.mrdorachan.evenhubbackend.addon.sdk.AddonResponse
import org.json.JSONObject

/**
 * 見本のアドオン。
 *
 *   GET http://127.0.0.1:8770/x/example.hello  -> {"ok":true,"addon":"example.hello","message":"hello"}
 *
 * [AddonRequest.path] には、manifest.json の prefixes（/x/example.hello）を除いた残りが入る。
 * `/x/example.hello` と `/x/example.hello/` は ""、`/x/example.hello/a` は "/a"。
 * null を返すと 404。GET 以外のリクエストは、GlassPort がアクセスキーを確かめてから回す。
 */
class HelloAddon : Addon {
    private lateinit var host: AddonHost

    override fun onLoad(host: AddonHost) {
        this.host = host
    }

    override fun handle(request: AddonRequest): AddonResponse? = when {
        request.path == "" && request.method == "GET" ->
            AddonResponse.json(JSONObject().put("ok", true).put("addon", host.addonId).put("message", "hello"))
        else -> null
    }
}
