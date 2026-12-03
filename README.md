# Edqiu

**把 X / Twitter 与 Bluesky 帖子的图片、视频存到本机，并可同步备份到自己的 WebDAV。**

Android 原生（Jetpack Compose）。无广告、无账号、无埋点——数据只存在你自己的手机和网盘里。

[**查看最新正式 Release**](https://github.com/Sdhop-let/Edqiu-Downloader/releases/latest)　·　[更新日志](docs/CHANGELOG.md)　·　[架构](docs/ARCHITECTURE.md)　·　[发版流程](docs/release-automation.md)

[![CI](https://img.shields.io/badge/CI-test_+_lint_门禁-2EA043)](.github/workflows/ci.yml)
[![Release](https://img.shields.io/badge/发版-推送_tag_自动构建-2EA043)](.github/workflows/release.yml)
[![License](https://img.shields.io/badge/License-Apache_2.0-F0B429)](LICENSE)

> **E-0.5.1**（versionCode 106，2026-12-04）· Android 13+（API 33）· arm64-v8a · APK 大小以 Release 资产为准
> 曾用名：XInvox / EsQp / TwitterDownloader（已合并为 Edqiu）；现用正式签名（v1.9.11 起更换），升级路径见[下表](#安装)
> 项目沿用 E-0.x 版本纪元；E-0.5.1（versionCode 106）目前是待发布候选版本，并非已上线的 APK。正式签名 Release 完成并安装更新后，客户端才会消费 `showDownloadDiagnostics` 云控开关。

---

## E-0.5.1 亮点

- **云控 flags 真正接入功能**——`showDownloadDiagnostics` 控制下载诊断入口，默认显示；云端设为 `false` 可远程隐藏。未注册的 flags 不会自动生效。
- **云控更新可快速应用**——产品策略和 WebDAV 服务商清单采用短 TTL；启动/回到前台检查、前台最多每 2 分钟轮询，并可在设置中绕过 TTL 立即刷新。
- **更快且受控的下载**——图片请求 X CDN 原图、保持扩展名；保留单文件 HLS/Range 并发，同时以全局 2 个活跃媒体传输限制跨链接总并发，并支持等待期间取消。
- **媒体库与隐私手势**——同一帖子下的图片/视频堆叠预览；展开后每个媒体仍可独立管理/删除。隐私模式按住 3 秒揭示，多选使用独立入口。
- **COUI 与 WebDAV 体验**——增加可选 COUI 风格，优化“我的”及浏览模式；更新的网盘模板能热刷新，保留用户编辑和已保存配置。
- **可选端到端加密媒体同步**——基于恢复口令和分块 AES-GCM 密文对象，默认关闭；真机/多设备验证未完成，请先小规模试用，不要作为唯一备份。

完整说明：[RELEASE_NOTES-E-0.5.1.md](docs/RELEASE_NOTES-E-0.5.1.md)

---

## 核心能力

| | |
|---|---|
| **链接捕获** | 系统分享、划词、跨 App 契约、收件箱粘贴（多条链接一键批量入库）四通道共用一条管线；剪贴板多形态全兼容，t.co 短链网络展开兜底 |
| **下载器** | X 媒体经 FXTwitter → yt-dlp →（可选配置）第三方 API 回退；统一编排器按来源/能力选择，下载前评估格式画质、帧率与码率，避免有声视频退化成无声源；任务可取消/重试，失败原因显示在卡片上，订阅后台与手动下载隔离 |
| **媒体库** | 双列封面网格，收藏 / 合集 / 标签 / 智能合集 / 批量操作 / 回收站；同一帖子作品链接下的多项媒体堆叠预览，展开后仍可逐项打开/删除；SHA-256 与 pHash 查重、缺失文件重定位 |
| **播放器** | 纵向滑动流、队列连播、跨会话进度记忆、手势、画中画、倍速与本地字幕；返回后落位回网格卡片 |
| **隐私模式** | 一键模糊媒体，按住临时查看、松手恢复；媒体库隐私长按专用于揭示，多选有独立入口；标准模式保留长按多选；播放器隐私下不自动起播，按住才播放 |
| **订阅** | 订阅 X / Bluesky 作者；Instagram 作者页为实验性支持。后台轮询只收录不自动下载；转推过滤只收本人作品；X queryId 走云控热更新 |
| **网盘同步** | WebDAV 双向同步、断点续传与逐文件对账；服务商模板由云控提供，本地始终保留自定义入口（阿里/百度需经第三方 WebDAV 挂载，非官方 API 直连）；另有加密备份向导。可选加密媒体同步默认关闭，仍需真机/多设备验收 |
| **界面风格** | 经典 / COUI 两种配色与圆角风格可选；与跟随系统 / 浅色 / 深色独立，字号与玻璃强度设置不受影响 |
| **更新体系** | 应用内更新双下载源 + 完整性自校验；yt-dlp 引擎独立自更新（新版本试运行通过才启用，坏版本回退到最后已知可用版本）；强制更新门槛由云控管理 |

**设计原则**（完整版见 [ARCHITECTURE.md](docs/ARCHITECTURE.md)）：手动下载是唯一权威路径 · 失败必须说人话 · 删除是有记忆的 · 数据只属于你 · 玻璃背后要有真实内容（液态玻璃直接折射系统壁纸，而非对着色板空转）。

---

## 安装

1. 从 [Releases](https://github.com/Sdhop-let/Edqiu-Downloader/releases/latest) 下载 `Edqiu-vX.X.X.apk`（当前版本约 62 MB）；
2. 允许「安装未知来源应用」（仅首次）；
3. 覆盖安装，数据全部保留。

### 升级路径

| 当前版本 | 升级方式 |
|---|---|
| **E 系列（versionCode 100+）或 v1.9.11+** | 当前 E-0.5.1 仅支持 Android 13+（API 33、minSdk 33）；符合系统版本且使用正式签名包时可直接覆盖升级，建议先做网盘备份 |
| **v1.9.10 及更早** | 签名已更换，无法直接覆盖——先网盘全量备份 → 卸载 → 安装新版 → 恢复 |
| **Android 12 及以下** | 停留在 v1.9.16（v1.9.17 起仅支持 Android 13+） |

---

## 从源码构建

```bash
# 环境：JDK 21、Android SDK Platform 37
git clone https://github.com/Sdhop-let/Edqiu-Downloader.git && cd Edqiu-Downloader

JAVA_HOME="<JDK21>" ./gradlew :app:assembleDebug     # 产物 app/build/outputs/apk/debug/
JAVA_HOME="<JDK21>" ./gradlew :app:assembleRelease   # 需自备 keystore.properties（被 .gitignore 排除）

# 与 CI 对齐的常用检查
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug
./gradlew :app:assembleDebug  # assembleDebug 会自动执行 16KB ELF 扫描门禁
# 仪器测试需 Android Emulator；CI 使用 API 35 / x86_64
./gradlew :app:connectedDebugAndroidTest -PemulatorAbi=x86_64
```

- `keystore.properties` 四项：`storeFile` / `storePassword` / `keyAlias` / `keyPassword`。
- Release 构建开启 R8 + 资源收缩，keep 规则见 `app/proguard-rules.pro`；发版前跑
  `./gradlew scanElfAlignmentRelease`（16KB ELF 对齐门禁，构建期自动修复 libwebp 对齐）。
- 发版（维护者）：推 `v*` tag → Actions 自动构建发布，说明取 `docs/` 下最新 `RELEASE_NOTES-*.md`；
  九项门禁清单见 [docs/RELEASE_CHECKLIST.md](docs/RELEASE_CHECKLIST.md)。

**云控体系**（改文件后由客户端轮询获取，并非服务端推送）：`x_api_manifest.json` 承载 X `queryId`、加密下发的 `bearer`、FXTwitter / Bluesky 端点、WebDAV 服务商模板、公告及引擎哈希；`cloud_config.json`（E-0.1.4 起支持）承载 `forceUpdate` 和 `flags`。两文件独立校验与记录成功时间；启动/回到前台时检查，前台期间最多每 2 分钟检查，设置 → 更新与工具 →「刷新云控配置」可绕过 TTL 立即拉取。
当前已注册的 flag 消费者只有 `showDownloadDiagnostics`（Boolean，默认 `true`；本仓库配置为 `true`；设为 `false` 隐藏“下载诊断”入口）。其余合法 flag 目前只是受校验并保存/可经类型化读取 API 读取；若没有功能代码实际读取它，不会自动改变功能。拉取走直连/用户代理，失败回退 gh-proxy 镜像；无网络时保留旧缓存。详见 [docs/CLOUD_CONTROL.md](docs/CLOUD_CONTROL.md)。

---

## 隐私与权限

| 权限 | 用途 |
|---|---|
| INTERNET | X / Bluesky 与实验性 Instagram 解析下载、云控及 GitHub 更新、订阅检测、用户配置的网盘和代理 |
| FOREGROUND_SERVICE (DATA_SYNC) | 大批量备份的前台进度 |
| POST_NOTIFICATIONS | 下载 / 备份进度通知（Android 13+ 运行时申请） |
| MANAGE_EXTERNAL_STORAGE | 仅用于把备份写入你指定的公共目录（可选） |
| REQUEST_INSTALL_PACKAGES | 应用内更新 |

Cookie、网盘凭证经 AndroidKeyStore + AES/GCM 加密存储，并排除出系统云备份与换机迁移；
无统计 / 埋点 SDK，也不向 Edqiu 遥测端点发送数据。网络仅用于已启用的平台解析与下载（X / Bluesky / 实验性 Instagram）、云控和 GitHub 更新、订阅检测及你配置的网盘与代理；
壁纸舞台仅本地渲染系统壁纸，不上传。

---

## 已知限制

- **X 订阅检测**：游客通道对个别账号可能返回降级数据（App 会标注并建议配置 Cookie）；国内网络需在应用内配置代理；
- 仅通过 GitHub Releases 侧载分发，不上架 Play（审核政策与自更新通道、全文件权限冲突）；
- 仅支持 arm64-v8a 设备。

---

## 文档

| 文档 | 说明 |
|---|---|
| [docs/CHANGELOG.md](docs/CHANGELOG.md) | **全部版本历史**（v1.3.0 起） |
| [docs/RELEASE_NOTES-E-0.5.1.md](docs/RELEASE_NOTES-E-0.5.1.md) | 当前版本完整说明 |
| [docs/CLOUD_CONTROL.md](docs/CLOUD_CONTROL.md) | 云控配置与 flags 消费者指南（强更 / TTL / 服务商 / 生效矩阵） |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | 架构：技术栈、模块划分、主要链路 |
| [docs/RELEASE_CHECKLIST.md](docs/RELEASE_CHECKLIST.md) | 发版九项门禁清单（维护者） |
| [docs/WEBDAV-SYNC.md](docs/WEBDAV-SYNC.md) | WebDAV 同步说明 |
| [docs/release-automation.md](docs/release-automation.md) | 发版自动化流程（维护者） |
| [docs/design/](docs/design/) / [docs/audit/](docs/audit/) | 设计资产 / 基线审计报告 |
| [docs/archive/](docs/archive/) | 历史文档与旧版发布说明归档 |

## 致谢

- [youtubedl-android](https://github.com/JunkFood02/youtubedl-android)（yt-dlp / ffmpeg Android 封装）
- [AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass)（液态玻璃 Backdrop：真折射 / 磨砂 / 色散）
- FXTwitter API、yt-dlp 项目

## License

[Apache License 2.0](LICENSE)
