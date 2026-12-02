package com.ed.edqiu.data.repository

import com.ed.edqiu.data.db.SavedLinkDao
import com.ed.edqiu.data.metadata.CoverStore
import com.ed.edqiu.data.metadata.MetadataFetcher
import com.ed.edqiu.data.metadata.TweetMeta
import android.content.Context
import android.util.Log
import com.ed.edqiu.data.model.LinkStatus
import com.ed.edqiu.data.model.ProxySettings
import com.ed.edqiu.data.model.SavedLink
import com.ed.edqiu.downloader.DownloadLanes
import com.ed.edqiu.domain.TweetIdExtractor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class SavedLinkRepository(
    private val dao: SavedLinkDao,
    private val downloadMonitor: DownloadMonitor,
    private val metadataFetcher: MetadataFetcher,
    private val downloaderClient: DownloaderClient,
    private val linkHistoryRepository: LinkHistoryRepository,
    private val metadataScope: CoroutineScope? = null,
    /** 传入时启用封面本地落盘（分享保存当场存预览图，v1.6.8）；null = 关闭（测试兜底）。 */
    private val appContext: Context? = null,
    /**
     * 媒体库（download_history）DAO：下载前去重比对用（2026-10-21）。
     * 与 saved_links 分属两个库（AppDatabase vs EdqiuDatabase），故单独注入。
     */
    private val libraryDao: com.ed.edqiu.data.database.DownloadHistoryDao? = null
) {

    fun observeAll(): Flow<List<SavedLink>> = dao.observeAll()

    fun observeUserPendingCount(): Flow<Int> = dao.observeUserPendingCount()

    /**
     * 收件箱列表（2026-10-21 双线隔离修复）：只含用户线（分享/手动捕获）。
     * 订阅线作品（origin=subscription）归「作品订阅」页，不再混入收件箱。
     */
    fun observeUserLinks(): Flow<List<SavedLink>> = dao.observeUserLinks()

    /** 上次离开（since 之后）订阅线捕获的新作品数（进软件胶囊提示用）。 */
    suspend fun countNewSubscriptionSince(since: Long): Int = dao.countNewSubscriptionSince(since)

    /** 当前 PENDING + 指定来源线的 tweetId（收件箱「全部下载」只取 user 线，双线隔离）。 */
    suspend fun pendingTweetIds(origin: String): List<String> =
        dao.getTweetIdsByStatusAndOrigin(LinkStatus.PENDING, origin)

    suspend fun getByTweetId(tweetId: String): SavedLink? = dao.getByTweetId(tweetId)

    sealed interface CaptureResult {
        /** 入库成功，携带 tweetId 供调用方继续拉取作者元数据。 */
        data class Added(val tweetId: String) : CaptureResult
        data object Duplicate : CaptureResult
        data object Invalid : CaptureResult
    }

    sealed interface DownloadRequestResult {
        data object Launched : DownloadRequestResult
        data object Downloaded : DownloadRequestResult
        data object AlreadyDownloaded : DownloadRequestResult
        data object Missing : DownloadRequestResult
        /** 推文已不存在（被删/私密/未公开）——已标记 DELETED，永久失败。 */
        data object Gone : DownloadRequestResult

        /**
         * 用户主动取消（2026-11-21 审计修复）：非成功非失败——DB 记 FAILED +
         * 「已取消」+ next_retry_at=NULL（不烧 attemptCount、不自动复活）。
         */
        data object Cancelled : DownloadRequestResult

        /**
         * 媒体库已有同推文文件（2026-10-21 下载去重）：订阅/收件箱点下载前比对
         * download_history——命中即回写 saved_links 为 DOWNLOADED 并跳过引擎链，
         * 不重复下载同一条作品。
         */
        data class AlreadyInLibrary(val filePath: String) : DownloadRequestResult

        data class Failed(
            val reason: String,
            val nextRetryAt: Long?
        ) : DownloadRequestResult
    }

    data class BatchDownloadResult(
        val launched: Int,
        val failed: Int,
        val skipped: Int
    )

    // 2026-10 整改：全局下载互斥改为按推文粒度——retryDueDownloads 串行重试时，
    // 用户手动下载另一条推文不再排队数分钟；同一推文的并发请求仍串行（attemptCount 一致性）
    private val downloadMutexes = java.util.concurrent.ConcurrentHashMap<String, Mutex>()

    /**
     * 元数据抓取单飞（P3 审计修复 2026-11-21）：capture 的后台补全与
     * CaptureIntentActivity 的 fetchMetadata 会并发跑同一 tweetId——双倍 fxtwitter
     * 请求 + CoverStore 全局锁串行挤占 8s 等待窗口。在飞的 tweetId 直接跳过。
     */
    private val metadataInFlight = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private suspend fun fetchAndApplyMetadataOnce(tweetId: String): Boolean {
        if (!metadataInFlight.add(tweetId)) return true
        try {
            return fetchAndApplyMetadata(tweetId)
        } finally {
            metadataInFlight.remove(tweetId)
        }
    }

    /**
     * 应用内代理设置（P3 审计修复 2026-11-21）：供无 Context 的调用方读取用户代理
     * （ListViewModel 的 t.co 展开兜底等——t.co 与 X 同域，直连恒死）。
     */
    fun currentProxy(): ProxySettings? =
        appContext?.let { ctx ->
            com.ed.edqiu.data.preferences.ProxyPreferences(ctx)
                .getProxySettings().takeIf { it.enabled }
        }

    private fun mutexFor(tweetId: String): Mutex = downloadMutexes.getOrPut(tweetId) {
        // P3 审计修复（2026-11-21）：不做清理——旧实现超限时 tryLock 探测移除未持有的
        // mutex，与 getOrPut 存在竞态（协程 A 拿到 M1 尚未 withLock 时清理线程 tryLock
        // 成功并移除，A 随后锁上已出表的 M1，后续请求新建 M2 → 两协程同进临界区，
        // attemptCount 一致性保证失效）。每条 Mutex 对象仅几十字节，常驻可接受。
        Mutex()
    }

    /**
     * 下载请求登记回调（2026-09-15 P0-4 持久队列挂载点）：
     * 每次 [requestDownload] 执行时把任务登记进 WorkManager 持久队列，
     * 进程被杀后由 Worker 自动续跑。由 AppContainer 挂载到 DownloadQueue.enqueue。
     */
    var onDownloadRequested: ((String) -> Unit)? = null

    suspend fun capture(text: String, origin: String = SavedLink.ORIGIN_USER): CaptureResult {
        val canonicalUrl = TweetIdExtractor.canonicalUrlFromText(text)
            ?: return CaptureResult.Invalid
        val tweetId = TweetIdExtractor.fromUrl(canonicalUrl)
            ?: return CaptureResult.Invalid

        val insertedRowId = dao.insert(
            SavedLink(
                tweetId = tweetId,
                rawUrl = canonicalUrl,
                savedAt = System.currentTimeMillis(),
                origin = origin
            )
        )
        if (insertedRowId == -1L) return CaptureResult.Duplicate

        // 元数据抓取不阻塞捕获返回：后台异步补全（修复分享保存时前台卡顿）
        val scope = metadataScope
        if (scope != null) {
            scope.launch { fetchAndApplyMetadataOnce(tweetId) }
        } else {
            fetchAndApplyMetadataOnce(tweetId)
        }
        return CaptureResult.Added(tweetId)
    }

    /**
     * 拉取并落库单条推文的作者/文案/封面元数据。
     * @return 是否成功获取到元数据（供捕获结果页的「重试」判断）
     */
    suspend fun fetchMetadata(tweetId: String): Boolean =
        dao.getByTweetId(tweetId)?.let { fetchAndApplyMetadataOnce(tweetId) } ?: false

    suspend fun requestDownload(
        tweetId: String,
        manual: Boolean = false,
        proxy: ProxySettings? = null,
        /** Worker 续跑路径传 true：不再触发登记钩子（避免自我递归）。 */
        viaQueue: Boolean = false
    ): DownloadRequestResult = mutexFor(tweetId).withLock {
        var link = dao.getByTweetId(tweetId) ?: return DownloadRequestResult.Missing
        if (link.status == LinkStatus.DOWNLOADED) {
            return DownloadRequestResult.AlreadyDownloaded
        }
        // 2026-10 整改：DELETED（推文不存在）是永久终态——旧实现不拦截，手动重试/Worker 续跑
        // 会再跑一遍三层引擎链（纯浪费），失败后还会把 DELETED 复活成 FAILED 重新进入自动重试轮询
        if (link.status == LinkStatus.DELETED) {
            return DownloadRequestResult.Gone
        }

        // 2026-10-21 下载去重（作品订阅 / 收件箱 × 媒体库）：PENDING 条目若媒体库已有同推文
        // 文件（历史直接下载、备份恢复后 saved_links 丢状态、重复捕获），直接回写 DOWNLOADED
        // 并跳过三层引擎链——不重复下载同一条作品。FAILED 不拦：上次可能只下到部分媒体
        // 索引（多图推文 _1/_2/...），重试需要补齐剩余文件。
        if (link.status == LinkStatus.PENDING) {
            val existing = libraryDao?.getByTweetId(tweetId, tweetId)
            if (existing != null) {
                dao.applyScanResult(
                    tweetId = tweetId,
                    status = LinkStatus.DOWNLOADED,
                    filePath = existing.filePath,
                    downloadedAt = existing.completedAt,
                    publishedAt = existing.publishedAt
                )
                return DownloadRequestResult.AlreadyInLibrary(existing.filePath)
            }
        }

        if (manual && link.attemptCount >= DownloadRetryPolicy.MAX_ATTEMPTS) {
            dao.resetFailures(listOf(tweetId))
            link = dao.getByTweetId(tweetId) ?: return DownloadRequestResult.Missing
        }

        // P0-4：登记进 WorkManager 持久队列（幂等 KEEP）——执行中途进程被杀也能续跑
        if (!viaQueue) onDownloadRequested?.invoke(tweetId)

        // 2026-11-21 审计修复：会话起点统一回收上次下载残留的取消标记（session_/任务 id）。
        // 此前 xinvox_/bgimg_ 任务从不注销——取消一次后同推文每次重试都秒命中残留标记
        // 自取消，直到进程重启。per-tweet 互斥保证这里串行，cancelDownload 写入的活跃
        // 标记只属于当前会话，跨会话残留由这里清除。
        DownloadCancellation.clearTweet(tweetId)

        val now = System.currentTimeMillis()
        val attemptNumber = link.attemptCount + 1
        // 双线隔离（2026-10-17）：用户下载进行中→置位车道信号，订阅线队列让位；
        // manual 同时决定引擎失败是否记全局熔断（见 DownloaderClient）
        if (manual) DownloadLanes.enterUserDownload()
        return try {
            when (val result = downloaderClient.launch(link.rawUrl, proxy, manual)) {
            DownloaderClient.LaunchResult.LaunchedExternal -> {
                dao.markDownloadDispatched(tweetId, now)
                DownloadRequestResult.Launched
            }
            is DownloaderClient.LaunchResult.Downloaded -> {
                val first = result.files.first()
                dao.applyScanResult(
                    tweetId = tweetId,
                    status = LinkStatus.DOWNLOADED,
                    filePath = first.filePath,
                    downloadedAt = first.downloadedAt,
                    publishedAt = first.publishedAt
                )
                dao.applyMeta(
                    tweetId = tweetId,
                    authorId = first.authorId ?: link.authorId,
                    authorName = first.authorName ?: link.authorName,
                    caption = first.caption ?: link.caption,
                    thumbnailUrl = first.thumbnailUrl ?: link.thumbnailUrl,
                    avatarUrl = link.avatarUrl,
                    authorBio = link.authorBio
                )
                DownloadRequestResult.Downloaded
            }
            is DownloaderClient.LaunchResult.Failed -> {
                if (result.fromSkip) {
                    // 2026-11-11 断网死锁修复：本轮没有任何引擎真正执行（熔断/亲和全跳过）
                    // ——不算真实失败，不烧 attemptCount、不推进退避；条目保持 FAILED +
                    // 原 next_retry_at，下一轮 retryDueDownloads 继续捞起真探。
                    dao.markDownloadSkipped(tweetId, now, result.reason)
                    DownloadRequestResult.Failed(result.reason, null)
                } else {
                    val nextRetryAt = DownloadRetryPolicy.nextRetryAt(attemptNumber, now)
                    dao.markDownloadFailed(
                        tweetId = tweetId,
                        attemptCount = attemptNumber,
                        attemptedAt = now,
                        error = result.reason,
                        nextRetryAt = nextRetryAt
                    )
                    DownloadRequestResult.Failed(result.reason, nextRetryAt)
                }
            }
            DownloaderClient.LaunchResult.Cancelled -> {
                // 2026-11-21 审计修复：取消不是失败——不烧 attemptCount、不设
                // next_retry_at（NULL 不会被 retryDueDownloads 捞起），手动重试仍可用。
                // 旧实现记 FAILED + 30s 自动重试，把用户刚取消的下载静默复活。
                dao.markDownloadCancelled(tweetId, now, "已取消")
                DownloadRequestResult.Cancelled
            }
            DownloaderClient.LaunchResult.TweetGone -> {
                dao.markTweetGone(tweetId, now)
                DownloadRequestResult.Gone
            }
            }
        } finally {
            if (manual) DownloadLanes.exitUserDownload()
        }
    }

    suspend fun requestDownloads(
        tweetIds: Collection<String>,
        proxy: ProxySettings? = null,
        /** false = 系统/后台线（自动预下载）——失败不记全局熔断；true = 用户线（手动批量）。 */
        manual: Boolean = true,
    ): BatchDownloadResult {
        var launched = 0
        var failed = 0
        var skipped = 0

        tweetIds.distinct().forEach { tweetId ->
            when (requestDownload(tweetId, manual = manual, proxy = proxy)) {
                DownloadRequestResult.Launched,
                DownloadRequestResult.Downloaded -> launched++
                is DownloadRequestResult.Failed -> failed++
                DownloadRequestResult.AlreadyDownloaded,
                // 2026-10-21 去重命中算跳过（媒体库已有文件）
                is DownloadRequestResult.AlreadyInLibrary,
                DownloadRequestResult.Missing,
                // 2026-11-21：用户取消计入跳过（非失败，不进失败弹窗统计）
                DownloadRequestResult.Cancelled,
                DownloadRequestResult.Gone -> skipped++
            }
        }
        return BatchDownloadResult(launched, failed, skipped)
    }

    suspend fun retryDueDownloads(now: Long = System.currentTimeMillis()): Int {
        val failures = dao.getRetryableFailures(now, DownloadRetryPolicy.MAX_ATTEMPTS)
            // 双线隔离（2026-10-17）：订阅来源的失败重试归订阅线自己管（独立退避 5min/15min），
            // 不混入全局重试风暴（DownloadSyncWorker/收件箱刷新每轮都抽它）
            .filter { it.origin != SavedLink.ORIGIN_SUBSCRIPTION }
        var launched = 0
        failures.forEach { link ->
            val result = requestDownload(link.tweetId)
            if (result == DownloadRequestResult.Launched || result == DownloadRequestResult.Downloaded) launched++
        }
        return launched
    }

    suspend fun refreshStatuses(monitorUri: String?) {
        val scanned = when (val result = downloadMonitor.scan(monitorUri)) {
            is DownloadMonitor.ScanResult.Success -> result.items
            is DownloadMonitor.ScanResult.Failure -> return
        }
        val all = dao.observeAll().first()

        all.forEach { link ->
            val item = scanned[link.tweetId]
            if (item != null) {
                dao.applyScanResult(
                    tweetId = link.tweetId,
                    status = LinkStatus.DOWNLOADED,
                    filePath = item.filePath,
                    downloadedAt = item.foundAt,
                    publishedAt = item.publishedAt
                )
                if (link.authorId == null || link.caption == null || link.avatarUrl == null) {
                    dao.applyMeta(
                        tweetId = link.tweetId,
                        authorId = item.authorId ?: link.authorId,
                        authorName = item.authorName ?: link.authorName,
                        caption = item.caption ?: link.caption,
                        thumbnailUrl = item.thumbnailUrl ?: link.thumbnailUrl,
                        avatarUrl = link.avatarUrl,
                        authorBio = link.authorBio
                    )
                }
            } else if (link.status == LinkStatus.DOWNLOADED) {
                // 2026-10-22 修复「已下载被降回未下载」：降级前先查媒体库——
                // 监控目录未配置/未覆盖实际下载目录时 scan 天然扫不到，
                // 旧实现直接把 DOWNLOADED 降回 PENDING（文件明明在媒体库），
                // 造成「下载完不显示完成/状态漂移/媒体库有文件收件箱却未下载」。
                // 媒体库有该推文文件 → 保持 DOWNLOADED 并回写媒体库路径；两侧都无 → 才降级。
                val inLibrary = libraryDao?.getByTweetId(link.tweetId, link.tweetId)
                if (inLibrary != null) {
                    dao.applyScanResult(
                        tweetId = link.tweetId,
                        status = LinkStatus.DOWNLOADED,
                        filePath = inLibrary.filePath,
                        downloadedAt = inLibrary.completedAt,
                        publishedAt = inLibrary.publishedAt
                    )
                } else {
                    dao.applyScanResult(
                        tweetId = link.tweetId,
                        status = LinkStatus.PENDING,
                        filePath = null,
                        downloadedAt = null
                    )
                }
            } else if (link.status == LinkStatus.PENDING) {
                // 2026-10-22：PENDING 但媒体库已有同推文文件（历史下载/备份恢复丢状态/
                // 状态被旧版误降级）——每轮同步自动回写 DOWNLOADED，不再等用户点下载才纠正
                val inLibrary = libraryDao?.getByTweetId(link.tweetId, link.tweetId)
                if (inLibrary != null) {
                    dao.applyScanResult(
                        tweetId = link.tweetId,
                        status = LinkStatus.DOWNLOADED,
                        filePath = inLibrary.filePath,
                        downloadedAt = inLibrary.completedAt,
                        publishedAt = inLibrary.publishedAt
                    )
                }
            }
        }
    }

    /**
     * 扫描用户自定义或内置监控目录，把磁盘上已有、但收件箱尚未收录的已下载媒体
     * 以 DOWNLOADED 状态导入收件箱。
     * 仅导入文件名或 sidecar .meta.json 中能识别出 tweet ID 的文件，
     * 无法归属到推文的文件仍由媒体库/下载历史（DirectoryScanner）管理。
     *
     * @return 新导入的收件箱条目数
     */
    suspend fun importScannedDownloads(monitorUri: String?): Int {
        val scanned = downloadMonitor.scanMonitorAndDownloadDirs(monitorUri)
        // 2026-10 P1 整改：排除已进回收站的推文——旧实现删除的条目（文件保留在磁盘）
        // 会被下一轮扫描以 DOWNLOADED 重新插回收件箱，自动"复活"
        val deletedIds = linkHistoryRepository.deletedTweetIds().toHashSet()
        var imported = 0
        val insertedTweetIds = mutableListOf<String>()
        scanned.values.forEach { item ->
            if (dao.exists(item.tweetId)) return@forEach
            if (item.tweetId in deletedIds) return@forEach
            val insertedRowId = dao.insert(
                SavedLink(
                    tweetId = item.tweetId,
                    rawUrl = "https://x.com/i/status/${item.tweetId}",
                    authorId = item.authorId,
                    authorName = item.authorName,
                    caption = item.caption,
                    thumbnailUrl = item.thumbnailUrl,
                    savedAt = item.foundAt,
                    status = LinkStatus.DOWNLOADED,
                    filePath = item.filePath,
                    downloadedAt = item.foundAt,
                    publishedAt = item.publishedAt
                )
            )
            if (insertedRowId != -1L) {
                imported++
                insertedTweetIds += item.tweetId
            }
        }
        // P3 审计修复（2026-11-21）：插入与删除的竞态复查——exists/deletedIds 快照之后、
        // insert 之前用户删除该推文的窗口会把已删链接复活（违反「防删除复活」铁律）。
        // 插入后按最新回收站记录复查一次，命中即撤（收窄至批次级，窗口远小于逐条间隙）。
        if (insertedTweetIds.isNotEmpty()) {
            val latestDeleted = linkHistoryRepository.deletedTweetIds().toHashSet()
            val resurrected = insertedTweetIds.filter { it in latestDeleted }
            if (resurrected.isNotEmpty()) {
                dao.deleteMany(resurrected)
                imported -= resurrected.size
                Log.w("SavedLinkRepository", "Resurrected-deleted links rolled back: $resurrected")
            }
        }
        if (imported > 0) {
            Log.i("SavedLinkRepository", "Imported $imported downloaded media into inbox")
        }
        return imported
    }

    suspend fun retryMissingMetadata(limit: Int = 5) {
        dao.getMissingMetadata(limit).forEach { link ->
            fetchAndApplyMetadataOnce(link.tweetId)
        }
    }

    /**
     * 存量封面回填（2026-09-30 v1.6.8）：历史入库时只存了远程封面 URL 的记录，
     * 补一轮「下载到本地 + 落库本地路径」，让旧条目同样免二次联网同步。
     * 内部不做节流——由调用方（后台同步 Worker / 收件箱刷新）控制频率，每轮限量。
     */
    suspend fun backfillLocalCovers(limit: Int = 8) {
        val context = appContext ?: return
        dao.getAllSnapshot()
            .asSequence()
            .filter { it.status != LinkStatus.DELETED }
            .filter { it.thumbnailUrl?.startsWith("http") == true }
            .filter { CoverStore.localCoverPath(context, it.tweetId) == null }
            .take(limit)
            .forEach { link ->
                CoverStore.ensureLocalCover(context, link.tweetId, link.thumbnailUrl)?.let { local ->
                    dao.applyMeta(
                        tweetId = link.tweetId,
                        authorId = null,
                        authorName = null,
                        caption = null,
                        thumbnailUrl = local,
                        avatarUrl = null,
                        authorBio = null
                    )
                }
            }
    }

    /**
     * 清理**已修复 bug 期间**残留的错误数据：旧版本下载器曾用
     * `startActivity(自身 MainActivity)` 触发下载，因 applicationId 与 namespace
     * 不一致而抛 `Unable to find explicit activity class {com.ed.edqiu/com.ed.edqiu.MainActivity}`，
     * 该错误被写入 `last_error` 并持续显示在详情页。该 bug 已修复（下载器不再自启 Activity），
     * 启动时统一把匹配模式的记录重置回 PENDING。
     *
     * @return 被清理的条目数
     */
    suspend fun clearKnownFixedErrors(): Int =
        dao.resetFailuresByErrorPattern(KNOWN_FIXED_ERROR_PATTERN)

    suspend fun delete(tweetId: String): LinkHistoryRepository.ArchiveResult =
        linkHistoryRepository.archiveAndDelete(listOf(tweetId), reason = "single_delete")

    suspend fun deleteMany(tweetIds: Collection<String>): LinkHistoryRepository.ArchiveResult =
        linkHistoryRepository.archiveAndDelete(tweetIds, reason = "batch_delete")

    /**
     * 从回收站恢复记录回收件箱。
     * 用于撤销删除操作。
     */
    suspend fun undoDelete(archiveIds: Collection<String>): LinkHistoryRepository.RestoreResult =
        linkHistoryRepository.restore(archiveIds)

/** 拉取并落库元数据；@return 是否成功获取（fxtwitter 解析成功即视为成功）。 */
    private suspend fun fetchAndApplyMetadata(tweetId: String): Boolean {
        val link = dao.getByTweetId(tweetId) ?: return false
        val meta = runCatching { metadataFetcher.fetchFromTwitter(tweetId) }.getOrNull()
            ?: return false
        // 2026-09-30 v1.6.8 封面同步落盘：分享保存当场把预览图下载到本地，
        // 落库本地路径——收件箱/媒体库下次进入直接读文件渲染，离线可见、
        // 不再触发「二次同步预览图」。失败回退远程 URL（coverStore 内部 5s 超时，
        // 不吃满 CaptureIntentActivity 的 8s 元数据等待窗口）
        val remoteThumb = meta.thumbnailUrl ?: link.thumbnailUrl
        val localThumb = if (remoteThumb?.startsWith("http") == true) {
            appContext?.let { CoverStore.ensureLocalCover(it, tweetId, remoteThumb) }
        } else null
        dao.applyMeta(
            tweetId = tweetId,
            authorId = meta.authorId ?: link.authorId,
            authorName = meta.authorName ?: link.authorName,
            caption = meta.caption ?: link.caption,
            thumbnailUrl = localThumb ?: remoteThumb ?: link.thumbnailUrl,
            avatarUrl = meta.avatarUrl ?: link.avatarUrl,
            authorBio = meta.authorBio ?: link.authorBio
        )
        return true
    }

    private companion object {
        /**
         * 旧版本 launchExternal 触发 ActivityNotFoundException 的特征串（精确匹配
         * `applicationId ≠ namespace` 时启动自己包名 MainActivity 的失败信息）。
         * 启动时把匹配这些 last_error 的记录重置回 PENDING，让用户重新下载。
         */
        const val KNOWN_FIXED_ERROR_PATTERN =
            "%Unable to find explicit activity class%com.ed.edqiu/com.ed.edqiu.MainActivity%"
    }
}
