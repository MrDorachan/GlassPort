// アドオン TunePort（id tuneglance）。/media と /device を受け持つ。
//   ./gradlew :addons:tuneglance:packAddon → build/addon/tuneglance-unsigned.zip
// 署名は addon-sign の sign で行う（試験では scripts/addon-test/push-addon.sh が試験用の鍵で署名して入れる）。
plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "io.github.mrdorachan.addon.tuneglance"
    compileSdk {
        version = release(36)
    }
    // TakeMotions Media Bridge を元にしたコード（再生中の曲を読む）。出どころは third_party/media-bridge/README.md
    sourceSets["main"].kotlin.srcDir("../../third_party/media-bridge/tuneport")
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
