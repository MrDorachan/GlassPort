// 自分でアドオンを作るときの見本（id example.hello）。このフォルダを写して名前を変えて使う。
//   ./gradlew :samples:example-addon:packAddon → samples/example-addon/build/addon/example-addon-unsigned.zip
// 作ったあとの署名と配り方は README の「自分のアドオンを作る」。
plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "example.hello"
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
    // アドオンの部品（Addon・AddonHost）。GlassPort の中のものを使うので、アドオンには入れない（compileOnly）
    compileOnly(project(":addon-sdk"))
}

// 署名する前の zip（manifest.json と classes.dex）を作るタスク packAddon
apply(from = rootProject.file("gradle/pack-addon.gradle.kts"))
