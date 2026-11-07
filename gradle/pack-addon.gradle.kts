// アドオンのモジュール（Android のライブラリ）に足す、署名する前の zip を作るタスク。
//   apply(from = rootProject.file("gradle/pack-addon.gradle.kts"))
//
//   ./gradlew :<モジュール>:packAddon
//   → build/addon/<モジュール>-unsigned.zip（manifest.json と classes.dex だけ）
//
// 署名はしない。署名は PC の道具 addon-sign の sign で行う（README の「自分のアドオンを作る」）。
// classes.dex には、そのモジュールのクラスだけを入れる（addon-sdk と Kotlin の標準ライブラリは本体の中のものを使う）。

import java.util.Properties
import java.util.zip.ZipFile

val addonSdkDir: File = run {
    val lp = rootProject.file("local.properties")
    val p = Properties().apply { if (lp.exists()) lp.inputStream().use { load(it) } }
    val dir = p.getProperty("sdk.dir") ?: System.getenv("ANDROID_HOME")
        ?: error("Android SDK の場所が分かりません（local.properties の sdk.dir か ANDROID_HOME）")
    File(dir)
}
val addonAar = layout.buildDirectory.file("outputs/aar/${project.name}-release.aar")
val addonDexDir = layout.buildDirectory.dir("addon/dex")
val addonManifest = project.file("manifest.json")

val dexAddon = tasks.register("dexAddon") {
    description = "アドオンのクラスを classes.dex にする（d8）"
    dependsOn("bundleReleaseAar")
    inputs.file(addonAar)
    outputs.dir(addonDexDir)
    val sdk = addonSdkDir
    doLast {
        val work = addonDexDir.get().asFile
        work.deleteRecursively()
        work.mkdirs()
        val jar = File(work, "classes.jar")
        ZipFile(addonAar.get().asFile).use { z ->
            z.getInputStream(z.getEntry("classes.jar")).use { i -> jar.outputStream().use { i.copyTo(it) } }
        }
        val buildTools = File(sdk, "build-tools").listFiles().orEmpty()
            .filter { File(it, "d8").isFile }
            .maxByOrNull { it.name }
            ?: error("build-tools に d8 がありません：${sdk.path}")
        val androidJar = File(sdk, "platforms/android-36/android.jar")
        val p = ProcessBuilder(
            File(buildTools, "d8").path, "--release", "--min-api", "26",
            "--lib", androidJar.path, "--output", work.path, jar.path,
        ).inheritIO().start()
        check(p.waitFor() == 0) { "d8 が失敗しました" }
        jar.delete()
    }
}

tasks.register<Zip>("packAddon") {
    description = "署名する前のアドオンの zip（manifest.json と classes.dex）を作る"
    dependsOn(dexAddon)
    from(addonManifest)
    from(addonDexDir) { include("classes.dex") }
    archiveFileName.set("${project.name}-unsigned.zip")
    destinationDirectory.set(layout.buildDirectory.dir("addon"))
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}
