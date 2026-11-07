package io.github.mrdorachan.evenhubbackend.media

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * 中身が空の通知リスナー。
 *
 * Android は、有効な通知リスナーを持つアプリにだけ、再生中のメディアセッションの一覧
 * （`MediaSessionManager.getActiveSessions`）を見せる。そのためだけにこのクラスがあり、
 * 「通知へのアクセス」の許可が要る。
 *
 * 通知の中身は読まない・保存しない・送らない（下の2つは何もしない）。
 */
class MediaAccessService : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        // 何もしない
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        // 何もしない
    }
}
