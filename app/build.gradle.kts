import java.io.FileInputStream
import java.util.Properties
import javax.inject.Inject
import org.gradle.process.ExecOperations

plugins {
    alias(libs.plugins.android.application)
}

// リリース署名は、Git に入れない keystore.properties（プロジェクト直下）で設定する。
// 無ければ debug 署名のまま（自分の端末に入れるだけなら debug で足りる）。
val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) load(FileInputStream(keystorePropsFile))
}

android {
    namespace = "io.github.mrdorachan.evenhubbackend"
    compileSdk {
        version = release(36)
    }
    // TakeMotions Media Bridge を元にしたコード（常駐・再起動・通知の受け口）。出どころは third_party/media-bridge/README.md
    sourceSets["main"].kotlin.srcDir("../third_party/media-bridge/app")

    defaultConfig {
        applicationId = "io.github.mrdorachan.evenhubbackend"
        minSdk = 26
        targetSdk = 36
        versionCode = 7
        versionName = "1.1.0"
    }

    signingConfigs {
        if (keystorePropsFile.exists()) {
            create("release") {
                storeFile = file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            if (keystorePropsFile.exists()) {
                signingConfig = signingConfigs.getByName("release")
            }
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        // 公開の前の検証用：release と同じ中身と署名で、公式の一覧だけを PC から読む（src/rc の BuildTrust）
        // 読む場所の既定はエミュレーターから見た PC（http://10.0.2.2:8000/）。スマホで試すときは、ビルドのときに
        // -PrcCatalogUrl=http://<PC の LAN の IP>:8000/ で PC の LAN の IP にする（http、LAN の IP の数字、末尾は /）。
        // パッケージ名は別（.rc）にして、release 版と並べてインストールできるようにする
        create("rc") {
            initWith(getByName("release"))
            applicationIdSuffix = ".rc"
            matchingFallbacks += listOf("release")
            val rcCatalogUrl = (project.findProperty("rcCatalogUrl") as String?) ?: "http://10.0.2.2:8000/"
            val rcIp = Regex("^http://(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})(:\\d{1,5})?/$").matchEntire(rcCatalogUrl)
                ?.groupValues?.drop(1)?.take(4)?.map { it.toInt() }
            require(rcIp != null && rcIp.all { it in 0..255 } &&
                (rcIp[0] == 10 || (rcIp[0] == 172 && rcIp[1] in 16..31) || (rcIp[0] == 192 && rcIp[1] == 168))) {
                "rcCatalogUrl は http://<LAN の IP（10.x・172.16〜31.x・192.168.x）>:<ポート>/ の形で指定してください：$rcCatalogUrl"
            }
            buildConfigField("String", "RC_CATALOG_URL", "\"$rcCatalogUrl\"")
        }
    }
    buildFeatures {
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.activity)
    // 127.0.0.1 だけで待ち受ける小さな HTTP サーバー
    implementation(libs.nanohttpd)
    // アドオンの形（Addon・AddonHost）と、署名の確かめ（addon-signing/ の :format。includeBuild でつなぐ）
    implementation(project(":addon-sdk"))
    implementation("io.github.mrdorachan.evenhubbackend:format")
}

/**
 * debug 版だけ：試験用のアドオンの一覧（TunePort を試験用の鍵で署名したもの）を作り、アプリに同梱する（asset:test-catalog/）。
 * 公式の一覧と公式の鍵を使わずに、debug 版の最初の案内から TunePort をインストールして試験できるように。
 * release 版には入らない（release 版は試験用の鍵を信頼しない）。
 */
abstract class MakeTestCatalog : DefaultTask() {
    @get:InputFiles abstract val unsignedZips: ConfigurableFileCollection
    @get:InputFile abstract val script: RegularFileProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty
    @get:Inject abstract val execOps: ExecOperations

    @TaskAction
    fun run() {
        val out = outputDir.get().asFile
        out.deleteRecursively()
        out.mkdirs()
        execOps.exec { commandLine(listOf("bash", script.get().asFile.path, out.path) + unsignedZips.files.sorted().map { it.path }) }
    }
}

val makeTestCatalog = tasks.register<MakeTestCatalog>("makeTestCatalog") {
    dependsOn(":addons:tuneglance:packAddon", gradle.includedBuild("addon-signing").task(":cli:installDist"))
    unsignedZips.from(
        rootProject.layout.projectDirectory.file("addons/tuneglance/build/addon/tuneglance-unsigned.zip"),
    )
    script.set(rootProject.layout.projectDirectory.file("scripts/addon-test/make-test-catalog.sh"))
    outputDir.set(layout.buildDirectory.dir("generated/testCatalog"))
}

/**
 * ライセンスの全文をアプリに入れる（assets/licenses/。設定の「ライセンスの全文」で読む）。
 * ファイルは `01-glassport.txt` のように並びの番号を付け、先頭に見出しの行を入れる。
 */
abstract class CopyLicenses : DefaultTask() {
    /** 見出し（[sources] と同じ並び） */
    @get:Input abstract val titles: ListProperty<String>
    /** 元のファイル。この並びで出す */
    @get:InputFiles abstract val sources: ListProperty<RegularFile>
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun run() {
        val out = outputDir.get().asFile.resolve("licenses")
        out.deleteRecursively()
        out.mkdirs()
        val t = titles.get()
        val s = sources.get()
        check(t.size == s.size) { "titles と sources の数が違います" }
        t.zip(s).forEachIndexed { i, (title, file) ->
            val slug = title.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
            val text = file.asFile.readText().trim()
            out.resolve("%02d-%s.txt".format(i + 1, slug)).writeText("■ $title\n\n$text\n")
        }
    }
}

val copyLicenses = tasks.register<CopyLicenses>("copyLicenses") {
    val list = listOf(
        "GlassPort (MIT License)" to "LICENSE",
        "TakeMotions Media Bridge (MIT License)" to "third_party/media-bridge/LICENSE",
        "Archivo Black (SIL Open Font License 1.1)" to "THIRD_PARTY_LICENSE-archivo-black.txt",
        "Libraries included in GlassPort" to "third_party/licenses/libraries.txt",
        "NanoHTTPD (BSD 3-Clause License)" to "third_party/licenses/NanoHTTPD-LICENSE.txt",
        "Apache License 2.0" to "third_party/licenses/Apache-2.0.txt",
    )
    titles.set(list.map { it.first })
    sources.set(list.map { rootProject.layout.projectDirectory.file(it.second) })
    outputDir.set(layout.buildDirectory.dir("generated/licenses"))
}

androidComponents {
    onVariants(selector().withBuildType("debug")) { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(makeTestCatalog, MakeTestCatalog::outputDir)
    }
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(copyLicenses, CopyLicenses::outputDir)
    }
}
