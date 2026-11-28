package io.github.mrdorachan.evenhubbackend.addon

import android.content.Context
import android.util.Log
import io.github.mrdorachan.evenhubbackend.addon.format.AddonVerifier
import io.github.mrdorachan.evenhubbackend.addon.format.Crypto
import io.github.mrdorachan.evenhubbackend.addon.format.RevocationList
import io.github.mrdorachan.evenhubbackend.addon.format.TrustedRoot
import java.io.File

/**
 * 本体が信頼するルートの公開鍵と、アドオンが使ってよい受け口と、失効の一覧。
 *
 * - 公式のルートは主（root-1）と予備（root-2）の 2 つ。予備は、主をなくした・漏れたときに代わりに使う。
 * - debug 版は、試験用のルート（addon-signing/testkeys/）も信頼する（[BuildTrust]。release 版では空）。
 * - ほかの開発者の提供元は、開発者向けオプションで登録したものだけ（[Publishers]）。
 */
object TrustStore {
    /**
     * 公式のルートの公開鍵（id と、公開鍵の 1 行の文字）。
     * 公開鍵の SHA-256：
     * - root-1 E4B7 1DCD 85E7 645A 9765 60B3 BF0A F3C4 60A0 1776 2E3F 4F0C 0B8F 2945 D795 0E89
     * - root-2 9E64 34F8 3D6F 5D8E 4F79 1A33 7C9B 40F3 FE7E 61BE CF29 FDF6 58F9 8256 40EE 5491
     */
    private val OFFICIAL: List<Pair<String, String>> = listOf(
        "root-1" to "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEPqiqJzCassHEEtgESK5ZRsQAxLNn3U0PMiMfy2SwKfIJr3FN7ESEUyBJ9nNEW0LXLbI/17gW5qI1qwGqxFeAgw==",
        "root-2" to "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEn1/YjenNp0Xlg++3jiZ/4TJTsT34Q0Lg8eIffufYh07mgdk8EOvuLwTOIiozYB5D/PasQQ4JH2nVXk6wDqfHxA==",
    )

    /** 公式のルート（本体に埋め込んだもの。debug 版は試験用のルートも） */
    val officialRoots: List<TrustedRoot> by lazy {
        OFFICIAL.map { (id, pub) -> TrustedRoot(id, Crypto.decodePublicKey(pub), official = true, publisher = "official") } +
            BuildTrust.roots
    }

    /** 確かめに使うルート：公式と、開発者向けオプションで登録した提供元（オンのときだけ） */
    fun roots(ctx: Context): List<TrustedRoot> = officialRoots + Publishers.roots(ctx)

    /**
     * 本体が前もって宣言している受け口（アドオンの `permissions` はこの中からだけ選べる）。
     * addon-signing の addon-sign（verify）の一覧と合わせる。
     */
    val PERMISSIONS = setOf("notification-access", "package-names", "network", "files", "own-auth", "pc")

    /** 失効の一覧（[CatalogClient] が取り、署名を確かめたもの。止めたものは取り消さない） */
    @Volatile
    var revocation: RevocationList = RevocationList.EMPTY
        private set

    private fun file(ctx: Context) = File(File(ctx.filesDir, "catalog").apply { mkdirs() }, "revocation.json")

    /** 起動のとき：前に受けた失効の一覧を読む（アドオンを読み込む前に呼ぶ） */
    @Synchronized
    fun load(ctx: Context) {
        val f = file(ctx)
        if (!f.isFile) return
        revocation = try {
            RevocationList.parse(f.readBytes())
        } catch (e: Exception) {
            Log.w("TrustStore", "revocation file is broken", e)
            revocation
        }
    }

    @Synchronized
    fun saveRevocation(ctx: Context, list: RevocationList) {
        file(ctx).writeBytes(list.toJson())
        revocation = list
    }

    fun verifier(ctx: Context): AddonVerifier = AddonVerifier(roots(ctx), revocation, PERMISSIONS)
}
