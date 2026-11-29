package io.github.mrdorachan.addon.tapeport

import io.github.mrdorachan.evenhubbackend.addon.sdk.Addon
import io.github.mrdorachan.evenhubbackend.addon.sdk.AddonFeatures
import io.github.mrdorachan.evenhubbackend.addon.sdk.AddonForm
import io.github.mrdorachan.evenhubbackend.addon.sdk.AddonHost
import io.github.mrdorachan.evenhubbackend.addon.sdk.AddonRequest
import io.github.mrdorachan.evenhubbackend.addon.sdk.AddonResponse
import io.github.mrdorachan.evenhubbackend.addon.sdk.AddonSection
import io.github.mrdorachan.evenhubbackend.addon.sdk.AddonStatus
import io.github.mrdorachan.evenhubbackend.addon.sdk.FieldType
import io.github.mrdorachan.evenhubbackend.addon.sdk.FormAction
import io.github.mrdorachan.evenhubbackend.addon.sdk.FormField
import io.github.mrdorachan.evenhubbackend.addon.sdk.FormResult
import io.github.mrdorachan.evenhubbackend.addon.sdk.FormValues
import io.github.mrdorachan.evenhubbackend.addon.sdk.SectionAction
import io.github.mrdorachan.evenhubbackend.addon.sdk.SectionNotice
import io.github.mrdorachan.evenhubbackend.addon.sdk.SectionRef
import io.github.mrdorachan.evenhubbackend.addon.sdk.SectionRow
import io.github.mrdorachan.evenhubbackend.addon.sdk.SectionValue
import io.github.mrdorachan.evenhubbackend.addon.sdk.StatusKind
import io.github.mrdorachan.evenhubbackend.addon.sdk.StatusTag
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * TapePort：グラスのアプリ Pocket Tape から音を受け取り、Opus にしてスマホに保存する。
 * 保存した録音は、本体の PC 連携（host.pc）に「PC が取りに来たら渡す」と預ける（PC との連携と送りは本体が持つ）。
 * 前に付く `/tapeport` は省いて書く。
 *
 *   GET  /status              {"ok","ready","recording","seconds","freeBytes"}（録音の名前や中身は返さない）
 *   POST /start               新しい録音を始める（本文 {"source":"glasses","continues"?:"<前の録音の id>"}）→ {"id"}
 *   POST /audio?id=<id>       いま録っている録音に生の音（16kHz・16bit・モノラル）を足す。1 回 1MB まで。
 *                             空きが 32MB を切った・1 本が 12 時間を超えたら、それまでの分を保存して閉じ 507（stopReason full・limit）
 *   POST /stop?id=<id>        止める（本文はアプリ側の数。録音の横の .json に入る）
 *   GET  /list                スマホの録音（新しい順。名前・★・PC が受け取ったか）と、PC へ送ってスマホから消した記録
 *   GET  /file?id=<id>        録音の Ogg Opus（audio/ogg。Range の 1 つの範囲に答える）。録音中の id は 409
 *   POST /meta?id=<id>        名前と ★（本文 {"name"?: 60 文字まで・空で消す, "star"?: true/false}）
 *   POST /delete?id=<id>      録音を消す（録音中の id は 409）
 *   POST /forget?id=<id>      PC へ送ってスマホから消した記録を一覧から消す
 *
 * どの口も鍵なしで受ける。受けるのは、Origin の無い要求（このスマホのアプリ）と、Origin が http://127.0.0.1:<ポート> か http://localhost:<ポート> の要求
 * （Even アプリの中の Pocket Tape）だけ。ほかの Origin（ブラウザのウェブページなど）は 403 で断る。
 * 行き先の名前（Host）が 127.0.0.1・localhost・[::1] でない要求も 403 で断る（DNS リバインディングのため）。
 * ブラウザの要求（Sec-Fetch-Site が付く）で Origin が無い物も 403 で断る（ほかのページの <audio> の src など）。
 * 本体のアクセスキーを求めないのは、権限 own-auth で TapePort が自分で決めているため。
 * 使う人の触る所（一覧・再生・名前・★・消す）は Pocket Tape のスマホの画面。TapePort の画面は保存の状態と見るだけの一覧（消すだけできる）。
 * 止めたら .opus と .json を host.pc に預ける。PC が受け取ったら、本体の「PC 連携」の消す時期に従って消す。
 * 印（star）の録音は受け取られたあとも消さない。名前・印を変えたら .json を預け直す（音は渡し直さない）。
 */
class TapePortAddon : Addon {
    private lateinit var host: AddonHost
    private var root: File? = null
    private var recorder: Recorder? = null
    private var problem: String? = null
    private val ja get() = host.language == "ja"

    /** 裏の係（1 本）。止まった録音を閉じる・消す時期の片付け */
    private val worker = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "tapeport-work").apply { isDaemon = true } }
    /** 本体の PC 連携があるか */
    private var hasPc = false

    override fun onLoad(host: AddonHost) {
        this.host = host
        val features = runCatching { host.features }.getOrDefault(emptySet())
        hasPc = AddonFeatures.PC in features
        if (AddonFeatures.FILES !in features || AddonFeatures.OWN_AUTH !in features) {
            problem = t("GlassPort を新しいバージョンにしてください", "Please update GlassPort.")
            return
        }
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) {
            // Opus の圧縮（MediaCodec）は Android 10 から
            problem = t("Android 10 以降が必要です", "Requires Android 10 or later.")
            return
        }
        val dir = host.files.dir
        root = dir
        // 途中の録音を拾う。失敗してもアドオンは読み込む（拾えなかった物は active に残り、次の起動でもう一度試す）
        runCatching { Recorder.recoverLeftovers(dir) }.onFailure { host.log("tapeport: recover: ng ${it.javaClass.simpleName}") }
        if (hasPc) {
            host.pc.onTaken { runCatching { worker.execute { cleanup() } } }
            // 前から残っている録音（強制終了から拾った物も）を預け直す（同じ中身なら本体は受け取り済みのまま）
            worker.execute { runCatching { recordings().forEach { offer(it.id) } } }
        }
        worker.scheduleWithFixedDelay({ stopIfIdle() }, 30, 30, TimeUnit.SECONDS)
        worker.scheduleWithFixedDelay({ runCatching { cleanup() } }, 1, 60, TimeUnit.MINUTES)
    }

    /** 録音 [id] の .opus と .json を本体の PC 連携に預ける */
    private fun offer(id: String) {
        if (!hasPc) return
        val (opus, json) = files(id)
        if (opus.exists()) runCatching { host.pc.offer(opus, opus.name) }
        if (json.exists()) runCatching { host.pc.offer(json, json.name) }
    }

    override fun onUnload() {
        worker.shutdownNow()
        synchronized(this) { recorder?.let { finish(it, "unloaded", null) } }
    }

    // ── HTTP ──────────────────────────────────────────────

    /** POST はすべて本体のアクセスキーを求めずに受ける（own-auth。どの口も鍵なし） */
    override fun checksOwnKey(method: String, prefix: String, path: String): Boolean =
        method == "POST" && (path in ADD_PATHS || path in EDIT_POSTS)

    override fun handle(request: AddonRequest): AddonResponse? {
        val path = request.path
        // 呼び出し元：Origin の無い要求（このスマホのアプリ）と、Even アプリの中の Pocket Tape（http://127.0.0.1:<ポート> か http://localhost:<ポート>）だけを受ける。
        // ブラウザのウェブページなど、ほかの Origin は断る（GET・POST・どの口も同じ）
        // 行き先の名前（Host）が 127.0.0.1・localhost・[::1] でない要求は断る（DNS リバインディング：
        // ほかの名前のページが自分の名前の行き先を 127.0.0.1 に切り替えると、同じオリジンの GET には Origin が付かないため）
        val host = request.headers["host"]?.trim()
        if (host == null || !HOST_OK.matches(host)) {
            noteRejected("host " + (host ?: "(none)"))
            return error(403, "host not allowed")
        }
        val origin = request.headers["origin"]
        if (origin != null && !ORIGIN_OK.matches(origin.trim())) {
            noteRejected(origin.trim())
            return error(403, "origin not allowed")
        }
        // ブラウザの要求（Sec-Fetch-Site が付く）で Origin が無い物は断る（ほかのページの <audio> の src など、no-cors の読み。
        // Pocket Tape は crossOrigin を付けて読むので Origin が付く。ブラウザでないこのスマホのアプリは Sec-Fetch-* を付けない）
        val site = request.headers["sec-fetch-site"]
        if (origin == null && site != null) {
            noteRejected("no origin, sec-fetch-site " + site.trim().take(20))
            return error(403, "origin required")
        }
        if (request.method == "GET") {
            return when {
                path == "/status" || path.isEmpty() -> ok(statusJson())
                path == "/list" -> ok(list())
                path == "/file" -> if (root == null) error(503, problem ?: "not ready") else file(request)
                else -> null
            }
        }
        if (request.method != "POST") return null
        if (path in EDIT_POSTS) {
            if (root == null) return error(503, problem ?: "not ready")
            val id = request.query["id"]?.firstOrNull() ?: ""
            return when (path) {
                "/meta" -> meta(id, body(request))
                "/delete" -> delete(id)
                else -> if (forgetSent(id)) ok(JSONObject().put("ok", true)) else error(404, "not found")
            }
        }
        if (path !in ADD_PATHS) return null
        val root = root ?: return error(503, problem ?: "not ready")
        return when (path) {
            "/start" -> start(root, body(request))
            "/audio" -> audio(request)
            else -> stop(request)
        }
    }

    /** 録音の Ogg Opus を返す。`Range: bytes=a-b`（1 つの範囲）なら 206 でその部分 */
    @Synchronized
    private fun file(request: AddonRequest): AddonResponse {
        val id = request.query["id"]?.firstOrNull() ?: ""
        if (!ID_RULE.matches(id)) return error(400, "bad id")
        if (recorder?.id == id) return error(409, "recording")
        val (opus, _) = files(id)
        if (!opus.exists()) return error(404, "not found")
        val size = opus.length()
        val m = Regex("^bytes=([0-9]*)-([0-9]*)$").find(request.headers["range"]?.trim() ?: "")
        if (m != null && size > 0) {
            val (a, b) = m.destructured
            val (from, to) = when {
                a.isEmpty() && b.isEmpty() -> return error(416, "bad range")
                a.isEmpty() -> maxOf(0L, size - (b.toLongOrNull() ?: return error(416, "bad range"))) to size - 1 // 最後の b バイト
                else -> (a.toLongOrNull() ?: return error(416, "bad range")) to (b.toLongOrNull()?.coerceAtMost(size - 1) ?: (size - 1))
            }.let { (f, t) -> f to minOf(t, f + MAX_RANGE - 1) } // 1 回に返すのは MAX_RANGE まで（続きは次の Range で）
            if (from >= size || from > to) {
                return AddonResponse(416, "application/json; charset=utf-8",
                    JSONObject().put("ok", false).put("error", "bad range").toString().toByteArray(),
                    mapOf("Content-Range" to "bytes */$size"))
            }
            val buf = ByteArray((to - from + 1).toInt())
            java.io.RandomAccessFile(opus, "r").use { it.seek(from); it.readFully(buf) }
            return AddonResponse(206, "audio/ogg", buf, mapOf("Content-Range" to "bytes $from-$to/$size", "Accept-Ranges" to "bytes"))
        }
        // Range の無い要求：大きな録音は丸ごとは返さない（メモリに載せきれないため。Range で読む）
        if (size > MAX_WHOLE) {
            return AddonResponse(413, "application/json; charset=utf-8",
                JSONObject().put("ok", false).put("error", "too large, use range").put("size", size).toString().toByteArray(),
                mapOf("Accept-Ranges" to "bytes"))
        }
        return AddonResponse(200, "audio/ogg", opus.readBytes(), mapOf("Accept-Ranges" to "bytes"))
    }

    /** スマホの録音（新しい順）と、PC へ送ってスマホから消した記録 */
    private fun list(): JSONObject {
        val arr = JSONArray()
        recordings().filter { it.id != recorder?.id }.forEach {
            arr.put(JSONObject().put("id", it.id).put("startedAt", it.startedAt).put("seconds", it.seconds)
                .put("bytes", it.bytes).put("state", it.state).put("sentAt", it.takenAt).put("name", it.name).put("star", it.star))
        }
        val sent = JSONArray()
        sentItems().forEach {
            sent.put(JSONObject().put("id", it.id).put("startedAt", it.startedAt).put("seconds", it.seconds)
                .put("name", it.name).put("sentAt", it.sentAt))
        }
        return JSONObject().put("ok", true).put("items", arr).put("sent", sent)
    }


    @Synchronized
    private fun start(root: File, body: JSONObject): AddonResponse {
        recorder?.let { finish(it, "replaced", null) }
        val source = body.optString("source", "glasses").take(20)
        val continues = body.optString("continues", "").takeIf { ID_RULE.matches(it) }
        val notBefore = host.settings.getString(LAST_START)?.toLongOrNull()?.plus(1000) ?: 0L
        val r = Recorder(root, source, body.optLong("clientStartedAt").takeIf { it > 0 }, continues, notBefore) { onPacket ->
            OpusEncoder(onPacket = onPacket)
        }
        host.settings.putString(LAST_START, r.startedAt.toString())
        recorder = r
        return ok(JSONObject().put("ok", true).put("id", r.id))
    }

    @Synchronized
    private fun audio(request: AddonRequest): AddonResponse {
        val r = recorder ?: return error(409, "not recording")
        if (request.query["id"]?.firstOrNull() != r.id) return error(409, "another recording")
        if (request.body.size % 2 != 0) return error(400, "odd length")
        val free = runCatching { host.files.freeBytes() }.getOrDefault(-1L)
        val full = free >= 0 && free < minFree()
        val limit = r.seconds >= MAX_SECONDS
        try {
            r.add(request.body)
        } catch (e: Exception) {
            // 圧縮か書き込みの失敗：それまでの分を保存して閉じる（録音を開いたままにしない）
            val out = finish(r, "error", null)
            return AddonResponse.json(out.put("ok", false).put("error", "write failed"), 500)
        }
        if (full || limit) {
            // 空きが無い・1 本の長さの上限：受けた分まで保存して閉じ、PC へ送る順番に入れる（置き場を埋めないため）
            val reason = if (full) "full" else "limit"
            val out = finish(r, reason, null)
            return AddonResponse.json(out.put("ok", false).put("error", reason), 507)
        }
        return ok(JSONObject().put("ok", true).put("seconds", r.seconds))
    }

    /** これより空きが少なくなったら録音を閉じる（試験では host.settings の testMinFree で変えられる） */
    private fun minFree(): Long = host.settings.getString(TEST_MIN_FREE)?.toLongOrNull() ?: MIN_FREE

    /** 名前と印を .json に書く（Pocket Tape の /meta と、試験の入口から）。.json を預け直す（PC が受け取ったあとなら .json だけ渡し直す）。印を外したら、消す時期に従って消す */
    @Synchronized
    private fun meta(id: String, body: JSONObject): AddonResponse {
        if (!ID_RULE.matches(id)) return error(400, "bad id")
        if (recorder?.id == id) return error(409, "recording")
        val (_, json) = files(id)
        if (!json.exists()) return error(404, "not found")
        val j = runCatching { JSONObject(json.readText()) }.getOrDefault(JSONObject())
        if (body.has("name")) {
            val name = if (body.isNull("name")) "" else body.optString("name").replace(Regex("[\\p{Cntrl}]"), " ").trim()
            if (name.codePointCount(0, name.length) > NAME_MAX) return error(400, "name too long")
            if (name.isEmpty()) j.remove("name") else j.put("name", name)
        }
        if (body.has("star")) {
            val star = body.opt("star") as? Boolean ?: return error(400, "bad star")
            j.put("star", star)
        }
        Recorder.writeAtomic(json, j.toString(2))
        offer(id)
        runCatching { worker.execute { cleanup() } }
        return ok(JSONObject().put("ok", true).put("id", id).put("name", j.optString("name", "")).put("star", j.optBoolean("star")))
    }

    @Synchronized
    private fun stop(request: AddonRequest): AddonResponse {
        val r = recorder ?: return error(409, "not recording")
        if (request.query["id"]?.firstOrNull() != r.id) return error(409, "another recording")
        if (request.body.size > MAX_STOP_BODY) return error(413, "body too large")
        val out = finish(r, "stopped", body(request))
        return ok(out)
    }

    /** 止めて保存する */
    private fun finish(r: Recorder, reason: String, client: JSONObject?): JSONObject {
        recorder = null
        // Recorder.stop は圧縮や書き込みが失敗しても、書けた分を done/ に移して .json を書く
        val (opus, _) = r.stop(reason, client)
        offer(r.id)
        return JSONObject().put("ok", true).put("id", r.id).put("seconds", r.seconds).put("bytes", opus.length())
    }

    @Synchronized
    private fun delete(id: String): AddonResponse {
        if (!ID_RULE.matches(id)) return error(400, "bad id")
        if (recorder?.id == id) return error(409, "recording")
        val (opus, json) = files(id)
        if (!opus.exists() && !json.exists()) return error(404, "not found")
        removeRecording(id)
        return ok(JSONObject().put("ok", true))
    }

    private fun removeRecording(id: String) {
        val (opus, json) = files(id)
        if (hasPc) {
            runCatching { host.pc.withdraw(opus) }
            runCatching { host.pc.withdraw(json) }
        }
        opus.delete()
        json.delete()
    }

    private fun stopIfIdle() {
        synchronized(this) {
            val r = recorder ?: return
            if (System.currentTimeMillis() - r.lastAudioAt > IDLE_MS) runCatching { finish(r, "idle", null) }
        }
    }

    private fun statusJson(): JSONObject {
        val r = recorder
        return JSONObject().put("ok", true).put("ready", root != null)
            .apply { problem?.let { put("problem", it) } }
            .put("recording", r != null)
            .put("seconds", r?.seconds ?: 0.0)
            .put("freeBytes", runCatching { host.files.freeBytes() }.getOrDefault(-1L))
    }

    // ── スマホに残っている録音 ──────────────────────────────

    /** [takenAt]：PC が .opus と .json の今の中身を両方受け取った日時（まだなら 0） */
    private class Item(
        val id: String, val startedAt: Long, val seconds: Double, val bytes: Long, val takenAt: Long,
        val name: String, val star: Boolean,
    ) {
        val state get() = if (takenAt > 0) "sent" else "waiting"
    }

    private fun files(id: String): Pair<File, File> {
        val done = File(root, "done")
        return File(done, "$id.opus") to File(done, "$id.json")
    }

    private fun recordings(): List<Item> {
        val done = File(root ?: return emptyList(), "done")
        return done.listFiles { f -> f.name.endsWith(".json") }.orEmpty().mapNotNull { f ->
            val id = f.nameWithoutExtension
            if (!ID_RULE.matches(id)) return@mapNotNull null
            val j = runCatching { JSONObject(f.readText()) }.getOrDefault(JSONObject())
            val opus = File(done, "$id.opus")
            val startedAt = j.optLong("startedAtMs").takeIf { it > 0 } ?: parseId(id) ?: f.lastModified()
            val taken = if (!hasPc) 0L else runCatching {
                val a = host.pc.takenAt(opus)
                val b = host.pc.takenAt(f)
                if (a > 0 && b > 0) maxOf(a, b) else 0L
            }.getOrDefault(0L)
            Item(id, startedAt, j.optDouble("seconds", 0.0), opus.length(), taken, j.optString("name", ""), j.optBoolean("star"))
        }.sortedByDescending { it.startedAt }
    }

    // ── 片付け ────────────────────────────────────────────

    /** PC が受け取った録音を、本体の「PC 連携」の消す時期に従って消す（印の録音は消さない） */
    @Synchronized
    private fun cleanup() {
        if (!hasPc || root == null) return
        val keep = runCatching { host.pc.keepAfterTaken }.getOrDefault("never")
        if (keep == "never") return
        val keepMs = when (keep) {
            "now" -> 0L
            "7d" -> 7L * 24 * 3600 * 1000
            else -> return // 知らない値は消さない
        }
        val now = System.currentTimeMillis()
        recordings().filter { it.takenAt > 0 && !it.star && now - it.takenAt >= keepMs && recorder?.id != it.id }
            .forEach { archive(it); removeRecording(it.id) }
    }

    // ── PC へ送ってスマホから消した録音の記録（一覧に「PC へ送りました」と残す。音はスマホに無い） ──

    /** id → {startedAt, seconds, bytes, name, sentAt}。host.settings に置く。新しい順に SENT_KEEP 件まで */
    private fun sentLog(): JSONObject = host.settings.getString(SENT_LOG)?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()

    private class Sent(val id: String, val startedAt: Long, val seconds: Double, val bytes: Long, val name: String, val sentAt: Long)

    private fun sentItems(): List<Sent> {
        val log = sentLog()
        return log.keys().asSequence().mapNotNull { id ->
            val o = log.optJSONObject(id) ?: return@mapNotNull null
            Sent(id, o.optLong("startedAt"), o.optDouble("seconds", 0.0), o.optLong("bytes"), o.optString("name", ""), o.optLong("sentAt"))
        }.sortedByDescending { it.startedAt }.toList()
    }

    @Synchronized
    private fun archive(it: Item) {
        val log = sentLog()
        log.put(it.id, JSONObject().put("startedAt", it.startedAt).put("seconds", it.seconds).put("bytes", it.bytes)
            .put("name", it.name).put("sentAt", it.takenAt))
        // 古い記録から捨てる
        val keep = log.keys().asSequence().map { k -> k to log.optJSONObject(k)?.optLong("startedAt") }.sortedByDescending { p -> p.second ?: 0L }
            .drop(SENT_KEEP).map { p -> p.first }.toList()
        keep.forEach { k -> log.remove(k) }
        host.settings.putString(SENT_LOG, log.toString())
    }

    @Synchronized
    private fun forgetSent(id: String): Boolean {
        val log = sentLog()
        if (log.remove(id) == null) return false
        host.settings.putString(SENT_LOG, log.toString())
        return true
    }

    // ── 画面 ──────────────────────────────────────────────

    override fun status(): AddonStatus {
        val rej = rejected
        return AddonStatus(
            canDo = listOf(
                t("Pocket Tape の録音を Opus にして、このスマホに保存します", "Saves Pocket Tape recordings on this phone as Opus."),
            ),
            sending = listOfNotNull(
                problem,
                rej?.let { t("断った呼び出し：${it.first} 件（最後：${it.second}）", "Requests refused: ${it.first} (last from ${it.second})") },
            ),
        )
    }

    /** 断った呼び出しの件数と、最後の Origin（起動してからの分。録音の中身や名前は残さない） */
    @Volatile private var rejected: Pair<Int, String>? = null

    private fun noteRejected(origin: String) {
        val shown = origin.take(80)
        val n = (rejected?.first ?: 0) + 1
        rejected = n to shown
        if (n <= 20 || n % 100 == 0) runCatching { host.log("tapeport: origin refused: $shown（$n 件目）") }
    }

    override fun sections(): List<AddonSection> {
        val r = recorder
        val recs = recordings().filter { it.id != r?.id }
        val sent = sentItems()
        val free = runCatching { host.files.freeBytes() }.getOrDefault(-1L)
        val state = AddonSection(
            id = SEC_STATE, title = t("保存", "Storage"),
            notices = listOfNotNull(r?.let { SectionNotice(StatusKind.WAITING, t("● 録音中　${duration(it.seconds)}", "● Recording ${duration(it.seconds)}")) }),
            values = listOfNotNull(
                SectionValue(t("スマホの録音", "On this phone"), t("${recs.size} 件・${size(recs.sumOf { it.bytes })}", "${recs.size} (${size(recs.sumOf { it.bytes })})")),
                if (free >= 0) SectionValue(t("スマホの空き", "Free space"), size(free)) else null,
            ),
        )
        val list = AddonSection(
            id = SEC_REC, title = t("録音", "Recordings"),
            help = t("聞く・名前と ★ を付けるのは Pocket Tape で行います。", "Play, name and star recordings in Pocket Tape."),
            empty = t("録音はありません", "No recordings."),
            rows = (recs.map {
                it.startedAt to SectionRow(
                    id = it.id,
                    title = (if (it.star) "★ " else "") + it.name.ifEmpty { dateText(it.startedAt) },
                    lines = listOfNotNull(
                        if (it.name.isNotEmpty()) dateText(it.startedAt) else null,
                        "${duration(it.seconds)}・${size(it.bytes)}",
                        if (it.takenAt > 0) sentLine(it.takenAt) else t("PC へ送る前", "Not sent to PC yet"),
                    ),
                    form = true,
                )
            } + sent.map {
                it.startedAt to SectionRow(
                    id = SENT_ROW + it.id,
                    title = it.name.ifEmpty { dateText(it.startedAt) },
                    lines = listOfNotNull(if (it.name.isNotEmpty()) dateText(it.startedAt) else null, duration(it.seconds), sentLine(it.sentAt)),
                    form = true,
                )
            }).sortedByDescending { it.first }.take(100).map { it.second },
        )
        return listOf(state, list)
    }

    /** 「PC へ送りました」の行（日時つき） */
    private fun sentLine(at: Long) = t("PC へ送りました　${dateText(at)}", "Sent to PC ${dateText(at)}")

    /** 一覧の行を押したとき：見るだけ（録った日時・長さ・PC へ送ったか）と［消す］。PC へ送ってスマホから消した記録は［一覧から消す］ */
    override fun sectionForm(ref: SectionRef): AddonForm? {
        if (ref.section != SEC_REC) return null
        val id = ref.row ?: return null
        if (id.startsWith(SENT_ROW)) {
            val sent = sentItems().firstOrNull { it.id == id.removePrefix(SENT_ROW) } ?: return null
            return AddonForm(
                title = sent.name.ifEmpty { dateText(sent.startedAt) },
                fields = listOf(
                    FormField("when", FieldType.INFO, t("録った日時", "Recorded"), value = dateText(sent.startedAt)),
                    FormField("len", FieldType.INFO, t("長さ", "Length"), value = duration(sent.seconds)),
                    FormField("sent", FieldType.INFO, t("PC へ送った日時", "Sent to PC"), value = dateText(sent.sentAt)),
                    FormField("where", FieldType.INFO, t("録音のある場所", "Where it is"), value = t("PC（GlassPort PC ブリッジ）", "PC (GlassPort PC Bridge)")),
                ),
                actions = listOf(FormAction(ACT_FORGET, t("一覧から消す", "Remove from list"), danger = true,
                    confirm = t("一覧から消しますか？PC の録音は消えません。", "Remove from the list? The recording on the PC stays."))),
            )
        }
        val item = recordings().firstOrNull { it.id == id } ?: return null
        return AddonForm(
            title = (if (item.star) "★ " else "") + item.name.ifEmpty { dateText(item.startedAt) },
            fields = listOf(
                FormField("when", FieldType.INFO, t("録った日時", "Recorded"), value = dateText(item.startedAt)),
                FormField("len", FieldType.INFO, t("長さ", "Length"), value = "${duration(item.seconds)}・${size(item.bytes)}"),
                FormField("sent", FieldType.INFO, t("PC", "PC"), value = if (item.takenAt > 0) sentLine(item.takenAt) else t("PC へ送る前", "Not sent to PC yet")),
            ),
            actions = listOf(FormAction(ACT_DELETE, t("消す", "Delete"), danger = true,
                confirm = t("${dateText(item.startedAt)} の録音をスマホから消しますか？", "Delete the recording of ${dateText(item.startedAt)} from this phone?"))),
        )
    }

    override fun sectionSubmit(ref: SectionRef, actionId: String, values: FormValues): FormResult {
        val id = ref.row ?: return FormResult.Error("unsupported")
        if (id.startsWith(SENT_ROW)) {
            return if (actionId == ACT_FORGET && forgetSent(id.removePrefix(SENT_ROW))) FormResult.Ok(t("一覧から消しました", "Removed from the list."), close = true)
            else FormResult.Error("unsupported")
        }
        if (actionId != ACT_DELETE) return FormResult.Error("unsupported")
        val res = delete(id)
        return when (res.status) {
            200 -> FormResult.Ok(t("消しました", "Deleted."), close = true)
            409 -> FormResult.Error(t("録音中は消せません", "Cannot delete while recording."))
            else -> FormResult.Error(t("消せませんでした", "Could not delete."))
        }
    }

    /**
     * 試験の入口（DebugSubmitActivity は itemId なしで操作と {"…"} を渡す）。画面のスレッドから呼ばれるので待たずに返し、
     * 結果は記録（logcat、`tapeport: <操作>: <結果>`）に書く。
     */
    override fun submit(itemId: String?, actionId: String, values: FormValues): FormResult {
        val j = runCatching { JSONObject(values["json"]) }.getOrDefault(JSONObject())
        val job: (() -> String)? = when (actionId) {
            // 試験だけ：消す時期の片付けを今すぐ
            "cleanup" -> { { cleanup(); "ok" } }
            // 試験だけ：名前と印（{"id","name","star"}。TapePort の画面の［保存］と同じ）・消す（{"id"}）・スマホに残っている録音の一覧
            "meta" -> { { meta(j.optString("id"), JSONObject().apply { if (j.has("name")) put("name", j.optString("name")); if (j.has("star")) put("star", j.optBoolean("star")) }).let { if (it.status == 200) "ok" else "ng ${it.status}" } } }
            "delete" -> { { delete(j.optString("id")).let { if (it.status == 200) "ok" else "ng ${it.status}" } } }
            "list" -> { { "ok " + recordings().joinToString(",") { "${it.id}:${it.state}:${it.star}" } + " sent:" + sentItems().joinToString(",") { it.id } } }
            "forget" -> { { if (forgetSent(j.optString("id"))) "ok" else "ng" } }
            // 試験だけ：空きの下限を変える（{"bytes":…}、0 以下で既定に戻す）
            "test-min-free" -> { {
                val b = j.optLong("bytes")
                host.settings.putString(TEST_MIN_FREE, if (b > 0) b.toString() else null)
                "ok"
            } }
            else -> null
        }
        job ?: return FormResult.Error("unsupported")
        worker.execute { host.log("tapeport: $actionId: " + runCatching { job() }.getOrElse { "ng ${it.javaClass.simpleName}" }) }
        return FormResult.Ok()
    }

    private fun duration(sec: Double): String {
        val s = sec.toLong()
        return if (s >= 3600) t("${s / 3600} 時間 ${s % 3600 / 60} 分", "${s / 3600} h ${s % 3600 / 60} min")
        else if (s >= 60) t("${s / 60} 分 ${s % 60} 秒", "${s / 60} min ${s % 60} s")
        else t("$s 秒", "$s s")
    }

    private fun size(b: Long): String = when {
        b >= 1024L * 1024 * 1024 -> String.format(Locale.US, "%.1f GB", b / 1073741824.0)
        b >= 1024 * 1024 -> String.format(Locale.US, "%.1f MB", b / 1048576.0)
        else -> "${(b + 1023) / 1024} KB"
    }

    private fun dateText(ms: Long): String = SimpleDateFormat(if (ja) "M/d HH:mm" else "MMM d HH:mm", Locale.US).format(Date(ms))

    private fun t(jaText: String, enText: String) = if (ja) jaText else enText

    private fun body(request: AddonRequest): JSONObject =
        runCatching { JSONObject(String(request.body, Charsets.UTF_8)) }.getOrDefault(JSONObject())

    private fun ok(o: JSONObject) = AddonResponse.json(o)
    private fun error(status: Int, message: String) =
        AddonResponse.json(JSONObject().put("ok", false).put("error", message), status)

    companion object {
        private const val IDLE_MS = 5 * 60 * 1000L
        private const val LAST_START = "lastStartedAt"
        /** PC へ送ってスマホから消した録音の記録（一覧に残す） */
        private const val SENT_LOG = "sentLog"
        private const val SENT_KEEP = 300
        /** その記録の行の id の頭（録音の id には : が入らないので重ならない） */
        private const val SENT_ROW = "sent:"
        private const val ACT_FORGET = "forget"
        private const val TEST_MIN_FREE = "testMinFree"
        /** 空きがこれより少なくなったら録音を閉じる（1 時間の録音は約 11MB） */
        private const val MIN_FREE = 32L * 1024 * 1024
        /** Range の 1 回に返す大きさの上限（1MB。24kbps で約 5 分半） */
        private const val MAX_RANGE = 1L * 1024 * 1024
        /** Range の無い要求で丸ごと返す大きさの上限（8MB。24kbps で約 45 分。長い録音は Range で読む） */
        private const val MAX_WHOLE = 8L * 1024 * 1024
        /** /stop の本文（アプリの数）の大きさの上限 */
        private const val MAX_STOP_BODY = 16 * 1024
        private const val NAME_MAX = 60
        /** 鍵なしで受ける「足す口」 */
        private val ADD_PATHS = setOf("/start", "/audio", "/stop")
        private val EDIT_POSTS = setOf("/meta", "/delete", "/forget")
        private const val SEC_STATE = "state"
        /** 1 本の長さの上限（秒） */
        private const val MAX_SECONDS = 12 * 3600.0
        /** 受ける Origin：Even アプリはプラグインアプリを http://127.0.0.1:<起動のたびに違うポート>（前の版は http://localhost:<ポート>）で開く */
        private val ORIGIN_OK = Regex("^http://(127\\.0\\.0\\.1|localhost)(:[0-9]{1,5})?$")
        /** 受ける行き先の名前（Host）：このスマホの中だけ */
        private val HOST_OK = Regex("^(127\\.0\\.0\\.1|localhost|\\[::1\\])(:[0-9]{1,5})?$", RegexOption.IGNORE_CASE)
        private val ID_RULE = Regex("^[0-9]{8}-[0-9]{6}$")
        private const val SEC_REC = "recordings"
        private const val ACT_DELETE = "delete"

        private fun parseId(id: String): Long? =
            runCatching { SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).parse(id)?.time }.getOrNull()
    }
}
