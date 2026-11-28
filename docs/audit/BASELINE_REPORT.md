# 阶段 0 基线审计报告 —— 仓库与构建配置

> 审计角色：audit-build-config（任务书《Edqiu Downloader 全面升级开发任务书》2026-11-28 版 §1.1）
> 审计日期：2026-11-28
> 审计对象：D:/Edqiu/repo，分支 `main`，Commit `5f18ab75f87fd443981d58cc17c2e515c32946ef`，工作区干净（`git status --porcelain` 无输出）
> 方法：只读审计（git 查询 + 文件通读 + 目录清点），未修改任何源代码/配置文件，未切换分支。

---

## 1. 审计范围与方法

- 范围：仓库结构、Git 状态、Gradle 构建链、SDK/依赖版本、AndroidManifest、R8/混淆、NDK/ABI、签名配置、engine/ 目录、x_api_manifest.json、docs/ 现状。
- 方法：`git branch/rev-parse/status/tag/log` 实测；逐行通读 `settings.gradle.kts`、根 `build.gradle.kts`、`app/build.gradle.kts`、`gradle.properties`、`gradle-wrapper.properties`、`app/proguard-rules.pro`、`app/src/main/AndroidManifest.xml`；目录清点（`du -sh`、`find`、`ls`）。
- 所有结论均标注出处文件与行号；未实际读到实现细节的一律标「未验证」。

## 2. 仓库结构图

```
D:/Edqiu/repo                    # 分支 main，Commit 5f18ab7
├── app/                         # 唯一 Android 模块（约 60MB，含 build 产物）；169 个 Kotlin 源文件（find 实测）
│   ├── build.gradle.kts         # 全部依赖与构建配置（无 version catalog）
│   ├── proguard-rules.pro       # 仅 3 行 keep 规则
│   ├── schemas/                 # Room 导出 schema：仅 EdqiuDatabase，2.json~12.json
│   └── src/{main,debug,test,androidTest}/
├── engine/                      # 仅 4KB：ytdlp-manifest.json 一个文件（LKG 清单，非二进制载荷）
├── tools/                       # 构建与审计脚本（build-and-manage.ps1、build_iter.sh、build_push.sh、manage-apk.ps1、ui_consistency_audit.py、ui_layout_analyze.py、README.md）
├── docs/                        # 约 3.6MB：ARCHITECTURE.md、CHANGELOG.md、PLAN-E-0.1.3.md、release-automation.md、WEBDAV-SYNC.md、RELEASE_NOTES-*.md × 25、archive/、audit/（空）、design/、webdav-cloud-backup-guide/
├── gradle/wrapper/              # gradle-wrapper.jar + gradle-wrapper.properties
├── build/                       # 根构建产物（328KB，无 APK 产物）
├── .github/                     # CI（release.yml，提交历史中多次提及）
├── keystore.properties          # 签名配置（本地私有，见 §9）
├── gradle.properties
├── settings.gradle.kts
├── x_api_manifest.json          # 远程接口云控清单（见 §10）
├── updater.txt                  # 73 字节，用途未验证（内容未展开审计）
└── README.md / LICENSE / .gitignore
```

- 单 Gradle 模块：`settings.gradle.kts:24` 仅 `include(":app")`。
- `rootProject.name = "Es Qp"`：settings.gradle.kts:23。
- **无 gradle/libs.versions.toml**：依赖版本直接写在 `app/build.gradle.kts` 与根 `build.gradle.kts`。

## 3. Git 状态与提交历史摘要

| 项 | 值 | 出处 |
|---|---|---|
| 当前分支 | `main` | `git branch --show-current` |
| HEAD | `5f18ab75f87fd443981d58cc17c2e515c32946ef` | `git rev-parse HEAD` |
| 工作区 | 干净（porcelain 无输出） | `git status --porcelain` |
| tag 总数 | 39 个：v1.3.0 → v1.9.17（1.x 系）、vE-0.1.0/1/2、EsQp/EsQp1、E0.1.2fix/E0.1.2plus 等 | `git tag -l` |

最近 20 条提交主线（`git log --oneline -20`）：
- `5f18ab7` feat: E-0.1.3 Bluesky 下载通道（AppView 解析 + 云控端到端）——**HEAD，注意 versionName 尚为 E-0.1.2（见 §5 与 §11）**
- `8f87e42`/`fd7ed58`/`960f2f2`/`c2f91a8` docs/fix/chore：发版文档与公告触达双修
- `df0fec5` chore: 移除误入库的冒烟截图 + .gitignore 补充
- `ac929a5` ci: release.yml 触发扩展 v* → v*/E*（补丁 tag 约定）
- `205f7f8` feat: WebDAV 预设与公告云控（manifest 扩展 webdavPresets/announcements）
- `fc40be2` feat: FXTwitter 主机与 Bluesky 端点云控（fxHosts/bskyEndpoint）
- `5bdcf6f` docs: 陈旧文档同步至 E-0.1.2（README/CHANGELOG/ARCHITECTURE）
- `28e5301`/`091cb53`/`23b9017`/`f0e9c26` feat/fix: E-0.1.2 引擎坏版本防线、更新器校验、yt-dlp 引擎后台自更新、轻云控
- `38eefab`/`ff34ebd`/`7557152` fix: DB v12 迁移、遗留项清扫、下载链路全量审计修复（1 P0 + 7 P1 + 10 P2）
- `60ca013` release: E-0.1.1 (versionCode 101)
- `6f8b17a` chore: 构建链升级 Gradle 9.7.1→9.9.0 / AGP 9.3.2→9.5.1 / Kotlin 2.4.10→2.4.21

## 4. Gradle 配置审计

### 4.1 settings.gradle.kts（全文已读）
- 插件仓库：google() → mavenCentral() → gradlePluginPortal()（settings.gradle.kts:2-6）。
- 依赖仓库：`FAIL_ON_PROJECT_REPOS` 模式（:10）；条件注册本地 Maven 仓 `D:/AndroidDev/maven-local`（chaquopy 运行时，仅本机存在时，:15-17）→ google() → mavenCentral()（:18-19）。**无国内镜像（依赖走官方源）；wrapper 下载走腾讯云镜像**（见 4.4）。
- 注释警示：本机代理配置已移至用户目录 `~/.gradle/gradle.properties`，写死会炸 CI（gradle.properties:6-7）。

### 4.2 根 build.gradle.kts（全文已读）
插件版本（build.gradle.kts:4-7）：
- `com.android.application` 9.5.1（AGP）
- `org.jetbrains.kotlin.plugin.compose` 2.4.21
- `org.jetbrains.kotlin.plugin.serialization` 2.4.21
- `com.google.devtools.ksp` 2.3.12

### 4.3 gradle.properties（全文已读）
- `org.gradle.jvmargs=-Xmx2048m -Dfile.encoding=UTF-8`（:1）
- `android.useAndroidX=true`（:2）、`kotlin.code.style=official`（:3）
- `android.nonTransitiveRClass=true`（:4）、`android.overridePathCheck=true`（:5）
- 注释记录：WebDAV 统一通道后 OAuth 厂商资质占位项已整体移除（:9-10）。

### 4.4 gradle-wrapper.properties（全文已读）
- Gradle **9.9.0**，下载源 `https://mirrors.cloud.tencent.com/gradle/gradle-9.9.0-bin.zip`（腾讯云镜像，:3），`networkTimeout=120000`、`validateDistributionUrl=true`（:4-5）。

## 5. SDK 与依赖版本表

| 字段 | 值 | 出处（文件:行号） |
|---|---|---|
| compileSdk | 37 | app/build.gradle.kts:28 |
| minSdk | 33（定案仅 Android 13+） | app/build.gradle.kts:34 |
| targetSdk | 37（适配 Android 17） | app/build.gradle.kts:43 |
| versionCode | 102 | app/build.gradle.kts:50 |
| versionName | E-0.1.2 | app/build.gradle.kts:51 |
| applicationId | com.ed.Edqiu | app/build.gradle.kts:31 |
| namespace | com.ed.edqiu（**与 applicationId 大小写不一致，注意**） | app/build.gradle.kts:27 |
| Java 兼容级别 | 17 | app/build.gradle.kts:98-99 |
| AGP | 9.5.1 | build.gradle.kts:4 |
| Kotlin 插件（compose/serialization） | 2.4.21 | build.gradle.kts:5-6 |
| KSP | 2.3.12 | build.gradle.kts:7 |
| Gradle | 9.9.0 | gradle-wrapper.properties:3 |
| Compose BOM | 2026.09.00 | app/build.gradle.kts:124 |
| material-icons-extended | 1.7.8（显式版本，BOM 已移除 icons） | app/build.gradle.kts:135 |
| LiquidGlass backdrop | io.github.kyant0:backdrop 2.0.1 | app/build.gradle.kts:139 |
| Room | 2.8.5（runtime/ktx/compiler 经 KSP） | app/build.gradle.kts:150-152 |
| Media3（exoplayer/ui/common） | 1.5.1 | app/build.gradle.kts:127-129 |
| WorkManager | 2.12.0 | app/build.gradle.kts:155 |
| OkHttp | 4.12.0 | app/build.gradle.kts:165 |
| security-crypto | 1.1.0-alpha06 | app/build.gradle.kts:166 |
| youtubedl-android（library+ffmpeg） | io.github.junkfood02 0.18.1 | app/build.gradle.kts:125-126 |
| Coroutines | 1.9.0 | app/build.gradle.kts:157 |
| kotlinx-serialization-json | 1.7.1 | app/build.gradle.kts:158 |
| Coil（compose/video） | 2.7.0 | app/build.gradle.kts:160-162 |
| navigation-compose | 2.10.2 | app/build.gradle.kts:145 |
| lifecycle（viewmodel/runtime） | 2.11.0 | app/build.gradle.kts:142-144 |
| activity-compose | 1.13.0 | app/build.gradle.kts:141 |
| core-ktx | 1.19.1 | app/build.gradle.kts:146 |
| datastore-preferences | 1.1.1 | app/build.gradle.kts:154 |
| Retrofit | **未使用**（依赖表中无 Retrofit；网络为 OkHttp 直连） | — |
| Hilt/DI | **未使用**：无 Hilt/Dagger 依赖，手写依赖容器（docs/ARCHITECTURE.md 首段明示） | — |
| Chaquopy | **未独立声明**；Python 运行时经 youtubedl-android AAR 内置（settings.gradle.kts:12 注释提到本地仓含 chaquopy 运行时） | — |
| 测试依赖 | junit 4.13.2、sqlite-jdbc 3.41.2.2、org.json 20240303、androidx.test 系列 | app/build.gradle.kts:168-177 |

Room 数据库：双库并存——
- `AppDatabase` version 17（app/src/main/java/com/ed/edqiu/data/database/AppDatabase.kt:19）
- `EdqiuDatabase` version 12（app/src/main/java/com/ed/edqiu/data/db/EdqiuDatabase.kt:15）
- schema 导出位置 `$projectDir/schemas`（app/build.gradle.kts:118），schemas/ 下仅见 `com.ed.edqiu.data.db.EdqiuDatabase`（2~12.json），**AppDatabase 的 schema 目录未在 schemas/ 中出现（待验证其导出情况）**。

## 6. Manifest 审计（app/src/main/AndroidManifest.xml）

### 6.1 权限表

| 权限 | 备注 | 行号 |
|---|---|---|
| INTERNET | — | 权限区（无注释行附近） |
| FOREGROUND_SERVICE | 备份前台服务 | 同上 |
| FOREGROUND_SERVICE_DATA_SYNC | API 34+ 必需 | 同上 |
| POST_NOTIFICATIONS | API 33+ 运行时申请，失败静默降级 | 同上 |
| WRITE_EXTERNAL_STORAGE | maxSdkVersion=29 | 同上 |
| MANAGE_EXTERNAL_STORAGE | 所有文件访问（API 30+，tools:ignore=ScopedStorage） | 同上 |
| REQUEST_INSTALL_PACKAGES | 应用内更新安装 APK | 同上 |
| com.ed.Edqiu.permission.READ_DOWNLOAD_MEDIA | 自定义 signature 级权限 + uses | 同上 |
| com.ed.twitterdownload / com.ed.edqiu.permission.READ_DOWNLOAD_MEDIA | 兼容旧包（同签名旧版） | 同上 |

### 6.2 queries 声明
包：com.ed.twitterdownload、com.ed.edqiu、com.twitter.android、com.x.android；provider authorities：com.ed.Edqiu.media、com.ed.twitterdownload.media、com.ed.edqiu.media（manifest `<queries>` 段）。

### 6.3 组件表

| 组件 | 类型 | exported | 说明 |
|---|---|---|---|
| .EdqiuApplication | application | — | allowBackup=true、requestLegacyExternalStorage=true、**usesCleartextTraffic=true**（WebDAV 局域网 http 放行，注释 §9 见 docs/WEBDAV-SYNC.md）、enableOnBackInvokedCallback=false（ColorOS 17 手势兼容定案）、dataExtractionRules/fullBackupContent 均有 XML |
| .SplashActivity | Activity | true | MAIN/LAUNCHER 入口、锁定竖屏、shortcuts meta-data |
| .MainActivity | Activity | false | 主界面、锁定竖屏、configChanges 全锁 |
| .capture.CaptureIntentActivity | Activity | true | SEND(text/plain)、PROCESS_TEXT(text/plain)、自定义 action `com.ed.Edqiu.action.DOWNLOAD_TWEET`；excludeFromRecents/noHistory/透明主题 |
| com.ed.edqiu.provider.DownloadMediaProvider | Provider | true | authorities=com.ed.Edqiu.media，readPermission=READ_DOWNLOAD_MEDIA(signature 级)，grantUriPermissions |
| androidx.core.content.FileProvider | Provider | false | authorities=`${applicationId}.fileprovider` |
| androidx.work.impl.foreground.SystemForegroundService | Service | merge | foregroundServiceType=dataSync（API 34+ FGS 必需） |

### 6.4 深链
- **无 https/自定义 scheme 的 VIEW/BROWABLE 深链 intent-filter**。跨 App 入口全部走：SEND 分享、PROCESS_TEXT 划词、显式 action DOWNLOAD_TWEET。

## 7. R8/混淆/资源压缩

- release：`isMinifyEnabled = false`（app/build.gradle.kts:82）——**代码混淆未启用**。
- `shrinkResources` 未配置（buildTypes.release 内无此项，默认 false）——**资源压缩未启用**。
- proguardFiles：`proguard-android-optimize.txt` + `proguard-rules.pro`（:83-86），但因 minify 关闭，实际不生效。
- proguard-rules.pro 全文仅 3 行：`-keep class com.ed.xinvox.data.** { *; }`、`-keep class kotlinx.serialization.** { *; }`。**注意 `com.ed.xinvox.data` 与现 namespace `com.ed.edqiu` 不符，疑为旧包名残留（keep 规则实际可能无作用对象，待验证历史包名）**。
- debug：未配置 minify。

## 8. NDK/ABI 配置

- **无 externalNativeBuild（无 CMake/ndk-build）**，`ndkVersion` 未声明（app/build.gradle.kts 全文无此键）。
- abiFilters：`arm64-v8a` 单架构（app/build.gradle.kts:58-59）；逃生口：`-PemulatorAbi=x86_64` 追加模拟器架构（:60-62）。
- 注释记录：APK 由 225.9MB 降至约 80MB 的历史（:53）；README 提到当前约 118MB。
- 打包：`jniLibs.useLegacyPackaging = true`（:112）；16KB 内存页问题已知——APK 顶层 .so 已 0x4000 对齐，但 youtubedl-android 0.18.1 的 ffmpeg zip 载荷内 libwebp* 等 5 个库仍 4KB 对齐，16KB 页设备 ffmpeg 功能不可用（app/build.gradle.kts:40-42 注释，官方已记录待上游修复）。

## 9. 签名与发布配置（不含任何密钥值）

- keystore.properties 字段名共 4 个：`storeFile`、`storePassword`、`keyAlias`、`keyPassword`（本审计仅记录字段名，值已脱敏；该文件按注释已被 .gitignore 忽略——app/build.gradle.kts:13）。
- 绑定链：keystore.properties → releaseStoreFile/Password/KeyAlias/KeyPassword（app/build.gradle.kts:14-24）→ signingConfigs.release（:67-78，四字段齐备才赋值）→ buildTypes.release.signingConfig = release（:87）。
- **debug 与 release 同用正式签名密钥**（:92-94，2026-10-25 密钥更换定案：调试机与正式版同签名互可覆盖安装）。风险提示：debug 包持有正式签名，任何 debug 泄露即等于正式签名泄露。
- CI 发布：`.github/release.yml`（提交历史 ac929a5：触发 tag 扩展为 v*/E*，补丁 tag 允许不 bump versionCode；流程细节见 docs/release-automation.md，本次未逐行审计 CI 文件内容）。

## 10. engine/ 与云控清单审计

### 10.1 engine/ 目录
- 仅 1 个文件：`engine/ytdlp-manifest.json`（677 字节，du -sh 实测 engine/ 共 4KB）。**目录内无 yt-dlp/FFmpeg 二进制载荷**。
- 引擎载荷实际进入 APK 的方式：`io.github.junkfood02.youtubedl-android:library:0.18.1` 与 `:ffmpeg:0.18.1` 两个 AAR 依赖（app/build.gradle.kts:125-126），Python/yt-dlp zipapp 随 AAR 打包；`app/src/main/assets` 与 `app/src/main/jniLibs` 目录为空（find 无文件）。
- ytdlp-manifest.json 内容：yt-dlp「最后已知可用版本」（LKG）清单——`lastKnownGood`：version=2025.11.12、assetUrl=GitHub release 直链、size=3170726（下载后精确长度校验）、verifiedAt=2025-11-12。用途：云控自更新遇到上游坏版本真机试运行失败时，自动回退到该验证版本（commit 28e5301、README.md:140）。
- 引擎自更新链路（commit 23b9017/f0e9c26）：每日 WorkManager 周期任务 + 代理直连 GitHub → gh-proxy 镜像回退，与库内置 updater 同键落位。实现细节归 feature/security 审计，此处仅记录配置事实。

### 10.2 x_api_manifest.json（1997 字节，全文已读，脱敏描述）
- 用途：远程接口云控清单——X 检测 + FXTwitter 解析主机 + Bluesky 端点 + WebDAV 预设覆盖 + 公告；App 内置默认值与本地缓存失效时拉取此文件热更新，改此文件即热更全部客户端（文件内 note 字段）。
- 结构（schema=1，updatedAt=2026-11-21）：
  - `bearer`：存在一个 token 字段（**值不在本报告记录**；为 X 网页版公共匿名 bearer 类凭证）
  - `queryIds`：2 个哈希键（userByScreenName / userTweets，取自 X 网页版在线值）
  - `fxHosts`：1 个 FXTwitter 兼容 API 主机
  - `bskyEndpoint`：1 个 Bluesky 公共 AppView 根地址；`bskyMediaHosts`：空数组（E-0.1.3/VC103 起消费）
  - `webdavPresets`：空数组（按 id 覆盖内置预设，当前无覆盖）
  - `announcements`：1 条 info 级公告（once=true，minApp=102，链接指向 GitHub release E0.1.2fix）
- 安全提示（供 audit-security 参考）：该文件随仓库公开，含公共 bearer 值与云控端点；客户端对它的形状白名单校验见 commit 205f7f8/fc40be2。

## 11. 未核实/待验证项清单

1. **HEAD（5f18ab7）为 E-0.1.3 Bluesky 功能提交，但 versionName/versionCode 仍为 E-0.1.2/102**（app/build.gradle.kts:50-51）——是否为发版前中间态，待与团队确认升级开发起点版本。
2. `updater.txt`（根目录，73 字节）用途未读、未验证。
3. `com.ed.xinvox.data` keep 规则指向的包名在现代码中是否存在（旧包名残留？）——需 grep 历史或全库确认（本轮未做全库符号搜索）。
4. AppDatabase（v17）的 Room schema 未在 `app/schemas/` 导出目录中出现——是否有意不导出，待确认。
5. `.github/release.yml` 的完整 CI 流程、`docs/release-automation.md` 细节——未逐行审计。
6. 本地 Maven 仓 `D:/AndroidDev/maven-local` 的 chaquopy 运行时构件内容与版本——本机路径，CI 上被条件跳过，其与 AAR 内置运行时的关系未验证。
7. `docs/design/`、`docs/archive/`、`docs/webdav-cloud-backup-guide/` 内部清单未展开（本轮仅一级目录）。
8. APK 实际体积（README 称约 118MB）——本仓库 `app/build/outputs` 当前无 APK 产物，未实测。
9. gradle-wrapper.jar 未做完整性校验（标准 wrapper jar，来源未验证）。
10. `docs/audit/` 下其他子代理报告（feature-map/security）——本报告不覆盖其范围。

## 12. 主要风险点速览（供任务书后续阶段参考）

1. release 不混淆不收缩（minify=false、无 shrinkResources）——逆向门槛低、包体偏大；升级若开启 R8 需重写 keep 规则（现有规则含失效包名）。
2. debug 使用正式签名密钥——密钥面暴露风险。
3. usesCleartextTraffic=true 全局放行明文 http（WebDAV 局域网诉求所致）——含 Basic Auth 凭证的公网 http 不设防。
4. MANAGE_EXTERNAL_STORAGE + REQUEST_INSTALL_PACKAGES 两个高敏权限并存——应用商店合规审查点。
5. ffmpeg 载荷 4KB 页对齐问题（上游 0.18.1）在 16KB 页设备不可用——已记录待上游修复。
6. x_api_manifest.json 为客户端级热更开关，且随仓库公开——端点篡改/供应链面依赖 App 侧形状校验白名单，其强度待 security 审计确认。
