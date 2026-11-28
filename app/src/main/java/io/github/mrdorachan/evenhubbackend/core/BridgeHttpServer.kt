package io.github.mrdorachan.evenhubbackend.core

import android.content.Context
import android.util.Log
import fi.iki.elonen.NanoHTTPD
import io.github.mrdorachan.evenhubbackend.addon.AddonRegistry
import io.github.mrdorachan.evenhubbackend.addon.NotificationPort
import io.github.mrdorachan.evenhubbackend.addon.sdk.AddonRequest
import org.json.JSONArray
import org.json.JSONObject

/**
 * http://127.0.0.1:<port> で待ち受ける HTTP サーバー。URL を [Modules.all] と、
 * 読み込んだアドオン（[AddonRegistry]）に振り分ける。
 *
 *   GET /health       -> {"ok":true,"backend":"glassport","version":"..","modules":[..], ...}
 *   GET /addons       -> 入っているアドオンの一覧（鍵が要る）
 *   GET /<module>...  -> 各モジュール・アドオンの応答（鍵が要るものは、無いと 401）
 *
 * ループバック（127.0.0.1）にだけ結び付けるので、端末の外からは届かない。
 * Even Hub の WebView から fetch できるよう、すべての応答に CORS "*" と
 * Cache-Control: no-store を付ける。
 *
 * Media Bridge（TakeMotions）の /media・/health と互換。Now Playing などの
 * 既存のグラスのアプリがそのまま使える。
 */
class BridgeHttpServer(private val appContext: Context, port: Int) :
    NanoHTTPD("127.0.0.1", port) {

    companion object {
        /** アドオンに渡す本文の上限 */
        private const val MAX_BODY = 1L * 1024 * 1024
    }

    @Suppress("DEPRECATION")
    private val versionName: String = try {
        appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName ?: ""
    } catch (_: Exception) {
        ""
    }

    override fun serve(session: IHTTPSession): Response {
        if (session.method == Method.OPTIONS) {
            return cors(newFixedLengthResponse(Response.Status.NO_CONTENT, "text/plain", ""))
        }
        Stats.lastRequestMs = System.currentTimeMillis()

        val uri = session.uri.trimEnd('/').ifEmpty { "/" }
        if (uri == "/health") return json(Response.Status.OK, health(session))
        if (uri == "/addons") {
            if (!tokenOk(session)) return tokenRequired()
            return json(Response.Status.OK, AddonRegistry.toJson(appContext))
        }

        val module = Modules.all.firstOrNull {
            uri == it.prefix || uri.startsWith(it.prefix + "/")
        } ?: return serveAddon(uri, session)

        val path = uri.removePrefix(module.prefix)

        // 読むだけ（GET）は鍵なし。書き込み・操作（GET 以外）と、モジュールが指定した GET は鍵が要る
        val needsToken = session.method != Method.GET || module.requiresToken(path)
        if (needsToken && !tokenOk(session)) return tokenRequired()

        if (module.enabled(appContext)) {
            val raw = try {
                module.handleRaw(appContext, path, session)
            } catch (e: Exception) {
                return json(
                    Response.Status.INTERNAL_ERROR,
                    JSONObject().put("ok", false).put("error", e.message ?: e.javaClass.simpleName),
                )
            }
            if (raw != null) return raw(raw)
        }

        val body = try {
            if (!module.enabled(appContext)) module.disabledJson(path)
            else module.handle(appContext, path, session) ?: return notFound()
        } catch (e: Exception) {
            return json(
                Response.Status.INTERNAL_ERROR,
                JSONObject().put("ok", false).put("error", e.message ?: e.javaClass.simpleName),
            )
        }
        return json(Response.Status.OK, body)
    }

    /**
     * 公式のアドオンの URL で、そのアドオンが無い・止まっているときに本体が返すもの（機能が使えないことを表す形）。
     * Tune Glance などのグラスのアプリが、アドオンが無くても壊れないように。
     */
    private fun officialFallback(uri: String): JSONObject? {
        for (p in listOf("/media")) {
            if (uri == p) return JSONObject().put("enabled", false)
            if (uri.startsWith("$p/")) return JSONObject().put("ok", false).put("error", "${p.removePrefix("/")} disabled")
        }
        return null
    }

    /**
     * アドオンに回す。アドオンが例外を投げたら、そのアドオンだけを止めて 500 を返す（サーバーは止めない）。
     * 止めたアドオンは、読み込み直すまで 503 を返す（公式の URL は [officialFallback]）。
     */
    private fun serveAddon(uri: String, session: IHTTPSession): Response {
        val route = AddonRegistry.route(appContext, uri)
        val entry = route?.entry
        val addon = entry?.addon
        if (route == null || entry == null || entry.state != AddonRegistry.State.RUNNING || addon == null) {
            officialFallback(uri)?.let { return json(Response.Status.OK, it) }
            return if (route == null) notFound() else json(
                Response.Status.SERVICE_UNAVAILABLE,
                JSONObject().put("ok", false).put("enabled", false).put("error", "add-on stopped"),
            )
        }
        val path = route.path
        val needsToken = try {
            val wants = session.method != Method.GET || addon.requiresToken(route.prefix, path)
            // own-auth のアドオンが「自分で鍵を確かめる」と言った要求は、アクセスキーを求めない
            val ownKey = wants && "own-auth" in entry.manifest?.permissions.orEmpty() &&
                addon.checksOwnKey(session.method.name, route.prefix, path)
            wants && !ownKey
        } catch (e: Throwable) {
            return addonFailed(entry, e)
        }
        if (needsToken && !tokenOk(session)) return tokenRequired()

        val body = readBody(session) ?: return json(
            Response.Status.PAYLOAD_TOO_LARGE,
            JSONObject().put("ok", false).put("error", "body too large"),
        )
        val request = AddonRequest(
            method = session.method.name,
            prefix = route.prefix,
            path = path,
            // アクセスキーはアドオンに渡さない
            query = session.parameters.filterKeys { it != "token" },
            headers = session.headers.filterKeys { it != "x-backend-token" && it != "authorization" },
            body = body,
            rawQuery = session.queryParameterString
                ?.split("&")?.filter { it.isNotEmpty() && !it.startsWith("token=") }?.joinToString("&")?.ifEmpty { null },
        )
        val reply = try {
            addon.handle(request) ?: return notFound()
        } catch (e: Throwable) {
            return addonFailed(entry, e)
        }
        return raw(RawReply(reply.status, reply.mime, reply.body, reply.headers))
    }

    private fun addonFailed(entry: AddonRegistry.Entry, e: Throwable): Response {
        Log.w("BridgeHttpServer", "add-on ${entry.id} failed", e)
        entry.fail(e)
        return json(
            Response.Status.INTERNAL_ERROR,
            JSONObject().put("ok", false).put("error", "add-on failed"),
        )
    }

    /** 本文を読む（本文が無ければ空）。大きすぎるときは null */
    private fun readBody(session: IHTTPSession): ByteArray? {
        val len = session.headers["content-length"]?.toLongOrNull() ?: 0L
        if (len <= 0L) return ByteArray(0)
        if (len > MAX_BODY) return null
        val buf = ByteArray(len.toInt())
        var off = 0
        while (off < buf.size) {
            val n = session.inputStream.read(buf, off, buf.size - off)
            if (n < 0) break
            off += n
        }
        return if (off == buf.size) buf else buf.copyOf(off)
    }

    private fun tokenRequired() = json(
        Response.Status.UNAUTHORIZED,
        JSONObject().put("ok", false).put("error", "token required"),
    )

    /**
     * 鍵の受け取り方は3通り：`X-Backend-Token: <鍵>`、`Authorization: Bearer <鍵>`、
     * `?token=<鍵>`。ヘッダーを推奨（URL はログに残りやすい）。
     */
    private fun providedToken(session: IHTTPSession): String? {
        val h = session.headers // NanoHTTPD はヘッダー名を小文字にする
        h["x-backend-token"]?.let { return it.trim() }
        h["authorization"]?.let { a ->
            if (a.startsWith("Bearer ", ignoreCase = true)) return a.substring(7).trim()
        }
        return session.parameters["token"]?.firstOrNull()
    }

    private fun tokenOk(session: IHTTPSession): Boolean {
        val given = providedToken(session) ?: return false
        val expected = Prefs.token(appContext)
        return java.security.MessageDigest.isEqual(given.toByteArray(), expected.toByteArray())
    }

    private fun health(session: IHTTPSession): JSONObject {
        val out = JSONObject()
            .put("ok", true)
            .put("backend", "glassport")
            .put("version", versionName)
            // アドオンの分を先に（media・device の順）
            .put("modules", JSONArray(AddonRegistry.healthIds(appContext) + Modules.all.map { it.id }))
            // 送られた鍵が正しいか（書き込みをするアプリの設定画面の確認用）
            .put("tokenValid", tokenOk(session))
            // Media Bridge 互換の項目。字幕はまだ無い
            .put("caption", false)
            .put("captionRunning", false)
            // media は TunePort のアドオンが動いていれば true にする。
            // mediaAccess は本体の受け口（通知へのアクセス）が許可されているか
            .put("media", false)
            .put("mediaAccess", NotificationPort.granted(appContext))
        Modules.all.forEach { it.health(appContext, out) }
        AddonRegistry.health(appContext, out)
        return out
    }

    private fun notFound() =
        json(Response.Status.NOT_FOUND, JSONObject().put("error", "not found"))

    private fun json(status: Response.Status, body: JSONObject): Response =
        cors(newFixedLengthResponse(status, "application/json; charset=utf-8", body.toString()))

    private fun raw(r: RawReply): Response {
        val status = Response.Status.lookup(r.status) ?: object : Response.IStatus {
            override fun getDescription() = "${r.status} "
            override fun getRequestStatus() = r.status
        }
        val res = newFixedLengthResponse(status, r.mime, java.io.ByteArrayInputStream(r.body), r.body.size.toLong())
        r.headers.forEach { (k, v) -> res.addHeader(k, v) }
        return cors(res)
    }

    private fun cors(r: Response): Response {
        r.addHeader("Access-Control-Allow-Origin", "*")
        r.addHeader("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
        // どのヘッダーも送れるようにする（X-Backend-Token・Content-Type など）。"*" は Authorization を含まないので、名前でも並べる
        r.addHeader("Access-Control-Allow-Headers", "*, Authorization")
        // アドオンが付けたヘッダーを、プラグインアプリが読めるようにする
        r.addHeader("Access-Control-Expose-Headers", "*")
        r.addHeader("Cache-Control", "no-store")
        return r
    }
}

/** 画面に「最後に読まれた時刻」を出すための記録 */
object Stats {
    @Volatile var lastRequestMs = 0L
}
