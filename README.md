# Edqiu

**把 X / Twitter 的图片与视频存到本机，并直连备份到你的网盘。**

Android 原生（Jetpack Compose）。无广告、无账号、无埋点——数据只存在你自己的手机和网盘里。

[**下载 E-0.1.5**](../../releases/latest)　·　[更新日志](docs/CHANGELOG.md)　·　[架构](docs/ARCHITECTURE.md)　·　[发版流程](docs/release-automation.md)

[![CI](https://img.shields.io/badge/CI-test_+_lint_门禁-2EA043)](.github/workflows/ci.yml)
[![Release](https://img.shields.io/badge/发版-推送_tag_自动构建-2EA043)](.github/workflows/release.yml)
[![License](https://img.shields.io/badge/License-Apache_2.0-F0B429)](LICENSE)

> **E-0.1.5**（versionCode 105，2026-12-04）· Android 13+（API 33）· arm64-v8a · **62 MB**（R8 后）
> 曾用名：XInvox / EsQp / TwitterDownloader（已合并为 Edqiu）；现用正式签名（v1.9.11 起更换），升级路径见[下表](#安装)

---

## E-0.1.5 亮点

- **WebDAV 服务商完全云控**——设置中的服务商列表由 `x_api_manifest.json` 托管，阿里云盘通过 CloudDrive2/alist 挂载说明接入；本地始终保留自定义 WebDAV。
- **可选端到端加密媒体同步**——基于恢复口令和分块 AES-GCM 密文对象，默认关闭；旧明文保留，不自动迁移。启用前请先阅读风险与换机说明。
- **下载完整性与混合媒体修复**——更严格的 Range 校验、X 图视频原序号映射、第三方图片类型推断与敏感 URL 日志脱敏。
- **核心材质层级调整**——内容卡片让位于内容本身，Liquid Glass 优先用于导航和控制层。

完整说明：[RELEASE_NOTES-E-0.1.5.md](docs/RELEASE_NOTES-E-0.1.5.md)

---

## 核心能力

| | |
|---|---|
| **链接捕获** | 系统分享、划词、跨 App 契约、收件箱粘贴（多条链接一键批量入库）四通道共用一条管线；剪贴板多形态全兼容，t.co 短链网络展开兜底 |
| **下载器** | FXTwitter → yt-dlp → 第三方 API 三级引擎自动降级，统一下载编排器可解释选型（画质 / 帧率 / 码率择优，有声源永不静音）；失败原因直接写在卡片上；引擎熔断按发起方隔离，后台失败永不误伤手动下载 |
| **媒体库** | 双列封面网格，收藏 / 合集 / 标签 / 智能合集 / 批量操作 / 回收站 / 双层查重 / 缺失重定位；与收件箱状态互相自愈（重复下载合并保留最高画质） |
| **播放器** | 抖音式纵向滑动流；队列连播、进度记忆、手势矩阵、画中画、倍速、字幕；返回自动落位回网格卡片 |
| **隐私模式** | 一键模糊全部媒体防偷看，按住临时查看松手即恢复；播放器双重防护（不起播，按住才播） |
| **订阅** | 订阅 X / Bluesky / Instagram 作者，后台轮询只收录不自动下载；转推过滤只收本人作品；queryId 走云控热更新，接口变更无需发版 |
| **网盘同步** | WebDAV 直连任意私有云盘（123 / 城通 / CloudDrive2 / 坚果云 / NAS…）；双向同步 + 断点续传 + 逐文件对账；另有 AES-256-GCM 加密备份向导 |
| **更新体系** | 应用内更新双下载源 + 完整性自校验；yt-dlp 引擎独立自更新（新版本真机试运行通过才启用，坏版本自动回退到验证过的 LKG）；服务端强制更新门槛 |

**设计原则**（完整版见 [ARCHITECTURE.md](docs/ARCHITECTURE.md)）：手动下载是唯一权威路径 · 失败必须说人话 · 删除是有记忆的 · 数据只属于你 · 玻璃背后要有真实内容（液态玻璃直接折射系统壁纸，而非对着色板空转）。

---

## 安装

1. 从 [Releases](../../releases/latest) 下载 `Edqiu-vX.X.X.apk`（约 62 MB）；
2. 允许「安装未知来源应用」（仅首次）；
3. 覆盖安装，数据全部保留。

### 升级路径

| 当前版本 | 升级方式 |
|---|---|
| **E-0.1.x / v1.9.11 及以上**（Android 13+） | 直接覆盖安装（应用内「检查更新」或下载 APK）；建议升级前做一次网盘备份 |
| **v1.9.10 及更早** | 签名已更换，无法直接覆盖——先网盘全量备份 → 卸载 → 安装新版 → 恢复 |
| **Android 12 及以下** | 停留在 v1.9.16（v1.9.17 起仅支持 Android 13+） |

---

## 从源码构建

```bash
# 环境：JDK 21、Android SDK Platform 37
git clone https://github.com/Sdhop-let/Edqiu-Downloader.git && cd Edqiu-Downloader

JAVA_HOME="<JDK21>" ./gradlew :app:assembleDebug     # 产物 app/build/outputs/apk/debug/
JAVA_HOME="<JDK21>" ./gradlew :app:assembleRelease   # 需自备 keystore.properties（被 .gitignore 排除）
```

- `keystore.properties` 四项：`storeFile` / `storePassword` / `keyAlias` / `keyPassword`。
- Release 构建开启 R8 + 资源收缩，keep 规则见 `app/proguard-rules.pro`；发版前跑
  `./gradlew scanElfAlignmentRelease`（16KB ELF 对齐门禁，构建期自动修复 libwebp 对齐）。
- 发版（维护者）：推 `v*` tag → Actions 自动构建发布，说明取 `docs/` 下最新 `RELEASE_NOTES-*.md`；
  九项门禁清单见 [docs/RELEASE_CHECKLIST.md](docs/RELEASE_CHECKLIST.md)。

**云控体系**（改文件 = 热更新全部客户端，无需发版；全部字段带形状白名单校验，垃圾值不落盘）：
根目录 `x_api_manifest.json` 是远程接口清单（每 7 天静默拉取 + 失联按需即时拉取），承载 X 检测通道
`queryId` / `bearer`（已加密下发）、`fxHosts`、`bskyEndpoint`、`webdavPresets`、`announcements`（定向公告）；
根目录 `cloud_config.json` 是作者策略面板（E-0.1.4 起消费），承载强制更新开关/门槛/文案 `forceUpdate`
与自定义开关 `flags`——强更策略以本文件为权威（`enabled=false` 即云控关闭强更）。
拉取通道：直连/代理 → gh-proxy 镜像自动回退，无代理用户同样可达。操作手册与生效矩阵见
[docs/CLOUD_CONTROL.md](docs/CLOUD_CONTROL.md)。

---

## 隐私与权限

| 权限 | 用途 |
|---|---|
| INTERNET | 下载媒体、解析推文、订阅检测、备份上传 |
| FOREGROUND_SERVICE (DATA_SYNC) | 大批量备份的前台进度 |
| POST_NOTIFICATIONS | 下载 / 备份进度通知（Android 13+ 运行时申请） |
| MANAGE_EXTERNAL_STORAGE | 仅用于把备份写入你指定的公共目录（可选） |
| REQUEST_INSTALL_PACKAGES | 应用内更新 |

Cookie、网盘凭证经 AndroidKeyStore + AES/GCM 加密存储，并排除出系统云备份与换机迁移；
无任何统计 / 埋点 SDK，网络请求仅面向 X / FXTwitter / 你配置的网盘与代理；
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
| [docs/RELEASE_NOTES-E-0.1.4.md](docs/RELEASE_NOTES-E-0.1.4.md) | 当前版本完整说明 |
| [docs/CLOUD_CONTROL.md](docs/CLOUD_CONTROL.md) | 云控配置指南（作者手册：强更开关 / 公告 / 排查结论） |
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
