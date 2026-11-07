// 試験用の「再生アプリ」。音は出さず、MediaSession だけを作る。
// エミュレーターでブリッジの /media を確かめるために使う（実機には入れない）。
plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "io.github.mrdorachan.testplayer"
    compileSdk {
        version = release(36)
    }
    defaultConfig {
        applicationId = "io.github.mrdorachan.testplayer"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}
