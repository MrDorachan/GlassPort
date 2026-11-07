package io.github.mrdorachan.evenhubbackend.addon

import io.github.mrdorachan.evenhubbackend.addon.format.Crypto
import io.github.mrdorachan.evenhubbackend.addon.format.TrustedRoot

/**
 * debug 版だけ：試験用のルート（addon-signing/testkeys/test-root.pub）を、公式と同じ扱いで信頼する。
 * 試験用の鍵は秘密ではないので、公開する版（release）には入れない（src/release の BuildTrust は空）。
 *
 * 目録は、アプリに同梱した試験用の目録（ビルドのときに試験用の鍵で署名して作る。app/build.gradle.kts の
 * makeTestCatalog）。公式の一覧と公式の鍵を使わずに、最初の案内から TunePort をインストールして試験できるように。
 * PC の試験用の目録（http://10.0.2.2:8000/ など）にも切り替えられる（DebugAddonActivity の cmd catalog）。
 */
object BuildTrust {
    private const val TEST_ROOT =
        "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEFwI43AJxNmZyDf49da0BGSLzDYIHUZKG8tYjL3a/IaCvOh3NU1kOiA48fkoEjljfu0tj0UE17g+Tfa48l1TvCw=="

    val roots: List<TrustedRoot> = listOf(
        TrustedRoot("test-root", Crypto.decodePublicKey(TEST_ROOT), official = true, publisher = "test"),
    )

    const val catalogUrl = "asset:test-catalog/"

    const val allowTestCatalog = true
}
