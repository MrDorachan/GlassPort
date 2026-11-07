package io.github.mrdorachan.evenhubbackend

import android.Manifest
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.graphics.Typeface
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import io.github.mrdorachan.evenhubbackend.addon.AddonInstaller
import io.github.mrdorachan.evenhubbackend.addon.AddonRegistry
import io.github.mrdorachan.evenhubbackend.addon.AddonStore
import io.github.mrdorachan.evenhubbackend.addon.CatalogAddon
import io.github.mrdorachan.evenhubbackend.addon.CatalogClient
import io.github.mrdorachan.evenhubbackend.addon.pick
import io.github.mrdorachan.evenhubbackend.core.BridgeService
import io.github.mrdorachan.evenhubbackend.core.Prefs
import io.github.mrdorachan.evenhubbackend.core.Stats
import io.github.mrdorachan.evenhubbackend.addon.AddonSources
import io.github.mrdorachan.evenhubbackend.addon.DevOptions
import io.github.mrdorachan.evenhubbackend.addon.NotificationPort
import io.github.mrdorachan.evenhubbackend.addon.Publishers
import io.github.mrdorachan.evenhubbackend.addon.sdk.AddonForm
import io.github.mrdorachan.evenhubbackend.addon.sdk.FieldType
import io.github.mrdorachan.evenhubbackend.addon.sdk.FileValue
import io.github.mrdorachan.evenhubbackend.addon.sdk.FormAction
import io.github.mrdorachan.evenhubbackend.addon.sdk.FormField
import io.github.mrdorachan.evenhubbackend.addon.sdk.FormResult
import io.github.mrdorachan.evenhubbackend.addon.sdk.FormValues
import io.github.mrdorachan.evenhubbackend.ui.AddonInfo
import io.github.mrdorachan.evenhubbackend.ui.Ui
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * 画面。下のタブは「ホーム」「アドオン管理」「設定」。初めて開いたときは最初の案内。
 *
 * - 左上の［←］と Android の「戻る」は、同じタブの中の 1 つ前の画面に戻る。タブの最初の画面には［←］を出さない。
 * - 下のタブを押すと、そのタブの最初の画面に戻る。ほかのタブの画面へ飛ぶときは、飛び先のタブの最初の画面の上に積む。
 * - 最初の案内のあいだは下のタブを出さない（終わりは必ずホーム）。
 * - 取得中の表示と確認の窓には、必ず［キャンセル］がある。
 */
class MainActivity : AppCompatActivity() {

    enum class Tab { SETUP, HOME, ADDONS, SETTINGS }

    sealed class Screen {
        object Intro : Screen()
        object Pick : Screen()
        object Install : Screen()

        /** 通知へのアクセスの説明と、拒否されたときの手順（最初の案内と、アドオンの画面から開く） */
        object Access : Screen()
        object Done : Screen()
        object Home : Screen()
        data class AddonPage(val id: String) : Screen()
        object Manager : Screen()
        data class ManageOne(val id: String) : Screen()
        object Add : Screen()
        object SettingsTop : Screen()

        /** アドオンの設定の画面（[itemId] が null なら追加） */
        data class AddonForm(val addonId: String, val itemId: String?) : Screen()

        object DevOptionsScreen : Screen()

        /** ほかの開発者の目録（[url]）のアドオン */
        data class External(val url: String) : Screen()
    }

    private val ui by lazy { Ui(this) }
    /** 上の帯（紺）。上の行の「‹ 上の階層」は押すと戻る、下の行はいまの画面の名前 */
    private lateinit var bar: LinearLayout
    private lateinit var backBtn: LinearLayout
    private lateinit var crumbLabel: TextView
    private lateinit var titleView: TextView
    private lateinit var dots: LinearLayout
    private lateinit var scroll: ScrollView

    /** キーボードが出ているか（出ているあいだは下のタブを隠す） */
    private var imeVisible = false

    /** 入力中の欄と、その下の 1 行ぶん（説明や［検索］）が見えるところまで中身をずらす */
    private fun scrollToFocused() {
        val f = currentFocus ?: return
        if (!isDescendant(f, scroll)) return
        val r = android.graphics.Rect()
        f.getDrawingRect(r)
        body.offsetDescendantRectToMyCoords(f, r)
        r.bottom += ui.dp(72)
        scroll.requestChildRectangleOnScreen(body, r, false)
    }

    private fun isDescendant(v: View, parent: ViewGroup): Boolean {
        var p = v.parent
        while (p != null) {
            if (p === parent) return true
            p = p.parent
        }
        return false
    }
    private lateinit var body: LinearLayout
    private lateinit var footer: LinearLayout
    private lateinit var nav: LinearLayout
    /** 下のタブ：アイコンと、いま開いているタブの赤い下線 */
    private val navButtons = mutableMapOf<Tab, Pair<ImageView, View>>()

    private var tab = Tab.HOME
    private val stacks = mutableMapOf(
        Tab.SETUP to mutableListOf<Screen>(Screen.Intro),
        Tab.HOME to mutableListOf<Screen>(Screen.Home),
        Tab.ADDONS to mutableListOf<Screen>(Screen.Manager),
        Tab.SETTINGS to mutableListOf<Screen>(Screen.SettingsTop),
    )

    /** 画面を作り直さずに、1.5 秒ごとに書き換える部分（再生中の曲・最後に読まれた時刻 など） */
    private val refreshers = mutableListOf<() -> Unit>()
    private var renderedGeneration = -1

    // 目録の取得の状態
    private enum class Load { IDLE, LOADING, OK, ERROR }
    private var catalogLoad = Load.IDLE

    // 最初の案内で選んだ Even Hub のアプリと、インストールの結果
    private val pickedApps = mutableSetOf<String>()
    private var pickInitialized = false
    private val setupFailed = mutableSetOf<String>()

    // アドオン管理の［アップデートを確認］の結果
    private var checkMessage: String? = null

    // 取得中の表示（取得のあいだは 1 つだけ）
    private var jobDialog: Dialog? = null
    private var jobCancel: AtomicBoolean? = null

    private val uiHandler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            if (AddonRegistry.generation != renderedGeneration) render() else refreshers.forEach { it() }
            uiHandler.postDelayed(this, 1500)
        }
    }

    private val postNotifLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            // 上の帯が紺なので、時計などは白い文字にする
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        setContentView(buildFrame())
        tab = if (Prefs.setupDone(this)) Tab.HOME else Tab.SETUP
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (!goBack()) {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                    isEnabled = true
                }
            }
        })
        loadCatalog(force = false)
    }

    override fun onResume() {
        super.onResume()
        // スイッチが ON なのに止まっていたら（システムに止められた等）、開いたときに戻す
        if (Prefs.bridgeEnabled(this) && !BridgeService.isRunning) syncService()
        render()
        uiHandler.post(tick)
    }

    override fun onPause() {
        super.onPause()
        uiHandler.removeCallbacks(tick)
    }

    // ── 枠（上の帯・中身・下のボタン・下のタブ） ─────────────────────

    private fun buildFrame(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // いちばん下（ジェスチャーの帯）は下のタブと同じ白
            setBackgroundColor(Color.WHITE)
        }
        // 画面の端まで描くので、キーボードが出ても画面は縮まない。キーボードの高さだけ下をあけ、
        // 下のタブを隠して、入力中の欄が見えるところまで中身をずらす。上の帯は時計の帯の下まで紺で塗る。
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, 0, bars.right, maxOf(bars.bottom, ime.bottom))
            if (::bar.isInitialized) bar.setPadding(ui.dp(14), bars.top + ui.dp(10), ui.dp(16), ui.dp(14))
            val shown = insets.isVisible(WindowInsetsCompat.Type.ime())
            if (shown != imeVisible) {
                imeVisible = shown
                nav.visibility = if (tab == Tab.SETUP || shown) View.GONE else View.VISIBLE
                if (shown) scroll.post { scrollToFocused() }
            }
            insets
        }
        bar = ui.column(4).apply {
            setBackgroundColor(Ui.NAVY)
            setPadding(ui.dp(14), ui.dp(10), ui.dp(16), ui.dp(14))
            minimumHeight = ui.dp(64)
            gravity = Gravity.BOTTOM
        }
        crumbLabel = ui.text("", 13, Ui.ON_NAVY_DIM).apply {
            typeface = ResourcesCompat.getFont(this@MainActivity, R.font.archivo_black)
            letterSpacing = 0.02f
        }
        backBtn = ui.row(2).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = ui.dp(32)
            isClickable = true
            isFocusable = true
            contentDescription = getString(R.string.back)
            addView(ImageView(this@MainActivity).apply {
                setImageResource(R.drawable.ic_back)
                imageTintList = ColorStateList.valueOf(Ui.ON_NAVY_DIM)
            }, LinearLayout.LayoutParams(ui.dp(18), ui.dp(18)))
            addView(crumbLabel)
            setPadding(0, 0, ui.dp(12), 0)
            setOnClickListener { goBack() }
        }
        titleView = ui.text("", 28, Color.WHITE).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(ui.dp(4), 0, 0, 0)
        }
        dots = ui.row(6)
        bar.addView(backBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        bar.addView(ui.row(8).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(titleView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(dots)
        }, ui.matchWrap())
        root.addView(bar, ui.matchWrap())

        scroll = ScrollView(this).apply { isFillViewport = true; setBackgroundColor(Ui.BG) }
        body = ui.column(14).apply { setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(20)) }
        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Ui.BG)
            setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(16))
        }
        root.addView(footer)

        nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.WHITE)
        }
        root.addView(ui.divider())
        // 下のタブはアイコンだけ（上の帯の英字と同じ言葉が並ばないように）。名前は読み上げ用に持つ
        for ((t, icon, label) in listOf(
            Triple(Tab.HOME, R.drawable.ic_nav_home, R.string.tab_home),
            Triple(Tab.ADDONS, R.drawable.ic_nav_addons, R.string.tab_addons),
            Triple(Tab.SETTINGS, R.drawable.ic_nav_settings, R.string.tab_settings),
        )) {
            val img = ImageView(this).apply { setImageResource(icon) }
            val line = View(this).apply { background = ui.rounded(Ui.MARK, 2) }
            val b = ui.column(6).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                minimumHeight = ui.dp(60)
                setPadding(0, ui.dp(14), 0, ui.dp(8))
                isClickable = true
                isFocusable = true
                contentDescription = getString(label)
                addView(img, LinearLayout.LayoutParams(ui.dp(26), ui.dp(26)))
                addView(line, LinearLayout.LayoutParams(ui.dp(22), ui.dp(3)))
                setOnClickListener { switchTab(t) }
            }
            navButtons[t] = img to line
            nav.addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        root.addView(nav)
        return root
    }

    // ── 行き来 ─────────────────────────────────────────────

    private fun top(): Screen = stacks.getValue(tab).last()

    private fun push(s: Screen) {
        stacks.getValue(tab).add(s)
        render(resetScroll = true)
    }

    private fun switchTab(t: Tab, vararg path: Screen) {
        tab = t
        val stack = stacks.getValue(t)
        val first = stack.first()
        stack.clear()
        stack.add(first)
        stack.addAll(path)
        render(resetScroll = true)
    }

    private val setupOrder = listOf(Screen.Intro, Screen.Pick, Screen.Install, Screen.Access, Screen.Done)

    /** 入っているアドオンが通知へのアクセスを使うのに、まだ許可されていないか */
    private fun accessMissing(): Boolean =
        AddonInfo.installed(this).any { it.enabled && "notification-access" in it.permissions } &&
            !NotificationPort.granted(this)

    /** ［設定を開く］を押したか（押したあとに戻ってきても許可されていなければ、拒否されたときの手順を出す） */
    private var accessTried = false

    /** インストールの次：許可が要れば許可の説明、要らなければ「準備ができました」 */
    private fun afterInstall() = setSetupStep(if (accessMissing()) Screen.Access else Screen.Done)

    private fun setSetupStep(s: Screen) {
        stacks.getValue(Tab.SETUP).apply { clear(); add(s) }
        render(resetScroll = true)
    }

    /** 1 つ前に戻る。戻る先が無ければ false（アプリを閉じる） */
    private fun goBack(): Boolean {
        if (tab == Tab.SETUP) {
            val i = setupOrder.indexOf(top())
            if (i in 1..3) {
                setSetupStep(setupOrder[i - 1])
                return true
            }
            return false
        }
        val stack = stacks.getValue(tab)
        if (stack.size > 1) {
            stack.removeAt(stack.size - 1)
            render(resetScroll = true)
            return true
        }
        if (tab != Tab.HOME) {
            switchTab(Tab.HOME)
            return true
        }
        return false
    }

    // ── 描く ───────────────────────────────────────────────

    private fun render(resetScroll: Boolean = false) {
        renderedGeneration = AddonRegistry.generation
        refreshers.clear()
        body.removeAllViews()
        footer.removeAllViews()
        dots.removeAllViews()
        val s = top()
        // 設定の画面を離れたら、書きかけは捨てる
        if (draft != null && draft?.key != s) draft = null
        val inSetup = tab == Tab.SETUP
        nav.visibility = if (inSetup || imeVisible) View.GONE else View.VISIBLE
        footer.visibility = if (inSetup) View.VISIBLE else View.GONE
        backBtn.visibility = when {
            inSetup -> if (s == Screen.Pick || s == Screen.Install || s == Screen.Access) View.VISIBLE else View.GONE
            else -> if (stacks.getValue(tab).size > 1) View.VISIBLE else View.GONE
        }
        val stack = stacks.getValue(tab)
        val parent = if (!inSetup && stack.size > 1) stack[stack.size - 2] else null
        setCrumb(parent?.let { titleOf(it) } ?: "")
        // アドオンの画面から開いた管理の画面は、上の行と同じ名前を重ねず「MANAGE」にする
        setTitle(if (s is Screen.ManageOne && parent is Screen.AddonPage && parent.id == s.id) "MANAGE" else titleOf(s))
        for ((t, v) in navButtons) {
            val cur = t == tab
            v.first.imageTintList = ColorStateList.valueOf(if (cur) Ui.NAVY else 0xFF8A909A.toInt())
            v.second.visibility = if (cur) View.VISIBLE else View.INVISIBLE
        }
        if (inSetup) {
            val idx = setupOrder.indexOf(s)
            for (i in setupOrder.indices) {
                dots.addView(View(this).apply {
                    background = ui.rounded(if (i == idx) Color.WHITE else 0x66FFFFFF, 3)
                    layoutParams = LinearLayout.LayoutParams(ui.dp(24), ui.dp(6))
                })
            }
        }
        when (s) {
            Screen.Intro -> intro()
            Screen.Pick -> pick()
            Screen.Install -> setupInstall()
            Screen.Access -> access(inSetup)
            Screen.Done -> done()
            Screen.Home -> home()
            is Screen.AddonPage -> addonPage(s.id)
            Screen.Manager -> manager()
            is Screen.ManageOne -> manageOne(s.id)
            is Screen.AddonForm -> addonForm(s)
            Screen.Add -> add()
            Screen.SettingsTop -> settings()
            Screen.DevOptionsScreen -> devOptions()
            is Screen.External -> external(s.url)
        }
        if (resetScroll) scroll.scrollTo(0, 0)
    }

    /** 上の帯に出す画面の名前（英字。アドオンはその名前） */
    private fun titleOf(s: Screen): String = when (s) {
        Screen.Home -> "HOME"
        Screen.Manager -> "ADD-ONS"
        Screen.Add -> "ADD"
        Screen.SettingsTop -> "SETTINGS"
        Screen.DevOptionsScreen -> "DEVELOPER"
        is Screen.External -> "OTHERS"
        is Screen.AddonPage -> AddonInfo.find(this, s.id)?.name ?: ""
        is Screen.ManageOne -> AddonInfo.find(this, s.id)?.name ?: ""
        is Screen.AddonForm -> draft?.form?.title ?: ""
        else -> ""
    }

    /** 英字の名前は太い英字の書体で大文字に、日本語が混じる名前はふつうの太字で出す（日本語を英字の書体で組まない） */
    private fun setTitle(t: String) {
        val latin = t.all { it.code < 0x2000 }
        titleView.text = if (latin) t.uppercase() else t
        titleView.typeface = if (latin) ResourcesCompat.getFont(this, R.font.archivo_black) else Typeface.DEFAULT_BOLD
        titleView.textSize = if (latin) 28f else 22f
        titleView.letterSpacing = if (latin) -0.03f else 0f
    }

    /** 戻る先の名前も、上の大きな名前と同じ決まりで出す（英字は大文字、日本語はふつうの太字） */
    private fun setCrumb(t: String) {
        val latin = t.all { it.code < 0x2000 }
        crumbLabel.text = if (latin) t.uppercase() else t
        crumbLabel.typeface = if (latin) ResourcesCompat.getFont(this, R.font.archivo_black) else Typeface.DEFAULT_BOLD
        crumbLabel.letterSpacing = if (latin) 0.02f else 0f
    }

    private fun add(v: View) = body.addView(v, ui.matchWrap())

    private fun footerButtons(vararg b: View) {
        b.forEachIndexed { i, v ->
            footer.addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (i > 0) marginStart = ui.dp(8)
            })
        }
    }

    // ── 最初の案内 ─────────────────────────────────────────

    private fun intro() {
        add(ui.big(getString(R.string.intro_title)))
        add(ui.p(getString(R.string.intro_1)))
        add(ui.p(getString(R.string.intro_2)))
        add(ui.card().apply { addView(ui.sub(getString(R.string.unofficial))) })
        footerButtons(ui.button(getString(R.string.btn_start)) { setSetupStep(Screen.Pick) })
    }

    private fun pick() {
        add(ui.big(getString(R.string.pick_title)))
        val catalog = CatalogClient.cached(this)
        if (catalog == null) {
            catalogStateViews()
        } else {
            if (!pickInitialized) {
                // 最初からチェックを付けておく（使う人は Even Hub のアプリのページから来るため）
                pickedApps.addAll(catalog.apps.map { it.id })
                pickInitialized = true
            }
            for (app in catalog.apps) {
                val on = app.id in pickedApps
                val needs = app.addons.map { id -> catalog.addon(id)?.name?.pick() ?: id }.joinToString(getString(R.string.list_sep))
                add(ui.row(12).apply {
                    gravity = Gravity.TOP
                    background = ui.rounded(Color.WHITE, 10, if (on) Ui.ACCENT else Ui.BORDER, if (on) 2 else 1)
                    setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14))
                    isClickable = true
                    contentDescription = app.name
                    addView(android.widget.ImageView(this@MainActivity).apply {
                        background = ui.rounded(if (on) Ui.ACCENT else Color.WHITE, 6, if (on) Ui.ACCENT else 0xFF737A74.toInt(), 2)
                        if (on) setImageResource(R.drawable.ic_check)
                        setPadding(ui.dp(3), ui.dp(3), ui.dp(3), ui.dp(3))
                        layoutParams = LinearLayout.LayoutParams(ui.dp(24), ui.dp(24))
                    })
                    addView(ui.column(2).apply {
                        addView(ui.ttl(app.name))
                        addView(ui.sub(app.summary.pick()))
                        addView(ui.sub(getString(R.string.pick_needs, needs)))
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    setOnClickListener {
                        if (!pickedApps.remove(app.id)) pickedApps.add(app.id)
                        render()
                    }
                })
            }
        }
        // 1 つも選んでいないときは先へ進めない（インストールするアドオンが無いまま案内が終わるため）
        if (catalog != null && pickedApps.isEmpty()) add(ui.sub(getString(R.string.pick_none)))
        footerButtons(ui.button(getString(R.string.btn_next)) { setSetupStep(Screen.Install) }.apply {
            isEnabled = catalog == null || pickedApps.isNotEmpty()
        })
    }

    /** 最初の案内で選んだ Even Hub のアプリに要るアドオン */
    private fun setupAddons(): List<CatalogAddon> {
        val catalog = CatalogClient.cached(this) ?: return emptyList()
        return catalog.apps.filter { it.id in pickedApps }.flatMap { it.addons }.distinct().mapNotNull { catalog.addon(it) }
    }

    private fun setupInstall() {
        add(ui.big(getString(R.string.setup_title)))
        val list = setupAddons()
        add(ui.card().apply {
            if (list.isEmpty()) addView(ui.sub(getString(R.string.setup_none)))
            list.forEachIndexed { i, a ->
                if (i > 0) addView(ui.divider())
                val info = AddonInfo.of(a)
                val installed = AddonRegistry.entry(this@MainActivity, a.id) != null
                addView(ui.row(12).apply {
                    addView(ui.icon(info.icon, info.color, 40, 22))
                    addView(ui.column(2).apply {
                        addView(ui.ttl(info.name))
                        addView(ui.sub(catMeta(a)))
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(ui.tag(getString(when {
                        installed -> R.string.st_done
                        a.id in setupFailed -> R.string.st_failed
                        else -> R.string.st_wait
                    })))
                })
            }
        })
        val rest = list.filter { AddonRegistry.entry(this, it.id) == null }
        if (rest.isEmpty()) {
            footerButtons(ui.button(getString(R.string.btn_next)) { afterInstall() })
        } else {
            footerButtons(
                ui.button(getString(R.string.btn_skip), outline = true) { afterInstall() },
                ui.button(getString(R.string.btn_install)) {
                    runInstall(rest) { failed ->
                        setupFailed.addAll(failed)
                        if (failed.isEmpty()) afterInstall() else render()
                    }
                },
            )
        }
    }

    /**
     * 通知へのアクセスの説明。求めること・理由・読むものを先に書く（Android の許可は通知全体が対象で、曲だけは求められない）。
     * ［設定を開く］のあと許可されずに戻ってきたら、拒否されたときの手順も出す（ファイルからインストールしたアプリは、最初の 1 回、Android が拒否する）。
     * 許可されたら次へ進む（最初の案内なら「準備ができました」、アドオンの画面からなら元の画面）。
     */
    private fun access(inSetup: Boolean) {
        if (!accessMissing()) {
            uiHandler.post { if (inSetup) setSetupStep(Screen.Done) else goBack() }
            return
        }
        add(ui.big(getString(R.string.access_title)))
        // 拒否されて戻ってきたら、手順をいちばん上に出す
        if (accessTried) {
            add(ui.card(6).apply {
                addView(ui.ttl(getString(R.string.access_denied_h)))
                addView(ui.sub(getString(R.string.access_denied_sub)))
                addView(ui.p(getString(R.string.access_denied_steps)))
                addView(ui.buttons(ui.button(getString(R.string.btn_app_info)) {
                    openSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", packageName, null)))
                }))
            })
        }
        add(ui.p(getString(R.string.access_why)))
        add(ui.card(6).apply {
            addView(ui.h2(getString(R.string.access_reads_h)))
            addView(ui.p(getString(R.string.access_reads)))
        })
        add(ui.askCard(getString(R.string.access_dialog_h), getString(R.string.access_dialog)))
        // 戻ってきたら許可を確かめ直す（許可されていれば、上で次へ進む）
        refreshers.add { if (!accessMissing()) render() }
        val openSettings = ui.button(getString(R.string.open_settings), outline = accessTried) {
            accessTried = true
            openNotificationAccessSettings()
        }
        if (inSetup) {
            footerButtons(ui.button(getString(R.string.btn_later), outline = true) { setSetupStep(Screen.Done) }, openSettings)
        } else {
            add(ui.buttons(openSettings))
        }
    }

    private fun done() {
        val waiting = accessMissing()
        add(ui.big(getString(if (waiting) R.string.done_wait_title else R.string.done_title)))
        if (waiting) {
            add(ui.askCard(getString(R.string.perm_notif_title), getString(R.string.done_wait_sub), getString(R.string.btn_access_back)) {
                setSetupStep(Screen.Access)
            })
        } else {
            add(ui.p(getString(R.string.done_1)))
        }
        footerButtons(ui.button(getString(R.string.btn_to_home)) {
            Prefs.setSetupDone(this, true)
            // 準備ができたので、バックエンドを動かす
            if (!Prefs.bridgeEnabled(this)) {
                Prefs.setBridgeEnabled(this, true)
                ensurePostNotifPermission()
                syncService()
            }
            switchTab(Tab.HOME)
        })
    }

    // ── ホーム ─────────────────────────────────────────────

    private fun stoppedNotice() {
        if (!Prefs.bridgeEnabled(this)) {
            add(ui.askCard(getString(R.string.stopped_title), getString(R.string.stopped_sub), getString(R.string.open_settings)) {
                switchTab(Tab.SETTINGS)
            })
        }
    }

    private fun home() {
        stoppedNotice()
        val apps = AddonInfo.installed(this).filter { it.enabled }
        // アドオンを 1 行に 1 つ、いま送っている情報と並べる（数が少なく、開かなくても動いているかが分かる）
        val list = ui.card(0).apply { setPadding(ui.dp(14), ui.dp(2), ui.dp(14), ui.dp(2)) }
        apps.forEach { a ->
            val sub = ui.sub("").apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            val fill = { sub.text = homeLine(a) }
            fill()
            refreshers.add(fill)
            list.addView(homeRow(ui.icon(a.icon, a.color, 48, 24), a.name, sub) { push(Screen.AddonPage(a.id)) })
            list.addView(ui.divider())
        }
        val addIcon = ui.icon(R.drawable.ic_add, Ui.MUTED, 48, 24).apply {
            background = ui.rounded(Color.WHITE, 14, 0xFF9AA09B.toInt(), 2, dashed = true)
        }
        list.addView(homeRow(addIcon, getString(R.string.add_tile), null, bold = false) { switchTab(Tab.ADDONS, Screen.Add) })
        add(list)
        if (apps.isEmpty()) add(ui.sub(getString(R.string.home_empty)))
        if (Prefs.bridgeEnabled(this)) {
            val last = ui.sub("")
            add(last)
            val update = {
                val ms = Stats.lastRequestMs
                last.text = if (ms == 0L) getString(R.string.last_read_never)
                else getString(R.string.last_read, ((System.currentTimeMillis() - ms) / 1000).toInt())
            }
            update()
            refreshers.add(update)
        }
    }

    /** ホームの 1 行に出す、いま送っている情報（最初の 2 行） */
    private fun homeLine(a: AddonInfo): String {
        val lines = if (Prefs.bridgeEnabled(this)) a.status()?.sending.orEmpty().filter { it.isNotBlank() } else emptyList()
        return if (lines.isEmpty()) getString(R.string.nothing_sending) else lines.take(2).joinToString(" · ")
    }

    private fun homeRow(icon: View, name: String, sub: TextView?, bold: Boolean = true, onClick: () -> Unit): View = ui.row(14).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = ui.dp(68)
        setPadding(0, ui.dp(10), 0, ui.dp(10))
        isClickable = true
        isFocusable = true
        contentDescription = name
        background = obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground)).let { t ->
            t.getDrawable(0).also { t.recycle() }
        }
        addView(icon)
        addView(ui.column(2).apply {
            addView(ui.text(name, 16, Ui.TEXT, bold = bold))
            if (sub != null) addView(sub)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(ui.text("›", 20, Ui.MUTED))
        setOnClickListener { onClick() }
    }

    // ── アドオンの画面 ─────────────────────────────────────

    /** アドオンの画面の頭。名前は上の帯に出すので、ここはアイコンと種類・バージョンだけ */
    private fun header(a: AddonInfo, meta: String) {
        add(ui.row(12).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(ui.icon(a.icon, a.color, 44, 22))
            addView(ui.sub(meta), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        })
    }

    /** 種類：公式か、ほかの開発者（提供元の名前） */
    private fun kindOf(a: AddonInfo): String =
        if (a.entry?.root?.official == false || '.' in a.id) getString(R.string.meta_other, a.entry?.root?.publisher ?: "?")
        else getString(R.string.meta_official)

    private fun metaOf(a: AddonInfo): String = buildString {
        append(kindOf(a))
        a.version?.let { append(" · ").append(getString(R.string.meta_version, it)) }
        if (a.entry?.state == AddonRegistry.State.DISABLED) append(" · ").append(getString(R.string.state_off))
    }

    /** 動いていないアドオンの知らせ（エラー・署名・失効・ぶつかり） */
    private fun stateNotice(a: AddonInfo) {
        when (a.entry?.state) {
            AddonRegistry.State.FAILED -> add(ui.errCard(getString(R.string.state_failed), null, getString(R.string.btn_reload)) {
                inBackground({ AddonRegistry.reload(this) }) { render() }
            })
            AddonRegistry.State.REJECTED -> add(ui.errCard(getString(R.string.state_rejected), getString(R.string.state_rejected_sub)))
            AddonRegistry.State.REVOKED -> add(ui.errCard(getString(R.string.state_revoked), getString(R.string.state_revoked_sub)))
            AddonRegistry.State.CONFLICT -> add(ui.errCard(getString(R.string.state_conflict), getString(R.string.state_conflict_sub)))
            AddonRegistry.State.DEV_OFF -> add(ui.askCard(getString(R.string.state_devoff), null, getString(R.string.dev_title)) {
                switchTab(Tab.SETTINGS, Screen.DevOptionsScreen)
            })
            else -> {}
        }
    }

    private fun updateNotice(a: AddonInfo) {
        val latest = a.latest ?: return
        if (!a.updateAvailable) return
        add(ui.askCard(getString(R.string.update_available, latest.version), button = getString(R.string.btn_update)) {
            runInstall(listOf(latest)) { render() }
        })
    }

    private fun addonPage(id: String) {
        val a = AddonInfo.find(this, id) ?: return goBack().let {}
        header(a, metaOf(a))
        stoppedNotice()
        stateNotice(a)
        val st = a.status()
        if (st != null && "notification-access" in st.missingPermissions) {
            add(ui.errCard(getString(R.string.perm_notif_title), getString(R.string.perm_notif_sub), getString(R.string.btn_allow)) {
                push(Screen.Access)
            })
        }
        // 確認待ち（登録した地点の天気を初めて求めたプラグインアプリ など）。あとから来たものも出すため、1.5 秒ごとに書き換える
        val asksBox = ui.column(10)
        add(asksBox)
        var shownAsks = ""
        val fillAsks = {
            val asks = a.status()?.asks.orEmpty()
            val sig = asks.joinToString { it.id + it.text }
            if (sig != shownAsks) {
                shownAsks = sig
                asksBox.removeAllViews()
                asks.forEach { ask ->
                    asksBox.addView(ui.column(8).apply {
                        background = ui.rounded(Ui.ASK_BG, 10, Ui.ASK_BORDER)
                        setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(16))
                        addView(ui.text(ask.title, 16, Ui.ASK_TEXT, bold = true))
                        addView(ui.text(ask.text, 13, Ui.ASK_TEXT))
                        addView(ui.buttons(
                            ui.button(ask.allowLabel) { a.guard { a.running?.answer(ask.id, true) }; render() },
                            ui.button(ask.denyLabel, outline = true) { a.guard { a.running?.answer(ask.id, false) }; render() },
                        ))
                    }, ui.matchWrap())
                }
            }
        }
        fillAsks()
        refreshers.add(fillAsks)
        updateNotice(a)
        val sendingCard = ui.card()
        add(sendingCard)
        val fill = {
            sendingCard.removeAllViews()
            sendingCard.contentDescription = getString(R.string.now_sending)
            val lines = if (Prefs.bridgeEnabled(this)) a.status()?.sending.orEmpty().filter { it.isNotBlank() } else emptyList()
            if (lines.isEmpty()) sendingCard.addView(ui.sub(getString(R.string.nothing_sending)))
            lines.forEachIndexed { i, s -> sendingCard.addView(if (i == 0) ui.ttl(s) else ui.sub(s)) }
        }
        fill()
        refreshers.add(fill)
        itemsCard(a)
        // 画面には項目の名前と値だけを出す。できることと開発者向けの情報は「このアドオンを管理」へ
        val usedBy = CatalogClient.cached(this)?.appsUsing(a.id)?.joinToString(getString(R.string.list_sep)) { it.name }?.ifBlank { null }
            ?: getString(R.string.used_by_none)
        add(ui.card().apply { addView(ui.kv(listOf(getString(R.string.used_by) to usedBy))) })
        add(ui.card(0).apply {
            setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(4))
            addView(ui.navRow(getString(R.string.manage_this), first = true) { push(Screen.ManageOne(a.id)) })
        })
    }

    /** アドオンの一覧（天気のアドオンなら地点）。行を押すと設定の画面 */
    private fun itemsCard(a: AddonInfo) {
        val card = ui.card()
        var shown = "-"
        val fill = fill@{
            val items = a.guard { a.running?.items() }
            val sig = items?.let { it.title + it.items.joinToString { i -> i.id + i.title + i.lines.joinToString() } } ?: ""
            if (sig == shown) return@fill
            shown = sig
            card.removeAllViews()
            card.visibility = if (items == null) View.GONE else View.VISIBLE
            items ?: return@fill
            card.addView(ui.h2(items.title))
            if (items.items.isEmpty()) card.addView(ui.sub(items.empty))
            items.items.forEachIndexed { i, item ->
                if (i > 0) card.addView(ui.divider())
                card.addView(ui.navRow(item.title, item.lines.joinToString("\n").ifBlank { null }, first = i == 0) {
                    push(Screen.AddonForm(a.id, item.id))
                }.apply { if (item.warning) setBackgroundColor(Ui.ASK_BG) })
            }
            items.addLabel?.let { label ->
                card.addView(ui.buttons(ui.button(label, outline = true) { push(Screen.AddonForm(a.id, null)) }))
            }
        }
        fill()
        refreshers.add(fill)
        add(card)
    }

    // ── アドオンの設定の画面（アドオンが項目を返し、本体が描く） ─────────

    /** 書きかけの値（画面を描き直しても消えないように、開いている画面ごとに 1 つ） */
    private class FormDraft(val key: Screen.AddonForm) {
        var form: AddonForm? = null
        val values = mutableMapOf<String, String>()
        val files = mutableMapOf<String, FileValue>()
        var message: String? = null
        var error: Boolean = false
        var busy = false
    }

    private var draft: FormDraft? = null
    private var pickingField: String? = null

    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val d = draft
        val field = pickingField
        pickingField = null
        if (uri == null || d == null || field == null) return@registerForActivityResult
        try {
            val name = contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: "file"
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@registerForActivityResult
            d.files[field] = FileValue(name, bytes)
            d.values[field] = name
        } catch (e: Exception) {
            d.message = e.message
            d.error = true
        }
        render()
    }

    private fun addonForm(s: Screen.AddonForm) {
        val a = AddonInfo.find(this, s.addonId)
        val addon = a?.running
        if (a == null || addon == null) {
            goBack()
            return
        }
        val d = draft?.takeIf { it.key == s } ?: FormDraft(s).also { nd ->
            nd.form = a.guard { addon.form(s.itemId) }
            nd.form?.fields?.forEach { f -> if (f.type != FieldType.SECTION) nd.values[f.id] = f.value }
            draft = nd
        }
        val form = d.form ?: run {
            goBack()
            return
        }
        setTitle(form.title)
        // 表示の切り替え（ほかの項目の値で出す・隠す）
        val dependents = mutableListOf<Pair<FormField, View>>()
        fun visible(f: FormField) = f.showWhen?.all { (id, vals) -> d.values[id] in vals } ?: true
        fun refreshVisibility() = dependents.forEach { (f, v) -> v.visibility = if (visible(f)) View.VISIBLE else View.GONE }

        var card: LinearLayout? = null
        fun container(): LinearLayout = card ?: ui.card().also { card = it; add(it) }
        for (f in form.fields) {
            val v: View = when (f.type) {
                FieldType.SECTION -> {
                    card = null
                    if (f.label.isNotBlank()) add(ui.h2(f.label).apply { setPadding(0, ui.dp(6), 0, 0) })
                    f.help?.let { add(ui.sub(it)) }
                    continue
                }
                FieldType.TEXT, FieldType.NUMBER, FieldType.SECRET, FieldType.LINES -> ui.column(4).apply {
                    addView(ui.text(f.label, 13, Ui.MUTED))
                    addView(android.widget.EditText(this@MainActivity).apply {
                        setText(d.values[f.id] ?: "")
                        hint = f.placeholder
                        textSize = 15f
                        inputType = when (f.type) {
                            FieldType.NUMBER -> android.text.InputType.TYPE_CLASS_NUMBER
                            FieldType.SECRET -> android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
                            FieldType.LINES -> android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                            else -> android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                        }
                        if (f.type == FieldType.LINES) minLines = 2 else isSingleLine = true
                        contentDescription = f.label
                        addTextChangedListener(object : android.text.TextWatcher {
                            override fun beforeTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) {}
                            override fun onTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) {}
                            override fun afterTextChanged(e: android.text.Editable?) { d.values[f.id] = e?.toString() ?: "" }
                        })
                    }, ui.matchWrap())
                    f.help?.let { addView(ui.sub(it)) }
                }
                FieldType.SELECT -> ui.column(4).apply {
                    addView(ui.text(f.label, 13, Ui.MUTED))
                    addView(android.widget.Spinner(this@MainActivity).apply {
                        adapter = android.widget.ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, f.options.map { it.second })
                        setSelection(f.options.indexOfFirst { it.first == d.values[f.id] }.coerceAtLeast(0))
                        contentDescription = f.label
                        onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                            override fun onItemSelected(p: android.widget.AdapterView<*>?, view: View?, pos: Int, id: Long) {
                                d.values[f.id] = f.options[pos].first
                                refreshVisibility()
                            }
                            override fun onNothingSelected(p: android.widget.AdapterView<*>?) {}
                        }
                    })
                    f.help?.let { addView(ui.sub(it)) }
                }
                FieldType.TOGGLE -> ui.row(12).apply {
                    addView(ui.column(2).apply {
                        addView(ui.text(f.label, 15, Ui.TEXT))
                        f.help?.let { addView(ui.sub(it)) }
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(ui.switch(d.values[f.id] == "true", f.label) { on -> d.values[f.id] = on.toString(); refreshVisibility() })
                }
                FieldType.FILE -> ui.column(6).apply {
                    addView(ui.text(f.label, 13, Ui.MUTED))
                    val cur = d.values[f.id].orEmpty()
                    addView(ui.text(cur.ifEmpty { f.placeholder ?: getString(R.string.form_no_file) }, 15, Ui.TEXT))
                    addView(ui.buttons(
                        ui.button(getString(R.string.form_choose_file), outline = true) {
                            pickingField = f.id
                            pickFile.launch(arrayOf("*/*"))
                        },
                        *(if (cur.isNotEmpty()) arrayOf<View>(ui.button(getString(R.string.form_remove_file), outline = true, color = Ui.RED) {
                            d.values[f.id] = ""
                            d.files.remove(f.id)
                            render()
                        }) else emptyArray()),
                    ))
                    f.help?.let { addView(ui.sub(it)) }
                }
                FieldType.INFO -> ui.column(6).apply {
                    addView(ui.text(f.label, 13, Ui.MUTED))
                    addView(ui.mono(d.values[f.id].orEmpty()), ui.matchWrap())
                    if (f.copyable) addView(ui.buttons(ui.button(getString(R.string.btn_copy), outline = true) {
                        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(f.label, d.values[f.id].orEmpty()))
                        Toast.makeText(this@MainActivity, R.string.copied, Toast.LENGTH_SHORT).show()
                    }))
                    f.help?.let { addView(ui.sub(it)) }
                }
                FieldType.BUTTON -> ui.buttons(ui.button(f.label, outline = true) { runFormAction(a, d, f.value, null) })
            }
            container().addView(v, ui.matchWrap())
            if (f.showWhen != null) dependents.add(f to v)
        }
        refreshVisibility()
        d.message?.let { m ->
            add(if (d.error) ui.errCard(m, null) else ui.card().apply { addView(ui.text(m, 14, Ui.TEXT)) })
        }
        if (d.busy) add(ui.progress().apply { isIndeterminate = true })
        add(ui.buttons(*form.actions.mapIndexed { i, act ->
            ui.button(act.label, outline = i > 0, color = if (act.danger) Ui.RED else Ui.ACCENT) {
                val go = { runFormAction(a, d, act.id, act) }
                if (act.confirm != null) {
                    AlertDialog.Builder(this).setMessage(act.confirm)
                        .setNegativeButton(R.string.cancel, null)
                        .setPositiveButton(act.label) { _, _ -> go() }
                        .show()
                } else go()
            }
        }.toTypedArray()))
    }

    /** 設定の画面のボタン：アドオンの submit を裏で呼び、結果を画面に出す（試すは通信するので時間がかかる） */
    private fun runFormAction(a: AddonInfo, d: FormDraft, actionId: String, @Suppress("UNUSED_PARAMETER") act: FormAction?) {
        if (d.busy) return
        d.busy = true
        d.message = null
        render()
        val values = FormValues(d.values.toMap(), d.files.toMap())
        inBackground({ a.guard { a.running?.submit(d.key.itemId, actionId, values) } }) { r ->
            d.busy = false
            when (r) {
                is FormResult.Ok -> {
                    d.values.putAll(r.updates)
                    d.message = r.message
                    d.error = false
                    if (r.close) {
                        draft = null
                        if (r.message != null) Toast.makeText(this, r.message, Toast.LENGTH_SHORT).show()
                        goBack()
                        return@inBackground
                    }
                }
                is FormResult.Error -> {
                    d.message = r.message
                    d.error = true
                }
                null -> {
                    d.message = getString(R.string.state_failed)
                    d.error = true
                }
            }
            render()
        }
    }

    // ── アドオン管理 ───────────────────────────────────────

    private fun manager() {
        add(ui.h2(getString(R.string.installed_h)))
        val list = AddonInfo.installed(this)
        add(ui.card(0).apply {
            setPadding(ui.dp(16), ui.dp(6), ui.dp(16), ui.dp(6))
            if (list.isEmpty()) addView(ui.sub(getString(R.string.mgr_empty)).apply { setPadding(0, ui.dp(10), 0, ui.dp(10)) })
            list.forEachIndexed { i, a ->
                if (i > 0) addView(ui.divider())
                addView(ui.row(12).apply {
                    minimumHeight = ui.dp(64)
                    val open = ui.row(12).apply {
                        isClickable = true
                        isFocusable = true
                        addView(ui.icon(a.icon, a.color, 40, 22))
                        addView(ui.column(2).apply {
                            addView(ui.ttl(a.name))
                            addView(ui.sub(metaOf(a)))
                            if (a.updateAvailable) addView(ui.tag(getString(R.string.update_badge), Ui.BADGE_BG, Ui.ASK_TEXT).apply {
                                setPadding(ui.dp(8), ui.dp(2), ui.dp(8), ui.dp(2))
                                textSize = 12f
                            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                        setOnClickListener { push(Screen.ManageOne(a.id)) }
                    }
                    addView(open, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(ui.switch(a.enabled, a.name) { on -> setEnabled(a.id, on) })
                })
            }
        })
        add(ui.buttons(
            ui.button(getString(R.string.btn_add_addon)) { push(Screen.Add) },
            ui.button(getString(R.string.btn_check_updates), outline = true) { checkUpdates() },
        ))
        checkMessage?.let { add(ui.sub(it)) }
    }

    private fun checkUpdates() {
        checkMessage = null
        inBackground({
            runCatching {
                CatalogClient.refresh(this)
                // ほかの開発者のアドオンは、入れたときの目録を取り直す（取れないものは前のまま）
                if (DevOptions.enabled(this)) {
                    AddonRegistry.entries(this).mapNotNull { e -> AddonSources.get(this, e.id) }.distinct()
                        .forEach { url -> runCatching { CatalogClient.fetchExternal(this, url) } }
                }
            }
        }) { r ->
            checkMessage = if (r.isFailure) getString(R.string.chk_failed) else {
                val n = AddonInfo.installed(this).count { it.updateAvailable }
                if (n == 0) getString(R.string.chk_none) else getString(R.string.chk_some, n)
            }
            render()
        }
    }

    private fun setEnabled(id: String, on: Boolean) {
        inBackground({
            AddonStore.setEnabled(this, id, on)
            AddonRegistry.reload(this)
        }) { render() }
    }

    private fun manageOne(id: String) {
        val a = AddonInfo.find(this, id)
        if (a?.entry == null) {
            goBack()
            return
        }
        // 名前は上の帯に出すので、ここはアイコンと説明だけ
        add(ui.row(12).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(ui.icon(a.icon, a.color, 44, 22))
            addView(ui.sub(a.summary), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        })
        add(ui.card().apply {
            addView(ui.row(12).apply {
                addView(ui.column(2).apply {
                    addView(ui.ttl(getString(R.string.enable)))
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(ui.switch(a.enabled, getString(R.string.enable)) { on -> setEnabled(a.id, on) })
            })
        })
        stateNotice(a)
        updateNotice(a)
        val source = when {
            '.' in a.id -> AddonSources.get(this, a.id) ?: "—"
            CatalogClient.bundledTestCatalog(this) -> getString(R.string.source_test)
            else -> CatalogClient.sourceLabel(this)
        }
        add(ui.card().apply {
            addView(ui.kv(listOfNotNull(
                getString(R.string.k_kind) to kindOf(a),
                a.entry.cert?.let { getString(R.string.k_publisher) to it.name },
                a.version?.let { getString(R.string.k_version) to it },
                getString(R.string.k_perm) to permLabels(a.permissions),
                getString(R.string.k_source) to source,
                a.signer(this@MainActivity)?.let { getString(R.string.k_signer) to it },
            )))
        })
        val canDo = a.status()?.canDo.orEmpty()
        if (canDo.isNotEmpty()) {
            add(ui.card().apply { addView(ui.h2(getString(R.string.can_do))); addView(ui.bullets(canDo)) })
        }
        if (a.prefixes.isNotEmpty()) {
            add(ui.card().apply {
                addView(ui.h2(getString(R.string.for_devs)))
                addView(ui.mono(a.prefixes.joinToString("\n") { "GET http://127.0.0.1:${io.github.mrdorachan.evenhubbackend.core.BridgeService.PORT}$it" }))
            })
        }
        add(ui.buttons(ui.button(getString(R.string.uninstall), outline = true, color = Ui.RED) {
            AlertDialog.Builder(this)
                .setTitle(a.name)
                .setMessage(getString(R.string.uninstall_q, a.name))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.uninstall) { _, _ ->
                    inBackground({
                        AddonStore.remove(this, a.id)
                        AddonRegistry.reload(this)
                    }) {
                        // 消えたら 1 つ前へ（アドオンの画面から来たときは、その画面も無くなるのでタブの最初へ）
                        val stack = stacks.getValue(tab)
                        stack.removeAll { it is Screen.ManageOne && it.id == a.id || it is Screen.AddonPage && it.id == a.id }
                        render(resetScroll = true)
                    }
                }
                .show()
        }))
    }

    // ── アドオンを追加 ─────────────────────────────────────

    private fun catMeta(a: CatalogAddon): String {
        val size = if (a.size > 0) getString(R.string.size_kb, ((a.size + 1023) / 1024).toInt()) else "—"
        return getString(R.string.cat_meta, a.version, size, permLabels(a.permissions))
    }

    /** 目録が無いときの表示（取得中・失敗） */
    private fun catalogStateViews() {
        when (catalogLoad) {
            Load.ERROR -> add(ui.errCard(getString(R.string.catalog_error_title), getString(R.string.catalog_error_sub), getString(R.string.btn_retry)) {
                loadCatalog(force = true)
            })
            else -> add(ui.progress().apply { isIndeterminate = true })
        }
    }

    /** 目録のアドオンを 1 行ずつ（インストール・アップデート・インストール済み） */
    private fun catalogRows(card: LinearLayout, catalog: io.github.mrdorachan.evenhubbackend.addon.Catalog, install: (CatalogAddon) -> Unit) {
        catalog.addons.forEach { c ->
            card.addView(ui.divider())
            val info = AddonInfo.find(this, c.id) ?: AddonInfo.of(c)
            card.addView(ui.row(12).apply {
                gravity = Gravity.TOP
                addView(ui.icon(info.icon, info.color, 40, 22))
                addView(ui.column(4).apply {
                    addView(ui.ttl(c.name.pick().ifBlank { c.id }))
                    addView(ui.sub(c.summary.pick()))
                    addView(ui.sub(catMeta(c)))
                    when {
                        info.updateAvailable -> addView(ui.buttons(ui.button(getString(R.string.btn_update)) { install(c) }))
                        info.installed -> addView(ui.buttons(ui.tag(getString(R.string.installed_tag))))
                        else -> addView(ui.buttons(ui.button(getString(R.string.btn_install)) { install(c) }))
                    }
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            })
        }
    }

    private fun add() {
        add(ui.h2(getString(R.string.official_h)))
        val catalog = CatalogClient.cached(this)
        if (catalog == null) {
            catalogStateViews()
        } else {
            add(ui.card().apply {
                // 取得元（値だけ）
                addView(ui.kv(listOf(getString(R.string.k_source) to
                    if (CatalogClient.bundledTestCatalog(this@MainActivity)) getString(R.string.source_test) else CatalogClient.sourceLabel(this@MainActivity))))
                catalogRows(this, catalog) { c -> runInstall(listOf(c)) { render() } }
            })
        }
        // ほかの開発者のアドオン：開発者向けオプションがオンのときだけ、GitHub のリポジトリか URL で探す
        add(ui.h2(getString(R.string.other_h)))
        if (!DevOptions.enabled(this)) {
            add(ui.card(0).apply {
                setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(4))
                addView(ui.navRow(getString(R.string.dev_title), getString(R.string.state_off), first = true) {
                    switchTab(Tab.SETTINGS, Screen.DevOptionsScreen)
                })
            })
            return
        }
        add(ui.card().apply {
            addView(ui.text(getString(R.string.ext_input), 13, Ui.MUTED))
            val input = android.widget.EditText(this@MainActivity).apply {
                setText(lastExternalInput)
                textSize = 15f
                isSingleLine = true
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
                contentDescription = getString(R.string.ext_input)
            }
            addView(input, ui.matchWrap())
            addView(ui.buttons(ui.button(getString(R.string.btn_search)) {
                lastExternalInput = input.text.toString().trim()
                if (lastExternalInput.isEmpty()) return@button
                val url = CatalogClient.externalUrl(lastExternalInput)
                externalError = null
                inBackground({ runCatching { CatalogClient.fetchExternal(this@MainActivity, url) } }) { r ->
                    if (r.isSuccess) push(Screen.External(url)) else {
                        externalError = r.exceptionOrNull()?.message
                        render()
                    }
                }
            }))
            externalError?.let { addView(ui.errCard(getString(R.string.catalog_error_title), it), ui.matchWrap()) }
        })
    }

    private var lastExternalInput = ""
    private var externalError: String? = null

    /** ほかの開発者の目録：提供元（名前・公開鍵の SHA-256・登録したか）とアドオン */
    private fun external(url: String) {
        val catalog = CatalogClient.externalCached(this, url)
        val pub = catalog?.publisher
        if (catalog == null || pub == null || !DevOptions.enabled(this)) {
            goBack()
            return
        }
        val registered = Publishers.registered(this, pub.fingerprint)
        add(ui.card().apply {
            addView(ui.kv(listOf(
                getString(R.string.k_publisher) to pub.name,
                getString(R.string.k_signer) to io.github.mrdorachan.evenhubbackend.addon.format.Crypto.displayFingerprint(pub.fingerprint),
                getString(R.string.k_status) to getString(if (registered) R.string.pub_registered else R.string.pub_unregistered),
                getString(R.string.k_source) to url,
            )))
        })
        add(ui.card().apply {
            addView(ui.h2(getString(R.string.other_h)))
            catalogRows(this, catalog) { c -> installExternal(url, pub, c) }
        })
    }

    /** ほかの開発者のアドオンを入れる。提供元が未登録なら、公開鍵の SHA-256 を見せて登録してから */
    private fun installExternal(url: String, pub: io.github.mrdorachan.evenhubbackend.addon.Publisher, c: CatalogAddon) {
        val go = {
            runInstall(listOf(c)) { failed ->
                if (c.id !in failed) AddonSources.set(this, c.id, url)
                render()
            }
        }
        if (Publishers.registered(this, pub.fingerprint)) {
            go()
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.reg_title)
            .setMessage(getString(R.string.reg_msg, pub.name, io.github.mrdorachan.evenhubbackend.addon.format.Crypto.displayFingerprint(pub.fingerprint)))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.btn_reg_install) { _, _ ->
                when (Publishers.add(this, pub)) {
                    Publishers.AddResult.Ok -> go()
                    Publishers.AddResult.Conflict -> AlertDialog.Builder(this).setTitle(R.string.err_install_title)
                        .setMessage(R.string.reg_conflict).setPositiveButton(R.string.ok, null).show()
                }
            }
            .show()
    }

    // ── 開発者向けオプション ───────────────────────────────

    private fun devOptions() {
        val on = DevOptions.enabled(this)
        add(ui.card().apply {
            addView(ui.row(12).apply {
                addView(ui.ttl(getString(R.string.dev_title)), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(ui.switch(on, getString(R.string.dev_title)) { want ->
                    if (!want) {
                        setDevOptions(false)
                    } else {
                        // オンにする前に、注意を出して確かめる
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle(R.string.dev_dlg_title)
                            .setMessage(getString(R.string.dev_dlg_1) + "\n\n" + getString(R.string.dev_dlg_2))
                            .setNegativeButton(R.string.cancel) { _, _ -> render() }
                            .setOnCancelListener { render() }
                            .setPositiveButton(R.string.btn_turn_on) { _, _ -> setDevOptions(true) }
                            .show()
                    }
                })
            })
        })
        if (!on) return
        add(ui.card().apply {
            addView(ui.h2(getString(R.string.trusted_h)))
            val list = Publishers.all(this@MainActivity)
            if (list.isEmpty()) addView(ui.sub(getString(R.string.trusted_none)))
            list.forEachIndexed { i, p ->
                if (i > 0) addView(ui.divider())
                addView(ui.row(12).apply {
                    addView(ui.column(2).apply {
                        addView(ui.ttl(p.name))
                        addView(ui.text(io.github.mrdorachan.evenhubbackend.addon.format.Crypto.displayFingerprint(p.fingerprint), 12, Ui.MUTED, mono = true))
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(ui.button(getString(R.string.btn_remove), outline = true, color = Ui.RED) {
                        AlertDialog.Builder(this@MainActivity)
                            .setMessage(getString(R.string.remove_pub_q, p.name))
                            .setNegativeButton(R.string.cancel, null)
                            .setPositiveButton(R.string.btn_remove) { _, _ ->
                                inBackground({
                                    Publishers.remove(this@MainActivity, p.fingerprint)
                                    AddonRegistry.reload(this@MainActivity)
                                }) { render() }
                            }
                            .show()
                    })
                })
            }
        })
        add(ui.buttons(ui.button(getString(R.string.btn_add_addon), outline = true) { switchTab(Tab.ADDONS, Screen.Add) }))
    }

    private fun setDevOptions(on: Boolean) {
        inBackground({
            DevOptions.setEnabled(this, on)
            AddonRegistry.reload(this) // ほかの開発者のアドオンを読み込む・やめる
        }) { render() }
    }

    // ── 設定 ───────────────────────────────────────────────

    private fun settings() {
        val enabled = Prefs.bridgeEnabled(this)
        val state = ui.sub("").apply { setTextColor(Ui.TEXT) }
        add(ui.column(10).apply {
            background = ui.rounded(Color.WHITE, 10, Ui.BORDER)
            setPadding(ui.dp(18), ui.dp(18), ui.dp(18), ui.dp(18))
            addView(ui.row(12).apply {
                addView(ui.text(getString(R.string.srv_title), 17, Ui.TEXT, bold = true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(ui.switch(enabled, getString(R.string.srv_title)) { on ->
                    Prefs.setBridgeEnabled(this@MainActivity, on)
                    if (on) ensurePostNotifPermission()
                    syncService()
                    render()
                })
            })
            addView(state)
        })
        val updateState = {
            state.text = when {
                BridgeService.lastError != null -> "⚠ " + BridgeService.lastError
                !Prefs.bridgeEnabled(this) -> getString(R.string.srv_off)
                !BridgeService.isRunning -> getString(R.string.srv_starting)
                else -> getString(R.string.srv_on, BridgeService.PORT)
            }
        }
        updateState()
        refreshers.add(updateState)

        val keyText = ui.mono(mask(Prefs.token(this)))
        add(ui.card().apply {
            addView(ui.ttl(getString(R.string.key_title)))
            addView(keyText)
            addView(ui.buttons(
                ui.button(getString(R.string.btn_copy)) {
                    val cm = getSystemService(ClipboardManager::class.java)
                    val clip = ClipData.newPlainText("access key", Prefs.token(this@MainActivity))
                    // 秘密の値として扱う（ClipDescription.EXTRA_IS_SENSITIVE。Android 13 から、コピーしたときの表示で値を伏せる）
                    clip.description.extras = android.os.PersistableBundle().apply {
                        putBoolean("android.content.extra.IS_SENSITIVE", true)
                    }
                    cm.setPrimaryClip(clip)
                    Toast.makeText(this@MainActivity, R.string.key_copied, Toast.LENGTH_SHORT).show()
                },
                ui.button(getString(R.string.btn_regen), outline = true) {
                    AlertDialog.Builder(this@MainActivity)
                        .setMessage(R.string.regen_q)
                        .setNegativeButton(R.string.cancel, null)
                        .setPositiveButton(R.string.btn_regen) { _, _ -> keyText.text = mask(Prefs.newToken(this@MainActivity)) }
                        .show()
                },
            ))
        })

        val pm = getSystemService(PowerManager::class.java)
        val unrestricted = pm?.isIgnoringBatteryOptimizations(packageName) == true
        // バッテリーの最適化：「制限なし」なら値だけ、そうでなければ知らせ（何が起きるか）と［設定を開く］
        if (unrestricted) {
            add(ui.card().apply { addView(ui.kv(listOf(getString(R.string.bat_title) to getString(R.string.bat_ok)))) })
        } else {
            add(ui.askCard(getString(R.string.bat_ng_title), getString(R.string.bat_ng), getString(R.string.btn_bat)) {
                openSettings(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            })
        }
        add(ui.card(0).apply {
            setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(4))
            addView(ui.navRow(getString(R.string.dev_title), getString(if (DevOptions.enabled(this@MainActivity)) R.string.dev_on else R.string.state_off), first = true) {
                push(Screen.DevOptionsScreen)
            })
            addView(ui.divider())
            addView(ui.navRow(getString(R.string.replay)) {
                tab = Tab.SETUP
                setSetupStep(Screen.Intro)
            })
        })
        add(ui.card().apply {
            addView(ui.ttl(getString(R.string.about_title)))
            addView(ui.kv(listOf(
                getString(R.string.k_version) to appVersion(),
                getString(R.string.about_license) to getString(R.string.about_license_v),
            )))
            addView(ui.sub(getString(R.string.unofficial)))
            addView(ui.sub(getString(R.string.about_credit)))
            addView(ui.navRow(getString(R.string.about_license_full)) { showLicenses() })
        })
    }

    /**
     * ライセンスの全文（GlassPort・元にしたコード・フォント・ライブラリ）。ビルドのときに assets/licenses/ に
     * `01-….txt` の名前で入れ、それぞれの先頭に見出しの行がある（app/build.gradle.kts の copyLicenses）。
     */
    private fun showLicenses() {
        val text = (assets.list("licenses") ?: emptyArray()).sorted().joinToString("\n\n────────\n\n") { name ->
            assets.open("licenses/$name").bufferedReader().use { it.readText().trim() }
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.about_license_full)
            .setMessage(text)
            .setPositiveButton(R.string.ok, null)
            .show()
    }

    private fun mask(token: String) = "•".repeat(12) + token.takeLast(4)

    // ── 取得（インストール・アップデート） ───────────────────

    /**
     * [list] を順に取得して入れる。取得中は下から出る表示に、名前・ファイル・進み具合・［キャンセル］を出す。
     * 失敗したら、理由の窓を出してそこで止める。[onDone] には入らなかったアドオンの id を渡す。
     */
    private fun runInstall(list: List<CatalogAddon>, onDone: (Set<String>) -> Unit) {
        if (jobDialog != null || list.isEmpty()) return
        val cancel = AtomicBoolean(false)
        jobCancel = cancel
        val title = ui.ttl("")
        val file = ui.sub("")
        val bar = ui.progress()
        val step = ui.sub("")
        val content = ui.column(12).apply {
            setPadding(ui.dp(20), ui.dp(22), ui.dp(20), ui.dp(24))
            background = ui.rounded(Color.WHITE, 24)
            addView(title)
            addView(file)
            addView(bar, ui.matchWrap())
            addView(step)
            addView(ui.buttons(ui.button(getString(R.string.cancel), outline = true) { cancel.set(true) }))
        }
        val dialog = Dialog(this).apply {
            setContentView(content)
            setCancelable(false)
            window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            window?.setGravity(Gravity.BOTTOM)
            window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            show()
        }
        jobDialog = dialog
        val failed = mutableSetOf<String>()
        thread(name = "addon-install") {
            var error: AddonInstaller.Result.Failed? = null
            for ((i, a) in list.withIndex()) {
                if (cancel.get()) {
                    failed.addAll(list.drop(i).map { it.id })
                    break
                }
                val name = a.name.pick().ifBlank { a.id }
                runOnUiThread {
                    title.text = name
                    file.text = "${a.id}-${a.version}.addon" + if (a.size > 0) "（${getString(R.string.size_kb, ((a.size + 1023) / 1024).toInt())}）" else ""
                }
                val r = AddonInstaller.install(this, a, cancel) { s, pct ->
                    runOnUiThread {
                        step.text = getString(if (s == AddonInstaller.Step.DOWNLOAD) R.string.fetch_dl else R.string.fetch_check)
                        bar.progress = if (s == AddonInstaller.Step.DOWNLOAD) pct / 2 else 50 + pct / 2
                    }
                }
                if (r is AddonInstaller.Result.Failed) {
                    failed.addAll(list.drop(i).map { it.id })
                    if (r.kind != AddonInstaller.Kind.CANCELLED) error = r
                    break
                }
            }
            runOnUiThread {
                dialog.dismiss()
                jobDialog = null
                jobCancel = null
                error?.let { showInstallError(it) }
                onDone(failed)
            }
        }
    }

    private fun showInstallError(e: AddonInstaller.Result.Failed) {
        val (title, msg) = when (e.kind) {
            AddonInstaller.Kind.SIGNATURE -> R.string.sig_err_title to R.string.sig_err_sub
            AddonInstaller.Kind.HASH -> R.string.err_install_title to R.string.err_hash_sub
            AddonInstaller.Kind.NETWORK -> R.string.err_install_title to R.string.catalog_error_sub
            AddonInstaller.Kind.DOWNGRADE -> R.string.err_install_title to R.string.err_downgrade_sub
            AddonInstaller.Kind.BACKEND_TOO_OLD -> R.string.err_install_title to R.string.err_backend_old_sub
            AddonInstaller.Kind.SIGNER_CHANGED -> R.string.err_install_title to R.string.err_signer_sub
            else -> R.string.err_install_title to R.string.err_other_sub
        }
        AlertDialog.Builder(this).setTitle(title).setMessage(msg).setPositiveButton(R.string.ok, null).show()
    }

    // ── 目録 ───────────────────────────────────────────────

    private fun loadCatalog(force: Boolean) {
        if (catalogLoad == Load.LOADING) return
        catalogLoad = Load.LOADING
        if (force) render()
        inBackground({
            runCatching { if (force) CatalogClient.refresh(this) else CatalogClient.refreshIfDue(this) }.getOrNull()
        }) { c ->
            catalogLoad = if (c != null || CatalogClient.cached(this) != null) Load.OK else Load.ERROR
            render()
        }
    }

    // ── そのほか ───────────────────────────────────────────

    private fun permLabels(perms: List<String>): String =
        if (perms.isEmpty()) getString(R.string.perm_none)
        else perms.joinToString(getString(R.string.list_sep)) {
            when (it) {
                "notification-access" -> getString(R.string.perm_notification_access)
                "package-names" -> getString(R.string.perm_package_names)
                "network" -> getString(R.string.perm_network)
                else -> it
            }
        }

    /** 時間のかかること（署名の確認・ファイルの読み書き）を裏で行い、終わったら画面で [then] */
    private fun <T> inBackground(work: () -> T, then: (T) -> Unit) {
        thread {
            val r = work()
            runOnUiThread { if (!isFinishing) then(r) }
        }
    }

    /** 通知へのアクセスの設定。Android 11 からは、一覧ではなくこのアプリの画面を直接開く */
    private fun openNotificationAccessSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val i = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(
                    Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                    android.content.ComponentName(this, io.github.mrdorachan.evenhubbackend.media.MediaAccessService::class.java).flattenToString(),
                )
            try {
                startActivity(i)
                return
            } catch (_: Exception) {
                // 開けない機種は一覧へ
            }
        }
        openSettings(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    }

    private fun openSettings(i: Intent) {
        try {
            startActivity(i)
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    private fun ensurePostNotifPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            postNotifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    /** スイッチに合わせてサービスを動かす・止める */
    private fun syncService() {
        val i = Intent(this, BridgeService::class.java)
        if (Prefs.bridgeEnabled(this)) {
            i.action = BridgeService.ACTION_START
            ContextCompat.startForegroundService(this, i)
        } else {
            i.action = BridgeService.ACTION_STOP
            startService(i)
        }
    }

    @Suppress("DEPRECATION")
    private fun appVersion(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: ""
    } catch (_: Exception) {
        ""
    }

    override fun onDestroy() {
        jobCancel?.set(true)
        jobDialog?.dismiss()
        super.onDestroy()
    }
}
