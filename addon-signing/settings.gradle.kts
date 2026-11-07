// アドオンの署名（作る・確かめる）だけの小さなビルド。Android に依存しないので、
// Android SDK の無い PC やクラウドでも `../gradlew -p addon-signing test` で試験できる。
// 本体（:app）からは includeBuild でこの :format を使う（署名する計算と確かめる計算を同じコードにするため）。
pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenCentral()
    }
}

rootProject.name = "addon-signing"
include(":format")
include(":cli")
