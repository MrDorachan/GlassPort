package io.github.mrdorachan.evenhubbackend.core

import android.content.Context
import fi.iki.elonen.NanoHTTPD.IHTTPSession
import org.json.JSONObject

/**
 * ブリッジの機能の単位。機能を増やすときは、このインターフェースを実装して
 * [Modules.all] に1行足す。
 *
 * - [prefix] で始まる URL（例 `/media`、`/media/next`）がこのモジュールに回ってくる。
 * - 返すのは JSON。CORS や Cache-Control は [BridgeHttpServer] がまとめて付ける。
 * - [enabled] が false のときは、サーバーが代わりに [disabledJson] を返す。
 */
interface BridgeModule {
    /** `/health` の `modules` に出す名前（英小文字） */
    val id: String

    /** 受け持つ URL の先頭。`/media` なら `/media` と `/media/...` */
    val prefix: String

    /**
     * この GET に鍵（トークン）が要るか。
     *
     * 決まり：読むだけ（GET）は鍵なし。書き込み・操作は POST にし、POST は
     * サーバーが必ず鍵を求める。GET なのに副作用がある・特に慎重に扱う読み取りがあれば、
     * ここで true を返す。
     */
    fun requiresToken(path: String): Boolean = false

    /** この機能が使える状態か */
    fun enabled(ctx: Context): Boolean = true

    /** 無効のときに返す JSON。[path] は [handle] と同じ */
    fun disabledJson(path: String): JSONObject = JSONObject().put("enabled", false)

    /**
     * [path] は [prefix] 以降（`/media/next` なら `/next`、`/media` なら空文字）。
     * null を返すと 404。
     */
    fun handle(ctx: Context, path: String, session: IHTTPSession): JSONObject?

    /**
     * JSON 以外をそのまま返したいとき（中継など）。null を返すと [handle] に回る。
     * 状態コードも自分で決められる（[handle] は常に 200）。
     */
    fun handleRaw(ctx: Context, path: String, session: IHTTPSession): RawReply? = null

    /** `/health` に足す項目（任意） */
    fun health(ctx: Context, out: JSONObject) {}
}
