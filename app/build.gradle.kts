import javax.inject.Inject

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

/** Play へ送る時の鍵。リポジトリには入れない。ない PC では、署名なしで作る。 */
val uploadKeys = File(System.getProperty("user.home"), "keys/kledotron")
val uploadPassword = providers.fileContents(layout.projectDirectory.file(uploadKeys.resolve("password.txt").path)).asText

android {
    namespace = "io.github.cssho.kledotron"
    compileSdk = 37
    ndkVersion = libs.versions.ndk.get()

    defaultConfig {
        applicationId = "io.github.cssho.kledotron"
        minSdk = 31
        targetSdk = 37
        versionCode = 4
        versionName = "0.1.3"
        buildConfigField("String", "SONGS_URL", "\"https://kledotron.cssho.dev/songs/\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += "arm64-v8a" }
    }
    // Play から入れた版と、同じ端末に並べて置けるようにする。
    buildTypes.getByName("debug") {
        applicationIdSuffix = ".dev"
        // 曲の配信を、PC のサーバーで試す時に使う(-PsongsUrl=http://127.0.0.1:8978/)。
        providers.gradleProperty("songsUrl").orNull?.let { buildConfigField("String", "SONGS_URL", "\"$it\"") }
    }
    // 使っていないコードを除き、名前を短くする。Play の基準(2027 年 2 月から)を満たすため。
    buildTypes.getByName("release") { optimization { enable = true } }
    if (uploadPassword.isPresent) {
        val upload = signingConfigs.create("upload") {
            storeFile = uploadKeys.resolve("upload.p12")
            storePassword = uploadPassword.get().trim()
            keyAlias = "upload"
            keyPassword = storePassword
        }
        buildTypes.getByName("release") { signingConfig = upload }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    // 端末の設定で、このアプリだけ言語を変えられるようにする(Android 13 以降)。
    androidResources { generateLocaleConfig = true }
    // アプリの中で言語を替えられるように、端末の言語以外の文言も配る。
    bundle { language { enableSplit = false } }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.mediarouter)
    implementation(libs.play.services.cast)
    constraints {
        implementation(libs.androidx.fragment) { because("Cast のライブラリが、古い 1.1.0 を使おうとするため") }
    }
    testImplementation(libs.junit)
    // 単体テストでは Android の org.json が空の実装なので、本物を使う。
    testImplementation(libs.json)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.junit)
}

/** cargo-ndk で Rust の音声エンジンをビルドする。 */
@CacheableTask
abstract class CargoNdkBuild @Inject constructor(private val execOps: ExecOperations) : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:Internal
    abstract val workspace: DirectoryProperty

    @get:Internal
    abstract val ndkDirectory: DirectoryProperty

    @get:Input
    abstract val ndkVersion: Property<String>

    @get:Input
    abstract val minSdk: Property<Int>

    @get:Internal
    abstract val cargoBin: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun build() {
        val exe = if (System.getProperty("os.name").startsWith("Windows")) ".exe" else ""
        val searchPath = System.getenv("PATH").split(File.pathSeparator).map(::File) + cargoBin.get().asFile
        val cargo = searchPath.map { it.resolve("cargo$exe") }.firstOrNull { it.isFile }
            ?: throw GradleException("cargo が見つかりません。https://rustup.rs から Rust を入れてください。")
        if (searchPath.none { it.resolve("cargo-ndk$exe").isFile }) {
            throw GradleException("cargo-ndk が見つかりません。`cargo install cargo-ndk` を実行してください。")
        }
        execOps.exec {
            workingDir = workspace.get().asFile
            environment("ANDROID_NDK_HOME", ndkDirectory.get().asFile.path)
            environment("PATH", searchPath.joinToString(File.pathSeparator))
            // 作った PC のフォルダ名を、配るアプリに残さない。区切りは、空白を含む名前でも切れない文字。
            val home = File(System.getProperty("user.home")).path
            environment(
                "CARGO_ENCODED_RUSTFLAGS",
                listOf(home to "home", workspace.get().asFile.path to "rust")
                    .joinToString("\u001f") { (path, name) -> "--remap-path-prefix=$path=/$name" },
            )
            // デバッグ版のアプリでも、音声が間に合うように Rust は常に最適化する。
            commandLine(
                cargo.path, "ndk",
                "-t", "arm64-v8a",
                "--platform", minSdk.get().toString(),
                "-o", outputDirectory.get().asFile.path,
                "build", "--release", "--locked", "-p", "engine-android",
            )
        }
    }
}

val cargoNdkBuild = tasks.register<CargoNdkBuild>("cargoNdkBuild") {
    val rust = rootProject.layout.projectDirectory.dir("rust")
    workspace = rust
    sources.from(rust.asFileTree.matching { exclude("target/**") })
    ndkVersion = libs.versions.ndk
    ndkDirectory = androidComponents.sdkComponents.ndkDirectory
    minSdk = 31
    cargoBin = File(System.getProperty("user.home"), ".cargo/bin")
}

androidComponents {
    onVariants { variant ->
        variant.sources.jniLibs?.addGeneratedSourceDirectory(cargoNdkBuild, CargoNdkBuild::outputDirectory)
    }
}
