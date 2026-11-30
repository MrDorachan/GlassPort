package io.github.mrdorachan.addon.keyport

/**
 * 画面に出す文（英語と日本語）。アドオンは Android のリソースを持てないので、ここに書く。
 * 言葉：登録 API（呼び出し名・表示名）、プラグインアプリ（Even Hub のプラグインアプリ）、
 * 接続したアプリ（ペアリングで許可したプラグインアプリ）、PC ブリッジ（PC の設定アプリ）。
 */
class Texts(val ja: Boolean) {
    private fun t(en: String, jp: String) = if (ja) jp else en

    val canDo = if (ja) listOf(
        "認証が必要な Web API（登録 API）に、このアプリが代わりにアクセスします",
        "認証情報はこのスマホの中で暗号化して保存し、プラグインアプリには渡しません",
        "登録 API ごとに、使ってよいプラグインアプリを決められます",
    ) else listOf(
        "Accesses web APIs that need authentication (registered APIs) on behalf of plugin apps",
        "Credentials are encrypted on this phone and never given to plugin apps",
        "You choose which plugin apps may use each registered API",
    )

    fun authLabel(a: AuthType) = when (a) {
        AuthType.NONE -> t("None", "なし")
        AuthType.API_KEY -> t("API key", "API キー")
        AuthType.BEARER -> t("Bearer token", "Bearer トークン")
        AuthType.BASIC -> t("Basic auth", "Basic 認証")
    }
    val whereHeader = t("Header", "ヘッダー")
    val whereQuery = t("Query", "クエリ")
    fun fKeyWhere(n: Int) = t("API key $n: where", "API キー $n の入れる場所")
    fun fKeyName(n: Int) = t("API key $n: name", "API キー $n の名前")
    fun fKeyValue(n: Int) = t("API key $n: value", "API キー $n の値")
    val secHeaders = t("Headers to add", "付けるヘッダー")
    fun fHeaderName(n: Int) = t("Header $n: name", "ヘッダー $n の名前")
    fun fHeaderValue(n: Int) = t("Header $n: value", "ヘッダー $n の値")
    val fPassHeaders = t("Headers passed from apps", "アプリから渡すヘッダー")
    val fReturnHeaders = t("Headers returned to apps", "アプリに返すヘッダー")
    val secResponse = t("Response", "応答")
    val fConnectSec = t("Connect timeout (seconds)", "つなぐまで待つ時間（秒）")
    val fReadSec = t("Read timeout (seconds)", "読み込みを待つ時間（秒）")
    val fMaxMb = t("Maximum response size (MB)", "応答の大きさの上限（MB）")
    fun limitsValue(connect: Int, read: Int, mb: Int, cache: Int) =
        t("Connect ${connect}s, read ${read}s, up to $mb MB, cache ${cache}s", "つなぐまで $connect 秒・読み込み $read 秒・$mb MB まで・キャッシュ $cache 秒")
    fun errRange(label: String, r: IntRange) = t("Enter ${r.first}–${r.last} for $label.", "${label}は ${r.first}〜${r.last} にしてください。")
    fun errHeader(reason: String) = when (reason) {
        "headerName", "passName" -> t("Use letters, digits and symbols such as - and _ for header names.", "ヘッダーの名前は英数字と - _ などの記号にしてください。")
        "headerValue" -> t("A header value is too long or has a line break.", "ヘッダーの値が長すぎるか、改行が入っています。")
        "returnName" -> t("Use letters, digits and symbols such as - and _ for header names.", "ヘッダーの名前は英数字と - _ などの記号にしてください。")
        "returnReserved" -> t("That header can’t be returned to apps (cookies, CORS and connection headers).", "そのヘッダーはアプリに返せません（クッキー・CORS・通信の下回りのヘッダー）。")
        "headerReserved", "passReserved" -> t("That header is set by authentication or by KeyPort and can’t be used here.", "そのヘッダーは認証か KeyPort が付けるので、ここでは使えません。")
        else -> t("Too many headers.", "ヘッダーが多すぎます。")
    }
    val errKeyName =t("Enter an API key name (letters, digits and symbols such as - and _).", "API キーの名前を入力してください（英数字と - _ などの記号）。")

    val connections = t("Registered APIs", "登録 API")
    val noConnections = t("No registered APIs yet.", "登録 API はまだありません。")
    val addConnection = t("Add API", "登録 API を追加")
    fun sending(n: Int) = t("$n registered API(s)", "登録 API $n 件")
    val clientCert = t("Client certificate", "クライアント証明書")
    fun lastLine(s: String) = t("Last result: $s", "最後の結果：$s")
    fun list(items: List<String>) = items.joinToString(t(", ", "、")).ifEmpty { t("None", "なし") }
    fun date(at: Long): String = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(java.util.Date(at))
    fun dateTime(at: Long): String = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.ROOT).format(java.util.Date(at))

    // ── プラグインアプリの確認待ちと、接続したアプリ ──
    fun pairTitle(app: String) = t("$app wants to use APIs", "$app が使おうとしています")
    fun pairText(code: String, apis: List<String>) = t(
        "Number ${code.take(3)} ${code.drop(3)}\n${list(apis)}",
        "番号 ${code.take(3)} ${code.drop(3)}\n${list(apis)}",
    )
    val pairAllow = t("Allow", "許可する")
    val pairDeny = t("Deny", "拒否")
    fun appRow(name: String) = t("App: $name", "使うアプリ：$name")
    fun appApisLine(apis: List<String>) = t("APIs: ${list(apis)}", "登録 API：${list(apis)}")
    fun lastUsedLine(at: Long) = t("Last used: ${lastUsedValue(at)}", "最後に使った日：${lastUsedValue(at)}")
    fun lastUsedValue(at: Long) = if (at == 0L) t("Not yet", "まだありません") else date(at)
    val appForm = t("App", "使うアプリ")
    val fAppName = t("App", "アプリ")
    val fAppApis = t("Registered APIs", "登録 API")
    val fPairedOn = t("Connected on", "接続した日")
    val fLastUsed = t("Last used", "最後に使った日")
    val unpair = t("Disconnect", "接続を解除")
    fun unpairConfirm(name: String) = t("Disconnect “$name”?", "「$name」の接続を解除しますか？")
    val unpairedMsg = t("Disconnected.", "接続を解除しました。")
    val secAllowedApps = t("Allowed apps", "使ってよいアプリ")
    val noAllowedApps = t("None", "なし")
    val revoke = t("Remove", "外す")
    val revokedMsg = t("Removed.", "外しました。")
    fun notAllowed(app: String) = t("Refused $app (not allowed for this API)", "$app を断りました（この登録 API は許可していません）")
    val refusedMethod = t("Refused the method", "使える方法に無い呼び出しを断りました")
    val badAppKey = t("Refused a request without an app key", "アプリのキーの無い呼び出しを断りました")

    // ── GlassPort PC ブリッジ（PC。前の名前 KeyPort Setup） ──
    val setupRow = t("PC Bridge", "PC ブリッジ")
    fun sourcePc(name: String?) = t("Source PC: ${name ?: "none"}", "設定元の PC：${name ?: "なし"}")
    val setupSettings = t("PC Bridge settings", "PC ブリッジの設定")
    val receiveFromSetup = t("Receive from PC Bridge", "PC ブリッジから受け取る")
    fun listTitle(n: Int) = t("Registered APIs ($n)", "登録 API（$n 件）")
    fun authLine(a: AuthType) = t("Auth: ${authLabel(a)}", "認証：${authLabel(a)}")
    fun pcLine(name: String?) = t("PC: ${name ?: "none"}", "PC：${name ?: "なし"}")
    fun lastReceivedLine(at: Long) = t("Last received: ${whenValue(at)}", "最後に受け取った日時：${whenValue(at)}")
    fun whenValue(at: Long) = if (at == 0L) t("Not yet", "まだありません") else dateTime(at)
    val fCode = t("Number", "番号")
    val receive = t("Receive", "受け取る")
    val fPcName = t("PC name", "PC の名前")
    val fPin = t("Certificate public key SHA-256", "証明書の公開鍵の SHA-256")
    val fAddress = t("IP address", "IP アドレス")
    val fLastReceived = t("Last received", "最後に受け取った日時")
    val unlink = t("Unpair", "ペアリングを解除")
    fun unlinkConfirm(name: String) = t(
        "Unpair “$name”? The APIs received from it are also deleted.",
        "「$name」とのペアリングを解除しますか？受け取った登録 API も削除されます。",
    )
    val unlinkedMsg = t("Unpaired.", "ペアリングを解除しました。")
    val pcMark = t("  [PC]", "　［PC］")

    // ── 面（1.1.0 から） ──
    val pcBadge = "PC"
    val failedTag = t("Failed", "失敗しました")
    val fLastResult = t("Last result", "最後の結果")
    val secApps = t("Connected apps", "つないだアプリ")
    val noApps = t("No connected apps yet.", "つないだアプリはまだありません。")
    val usedLabel = t("Last used", "最後に使った")
    val notUsedYet = t("Not used yet", "まだ使っていません")
    val vLastReceived = t("Last received", "最後に受け取った")
    val vReceivedApis = t("Registered APIs received", "受け取った登録 API")
    fun countValue(n: Int) = t("$n", "$n 件")
    val notYet = t("Not yet", "まだありません")
    val pcNotLinked = t(
        "Link with your PC to receive the registered APIs you create there. Link in GlassPort: Settings → PC link.",
        "PC と連携すると、PC で作った登録 API が届きます。連携は GlassPort の［設定］→［PC 連携］で行います。",
    )
    val fFrom = t("Received from", "受け取り元")
    fun fromPcValue(name: String?) = t("PC Bridge (${name ?: "PC"})", "PC ブリッジ（${name ?: "PC"}）")
    fun receivedMsg(n: Int) = t("Received ($n APIs).", "受け取りました（登録 API $n 件）。")
    fun pairedMsg(name: String, n: Int) = t("Paired with “$name” ($n APIs).", "「$name」とペアリングしました（登録 API $n 件）。")
    val errCode = t("Enter the 6-digit number.", "6 桁の番号を入力してください。")
    val errFromPc = t("Change this API in PC Bridge.", "この登録 API は PC ブリッジで修正します。")

    // 登録 API の画面（名前と値だけを出す。使い方はマニュアルへ）
    val formNew = t("Add API", "登録 API を追加")
    val formEdit = t("Edit API", "登録 API を編集")
    val secDest = t("API", "登録 API")
    val fId = t("Call name", "呼び出し名")
    val fLabel = t("Display name", "表示名")
    val fDescription = t("What it does", "何をするか")
    val fUrl = t("URL", "URL")
    val secMethods = t("Methods", "使える方法")
    val errMethods = t("Turn on at least one method.", "使える方法を 1 つ以上オンにしてください。")
    val secAuth = t("Authentication", "認証")
    val fAuth = t("Type", "種類")
    val fToken = t("Token", "トークン")
    val fUser = t("User name", "ユーザー名")
    val fPassword = t("Password", "パスワード")
    val saved = t("Saved (enter only to change)", "保存済み（変えるときだけ入力）")
    val secCert = t("Certificates (optional)", "証明書（任意）")
    val fCert = t("Client certificate (.p12)", "クライアント証明書（.p12）")
    val fCertPassword = t("Certificate password", "証明書のパスワード")
    val fCa = t("Trusted CA (.pem)", "信頼する CA（.pem）")
    val fCaNone = t("None (the phone’s standard CAs)", "なし（スマホの標準）")
    // 前の「呼び出し元（Origin）の許可」。アプリのキーに移る間だけ使う
    val secCache = t("Cache", "キャッシュ")
    val fCache = t("Cache time (seconds)", "キャッシュする時間（秒）")
    val secTest = t("Test", "試す")
    val fTestPath = t("Path", "パス")
    val test = t("Test", "試す")
    val save = t("Save", "保存")
    val delete = t("Delete", "削除")
    fun deleteConfirm(id: String) = t(
        "Delete the API “$id”? Its saved token and certificates are also deleted.",
        "登録 API「$id」を削除しますか？保存したトークンと証明書も削除されます。",
    )

    // 入力の確認
    val errId = t("Use lowercase letters, digits and hyphens for the call name (up to 40 characters).", "呼び出し名は、英小文字・数字・ハイフンで 40 文字までにしてください。")
    val errDupId = t("An API with this call name already exists.", "同じ呼び出し名の登録 API があります。")
    val errUrl = t("Start the URL with https://.", "URL は https:// で始めてください。")
    fun errSecret(label: String) = t("Enter the $label.", "${label}を入力してください。")
    val errCert = t("The certificate can’t be opened. Check the password.", "証明書を開けません。パスワードを確認してください。")
    val errCa = t("The file can’t be read as a CA certificate.", "CA の証明書として読めません。")
    val errBig = t("The file is too large.", "ファイルが大きすぎます。")
    val savedMsg = t("Saved.", "保存しました。")
    val deletedMsg = t("Deleted.", "削除しました。")

    // 結果の説明
    val okResult = t("Succeeded", "成功")
    val failResult = t("Failed", "失敗")
    fun status(s: Int) = when (s) {
        in 300..399 -> t("Response $s (redirect; authentication may have failed)", "応答 $s（転送。認証が通らず、ログインの画面に回された可能性があります）")
        401, 403 -> t("Response $s (authentication failed; check the token)", "応答 $s（認証が通りません。トークンを確認してください）")
        404 -> t("Response 404 (the path doesn’t exist)", "応答 404（パスがありません）")
        in 500..599 -> t("Response $s (problem on the server)", "応答 $s（相手のサーバーの不調）")
        else -> t("Response $s", "応答 $s")
    }
    val eClientCert = t("A client certificate was required (not set, or not accepted)", "クライアント証明書を求められました（設定していないか、受け付けられません）")
    val eTrust = t("The server’s certificate isn’t trusted (set a trusted CA if it uses your own CA)", "サーバーの証明書を信頼できません（自分の CA なら「信頼する CA」を設定してください）")
    val eHostname = t("The server’s certificate doesn’t match the URL", "サーバーの証明書の名前が URL と合いません")
    val eSsl = t("The encrypted connection failed", "暗号化した接続に失敗しました")
    val eHost = t("The host wasn’t found (check the URL and the network)", "ホストが見つかりません（URL と通信を確認してください）")
    val eTimeout = t("No response in time", "時間内に応答がありません")
    val eConnect = t("Couldn’t connect", "つながりません")
    val eOther = t("Couldn’t get it", "取得に失敗しました")
    fun eTooBig(mb: Int) = t("The response is too large (up to $mb MB)", "応答が大きすぎます（$mb MB まで）")
}
