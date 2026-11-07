package io.github.mrdorachan.evenhubbackend.addon.sdk

import android.media.session.MediaController

/**
 * 本体がアドオンに渡す道具。アドオンが使ってよい入口はここに絞る
 * （作る人が迷わないため。アドオンは本体と同じ権限で動くので、安全の壁ではない）。
 *
 * - 権限の要る道具は、`manifest.json` の `permissions` に書いたときだけ使える（書いていないと SecurityException）。
 * - アクセスキーそのものは渡さない。
 */
interface AddonHost {
    /** このアドオンの名前（`manifest.json` の `id`） */
    val addonId: String

    /** 本体の版（例 `1.0.0`） */
    val backendVersion: String

    /** 画面の言葉（`ja` か `en`）。[Addon.status] の文をこの言葉で返す */
    val language: String

    /** このアドオンだけの設定の保存場所。アップデートでは残り、アンインストールで消える */
    val settings: AddonSettings

    /**
     * 秘密（トークン・パスワード・証明書）の保存場所。Android Keystore の鍵で暗号化し、
     * バックアップの対象から外して保存する。アンインストールで消える。
     */
    val secrets: AddonSettings

    /**
     * ネットへの取得（`permissions` に `network` が要る）。https の URL だけ開ける
     * （debug 版だけ、エミュレーターから見た PC の http://10.0.2.2 も開ける）。
     */
    fun openHttp(url: String): java.net.HttpURLConnection

    /** 通知へのアクセスの受け口（`permissions` に `notification-access` が要る） */
    val notificationAccess: NotificationAccess

    /** 端末の状態（電池・ネットワーク・マナーモード・音量）。権限は要らない */
    val device: DeviceState

    /**
     * パッケージ名から、アプリの表示名を引く（`permissions` に `package-names` が要る）。
     * 見つからなければ null。
     */
    fun appLabel(packageName: String): String?

    /** ログに書く（Android の logcat。タグは `Addon:<id>`） */
    fun log(message: String)
}

/** キーと値の保存場所 */
interface AddonSettings {
    fun getString(key: String): String?

    /** null を渡すと消す */
    fun putString(key: String, value: String?)
}

/**
 * 通知へのアクセスの受け口。本体の通知リスナー（中身は空）がこの許可の鍵になる。
 * 通知の中身は渡さない。いまはメディアセッションの一覧だけ。
 */
interface NotificationAccess {
    /** Android の設定で「通知へのアクセス」が許可されているか */
    val granted: Boolean

    /** いまのメディアセッションの一覧（Android の MediaSessionManager）。許可されていなければ空 */
    fun activeMediaSessions(): List<MediaController>
}

/** 端末の状態（読むだけ） */
interface DeviceState {
    fun battery(): Battery

    fun network(): Network

    /** `normal`・`vibrate`・`silent`・`unknown` */
    fun ringerMode(): String

    /** 音楽の音量（段階） */
    fun musicVolume(): Volume
}

/**
 * @property level 0〜100。分からなければ -1
 * @property plugged `ac`・`usb`・`wireless`・`none`
 */
class Battery(val level: Int, val charging: Boolean, val plugged: String)

/** @property type `wifi`・`cellular`・`ethernet`・`other`・`none` */
class Network(val connected: Boolean, val type: String)

class Volume(val current: Int, val max: Int)
