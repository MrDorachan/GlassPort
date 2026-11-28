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

    /**
     * この本体ができること（[AddonFeatures] の名前）。新しい機能を使う前に、ここに名前があるかを確かめる。
     * 本体の版の番号ではなく機能の名前で見るので、版を上げる前のビルドでも分かる。
     *
     * これより前の本体にはこの入口が無いので、`runCatching { host.features }.getOrDefault(emptySet())` で読む。
     */
    val features: Set<String> get() = emptySet()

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

    /**
     * ファイルの置き場（`permissions` に `files` が要る。[AddonFeatures.FILES] のある本体だけ）。
     * これより前の本体にはこの入口が無いので、先に [features] を確かめる。
     */
    val files: AddonFiles get() = throw UnsupportedOperationException("files")

    /**
     * PC 連携（`permissions` に `pc` が要る。[AddonFeatures.PC] のある本体だけ）。
     * PC との連携は本体が 1 回だけ持ち、アドオンはこの入口でファイルを PC に渡す・PC から届いた物を受け取る。
     */
    val pc: AddonPc get() = throw UnsupportedOperationException("pc")
}

/**
 * PC 連携の入口（[AddonHost.pc]）。PC（GlassPort PC ブリッジ）と連携するのは本体の「PC 連携」の欄で、アドオンは連携しない。
 * スマホの GlassPort は 127.0.0.1 でだけ待つので、やり取りはいつもスマホから始まる（同じ Wi‑Fi のあいだ本体が PC に待ち受けの接続を張る）。
 * ファイルは「PC が取りに来たら渡す」と預けるだけで、送る順番・続きからの送り・送り直しは本体が持つ。
 */
interface AddonPc {
    /** PC と連携しているか */
    val connected: Boolean

    /**
     * [file]（[AddonFiles.dir] の中のファイル）を、PC が取りに来たら [name] の名前で渡す、と本体に預ける。
     * 同じファイルをもう一度預けると、中身（大きさか更新の時刻）が変わっていれば、PC が受け取ったあとでも渡し直す。
     * [name] は英数字と `-` `_` で始まり、拡張子を付ける（例 `20261128-101500.opus`）。
     */
    fun offer(file: java.io.File, name: String)

    /** 預けるのをやめる（ファイルを消したとき） */
    fun withdraw(file: java.io.File)

    /** PC が [file] の今の中身を受け取り終えたか */
    fun taken(file: java.io.File): Boolean

    /** PC が [file] の今の中身を受け取り終えた日時（ミリ秒）。まだなら 0 */
    fun takenAt(file: java.io.File): Long

    /**
     * PC が受け取ったあとに消す時期（本体の「PC 連携」の欄でアドオンごとに選ぶ）：`now`（すぐ消す）・`7d`（7 日あと）・`never`（消さない）。
     * 消すのはアドオン自身（印を付けた物など、残す物はアドオンが決める）。
     */
    val keepAfterTaken: String

    /** PC が受け取り終えたとき（本体の送りのスレッドで呼ぶ）。最後に登録した 1 つだけ */
    fun onTaken(listener: (java.io.File) -> Unit)

    /** PC から [kind] の物が届いたとき（本体の送りのスレッドで呼ぶ）。[kind] ごとに最後に登録した 1 つだけ */
    fun onReceive(kind: String, handler: (ByteArray) -> Unit)
}

/** アドオンのファイルの置き場 */
interface AddonFiles {
    /** このアドオンだけのフォルダ（端末の中。ほかのアプリからは読めない。アンインストールで消える） */
    val dir: java.io.File

    /** [dir] のある場所の空き（バイト） */
    fun freeBytes(): Long

    /**
     * [dir] の中のファイルを、スマホのほかのアプリ（音楽・動画のプレーヤーなど）で開く（[AddonFeatures.FILES_OPEN] のある本体だけ）。
     * 開けるアプリが無ければ false。開くアプリには、そのファイルを読むことだけを一時的に許す。
     */
    fun open(file: java.io.File, mimeType: String): Boolean = throw UnsupportedOperationException("files-open")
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

/**
 * 本体ができることの名前（[AddonHost.features]）。名前は文字のまま比べるので、
 * この定数はアドオンの中に写し込まれ、古い本体でも読み込みで落ちない。
 */
object AddonFeatures {
    /** アドオンの画面に面（[AddonSection]）を並べられる。無い本体では [Addon.items] の一覧 1 つだけ */
    const val SECTIONS = "sections"

    /** [AddonHost.files] が使える（`permissions` に `files`） */
    const val FILES = "files"

    /**
     * アドオンが、GET 以外の要求の鍵を自分で確かめられる（`permissions` に `own-auth`、[Addon.checksOwnKey]）。
     * 無い本体では、GET 以外には必ずアクセスキーが要る
     */
    const val OWN_AUTH = "own-auth"

    /** [AddonHost.pc] が使える（`permissions` に `pc`）。PC との連携は本体の「PC 連携」の欄で 1 回だけ */
    const val PC = "pc"

    /** [AddonFiles.open] が使える（ファイルの置き場のファイルを、ほかのアプリで開く） */
    const val FILES_OPEN = "files-open"
}
