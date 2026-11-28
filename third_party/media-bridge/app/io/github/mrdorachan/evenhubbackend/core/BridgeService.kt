package io.github.mrdorachan.evenhubbackend.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import io.github.mrdorachan.evenhubbackend.MainActivity
import io.github.mrdorachan.evenhubbackend.R
import io.github.mrdorachan.evenhubbackend.addon.AddonRegistry

/**
 * [BridgeHttpServer] を 127.0.0.1:[PORT] で動かし、動作中の通知を出す常駐サービス。
 * 画面が消えていても、グラスのアプリ（Even アプリの WebView）から読める。
 */
class BridgeService : Service() {

    companion object {
        const val ACTION_START = "io.github.mrdorachan.evenhubbackend.START"
        const val ACTION_STOP = "io.github.mrdorachan.evenhubbackend.STOP"

        /** 待ち受けるポート。TakeMotions Media Bridge（8766）と同時に動かせるよう、別の番号にしている */
        const val PORT = 8770

        private const val CHANNEL_ID = "backend"
        private const val NOTIF_ID = 1
        private const val TAG = "BridgeService"

        @Volatile
        var isRunning = false
            private set

        /** 起動に失敗した理由（画面に出す）。正常なら null */
        @Volatile
        var lastError: String? = null
            private set
    }

    private var server: BridgeHttpServer? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopEverything()
            return START_NOT_STICKY
        }
        lastError = null
        isRunning = true
        createChannel()
        startForegroundCompat()
        if (!startServer()) {
            stopEverything()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    private fun startServer(): Boolean {
        if (server != null) return true
        // 入っているアドオンを、署名を確かめてから読み込む（読み込むたびに確かめる）
        AddonRegistry.reload(applicationContext)
        return try {
            server = BridgeHttpServer(applicationContext, PORT).apply { start() }
            // PC 連携：同じ Wi‑Fi のあいだ PC ブリッジに待ち受けの接続を張る（GlassPort の追加）
            io.github.mrdorachan.evenhubbackend.pc.PcConnection.start(applicationContext)
            true
        } catch (e: Exception) {
            Log.e(TAG, "cannot bind port $PORT", e)
            lastError = "ポート $PORT を使えません。ほかのアプリが同じポートを使っていないか確認してください"
            false
        }
    }

    private fun stopEverything() {
        server?.stop()
        server = null
        io.github.mrdorachan.evenhubbackend.pc.PcConnection.stop()
        isRunning = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        stopEverything()
        super.onDestroy()
    }

    private fun createChannel() {
        val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val ch = NotificationChannel(CHANNEL_ID, "GlassPort", NotificationManager.IMPORTANCE_LOW)
        ch.description = getString(R.string.notif_channel_desc, "127.0.0.1:$PORT")
        mgr.createNotificationChannel(ch)
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stopIntent = PendingIntent.getService(
            this, 1,
            Intent(this, BridgeService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.notif_running))
            .setContentText("127.0.0.1:$PORT · " + (Modules.all.map { it.id } + AddonRegistry.healthIds(this)).joinToString(" / "))
            .setSmallIcon(R.drawable.ic_stat_bridge)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.notif_stop), stopIntent)
            .build()
    }

    private fun startForegroundCompat() {
        val n = buildNotification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIF_ID, n)
            }
        } catch (e: Exception) {
            Log.e(TAG, "startForeground failed; retrying without a type", e)
            try {
                startForeground(NOTIF_ID, n)
            } catch (e2: Exception) {
                Log.e(TAG, "startForeground retry failed", e2)
            }
        }
    }
}
