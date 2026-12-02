# 构建与测试基线报告（阶段 0 审计）

> **历史快照（2026-11-28）**：本文记录当日审计结果，后续构建配置、测试数量与 lint 状态已变化。不要将其中的 88 用例、任务枚举失败或 lint 错误当作当前状态；当前发布检查以 `docs/RELEASE_CHECKLIST.md` 与最新 CI 结果为准。

- 仓库：D:/Edqiu/repo，分支 main，commit 5f18ab7，审计时工作区干净
- 审计时间：2026-11-28
- 环境：Windows 11 / Temurin JDK 21.0.12（D:/AndroidDev/jdk/jdk21）/ Android SDK platforms;android-35+android-37, build-tools 35.0.0 / Gradle wrapper 9.9.0（腾讯镜像，gradle-wrapper.properties） / AGP 9.5.1 / Kotlin 2.4.21
- 审计人：audit-build-test 子代理

## 1. 构建基线表

| # | 命令 | 执行与否 | 退出码 | 耗时 | 结果 | 关键输出/报错原文 |
|---|------|---------|--------|------|------|-------------------|
| 1 | `./gradlew projects` | 已执行 | 0 | 34s | 通过 | Root project 'Es Qp'，仅含 `:app` 单模块 |
| 2 | `./gradlew tasks` | 已执行 | 1 | 27s | **失败（代码/配置问题）** | 见 1.1 |
| 3 | `./gradlew test` | 已执行 | 0 | 39s（全部 UP-TO-DATE，另执行 `:app:testDebugUnitTest --rerun` 强制重跑 36s 通过） | 通过 | 88 个用例全部通过，0 失败 0 跳过 |
| 4 | `./gradlew lint` | 已执行 | 1 | 4m5s | **失败（lint 报 7 个 error，abortOnError 默认为 true）** | `Lint found 7 errors, 173 warnings and 4 hints` |
| 5 | `./gradlew assembleDebug` | 已执行 | 0 | 3m18s | 通过 | `app-debug.apk` 139,977,217 字节（133.5 MB） |
| 6 | `./gradlew assembleRelease` | 已执行 | 0 | 5m25s | 通过 | `app-release.apk` 117,906,776 字节（112.4 MB），keystore.properties 签名配置生效 |

### 1.1 `gradlew tasks` 失败原文（P1，代码/配置问题，非环境问题）

```
Execution failed for task ':tasks' (registered by plugin 'org.gradle.help-tasks').
> Could not create task ':app:generateDebugComposePreviewRunfiles'.
   > Compose Preview failed for ':app' (variant 'debug'): Android resources are excluded from
     unit tests ('testOptions.unitTests.isIncludeAndroidResources = false' in finalizeDsl).
     Compose Preview requires compiled Android resources to resolve layout XML and theme attributes.
```

- 性质判定：AGP 9.5.1 的 Compose Preview runfiles 任务创建失败。`isIncludeAndroidResources` 为 AGP 默认值（仓库内 grep 不到显式设置处）。该失败仅在**任务枚举**（`:tasks`）时触发；`:projects`、`test`、`assembleDebug/Release` 等直接指定任务的命令均不受影响、全部通过。
- 影响面：本地开发 `gradlew tasks` 报错；CI 若执行 `gradlew tasks` 类健康检查会失败。建议后续在 app/build.gradle.kts 的 `testOptions.unitTests` 中设置 `isIncludeAndroidResources = true` 验证是否消除（本次审计不修改任何文件，未验证）。

### 1.2 环境插曲（与代码无关，如实记录）

1. 审计开始时 GRADLE_USER_HOME（home_fresh9）的 `caches/journal-1/journal-1.lock` 被一个**已脱离 Gradle 守护进程注册表的孤儿 java 进程（PID 132，17:44 启动，同用户）**独占，导致前两次构建以 `java.io.FileNotFoundException: ...journal-1.lock (拒绝访问。)` 失败。`gradlew --stop` 无法识别该孤儿进程，按 Gradle 官方对卡死守护进程的标准处置 `taskkill /F /PID 132` 后清理锁文件，之后所有构建正常。
2. gradle 用户目录 init.d/proxy.init.gradle 会探测系统代理并启用 `http://127.0.0.1:7890`（每次构建输出 `[edqiu-gradle-proxy] 已启用动态识别的代理`）。构建过程中沙箱拦截了其调用的 `reg.exe`（注册表探测），脚本自动降级到端口探测，不影响构建结果。
3. 依赖解析全程走腾讯镜像 + 本机代理，无网络失败。

## 2. 单元测试基线

| 项目 | 数值 |
|------|------|
| 测试类（app/src/test，*.kt） | 17 个 |
| 测试用例总数 | 88 |
| 通过 | 88 |
| 失败 | 0 |
| 跳过 | 0 |
| 结果目录 | app/build/test-results/testDebugUnitTest/（17 个 XML，`--rerun` 强制重跑后统计一致） |

测试类清单：BatchTweetUrlExtractorTest、BackupLinkRestoreTest、EdqiuMigrationSqlTest、MetadataFetcherTest、DeletedLinkHistoryRestoreTest、DownloadRetryPolicyTest、XApiClientEndpointTest、UrlParserTest、TweetIdExtractorTest、VideoSourcePolicyTest 等 17 类（JVM 本地单测，testImplementation 含 sqlite-jdbc 3.41.2.2 与 org.json 20240303 真实现）。

- 仪器测试（androidTest）：存在 2 个文件（HistoryBackupRepositoryDeviceTest.kt、EdqiuMigrationTest.kt）。**未执行**——本次无真机/模拟器，如实标注。

## 3. Lint 基线

`./gradlew lint` 退出码 1：**7 errors / 173 warnings / 4 hints**（报告：app/build/reports/lint-results-debug.html + .sarif）。

### 3.1 7 个 Error 明细（最高严重度）

| 位置 | 规则 | 内容 |
|------|------|------|
| ui/screens/PlayerScreen.kt:667 | NonObservableLocale（androidx.compose.ui） | Composable 内以非可观察方式读取 Locale（`Locale.getDefault()`） |
| ui/screens/PlayerScreen.kt:926 | UnsafeOptInUsageError（×2 处引用） | media3 UnstableApi 未标 @OptIn（`AspectRatioFrameLayout.RESIZE_MODE_ZOOM`） |
| ui/screens/PlayerScreen.kt:926 | UnsafeOptInUsageError | 同上另一处符号 |
| ui/screens/PlayerScreen.kt:927 | UnsafeOptInUsageError | `setShutterBackgroundColor(...)` |
| viewmodel/PlayerViewModel.kt:113 | UnsafeOptInUsageError（×2 处引用） | `setPreloadConfiguration(ExoPlayer.PreloadConfiguration(...))` |

即：1 个 NonObservableLocale + 6 处 UnsafeOptInUsageError 符号引用（合计 7 条 error 记录）。

### 3.2 Warning 分布（按规则计数，前 10）

| 规则 | 数量 |
|------|------|
| UseKtx | 78 |
| ObsoleteSdkInt | 21 |
| GradleDependency | 13 |
| UnusedResources | 6 |
| NewerVersionAvailable | 5 |
| IconLauncherShape | 5 |
| UsableSpace | 2 |
| StaticFieldLeak | 2 |
| SdCardPath | 2 |
| LockedOrientationActivity | 2 |

其余少量：IconLocation(2)、DiscouragedApi(2)、SourceLockedOrientationActivity(1)、InflateParams(1)、EmptySuperCall(1)、CustomSplashScreen(1)、CustomPermissionTypo(1)、ConstantLocale(1)、CommitPrefEdits(1)、ChromeOsAbiSupport(1) 等。值得关注的非噪音项：**StaticFieldLeak(2)、SdCardPath(2)、SourceLockedOrientationActivity(1)**。

## 4. 真机性能基线

**未测。** 本次审计无真机/模拟器环境，冷启动时长、帧率、内存、下载吞吐等性能数据均为「未测」状态，不得引用任何历史数值作为本次基线。

## 5. 待验证项

1. `gradlew tasks` 失败的修复验证（isIncludeAndroidResources = true）。
2. lint 7 errors 的修复或豁免（baseline 机制）后 lint 门禁化。
3. 16KB 不合规的 ffmpeg zip 载荷 5 个 libwebp 系库在 16KB 页设备上的 ffmpeg 功能验证（详见 DEPENDENCY_REPORT.md §16KB 审计）。
4. androidTest 2 个仪器测试在真机上的执行。
