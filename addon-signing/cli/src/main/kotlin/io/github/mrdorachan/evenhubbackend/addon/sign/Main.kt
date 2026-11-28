package io.github.mrdorachan.evenhubbackend.addon.sign

import io.github.mrdorachan.evenhubbackend.addon.format.AddonManifest
import io.github.mrdorachan.evenhubbackend.addon.format.AddonPackage
import io.github.mrdorachan.evenhubbackend.addon.format.AddonVerifier
import io.github.mrdorachan.evenhubbackend.addon.format.Crypto
import io.github.mrdorachan.evenhubbackend.addon.format.DeveloperCert
import io.github.mrdorachan.evenhubbackend.addon.format.RevocationList
import io.github.mrdorachan.evenhubbackend.addon.format.Signing
import io.github.mrdorachan.evenhubbackend.addon.format.TrustedRoot
import io.github.mrdorachan.evenhubbackend.addon.format.Verdict
import java.io.File
import java.security.PrivateKey
import java.time.LocalDate
import java.util.zip.ZipInputStream
import kotlin.system.exitProcess

/**
 * アドオンの署名の道具（PC で動かす）。
 *
 * 秘密鍵はパスワードで暗号化したファイル（`<名前>.key.pem`）、公開鍵は 1 行の文字のファイル（`<名前>.pub`）。
 * パスワードは画面で入力する（ファイルや環境変数には書かない）。
 * 使い方は `addon-sign help`。
 */
private const val HELP = """addon-sign — GlassPort のアドオンの署名の道具

使い方：
  addon-sign keygen --out <パス>
      鍵のペアを作る。<パス>.key.pem（秘密鍵。パスワードで暗号化）と <パス>.pub（公開鍵）を書く。
      ルート鍵（主・予備）も開発者の鍵も、このコマンドで作る。

  addon-sign fingerprint --pub <公開鍵>
      公開鍵の SHA-256 を表示する（人に見せて確かめてもらうとき）。

  addon-sign cert --root-key <ルートの秘密鍵> --root-id <root-1 など> --dev-pub <開発者の公開鍵>
                  --developer <英小文字の名前> --name <表示名> --addons <id,id> [--days 365] [--from YYYY-MM-DD]
                  --out <フォルダ>
      開発者の証明書を出す。<フォルダ>/developer.cert.json と developer.cert.sig を書く。

  addon-sign revoke --root-key <ルートの秘密鍵> --root-id <root-1 など> --dir <revoked.json のあるフォルダ>
                    (--cert <開発者の公開鍵> | --addon <id@versionCode> | --root <ルートの公開鍵>)
      失効の一覧に 1 件足して、通し番号を上げて署名し直す。
      --empty true を付けると、何も足さずに通し番号を上げて署名する（初めて公開するときの空の一覧）。

  addon-sign sign --key <開発者の秘密鍵> --pub <開発者の公開鍵> --cert <証明書のフォルダ>
                  --in <manifest.json と classes.dex を入れた zip> --out <id>-<版>.addon
      アドオンに署名する。

  addon-sign verify --root <ルートの公開鍵>[,<ルートの公開鍵>] --root-id <root-1>[,<root-2>]
                    [--revoked <revoked.json のあるフォルダ>] [--installed <versionCode>] [--third-party true] --in <.addon>
      本体と同じ決まりで確かめる（出す前の確認）。ほかの開発者のアドオン（名前が「提供元.名前」）は --third-party true を付ける。
      --revoked は公式のアドオンを確かめるときだけ使える（--third-party true とは一緒に使えない）。

  addon-sign help
"""

fun main(args: Array<String>) {
    val cmd = args.firstOrNull() ?: "help"
    val opts = parseOpts(args.drop(1))
    try {
        when (cmd) {
            "keygen" -> keygen(opts)
            "fingerprint" -> fingerprint(opts)
            "cert" -> cert(opts)
            "revoke" -> revoke(opts)
            "sign" -> sign(opts)
            "verify" -> verify(opts)
            "help", "-h", "--help" -> println(HELP)
            else -> fail("知らないコマンドです：$cmd（addon-sign help を見てください）")
        }
    } catch (e: UsageException) {
        System.err.println("エラー：${e.message}")
        exitProcess(2)
    } catch (e: Crypto.WrongPasswordException) {
        System.err.println("エラー：${e.message}")
        exitProcess(1)
    } catch (e: Exception) {
        System.err.println("エラー：${e.message ?: e::class.java.simpleName}")
        exitProcess(1)
    }
}

private class UsageException(message: String) : Exception(message)

private fun fail(message: String): Nothing = throw UsageException(message)

private fun parseOpts(rest: List<String>): Map<String, String> {
    val m = LinkedHashMap<String, String>()
    var i = 0
    while (i < rest.size) {
        val k = rest[i]
        if (!k.startsWith("--")) fail("「$k」の意味が分かりません（--名前 値 の形で書いてください）")
        if (i + 1 >= rest.size) fail("$k の値がありません")
        m[k.removePrefix("--")] = rest[i + 1]
        i += 2
    }
    return m
}

private fun Map<String, String>.need(key: String): String = this[key] ?: fail("--$key を指定してください")

// ── パスワード ───────────────────────────────────────────────

private fun readPassword(prompt: String): CharArray {
    val console = System.console()
    if (console != null) return console.readPassword(prompt) ?: fail("パスワードが入力されませんでした")
    // 画面の無いとき（試験など）は標準入力の 1 行
    System.err.print(prompt)
    return (readLine() ?: fail("パスワードが入力されませんでした")).toCharArray()
}

private fun newPassword(): CharArray {
    val a = readPassword("新しいパスワード（12 文字以上）：")
    if (a.size < 12) fail("パスワードは 12 文字以上にしてください")
    val b = readPassword("もう一度：")
    if (!a.contentEquals(b)) fail("2 回のパスワードが違います")
    return a
}

private fun loadPrivateKey(path: String): PrivateKey {
    val f = File(path)
    if (!f.isFile) fail("秘密鍵のファイルがありません：$path")
    val pw = readPassword("${f.name} のパスワード：")
    return Crypto.decryptPrivateKey(f.readText(), pw).also { pw.fill(' ') }
}

private fun loadPublicKey(path: String) =
    File(path).takeIf { it.isFile }?.let { Crypto.decodePublicKey(it.readText()) } ?: fail("公開鍵のファイルがありません：$path")

// ── コマンド ─────────────────────────────────────────────────

private fun keygen(o: Map<String, String>) {
    val out = o.need("out")
    val keyFile = File("$out.key.pem")
    val pubFile = File("$out.pub")
    if (keyFile.exists() || pubFile.exists()) fail("同じ名前のファイルがもうあります（上書きしません）：${keyFile.path}")
    keyFile.absoluteFile.parentFile.mkdirs()
    val pair = Crypto.generateKeyPair()
    val pw = newPassword()
    keyFile.writeText(Crypto.encryptPrivateKey(pair.private, pw))
    pw.fill(' ')
    pubFile.writeText(Crypto.encodePublicKey(pair.public) + "\n")
    println("秘密鍵：${keyFile.path}（パスワードで暗号化しました。GitHub やクラウドに置かないでください）")
    println("公開鍵：${pubFile.path}")
    println("公開鍵の SHA-256：${Crypto.displayFingerprint(Crypto.fingerprint(pair.public))}")
}

private fun fingerprint(o: Map<String, String>) {
    println(Crypto.displayFingerprint(Crypto.fingerprint(loadPublicKey(o.need("pub")))))
}

private fun cert(o: Map<String, String>) {
    val from = o["from"]?.let { LocalDate.parse(it) } ?: LocalDate.now()
    val days = (o["days"] ?: "365").toLongOrNull() ?: fail("--days は日数（整数）にしてください")
    val addons = o.need("addons").split(',').map { it.trim() }.filter { it.isNotEmpty() }
    if (addons.isEmpty()) fail("--addons に、作ってよいアドオンの id を書いてください")
    val c = DeveloperCert(
        developer = o.need("developer"),
        name = o.need("name"),
        publicKey = loadPublicKey(o.need("dev-pub")),
        addons = addons,
        notBefore = from,
        notAfter = from.plusDays(days),
        issuedBy = o.need("root-id"),
    )
    val signed = Signing.issueCert(c, loadPrivateKey(o.need("root-key")))
    val dir = File(o.need("out")).apply { mkdirs() }
    File(dir, AddonPackage.CERT).writeBytes(signed.json)
    File(dir, AddonPackage.CERT_SIG).writeBytes(signed.sig)
    println("証明書を出しました：${dir.path}（${c.developer}、${addons.joinToString()}、${c.notBefore} 〜 ${c.notAfter}）")
}

private fun revoke(o: Map<String, String>) {
    val dir = File(o.need("dir")).apply { mkdirs() }
    val jsonFile = File(dir, "revoked.json")
    val current = if (jsonFile.isFile) RevocationList.parse(jsonFile.readBytes()) else RevocationList.EMPTY
    val cert = o["cert"]?.let { Crypto.fingerprint(loadPublicKey(it)) }
    val root = o["root"]?.let { Crypto.fingerprint(loadPublicKey(it)) }
    val addon = o["addon"]?.also { if (!Regex("^[a-z][a-z0-9.-]*@[0-9]+$").matches(it)) fail("--addon は <id>@<versionCode> の形にしてください") }
    val empty = o["empty"] == "true"
    if (!empty && listOfNotNull(cert, root, addon).size != 1) fail("--cert・--addon・--root のどれか 1 つを指定してください（何も止めない一覧は --empty true）")
    val next = Signing.nextRevocation(current, o.need("root-id"), LocalDate.now(), addRoot = root, addCert = cert, addAddon = addon)
    val signed = Signing.signRevocation(next, loadPrivateKey(o.need("root-key")))
    jsonFile.writeBytes(signed.json)
    File(dir, "revoked.json.sig").writeBytes(signed.sig)
    println("失効の一覧を書きました：${jsonFile.path}（通し番号 ${next.seq}）")
}

private fun sign(o: Map<String, String>) {
    val (manifest, dex) = readUnsigned(File(o.need("in")))
    val certDir = File(o.need("cert"))
    val signedCert = Signing.Signed(File(certDir, AddonPackage.CERT).readBytes(), File(certDir, AddonPackage.CERT_SIG).readBytes())
    val pub = loadPublicKey(o.need("pub"))
    val pkg = Signing.signAddon(manifest, dex, signedCert, loadPrivateKey(o.need("key")), pub)
    val out = File(o.need("out"))
    if (out.exists()) fail("同じ名前のファイルがもうあります（上書きしません）：${out.path}")
    out.writeBytes(pkg.toZip())
    val m = AddonManifest.parse(manifest)
    println("署名しました：${out.path}（${m.id} ${m.version}、SHA-256 ${Crypto.hex(Crypto.sha256(out.readBytes()))}）")
}

/** `packAddon` が作った、manifest.json と classes.dex だけの zip を読む */
private fun readUnsigned(f: File): Pair<ByteArray, ByteArray> {
    if (!f.isFile) fail("ファイルがありません：${f.path}")
    var manifest: ByteArray? = null
    var dex: ByteArray? = null
    ZipInputStream(f.inputStream()).use { z ->
        while (true) {
            val e = z.nextEntry ?: break
            when (e.name) {
                AddonPackage.MANIFEST -> manifest = z.readBytes()
                AddonPackage.DEX -> dex = z.readBytes()
                else -> fail("署名する前の zip には manifest.json と classes.dex だけを入れてください（${e.name} があります）")
            }
        }
    }
    return Pair(manifest ?: fail("manifest.json がありません"), dex ?: fail("classes.dex がありません"))
}

private fun verify(o: Map<String, String>) {
    val pubs = o.need("root").split(',')
    val ids = o.need("root-id").split(',')
    if (pubs.size != ids.size) fail("--root と --root-id の数をそろえてください")
    // --third-party true：ほかの開発者のアドオンとして確かめる（名前は「提供元.名前」、URL は /x/<id>）
    val official = o["third-party"] != "true"
    val roots = pubs.zip(ids).map { (p, id) ->
        TrustedRoot(id.trim(), loadPublicKey(p.trim()), official = official, publisher = if (official) "official" else id.trim())
    }
    // 失効の一覧は公式のルートが署名するもの。ほかの開発者のルートでは確かめられないので、組み合わせない
    if (!official && o["revoked"] != null) {
        fail("--third-party true と --revoked は一緒に使えません（失効の一覧は公式のルートの署名で確かめます）")
    }
    var revocation = RevocationList.EMPTY
    o["revoked"]?.let { d ->
        val dir = File(d)
        val json = File(dir, "revoked.json").readBytes()
        val sig = File(dir, "revoked.json.sig").readBytes()
        revocation = AddonVerifier.acceptRevocation(json, sig, roots, RevocationList.EMPTY)
            ?: fail("失効の一覧の署名が合いません")
    }
    val verifier = AddonVerifier(roots, revocation, allowedPermissions = KNOWN_PERMISSIONS)
    val installed = o["installed"]?.toLongOrNull()
    when (val v = verifier.verify(File(o.need("in")).readBytes(), AddonVerifier.Mode.INSTALL, LocalDate.now(), installedVersionCode = installed)) {
        is Verdict.Accepted -> println("OK：${v.manifest.id} ${v.manifest.version}（開発者 ${v.cert.developer}、ルート ${v.root.id}、証明書の期限 ${v.cert.notAfter}）")
        is Verdict.Rejected -> {
            System.err.println("NG（${v.reason}）：${v.detail}")
            exitProcess(1)
        }
    }
}

/** 本体が宣言する受け口（app の TrustStore.PERMISSIONS）。本体と合わせて直す */
private val KNOWN_PERMISSIONS = setOf("notification-access", "package-names", "network", "files", "own-auth", "pc")
