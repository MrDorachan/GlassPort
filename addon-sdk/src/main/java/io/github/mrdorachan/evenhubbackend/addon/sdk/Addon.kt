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

    /**
     * この要求の鍵を、本体のアクセスキーの代わりにアドオンが自分で確かめるか（`permissions` に `own-auth` が要る）。
     * true を返すと、本体はアクセスキーを求めずに [handle] に回す。アドオンは [handle] の中で
     * 自分の鍵（ペアリングで渡したものなど）を必ず確かめ、合わなければ 401 を返すこと。
     * `own-auth` の無いアドオンでは呼ばれない。
     */
    fun checksOwnKey(method: String, prefix: String, path: String): Boolean = false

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

    /**
     * アドオンの画面に並べる面（[AddonSection]）。null なら [items] の一覧 1 つを出す。
     * 面を使うときは、行とボタンの動きを下の 3 つで受ける（[items]・[form]・[submit] は呼ばれない）。
     */
    fun sections(): List<AddonSection>? = null

    /** 面の行か、面・行のボタン（[SectionAction.form] が true）から開くフォーム */
    fun sectionForm(ref: SectionRef): AddonForm? = null

    /** [sectionForm] で開いたフォームのボタン（[actionId]）が押されたとき */
    fun sectionSubmit(ref: SectionRef, actionId: String, values: FormValues): FormResult = FormResult.Error("unsupported")

    /**
     * 面・行のボタン（[SectionAction.form] が false）が押されたとき。[ref] の `action` が押されたボタン。
     * [FormResult.Ok] の `message` は画面の下に短く出す。[FormResult.Error] は面の中に出す。
     */
    fun sectionRun(ref: SectionRef): FormResult = FormResult.Error("unsupported")

    /**
     * 行のスイッチ（[SectionRow.toggle]）が切り替えられたとき。[ref] の `action` は null。
     * [FormResult.Error] を返すと、本体はスイッチを元に戻してエラーを面の中に出す。
     */
    fun sectionToggle(ref: SectionRef, on: Boolean): FormResult = FormResult.Error("unsupported")
}
