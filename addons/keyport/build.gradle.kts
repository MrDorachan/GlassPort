// アドオン KeyPort（id keyport）。/keyport を受け持つ。認証が必要な Web API を、プラグインアプリが鍵を持たずに呼べるようにする。
//   ./gradlew :addons:keyport:packAddon → build/addon/keyport-unsigned.zip
// 署名は addon-sign の sign で行う（試験では scripts/addon-test/push-addon.sh が試験用の鍵で署名して入れる）。
// 試験は scripts/addon-test/keyport.sh（エミュレーター）。
plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "io.github.mrdorachan.addon.keyport"
    compileSdk {
        version = release(36)
    }
    defaultConfig {
        minSdk = 26
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    compileOnly(project(":addon-sdk"))
}

apply(from = rootProject.file("gradle/pack-addon.gradle.kts"))
