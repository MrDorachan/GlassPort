package io.github.mrdorachan.addon.tuneglance

import io.github.mrdorachan.evenhubbackend.addon.sdk.Addon
import io.github.mrdorachan.evenhubbackend.addon.sdk.AddonHost
import io.github.mrdorachan.evenhubbackend.addon.sdk.AddonRequest
import io.github.mrdorachan.evenhubbackend.addon.sdk.AddonResponse
import io.github.mrdorachan.evenhubbackend.addon.sdk.AddonStatus
import org.json.JSONObject

/**
 * TunePort。Tune Glance（Even G2 のアプリ）に再生中の曲を渡すアドオン。読み取り専用なので、鍵は要らない。
 * スマホの基本の情報（/device）は GlassPort の本体が返す。
 *
 *   GET /media（Media Bridge の /media と同じ形）
 *       -> {"playing":bool,"state":"playing|paused|stopped|buffering|none",
 *           "package":..,"app":..,"title":..,"artist":..,"album":..,
 *           "position":ms,"duration":ms,"live":bool,"speed":1.0,"canSeek":false,
 *           "volume":n,"volumeMax":n,"enabled":true}
 *   GET /media/<操作>  -> {"ok":false,"action":"<操作>","error":"read-only"}（操作は持たない）
 */
class TuneGlanceAddon : Addon {
    private lateinit var host: AddonHost
    private lateinit var media: MediaReader

    override fun onLoad(host: AddonHost) {
        this.host = host
        media = MediaReader(host)
    }

    override fun handle(request: AddonRequest): AddonResponse? = when (request.prefix) {
        "/media" -> media(request.path)
        else -> null
    }

    private fun media(path: String): AddonResponse? {
        if (path.isEmpty()) return AddonResponse.json(media.currentJson().put("enabled", true))
        // Media Bridge にあった操作（/media/play など）は持たない。古いアプリが呼んでも何も起きないようにする
        val action = path.removePrefix("/")
        if (action.contains('/')) return null
        return AddonResponse.json(JSONObject().put("ok", false).put("action", action).put("error", "read-only"))
    }

    override fun health(out: JSONObject) {
        out.put("media", true)
    }

    override fun status(): AddonStatus {
        val ja = host.language == "ja"
        val canDo = if (ja) CAN_DO_JA else CAN_DO_EN
        if (!host.notificationAccess.granted) {
            return AddonStatus(canDo, emptyList(), missingPermissions = listOf("notification-access"))
        }
        val j = media.currentJson()
        if (j.optString("state", "none") == "none") {
            return AddonStatus(canDo, listOf(if (ja) "再生中の曲はありません" else "Nothing is playing"))
        }
        val title = j.optString("title").ifBlank { if (ja) "（曲名なし）" else "(no title)" }
        val sub = listOf(j.optString("artist"), j.optString("album"), j.optString("app")).filter { it.isNotBlank() }
        val state = when (j.optString("state")) {
            "playing" -> if (ja) "再生中" else "Playing"
            "paused" -> if (ja) "一時停止中" else "Paused"
            else -> j.optString("state")
        }
        val dur = j.optLong("duration", -1L)
        val pos = j.optLong("position", -1L)
        val time = if (dur > 0 && pos >= 0) " · ${mmss(pos)} / ${mmss(dur)}" else ""
        return AddonStatus(canDo, listOf(title, sub.joinToString(" · "), state + time))
    }

    private fun mmss(ms: Long): String = "%d:%02d".format(ms / 60000, ms / 1000 % 60)

    private companion object {
        val CAN_DO_JA = listOf(
            "再生中の曲の曲名・アーティスト名・アルバム名・再生アプリ名を読み取ります",
            "曲の長さと再生位置を読み取ります",
        )
        val CAN_DO_EN = listOf(
            "Reads the title, artist, album and player app of the song playing",
            "Reads the length and playback position",
        )
    }
}
