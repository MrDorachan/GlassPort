pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "GlassPort"
// アドオンの署名の形と確かめのコード（:format）。Android に依存しない別のビルドなので includeBuild でつなぐ
includeBuild("addon-signing")
include(":app")
include(":addon-sdk")
include(":addons:tuneglance")
include(":addons:tapeport")
include(":addons:keyport")
include(":testaddon")
include(":testplayer")
include(":samples:example-addon")
