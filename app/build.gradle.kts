import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

// 2026-10 WebDAV 统一通道：百度/阿里/123 OAuth 厂商资质构建项（BAIDU_CLIENT_ID 等）已随
// 直连适配器整体移除——配置缺失必然同步失败，全量网盘改走 WebDAV 协议，无需任何厂商资质。

// ---- 1.4.0 起：release 签名（keystore.properties 本地私有，已被 .gitignore 忽略） ----
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val releaseStoreFile = keystoreProps.getProperty("storeFile")?.let {
    val f = File(it)
    if (f.isAbsolute) f else project.file(it)
}
val releaseStorePassword = keystoreProps.getProperty("storePassword")
val releaseKeyAlias = keystoreProps.getProperty("keyAlias")
val releaseKeyPassword = keystoreProps.getProperty("keyPassword")

// CI/debug test signing is intentionally separate from the production release certificate.
// CI writes ci-test-signing.properties from encrypted TEST-only repository secrets; this file is
// ignored and never shared with release signing. Local builds without it use Android's debug key.
val ciTestKeystoreProps = Properties().apply {
    val f = rootProject.file("ci-test-signing.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val ciTestStoreFile = ciTestKeystoreProps.getProperty("storeFile")?.let {
    val f = File(it)
    if (f.isAbsolute) f else rootProject.file(it)
}
val ciTestStorePassword = ciTestKeystoreProps.getProperty("storePassword")
val ciTestKeyAlias = ciTestKeystoreProps.getProperty("keyAlias")
val ciTestKeyPassword = ciTestKeystoreProps.getProperty("keyPassword")
val hasCiTestSigning = ciTestStoreFile != null && ciTestStorePassword != null &&
    ciTestKeyAlias != null && ciTestKeyPassword != null

// Firebase client identifiers are public configuration; FCM sender credentials stay server-side.
fun firebaseBuildValue(name: String): String =
    providers.gradleProperty(name).orNull?.takeIf { it.isNotBlank() }
        ?: System.getenv(name)?.takeIf { it.isNotBlank() }
        ?: ""

fun firebaseBuildLiteral(name: String): String {
    val value = firebaseBuildValue(name)
    require(value.all { it.isLetterOrDigit() || it in "_:-." }) { "$name has invalid characters" }
    return "\"$value\""
}

android {
    namespace = "com.ed.edqiu"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.ed.Edqiu"
        buildConfigField("String", "FIREBASE_API_KEY", firebaseBuildLiteral("FIREBASE_API_KEY"))
        buildConfigField("String", "FIREBASE_APP_ID", firebaseBuildLiteral("FIREBASE_APP_ID"))
        buildConfigField("String", "FIREBASE_PROJECT_ID", firebaseBuildLiteral("FIREBASE_PROJECT_ID"))
        buildConfigField("String", "FIREBASE_SENDER_ID", firebaseBuildLiteral("FIREBASE_SENDER_ID"))
        // 2026-11-07 定案：仅支持 Android 13+（API 33）——隐私模糊/现代存储路径全量可用，
        // API<31 的 PrivacyGateBox 蒙层兜底成为死分支（保留不删，注释已标注）
        minSdk = 33
        // 2026-09-28 深度适配 Android 17（API 37）：targetSdk 与 compileSdk 对齐。
        // 15~17 强制行为变更已逐项核查满足：
        // - edge-to-edge 强制（API 35+）：XML 透明系统栏 + enableEdgeToEdge + setDecorFitsSystemWindows(false)，无 opt-out 属性；
        // - 预测性返回（API 36+ 默认启用）：manifest 标志 + 双导航 progress 消费 + 无进度兜底动画；
        // - FGS dataSync 超时（API 35+）：备份前台服务由 WorkManager Result.retry 兜底重启；
        // - 16KB 内存页：打包载荷内的 5 个 libwebp 系库由 build task 重链修复；assemble
        //   后扫描 APK 含嵌套 zip 的全部 ELF，任一 p_align < 0x4000 即构建失败。
        targetSdk = 37
        // 2026-11-12 E-0.1.0：版本体系重置（1.x → E-0.x 新纪元）。versionCode 自 100 起，
        // 后续 E-0.1.1 → 101、E-0.1.2 → 102（每小版本 +1）。
        // 支持范围定案仅 Android 13+（minSdk 33，见 defaultConfig 顶部注释）
        // 2026-11-20 E-0.1.1：下载进度回弹根治 + 下载前视频源选型 + 隐私长按状态机修复 + 构建链升级
        // 2026-11-21 E-0.1.2：下载链路全量审计修复（1 P0 + 7 P1 + 10 P2 + P3 清扫）——
        // 升级器坏文件删原片根治 / 取消链语义修复 / yt-dlp 标题碰撞+多视频治理 / 失败双烧 / DB v17
        // 2026-11-29 E-0.1.3：任务书全面升级落地（阶段 0-8）——DB v18 媒体域（收藏/合集/标签/
        // 查重/回收站）、统一下载编排 + 诊断中心、播放器（队列/进度持久化/PiP/手势）、
        // AES-256-GCM 加密备份、R8 首开（体积 -48%）、云控 minVersionCode 强制更新 + bearer 加密
        // 2026-11-29 E-0.1.4：云控策略面板 cloud_config.json（forceUpdate 开关/门槛/文案 + flags）
        // + 云控触达修复（gh-proxy 镜像回退，无代理用户可达）+ 强更文案动态化
        // 2026-12-04 E-0.5.2：FCM 作者云控失效通知（负载只含 revision，实际配置仍经 GitHub 校验拉取）。
        // FCM Firebase client IDs 由 Release workflow 的仓库 Variables 注入；缺配置时本地构建回退轮询。
        versionCode = 107
        versionName = "E-0.5.2"

        // 2026-09-15：只保留 arm64-v8a（Android 16/17 手机端均为 arm64），APK 从 225.9MB 降至约 80MB；
        // ffmpeg/yt-dlp 功能完整保留，x86 系模拟器不再支持
        // 2026-10-03：模拟器调试逃生口——`gradlew assembleDebug -PemulatorAbi=x86_64`
        // 追加 x86_64（依赖 AAR 内含该 ABI 的 ffmpeg .so，仅供 x86 模拟器跑 UI 验证；
        // 不传该属性时行为与旧配置完全一致，仍 arm64 单架构）
        ndk {
            abiFilters += listOf("arm64-v8a")
            (project.findProperty("emulatorAbi") as? String)?.takeIf { it.isNotBlank() }?.let {
                abiFilters += it
            }
        }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("release") {
            if (releaseStoreFile != null && releaseStorePassword != null &&
                releaseKeyAlias != null && releaseKeyPassword != null
            ) {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
        create("ciTest") {
            if (hasCiTestSigning) {
                storeFile = ciTestStoreFile
                storePassword = ciTestStorePassword
                keyAlias = ciTestKeyAlias
                keyPassword = ciTestKeyPassword
            }
        }
    }

    buildTypes {
        release {
            // 2026-11-29 阶段 8：release 开启 R8 全量收缩 + 资源收缩（此前 minify=false，
            // 5 DEX 62.9MB 是 APK 119.88MB 的大头）。keep 规则统一在 proguard-rules.pro
            // 维护（宁多勿缺：序列化/Room/Worker/JNI 载荷/DI 反射面全部显式 keep）。
            // - 产物：app/build/outputs/apk/release/app-release.apk（体积显著下降）
            // - mapping.txt 留档：app/build/outputs/mapping/release/mapping.txt——
            //   发版必须随 apk_backups 归档保存，否则线上混淆 crash 无法还原堆栈。
            // - 真机冒烟是唯一充分验证（JVM 单测不跑 release 变体），见 docs/RELEASE_CHECKLIST.md。
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("release")
        }
        // Debug/unit and instrumented tests use a dedicated CI/test certificate when configured;
        // it must never be reused for the production Release signing config above.
        debug {
            signingConfig = signingConfigs.getByName(if (hasCiTestSigning) "ciTest" else "debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // 2026-11-28 修复 `gradlew tasks` 失败（generate*ComposePreviewRunfiles 创建失败）：
    // 根因有两层。① AGP 9.0 起默认 android.onlyEnableUnitTestForTheTestedBuildType=true，
    //   release variant 没有 unit test component；AGP 9.5 起为每个启用 Compose 的 variant
    //   注册 generate<Variant>ComposePreviewRunfiles 任务，创建时查找单测组件，release 缺失
    //   即抛 "Unit tests are disabled for this variant"（同款问题见 resource-pruner-plugin
    //   issue #57）。② debug variant 有单测组件，但 runfiles 任务还要求资源打包
    //   （unitTests.isIncludeAndroidResources 默认 false，见 TEST_BASELINE.md §1.1）。
    // 修复：androidComponents.beforeVariants 对 release 显式恢复单测组件（HasUnitTestBuilder
    //   API，实验属性 onlyEnableUnitTestForTheTestedBuildType 设 false 实测不生效）；
    //   开启资源打包。副作用仅是 release 侧多注册一套 testReleaseUnitTest 任务（默认不执行）
    //   与 JVM 单测多做一次资源处理（当前 JVM 测试用例数以 test 报告为准）。
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        jniLibs {
            useLegacyPackaging = true
        }
    }

    // 2026-11-28 阶段4 迁移测试：Room schema json（17.json/18.json 基线）作为 androidTest
    // assets，供 MigrationTestHelper 运行时读取（createDatabase / runMigrationsAndValidate）。
    // 与 EdqiuDatabase 既有 androidTest 手写 SQL 模式并存；AppDatabase 17→18 起走快照校验。
    sourceSets {
        getByName("androidTest") {
            assets.srcDirs(files("$projectDir/schemas"))
        }
    }
}

// 2026-11-28：恢复 release variant 的 unit test component（见上方 testOptions 注释）。
// AGP 9.5 的 generateReleaseComposePreviewRunfiles 创建时要求单测组件存在，缺了会让
// `gradlew tasks` 直接失败；AGP 9.0 起的 onlyEnableUnitTestForTheTestedBuildType 默认
// 把 release 单测组件剥掉了，这里显式恢复（testReleaseUnitTest 仅注册、默认不执行）。
androidComponents {
    beforeVariants { variantBuilder ->
        if (variantBuilder.buildType == "release") {
            (variantBuilder as? com.android.build.api.variant.HasUnitTestBuilder)
                ?.let { it.enableUnitTest = true }
        }
    }
}

// ---- 2026-11-28 16KB 内存页兼容（P0）：构建期载荷后处理 + ELF 对齐扫描门禁 ----
// 背景：youtubedl-android 0.18.1 的 ffmpeg zip 载荷（libffmpeg.zip.so）内 5 个 libwebp 系
// 库仍为 4KB 页对齐（上游 issue yausername/youtubedl-android#365，libavcodec 的 DT_NEEDED
// 直接依赖 libwebpmux/libwebp，不可删除只能替换）。tools/fix_ffmpeg_webp16k.py 在
// mergeXxxNativeLibs 之后、stripXxxDebugSymbols 之前，把中间产物里载荷内 5 个库替换为
// tools/webp16k/arm64-v8a/ 下 16KB 对齐的同 SONAME 重链库（导出符号面 100% 对等）。
// tools/scan_elf_alignment.py 在 assemble 之后扫描 APK 内全部 ELF（含嵌套 zip 递归），
// 任一 p_align < 0x4000 即 fail build，防止回归。
// 注意：task 挂点与 AGP 9.5.1 中间产物路径按 5f18ab7 实测目录
// （merged_native_libs/<variant>/merge<V>NativeLibs/out）接线，主控统一验证。
val ffmpegWebp16kFixScript = rootProject.file("tools/fix_ffmpeg_webp16k.py")
val elfScanScript = rootProject.file("tools/scan_elf_alignment.py")

fun createWebp16kFixTask(variant: String): TaskProvider<Exec> =
    tasks.register<Exec>("fixFfmpegWebp16k${variant.replaceFirstChar { it.uppercase() }}") {
        group = "16kb-compat"
        description = "Replace 4KB-aligned libwebp* libs inside libffmpeg.zip.so ($variant)"
        // mergeXxxNativeLibs 产出 merged_native_libs/<variant>/merge<V>NativeLibs/out
        // ⚠ variant 子目录与 APK 目录为全小写（AGP 约定，2026-11-29 CI 实证：
        //   大写路径在 Windows 大小写不敏感被掩盖，Ubuntu 上 fix 静默 no-op + scan 找不到文件）
        dependsOn("merge${variant.replaceFirstChar { it.uppercase() }}NativeLibs")
        val variantLower = variant.lowercase()
        commandLine(
            "python",
            ffmpegWebp16kFixScript.absolutePath,
            layout.buildDirectory
                .dir("intermediates/merged_native_libs/$variantLower/merge${variant.replaceFirstChar { it.uppercase() }}NativeLibs/out")
                .get()
                .asFile.absolutePath
        )
        outputs.upToDateWhen { false }
    }

fun createElfScanTask(variant: String): TaskProvider<Exec> =
    tasks.register<Exec>("scanElfAlignment${variant.replaceFirstChar { it.uppercase() }}") {
        group = "16kb-compat"
        description = "Verify all ELF p_align >= 16KB inside $variant APK (nested zips included)"
        dependsOn("assemble${variant.replaceFirstChar { it.uppercase() }}")
        val variantLower = variant.lowercase()
        commandLine(
            "python",
            elfScanScript.absolutePath,
            layout.buildDirectory
                .file("outputs/apk/$variantLower/app-$variantLower.apk")
                .get()
                .asFile.absolutePath
        )
        outputs.upToDateWhen { false }
    }

listOf("debug", "release").forEach { variant ->
    val cap = variant.replaceFirstChar { it.uppercase() }
    val fixTask = createWebp16kFixTask(cap)
    val scanTask = createElfScanTask(cap)
    // fix 必须跑在 strip（strip 的输入即 fix 修改的 merged 产物）之前
    tasks.matching { it.name == "strip${cap}DebugSymbols" }.configureEach {
        dependsOn(fixTask)
    }
    // scan 在 assemble 完成后作为 finalizer 执行（不合规直接 fail build）
    tasks.matching { it.name == "assemble$cap" }.configureEach {
        finalizedBy(scanTask)
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    // ---- 2026-09-16 液态玻璃改造：全链升级（AGP 9.3.2 内置 Kotlin 2.4.10 + Compose BOM 2026.09.00）----
    // BOM 2025 起移除了 material-icons-*（icons 库停更），必须显式版本
    val composeBom = platform("androidx.compose:compose-bom:2026.09.00")
    implementation("io.github.junkfood02.youtubedl-android:library:0.18.1")
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:0.18.1")
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("androidx.media3:media3-common:1.5.1")
    implementation(composeBom)
    androidTestImplementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    debugImplementation("androidx.compose.ui:ui-tooling")

    // ---- 液态玻璃：Kyant0/AndroidLiquidGlass (Backdrop) 2.0.1，lens 折射需 Android 13+ ----
    implementation("io.github.kyant0:backdrop:2.0.1")

    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("androidx.navigation:navigation-compose:2.10.2")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.documentfile:documentfile:1.0.1")

    // Room 2.8.5：适配 KSP2（KSP 插件 2.3.12 与 Kotlin 2.4 语言级别组合）
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")

    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("androidx.work:work-runtime-ktx:2.12.0")

    // FCM carries only a cloud-config invalidation hint; the app re-fetches and validates GitHub config.
    implementation(platform("com.google.firebase:firebase-bom:35.2.0"))
    implementation("com.google.firebase:firebase-messaging")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")

    implementation("io.coil-kt:coil-compose:2.7.0")
    // 视频帧解码：AsyncImage 直接加载本地视频文件时显示首帧缩略图（同步情况页预览用）
    implementation("io.coil-kt:coil-video:2.7.0")

    // ---- 网盘直连备份（T01）：百度/阿里 HTTP 与凭证加密 ----
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.xerial:sqlite-jdbc:3.41.2.2")
    // 2026-11-21：org.json 真实现——android.jar 的 org.json 是 throw-stub，
    // JVM 单测解析 JSON（YtdlpEngineUpdater.parseRelease 等）必须用真库
    testImplementation("org.json:json:20240303")

    androidTestImplementation("androidx.test:core-ktx:1.6.1")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    androidTestImplementation("androidx.sqlite:sqlite-framework:2.4.0")
    // 2026-11-28 阶段4：AppDatabase v17→v18 迁移测试（MigrationTestHelper，快照校验防线 R-5）
    androidTestImplementation("androidx.room:room-testing:2.8.5")
    // Keep MigrationTestHelper's generated SchemaBundle serializers on the same runtime version
    // as app models; otherwise 1.7.x can shadow Room's 1.9+ runtime and throw AbstractMethodError.
    androidTestImplementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
}
