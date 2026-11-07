package io.github.mrdorachan.evenhubbackend.addon.sdk

/**
 * アドオンの設定の画面（本体が描く。見た目と言葉をそろえるため）。
 *
 * - [AddonItems]：アドオンの画面に出す一覧（天気のアドオンなら「地点」）。行を押すと [AddonForm] が開く。
 * - [AddonForm]：項目の定義と今の値。ボタンを押すと [Addon.submit] が呼ばれる。
 *
 * 文は [AddonHost.language] の言葉で返す。秘密（トークン・パスワード）は値を返さず、
 * [FormField.placeholder] に「保存済み」などと書く。
 */
class AddonItems(
    /** 一覧の見出し（例「地点」） */
    val title: String,
    val items: List<AddonItem>,
    /** 一覧が空のときの文 */
    val empty: String,
    /** 追加のボタンの文（null なら出さない）。押すと `form(null)` が開く */
    val addLabel: String? = null,
)

/** @property warning 注意を引く行（確認待ちなど） */
class AddonItem(val id: String, val title: String, val lines: List<String> = emptyList(), val warning: Boolean = false)

class AddonForm(
    val title: String,
    val fields: List<FormField>,
    /** 下に並べるボタン（最初のものが主なボタン） */
    val actions: List<FormAction>,
)

enum class FieldType {
    /** 見出しと説明（値は無い） */
    SECTION,
    TEXT,
    /** 数字だけの 1 行 */
    NUMBER,
    /** 伏せて入力する 1 行。空のまま保存したら、アドオンは前の値を使う */
    SECRET,
    /** 選ぶ（[FormField.options]） */
    SELECT,
    TOGGLE,
    /** 複数行（1 行に 1 つ） */
    LINES,
    /** ファイルを選ぶ。値は今のファイルの名前（無ければ空）。選んだファイルの中身は [FormValues.files] */
    FILE,
    /** 表示だけ（コピーできる等幅の文）。値はそのまま送り返される */
    INFO,
    /** 押すと [Addon.submit] を呼ぶボタン（[FormField.value] がボタンの id） */
    BUTTON,
}

/**
 * @property showWhen ほかの項目の値で表示を切り替える（項目の id → 表示する値）。null なら常に出す
 * @property copyable INFO の文をコピーするボタンを出す
 */
class FormField(
    val id: String,
    val type: FieldType,
    val label: String,
    val help: String? = null,
    val value: String = "",
    val placeholder: String? = null,
    val options: List<Pair<String, String>> = emptyList(),
    val showWhen: Map<String, Set<String>>? = null,
    val copyable: Boolean = false,
)

/** @property confirm 押す前に確かめる文（null なら確かめない） */
class FormAction(val id: String, val label: String, val danger: Boolean = false, val confirm: String? = null)

/** 選んだファイル（名前と中身） */
class FileValue(val name: String, val bytes: ByteArray)

/** 送られてくる値（項目の id → 文字。TOGGLE は `true`/`false`） */
class FormValues(val text: Map<String, String>, val files: Map<String, FileValue> = emptyMap()) {
    operator fun get(id: String): String = text[id] ?: ""
}

sealed class FormResult {
    /**
     * @property message 画面に出す文（null なら出さない）
     * @property close 画面を閉じて一覧に戻る
     * @property updates 項目の値を書き換える（INFO の文を作り直したときなど）
     */
    class Ok(val message: String? = null, val close: Boolean = false, val updates: Map<String, String> = emptyMap()) : FormResult()

    class Error(val message: String) : FormResult()
}

/**
 * 確認待ち（アドオンの画面の上に出し、［許可する］［拒否］を押してもらう）。
 * 例：天気のアドオンが、登録した地点の天気を、初めて使う Even Hub のプラグインアプリから求められたとき。
 */
class AddonAsk(val id: String, val title: String, val text: String, val allowLabel: String, val denyLabel: String)
