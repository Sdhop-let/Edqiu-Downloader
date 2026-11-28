package com.ed.edqiu.viewmodel

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ed.edqiu.data.database.DownloadHistoryEntity
import com.ed.edqiu.data.preferences.HiddenHistoryPreferences
import com.ed.edqiu.data.repository.HistoryRepository
import com.ed.edqiu.service.DirectoryScanner
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class HistoryViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = HistoryRepository(application)
    private val hiddenHistoryPreferences = HiddenHistoryPreferences(application)

    val historyList: StateFlow<List<DownloadHistoryEntity>> =
        repository.allHistory.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    // 2026-11-07 卡顿修复：O(n²) pHash 重复聚组从 MediaLibraryScreen 的 produceState 迁入 VM——
    // 旧实现 keyed allItems 且组合重建（每次切回媒体库 Tab）都全量重算，正好砸进转场窗口；
    // Lazily 常驻 = 首次订阅后跨 Tab 存活，仅随 allItems 变化在 Default 线程重算一次
    val duplicateGroupList: StateFlow<List<List<DownloadHistoryEntity>>> =
        historyList
            .map { items ->
                if (items.isEmpty()) emptyList()
                else withContext(Dispatchers.Default) { duplicateGroups(items) }
            }
            .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val historyCount: StateFlow<Int> =
        repository.historyCount.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = 0
        )

    /** 收藏/取消收藏（阶段4 v18 收藏链路；收藏状态由 DB Flow 自动刷新到列表）。 */
    fun toggleFavorite(entity: DownloadHistoryEntity) {
        viewModelScope.launch {
            repository.setFavorite(entity.id, !entity.isFavorite)
        }
    }

    fun deleteHistory(entity: DownloadHistoryEntity, deleteLocalFile: Boolean = false) {        viewModelScope.launch {
            // 2026-10 整改：文件 exists/delete 与偏好写入移出主线程（旧实现 Main 上做磁盘 IO）
            val deleted = withContext(Dispatchers.IO) {
                if (deleteLocalFile) {
                    val removed = deleteLocalMediaFiles(entity.filePath)
                    if (removed) {
                        hiddenHistoryPreferences.unhide(entity.filePath)
                    } else {
                        hiddenHistoryPreferences.hide(entity.filePath)
                    }
                    removed
                } else {
                    hiddenHistoryPreferences.hide(entity.filePath)
                    false
                }
            }
            repository.delete(entity)
        }
    }

    // 2026-10-24 审计修复：防重入守卫——下载中心三个入口（头部/操作行/空态）直调本方法，
    // 连点会并发跑多轮全盘扫描（walk+MediaMetadataRetriever），与回填 Worker 竞争；
    // 媒体库侧的 MediaLibraryAutoScanCoordinator 只护媒体库自己
    private val scanInFlight = java.util.concurrent.atomic.AtomicBoolean(false)

    fun scanLocalVideos(onComplete: (String) -> Unit = {}) {
        if (!scanInFlight.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    DirectoryScanner.scanAndRebuildHistory(getApplication())
                    // 2026-09-15：旧记录发布时间网络补拉（FXTwitter by tweetId，内部 10 分钟节流，
                    // 每轮最多 10 条）——存量旧文件 sidecar 无发布时间，必须联网补齐排序才归位
                    runCatching {
                        com.ed.edqiu.service.PublishedAtBackfiller.backfillAfterScan(getApplication())
                    }
                }
                onComplete("已检索当前存储目录下的视频和图片文件")
            } finally {
                scanInFlight.set(false)
            }
        }
    }

    /** 进入媒体库时触发一轮发布时间补拉（内部节流，与扫描通道独立）。 */
    fun backfillPublishedTimes() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    com.ed.edqiu.service.PublishedAtBackfiller.backfillAfterScan(getApplication())
                }
            }
        }
    }

    /** 进入媒体库时触发一轮画质升级检测（内部档位节流；慢网自动暂停）。 */
    fun upgradeMediaQuality() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    com.ed.edqiu.service.MediaQualityUpgrader.upgradeAfterScan(getApplication())
                }.onFailure { Log.w("HistoryViewModel", "quality upgrade failed", it) }
            }
        }
    }

    /** 进入媒体库时触发一轮 pHash 补算（内部 10 分钟节流，每轮 ≤10 条；2026-09-15 批次3）。 */
    fun backfillPhashes() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    com.ed.edqiu.service.PhashService.backfillBatch(getApplication())
                }.onFailure { Log.w("HistoryViewModel", "phash backfill failed", it) }
            }
        }
    }

    /**
     * 手动「升级」（媒体库按钮）：立即执行一轮发布时间补拉 + 画质升级（无视节流）。
     * @return 摘要消息（补齐条数 + 升级条数），供 UI 提示。
     */
    suspend fun manualUpgradeNow(): String {
        var backfilled = 0
        var upgraded = 0
        withContext(Dispatchers.IO) {
            runCatching { backfilled = com.ed.edqiu.service.PublishedAtBackfiller.backfillNow(getApplication()) }
                .onFailure { Log.w("HistoryViewModel", "manual backfill failed", it) }
            runCatching { upgraded = com.ed.edqiu.service.MediaQualityUpgrader.upgradeNow(getApplication()) }
                .onFailure { Log.w("HistoryViewModel", "manual quality upgrade failed", it) }
        }
        // 2026-09-16：0 升级时带出原因（「存量已全部检测过」等），修「点击零反馈」
        val upgradeNote = com.ed.edqiu.service.MediaQualityUpgrader.uiState.value?.message
        return if (upgraded == 0 && upgradeNote != null) {
            "时间排序补齐 $backfilled 条 · $upgradeNote"
        } else {
            "时间排序补齐 $backfilled 条 · 画质升级 $upgraded 条"
        }
    }

        private fun deleteLocalMediaFiles(filePath: String): Boolean {
        if (filePath.isBlank()) return true
        return runCatching {
            val mediaFile = File(filePath)
            val mediaDeleted = !mediaFile.exists() || mediaFile.delete()
            val metaFile = File("$filePath.meta.json")
            if (metaFile.exists()) metaFile.delete()
            mediaDeleted
        }.getOrDefault(false)
    }
}

/** pHash 重复分组（2026-09-15 批次3）：汉明距离 ≤4 判疑似重复，贪心聚组（纯内存）。
 *  2026-11-07 从 MediaLibraryScreen 迁入：计算移到 HistoryViewModel.duplicateGroupList。 */
internal fun duplicateGroups(items: List<DownloadHistoryEntity>): List<List<DownloadHistoryEntity>> {
    val withHash = items.filter { it.phash != null && it.phash != 0L }
    val used = mutableSetOf<String>()
    val groups = mutableListOf<List<DownloadHistoryEntity>>()
    for (i in withHash.indices) {
        val a = withHash[i]
        if (a.id in used) continue
        val group = mutableListOf(a)
        for (j in i + 1 until withHash.size) {
            val b = withHash[j]
            if (b.id in used) continue
            if (com.ed.edqiu.service.PhashService.hamming(a.phash!!, b.phash!!) <=
                com.ed.edqiu.service.PhashService.HAMMING_THRESHOLD
            ) {
                group += b
            }
        }
        if (group.size >= 2) {
            group.forEach { used += it.id }
            groups += group
        }
    }
    return groups
}
