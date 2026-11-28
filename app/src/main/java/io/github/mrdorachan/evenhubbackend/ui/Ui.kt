package io.github.mrdorachan.evenhubbackend.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch

/**
 * 画面の部品（色・文字・カード・ボタン）。色と形は、作者のブランドのデザインの決まりにそろえる。
 * レイアウトの XML は使わず、ここの部品を組み合わせて画面を作る。
 */
class Ui(val ctx: Context) {
    companion object {
        /** 地（灰がかった白）。まとまりは白い面で分ける */
        const val BG = 0xFFF2F2EF.toInt()
        const val TEXT = 0xFF111111.toInt()
        const val TEXT2 = 0xFF22262C.toInt()
        const val MUTED = 0xFF5C6270.toInt()
        /** 紺（ブランドの主の色）。上の帯・主なボタン・スイッチ・選んでいる所 */
        const val ACCENT = 0xFF294368.toInt()
        const val NAVY = 0xFF294368.toInt()
        /** 紺の上の弱い文字（上の帯の「‹ HOME」） */
        const val ON_NAVY_DIM = 0xFFC3CDE0.toInt()
        /** 目印の赤（いま開いているタブの下線だけ） */
        const val MARK = 0xFFE2482D.toInt()
        const val BORDER = 0xFFD9DCE1.toInt()
        const val DIVIDER = 0xFFD9DCE1.toInt()
        /** 間違い・危ない操作：目印より暗い赤に ！ の印 */
        const val RED = 0xFFA8321F.toInt()
        const val ERR_BG = 0xFFFBECE9.toInt()
        const val ERR_BORDER = 0xFFF0C4BC.toInt()
        const val ERR_TITLE = 0xFF7E2416.toInt()
        const val ERR_TEXT = 0xFF5E1D13.toInt()
        /** 知らせ（停止中・アップデート・確認待ち）：薄い紺の面 */
        const val ASK_BG = 0xFFEAEEF5.toInt()
        const val ASK_BORDER = 0xFFEAEEF5.toInt()
        const val ASK_TEXT = 0xFF1B2C47.toInt()
        const val TAG_BG = 0xFFE9EBEF.toInt()
        /** 状態「動いている・済み」（札と知らせの帯） */
        const val OK_BG = 0xFFEEF8F2.toInt()
        const val OK_BORDER = 0xFF9FD3B4.toInt()
        const val OK_TEXT = 0xFF17663A.toInt()
        /** 状態「確認待ち」の札の枠（地と文字は ASK_BG・ASK_TEXT） */
        const val WAIT_BORDER = 0xFFB9C4D6.toInt()
        const val TAG_TEXT = 0xFF3F4550.toInt()
        const val BADGE_BG = 0xFFEAEEF5.toInt()
        const val MONO_BG = 0xFFF2F3F5.toInt()
        /** アドオンのアイコンの枠 */
        const val ICON_EDGE = 0xFFC9CDD4.toInt()
    }

    fun dp(v: Number): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), ctx.resources.displayMetrics).toInt()

    fun rounded(color: Int, radiusDp: Number, stroke: Int? = null, strokeDp: Number = 1, dashed: Boolean = false) =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
            if (stroke != null) {
                if (dashed) setStroke(dp(strokeDp), stroke, dp(5).toFloat(), dp(4).toFloat()) else setStroke(dp(strokeDp), stroke)
            }
        }

    fun matchWrap() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    fun column(gapDp: Number = 10): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
        dividerDrawable = GradientDrawable().apply { setSize(1, dp(gapDp)); setColor(Color.TRANSPARENT) }
    }

    fun row(gapDp: Number = 12): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
        dividerDrawable = GradientDrawable().apply { setSize(dp(gapDp), 1); setColor(Color.TRANSPARENT) }
    }

    /** 白いカード */
    fun card(gapDp: Number = 10): LinearLayout = column(gapDp).apply {
        background = rounded(Color.WHITE, 10, BORDER)
        setPadding(dp(16), dp(16), dp(16), dp(16))
    }

    /** 赤い知らせ（足りない権限・エラー） */
    fun errCard(title: String, sub: String?, button: String? = null, onClick: (() -> Unit)? = null): LinearLayout =
        noticeCard(ERR_BG, ERR_BORDER, ERR_TITLE, ERR_TEXT, "！ $title", sub, button, RED, onClick)

    /** 知らせ（停止中・アップデートあり）。薄い紺の面 */
    fun askCard(title: String, sub: String? = null, button: String? = null, onClick: (() -> Unit)? = null): LinearLayout =
        noticeCard(ASK_BG, ASK_BORDER, ASK_TEXT, ASK_TEXT, title, sub, button, ACCENT, onClick)

    private fun noticeCard(
        bg: Int, border: Int, titleColor: Int, subColor: Int,
        title: String, sub: String?, button: String?, buttonColor: Int, onClick: (() -> Unit)?,
    ) = column(8).apply {
        background = rounded(bg, 10, border)
        setPadding(dp(16), dp(16), dp(16), dp(16))
        addView(text(title, 16, titleColor, bold = true))
        if (sub != null) addView(text(sub, 13, subColor, lineSpacing = 1.3f))
        if (button != null && onClick != null) addView(buttons(button(button, color = buttonColor, onClick = onClick)))
    }

    fun text(
        s: CharSequence, sizeSp: Number = 15, color: Int = TEXT2, bold: Boolean = false,
        lineSpacing: Float = 1.25f, mono: Boolean = false,
    ): TextView = TextView(ctx).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp.toFloat())
        setTextColor(color)
        setLineSpacing(0f, lineSpacing)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        if (mono) typeface = Typeface.MONOSPACE
    }

    fun big(s: String) = text(s, 22, TEXT, bold = true, lineSpacing = 1.2f)
    fun p(s: String) = text(s, 15, TEXT2, lineSpacing = 1.4f)
    fun sub(s: String) = text(s, 13, MUTED, lineSpacing = 1.3f)
    fun ttl(s: String) = text(s, 16, TEXT, lineSpacing = 1.3f).apply { setTypeface(typeface, Typeface.BOLD) }
    fun h2(s: String) = text(s, 13, MUTED, bold = true)

    fun mono(s: String) = text(s, 13, TEXT, mono = true, lineSpacing = 1.3f).apply {
        background = rounded(MONO_BG, 8)
        setPadding(dp(10), dp(8), dp(10), dp(8))
        setTextIsSelectable(true)
    }

    fun tag(s: String, bg: Int = TAG_BG, fg: Int = TAG_TEXT) = text(s, 13, fg).apply {
        background = rounded(bg, 16)
        setPadding(dp(12), dp(6), dp(12), dp(6))
        gravity = Gravity.CENTER
    }

    /** ボタン（[outline] は枠だけ） */
    fun button(label: String, outline: Boolean = false, color: Int = ACCENT, onClick: () -> Unit): MaterialButton =
        MaterialButton(ctx, null, if (outline) com.google.android.material.R.attr.materialButtonOutlinedStyle else com.google.android.material.R.attr.materialButtonStyle).apply {
            text = label
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            minHeight = dp(44)
            cornerRadius = dp(10)
            if (outline) {
                setTextColor(color)
                strokeColor = ColorStateList.valueOf(color)
                backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
            } else {
                setTextColor(Color.WHITE)
                backgroundTintList = ColorStateList.valueOf(color)
            }
            setOnClickListener { onClick() }
        }

    /** ボタンを横に並べる（入らなければ折り返す代わりに縦に積む） */
    fun buttons(vararg b: View): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        b.forEachIndexed { i, v ->
            addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                if (i > 0) marginStart = dp(8)
            })
        }
    }

    fun switch(checked: Boolean, label: String, onChange: (Boolean) -> Unit): MaterialSwitch = MaterialSwitch(ctx).apply {
        isChecked = checked
        contentDescription = label
        setOnCheckedChangeListener { _, on -> onChange(on) }
    }

    /**
     * アドオンのアイコン。白い地に細い枠で、絵（記号）にアドオンのイメージの色を付ける
     * （紺を上の帯と奪い合わないため）
     */
    fun icon(drawable: Int, color: Int, sizeDp: Number = 60, iconDp: Number = 30): FrameLayout = FrameLayout(ctx).apply {
        background = rounded(Color.WHITE, sizeDp.toFloat() * 0.3f, ICON_EDGE)
        addView(ImageView(ctx).apply {
            setImageResource(drawable)
            imageTintList = ColorStateList.valueOf(color)
        }, FrameLayout.LayoutParams(dp(iconDp), dp(iconDp), Gravity.CENTER))
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** 押すと次の画面に進む行（右に ›） */
    fun navRow(label: String, subText: String? = null, first: Boolean = false, onClick: () -> Unit): LinearLayout = row().apply {
        minimumHeight = dp(52)
        isClickable = true
        isFocusable = true
        background = ctx.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground)).let { a ->
            a.getDrawable(0).also { a.recycle() }
        }
        val col = column(2)
        col.addView(text(label, 15, TEXT))
        if (subText != null) col.addView(sub(subText))
        addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(text("›", 20, MUTED))
        setOnClickListener { onClick() }
        if (!first) setPadding(0, dp(4), 0, dp(4))
    }

    fun divider(): View = View(ctx).apply {
        setBackgroundColor(DIVIDER)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1)
    }

    /** 名前と値の 2 列（提供元・バージョン など） */
    fun kv(pairs: List<Pair<String, String>>): LinearLayout = column(8).apply {
        for ((k, v) in pairs) {
            addView(row(12).apply {
                gravity = Gravity.TOP
                addView(sub(k), LinearLayout.LayoutParams(dp(110), ViewGroup.LayoutParams.WRAP_CONTENT))
                addView(text(v, 14, TEXT).apply { setTextIsSelectable(true) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            })
        }
    }

    fun bullets(items: List<String>): LinearLayout = column(4).apply {
        for (s in items) addView(text("•  $s", 14, TEXT2, lineSpacing = 1.3f))
    }

    fun progress(): ProgressBar = ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 100
        progressTintList = ColorStateList.valueOf(ACCENT)
    }

    fun ellipsize(t: TextView, lines: Int = 1) = t.apply {
        maxLines = lines
        ellipsize = TextUtils.TruncateAt.END
    }
}
