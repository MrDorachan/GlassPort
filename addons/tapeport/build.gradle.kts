// アドオン TapePort（id tapeport）。/tapeport を受け持つ。グラスのアプリ Pocket Tape の録音を Opus にしてスマホに保存する。
//   ./gradlew :addons:tapeport:packAddon → build/addon/tapeport-unsigned.zip
//   ./gradlew :addons:tapeport:testDebugUnitTest（Ogg の書き方の試験。Android の端末は要らない）
// 署名は addon-sign の sign で行う（試験では scripts/addon-test/push-addon.sh が試験用の鍵で署名して入れる）。
plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "io.github.mrdorachan.addon.tapeport"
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
    testImplementation("junit:junit:4.13.2")
    // 端末の外の単体の試験で org.json を本物で動かす
    testImplementation("org.json:json:20240303")
}

apply(from = rootProject.file("gradle/pack-addon.gradle.kts"))
