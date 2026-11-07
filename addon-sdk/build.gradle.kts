// アドオンを作るためのライブラリ（Addon の形と、本体が渡す道具 AddonHost）。
// 本体（:app）はこれを implementation で持ち、アドオンは compileOnly で使う
// （アドオンの classes.dex にこのライブラリを入れない。読み込むときは本体の中のものを使う）。
plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "io.github.mrdorachan.evenhubbackend.addon.sdk"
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
