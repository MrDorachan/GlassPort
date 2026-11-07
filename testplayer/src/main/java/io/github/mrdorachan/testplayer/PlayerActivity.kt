package io.github.mrdorachan.testplayer

import android.app.Activity
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.SystemClock
import android.widget.TextView

/**
 * 音を出さない試験用の再生アプリ。3曲の並びを持つ MediaSession を作り、
 * 再生・一時停止・曲送り・シークの指示に応じて状態を変える。
 */
class PlayerActivity : Activity() {

    private data class Track(val title: String, val artist: String, val album: String, val ms: Long)

    private val tracks = listOf(
        Track("テストの曲 1", "テスト歌手", "テストのアルバム", 200_000),
        Track("Test Song 2", "Test Artist", "Test Album", 185_000),
        Track("テストの曲 3", "テスト歌手", "テストのアルバム", 240_000),
    )
    private var index = 0
    private var position = 0L
    private var state = PlaybackState.STATE_PLAYING

    private lateinit var session: MediaSession
    private lateinit var label: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        label = TextView(this).apply { textSize = 18f; setPadding(40, 120, 40, 40) }
        setContentView(label)

        session = MediaSession(this, "testplayer")
        session.setCallback(object : MediaSession.Callback() {
            override fun onPlay() { snapshot(); state = PlaybackState.STATE_PLAYING; publish() }
            override fun onPause() { snapshot(); state = PlaybackState.STATE_PAUSED; publish() }
            override fun onSkipToNext() { index = (index + 1) % tracks.size; position = 0; publish() }
            override fun onSkipToPrevious() {
                index = (index + tracks.size - 1) % tracks.size; position = 0; publish()
            }
            override fun onSeekTo(pos: Long) { position = pos; publish() }
        })
        session.isActive = true
        publish()
    }

    /**
     * 外から状態を変える（試験用）。イヤホンや再生アプリでの操作の代わり。
     * `adb shell am start -n io.github.mrdorachan.testplayer/.PlayerActivity --es cmd pause`
     * cmd = play | pause | next | prev
     */
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        val cb = session.controller.transportControls
        when (intent.getStringExtra("cmd")) {
            "play" -> cb.play()
            "pause" -> cb.pause()
            "next" -> cb.skipToNext()
            "prev" -> cb.skipToPrevious()
        }
    }

    private var updatedAt = SystemClock.elapsedRealtime()

    /** 再生中なら、いまの位置まで進める */
    private fun snapshot() {
        if (state == PlaybackState.STATE_PLAYING) {
            position += SystemClock.elapsedRealtime() - updatedAt
        }
    }

    private fun publish() {
        val t = tracks[index]
        updatedAt = SystemClock.elapsedRealtime()
        session.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, t.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, t.artist)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, t.album)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, t.ms)
                .build()
        )
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                        PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or
                        PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SEEK_TO
                )
                .setState(state, position, 1f, updatedAt)
                .build()
        )
        label.text = "${t.title} / ${t.artist}\nstate=$state pos=$position"
    }

    override fun onDestroy() {
        session.release()
        super.onDestroy()
    }
}
