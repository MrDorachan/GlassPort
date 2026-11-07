package io.github.mrdorachan.evenhubbackend.addon.sdk

import org.json.JSONObject

/**
 * アドオンに回ってくる要求。
 *
 * @property method `GET`・`POST` など
 * @property prefix 受け持つ URL のうち、どれに来たか（`manifest.json` の `prefixes` の 1 つ。例 `/hello`）
 * @property path [prefix] より後ろ（`/hello/count` なら `/count`、`/hello` なら空文字）
 * @property query URL の `?` の後ろ（名前ごとの値）
 * @property rawQuery URL の `?` の後ろそのまま（並びと書き方を変えずに使いたいとき。無ければ null）
 * @property headers ヘッダー（名前は小文字）。アクセスキーのヘッダーは本体が取り除いてから渡す
 * @property body 本文（GET では空）
 */
class AddonRequest(
    val method: String,
    val prefix: String,
    val path: String,
    val query: Map<String, List<String>>,
    val headers: Map<String, String>,
    val body: ByteArray,
    val rawQuery: String? = null,
)

/**
 * アドオンが返す応答。CORS と `Cache-Control: no-store` は本体がまとめて付ける。
 */
class AddonResponse(
    val status: Int,
    val mime: String,
    val body: ByteArray,
    val headers: Map<String, String> = emptyMap(),
) {
    companion object {
        fun json(body: JSONObject, status: Int = 200): AddonResponse =
            AddonResponse(status, "application/json; charset=utf-8", body.toString().toByteArray(Charsets.UTF_8))
    }
}

/**
 * アドオンの画面に出す中身（本体が描く。見た目と言葉をそろえるため）。
 * 文は [AddonHost.language] の言葉で返す。
 *
 * @property canDo このアドオンでできること（1 行ずつ。例「再生中の曲の曲名を読み取ります」「再生している位置を読み取ります」）
 * @property sending いま送っている情報（1 行ずつ。例「夜明けの交差点 — 架空のバンド」）。無ければ空
 * @property missingPermissions 足りない権限（本体が宣言している受け口の名前。例 `notification-access`）。
 *   本体が「〜が許可されていません」と［許可する］を出す
 */
class AddonStatus(
    val canDo: List<String> = emptyList(),
    val sending: List<String> = emptyList(),
    val missingPermissions: List<String> = emptyList(),
    /** 確認待ち（[Addon.answer] で答えを受ける） */
    val asks: List<AddonAsk> = emptyList(),
)
