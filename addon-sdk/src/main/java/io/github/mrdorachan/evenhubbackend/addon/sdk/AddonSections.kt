package io.github.mrdorachan.evenhubbackend.addon.sdk

/**
 * アドオンの画面に並べる面（本体がカードとして描く）。[Addon.sections] で返す。
 *
 * 1 つの画面に面をいくつでも並べられ、面ごとに見出し・説明・文の行・一覧の行・ボタンを持てる。
 * 例：「登録した API」（行と［追加］）、「設定元の PC」（行と［解除］）、「使うアプリ」（行だけ）。
 *
 * [Addon.sections] が null でないときは、[Addon.items] の一覧の代わりにこちらを出す。
 * 文は [AddonHost.language] の言葉で返す。
 *
 * @property id 面の id（押されたボタンや開くフォームを [SectionRef.section] で受け取る）
 * @property title 見出し（空なら出さない）
 * @property help 見出しの下の説明
 * @property lines 文だけの行（説明や今の状態。押せない）
 * @property rows 一覧の行
 * @property empty 行が無いときの案内（null なら出さない）。行が無いときは、案内とボタンを面の真ん中に出す
 * @property actions 面の下に並べるボタン（最初のものが主なボタン）
 * @property notices 面のいちばん上に出す知らせの帯。見出し・行・ボタンの無い面は、帯だけを面の外に出す
 * @property values 名前と値の行（例「最後の受け取り」「3 分前」）。行（[rows]）より上に出す
 * @property stats 大きな数を横に並べる欄（例「2 登録 API」）。4 つまで
 * @property progress 進み具合・使った量の棒
 * @property table 表（スマホの幅に収まるよう 3 列まで）
 * @property events 出来事の記録（新しいものから）
 *
 * 面の中は上から、知らせの帯・見出し・説明・文の行・大きな数・名前と値・進み具合・表・出来事の記録・行・ボタンの順に出す。
 */
class AddonSection(
    val id: String,
    val title: String,
    val help: String? = null,
    val lines: List<String> = emptyList(),
    val rows: List<SectionRow> = emptyList(),
    val empty: String? = null,
    val actions: List<SectionAction> = emptyList(),
    val notices: List<SectionNotice> = emptyList(),
    val values: List<SectionValue> = emptyList(),
    val stats: List<SectionStat> = emptyList(),
    val progress: List<SectionProgress> = emptyList(),
    val table: SectionTable? = null,
    val events: List<SectionEvent> = emptyList(),
)

/** 大きな数とその名前（例 value「134」label「今日の中継」） */
class SectionStat(val value: String, val label: String)

/**
 * 進み具合の棒。
 *
 * @property value 今の量。[max] が null なら、終わりの分からない動く棒を出す
 * @property text 棒の上に出す文（例「1,240 / 5,000 回」。null なら出さない）
 */
class SectionProgress(val label: String, val value: Long = 0, val max: Long? = null, val text: String? = null)

/**
 * 表。
 *
 * @property columns 列の見出し（3 つまで。多いものは出さない）
 * @property rows 行ごとの値（列と同じ数）
 * @property numeric 数の列（右にそろえる。列の番号、0 から）
 */
class SectionTable(val columns: List<String>, val rows: List<List<String>>, val numeric: Set<Int> = emptySet())

/**
 * 出来事の記録の 1 行。
 *
 * @property time 時刻（エポックからのミリ秒）。本体が今日なら「21:22」、それより前なら日付も付けて出す
 * @property kind [StatusKind.ERROR] なら赤い印にする
 */
class SectionEvent(val time: Long, val text: String, val kind: StatusKind = StatusKind.OK)

/** 状態の種類。色だけに頼らないよう、本体は印（● や ！）と文を一緒に出す */
enum class StatusKind {
    /** 動いている・済み */
    OK,
    /** 確認待ち・あなたの番 */
    WAITING,
    /** 止まっている・使っていない */
    OFF,
    /** 失敗・エラー */
    ERROR,
}

/** 状態の札（行の右に出す。例「動いています」） */
class StatusTag(val kind: StatusKind, val text: String)

/**
 * 知らせの帯。
 *
 * @property kind [StatusKind.OK] は済み、[StatusKind.ERROR] は失敗、ほかはお知らせの色で出す
 * @property action 帯の中のボタン（null なら出さない）
 */
class SectionNotice(val kind: StatusKind, val text: String, val action: SectionAction? = null)

/**
 * 名前と値の行。
 *
 * @property time 値の代わりに時刻（エポックからのミリ秒）を出す。本体が「3 分前」「昨日 21:22」の形にそろえる
 * @property copyable 値をコピーするボタンを出す
 */
class SectionValue(val label: String, val value: String = "", val time: Long? = null, val copyable: Boolean = false)

/**
 * 面の中の 1 行。
 *
 * @property lines 名前の下に出す小さな行
 * @property badge 名前の横の小さな札（例「PC」。null なら出さない）
 * @property form 行を押すとフォームを開く（[Addon.sectionForm] に `action = null` で回る）
 * @property actions 行の右に出すボタン（例［解除］）。[SectionAction.form] が false のものは [Addon.sectionRun] に回る
 * @property warning 注意を引く行（確認待ちなど）
 * @property status 行の右に出す状態の札（null なら出さない）
 * @property toggle 行の右にスイッチを出す（null なら出さない）。切り替えると [Addon.sectionToggle] に回る
 * @property time 名前の下に出す時刻（エポックからのミリ秒）。本体が「3 分前」の形にそろえる
 * @property timeLabel 時刻の前に付ける言葉（例「最後に使った」）
 * @property count 名前の横に出す数の札（例 登録 API の数。null なら出さない）
 * @property mark 名前の横に新しい印（赤い点）を出す（新しく届いたもの・見てほしいもの）
 */
class SectionRow(
    val id: String,
    val title: String,
    val lines: List<String> = emptyList(),
    val badge: String? = null,
    val form: Boolean = false,
    val actions: List<SectionAction> = emptyList(),
    val warning: Boolean = false,
    val status: StatusTag? = null,
    val toggle: Boolean? = null,
    val time: Long? = null,
    val timeLabel: String? = null,
    val count: Int? = null,
    val mark: Boolean = false,
)

/**
 * 面か行のボタン。
 *
 * @property form true ならフォームを開く（[Addon.sectionForm]）。false なら押したときに [Addon.sectionRun] を呼ぶ
 * @property danger 赤いボタンにする（削除・解除など）
 * @property confirm 押す前に確かめる文（null なら確かめない）
 */
class SectionAction(
    val id: String,
    val label: String,
    val form: Boolean = false,
    val danger: Boolean = false,
    val confirm: String? = null,
)

/**
 * どの面の、どの行の、どのボタンから来たか。
 *
 * - 行を押した：`SectionRef(面, 行, null)`
 * - 面のボタン：`SectionRef(面, null, ボタン)`
 * - 行のボタン：`SectionRef(面, 行, ボタン)`
 */
data class SectionRef(val section: String, val row: String?, val action: String?)
