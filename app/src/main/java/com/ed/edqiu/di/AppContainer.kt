package com.ed.edqiu.di

import android.content.Context
import com.ed.edqiu.capture.LinkCaptureCoordinator
import com.ed.edqiu.data.backup.HistoryBackupRepository
import com.ed.edqiu.data.database.AppDatabase
import com.ed.edqiu.data.db.EdqiuDatabase
import com.ed.edqiu.data.metadata.MetadataFetcher
import com.ed.edqiu.data.preferences.CloudSyncPreferences
import com.ed.edqiu.data.preferences.ProxyPreferences
import com.ed.edqiu.data.preferences.SettingsRepository
import com.ed.edqiu.data.repository.DownloadMonitor
import com.ed.edqiu.data.repository.DownloadRepository
import com.ed.edqiu.data.repository.DownloaderClient
import com.ed.edqiu.data.repository.LinkHistoryRepository
import com.ed.edqiu.data.repository.SavedLinkRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * 轻量级依赖容器。集中构造数据库、仓库与单例服务，
 * 在 Application.onCreate 中实例化一次，全局复用。
 */
class AppContainer(context: Context) {

    /**
     * 应用级 IO 协程作用域（SupervisorJob，单点失败不拖垮整个 App）。
     * 供 [BackupEngine] 节流落盘 / 后台异步任务共用；生命周期与 Application 同步，不在 onTerminate 时取消（进程杀自然清理）。
     */
    val globalIoScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val database: EdqiuDatabase = EdqiuDatabase.getDatabase(context)

    // 阶段4 v18（2026-11-28）：媒体域数据库（twitter_downloader.db）装配点——
    // 媒体库/收藏/合集/标签/播放进度/回收站 DAO 统一从本容器取用
    val appDatabase: com.ed.edqiu.data.database.AppDatabase =
        com.ed.edqiu.data.database.AppDatabase.getInstance(context)

    val mediaCollectionDao get() = appDatabase.mediaCollectionDao()

    val mediaTagDao get() = appDatabase.mediaTagDao()

    val playbackProgressDao get() = appDatabase.playbackProgressDao()

    val deletedMediaDao get() = appDatabase.deletedMediaDao()

    /** 阶段4 S3/S5（2026-11-28）：媒体资源管理中心仓库（合集/标签/批量/回收站）。 */
    val mediaLibRepository: com.ed.edqiu.data.repository.MediaLibRepository by lazy {
        com.ed.edqiu.data.repository.MediaLibRepository(context.applicationContext)
    }

    /** 波1（2026-11-28）：播放进度持久化仓库（playback_progress 表节流写/恢复读）。 */
    val playbackProgressRepository: com.ed.edqiu.data.repository.PlaybackProgressRepository by lazy {
        com.ed.edqiu.data.repository.PlaybackProgressRepository(context.applicationContext)
    }

    /** 波2（2026-11-29）：相册保存仓库（图片会话「保存到相册」MediaStore/MediaScanner 下沉）。 */
    val gallerySaver: com.ed.edqiu.data.repository.GallerySaver by lazy {
        com.ed.edqiu.data.repository.GallerySaver(context.applicationContext)
    }

    private val metadataFetcher: MetadataFetcher = MetadataFetcher(context.applicationContext)

    private val downloadMonitor: DownloadMonitor = DownloadMonitor(context)

    val downloadRepository: DownloadRepository = DownloadRepository(context.applicationContext)

    // ================= 阶段 2 步骤⑥：统一下载编排中心装配（唯一切换点） =================
    // 回滚方式：revert 步骤⑥提交（orchestrator 与引擎 Adapter 与旧链完全解耦）。
    private val orchestratorInternalDownloader =
        com.ed.edqiu.downloader.InternalMediaDownloader(context.applicationContext)

    // ytdlp 引擎单实例：X 链与 bsky 视频路共享（进程取消/进度身份一致）
    private val ytdlpEngine = com.ed.edqiu.orchestrator.adapters.YtdlpEngine(
        context.applicationContext,
        orchestratorInternalDownloader,
    )

    /** 下载编排中心（诊断 UI 直接消费：observeAll/observeTask/engines/resolvers）。 */
    val downloadOrchestrator: com.ed.edqiu.orchestrator.DefaultDownloadOrchestrator =
        com.ed.edqiu.orchestrator.DefaultDownloadOrchestrator(
            engines = listOf(
                com.ed.edqiu.orchestrator.adapters.FxtwitterEngine(orchestratorInternalDownloader),
                ytdlpEngine,
                com.ed.edqiu.orchestrator.adapters.ThirdPartyEngine(
                    context.applicationContext,
                    orchestratorInternalDownloader,
                ),
                com.ed.edqiu.orchestrator.adapters.BskyDownloadEngine(
                    context.applicationContext,
                    orchestratorInternalDownloader,
                    ytdlpEngine,
                ),
            ),
            resolvers = listOf(
                com.ed.edqiu.orchestrator.adapters.XPlatformResolver(),
                com.ed.edqiu.orchestrator.adapters.BskyPlatformResolver(),
            ),
            scope = globalIoScope,
            // P0-2 自救热修（旧 DownloaderClient.kt:277-287 逐条对齐）：每进程一次、
            // 16KB 内存页设备跳过（ffmpeg 依赖库 4KB 对齐问题，更新必败）；成功清空全部熔断。
            // 注意 shouldAttemptSelfHeal 的 AtomicBoolean 在编排层判定处已被消费（时序与旧一致）。
            selfHeal = {
                val appContext = context.applicationContext
                if ((appContext as? com.ed.edqiu.TwitterDownloaderApp)?.is16kPageDevice == true) {
                    com.ed.edqiu.log.EdqiuLog.i("DownloaderClient", "16KB 页设备跳过 yt-dlp self-heal")
                } else {
                    runCatching { com.ed.edqiu.service.YoutubeDLService.updateYoutubeDL(appContext) }
                        .onSuccess {
                            com.ed.edqiu.downloader.DownloadEngineHealth.clearAll()
                            com.ed.edqiu.log.EdqiuLog.i("DownloaderClient", "yt-dlp self-heal updated OK, breakers cleared")
                        }
                        .onFailure { com.ed.edqiu.log.EdqiuLog.w("DownloaderClient", "yt-dlp self-heal failed", it) }
                }
            },
        )

    private val downloaderClient: DownloaderClient =
        DownloaderClient(context.applicationContext, downloadOrchestrator)

    val linkHistoryRepository: LinkHistoryRepository =
        LinkHistoryRepository(
            database = database,
            savedLinkDao = database.savedLinkDao(),
            historyDao = database.deletedLinkHistoryDao()
        )

    val savedLinkRepository: SavedLinkRepository =
        SavedLinkRepository(
            dao = database.savedLinkDao(),
            downloadMonitor = downloadMonitor,
            metadataFetcher = metadataFetcher,
            downloaderClient = downloaderClient,
            linkHistoryRepository = linkHistoryRepository,
            metadataScope = globalIoScope,
            // 2026-09-30 v1.6.8：启用封面本地落盘——分享保存当场存预览图，
            // 收件箱/媒体库免二次联网同步（离线可见封面）
            appContext = context.applicationContext,
            // 2026-10-21 下载去重：媒体库已有同推文文件时跳过重复下载
            libraryDao = appDatabase.downloadHistoryDao()
        )

    val historyBackupRepository: HistoryBackupRepository =
        HistoryBackupRepository(
            context = context.applicationContext,
            database = database,
            savedLinkDao = database.savedLinkDao(),
            historyDao = database.deletedLinkHistoryDao()
        )

    // 阶段 6（2026-11-29）：加密备份 + 恢复向导编排（Manifest 版本化 / AES-GCM / tombstone）
    val encryptedBackupManager: com.ed.edqiu.backup.recovery.EncryptedBackupManager by lazy {
        com.ed.edqiu.backup.recovery.EncryptedBackupManager(
            context = context.applicationContext,
            historyBackupRepository = historyBackupRepository,
            deletedMediaDao = appDatabase.deletedMediaDao(),
        )
    }

    val linkCaptureCoordinator: LinkCaptureCoordinator =
        LinkCaptureCoordinator(savedLinkRepository)

    val settingsRepository: SettingsRepository = SettingsRepository(context)

    /** 独立下载器（Direct/yt-dlp）活跃任务的持久化仓库，供启动恢复与后台 Worker 使用。 */

    // ================= 网盘备份 → 2026-10 整体移除 =================
    // 备份中心（BackupEngine 队列 / 多网盘适配器 / 账本 / 任务存储）随功能删除；
    // WebDAV 同步链路（WebDavSyncService + WebDavEngine + CloudSyncPreferences）
    // 直接对账远端，幂等不再依赖账本。
    //
    // 2026-10-17：预下载功能整体退役（自动攒批是订阅/手动之外的第三条下载路径，
    // 曾打满全局熔断器误伤手动下载；保留价值仅剩"省一次点击"）。下载后的网盘联动
    // 保留在 service/DownloadCloudSync。
    val proxyPreferences: ProxyPreferences =
        ProxyPreferences(context.applicationContext)
    val cloudSyncPreferences: CloudSyncPreferences =
        CloudSyncPreferences(context.applicationContext)
    init {
        // P0-4 持久队列挂载（2026-09-15）：每次请求下载 → 登记 WorkManager 唯一任务，
        // 下载中途进程被杀后由 Worker 在进程恢复时自动续跑（不改变收件箱手动模式语义）
        savedLinkRepository.onDownloadRequested = { tweetId ->
            com.ed.edqiu.background.DownloadQueue.enqueue(context.applicationContext, listOf(tweetId))
        }
        // P2-1 作者订阅轮询（2026-09-15 批次4）：挂载在应用级 IO 作用域，幂等启动
        com.ed.edqiu.service.SubscriptionManager.start(context.applicationContext, globalIoScope)
        // 阶段4 S5（2026-11-28）：媒体回收站 30 天清理周期 Worker（KEEP 幂等，每日一跑）
        com.ed.edqiu.background.TrashCleanupWorker.ensureScheduled(context.applicationContext)
        // 阶段4 S6（2026-11-28）：SHA-256/pHash 内容指纹补算周期 Worker
        //（12h，KEEP 幂等，电量/存储不低约束；每轮 ≤20 条，流式不整载）
        com.ed.edqiu.background.HashComputeWorker.ensureScheduled(context.applicationContext)
    }
}
