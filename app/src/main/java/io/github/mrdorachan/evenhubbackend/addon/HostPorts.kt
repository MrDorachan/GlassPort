package io.github.mrdorachan.evenhubbackend.addon

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.provider.Settings
import io.github.mrdorachan.evenhubbackend.addon.sdk.Battery
import io.github.mrdorachan.evenhubbackend.addon.sdk.DeviceState
import io.github.mrdorachan.evenhubbackend.addon.sdk.Network
import io.github.mrdorachan.evenhubbackend.addon.sdk.Volume
import io.github.mrdorachan.evenhubbackend.media.MediaAccessService

/**
 * 本体の受け口（Android の権限と部品を本体が前もって宣言しておき、アドオンに道具として渡すもの）。
 * 受け口には機能が無い。アドオンが呼んだときだけ読む。
 */
object NotificationPort {
    /** 「通知へのアクセス」が許可されているか（本体の通知リスナー [MediaAccessService] が鍵） */
    fun granted(ctx: Context): Boolean {
        val flat = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners")
            ?: return false
        return flat.split(":").any {
            ComponentName.unflattenFromString(it)?.packageName == ctx.packageName
        }
    }

    fun activeMediaSessions(ctx: Context): List<MediaController> = try {
        (ctx.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager)
            ?.getActiveSessions(ComponentName(ctx, MediaAccessService::class.java)) ?: emptyList()
    } catch (_: SecurityException) {
        emptyList() // 通知へのアクセスが未許可
    } catch (_: Exception) {
        emptyList()
    }
}

/** パッケージ名から表示名（見えるのは manifest の queries に当たる、音楽を再生するアプリだけ） */
object PackagePort {
    fun appLabel(ctx: Context, pkg: String): String? = try {
        val pm = ctx.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Exception) {
        null
    }
}

/** 端末の状態（電池・ネットワーク・マナーモード・音量）。本体の /device と同じ読み方 */
class DevicePort(private val ctx: Context) : DeviceState {

    override fun battery(): Battery {
        // 登録はせず、最後に流れた電池の状態だけを読む（sticky broadcast）
        val i: Intent? = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val status = i?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val plugged = when (i?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)) {
            BatteryManager.BATTERY_PLUGGED_AC -> "ac"
            BatteryManager.BATTERY_PLUGGED_USB -> "usb"
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> "wireless"
            else -> "none"
        }
        return Battery(
            level = if (level >= 0 && scale > 0) level * 100 / scale else -1,
            charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL,
            plugged = plugged,
        )
    }

    override fun network(): Network {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
        val type = when {
            caps == null -> "none"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            else -> "other"
        }
        return Network(caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true, type)
    }

    override fun ringerMode(): String =
        when ((ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager)?.ringerMode) {
            AudioManager.RINGER_MODE_SILENT -> "silent"
            AudioManager.RINGER_MODE_VIBRATE -> "vibrate"
            AudioManager.RINGER_MODE_NORMAL -> "normal"
            else -> "unknown"
        }

    override fun musicVolume(): Volume {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return Volume(0, 0)
        return Volume(am.getStreamVolume(AudioManager.STREAM_MUSIC), am.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
    }
}
