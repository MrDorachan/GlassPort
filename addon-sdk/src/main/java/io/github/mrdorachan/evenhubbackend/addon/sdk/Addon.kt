package io.github.mrdorachan.evenhubbackend.addon.sdk

import org.json.JSONObject

/**
 * アドオンが実装する形。`manifest.json` の `entry` に、これを実装したクラスの名前を書く
 * （引数なしのコンストラクターが要る）。
 *
 * - 本体は、署名を確かめたあとでクラスを作り、[onLoad] で道具（[AddonHost]）を渡す。
 * - `manifest.json` の `prefixes` のどれかで始まる URL（例 `/hello`、`/hello/count`）が [handle] に回ってくる。
 * - 読むだけ（GET）は鍵なし。GET 以外は、本体が鍵（アクセスキー）を確かめてから回す。
 * - 例外を投げると、本体はそのアドオンを「エラーで停止」にする（本体とほかのアドオンは動き続ける）。
 */
interface Addon {
    /** 読み込んだとき。[host] は覚えておいて使う */
    fun onLoad(host: AddonHost) {}

    /** 読み込みをやめるとき（アンインストール・アップデート・停止） */
    fun onUnload() {}

    /**
     * この GET に鍵が要るか。読むだけでも特に慎重に扱うもの（中身を読む機能など）は true を返す。
     * GET 以外は、ここに関係なく本体が必ず鍵を求める。
     */
    fun requiresToken(prefix: String, path: String): Boolean = false

    /** 要求に答える。null を返すと 404 */
    fun handle(request: AddonRequest): AddonResponse?

    /** `/health` に足す項目（任意）。鍵なしで読まれるので、中身（曲名など）は入れない */
    fun health(out: JSONObject) {}

    /** アドオンの画面に出す中身。本体が描く */
    fun status(): AddonStatus = AddonStatus()

    /** [AddonStatus.asks] の確認待ちに答えたとき */
    fun answer(askId: String, allow: Boolean) {}

    /** アドオンの画面に出す一覧（設定するものが無ければ null） */
    fun items(): AddonItems? = null

    /** 一覧の行（[itemId]）か、追加（null）の設定の画面 */
    fun form(itemId: String?): AddonForm? = null

    /** 設定の画面のボタン（[actionId]）が押されたとき。保存・削除・試す など */
    fun submit(itemId: String?, actionId: String, values: FormValues): FormResult = FormResult.Error("unsupported")
}
