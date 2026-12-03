# 架构说明

Edqiu 是单模块 Android 应用（`com.ed.Edqiu`），使用 Jetpack Compose + Kotlin；依赖由手写容器管理，不使用 Hilt。源码文件数量会随迭代变化，本文不固定统计数。

> 本文以**当前源码为准**。早期两份规划文档
> （`ARCHITECTURE-v2.md`、`system_design.md`，包名仍是 `com.ed.twitterdownload*` 的 TwitterDownloader / XInvox 时期）
> 已移入 [`archive/`](archive/)，仅作历史参考，不要据此理解现状。

## 技术栈

| 项 | 选型 |
|---|---|
| UI | Jetpack Compose + Material 3（经典 / COUI 两种界面风格；每种均独立支持系统 / 浅色 / 深色模式，语义色由 `ui/theme` 提供） |
| 玻璃材质 | `Kyant0/AndroidLiquidGlass`（AGSL 真折射，Android 13+；应用最低支持 API 33） |
| 下载 | FXTwitter 直连 / `yt-dlp`（`youtubedl-android`，含 ffmpeg）/ 第三方 API 三级降级；下载前格式实证选型（`VideoSourcePolicy`）；引擎独立云控更新（`YtdlpEngineUpdater`，双通道 + LKG 回退） |
| 本地存储 | Room 双库（`AppDatabase` v18 媒体/订阅、`EdqiuDatabase` v12 收件箱/回收站）+ DataStore Preferences |
| 后台任务 | WorkManager |
| 注入 | 手写 `di/AppContainer`，无 Hilt |
| 密钥 | AndroidKeyStore + AES/GCM（登录态、网盘凭证） |

## 应用入口

- `EdqiuApplication` — 实际注册的 `Application`（创建 `AppContainer`、后台调度注册、启动期清理）
- `TwitterDownloaderApp` — Application 基类（下载引擎初始化与 16KB 页设备探测）
- `SplashActivity` — LAUNCHER，开屏（含跳过），随后进 `MainActivity`
- `MainActivity` — 单 Activity + Compose 导航宿主
- `capture/CaptureIntentActivity` — 分享面板 / 选中文本的外部入口

## 模块划分

```
app/src/main/java/com/ed/edqiu/
├── ui/           Compose 界面：screens / player / detail / list / history / backup /
│                  settings / onboarding / splash / authors / subscription / privacy /
│                  components / theme
├── data/         本地数据层：Room 双库、DataStore、repository、model、metadata、proxy、backup
├── backup/       WebDAV 引擎、凭证与同步相关实现（见 WEBDAV-SYNC.md）
├── service/      下载、目录扫描、查重、画质升级、订阅轮询、WebDAV 同步、应用内更新
├── background/   WorkManager 后台任务（同步 / 持久队列 / 收件箱备份 / 引擎自更新）
├── viewmodel/    ViewModel（经手动 ViewModelFactory 注入）
├── domain/       领域策略与推文链接 / ID 提取
├── downloader/   FXTwitter、Bluesky、第三方 API、视频源选型、媒体清单与引擎健康度
├── orchestrator/ 统一下载编排、任务状态与策略协调
├── capture/      分享 / 选中文本捕获、剪贴板解析、t.co 短链展开
├── log/          统一日志门面与敏感信息脱敏
├── navigation/   AppNavigation（页面路由）
├── di/           AppContainer（手写依赖容器）
└── provider/     跨应用媒体读取 Provider（同签名校验）
```

## 主要链路

**捕获 → 收件箱 → 下载 → 媒体库**

```
分享面板 / 选中文本 / 手动粘贴
        └─ capture ─→ data(db) 收件箱条目（含回收站、删除可撤销）
                        └─ downloader（X：FXTwitter / yt-dlp / 可选第三方 API 回退；
                           Bluesky：AppView 解析；下载前 VideoSourcePolicy 选源 / TweetMediaManifest 续传清单）
                                └─ service（下载 / 断点续传 / pHash 查重 / 画质升级）
                                        └─ 本地媒体 → ui/media（媒体库）→ ui/player（沉浸式播放器）

yt-dlp 引擎独立云控更新（与下载链路解耦）
        background/YtdlpEngineUpdateWorker（每日）或 设置页手动
                └─ service/YtdlpEngineUpdater（双通道拉取：代理直连 → gh-proxy 镜像）
                        └─ 校验 → 落位 → 真机试运行（--version）→ 失败回滚 + 仓库 LKG 清单回退
```

**网盘同步（WebDAV，2026-10 重构）**

```
CloudSyncPreferences（每网盘独立配置 cfg_{pid}_*，测试成功才保存）
        │
        ├─ 手动/自动：service/WebDavSyncService（双向同步：上传对账 + 下载回补）
        │       └── backup/provider/WebDavEngine（PROPFIND 对账 / PUT 断点续传 / Basic+Digest）
        ├─ 应用级运行器：WebDavManualSync（离开页面同步不中断）
        └─ 自动：background/WebDavAutoBackupWorker（WorkManager 周期任务）
```

服务商模板取自 `x_api_manifest.json:webdavPresets`，自定义入口保留在本地。可选端到端加密媒体同步默认关闭，发布级多设备验收状态见 [WEBDAV-SYNC.md](WEBDAV-SYNC.md)。

## 相关文档

- [CHANGELOG.md](CHANGELOG.md) — 版本历史
- [CLOUD_CONTROL.md](CLOUD_CONTROL.md) — 云控文件、TTL 与 flags 消费者
- [release-automation.md](release-automation.md) — 发版流程
- [webdav-cloud-backup-guide/](webdav-cloud-backup-guide/webdav-cloud-backup-guide.html) — WebDAV 备份图文指南
- [design/](design/) — 设计资产：图标源文件、液态玻璃原型（HTML）
- [archive/](archive/) — 历史文档（含早期包名时期的架构规划）
