package io.github.mrdorachan.evenhubbackend.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

/**
 * 再起動・アプリの更新のあとに、スイッチが ON ならブリッジを立ち上げ直す。
 * これが無いと、スイッチは ON のまま何も待ち受けていない状態になる。
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val relevant = intent.action == Intent.ACTION_BOOT_COMPLETED ||
            intent.action == Intent.ACTION_MY_PACKAGE_REPLACED
        if (!relevant || !Prefs.bridgeEnabled(context)) return

        ContextCompat.startForegroundService(
            context,
            Intent(context, BridgeService::class.java).setAction(BridgeService.ACTION_START),
        )
    }
}
