# testkeys

[English](#english) | [日本語](#日本語)

## English

Keys for tests of add-on loading. **These are not real keys and not secret.** The password is `test-only-not-secret`.

- Only the debug build of GlassPort (the APK built with `./gradlew assembleDebug`) trusts `test-root`, so tests can install add-ons signed with these keys. The APK in Releases trusts only the official keys.
- Used by `scripts/addon-test/run.sh`. To recreate them, run `scripts/addon-test/make-test-keys.sh`.

## 日本語

アドオンの読み込みを試すための鍵です。**本物の鍵ではなく、秘密でもありません。** パスワードは `test-only-not-secret` です。

- `test-root` を信頼するのは、GlassPort の debug ビルド（`./gradlew assembleDebug` で作る APK）だけです。試験で、この鍵で署名したアドオンをインストールするためです。Releases の APK が信頼するのは、公式の鍵だけです。
- `scripts/addon-test/run.sh` で使います。作り直すときは `scripts/addon-test/make-test-keys.sh` を実行します。
