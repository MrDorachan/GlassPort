// 試験用の小さなアドオン（hello）。本体がアドオンを署名を確かめて読み込めるかを、エミュレーターで確かめるために使う。
// 試験用の鍵（addon-signing/testkeys/）で署名し、debug 版の本体だけが受ける。公開するアドオンではない。
//   bash scripts/addon-test/run.sh
plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "io.github.mrdorachan.testaddon"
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
