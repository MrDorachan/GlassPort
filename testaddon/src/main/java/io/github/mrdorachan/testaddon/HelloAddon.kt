package io.github.mrdorachan.testaddon

import io.github.mrdorachan.evenhubbackend.addon.sdk.Addon
import io.github.mrdorachan.evenhubbackend.addon.sdk.AddonHost
import io.github.mrdorachan.evenhubbackend.addon.sdk.AddonRequest
import io.github.mrdorachan.evenhubbackend.addon.sdk.AddonResponse
import io.github.mrdorachan.evenhubbackend.addon.sdk.AddonForm
import io.github.mrdorachan.evenhubbackend.addon.sdk.AddonSection
import io.github.mrdorachan.evenhubbackend.addon.sdk.FieldType
import io.github.mrdorachan.evenhubbackend.addon.sdk.FormAction
import io.github.mrdorachan.evenhubbackend.addon.sdk.FormField
import io.github.mrdorachan.evenhubbackend.addon.sdk.FormResult
import io.github.mrdorachan.evenhubbackend.addon.sdk.FormValues
import io.github.mrdorachan.evenhubbackend.addon.sdk.SectionAction
import io.github.mrdorachan.evenhubbackend.addon.sdk.SectionRef
import io.github.mrdorachan.evenhubbackend.addon.sdk.SectionRow
import io.github.mrdorachan.evenhubbackend.addon.sdk.SectionNotice
import io.github.mrdorachan.evenhubbackend.addon.sdk.SectionValue
import io.github.mrdorachan.evenhubbackend.addon.sdk.SectionEvent
import io.github.mrdorachan.evenhubbackend.addon.sdk.SectionProgress
import io.github.mrdorachan.evenhubbackend.addon.sdk.SectionStat
import io.github.mrdorachan.evenhubbackend.addon.sdk.SectionTable
import io.github.mrdorachan.evenhubbackend.addon.sdk.StatusKind
import io.github.mrdorachan.evenhubbackend.addon.sdk.StatusTag
import org.json.JSONObject

/**
 * 試験用のアドオン。
 *
 *   GET  /hello        -> {"ok":true,"addon":"hello","message":"hello from add-on","count":N}
 *   POST /hello/count  -> 数を 1 つ増やして保存する（GET 以外なので本体が鍵を求める）
 *   GET  /hello/boom   -> 例外を投げる（本体がこのアドオンだけを止めるかの試験）
 *
 * アドオンの画面には面を 3 つ並べる（面の部品の試験）：
 *   names   … 行（押すとフォーム）と［Add］（フォームを開くボタン）
 *   paired  … 行の右の［Unpair］（確かめの文つき。押すと消える）
 *   counter … 文だけの行と［Reset］（フォームを開かないボタン）
 *   status  … 知らせの帯・名前と値（時刻）・状態の札・スイッチの行
 *   usage   … 大きな数・進み具合・表・出来事の記録、数の札と新しい印の行
 *   names が空のときは、空のときの案内と［Add name］を真ん中に出す
 */
class HelloAddon : Addon {
    private lateinit var host: AddonHost

    override fun onLoad(host: AddonHost) {
        this.host = host
        host.log("loaded (backend ${host.backendVersion})")
    }

    override fun handle(request: AddonRequest): AddonResponse? = when {
        request.path == "" && request.method == "GET" -> AddonResponse.json(
            JSONObject()
                .put("ok", true)
                .put("addon", host.addonId)
                .put("message", "hello from add-on")
                .put("count", count()),
        )
        request.path == "/count" && request.method == "POST" -> {
            host.settings.putString("count", (count() + 1).toString())
            AddonResponse.json(JSONObject().put("ok", true).put("count", count()))
        }
        request.path == "/boom" -> throw IllegalStateException("boom")
        else -> null
    }

    override fun health(out: JSONObject) {
        out.put("hello", true)
    }

    private fun count(): Int = host.settings.getString("count")?.toIntOrNull() ?: 0

    private fun names(): List<String> = host.settings.getString("names")?.split('\n')?.filter { it.isNotBlank() }.orEmpty()

    private fun saveNames(list: List<String>) = host.settings.putString("names", list.joinToString("\n"))

    override fun sections(): List<AddonSection> = listOf(
        AddonSection(
            id = "names",
            title = "Names",
            rows = names().map { SectionRow(it, it, lines = listOf("saved name"), badge = "TEST", form = true) },
            empty = "No names yet",
            actions = listOf(SectionAction("add", "Add name", form = true)),
        ),
        AddonSection(
            id = "paired",
            title = "Paired device",
            rows = host.settings.getString("paired")?.let { listOf(SectionRow("dev", it, time = pairedAt(), timeLabel = "Paired", actions = listOf(
                SectionAction("unpair", "Unpair", danger = true, confirm = "Unpair $it?"),
            ))) }.orEmpty(),
            empty = "Not paired",
            actions = if (host.settings.getString("paired") == null) listOf(SectionAction("pair", "Pair")) else emptyList(),
        ),
        AddonSection(id = "counter", title = "Counter", help = "POST /hello/count adds one", lines = listOf("count: ${count()}"),
            actions = listOf(SectionAction("reset", "Reset", danger = true, confirm = "Reset the count?"))),
        AddonSection(
            id = "status",
            title = "Status",
            notices = if (on()) emptyList() else listOf(SectionNotice(StatusKind.WAITING, "Sync is off", SectionAction("enable", "Turn on"))),
            values = listOf(
                SectionValue("Loaded", time = loadedAt),
                SectionValue("URL", "http://127.0.0.1:8770/hello", copyable = true),
            ),
            rows = listOf(
                SectionRow("sync", "Sync", toggle = on(), status = if (on()) StatusTag(StatusKind.OK, "Running") else StatusTag(StatusKind.OFF, "Stopped")),
                SectionRow("check", "Last check", status = StatusTag(StatusKind.ERROR, "Failed"), time = loadedAt - 26 * 3_600_000L),
            ),
        ),
        AddonSection(
            id = "usage",
            title = "Usage",
            stats = listOf(SectionStat(names().size.toString(), "Names"), SectionStat(count().toString(), "Count"), SectionStat("134", "Today")),
            progress = listOf(
                SectionProgress("Monthly calls", 1240, 5000, "1,240 / 5,000"),
                SectionProgress("Sending", text = "No end known"),
            ),
            table = SectionTable(
                columns = listOf("App", "API", "Today"),
                rows = listOf(listOf("Demo", "read", "128"), listOf("Demo", "write", "4"), listOf("Other app", "read", "310")),
                numeric = setOf(2),
            ),
            events = listOf(
                SectionEvent(loadedAt, "Loaded the test add-on"),
                SectionEvent(loadedAt - 17 * 60_000L, "Allowed Demo"),
                SectionEvent(loadedAt - 30 * 3_600_000L, "api.example.com returned 401", StatusKind.ERROR),
            ),
            rows = listOf(
                SectionRow("apis", "Registered APIs", count = 3, form = false),
                SectionRow("apps", "Apps", lines = listOf("A new app asks to connect"), mark = true),
            ),
        ),
        AddonSection(id = "banner", title = "", notices = listOf(SectionNotice(StatusKind.OK, "Test add-on is loaded"))),
    )

    private val loadedAt = System.currentTimeMillis()

    private fun on(): Boolean = host.settings.getString("sync") == "true"

    private fun pairedAt(): Long? = host.settings.getString("pairedAt")?.toLongOrNull()

    override fun sectionToggle(ref: SectionRef, on: Boolean): FormResult {
        if (ref.section != "status" || ref.row != "sync") return FormResult.Error("unsupported")
        host.settings.putString("sync", on.toString())
        return FormResult.Ok()
    }

    override fun sectionForm(ref: SectionRef): AddonForm? = when (ref.section) {
        "names" -> AddonForm(
            title = ref.row ?: "Add name",
            fields = listOf(FormField("name", FieldType.TEXT, "Name", value = ref.row ?: "")),
            actions = listOfNotNull(
                FormAction("save", "Save"),
                ref.row?.let { FormAction("delete", "Delete", danger = true, confirm = "Delete $it?") },
            ),
        )
        else -> null
    }

    override fun sectionSubmit(ref: SectionRef, actionId: String, values: FormValues): FormResult {
        val rest = names().filter { it != ref.row }
        return when (actionId) {
            "save" -> {
                val name = values["name"].trim()
                if (name.isEmpty()) return FormResult.Error("Enter a name")
                saveNames(rest + name)
                FormResult.Ok("Saved", close = true)
            }
            "delete" -> {
                saveNames(rest)
                FormResult.Ok("Deleted", close = true)
            }
            else -> FormResult.Error("unsupported")
        }
    }

    override fun sectionRun(ref: SectionRef): FormResult = when (ref.section to ref.action) {
        "paired" to "pair" -> {
            host.settings.putString("paired", "Test PC")
            host.settings.putString("pairedAt", System.currentTimeMillis().toString())
            FormResult.Ok("Paired")
        }
        "status" to "enable" -> { host.settings.putString("sync", "true"); FormResult.Ok() }
        "paired" to "unpair" -> { host.settings.putString("paired", null); FormResult.Ok("Unpaired") }
        "counter" to "reset" -> { host.settings.putString("count", "0"); FormResult.Ok() }
        else -> FormResult.Error("unsupported")
    }
}
