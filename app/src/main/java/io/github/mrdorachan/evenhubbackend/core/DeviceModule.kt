package io.github.mrdorachan.evenhubbackend.core

import android.content.Context
import fi.iki.elonen.NanoHTTPD.IHTTPSession
import io.github.mrdorachan.evenhubbackend.addon.DevicePort
import org.json.JSONObject

/**
 * スマホの基本の情報（電池・ネットワーク・マナーモード）。アドオンを入れなくても、GlassPort が必ず返す。
 *
 *   GET /device
 *       -> {"battery":{"level":87,"charging":true,"plugged":"usb"},
 *           "network":{"connected":true,"type":"wifi"},
 *           "ringer":"normal|vibrate|silent"}
 */
object DeviceModule : BridgeModule {
    override val id = "device"
    override val prefix = "/device"

    override fun handle(ctx: Context, path: String, session: IHTTPSession): JSONObject? {
        if (path.isNotEmpty()) return null
        val d = DevicePort(ctx)
        val b = d.battery()
        val n = d.network()
        return JSONObject()
            .put("battery", JSONObject().put("level", b.level).put("charging", b.charging).put("plugged", b.plugged))
            .put("network", JSONObject().put("connected", n.connected).put("type", n.type))
            .put("ringer", d.ringerMode())
    }
}
