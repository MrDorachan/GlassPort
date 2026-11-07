package io.github.mrdorachan.testplayer

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** メディアボタンを受ける印だけ（試験では押さない） */
class MediaButtonReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Unit
}
