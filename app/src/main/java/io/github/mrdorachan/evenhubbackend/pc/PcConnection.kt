package io.github.mrdorachan.evenhubbackend.pc

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import io.github.mrdorachan.evenhubbackend.addon.SecretStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.RandomAccessFile
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.URL
import java.net.URLEncoder
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/**
 * PC 連携：本体が GlassPort PC ブリッジ（PC）と 1 回だけ連携し、アドオンのファイルを渡す・PC から届いた物をアドオンに渡す。
 *
 * - 連携：6 桁の番号。鍵の交換は X25519（無い版は ECDH の P-256）、共通の鍵は HKDF-SHA256（salt は番号、info に証明書の公開鍵の SHA-256）。
 *   PC の口は https（PC で作った自分専用の証明書）で、連携したときに覚えた「証明書の公開鍵の SHA-256」だけを信じる。
 *   PC は同じ Wi‑Fi の中（このスマホの IPv4 の /24）を /_hello で探す。住所が変わったら、同じ PC の id と公開鍵で探し直す。
 *   鍵は本体の秘密の保存場所（アドオンの secrets とは別の `@pc`）に置く。
 * - やり取り：スマホの GlassPort は 127.0.0.1 でだけ待つので、PC からは呼べない。同じ Wi‑Fi のあいだ、本体が PC に
 *   待ち受けの接続（`POST /_link/poll`、PC は 25 秒まで待って返す）を張り続け、そのたびに PC に渡していない物の一覧を添える。
 *   PC は返事で「この物を送って」（upload）や「登録 API を渡す」（deliver）を指示する。
 * - 送り：4MB ずつ `POST /_rec/upload`。頭に時刻（`X-Rec-Time`）と署名（`X-Rec-Sig`）。署名は HMAC-SHA256（鍵は共通の鍵から作った録音用の鍵）。
 *   全部送ったら `POST /_rec/done` に全体の SHA-256。途中で切れたら `GET /_rec/status` で届いている位置を聞いて続きから。
 * - Wi‑Fi（か有線）につながっていないときは張らない（外では何もしない）。Wi‑Fi に入ったら（ConnectivityManager の変化）張り始める。
 */
object PcConnection {
    private const val TAG = "PcConnection"
    private const val STORE = "@pc"
    private const val KEY_LINK = "link"
    const val PORT = 8781
    private val BRIDGE_APPS = setOf("glassport-pc-bridge", "keyport-setup")
    private const val INFO = "keyport-setup/1"
    private const val CURVE_X25519 = "x25519"
    private const val CURVE_P256 = "p256"
    private const val CHUNK = 4 * 1024 * 1024
    private const val CONNECT_MS = 4_000
    private const val READ_MS = 30_000
    private const val POLL_READ_MS = 40_000
    private const val SCAN_THREADS = 48
    private const val SCAN_CONNECT_MS = 700
    private const val SCAN_READ_MS = 2_000
    private const val SCAN_TOTAL_MS = 15_000L
    /** 同じ Wi‑Fi なのにやり取りできないと知らせるまで */
    private const val FAIL_NOTICE_MS = 3 * 60_000L

    data class Link(
        val pcId: String,
        val pcName: String,
        val address: String,
        val pin: String,
        val deviceId: String,
        val key: ByteArray,
        val linkedAt: Long,
        val lastContact: Long = 0,
        /** 最後にやり取りできたときの、このスマホの住所の頭 3 つ（同じ Wi‑Fi かの目安） */
        val lanPrefix: String = "",
        /** PC から届いた物の版（アドオンの id → 版） */
        val revs: JSONObject = JSONObject(),
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("pcId", pcId).put("pcName", pcName).put("address", address).put("pin", pin)
            .put("deviceId", deviceId).put("key", Base64.getEncoder().encodeToString(key)).put("linkedAt", linkedAt)
            .put("lastContact", lastContact).put("lanPrefix", lanPrefix).put("revs", revs)

        companion object {
            fun fromJson(j: JSONObject) = Link(
                pcId = j.getString("pcId"), pcName = j.optString("pcName"), address = j.optString("address"),
                pin = j.getString("pin"), deviceId = j.getString("deviceId"),
                key = Base64.getDecoder().decode(j.getString("key")), linkedAt = j.optLong("linkedAt"),
                lastContact = j.optLong("lastContact"), lanPrefix = j.optString("lanPrefix"),
                revs = j.optJSONObject("revs") ?: JSONObject(),
            )
        }
    }

    enum class Reason { NOT_FOUND, WRONG_CODE, NO_CODE, UNPAIRED, FAILED }

    class Failure(val reason: Reason, message: String) : Exception(message)

    /** 画面に出す今の様子 */
    class Status(
        val link: Link?,
        /** Wi‑Fi（か有線）につながっているか */
        val onLan: Boolean,
        /** 待ち受けの接続が今つながっているか */
        val talking: Boolean,
        /** 同じ Wi‑Fi なのに、しばらくやり取りできていない */
        val failing: Boolean,
        /** PC のほうで連携が解除された */
        val removedByPc: Boolean,
    )

    private lateinit var app: Context
    private val lock = Object()
    @Volatile private var cached: Link? = null
    @Volatile private var loaded = false
    @Volatile private var running = false
    @Volatile private var thread: Thread? = null
    @Volatile private var talking = false
    @Volatile private var failingSince = 0L
    @Volatile private var removedByPc = false
    @Volatile private var lastScan = 0L
    private var callback: ConnectivityManager.NetworkCallback? = null

    // ── 保存 ─────────────────────────────────────────

    @Synchronized
    fun link(ctx: Context): Link? {
        if (!loaded) {
            cached = SecretStore.get(ctx.applicationContext, STORE, KEY_LINK)?.let { runCatching { Link.fromJson(JSONObject(it)) }.getOrNull() }
            loaded = true
        }
        return cached
    }

    @Synchronized
    private fun save(ctx: Context, l: Link?) {
        SecretStore.put(ctx.applicationContext, STORE, KEY_LINK, l?.toJson()?.toString())
        cached = l
        loaded = true
    }

    @Synchronized
    private fun update(ctx: Context, f: (Link) -> Link) {
        link(ctx)?.let { save(ctx, f(it)) }
    }

    fun status(ctx: Context): Status {
        val l = link(ctx)
        val lan = onLan(ctx)
        val prefix = lanPrefixNow()
        val failing = l != null && lan && failingSince > 0 && System.currentTimeMillis() - failingSince > FAIL_NOTICE_MS &&
            (l.lanPrefix.isEmpty() || l.lanPrefix == prefix)
        return Status(l, lan, talking, failing, removedByPc && l == null)
    }

    // ── 動かす ───────────────────────────────────────

    /** 常駐サービスが動き出したとき */
    fun start(ctx: Context) {
        app = ctx.applicationContext
        if (running) return
        running = true
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = wake()
            override fun onLost(network: Network) = wake()
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = wake()
        }
        runCatching { cm?.registerDefaultNetworkCallback(cb); callback = cb }
        thread = Thread({ loop() }, "pc-link").apply { isDaemon = true; start() }
    }

    fun stop() {
        running = false
        callback?.let { cb -> runCatching { app.getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) } }
        callback = null
        wake()
    }

    /** 待ちを起こす（ネットワークが変わった・預けた物が増えた・連携した） */
    fun wake() {
        synchronized(lock) { lock.notifyAll() }
    }

    private fun sleep(ms: Long) {
        synchronized(lock) { lock.wait(ms) }
    }

    private fun loop() {
        var backoff = 0
        while (running) {
            try {
                val l = link(app)
                if (l == null || !onLan(app)) {
                    talking = false
                    failingSince = 0
                    sleep(60_000)
                    continue
                }
                val r = poll(l)
                talking = true
                backoff = 0
                failingSince = 0
                handle(r)
            } catch (e: Failure) {
                talking = false
                if (e.reason == Reason.UNPAIRED) {
                    // PC のほうで連携が解除された：鍵を捨てて止まる
                    Log.i(TAG, "unlinked on the pc")
                    removedByPc = true
                    save(app, null)
                    continue
                }
                if (failingSince == 0L) failingSince = System.currentTimeMillis()
                backoff = (backoff + 1).coerceAtMost(5)
                Log.i(TAG, "poll failed: ${e.reason} ${e.message}")
                sleep(listOf(3_000L, 10_000L, 20_000L, 30_000L, 60_000L)[backoff - 1])
            } catch (e: InterruptedException) {
                return
            } catch (e: Exception) {
                talking = false
                if (failingSince == 0L) failingSince = System.currentTimeMillis()
                backoff = (backoff + 1).coerceAtMost(5)
                Log.w(TAG, "poll error", e)
                sleep(30_000)
            }
        }
        talking = false
    }

    /** Wi‑Fi か有線につながっているか（エミュレーターでは、試験のためにいつも真） */
    private fun onLan(ctx: Context): Boolean {
        if (android.os.Build.HARDWARE in setOf("ranchu", "goldfish")) return true
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    private fun localAddresses(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .filter { it.isSiteLocalAddress }
            .map { it.hostAddress!! }
    }.getOrDefault(emptyList())

    private fun lanPrefixNow(): String = localAddresses().firstOrNull()?.substringBeforeLast('.') ?: ""

    // ── 連携 ─────────────────────────────────────────

    /** 6 桁の番号で PC と連携する。だめなら [Failure] */
    fun pair(ctx: Context, code: String, phoneName: String): Link {
        val found = discover(null, null)
        if (found.isEmpty()) throw Failure(Reason.NOT_FOUND, "no pc")
        var last = Reason.WRONG_CODE
        for (pc in found) {
            val kp = keyPair()
            val body = JSONObject().put("code", code).put("curve", kp.second).put("phoneName", phoneName)
                .put("phoneKey", b64u(kp.first.public.encoded)).put("addon", "glassport")
            val r = try {
                request(pc.address, pc.pin, "POST", "/_pair", body.toString().toByteArray(), "application/json")
            } catch (e: Exception) {
                Log.i(TAG, "pair failed at ${pc.address}: ${e.javaClass.simpleName}")
                last = Reason.FAILED
                continue
            }
            if (r.status != 200) {
                last = if (runCatching { JSONObject(r.text).optString("error") }.getOrNull() == "no code") Reason.NO_CODE else Reason.WRONG_CODE
                continue
            }
            val j = JSONObject(r.text)
            val key = derive(kp.first, kp.second, Base64.getUrlDecoder().decode(j.getString("pcKey")), code, pc.pin)
            val now = System.currentTimeMillis()
            val l = Link(j.getString("pcId"), j.optString("pcName", pc.name), pc.address, pc.pin, j.getString("deviceId"), key,
                linkedAt = now, lastContact = now, lanPrefix = lanPrefixNow())
            save(ctx, l)
            removedByPc = false
            failingSince = 0
            wake()
            return l
        }
        throw Failure(last, "pair failed")
    }

    /** 連携を解除する（PC にも伝える。伝えられなくてもスマホの鍵は消す） */
    fun unlink(ctx: Context) {
        val l = link(ctx) ?: return
        runCatching { call(l, "POST", "/_link/unpair", emptyMap(), sign(l, "unpair", "", "", "", ""), ByteArray(0), retry = false) }
        save(ctx, null)
        removedByPc = false
        talking = false
        wake()
    }

    // ── 待ち受け ─────────────────────────────────────

    private class Poll(val upload: List<Pair<String, String>>, val deliver: List<JSONObject>, val pcName: String?)

    private fun poll(l: Link): Poll {
        val pending = PcOffers.pending(app)
        val body = JSONObject()
            .put("pending", JSONArray(pending.map { JSONObject().put("addon", it.addonId).put("name", it.name).put("size", it.size) }))
            .put("receivers", JSONObject(PcOffers.receivers().mapValues { JSONArray(it.value.toList()) }))
            .put("revs", l.revs)
            .toString().toByteArray()
        val r = call(l, "POST", "/_link/poll", emptyMap(), sign(l, "poll", "", hex(sha256(body)), "", ""), body, readMs = POLL_READ_MS)
        val j = JSONObject(r.text)
        update(app) { it.copy(lastContact = System.currentTimeMillis(), lanPrefix = lanPrefixNow(), pcName = j.optString("pcName", it.pcName)) }
        val up = j.optJSONArray("upload") ?: JSONArray()
        val dl = j.optJSONArray("deliver") ?: JSONArray()
        return Poll(
            (0 until up.length()).map { up.getJSONObject(it).let { o -> o.optString("addon") to o.optString("name") } },
            (0 until dl.length()).map { dl.getJSONObject(it) },
            j.optString("pcName").ifEmpty { null },
        )
    }

    private fun handle(p: Poll) {
        for (d in p.deliver) {
            val l = link(app) ?: return
            val addon = d.optString("addon")
            val kind = d.optString("kind")
            val rev = d.optLong("rev")
            try {
                val plain = open(l.key, l.deviceId, d.getString("iv"), d.getString("data"))
                if (!PcOffers.deliver(app, addon, kind, plain)) Log.i(TAG, "no receiver for $addon/$kind")
            } catch (e: Exception) {
                Log.w(TAG, "deliver failed: $addon/$kind", e)
            }
            // 受け取れなかったときも版を進める（同じ物を何度も受け取り直さないため。PC で版が変われば届き直す）
            update(app) { it.copy(revs = JSONObject(it.revs.toString()).put("$addon/$kind", rev)) }
        }
        if (p.upload.isEmpty()) return
        val pending = PcOffers.pending(app)
        for ((addon, name) in p.upload) {
            val item = pending.firstOrNull { it.addonId == addon && it.name == name } ?: continue
            val l = link(app) ?: return
            val size = item.file.length()
            val mtime = item.file.lastModified()
            send(l, item)
            // 送っているあいだに中身が変わっていなければ、受け取られた印を付ける
            if (item.file.length() == size && item.file.lastModified() == mtime) PcOffers.markTaken(app, item, size, mtime)
            update(app) { it.copy(lastContact = System.currentTimeMillis()) }
        }
    }

    // ── 送る ─────────────────────────────────────────

    private fun send(l: Link, p: PcOffers.Pending) {
        val file = p.file
        val name = "${p.addonId}/${p.name}"
        val size = file.length()
        val whole = sha256File(file)
        val q = mapOf("addon" to p.addonId, "name" to p.name)
        val st = JSONObject(call(l, "GET", "/_rec/status", q + ("sha256" to whole), sign(l, "status", name, whole, "", "")).text)
        if (st.optBoolean("received")) return
        var offset = st.optLong("offset", 0).coerceIn(0, size)
        RandomAccessFile(file, "r").use { raf ->
            while (offset < size) {
                val n = minOf(CHUNK.toLong(), size - offset).toInt()
                val buf = ByteArray(n)
                raf.seek(offset)
                raf.readFully(buf)
                val r = call(l, "POST", "/_rec/upload", q + ("offset" to offset.toString()),
                    sign(l, "upload", name, offset.toString(), n.toString(), hex(sha256(buf))), buf)
                offset = JSONObject(r.text).optLong("offset", offset + n)
            }
        }
        val d = JSONObject(call(l, "POST", "/_rec/done", q + mapOf("size" to size.toString(), "sha256" to whole),
            sign(l, "done", name, size.toString(), whole, ""), ByteArray(0)).text)
        if (!d.optBoolean("received")) throw Failure(Reason.FAILED, "not received")
    }

    /** 署名の文：`<種類>\n<device>\n<名前>\n<a>\n<b>\n<c>\n<時刻>` を録音用の鍵で HMAC-SHA256 にする */
    private fun sign(l: Link, kind: String, name: String, a: String, b: String, c: String): Map<String, String> {
        val time = System.currentTimeMillis().toString()
        val recKey = hmac(l.key, "glassport-rec/1".toByteArray())
        val sig = hex(hmac(recKey, listOf(kind, l.deviceId, name, a, b, c, time).joinToString("\n").toByteArray()))
        return mapOf("X-Rec-Time" to time, "X-Rec-Sig" to sig)
    }

    /** つないで呼ぶ。つながらなければ、同じ PC を探し直して 1 回だけやり直す。200 でなければ [Failure] */
    private fun call(
        l: Link, method: String, path: String, query: Map<String, String>, headers: Map<String, String>,
        body: ByteArray? = null, readMs: Int = READ_MS, retry: Boolean = true,
    ): Response {
        val q = (mapOf("device" to l.deviceId) + query).entries.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }
        val r = try {
            request(l.address, l.pin, method, "$path?$q", body, "application/octet-stream", headers, CONNECT_MS, readMs)
        } catch (e: Exception) {
            if (!retry || System.currentTimeMillis() - lastScan < 60_000) throw Failure(Reason.FAILED, e.javaClass.simpleName)
            lastScan = System.currentTimeMillis()
            val again = discover(l.pcId, l.pin).firstOrNull() ?: throw Failure(Reason.NOT_FOUND, "pc not found")
            update(app) { it.copy(address = again.address) }
            try {
                request(again.address, l.pin, method, "$path?$q", body, "application/octet-stream", headers, CONNECT_MS, readMs)
            } catch (e2: Exception) {
                throw Failure(Reason.FAILED, e2.javaClass.simpleName)
            }
        }
        if (r.status == 200) return r
        if (r.status == 404 && runCatching { JSONObject(r.text).optString("error") }.getOrNull() == "unknown device") {
            throw Failure(Reason.UNPAIRED, "unknown device")
        }
        throw Failure(Reason.FAILED, "${r.status} ${r.text.take(80)}")
    }

    // ── PC を探す ────────────────────────────────────

    private class Found(val address: String, val id: String, val name: String, val pin: String)

    /** 同じ Wi‑Fi（/24）の中の PC ブリッジ。[id]・[pin] を渡すと、その PC だけ */
    private fun discover(id: String?, pin: String?): List<Found> {
        val selves = localAddresses()
        if (selves.isEmpty()) return emptyList()
        val pool = Executors.newFixedThreadPool(SCAN_THREADS)
        try {
            val tasks = selves.flatMap { self ->
                val prefix = self.substringBeforeLast('.')
                (1..254).map { "$prefix.$it" }.filter { it != self }
            }.distinct().map { addr ->
                Callable {
                    try {
                        val r = request(addr, pin, "GET", "/_hello", null, null, emptyMap(), SCAN_CONNECT_MS, SCAN_READ_MS)
                        val j = JSONObject(r.text)
                        if (r.status == 200 && j.optString("app") in BRIDGE_APPS && (id == null || j.optString("id") == id)) {
                            Found(addr, j.optString("id"), j.optString("name"), r.pin ?: "")
                        } else {
                            null
                        }
                    } catch (e: Exception) {
                        null
                    }
                }
            }
            return pool.invokeAll(tasks, SCAN_TOTAL_MS, TimeUnit.MILLISECONDS)
                .mapNotNull { f -> runCatching { f.get() }.getOrNull() }
                .filter { it.pin.isNotEmpty() }
        } finally {
            pool.shutdownNow()
        }
    }

    // ── 通信（証明書は公開鍵の SHA-256 で確かめる） ─────────

    private class Response(val status: Int, val text: String, val pin: String?)

    private fun request(
        address: String, pin: String?, method: String, path: String, body: ByteArray?, contentType: String?,
        headers: Map<String, String> = emptyMap(), connectMs: Int = CONNECT_MS, readMs: Int = READ_MS,
    ): Response {
        val trust = PinTrust(pin)
        val conn = URL("https://$address:$PORT$path").openConnection() as HttpsURLConnection
        conn.sslSocketFactory = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }.socketFactory
        // 住所の名前ではなく、証明書の公開鍵（PinTrust）で相手を確かめる
        conn.hostnameVerifier = javax.net.ssl.HostnameVerifier { _, _ -> true }
        conn.instanceFollowRedirects = false
        conn.useCaches = false
        conn.connectTimeout = connectMs
        conn.readTimeout = readMs
        conn.requestMethod = method
        conn.setRequestProperty("Accept", "application/json")
        headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
        try {
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", contentType ?: "application/octet-stream")
                conn.setFixedLengthStreamingMode(body.size)
                conn.outputStream.use { it.write(body) }
            }
            val status = conn.responseCode
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.use { s -> s.readBytes().toString(Charsets.UTF_8) } ?: ""
            return Response(status, text, trust.seen)
        } finally {
            conn.disconnect()
        }
    }

    /** [expected] が null なら、相手の証明書の公開鍵の SHA-256 を [seen] に残して通す（探すとき・連携するとき） */
    private class PinTrust(private val expected: String?) : X509TrustManager {
        @Volatile var seen: String? = null
        override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String?) {
            val got = hex(sha256(chain.firstOrNull()?.publicKey?.encoded ?: throw CertificateException("no certificate"))).uppercase()
            seen = got
            if (expected != null && !MessageDigest.isEqual(expected.toByteArray(), got.toByteArray())) {
                throw CertificateException("certificate does not match")
            }
        }
        override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String?) = throw CertificateException()
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    // ── 暗号（Android の標準） ─────────────────────────

    private fun keyPair(): Pair<KeyPair, String> =
        listOf("X25519", "XDH").firstNotNullOfOrNull { name ->
            runCatching { KeyPairGenerator.getInstance(name).generateKeyPair() to CURVE_X25519 }.getOrNull()
        } ?: (KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair() to CURVE_P256)

    private fun derive(mine: KeyPair, curve: String, pcSpki: ByteArray, code: String, pin: String): ByteArray {
        val (kf, ka) = if (curve == CURVE_X25519) "XDH" to "XDH" else "EC" to "ECDH"
        val pcPublic = KeyFactory.getInstance(kf).generatePublic(X509EncodedKeySpec(pcSpki))
        val secret = KeyAgreement.getInstance(ka).apply {
            init(mine.private)
            doPhase(pcPublic, true)
        }.generateSecret()
        // HKDF-SHA256（RFC 5869）。長さは 32 バイト（1 ブロック）
        val prk = hmac(code.toByteArray(), secret)
        return hmac(prk, INFO.toByteArray() + pin.toByteArray() + byteArrayOf(1))
    }

    private fun open(key: ByteArray, aad: String, iv: String, data: String): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, Base64.getUrlDecoder().decode(iv)))
        c.updateAAD(aad.toByteArray())
        return c.doFinal(Base64.getUrlDecoder().decode(data))
    }

    private fun b64u(b: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(b)

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data)

    private fun sha256(b: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(b)

    private fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it) }

    private fun sha256File(f: java.io.File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { s ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = s.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return hex(md.digest())
    }

    /** 画面に出す形（4 文字ずつ区切る） */
    fun groupPin(pin: String) = pin.chunked(4).joinToString(" ")
}

private fun <T> java.util.Enumeration<T>.toList(): List<T> = java.util.Collections.list(this)
