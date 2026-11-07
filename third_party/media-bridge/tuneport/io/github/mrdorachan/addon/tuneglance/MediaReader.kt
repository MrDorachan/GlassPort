package io.github.mrdorachan.addon.tuneglance

import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.os.SystemClock
import io.github.mrdorachan.evenhubbackend.addon.sdk.AddonHost
import org.json.JSONObject

/**
 * 再生中のメディアを読む（読み取り専用）。
 *
 * メディアセッションの一覧は本体の「通知へのアクセス」の受け口から受け取る（通知の中身は読まない）。
 * HTTP のリクエストのたびに読む。
 *
 * 操作（再生・一時停止・曲送り・音量・シーク）は持たない。操作はイヤホンや再生アプリで行い、
 * グラスは見るだけ、という方針。
 */
class MediaReader(private val host: AddonHost) {

    // 一時停止中のセッションは「最近まで再生していたもの」だけを残す。イヤホンで一時停止しても
    // 曲名が出たままになり、閉じたアプリが残した古いセッションは時間が経てば消える。
    private val lastPlayingAt = HashMap<String, Long>()

    private fun remember(sessions: List<MediaController>) {
        val now = SystemClock.elapsedRealtime()
        synchronized(lastPlayingAt) {
            sessions.filter { it.playbackState?.state == PlaybackState.STATE_PLAYING }
                .forEach { lastPlayingAt[it.packageName] = now }
        }
    }

    private fun recentlyPlayed(c: MediaController): Boolean {
        val at = synchronized(lastPlayingAt) { lastPlayingAt[c.packageName] } ?: return false
        return SystemClock.elapsedRealtime() - at < PAUSE_KEEP_MS
    }

    /** 表示する価値があるか：再生中・読み込み中、または最近まで再生していた一時停止中 */
    private fun isLive(c: MediaController): Boolean = when (c.playbackState?.state) {
        PlaybackState.STATE_PLAYING,
        PlaybackState.STATE_BUFFERING -> true
        PlaybackState.STATE_PAUSED -> recentlyPlayed(c)
        else -> false // STOPPED / NONE / ERROR / CONNECTING / null
    }

    /** いちばん関係のあるセッション：再生中のものがあればそれ、なければ最初のもの */
    private fun pick(): MediaController? {
        val all = host.notificationAccess.activeMediaSessions()
        remember(all)
        val sessions = all.filter { isLive(it) }
        if (sessions.isEmpty()) return null
        return sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: sessions.first()
    }

    /**
     * いまの再生位置（ms）。不明なら -1。
     *
     * [PlaybackState.getPosition] は `lastPositionUpdateTime` の時点の値で、再生アプリは
     * まれにしか更新しない。そのまま返すと数秒ずれるので、経過時間ぶん進めて返す。
     */
    private fun livePositionMs(ps: PlaybackState?): Long {
        ps ?: return -1L
        val base = ps.position
        if (base < 0L) return -1L
        if (ps.state != PlaybackState.STATE_PLAYING) return base
        val updatedAt = ps.lastPositionUpdateTime
        if (updatedAt <= 0L) return base
        val drift = SystemClock.elapsedRealtime() - updatedAt
        if (drift <= 0L) return base
        return base + (drift * ps.playbackSpeed.toDouble()).toLong()
    }

    /** 音量（段階）。リモート再生ならその機器の、そうでなければ音楽の音量 */
    private fun putVolume(json: JSONObject, c: MediaController?) {
        val info = try {
            c?.playbackInfo
        } catch (_: Exception) {
            null
        }
        if (info != null && info.maxVolume > 0) {
            json.put("volume", info.currentVolume).put("volumeMax", info.maxVolume)
            return
        }
        val v = host.device.musicVolume()
        json.put("volume", v.current).put("volumeMax", v.max)
    }

    /** 再生中のメディアを JSON で。何も無ければ state = none */
    fun currentJson(): JSONObject {
        val c = pick()
        if (c == null) {
            return JSONObject()
                .put("playing", false).put("state", "none").put("live", false)
                .also { putVolume(it, null) }
        }
        val md = c.metadata
        val ps = c.playbackState
        val state = when (ps?.state) {
            PlaybackState.STATE_PLAYING -> "playing"
            PlaybackState.STATE_PAUSED -> "paused"
            PlaybackState.STATE_STOPPED -> "stopped"
            PlaybackState.STATE_BUFFERING -> "buffering"
            else -> "unknown"
        }
        val artist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST) ?: ""
        // 長さが決まっていない（ライブ・ラジオ）ものは 0 か -1 で来る
        val duration = md?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: -1L
        val pkg = c.packageName
        return JSONObject()
            .put("playing", ps?.state == PlaybackState.STATE_PLAYING)
            .put("state", state)
            .put("package", pkg ?: "")
            .put("app", pkg?.let { host.appLabel(it) ?: it } ?: "")
            .put("title", md?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: "")
            .put("artist", artist)
            .put("album", md?.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: "")
            // 曲の長さを超えないようにする（曲の終わりで止まったままのアプリがある）
            .put("position", livePositionMs(ps).let { if (duration > 0L) minOf(it, duration) else it })
            .put("duration", duration)
            .put("live", duration <= 0L)
            // 再生速度（等速 = 1）。グラスのアプリが次の取得までの位置を補うのに使う
            .put("speed", ps?.playbackSpeed?.toDouble() ?: 0.0)
            // 操作は持たない。Media Bridge 互換のアプリがシークの可否を見るので false
            .put("canSeek", false)
            .also { putVolume(it, c) }
    }

    private companion object {
        const val PAUSE_KEEP_MS = 10 * 60 * 1000L
    }
}
