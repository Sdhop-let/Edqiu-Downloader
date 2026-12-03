# 功能与代码映射审计报告（FEATURE_MATRIX）

> 审计子任务：任务书 1.2 节「功能与代码映射审计」
> 审计范围：原始基线为 2026-11-28 E-0.1.3；2026-12-04 按当前 E-0.1.5 主线补核下载、媒体库、播放器、COUI 与云控实现。本文不替代真机/服务商端到端验收。
> 模块：单模块 `:app`（Kotlin + Jetpack Compose + Room + WorkManager + Media3）
> 日期：2026-12-04（静态源码复核；未做本轮真机/端到端云盘验收）。首次基线于 2026-11-28 建立；具体未逐行核验项仍保留“未验证”标注。

---

## 1. 审计方法与范围

- **原始范围（2026-11-28）**：当时的 169 个 `.kt` 文件包结构与 10 项入口→数据/引擎调用链；2026-12-04 仅对本报告显式更新的下载、媒体库、播放器/主题、数据库与云控条目做增量复核，未声称重审全库。
- **方法**：先 `find` 列全包结构 → 按功能域读关键类全文（DownloadRepository / DownloaderClient / SavedLinkRepository / AppDatabase / EdqiuDatabase / DownloadQueueWorker / WebDavSyncService / PlayerViewModel / SubscriptionManager 等）→ `grep` 交叉验证（MediaScannerConnection、MediaStore、PictureInPicture、ClipboardManager、favorite、Room migration 等）。
- **铁律执行**：未读实现的判断一律降级为「部分实现/未验证」；文件名不作为实现证据。

## 2. 包结构总览与模块依赖图

```
com.ed.edqiu
├── 根            EdqiuApplication / TwitterDownloaderApp / MainActivity / SplashActivity
│                 DownloadIntentContract（跨 App 显式下载契约）
├── capture/      外部入口：CaptureIntentActivity、LinkCaptureCoordinator、
│                 ClipContentReader、TcoLinkResolver
├── ui/           Compose UI：list(收件箱) screens(媒体库/播放器/设置/我的)
│                 detail history authors subscription backup privacy player
│                 components(LiquidGlass 等 20+) theme anim navigation(AppNav) util
├── navigation/   AppNavigation（内层 NavHost + LiquidTabBar 底栏）
├── viewmodel/    DownloadViewModel、HistoryViewModel、PlayerViewModel（直构仓库型）
├── di/           AppContainer（手写 DI 容器）、EdqiuViewModelFactory
├── domain/       纯逻辑：TweetIdExtractor、PostUrlParser、BatchTweetUrlExtractor、
│                 FlagshipDetector
├── data/
│   ├── db/       EdqiuDatabase(xinvox.db v12)、SavedLinkDao、DeletedLinkHistoryDao、
│   │             Converters、model(SavedLink/DeletedLinkHistory)
│   ├── database/ AppDatabase(twitter_downloader.db v18)、媒体域与订阅 entities/DAOs、
│   │             包括 PlaybackProgressEntity/Dao
│   ├── repository/ SavedLinkRepository、DownloaderClient、DownloadRepository、
│   │             DownloadTaskBus、DownloadCancellation、DownloadRetryPolicy、
│   │             DownloadMonitor、HistoryRepository、LinkHistoryRepository、
│   │             SavedLinkRepository
│   ├── xapi/     XApiClient（GraphQL + 云控 manifest）、XTimelineDetector
│   ├── metadata/ MetadataFetcher(FXTwitter)、CoverStore、TweetMeta
│   ├── backup/   BackupCodec、BackupModels、HistoryBackupRepository（JSON 收件箱备份）
│   ├── preferences/ SettingsRepository、Cookie/Proxy/CloudSync/DownloadPath/Hidden… 
│   ├── proxy/    ProxyDetector、ProxyTester
│   └── model/    DownloadTask、DownloadStatus、LinkStatus、MediaFileTypes、ProxySettings
├── downloader/   InternalMediaDownloader(引擎一)、DownloadEngineHealth、
│                 BlueskyPostResolver(E-0.1.3)、ThirdPartyApiResolver(引擎三)、
│                 TweetMediaManifest、VideoSourcePolicy、DownloadLanes
├── service/      YoutubeDLService(引擎二)、YtdlpEngineUpdater、AppUpdateService、
│                 WebDavSyncService、WebDavManualSync、DownloadCloudSync、
│                 SubscriptionManager、DirectoryScanner、PhashService、
│                 MediaQualityUpgrader、PublishedAtBackfiller、SyncTaskControl
├── background/   WorkManager：DownloadQueue/Worker、DownloadSyncWorker、
│                 BackgroundSyncScheduler、HistoryBackupWorker/Scheduler、
│                 WebDavAutoBackupScheduler/Worker、YtdlpEngineUpdateWorker、
│                 MediaDimensionsBackfillWorker
├── backup/       WebDavEngine、http/HttpClient、model/BackupException
└── provider/     DownloadMediaProvider（signature 权限 ContentProvider）
```

**依赖方向（文字版 Mermaid graph）：**

```mermaid
graph TD
    UI[ui/ + viewmodel/ + navigation/] --> REPO[data/repository + data/backup]
    UI --> SVC[service/ DirectoryScanner PhashService MediaQualityUpgrader]
    CAP[capture/ + 根 Activity] --> REPO
    BG[background/ Workers] --> REPO
    BG --> SVC
    REPO --> ENGINE[downloader/ + service/YoutubeDLService + backup/WebDavEngine]
    REPO --> DB1[data/db EdqiuDatabase]
    REPO --> DB2[data/database AppDatabase]
    REPO --> XAPI[data/xapi]
    ENGINE --> XAPI
    SVC --> DB2
    XAPI --> CLOUD[远程云控 x_api_manifest.json]
    SVC --> CLOUD
    DB1 -.跨库直查.-> DB2
```

依赖基本单向（UI → Repository → DataSource）；反向穿透点见 §7 风险 1/3。

## 3. 下载链路时序图（主路径：收件箱手动下载 X 推文）

```mermaid
sequenceDiagram
    participant U as 用户/剪贴板/分享Intent
    participant LS as ListScreen/CaptureIntentActivity
    participant VM as ListViewModel
    participant CC as LinkCaptureCoordinator
    participant SR as SavedLinkRepository
    participant DB as EdqiuDatabase.savedLinkDao (xinvox.db)
    participant Q as DownloadQueue/Worker (WorkManager)
    participant DC as DownloaderClient
    participant H as DownloadEngineHealth
    participant E1 as InternalMediaDownloader (FXTwitter)
    participant E2 as YoutubeDLService (yt-dlp)
    participant E3 as ThirdPartyApiResolver
    participant BUS as DownloadTaskBus (内存)
    participant FS as 文件系统 + sidecar .meta.json
    participant LD as AppDatabase.downloadHistoryDao (媒体库)

    U->>LS: URL 文本
    LS->>VM: captureText(text)
    VM->>CC: capture()
    CC->>SR: capture(canonicalUrl)
    SR->>DB: insert(SavedLink PENDING)（冲突→Duplicate）
    SR-->>U: Added（元数据后台补全 MetadataFetcher/CoverStore）
    U->>LS: 点「下载」
    LS->>SR: requestDownload(tweetId, manual=true)
    SR->>LD: getByTweetId 查重（媒体库已有→AlreadyInLibrary 直接回写）
    SR->>Q: onDownloadRequested → enqueue（KEEP，唯一名 edqiu_dl_{id}）
    SR->>DC: launch(rawUrl, proxy, manual)
    DC->>BUS: add(pending_{tweetId} 占位)
    DC->>H: 熔断/亲和检查（manual 先清亲和）
    DC->>E1: downloadTweet()（FXTwitter 解析 + 分段并发下载）
    alt 成功
        E1->>FS: 落盘 {uploader}_{tweetId}_{n}_{kind}_{q}.{ext} + sidecar
        E1-->>DC: Downloaded(files)
    else 失败
        DC->>E2: ytdlpFallback()（proxy+cookie，进度→BUS）
        E2->>FS: 产物规约化重命名 + sidecar
        alt 仍失败
            DC->>E3: thirdPartyFallback()（默认关闭；配置后才启用）
        end
    end
    DC-->>SR: LaunchResult(Downloaded/Failed/Cancelled/TweetGone)
    SR->>DB: applyScanResult/markDownloadFailed(markDownloadCancelled/markTweetGone)
    SR->>Q: （失败）DownloadRetryPolicy.nextRetryAt 写 next_retry_at
    Note over Q: 进程被杀后 Worker 续跑：仅 PENDING 状态续跑，5 次封顶
```

## 4. 功能调用链（10 项）

### 4.1 URL 输入、剪贴板识别、分享 Intent、批量导入 —— **已实现**

| 入口 | 链路 | 证据 |
|---|---|---|
| 手动输入/粘贴框 | `ui/list/ListScreen.kt:146`（showPasteDialog）→ `ListViewModel.captureText`（`ui/list/ListViewModel.kt:96`）→ `capture/LinkCaptureCoordinator.capture:14` → `SavedLinkRepository.capture:139`（`TweetIdExtractor.canonicalUrlFromText` + `dao.insert`，`insertedRowId==-1`→Duplicate） | 全文已读 |
| 剪贴板识别 | `ListScreen.kt:155-174` `pasteFromClipboard`：`ClipboardManager.primaryClip` → `capture/ClipContentReader.readClipTexts`（多 ClipData 形态解析）→ `BatchTweetUrlExtractor.extractWithOriginals` 有链接即 `vm.captureText`，否则弹手输框预填 | 全文已读 |
| 分享 Intent | Manifest `CaptureIntentActivity` intent-filter：`ACTION_SEND`/`ACTION_PROCESS_TEXT`/`com.ed.Edqiu.action.DOWNLOAD_TWEET`（AndroidManifest.xml:104-121）→ `CaptureIntentActivity.onCreate`（`extractText`→`container.linkCaptureCoordinator`）→ 元数据等待 8s（`fetchMeta`，CaptureIntentActivity.kt:111） | 全文已读 |
| 跨 App 显式契约 | `DownloadIntentContract.extractUrl/normalizeUrl`（data 或 EXTRA_TWEET_URL，双 legacy extra，host 白名单 x.com/twitter.com） | 全文已读 |
| 批量导入 | `domain/BatchTweetUrlExtractor.extractWithOriginals:43`（status 正则 + 零宽字符清洗 + 8192 上限 + tweetId 去重）；`ListViewModel.kt:115-150` 多条循环 capture + 汇总反馈；t.co 短链由 `capture/TcoLinkResolver.expand` 网络兜底展开 | 已读 |

### 4.2 媒体 URL 解析和平台识别 —— **已实现**（IG 仅识别）

- **平台分派**：`domain/PostUrlParser.parse:37` → `PostRef.Tweet / BskyPost / Instagram`（`DownloaderClient.launch:82` 按类型分派；Instagram 返回 `Failed("Instagram 下载通道将在后续版本提供")`，`DownloaderClient.kt:85`——识别不下载，占位）。
- **X/Twitter**：`TweetIdExtractor`（严格 status 口径，canonical 化 `https://x.com/i/status/{id}`）；元数据 `data/metadata/MetadataFetcher.fetchFromTwitter`（FXTwitter）；下载解析 `InternalMediaDownloader.fetchTweetJson`（FXTwitter API，code=404→`TweetGoneException`）。
- **Bluesky（E-0.1.3）**：`downloader/BlueskyPostResolver.resolve:77` 两步 AppView（`app.bsky.actor.resolveHandle`→did，`app.bsky.feed.getPosts`→媒体清单）；`PostNotFoundException`=TweetGone 语义。AppView 根地址/媒体主机均云控（`XApiClient.bskyEndpoint` / `bskyMediaHosts`，`XApiClient.kt:62,70`）。
- **订阅线平台识别**：`service/SubscriptionManager`（twitter→`data/xapi/XTimelineDetector` X GraphQL guest+cookie 双通道；bluesky→公共 AppView；instagram→yt-dlp 用户页实验性）——`SubscriptionManager.kt:26-39` 注释与实现一致。

### 4.3 下载引擎选择、降级、重试、并发、取消、恢复 —— **已实现**

- **三层引擎链**：`data/repository/DownloaderClient.launchEngines:129`
  - 引擎一 `downloader/InternalMediaDownloader.downloadTweet:66`（FXTwitter 解析 → 最高码率 → 断点续传）；
  - 引擎二 `service/YoutubeDLService.downloadVideo:44`（yt-dlp + 代理 + Cookie，`ytdlpFallback` DownloaderClient.kt:529）；
  - 引擎三 `downloader/ThirdPartyApiResolver`（默认关闭，`ThirdPartyApiPreferences.isConfigured` 门控，DownloaderClient.kt:750）。
- **降级路由**：`HlsBetterSourceException` → yt-dlp 指定格式 → 失败再回退内部直下（DownloaderClient.kt:186-209，注释自证该异常 2026-11-20 后已无抛出点=死路径）；Bluesky 视频→yt-dlp HLS，图片→`InternalMediaDownloader.downloadFile` 直下 + `bskyMediaHosts` 候选序重试（DownloaderClient.kt:384-440）。
- **熔断/亲和**：`downloader/DownloadEngineHealth`（用户线 3 连败冷却 10min；订阅线只记推文亲和；`fromSkip` 全跳过不算真失败不烧 attemptCount——`launchEngines:146-151,290`）。
- **重试**：`DownloadRetryPolicy.nextRetryAt` 指数退避 + `SavedLinkRepository.retryDueDownloads:315`（`DownloadSyncWorker` 15min 周期触发，`background/BackgroundSyncScheduler.kt:31`）；DELETED 永久终态拦截（SavedLinkRepository.kt:185）；取消 `markDownloadCancelled` 不烧额度（SavedLinkRepository.kt:271-277）。
- **并发**：单文件 HLS 最多 8 路分片，直连 Range 下载最高 6 段（大文件）；每个完整媒体传输持有可取消进程级 semaphore，最多同时 2 个媒体传输。单推文媒体逐项顺序执行、不同推文共享 permit；队列/Worker 本身不是全局并发上限。见 `downloader/DownloadConcurrencyPolicy.kt` / `DownloadTransferGate.kt`。
- **取消**：`DownloadRepository.cancelDownload:43` → `DownloadCancellation.cancel`（任务级 + 推文级 `session_` 信号）→ `YoutubeDLService.cancelDownload:203`（`destroyProcessById`）→ `DownloadTaskBus.cancel`。
- **进程死亡恢复**：`SavedLinkRepository.onDownloadRequested` 钩子（AppContainer.kt:92 挂载）→ `background/DownloadQueue.enqueue:32`（唯一名 KEEP）→ `DownloadQueueWorker.doWork:85`（仅 PENDING 续跑，`viaQueue=true` 防自递归，5 次 runAttempt 封顶）。

### 4.4 下载任务持久化、通知、前台任务、进程死亡恢复 —— **已实现**（任务账本仅在内存，WorkManager 兜底持久化）

- **任务状态**：`data/repository/DownloadTaskBus`（内存 StateFlow）+ `data/repository/DownloadRepository.downloadTasks` → `viewmodel/DownloadViewModel.kt:31` collect → `ui/screens/DownloadScreen`。**download_tasks 表已删除**：`MIGRATION_16_17`（AppDatabase.kt:327）DROP，注释证实 DAO upsert/recoverInterruptedTasks 全程零调用（死层清理）。
- **持久化**：下载账本真实落点为 `xinvox.db.saved_links`（PENDING/FAILED + next_retry_at）+ WorkManager 队列。
- **前台**：无独立 Foreground Service；走 WorkManager `setForeground`——`DownloadQueueWorker.downloadForegroundInfo:63`（复用 `webdav_sync_progress` 渠道，FGS type dataSync，失败降级后台）；Manifest 声明 `SystemForegroundService` dataSync（AndroidManifest.xml:143-146）。
- **通知**：`POST_NOTIFICATIONS` 运行时申请、失败静默降级（AndroidManifest.xml:22-23 注释）。
- **恢复链**：进程恢复后 Worker 重跑 → `SavedLinkRepository.requestDownload(viaQueue=true)`；另有 `EdqiuApplication` 启动清理（孤儿 .part 7 天清理、cookie 残留清理，EdqiuApplication.kt:95-111）。

### 4.5 图片/视频文件命名、落盘、媒体扫描和系统媒体库访问 —— **已实现**（下载路径不主动触发系统媒体扫描）

- **命名规约**：引擎一直连 `{uploader}_{tweetId}_{mediaIndex}_{kind}_{quality}.{ext}`（`InternalMediaDownloader.kt:183 sanitize`）；yt-dlp 产物规约化重命名 `{uploader}_{tweetId}_{n}_video_best.mp4`（`DownloaderClient.kt:629` 规约名占用递增后缀防覆盖）；Bluesky `{handle}_{rkey}_{n}_{kind}_{q}.{ext}`（DownloaderClient.kt:421）。第三方兜底 `tpapi_{tweetId}_{n}.{ext}`。
- **落盘**：`getExternalFilesDir(DIRECTORY_DOWNLOADS)`（App 私有外部存储）+ sidecar `.meta.json` tmp+rename 原子写（DownloaderClient.kt:958-970；InternalMediaDownloader.writeSidecar）；`.part`/段文件断点续传。
- **媒体扫描**：**仅播放页「保存到相册」触发** `MediaScannerConnection.scanFile`（`ui/screens/PlayerScreen.kt:1856`，低版本分支）+ MediaStore.Images IS_PENDING 两段式（API29+，PlayerScreen.kt:1816-1829）。**下载主路径不调用系统媒体扫描**（写入 App 私有目录无需扫描；grep 全工程唯一命中点即 PlayerScreen）。
- **系统媒体库访问**：`MANAGE_EXTERNAL_STORAGE`（API30+ 所有文件访问）+ `WRITE_EXTERNAL_STORAGE`（≤29，legacy）+ 自定义下载目录 SAF `content://`（`data/preferences/DownloadPathPreferences`）；对外暴露 `provider/DownloadMediaProvider`（signature 权限 `com.ed.Edqiu.permission.READ_DOWNLOAD_MEDIA`，供旧包/本包互读，AndroidManifest.xml:124-129）。
- **媒体库重建**：`service/DirectoryScanner.scanAndRebuildHistory:33`（文件名正则 `(?<!\d)\d{11,25}(?!\\d)` 提 tweetId + sidecar 回填 publishedAt/作者信息 + dedupeByFilePath + yt-dlp 中间态过滤）。

### 4.6 媒体库查询、作者订阅、收藏、查重、过滤排序 —— **已实现**

- **媒体库查询/作品堆叠**：`HistoryViewModel` → Room-backed `MediaLibraryScreen`（视频/图片筛选、搜索、下载/发布时间排序）。帖子级堆叠仅按经验证的 X/Bsky 作品身份合并；未知导入记录保持单项；展开后回到原实体卡片，因此删除可逐项执行。`MediaLibraryGrouping.kt` 与 `MediaLibraryScreen.kt`。
- **作者订阅**：`service/SubscriptionManager`（AppDatabase.subscriptions；25min 轮询、每轮 3 作者、看门狗 15min 超时；失败原因 lastError/lastErrorAt 显式透出）→ `ui/subscription/SubscriptionViewModel` → 新作品仅 capture 进订阅线（origin=subscription，不自动下载）→ 用户点按 `requestDownload(manual=true)`（SubscriptionViewModel.kt:118）。订阅消息 `SubscriptionMessageEntity` 收纳箱。
- **收藏**：媒体实体存储 `isFavorite/favoritedAt`；媒体库提供收藏筛选、单条与批量收藏/取消收藏，Room 查询下推过滤（`DownloadHistoryEntity`、`MediaLibraryScreen`、`MediaLibRepository`）。
- **查重**：① 下载去重 `SavedLinkRepository.requestDownload:193-205`（PENDING 先查 `libraryDao.getByTweetId`，命中回写 DOWNLOADED 跳引擎链）；② pHash 视觉查重 `DownloadHistoryEntity.phash` + `HistoryViewModel.duplicateGroupList:35`（O(n²) 聚组迁入 VM Default 线程）+ `service/PhashService`（未逐行验证算法）。
- **过滤/排序**：媒体库见上；收件箱 `ListViewModel.sortOrder` + Filter.ALL/…（ListScreen.kt:135,144 rememberSaveable）；作者页 `ui/authors/AuthorsViewModel`（按作者聚合，未逐行验证数据源）。

### 4.7 播放器、播放队列、历史进度、画中画 —— **已实现**

- **播放器**：`viewmodel/PlayerViewModel`（Media3 `ExoPlayer.Builder`，`buildPlayer:107`；`PreloadConfiguration(8_000_000L)` 邻条预载；release/obtain 防 use-after-release；首帧回调 `onRenderedFirstFrame` 防黑屏闪烁）→ `ui/screens/PlayerScreen`（全屏 `requestedOrientation=SENSOR_LANDSCAPE` PlayerScreen.kt:1901）。
- **播放队列**：`_playerPlaylist` 会话快照（视频/图片分类型会话，PlayerViewModel.kt:63-68）+ `openPlayer(entryFilePath):177`（1.5s 库流超时 → minimalEntity 占位 + 10s 监听修补）。
- **历史进度**：`PlaybackProgressRepository` 读写 `playback_progress` 表，播放器恢复上次位置；短视频/接近开头/已完成播放按策略从头开始。
- **画中画**：设置可开关自动进入 PiP；`PlayerPip` 更新长宽比与 `autoEnterEnabled`，`MainActivity.onPictureInPictureModeChanged` 回传状态，PiP 时隐藏自定义控件。Android 13+ 为最低运行平台。
- **播放页附属**：图片「保存到相册」MediaStore 两段式（§4.5）；`ui/player/VideoFirstFrameCache`（Lru 首帧缓存）、`GlassPlayerControls/GlassImageViewerBar`。

### 4.8 WebDAV/云备份、同步冲突、删除传播、恢复 —— **已实现**（无删除传播：删除仅本地，同步不删远端）

- **双向同步**：`service/WebDavSyncService.syncDownloads`（薄门面 object）——上传：单次 PROPFIND 清单对账，远端缺失→`backup/provider/WebDavEngine.putResumable`（`.part` + PATCH 追加 + MOVE 原子落盘）；尺寸冲突→云端旧版 MOVE 改名 `.conflict-<ts>.ext` 保留再传本地版（WebDavSyncService.kt:79-97）；下载：本地不存在→GET Range 续传 `.edqiu-part`→rename；**本地文件永不被覆盖**。冲突改名失败时跳过该文件。
- **入口**：手动 `service/WebDavManualSync`；自动 `background/WebDavAutoBackupScheduler/Worker`（周期 N 天 + CONNECTED + BatteryNotLow，FGS dataSync，3 次重试封顶，WebDavAutoBackupScheduler.kt:22-147）；下载后联动 `service/DownloadCloudSync.syncAfterDownloads:21`（fire-and-forget）。队列级「同步情况详情」`SyncTaskControl` + `WebDavSyncQueue`（未逐行验证）。
- **删除传播**：**未实现双向删除传播**——同步只上传/下载文件不删除；本地删除走 `LinkHistoryRepository.archiveAndDelete`（回收站 `deleted_link_history`）+ `EdqiuApplication` 30 天清理（EdqiuApplication.kt:117-126）。
- **恢复**：① 媒体文件恢复 = 同步下载阶段补回本地；② 收件箱/回收站/订阅 JSON 备份：`data/backup/HistoryBackupRepository`（`BackupCodec.decodeAndValidate` 校验、restore REPLACE 模式前置快照 `savePreRestoreSnapshot`、`insertAllIgnoringConflicts` 忽略冲突、订阅跨库 INSERT OR IGNORE——HistoryBackupRepository.kt:58-90）+ `background/HistoryBackupWorker`（12h 节流，HistoryBackupWorker.kt:26）+ `HistoryBackupScheduler`；备份中心 UI `ui/backup/MediaBackupScreen/ViewModel`、同步历史 `CloudSyncPreferences.addSyncHistory`。

### 4.9 引擎/应用更新、下载清单验证和回滚 —— **已实现**

- **App 更新**：`service/AppUpdateService.checkForUpdate:46`（GitHub Releases latest → gh-proxy.com 镜像兜底 `RELEASES_LATEST_MIRROR_PREFIX:23`；语义化版本比较 `isNewerVersion`；取首个 .apk 资产直链 + 镜像直链 + releaseNotes）→ 安装走 `REQUEST_INSTALL_PACKAGES` + FileProvider。**App 级无自动回滚**（降级安装时 Room `fallbackToDestructiveMigrationOnDowngrade` 重建库，AppDatabase.kt:350 / EdqiuDatabase.kt:222）。
- **引擎更新**：`service/YtdlpEngineUpdater`（双通道 STABLE/NIGHTLY releases API + gh-proxy 镜像；**先装后验**：新二进制 `--version` 试运行，失败自动回滚 `.prev` + 当日黑名单；回退仓库静态 LKG 清单 `engine/ytdlp-manifest.json`，YtdlpEngineUpdater.kt:26-40）；zipapp 完整性校验（≥1MB + shebang/zip 头 + GitHub 元数据 size 精确一致，:38-39）。每日调度 `background/YtdlpEngineUpdateWorker`（KEEP 策略，EdqiuApplication.kt:114）。
- **自救热修**：三层真失败 → 每进程一次 `YoutubeDLService.updateYoutubeDL`（DownloaderClient.kt:277-287，16KB 页设备跳过），成功清全部熔断。
- **云控清单**：`x_api_manifest.json`（仓库 main 分支 raw，`XApiClient.MANIFEST_URL:73`，默认 7 天 queryId TTL，但云控轮询将含服务商预设的 manifest 自动刷新上限收敛为 2 分钟）——承载 X GraphQL queryId、`fxHosts`（FXTwitter 主机序）、`bskyEndpoint`、`bskyMediaHosts`，校验不过保留原值（XApiClient.kt:28-38）。

### 4.10 Liquid Glass UI、导航、主题、动画、无障碍设置 —— **已实现**（无障碍仅 ReduceMotion 一项）

- **Liquid Glass**：`ui/components/LiquidGlass.kt`（Kyant backdrop 库；`LocalAppBackdrop` 外层 + `LocalStageBackdrop` 舞台层双捕获链架构，防链内递归采样 SIGSEGV，LiquidGlass.kt:36-62）；`GlassSurface/LiquidTabBar/WallpaperLayer/CapsuleFeedback` 等 20+ 玻璃组件；壁纸热更新监听（EdqiuApplication.kt:129）。
- **导航**：双层结构——内层 `navigation/AppNavigation.kt`（NavHost + `LiquidTabBar` 底栏三 Tab：收件箱/媒体库/我的；Tab 转场动画 :137-145）；外层 `ui/navigation/AppNav.kt`（浮层路由 OVERLAY_DETAIL/SUBSCRIPTION/MEDIA_BACKUP 自绘跟手返回 :84-87）；入口 `SplashActivity` → `MainActivity`（双 Activity 均锁竖屏，AndroidManifest.xml:67-92）。
- **主题**：`ui/theme/` 提供独立 `ThemeStyle.CLASSIC/COUI` 与 `ThemeMode.SYSTEM/LIGHT/DARK`；COUI palette/shapes 通过 SettingsRepository 持久化，不覆盖字号/玻璃参数。
- **动画**：`ui/anim/Motion.kt`、`ui/util/ReduceMotion.rememberReduceMotion:17`（系统「减少动画」开启时过渡降级纯淡入淡出）。
- **无障碍**：系统“减少动画”会影响转场；本报告未做逐屏 TalkBack/contentDescription 专项验收，状态为**待专项审计**。

## 5. Room 数据库现状

| 库 | 文件名 | 版本 | exportSchema | Entity | DAO |
|---|---|---|---|---|---|
| `data/database/AppDatabase` | `twitter_downloader.db` | **v18** | false（无 schema json） | DownloadHistoryEntity、SubscriptionEntity、SubscriptionMessageEntity、MediaCollection/Tag/PlaybackProgress 等 | 多媒体域 DAO（含 playbackProgressDao） |
| `data/db/EdqiuDatabase` | `xinvox.db` | **v12** | true | SavedLink、DeletedLinkHistory | savedLinkDao、deletedLinkHistoryDao |

- **AppDatabase 迁移链**：`MIGRATION_1_2` … `MIGRATION_17_18` 全链注册（`AppDatabase.kt`）。v17→18 加媒体域合集/标签/收藏/回收站/播放进度等表；数据库无破坏性向前迁移，降级才允许重建。
- **EdqiuDatabase 迁移链**：`MIGRATION_1_2` … `MIGRATION_11_12`（EdqiuDatabase.kt:216-221）；schema json 已导出 `app/schemas/com.ed.edqiu.data.db.EdqiuDatabase/{2..12}.json`（实存验证）。v4 建 backup_ledger→v10 DROP（备份中心退役）。
- **跨库**：`AppDatabase.getInstance` 与 `EdqiuDatabase.getDatabase` 双单例；`SavedLinkRepository` 同时注入两库 DAO（AppContainer.kt:47-60）；JSON 备份 restore 跨两库（HistoryBackupRepository.kt:64-90，独立事务语义，注释自证）。

## 6. 功能矩阵总表

| # | 功能 | 状态 | 关键证据文件 | 备注 |
|---|---|---|---|---|
| 1 | URL 输入/剪贴板/分享 Intent/批量导入 | 已实现 | ListScreen.kt:155、ListViewModel.kt:96、CaptureIntentActivity.kt、DownloadIntentContract.kt、BatchTweetUrlExtractor.kt | 四入口全通，统一走 LinkCaptureCoordinator |
| 2 | 媒体解析与平台识别 | 已实现 | PostUrlParser.kt:37、InternalMediaDownloader.kt:66、BlueskyPostResolver.kt:77、XApiClient.kt | IG 识别但通道未实现（占位失败文案） |
| 3 | 引擎选择/降级/重试/并发/取消/恢复 | 已实现 | DownloaderClient.kt:129、DownloadEngineHealth、DownloadRetryPolicy、DownloadCancellation、DownloadQueueWorker.kt:85 | 三层链 + 熔断亲和 + fromSkip 语义完整 |
| 4 | 任务持久化/通知/前台/进程死亡恢复 | 已实现 | DownloadTaskBus、DownloadQueueWorker（FGS）、AppDatabase v17→18 | 任务账本在内存 + saved_links + WorkManager；无独立 Foreground Service |
| 5 | 文件命名/落盘/媒体扫描/系统媒体库 | 已实现 | InternalMediaDownloader.kt:183、DownloaderClient.kt:629、DirectoryScanner.kt:33、PlayerScreen.kt:1856 | 下载路径不触发系统媒体扫描（私有目录）；「保存到相册」才有 MediaStore/scanFile |
| 6 | 媒体库查询/订阅/收藏/查重/堆叠预览/逐项删除 | 已实现 | MediaLibraryScreen.kt、MediaLibraryGrouping.kt、HistoryViewModel.kt、SubscriptionManager.kt、MediaLibRepository.kt | 帖子身份严格分组；每个原始媒体仍独立操作；SHA-256/pHash 与下载去重 |
| 7 | 播放器/队列/跨会话进度/画中画 | 已实现 | PlayerViewModel.kt、PlaybackProgressRepository.kt、PlayerPip.kt、MainActivity.kt | Room 持久化播放位置；PiP 自动进入受设置控制 |
| 8 | WebDAV/云备份/冲突/删除传播/恢复 | 已实现（无删除传播） | WebDavSyncService.kt:79-97、WebDavEngine、WebDavAutoBackupScheduler.kt、HistoryBackupRepository.kt:58 | 冲突改名保留；本地永不覆盖；删除仅本地回收站 30 天 |
| 9 | 引擎/应用更新/清单验证/回滚 | 已实现 | AppUpdateService.kt:46、YtdlpEngineUpdater.kt:26-40、YtdlpEngineUpdateWorker、x_api_manifest.json | 引擎 LKG 回滚完整；App 无自动回滚（降级重建库） |
| 10 | Liquid Glass UI/导航/经典/COUI 主题/动画/无障碍 | 已实现（无障碍部分） | LiquidGlass.kt、AppNavigation.kt、AppNav.kt、ui/theme/Theme.kt、ReduceMotion.kt | CLASSIC/COUI 与深浅色分离持久化；无障碍专项仍需后续审计 |

计数：**已实现 10 项**（局部缺口：Instagram 下载通道、WebDAV 删除传播、无障碍深度；加密媒体同步仍需真机/多设备验收）。

## 7. 架构风险观察

1. **UI 层直接操作引擎与系统 API（层穿透）**：`ui/screens/PlayerScreen.kt:1856` 直接调 `MediaScannerConnection.scanFile` + MediaStore 插入；`viewmodel/DownloadViewModel.kt:25` 直接 `DownloadRepository(application)` 自建实例（绕过 AppContainer，Preferences 重复实例化）；同型 `HistoryViewModel.kt:22`、`PlayerViewModel.kt:54`。与 `di/EdqiuViewModelFactory` 的 when-else 手工工厂并存，DI 路径不一致。
2. **Repository 双向依赖 UI 状态模型**：数据层 `DownloaderClient`（repository 包）直接构造/更新 UI 任务模型 `DownloadTask` 并操作 `DownloadTaskBus`（DownloaderClient.kt:108-126,398-492），任务前缀语义（xinvox_/ytdlp_/tpapi_/bgimg_/pending_）散落在数据层，UI 聚合正则（`DownloadRepository.TASK_TWEET_ID:27`、InboxDownloadProgress）与之隐式耦合——改前缀必须跨层同步。
3. **Entity 直接当 UI 状态**：`PlayerUiState.currentVideo: DownloadHistoryEntity`（PlayerViewModel.kt:35）、`PlayerViewModel.videoList: StateFlow<List<DownloadHistoryEntity>>`——`data/database` 实体直达 Compose，无 UI 模型隔离。
4. **双库一致性靠补偿、无事务**：`SavedLinkRepository` 同时持有两库 DAO，下载去重/状态回写跨 `xinvox.db.saved_links` 与 `twitter_downloader.db.download_history`（SavedLinkRepository.kt:193-205,362-392），失败窗口依赖 `DownloadSyncWorker` 周期补偿（refreshStatuses）；JSON restore 跨库写「独立事务语义」（HistoryBackupRepository.kt:76-83 注释自证）。
5. **object 单例服务与实例混用、无接口抽象**：`YoutubeDLService/DirectoryScanner/SubscriptionManager/DownloadTaskBus/DownloadEngineHealth/WebDavSyncService` 全为 object；仓库层直接 import 具体类（DownloadRepository.kt:8 等），无接口隔离，单测替换困难。
6. **通知渠道复用语义混淆**：下载前台通知借用「网盘同步」渠道 `webdav_sync_progress`（DownloadQueueWorker.kt:56 注释自认复用），用户无法区分通知类别。
7. **全局明文流量放行**：`usesCleartextTraffic=true`（AndroidManifest.xml:51）为 WebDAV 局域网 http 让路，但对全 App 生效（含 FXTwitter/第三方 API 兜底）。
8. **占位/死路径残留**：`HlsBetterSourceException` 路由分支 2026-11-20 后无抛出点（DownloaderClient.kt:183-185 注释自证死路径）；`PostRef.Instagram` 恒返回硬编码失败（:85）。
9. **熔断/亲和状态全内存**：`DownloadEngineHealth` 为 object 内存态，进程重启即清零（配合 fromSkip/退避尚可接受，但多进程/意外杀进程场景冷却期丢失）。

## 8. 待验证项清单

1. `data/repository/DownloadMonitor`（监控目录扫描/t.co 与 sidecar 配对细节）——未逐行读。
2. `service/WebDavEngine` 的 PATCH/MOVE 兼容探测与 `HttpClient` 具体实现——仅读门面注释。
3. `service/PhashService` pHash 算法与 `MediaQualityUpgrader` 档位升级闸门——未逐行验证。
4. `downloader/ThirdPartyApiResolver` 端点协议（默认关闭，无真实配置样本）。
5. `ui/authors/AuthorsViewModel` 数据源（订阅表 or 媒体库聚合）——未读。
6. Room 迁移仅静态审读 SQL，未运行验证；AppDatabase `exportSchema=false` 无 schema 快照可比对。
7. `SyncTaskControl`/`WebDavSyncQueue` 队列级暂停/优先上传——未逐行读。
8. `app/src/test` 测试覆盖情况（本次未纳入范围）。
9. 收件箱「全部下载」批量并发上限（`requestDownloads` 串行 forEach，实际并发度=1 的用户体感）——行为已读，未见并发池。
