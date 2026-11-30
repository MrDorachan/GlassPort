package io.github.mrdorachan.addon.keyport

import io.github.mrdorachan.evenhubbackend.addon.sdk.Addon
import io.github.mrdorachan.evenhubbackend.addon.sdk.AddonAsk
import io.github.mrdorachan.evenhubbackend.addon.sdk.AddonFeatures
import io.github.mrdorachan.evenhubbackend.addon.sdk.AddonForm
import io.github.mrdorachan.evenhubbackend.addon.sdk.AddonHost
import io.github.mrdorachan.evenhubbackend.addon.sdk.AddonItem
import io.github.mrdorachan.evenhubbackend.addon.sdk.AddonItems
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
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory

/**
 * KeyPort（API の中継）。鍵や証明書が要る外の API（登録 API）を、プラグインアプリが鍵を持たずに呼べるようにする。
 * 前に付く /keyport は省く。KeyPort が使う名前は `_` で始め、登録 API の呼び出し名とぶつからないようにする。
 *
 *   GET /_pair/start?app=<表示名>&apis=<呼び出し名>,<呼び出し名>
 *        -> {"code":"123456","ticket":"…","expiresIn":120}。スマホの画面に確認待ち（表示名・番号・使う登録 API）を出す
 *   GET /_pair/<ticket>
 *        -> {"state":"pending|approved|denied|expired"}（approved のときだけ "key" を 1 回と、使ってよい "apis"）
 *   GET /_apis ＋ X-Relay-Key -> このアプリが使ってよい登録 API：[{"name","label","methods"}]
 *   GET /<呼び出し名>/<パス>?<クエリ> ＋ X-Relay-Key
 *        -> <登録 API の URL>/<パス>?<クエリ> を、登録 API の認証を付けて GET した中身
 *           （?refresh=1 でキャッシュを使わずに取り直す。失敗しても前の中身を返さず、相手の状態コードと本文をそのまま返す）
 *   GET /<呼び出し名>/<パス>?_method=PUT&_body=<本文の base64url>&_type=<Content-Type> ＋ X-Relay-Key
 *        -> 本文を相手へ PUT（POST・PATCH・DELETE も）し、相手の状態コードと本文を返す。_type の既定は application/json。
 *           キャッシュしない・前の中身を返さない・自動でやり直さない。書けたら同じ登録 API のキャッシュを捨てる。
 *           本体は GET 以外にアクセスキーを求めるので、アプリからの書き込みは GET の形で受ける。
 *   GET（パスなし）-> 登録 API の一覧（呼び出し名とホストだけ。本体のアクセスキーが要る）
 *
 * キーは X-Relay-Key（実機の WebView で事前確認が通らないときのために ?_key= も受ける）。
 * 誤り（JSON の error）：401 key required／403 not allowed（api を添える）／404 unknown api／405 method not allowed／
 * 414 too long／502 upstream failed（前の中身があれば 200 で返し X-Relay-Cache: stale）。
 *
 * 呼び出し元のヘッダーのうち、Accept・Content-Type・`X-GitHub-` で始まるものを相手へ渡す。
 *
 * 登録 API（呼び出し名・表示名・何をするか・URL・使える方法・認証・証明書）は、アドオンの画面
 * （本体が描く設定のフォーム）で登録し、本体の秘密の保存場所（暗号化）に置く。秘密はどの応答にも含めない。
 *
 * 応答のヘッダー：X-Relay-Cache（fresh / cached / stale）、X-Relay-Fetched-At（取った時刻 ms）、
 * 取り直しに失敗して前の中身を返したときは X-Relay-Error。
 */
class KeyPortAddon : Addon {
    private lateinit var host: AddonHost
    private lateinit var store: ConnectionStore
    private lateinit var apps: AppStore
    private lateinit var pairing: Pairing
    private val tx get() = Texts(host.language == "ja")

    /** 相手の応答。[headers] は「アプリに返すヘッダー」にある名前だけ */
    private class Cached(val status: Int, val mime: String, val body: ByteArray, val at: Long, val headers: Map<String, String> = emptyMap())
    private val cache = ConcurrentHashMap<String, Cached>()

    /** 接続先ごとの最後の結果（画面に出す。秘密は含めない） */
    private val lastResult = ConcurrentHashMap<String, String>()


    override fun onLoad(host: AddonHost) {
        this.host = host
        store = ConnectionStore(host.secrets)
        apps = AppStore(host.secrets)
        pairing = Pairing(apps)
        // PC ブリッジの登録 API は、本体の PC 連携が届ける（PC との連携は本体の「PC 連携」の欄で 1 回だけ）
        val features = runCatching { host.features }.getOrDefault(emptySet())
        if (AddonFeatures.PC in features) host.pc.onReceive("apis") { bytes -> receive(bytes) }
    }

    /** PC ブリッジから届いた登録 API（{"rev","pcName","apis":[…]}）を反映する */
    @Synchronized
    private fun receive(bytes: ByteArray) {
        val body = JSONObject(String(bytes, Charsets.UTF_8))
        val arr = body.getJSONArray("apis")
        val apis = (0 until arr.length()).mapNotNull { i ->
            runCatching {
                Connection.fromJson(arr.getJSONObject(i)).copy(source = Connection.SOURCE_PC)
            }.getOrNull()?.takeIf { Connection.ID_RULE.matches(it.id) }
        }
        body.optString("pcName").takeIf { it.isNotEmpty() }?.let { host.settings.putString(PC_NAME, it) }
        applyReceived(apis)
        // 「PC ブリッジ」の面に出す、最後に受け取った時刻
        host.settings.putString(PC_RECEIVED_AT, System.currentTimeMillis().toString())
        host.log("received ${apis.size} apis from the pc")
    }

    /** PC から受け取った登録 API で入れ替える（スマホで作った同じ呼び出し名の登録 API は残し、受け取った方を使わない） */
    private fun applyReceived(received: List<Connection>) {
        val now = received.associateBy { it.id }
        store.all().filter { it.fromPc && it.id !in now }.forEach {
            store.remove(it.id)
            apps.renameApi(it.id, null)
            clearCache(it.id)
        }
        received.forEach { c ->
            val before = store.get(c.id)
            if (before != null && !before.fromPc) return@forEach
            if (before != c) {
                store.put(c)
                clearCache(c.id)
            }
        }
    }

    private fun findOrSync(id: String): Connection? = store.get(id)

    // ── HTTP ──────────────────────────────────────────────

    /** 一覧だけは、読むだけでもアクセスキーが要る（どんな接続先があるかを、ほかのアプリに見せない） */
    override fun requiresToken(prefix: String, path: String) = path.isEmpty()

    override fun health(out: JSONObject) {
        out.put("keyport", JSONObject().put("connections", store.all().size))
    }

    override fun handle(request: AddonRequest): AddonResponse? {
        if (request.path.isEmpty()) {
            val arr = JSONArray()
            store.all().forEach { c ->
                arr.put(
                    JSONObject().put("id", c.id).put("host", runCatching { URI(c.baseUrl).host }.getOrNull() ?: "")
                        .put("auth", c.auth.key).put("clientCert", c.certP12 != null),
                )
            }
            return AddonResponse.json(JSONObject().put("connections", arr))
        }
        val parts = request.path.removePrefix("/").split("/", limit = 2)
        val rest0 = parts.getOrElse(1) { "" }
        when (parts[0]) {
            PAIR -> return pair(request, rest0)
            APIS -> return if (request.method != "GET" || rest0.isNotEmpty()) error(404, "not found") else apis(request)
        }
        if (parts[0].startsWith("_")) return error(404, "not found")
        val c = findOrSync(parts[0]) ?: return error(404, "unknown api", parts[0])
        // アプリからの書き込みは GET に _method と _body を付けて届く（本体が GET 以外にアクセスキーを求めるため）
        val override = if (request.method == "GET") request.query["_method"]?.firstOrNull()?.trim()?.uppercase() else null
        val method = override ?: request.method.uppercase()
        if (method !in Connection.ALL_METHODS || method !in c.methods || (override != null && method == "GET")) {
            lastResult[c.id] = "${tx.refusedMethod}：$method"
            return error(405, "method not allowed", c.id)
        }

        // 呼び出し元の確認：アプリのキー（X-Relay-Key か ?_key=）と、そのアプリに許可した登録 API
        val given = keyOf(request)
        val app = apps.findByKey(given)
        if (app == null) {
            lastResult[c.id] = tx.badAppKey
            return error(401, "key required")
        }
        if (c.id !in app.apis) {
            lastResult[c.id] = tx.notAllowed(app.name)
            return error(403, "not allowed", c.id)
        }
        apps.touch(app.id, System.currentTimeMillis())

        // 行き先の URL
        val rest = parts.getOrElse(1) { "" }
        val segments = rest.split("/").filter { it.isNotEmpty() }
        if (segments.any { it == ".." || it == "." }) return error(400, "bad path")
        val query = request.rawQuery?.split("&")
            ?.filter { it.isNotEmpty() && OWN_PARAMS.none { p -> it == p || it.startsWith("$p=") } }
            ?.joinToString("&").orEmpty()
        val target = c.baseUrl.trimEnd('/') +
            (if (segments.isEmpty()) "" else "/" + segments.joinToString("/") { enc(it) }) +
            (if (query.isEmpty()) "" else "?$query")
        val refresh = request.query["refresh"]?.firstOrNull() == "1"
        val headers = passHeaders(c, request.headers)

        if (override != null) {
            val b64 = request.query["_body"]?.firstOrNull() ?: ""
            if (b64.length > MAX_BODY_PARAM || (request.rawQuery?.length ?: 0) > MAX_QUERY) return error(414, "too long")
            val body = try {
                Base64.getUrlDecoder().decode(b64.trim())
            } catch (e: IllegalArgumentException) {
                return error(400, "bad body")
            }
            val type = request.query["_type"]?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() && it.none { ch -> ch.isISOControl() } }
                ?: "application/json"
            val h = headers.filterKeys { it != "content-type" } + ("content-type" to type)
            return write(c, method, target, h, body)
        }
        // 本文の種類（Content-Type）は本文と一緒に渡す（アプリから渡すヘッダーの一覧に関係なく）
        if (method != "GET") return write(c, method, target, headers + listOfNotNull(request.headers["content-type"]?.let { "content-type" to it }), request.body)

        val key = "${c.id} $target"
        val hit = cache[key]
        val now = System.currentTimeMillis()
        if (!refresh && hit != null && now - hit.at < c.cacheSec * 1000L) return reply(hit, "cached")

        return try {
            val got = fetch(c, target, headers)
            if (got.status in 200..299) {
                cache[key] = got
                lastResult.remove(c.id)
                reply(got, "fresh")
            } else {
                lastResult[c.id] = "${tx.failResult}：" + tx.status(got.status)
                // 取り直し（refresh=1）は、前の中身ではなく相手の答えをそのまま返す（書き込みの前の読み直しに使うため）
                if (refresh) reply(got, "none") else failed(hit, "upstream ${got.status}", got.status)
            }
        } catch (e: Exception) {
            lastResult[c.id] = "${tx.failResult}：" + explain(e, c)
            failed(if (refresh) null else hit, safeMessage(e, c), 0)
        }
    }

    /** 書き込み（PUT・POST・DELETE）。キャッシュしない・前の中身を返さない・やり直さない */
    private fun write(c: Connection, method: String, target: String, headers: Map<String, String>, body: ByteArray): AddonResponse =
        try {
            val got = fetch(c, target, headers, method, body)
            if (got.status in 200..299) lastResult.remove(c.id) else lastResult[c.id] = "${tx.failResult}（$method ${tx.status(got.status)}）"
            // 書いたあとは、同じ接続先のキャッシュが古いかもしれないので捨てる
            if (got.status in 200..299) clearCache(c.id)
            reply(got, "none")
        } catch (e: Exception) {
            lastResult[c.id] = "${tx.failResult}：" + explain(e, c)
            upstreamFailed(safeMessage(e, c), 0)
        }

    /** ペアリング（/_pair/start と /_pair/<ticket>）。どちらも GET で、アクセスキーは要らない */
    private fun pair(request: AddonRequest, rest: String): AddonResponse {
        if (request.method != "GET") return error(405, "method not allowed")
        if (rest == "start") {
            val names = (request.query["apis"]?.firstOrNull() ?: "").split(",").map { it.trim() }.filter { it.isNotEmpty() }
            names.firstOrNull { findOrSync(it) == null }?.let { return error(404, "unknown api", it) }
            return when (val s = pairing.start(request.query["app"]?.firstOrNull() ?: "", names)) {
                is Pairing.Started.Ok -> AddonResponse.json(
                    JSONObject().put("code", s.code).put("ticket", s.ticket).put("expiresIn", Pairing.TTL_MS / 1000),
                )
                is Pairing.Started.Refused -> error(s.status, s.error)
            }
        }
        if (rest.isEmpty() || rest.contains('/')) return error(404, "not found")
        return AddonResponse.json(pairing.poll(rest))
    }

    /** /_apis：このアプリが使ってよい登録 API（呼び出し名・表示名・使える方法） */
    private fun apis(request: AddonRequest): AddonResponse {
        val app = apps.findByKey(keyOf(request)) ?: return error(401, "key required")
        val arr = JSONArray()
        app.apis.mapNotNull { store.get(it) }.forEach { c ->
            arr.put(JSONObject().put("name", c.id).put("label", c.displayName).put("methods", JSONArray(c.methods)))
        }
        return AddonResponse(200, JSON, arr.toString().toByteArray(Charsets.UTF_8))
    }

    /** アプリのキー：X-Relay-Key、無ければ ?_key= */
    private fun keyOf(request: AddonRequest): String =
        request.headers["x-relay-key"]?.trim()?.ifEmpty { null } ?: request.query["_key"]?.firstOrNull()?.trim() ?: ""


    /** 相手へ渡す呼び出し元のヘッダー：登録 API の「アプリから渡すヘッダー」にある名前だけ（NanoHTTPD はヘッダー名を小文字にする） */
    private fun passHeaders(c: Connection, given: Map<String, String>): Map<String, String> =
        given.filterKeys { PassHeaders.matches(c.passHeaders, it) }

    /**
     * 例外の文から秘密を除く（アプリへの応答・画面に出すため）。登録 API の秘密の値（トークン・パスワード・API キーの値。
     * URL エンコードした形も）を *** にし、文の中の URL はクエリを落とす（クエリの API キーが URL ごと出ないように）
     */
    private fun safeMessage(e: Exception, c: Connection): String {
        var m = e.message ?: e.javaClass.simpleName
        val secrets = (c.keys.map { it.value } + c.secret + c.certPassword).filter { it.length >= 3 }
        for (v in secrets.flatMap { listOf(it, enc(it), URLEncoder.encode(it, "UTF-8")) }.distinct().sortedByDescending { it.length }) {
            m = m.replace(v, "***")
        }
        return m.replace(Regex("""(https?://[^\s?#]*)[?#]\S*"""), "$1?…")
    }

    /** 例外を、画面に出す短い説明に（細かい理由は括弧の中に少しだけ） */
    private fun explain(e: Exception, c: Connection): String {
        val m = safeMessage(e, c)
        val head = when {
            m.contains("CERTIFICATE_REQUIRED") || m.contains("certificate required", true) -> tx.eClientCert
            m.contains("Trust anchor") || e is javax.net.ssl.SSLPeerUnverifiedException -> tx.eTrust
            m.contains("Hostname") && m.contains("not verified") -> tx.eHostname
            e is javax.net.ssl.SSLException -> tx.eSsl
            e is java.net.UnknownHostException -> tx.eHost
            e is java.net.SocketTimeoutException -> tx.eTimeout
            e is java.net.ConnectException || m.contains("Failed to connect") -> tx.eConnect
            e is TooLarge -> tx.eTooBig(e.limitMb)
            e is IllegalArgumentException -> m
            else -> tx.eOther
        }
        return if (head == m) head else "$head（${m.take(60)}）"
    }

    private class TooLarge(val limitMb: Int) : Exception("too large")

    private fun fetch(
        c: Connection,
        target: String,
        headers: Map<String, String> = emptyMap(),
        method: String = "GET",
        body: ByteArray? = null,
    ): Cached {
        // API キーのうちクエリに入れるものは、URL の後ろに足す（キャッシュの鍵や画面の説明には、足す前の URL を使う）
        val queryKeys = if (c.auth == AuthType.API_KEY) c.keys.filter { it.where == ApiKey.QUERY } else emptyList()
        val url = if (queryKeys.isEmpty()) target else target + (if ('?' in target) "&" else "?") +
            queryKeys.joinToString("&") { "${enc(it.name)}=${enc(it.value)}" }
        val conn = host.openHttp(url)
        conn.instanceFollowRedirects = false
        conn.connectTimeout = c.connectSec * 1000
        conn.readTimeout = c.readSec * 1000
        conn.requestMethod = method
        headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
        if (headers["accept"] == null) conn.setRequestProperty("Accept", "*/*")
        conn.setRequestProperty("User-Agent", "GlassPort-KeyPort")
        // 付けるヘッダー（アプリから来た同じ名前より先に立つ）。認証のヘッダーはこのあとに付ける
        c.headers.forEach { conn.setRequestProperty(it.name, it.value) }
        when (c.auth) {
            AuthType.NONE -> {}
            AuthType.API_KEY -> c.keys.filter { it.where == ApiKey.HEADER }.forEach { conn.setRequestProperty(it.name, it.value) }
            AuthType.BEARER -> conn.setRequestProperty("Authorization", "Bearer ${c.secret}")
            AuthType.BASIC -> conn.setRequestProperty(
                "Authorization",
                "Basic " + Base64.getEncoder().encodeToString("${c.authName}:${c.secret}".toByteArray()),
            )
        }
        if (conn is HttpsURLConnection && (c.certP12 != null || c.caPem.isNotBlank())) {
            conn.sslSocketFactory = sslFactory(c)
        }
        try {
            if (body != null && method != "GET") {
                conn.doOutput = true
                conn.setFixedLengthStreamingMode(body.size)
                conn.outputStream.use { it.write(body) }
            }
            val status = conn.responseCode
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.use { s ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = s.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > c.maxMb * 1024 * 1024) throw TooLarge(c.maxMb)
                }
                out.toByteArray()
            } ?: ByteArray(0)
            val back = if (c.returnHeaders.isEmpty()) emptyMap() else conn.headerFields.orEmpty()
                .filterKeys { it != null && PassHeaders.matches(c.returnHeaders, it) }
                .mapNotNull { (k, v) -> v?.takeIf { it.isNotEmpty() }?.let { k!! to it.joinToString(", ") } }.toMap()
            return Cached(status, conn.contentType ?: "application/octet-stream", body, System.currentTimeMillis(), back)
        } finally {
            conn.disconnect()
        }
    }

    /** クライアント証明書（.p12）と、信頼する CA（PEM）から作る */
    private fun sslFactory(c: Connection): SSLSocketFactory {
        val kms = c.certP12?.let { p12 ->
            val ks = KeyStore.getInstance("PKCS12").apply { load(ByteArrayInputStream(p12), c.certPassword.toCharArray()) }
            KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
                .apply { init(ks, c.certPassword.toCharArray()) }.keyManagers
        }
        val tms = c.caPem.takeIf { it.isNotBlank() }?.let { pem ->
            val certs = CertificateFactory.getInstance("X.509").generateCertificates(ByteArrayInputStream(pem.toByteArray()))
            val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null) }
            certs.forEachIndexed { i, cert -> ks.setCertificateEntry("ca$i", cert) }
            TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(ks) }.trustManagers
        }
        return SSLContext.getInstance("TLS").apply { init(kms, tms, null) }.socketFactory
    }

    private fun reply(c: Cached, how: String, error: String? = null): AddonResponse {
        // アプリに返すヘッダー（本体が Access-Control-Expose-Headers: * を付けるので、ブラウザのアプリも読める）
        val h = c.headers.toMutableMap()
        h["X-Relay-Cache"] = how
        h["X-Relay-Fetched-At"] = c.at.toString()
        if (error != null) h["X-Relay-Error"] = error.replace(Regex("[\\r\\n]"), " ").take(200)
        return AddonResponse(c.status, c.mime, c.body, h)
    }

    private fun failed(hit: Cached?, why: String, status: Int): AddonResponse =
        if (hit != null) reply(hit, "stale", why) else upstreamFailed(why, status)

    /** 外の API につながらない・失敗した（[status] は相手の状態コード。つながらなければ 0） */
    private fun upstreamFailed(why: String, status: Int) = AddonResponse(
        502, JSON,
        JSONObject().put("error", "upstream failed").put("detail", why.take(200)).put("status", status).bytes(),
    )

    private fun error(status: Int, msg: String, api: String? = null) =
        AddonResponse(status, JSON, JSONObject().put("error", msg).apply { if (api != null) put("api", api) }.bytes())

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun JSONObject.bytes() = toString().toByteArray(Charsets.UTF_8)

    private fun clearCache(id: String) {
        cache.keys.removeIf { it.startsWith("$id ") }
    }

    // ── 画面 ──────────────────────────────────────────────

    override fun status(): AddonStatus = AddonStatus(
        canDo = tx.canDo,
        // ペアリングの確認待ちを先に出す（番号を見比べて押してもらうため）
        asks = pairing.pending().map { t ->
            val labels = t.apis.map { store.get(it)?.displayName ?: it }
            AddonAsk("pair:${t.ticket}", tx.pairTitle(t.app), tx.pairText(t.code, labels), tx.pairAllow, tx.pairDeny)
        },
    )

    override fun answer(askId: String, allow: Boolean) {
        if (askId.startsWith("pair:")) pairing.answer(askId.removePrefix("pair:"), allow)
    }

    // ── 面（GlassPort が面に対応しているとき。対応していない本体には items() の一覧 1 つを出す） ──

    private val hasSections get() = AddonFeatures.SECTIONS in runCatching { host.features }.getOrDefault(emptySet())
    private val hasPc get() = AddonFeatures.PC in runCatching { host.features }.getOrDefault(emptySet())

    override fun sections(): List<AddonSection>? {
        if (!hasSections) return null
        val all = apps.all()
        val apiSection = AddonSection(
            id = SEC_APIS,
            title = tx.connections,
            empty = tx.noConnections,
            rows = store.all().map { c ->
                val h = runCatching { URI(c.baseUrl).host }.getOrNull() ?: c.baseUrl
                SectionRow(
                    id = c.id,
                    title = c.displayName,
                    // 失敗の理由は、一覧では短い頭だけ（「失敗：」と括弧の中の細かい理由を除く）。全文は登録 API の画面の「最後の結果」
                    lines = listOfNotNull(listOf(c.id, h, c.methods.joinToString("・")).joinToString(" · "), lastResult[c.id]?.let { tx.lastLine(shortReason(it)) }),
                    badge = if (c.fromPc) tx.pcBadge else null,
                    form = true,
                    // 最後の呼び出しが失敗したときだけ（KeyPort が覚えているのは失敗の文だけで、時刻は覚えていない）
                    status = if (lastResult.containsKey(c.id)) StatusTag(StatusKind.ERROR, tx.failedTag) else null,
                    count = all.count { c.id in it.apis },
                )
            },
            actions = listOf(SectionAction(ACT_ADD, tx.addConnection, form = true)),
        )
        val appSection = AddonSection(
            id = SEC_APPS,
            title = tx.secApps,
            empty = tx.noApps,
            rows = all.map { a ->
                SectionRow(
                    id = a.id,
                    title = a.name,
                    lines = listOfNotNull(tx.list(apiLabels(a)), if (a.lastUsed == 0L) tx.notUsedYet else null),
                    time = a.lastUsed.takeIf { it > 0L },
                    timeLabel = tx.usedLabel,
                    actions = listOf(SectionAction(ACT_UNPAIR, tx.unpair, danger = true, confirm = tx.unpairConfirm(a.name))),
                )
            },
        )
        val pcSection = if (!hasPc) null else {
            val linked = runCatching { host.pc.connected }.getOrDefault(false)
            val at = host.settings.getString(PC_RECEIVED_AT)?.toLongOrNull()
            AddonSection(
                id = SEC_PC,
                title = tx.setupRow,
                // 本体の「PC 連携」の欄はアドオンから開けないので、場所を文で案内する（ボタンは付けない）
                notices = if (linked) emptyList() else listOf(SectionNotice(StatusKind.WAITING, tx.pcNotLinked)),
                values = listOf(
                    if (at != null) SectionValue(tx.vLastReceived, time = at) else SectionValue(tx.vLastReceived, tx.notYet),
                    SectionValue(tx.vReceivedApis, tx.countValue(store.all().count { it.fromPc })),
                ),
            )
        }
        return listOfNotNull(apiSection, appSection, pcSection)
    }

    override fun sectionForm(ref: SectionRef): AddonForm? {
        if (ref.section != SEC_APIS) return null
        val row = ref.row ?: return if (ref.action == ACT_ADD) form(null) else null
        return if (store.get(row) != null) form(row) else null
    }

    override fun sectionSubmit(ref: SectionRef, actionId: String, values: FormValues): FormResult =
        if (ref.section == SEC_APIS) submit(ref.row, actionId, values) else FormResult.Error("unsupported")

    override fun sectionRun(ref: SectionRef): FormResult {
        val row = ref.row
        if (ref.section != SEC_APPS || ref.action != ACT_UNPAIR || row == null) return FormResult.Error("unsupported")
        apps.remove(row)
        return FormResult.Ok(tx.unpairedMsg)
    }

    override fun items(): AddonItems = AddonItems(
        title = tx.listTitle(store.all().size),
        empty = tx.noConnections,
        addLabel = tx.addConnection,
        items = store.all().map { c ->
            val host = runCatching { URI(c.baseUrl).host }.getOrNull() ?: c.baseUrl
            val lines = buildList {
                add(listOf(c.id, host, c.methods.joinToString("・")).joinToString(" · "))
                add(tx.authLine(c.auth) + if (c.certP12 != null) "・${tx.clientCert}" else "")
                lastResult[c.id]?.let { add(tx.lastLine(it)) } // 失敗したときだけ
            }
            AddonItem(c.id, c.displayName + if (c.fromPc) tx.pcMark else "", lines)
        } + apps.all().map { a ->
            AddonItem(APP_ITEM + a.id, tx.appRow(a.name), listOf(tx.list(apiLabels(a)), tx.lastUsedLine(a.lastUsed)))
        },
    )

    /** アプリに許可した登録 API の表示名（消した登録 API は出さない） */
    private fun apiLabels(a: PairedApp) = a.apis.mapNotNull { store.get(it)?.displayName }

    /** 登録 API の画面の下の「使ってよいアプリ」と［外す］ */
    private fun allowedAppFields(c: Connection): List<FormField> {
        val list = apps.all().filter { c.id in it.apis }
        return listOf(FormField("s-apps", FieldType.SECTION, tx.secAllowedApps)) +
            (if (list.isEmpty()) listOf(FormField("apps-none", FieldType.INFO, tx.noAllowedApps, value = "")) else list.flatMap { a ->
                listOf(
                    FormField("app-${a.id}", FieldType.INFO, a.name, value = tx.lastUsedValue(a.lastUsed)),
                    FormField("revoke-${a.id}", FieldType.BUTTON, tx.revoke, value = REVOKE + a.id),
                )
            })
    }

    /** 一覧の行に出す失敗の理由：頭の「失敗：」と、最初の括弧から後ろ（細かい理由・相手の英語の文）を除く */
    private fun shortReason(s: String): String {
        // 書き込みの失敗は「失敗（PUT 応答 401（…））」の形
        val body = s.removePrefix(tx.failResult + "：").removePrefix(tx.failResult + "（")
        return body.substringBefore('（').substringBefore(" (").trim().ifEmpty { body.take(40) }
    }

    /** 登録 API の画面のいちばん上の「最後の結果」（最後の呼び出しが失敗したときだけ。KeyPort が覚えている失敗の文） */
    private fun lastField(c: Connection): FormField? =
        lastResult[c.id]?.let { FormField("last", FieldType.INFO, tx.fLastResult, value = it) }

    /** KeyPort Setup から受け取った登録 API の画面（スマホでは直せないので、値と「使ってよいアプリ」だけ） */
    private fun pcApiForm(c: Connection) = AddonForm(
        title = c.displayName,
        fields = listOfNotNull(
            lastField(c),
            FormField("from", FieldType.INFO, tx.fFrom, value = tx.fromPcValue(host.settings.getString(PC_NAME))),
            FormField("label", FieldType.INFO, tx.fLabel, value = c.displayName),
            FormField("id", FieldType.INFO, tx.fId, value = c.id),
            c.description.takeIf { it.isNotBlank() }?.let { FormField("description", FieldType.INFO, tx.fDescription, value = it) },
            FormField("url", FieldType.INFO, tx.fUrl, value = c.baseUrl),
            FormField("methods", FieldType.INFO, tx.secMethods, value = c.methods.joinToString("・")),
            FormField("auth", FieldType.INFO, tx.secAuth, value = tx.authLabel(c.auth)),
            c.headers.takeIf { it.isNotEmpty() }?.let { hs -> FormField("headers", FieldType.INFO, tx.secHeaders, value = hs.joinToString("\n") { "${it.name}: ${it.value}" }) },
            c.passHeaders.takeIf { it.isNotEmpty() }?.let { FormField("passHeaders", FieldType.INFO, tx.fPassHeaders, value = it.joinToString("\n")) },
            c.returnHeaders.takeIf { it.isNotEmpty() }?.let { FormField("returnHeaders", FieldType.INFO, tx.fReturnHeaders, value = it.joinToString("\n")) },
            FormField("limits", FieldType.INFO, tx.secResponse, value = tx.limitsValue(c.connectSec, c.readSec, c.maxMb, c.cacheSec)),
            c.certP12?.let { FormField("cert", FieldType.INFO, tx.fCert, value = c.certLabel.ifEmpty { "client.p12" }) },
            c.caPem.takeIf { it.isNotBlank() }?.let { FormField("ca", FieldType.INFO, tx.fCa, value = c.caLabel.ifEmpty { "ca.pem" }) },
        ) + allowedAppFields(c),
        actions = emptyList(),
    )

    /** 接続したアプリの画面（表示名と日付だけ。［接続を解除］） */
    private fun appForm(a: PairedApp) = AddonForm(
        title = tx.appForm,
        fields = listOf(
            FormField("name", FieldType.INFO, tx.fAppName, value = a.name),
            FormField("apis", FieldType.INFO, tx.fAppApis, value = tx.list(apiLabels(a))),
            FormField("created", FieldType.INFO, tx.fPairedOn, value = tx.date(a.created)),
            FormField("lastUsed", FieldType.INFO, tx.fLastUsed, value = tx.lastUsedValue(a.lastUsed)),
        ),
        actions = listOf(FormAction("unpair", tx.unpair, danger = true, confirm = tx.unpairConfirm(a.name))),
    )

    override fun form(itemId: String?): AddonForm {
        if (itemId != null && itemId.startsWith(APP_ITEM)) return apps.get(itemId.removePrefix(APP_ITEM))?.let { appForm(it) }
            ?: AddonForm(tx.appForm, emptyList(), emptyList())
        val c = itemId?.let { store.get(it) }
        if (c != null && c.fromPc) return pcApiForm(c)
        val authOptions = AuthType.entries.map { it.key to tx.authLabel(it) }
        val savedSecret = if (c != null && c.secret.isNotEmpty()) tx.saved else null
        val onlyFor = { a: AuthType -> mapOf("auth" to setOf(a.key)) }
        val whereOptions = listOf(ApiKey.HEADER to tx.whereHeader, ApiKey.QUERY to tx.whereQuery)
        // API キーは KEY_ROWS 組まで（入れる場所・名前・値）。値は返さず「保存済み」と出す
        val keyFields = (0 until KEY_ROWS).flatMap { i ->
            val k = c?.keys?.getOrNull(i)?.takeIf { c.auth == AuthType.API_KEY }
            listOf(
                FormField("key$i-in", FieldType.SELECT, tx.fKeyWhere(i + 1), value = k?.where ?: ApiKey.HEADER, options = whereOptions, showWhen = onlyFor(AuthType.API_KEY)),
                FormField("key$i-name", FieldType.TEXT, tx.fKeyName(i + 1), value = k?.name ?: "", showWhen = onlyFor(AuthType.API_KEY)),
                FormField("key$i-value", FieldType.SECRET, tx.fKeyValue(i + 1), placeholder = if (k != null && k.value.isNotEmpty()) tx.saved else null, showWhen = onlyFor(AuthType.API_KEY)),
            )
        }
        return AddonForm(
            title = if (c == null) tx.formNew else tx.formEdit,
            fields = listOfNotNull(c?.let { lastField(it) }) + listOf(
                FormField("s-dest", FieldType.SECTION, tx.secDest),
                FormField("label", FieldType.TEXT, tx.fLabel, value = c?.label ?: ""),
                FormField("id", FieldType.TEXT, tx.fId, value = c?.id ?: ""),
                FormField("description", FieldType.TEXT, tx.fDescription, value = c?.description ?: ""),
                FormField("url", FieldType.TEXT, tx.fUrl, value = c?.baseUrl ?: "https://"),
                FormField("s-methods", FieldType.SECTION, tx.secMethods),
            ) + Connection.ALL_METHODS.map { m ->
                FormField("m-$m", FieldType.TOGGLE, m, value = (m in (c?.methods ?: listOf("GET"))).toString())
            } + listOf(
                FormField("s-auth", FieldType.SECTION, tx.secAuth),
                FormField("auth", FieldType.SELECT, tx.fAuth, value = (c?.auth ?: AuthType.NONE).key, options = authOptions),
            ) + keyFields + listOf(
                FormField("secret-bearer", FieldType.SECRET, tx.fToken, placeholder = savedSecret.takeIf { c?.auth == AuthType.BEARER }, showWhen = onlyFor(AuthType.BEARER)),
                FormField("name-basic", FieldType.TEXT, tx.fUser, value = c?.authName?.takeIf { c.auth == AuthType.BASIC } ?: "", showWhen = onlyFor(AuthType.BASIC)),
                FormField("secret-basic", FieldType.SECRET, tx.fPassword, placeholder = savedSecret.takeIf { c?.auth == AuthType.BASIC }, showWhen = onlyFor(AuthType.BASIC)),
                FormField("s-headers", FieldType.SECTION, tx.secHeaders),
            ) + (0 until HEADER_ROWS).flatMap { i ->
                val h = c?.headers?.getOrNull(i)
                listOf(
                    FormField("header$i-name", FieldType.TEXT, tx.fHeaderName(i + 1), value = h?.name ?: ""),
                    FormField("header$i-value", FieldType.TEXT, tx.fHeaderValue(i + 1), value = h?.value ?: ""),
                )
            } + listOf(
                FormField("passHeaders", FieldType.LINES, tx.fPassHeaders, value = (c?.passHeaders ?: emptyList()).joinToString("\n")),
                FormField("s-cert", FieldType.SECTION, tx.secCert),
                FormField("cert", FieldType.FILE, tx.fCert, value = if (c?.certP12 != null) c.certLabel.ifEmpty { "client.p12" } else ""),
                FormField("certPassword", FieldType.SECRET, tx.fCertPassword, placeholder = if (c?.certP12 != null && c.certPassword.isNotEmpty()) tx.saved else null),
                FormField("ca", FieldType.FILE, tx.fCa, value = if (c != null && c.caPem.isNotBlank()) c.caLabel.ifEmpty { "ca.pem" } else "", placeholder = tx.fCaNone),
                FormField("s-cache", FieldType.SECTION, tx.secResponse),
                FormField("connectSec", FieldType.NUMBER, tx.fConnectSec, value = (c?.connectSec ?: Limits.CONNECT_DEFAULT).toString()),
                FormField("readSec", FieldType.NUMBER, tx.fReadSec, value = (c?.readSec ?: Limits.READ_DEFAULT).toString()),
                FormField("maxMb", FieldType.NUMBER, tx.fMaxMb, value = (c?.maxMb ?: Limits.MB_DEFAULT).toString()),
                FormField("cacheSec", FieldType.NUMBER, tx.fCache, value = (c?.cacheSec ?: 300).toString()),
                FormField("returnHeaders", FieldType.LINES, tx.fReturnHeaders, value = (c?.returnHeaders ?: emptyList()).joinToString("\n")),
                FormField("s-test", FieldType.SECTION, tx.secTest),
                FormField("testPath", FieldType.TEXT, tx.fTestPath),
                FormField("test", FieldType.BUTTON, tx.test, value = "test"),
            ) + (c?.let { allowedAppFields(it) } ?: emptyList()),
            actions = listOfNotNull(
                FormAction("save", tx.save),
                c?.let { FormAction("delete", tx.delete, danger = true, confirm = tx.deleteConfirm(it.id)) },
            ),
        )
    }

    override fun submit(itemId: String?, actionId: String, values: FormValues): FormResult {
        if (itemId != null && itemId.startsWith(APP_ITEM)) {
            if (actionId != "unpair") return FormResult.Error("unsupported")
            apps.remove(itemId.removePrefix(APP_ITEM))
            return FormResult.Ok(tx.unpairedMsg, close = true)
        }
        val original = itemId?.let { store.get(it) }
        if (actionId.startsWith(REVOKE) && original != null) {
            apps.revoke(actionId.removePrefix(REVOKE), original.id)
            return FormResult.Ok(tx.revokedMsg, close = true)
        }
        if (original != null && original.fromPc) return FormResult.Error(tx.errFromPc)
        return when (actionId) {
            "delete" -> {
                val id = original?.id ?: return FormResult.Error(tx.errId)
                store.remove(id)
                apps.renameApi(id, null)
                clearCache(id)
                lastResult.remove(id)
                FormResult.Ok(tx.deletedMsg, close = true)
            }
            "test" -> when (val b = build(values, original)) {
                is Built.Err -> FormResult.Error(b.message)
                is Built.Ok -> FormResult.Ok(testFetch(b.c, values["testPath"]))
            }
            "save" -> when (val b = build(values, original)) {
                is Built.Err -> FormResult.Error(b.message)
                is Built.Ok -> {
                    store.put(b.c, original?.id)
                    clearCache(b.c.id)
                    original?.id?.let {
                        if (it != b.c.id) {
                            clearCache(it)
                            apps.renameApi(it, b.c.id)
                        }
                    }
                    FormResult.Ok(tx.savedMsg, close = true)
                }
            }
            // 接続先の定義（JSON）をそのまま入れる（試験・ファイルからの読み込み用）
            "import" -> try {
                val c = Connection.fromJson(JSONObject(values["json"]))
                if (!Connection.ID_RULE.matches(c.id)) return FormResult.Error(tx.errId)
                if (store.get(c.id)?.fromPc == true) return FormResult.Error(tx.errFromPc)
                store.put(c)
                clearCache(c.id)
                FormResult.Ok(tx.savedMsg)
            } catch (e: Exception) {
                FormResult.Error(e.message ?: "bad json")
            }
            else -> FormResult.Error("unsupported")
        }
    }

    private sealed class Built {
        class Ok(val c: Connection) : Built()
        class Err(val message: String) : Built()
    }

    /** 入力から接続先を組み立てる。秘密の欄が空なら、保存済みの値を使う */
    private fun build(v: FormValues, original: Connection?): Built {
        val id = v["id"].trim()
        if (!Connection.ID_RULE.matches(id)) return Built.Err(tx.errId)
        if (id != original?.id && store.get(id) != null) return Built.Err(tx.errDupId)
        val methods = Connection.ALL_METHODS.filter { v["m-$it"] == "true" }
        if (methods.isEmpty()) return Built.Err(tx.errMethods)
        val url = v["url"].trim()
        val u = runCatching { URI(url) }.getOrNull()
        if (u?.host.isNullOrEmpty() || (u?.scheme != "https" && !(u?.scheme == "http" && u.host == "10.0.2.2"))) return Built.Err(tx.errUrl)
        val type = AuthType.of(v["auth"])
        val sameType = original?.auth == type
        // 値の欄が空なら、同じ種類で保存している値を使う
        val secret = when (type) {
            AuthType.BEARER -> v["secret-bearer"].ifEmpty { if (sameType) original!!.secret else "" }
            AuthType.BASIC -> v["secret-basic"].ifEmpty { if (sameType) original!!.secret else "" }
            else -> ""
        }
        when (type) {
            AuthType.BEARER -> if (secret.isEmpty()) return Built.Err(tx.errSecret(tx.fToken))
            AuthType.BASIC -> if (secret.isEmpty()) return Built.Err(tx.errSecret(tx.fPassword))
            else -> {}
        }
        val authName = if (type == AuthType.BASIC) v["name-basic"].trim() else ""
        if (type == AuthType.BASIC && authName.isEmpty()) return Built.Err(tx.errSecret(tx.fUser))
        val keys = if (type != AuthType.API_KEY) emptyList() else (0 until KEY_ROWS).mapNotNull { i ->
            val name = v["key$i-name"].trim().ifEmpty { return@mapNotNull null }
            if (!ApiKey.NAME_RULE.matches(name)) return Built.Err(tx.errKeyName)
            val where = if (v["key$i-in"] == ApiKey.QUERY) ApiKey.QUERY else ApiKey.HEADER
            val before = original?.keys?.getOrNull(i)?.takeIf { sameType && it.name == name }
            val value = v["key$i-value"].ifEmpty { before?.value ?: "" }
            if (value.isEmpty()) return Built.Err(tx.errSecret(tx.fKeyValue(i + 1)))
            ApiKey(where, name, value)
        }
        if (type == AuthType.API_KEY && keys.isEmpty()) return Built.Err(tx.errKeyName)
        val fixed = (0 until HEADER_ROWS).mapNotNull { i ->
            val name = v["header$i-name"].trim().ifEmpty { return@mapNotNull null }
            FixedHeader(name, v["header$i-value"].trim())
        }
        FixedHeader.check(fixed, keys)?.let { return Built.Err(tx.errHeader(it)) }
        val pass = v["passHeaders"].lines().map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val back = v["returnHeaders"].lines().map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        ReturnHeaders.check(back)?.let { return Built.Err(tx.errHeader(it)) }
        // 範囲の外の値は断る（黙って丸めない）
        fun num(id: String, range: IntRange): Int? = v[id].trim().toIntOrNull()?.takeIf { it in range }
        val connectSec = num("connectSec", Limits.CONNECT_RANGE) ?: return Built.Err(tx.errRange(tx.fConnectSec, Limits.CONNECT_RANGE))
        val readSec = num("readSec", Limits.READ_RANGE) ?: return Built.Err(tx.errRange(tx.fReadSec, Limits.READ_RANGE))
        val maxMb = num("maxMb", Limits.MB_RANGE) ?: return Built.Err(tx.errRange(tx.fMaxMb, Limits.MB_RANGE))
        val cacheSec = num("cacheSec", Limits.CACHE_RANGE) ?: return Built.Err(tx.errRange(tx.fCache, Limits.CACHE_RANGE))
        PassHeaders.check(pass, keys)?.let { return Built.Err(tx.errHeader(it)) }

        // 証明書：新しく選んだファイル・外した（値が空）・そのまま
        val certFile = v.files["cert"]
        val certP12 = when {
            certFile != null -> certFile.bytes
            v["cert"].isEmpty() -> null
            else -> original?.certP12
        }
        if (certFile != null && certFile.bytes.size > MAX_FILE) return Built.Err(tx.errBig)
        val certLabel = certFile?.name ?: if (certP12 != null) original?.certLabel ?: "" else ""
        val certPass = v["certPassword"].ifEmpty { original?.certPassword ?: "" }
        if (certP12 != null) {
            try {
                KeyStore.getInstance("PKCS12").load(certP12.inputStream(), certPass.toCharArray())
            } catch (e: Exception) {
                return Built.Err(tx.errCert)
            }
        }
        val caFile = v.files["ca"]
        val caPem = when {
            caFile != null -> String(caFile.bytes, Charsets.UTF_8)
            v["ca"].isEmpty() -> ""
            else -> original?.caPem ?: ""
        }
        if (caFile != null) {
            if (caFile.bytes.size > MAX_FILE) return Built.Err(tx.errBig)
            try {
                require(CertificateFactory.getInstance("X.509").generateCertificates(caFile.bytes.inputStream()).isNotEmpty())
            } catch (e: Exception) {
                return Built.Err(tx.errCa)
            }
        }
        val caLabel = caFile?.name ?: if (caPem.isNotBlank()) original?.caLabel ?: "" else ""
        return Built.Ok(
            Connection(
                id = id,
                baseUrl = url,
                label = v["label"].trim().take(MAX_LABEL),
                description = v["description"].trim().take(MAX_DESCRIPTION),
                methods = methods,
                auth = type,
                authName = authName,
                secret = secret,
                keys = keys,
                headers = fixed,
                passHeaders = pass,
                returnHeaders = back,
                connectSec = connectSec,
                readSec = readSec,
                maxMb = maxMb,
                certP12 = certP12,
                certPassword = if (certP12 == null) "" else certPass,
                certLabel = certLabel,
                caPem = caPem,
                caLabel = caLabel,
                cacheSec = cacheSec,
            ),
        )
    }

    /** 設定の画面の［この内容で試す］（呼び出し元の確認はしない）。結果の短い説明を返す */
    private fun testFetch(c: Connection, path: String): String = try {
        val target = c.baseUrl.trimEnd('/') + "/" + path.trim().trimStart('/')
        val got = fetch(c, target)
        val head = String(got.body, 0, minOf(got.body.size, 160), Charsets.UTF_8).replace(Regex("\\s+"), " ")
        "${tx.status(got.status)}（${got.body.size} bytes、${got.mime}）\n$head"
    } catch (e: Exception) {
        "${tx.failResult}：" + explain(e, c)
    }

    companion object {
        private const val MAX_FILE = 256 * 1024
        private const val JSON = "application/json; charset=utf-8"
        private const val MAX_LABEL = 40
        private const val MAX_DESCRIPTION = 200

        /** KeyPort が使う URL（/_pair/…、/_apis）。呼び出し名は `_` で始められないので重ならない */
        private const val PAIR = "_pair"
        private const val APIS = "_apis"

        /** 一覧の行のうち、接続したアプリの行の id の頭（接続先の名前には : を使えないので重ならない） */
        private const val APP_ITEM = "app:"

        /** 登録 API の画面の［外す］のボタンの id の頭（後ろはアプリの id） */
        private const val REVOKE = "revoke:"

        /** PC ブリッジの名前（host.settings。受け取った登録 API の画面に出す） */
        private const val PC_NAME = "pcName"

        /** PC ブリッジから最後に受け取った時刻（host.settings、エポックからのミリ秒。「PC ブリッジ」の面に出す） */
        private const val PC_RECEIVED_AT = "pcReceivedAt"

        /** 面の id と、面のボタンの id */
        private const val SEC_APIS = "apis"
        private const val SEC_APPS = "apps"
        private const val SEC_PC = "pc"
        private const val ACT_ADD = "add"
        private const val ACT_UNPAIR = "unpair"

        /** スマホの画面で入れられる API キー・付けるヘッダーの数 */
        private const val KEY_ROWS = 3
        private const val HEADER_ROWS = 3

        /** 相手へ送らない、中継のためのクエリ */
        private val OWN_PARAMS = listOf("refresh", "_method", "_body", "_type", "_key")

        /**
         * 書き込みの本文（base64url）の長さの上限。本体（NanoHTTPD）は要求の頭を 8KB までしか読まないので、
         * ほかのヘッダーの分を残して、これを超えたら 414 にする
         */
        private const val MAX_BODY_PARAM = 6_000
        private const val MAX_QUERY = 6_500

    }
}
