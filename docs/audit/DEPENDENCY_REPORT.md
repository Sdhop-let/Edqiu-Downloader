# 依赖与 APK 产物审计报告（阶段 0 审计）

- 仓库：D:/Edqiu/repo，分支 main，commit 5f18ab7
- 审计时间：2026-11-28
- 数据来源：`./gradlew :app:dependencies --configuration releaseRuntimeClasspath`（debug 配置已比对，差异仅 debugImplementation 的 ui-tooling）、APK 实际解包、Gradle 缓存 AAR 解包

## 1. 直接依赖清单（releaseRuntimeClasspath 顶层）

| 坐标 | 版本 | 说明/来源 |
|------|------|-----------|
| org.jetbrains.kotlin:kotlin-stdlib | 2.4.21 | Kotlin 标准库 |
| io.github.junkfood02.youtubedl-android:library | 0.18.1 | yt-dlp 引擎宿主（内嵌 Chaquopy 风格 Python 3.12 运行时） |
| io.github.junkfood02.youtubedl-android:ffmpeg | 0.18.1 | ffmpeg 静态工具（内嵌 112 个真实 ELF 的 zip 载荷） |
| androidx.media3:media3-exoplayer / media3-ui / media3-common | 1.5.1 | 视频播放 |
| androidx.compose:compose-bom | 2026.09.00 | Compose BOM（解析为 ui/ui-graphics/ui-tooling-preview 1.12.1、material3 1.4.0） |
| androidx.compose.material:material-icons-extended | 1.7.8 | 图标（BOM 起移除，显式版本） |
| io.github.kyant0:backdrop | 2.0.1 | 液态玻璃 Backdrop |
| androidx.activity:activity-compose | 1.13.0 | |
| androidx.lifecycle:lifecycle-viewmodel-compose / runtime-ktx / runtime-compose | 2.11.0 | |
| androidx.navigation:navigation-compose | 2.10.2 | |
| androidx.core:core-ktx | 1.19.1 | |
| androidx.documentfile:documentfile | 1.0.1 | |
| androidx.room:room-runtime / room-ktx（ksp: room-compiler） | 2.8.5 | 数据库（KSP 2.3.12） |
| androidx.datastore:datastore-preferences | 1.1.1 | |
| androidx.work:work-runtime-ktx | 2.12.0 | |
| org.jetbrains.kotlinx:kotlinx-coroutines-android | 1.9.0 | |
| org.jetbrains.kotlinx:kotlinx-serialization-json | 1.7.1→1.7.3 | 冲突解析至 1.7.3 |
| io.coil-kt:coil-compose / coil-video | 2.7.0 | 图片/视频帧 |
| com.squareup.okhttp3:okhttp | 4.12.0 | 网络 |
| androidx.security:security-crypto | 1.1.0-alpha06 | 凭证加密（alpha 版，留意） |
| testImplementation: junit 4.13.2 / org.xerial:sqlite-jdbc 3.41.2.2 / org.json 20240303 | | JVM 单测 |
| androidTest: androidx.test core-ktx 1.6.1 / ext:junit 1.2.1 / runner 1.6.2 / sqlite-framework 2.4.0 | | 仪器测试 |

依赖树总节点约 125 个（releaseRuntimeClasspath）。仓库未启用 minify（isMinifyEnabled = false）。

## 2. 体积嫌疑分析

| 嫌疑源 | 贡献 | 证据 |
|--------|------|------|
| youtubedl-android:ffmpeg 0.18.1 | libffmpeg.zip.so 35.6 MB + libffmpeg.so 317 KB + libffprobe.so 234 KB（单 arm64） | AAR 内含 4 个 ABI 全量（arm64-v8a 35.6MB），项目 abiFilters 已裁到 arm64 |
| youtubedl-android:library 0.18.1（Python 运行时） | libpython.zip.so 14.3 MB + libqjs.so 916 KB + libpython.so 4 KB（单 arm64） | AAR 内含 4 个 ABI 全量 |
| DEX 总量 | classes.dex~classes5.dex 共 62.1 MB（29.8+12.0+11.8+8.5+0.8） | 无 minify；material-icons-extended 1.7.8、Compose 全家桶是典型膨胀源 |

结论：APK 体积由 youtubedl-android 双 AAR（约 50.1 MB，占 release APK 42%）+ 未混淆 DEX（62.1 MB）主导。若需瘦身，优先级为：开 R8（当前关闭）> 评估 material-icons-extended 裁剪 > 升级/替换上游 ffmpeg 载荷。

## 3. APK 产物分析

| 产物 | 大小（字节） | ABI |
|------|-------------|-----|
| app/build/outputs/apk/debug/app-debug.apk | 139,977,217（133.5 MB） | arm64-v8a（debug 无 `-PemulatorAbi=x86_64` 时与 release 一致） |
| app/build/outputs/apk/release/app-release.apk | 117,906,776（112.4 MB） | arm64-v8a（`lib/` 下仅此一目录） |

- DEX：5 个（classes.dex 29.8 MB / classes2 12.0 MB / classes3 11.8 MB / classes4 8.5 MB / classes5 0.8 MB），合计 62.1 MB
- 总条目 736 个；最大单条目 top5：libffmpeg.zip.so 35.6 MB、classes.dex 29.8 MB、libpython.zip.so 14.3 MB、classes2.dex 12.0 MB、classes3.dex 11.8 MB

### 顶层 .so 清单（7 个）

| .so | 大小 | p_align | 合规 | 来源依赖 |
|-----|------|---------|------|----------|
| lib/arm64-v8a/libffmpeg.zip.so | 35,624,931 | 非 ELF（ZIP 载荷，见 §4 嵌套审计） | 见 §4 | youtubedl-android:ffmpeg 0.18.1 |
| lib/arm64-v8a/libpython.zip.so | 14,305,904 | 非 ELF（ZIP 载荷，见 §4 嵌套审计） | 见 §4 | youtubedl-android:library 0.18.1 |
| lib/arm64-v8a/libqjs.so | 916,104 | 0x4000 | 合规 | youtubedl-android:library 0.18.1（QuickJS） |
| lib/arm64-v8a/libffmpeg.so | 317,120 | 0x4000 ×4 段 | 合规 | youtubedl-android:ffmpeg 0.18.1 |
| lib/arm64-v8a/libffprobe.so | 233,664 | 0x4000 ×4 段 | 合规 | youtubedl-android:ffmpeg 0.18.1 |
| lib/arm64-v8a/libandroidx.graphics.path.so | 10,096 | 0x4000 ×3 段 | 合规 | androidx.compose.ui:ui-graphics |
| lib/arm64-v8a/libdatastore_shared_counter.so | 7,112 | 0x4000 ×3 段 | 合规 | androidx.datastore:datastore-preferences |
| lib/arm64-v8a/libpython.so | 4,384 | 0x4000 ×4 段 | 合规 | youtubedl-android:library 0.18.1 |

注：libffmpeg.zip.so / libpython.zip.so 文件名带 .so 但实为 ZIP（magic PK\x03\x04），由运行时解压到 app 私有目录再使用，其内部 .so 才是真正的可加载 ELF。

## 4. 16KB 内存页对齐审计（P0 重点）

方法：Python 解析 ELF64 头（e_phoff/e_phentsize/e_phnum），遍历 PT_LOAD 段取 p_align，阈值 ≥16384（0x4000）。对 APK 顶层 .so 与两个 ZIP 载荷内全部嵌套 ELF 逐一检测。

### 4.1 结果总览

| 层级 | ELF 数 | 合规（≥16KB） | 不合规 | 结论 |
|------|--------|---------------|--------|------|
| APK 顶层 lib/arm64-v8a/ | 6（另 2 个为 ZIP） | 6 | 0 | 通过 |
| libffmpeg.zip.so 内部 | 112 | 107 | **5** | **不通过** |
| libpython.zip.so 内部 | 140 | 140 | 0 | 通过 |

### 4.2 不合规清单（5 个，全部位于 libffmpeg.zip.so 内，全部 p_align=0x1000/4KB）

| 嵌套路径 | 大小 | p_align |
|----------|------|---------|
| usr/lib/libwebp.so | 463,512 | 0x1000 ×4 段 |
| usr/lib/libwebpdecoder.so | 247,384 | 0x1000 ×4 段 |
| usr/lib/libsharpyuv.so | 20,448 | 0x1000 ×4 段 |
| usr/lib/libwebpdemux.so | 14,000 | 0x1000 ×3 段 |
| usr/lib/libwebpmux.so | 41,176 | 0x1000 ×3 段 |

- 与 app/build.gradle.kts 内 2026-09-28 注释一致：「youtubedl-android 0.18.1 的 ffmpeg zip 载荷内 libwebp* 等 5 个库仍是 4KB 对齐（libavcodec DT_NEEDED 直接依赖），16KB 页设备上 ffmpeg 功能不可用」。本次以 ELF 头实测再次确认。
- libpython.zip.so 内 140 个 ELF（含 lib-dynload 全部扩展、Cryptodome abi3 扩展、libcrypto/libssl 等）全部 0x4000 合规。

### 4.3 嵌套引擎载荷（仓库内）扫描

- `engine/` 目录仅含 ytdlp-manifest.json（yt-dlp 引擎 LKG 清单：version 2025.11.12，GitHub release 运行时下载，size 3,170,726 字节），**无 zip/apk/jar/so 二进制载荷**。
- 全仓库（排除 build 目录）find 扫描：无任何 .zip/.apk/.aar/.so 文件。
- 结论：仓库内不存在藏 .so 的嵌套载荷；16KB 风险仅来自 Maven 依赖 AAR 内的两个 zip 载荷（§4.2）。
- 运行时下载的 yt-dlp 引擎为 pyinstaller 生成的单文件可执行（非 ELF 加载库），本次未对其做 p_align 检测（不在 APK 内，列入待验证项）。

## 5. 待验证项

1. **16KB 页设备 ffmpeg 功能回归**：上游 youtubedl-android 出新版或重打包 ffmpeg 载荷后复测 §4.2 的 5 个库；验证 libwebp 是否为 libavcodec 必需 DT_NEEDED。
2. 开启 R8/minify 后 DEX 体积与功能回归（当前 isMinifyEnabled=false）。
3. kotlinx-serialization-json 1.7.1→1.7.3 的自动冲突升级是否经项目验证（建议显式对齐版本）。
4. security-crypto 1.1.0-alpha06 仍为 alpha，关注 stable 发布。
5. 运行时下载的 yt-dlp 引擎（zipexec）在 16KB 页设备上的可执行性。
6. lint 7 errors（见 TEST_BASELINE.md §3.1）。
