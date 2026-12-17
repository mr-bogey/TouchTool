import com.android.build.api.dsl.ApplicationBuildType
import com.android.build.api.dsl.ApplicationExtension
import com.android.build.gradle.tasks.PackageAndroidArtifact
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Properties

plugins {
    alias(libs.plugins.application)
    alias(libs.plugins.nav.safeargs)
}

val pattern: DateTimeFormatter? = DateTimeFormatter.ofPattern("yyMMdd_HHmm")
val buildTime: LocalDateTime = LocalDateTime.now()
val versionNameText: String = buildTime.format(pattern)
// Shizuku 用 versionCode 标识 UserService 版本：按「2020-01-01 起的天数 + 当天秒数」单调递增，
// 每次构建都换新版本，避免更新 APK 后仍复用旧服务（方案 2.7）
val versionCodeValue: Int = (ChronoUnit.DAYS.between(LocalDate.of(2020, 1, 1), buildTime.toLocalDate()) * 100000
        + buildTime.hour * 3600 + buildTime.minute * 60 + buildTime.second).toInt()

// release 签名：读仓库里 keystore/keystore.properties（STORE_FILE 相对该目录）。
// 文件缺失时 release 仍按未签名构建，不阻断打包。
val keystoreProperties = Properties()
val keystorePropertiesFile = rootProject.file("keystore/keystore.properties")
if (keystorePropertiesFile.exists()) {
    keystorePropertiesFile.inputStream().use { keystoreProperties.load(it) }
}
val releaseStoreFile = keystoreProperties.getProperty("STORE_FILE")
        ?.let { rootProject.file("keystore/$it") }
val hasReleaseSigning = releaseStoreFile != null && releaseStoreFile.exists()

// 可选：`-PappIdSuffix=.rel` 让 release 与设备上已装的上游包并存（包名与桌面名都加后缀）。
// 不传时保持原包名，便于日后直接替换旧包。
val appIdSuffix: String = (findProperty("appIdSuffix") as String?)?.trim().orEmpty()
// 独立压测包使用本机调试签名，禁止覆盖用户的正式应用。
val r0Benchmark = providers.gradleProperty("r0Benchmark").orNull == "true"
val appLabelSuffix: String = appIdSuffix.removePrefix(".")
        .replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }

// 系统选择器可能截断长标题，把桌面名对应的版本标识放在操作前面。
fun ApplicationBuildType.setAppLabels(suffix: String) {
    val variant = suffix.ifEmpty { "正式版" }
    resValue("string", "app_name", "点击助手$suffix")
    resValue("string", "main_activity_filter_name", "$variant · 导入任务")
    resValue("string", "instant_activity_filter_name", "$variant · 执行或触发任务")
}

configure<ApplicationExtension> {
    if (r0Benchmark) testBuildType = "release"
    namespace = "top.bogey.touch_tool"
    compileSdk = common.versions.targetSdk.get().toInt()
    ndkVersion = common.versions.ndkVersion.get()
    buildToolsVersion = common.versions.buildToolsVersion.get()

    defaultConfig {
        applicationId = "top.bogey.touch_tool"
        minSdk = common.versions.minSdk.get().toInt()
        targetSdk = common.versions.targetSdk.get().toInt()
        // 隔离压测包需反复交错安装各基线和候选版本，固定编号避免被系统判作降级。
        versionCode = if (r0Benchmark) 254300000 else versionCodeValue
        versionName = versionNameText
        // 真机契约测试（G13）：connectedDebugAndroidTest 用的 runner
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        @Suppress("UnstableApiUsage")
        externalNativeBuild {
            cmake {
                cppFlags += listOf("-std=c++20", "-Wno-format")
                arguments += listOf("-DANDROID_STL=c++_shared")
            }
        }

        ndk {
            abiFilters.add("arm64-v8a")
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = keystoreProperties.getProperty("STORE_PASSWORD")
                keyAlias = keystoreProperties.getProperty("KEY_ALIAS")
                keyPassword = keystoreProperties.getProperty("KEY_PASSWORD")
            }
        }
    }

    buildTypes {

        debug {
            isMinifyEnabled = false
            applicationIdSuffix = ".debug"
            setAppLabels("Debug")
        }

        release {
            isMinifyEnabled = false
            // -PappIdSuffix=.rel 时以「点击助手Rel」并存安装；默认仍是「点击助手」
            if (r0Benchmark) {
                applicationIdSuffix = ".r0"
            } else if (appIdSuffix.isNotEmpty()) {
                applicationIdSuffix = appIdSuffix
            }
            setAppLabels(if (r0Benchmark) "R0" else appLabelSuffix)
            // 有 keystore.properties 时用仓库里的 release 密钥签名，产物可直接安装
            if (hasReleaseSigning) signingConfig = signingConfigs.getByName("release")
            if (r0Benchmark) signingConfig = signingConfigs.getByName("debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = common.versions.cmakeVersion.get()
        }
    }

    buildFeatures {
        viewBinding = true
        aidl = true
        resValues = true
    }

    // JVM 单测里 android.jar 是桩，Android 类的方法调用默认直接抛「not mocked」。
    // SettingGuardTest 反射初始化 SettingKeys 时静态字段会 new Point(0, 0)（默认值），
    // 打开后桩方法返回默认值（构造器空转），声明表才能在 JVM 里反射读取
    testOptions {
        unitTests {
            isReturnDefaultValues = true
        }
    }
}

tasks.withType<PackageAndroidArtifact>().configureEach {
    if (name.contains("release", true)) {
        doLast {
            val dir = outputDirectory.get().asFile
            val apk = dir.listFiles()?.firstOrNull { it.extension == "apk" } ?: return@doLast

            // 并存包在文件名里带上后缀，避免与默认包名的产物互相覆盖
            val target = File(dir, "点击助手${appLabelSuffix}_${versionNameText}.APK")
            apk.copyTo(target, true)
        }
    }
}

dependencies {

    implementation(libs.appcompat)
    implementation(libs.asynclayoutinflater)
    implementation(libs.material)

    implementation(libs.nav.fragment)
    implementation(libs.nav.ui)

    implementation(libs.flexbox)

    implementation(libs.mmkv)
    implementation(libs.gson)
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)

    implementation(libs.exp4j)
    implementation(libs.zxinglite)
    implementation(libs.tinypinyin)
    implementation(libs.hiddenapibypass)
    // 编译期隐藏 API 桩（不打包）：android.app.TaskStackListener，运行时由系统提供
    compileOnly(files("libs/task-stack-stub.jar"))

    implementation(libs.litert)

    implementation(libs.okhttp)
    implementation(libs.zip4j)
    implementation(libs.mlkit.barcode)

    // Rhino 脚本引擎（C2）：AGP 9.4 的文件型 runtimeOnly 依赖不会进 dex，全量 jar 走 implementation
    // （约 1.4MB，满足「APK 增量 ≤1.5MB」）
    implementation(files("libs/rhino-1.7.15.jar"))

    testImplementation(libs.junit)
    // 脚本沙箱的 JVM 单测直接引用 rhino（compileOnly 不进 test 编译类路径，这里显式补）
    testImplementation(files("libs/rhino-1.7.15.jar"))

    // 真机测试依赖（G13）：只进 androidTest 源集，不影响 APK 运行时
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}

abstract class BuildTouchRust : Exec() {
    @get:OutputDirectory
    abstract val jniFolder: DirectoryProperty
}

// Rust 使用同一 NDK 独立构建。关闭后不需要 Rust 工具链，保留原 Java 和 C++。
val cargoHome = System.getenv("CARGO_HOME") ?: System.getProperty("user.home") + "/.cargo"
val cargoName = if (System.getProperty("os.name").startsWith("Windows")) "cargo.exe" else "cargo"
val localCargo = file("$cargoHome/bin/$cargoName")
val haveCargo = localCargo.isFile || System.getenv("PATH").orEmpty().split(File.pathSeparator)
        .any { File(it, cargoName).isFile }
if (providers.gradleProperty("rustCore").orNull?.toBooleanStrict() ?: haveCargo) {
    val rust = rootProject.file("rust")
    val os = System.getProperty("os.name").lowercase()
    val windows = os.startsWith("windows")
    val host = when {
        windows -> "windows-x86_64"
        os.contains("mac") -> "darwin-x86_64"
        else -> "linux-x86_64"
    }
    val suffix = if (windows) ".exe" else ""
    val sdk = androidComponents.sdkComponents.sdkDirectory
    val ndk = common.versions.ndkVersion.get()
    val api = common.versions.minSdk.get()
    val target = "aarch64-linux-android"
    androidComponents.onVariants { androidVariant ->
        val variant = androidVariant.name
        val cap = variant.replaceFirstChar { it.uppercase() }

        val artifacts = layout.buildDirectory.dir("rust/target")
        val symbols = layout.buildDirectory.file("outputs/rust-symbols/$variant/arm64-v8a/libtouch_core.so")
        val flags = "-Clink-arg=--target=aarch64-linux-android$api -Clink-arg=-Wl,-z,max-page-size=16384 -Clink-arg=-Wl,--build-id=sha1"
        val buildRust = tasks.register<BuildTouchRust>("build${cap}Rust") {
            group = "build"
            inputs.files(fileTree(rust) {
                include("**/*.rs", "**/Cargo.toml", "Cargo.lock", "rust-toolchain.toml", ".cargo/*.toml")
                exclude("target/**")
            }).withPathSensitivity(PathSensitivity.RELATIVE)
            inputs.property("ndk", ndk)
            inputs.property("flags", flags)
            inputs.property("bench", r0Benchmark)

            outputs.file(symbols)
            val clang = sdk.get().file("ndk/$ndk/toolchains/llvm/prebuilt/$host/bin/clang$suffix").asFile
            val dest = jniFolder.file("arm64-v8a/libtouch_core.so")
            val unstripped = symbols.get().asFile
            val compiled = artifacts.get().file("$target/$variant/libtouch_core.so").asFile
            workingDir(rust)
            executable = if (localCargo.isFile) localCargo.absolutePath else "cargo"
            args("build", "--locked", "-j2", "-p", "touch-core", "--target", target)
            if (r0Benchmark) args("--features", "bench")
            if (variant == "release") args("--release")
            environment("CARGO_TARGET_DIR", artifacts.get().asFile.absolutePath)
            environment("CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER", clang.absolutePath)
            environment("CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS", flags)
            doFirst {
                check(clang.isFile) { "Rust Android 链接器缺失 $clang，请安装指定版本的 NDK。" }
            }
            doLast {
                compiled.copyTo(unstripped, overwrite = true)
                compiled.copyTo(dest.get().asFile, overwrite = true)
            }
        }
        androidVariant.sources.jniLibs?.addGeneratedSourceDirectory(buildRust, BuildTouchRust::jniFolder)
    }
}
