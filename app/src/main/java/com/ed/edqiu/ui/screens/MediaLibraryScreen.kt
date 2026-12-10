package com.ed.edqiu.ui.screens

import com.ed.edqiu.ui.util.pressableNoRipple
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.AddToPhotos
import androidx.compose.material.icons.outlined.Collections
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.FileCopy
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Label
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material.icons.outlined.ViewStream
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import com.ed.edqiu.ui.components.SmoothAlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.LocalTextStyle
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.ed.edqiu.data.database.DownloadHistoryEntity
import com.ed.edqiu.data.database.media.MediaCollectionEntity
import com.ed.edqiu.data.model.MediaType
import com.ed.edqiu.data.repository.SMART_HIGH_RESOLUTION_PIXELS
import com.ed.edqiu.data.repository.SMART_LARGE_FILE_BYTES
import com.ed.edqiu.data.repository.MediaSort
import com.ed.edqiu.data.repository.SmartCollection
import com.ed.edqiu.ui.privacy.LocalPrivacyBlur
import com.ed.edqiu.ui.privacy.PrivacyGateBox
import com.ed.edqiu.ui.components.ThumbnailWithFallback
import com.ed.edqiu.viewmodel.HistoryViewModel
import com.ed.edqiu.viewmodel.MediaLibViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ed.edqiu.ui.components.EdqiuTextField
import com.ed.edqiu.ui.components.EdgeFadeEdge
import com.ed.edqiu.ui.components.EdgeFadeScrim
import com.ed.edqiu.ui.components.GlassSurface
import com.ed.edqiu.ui.components.GlassTier
import com.ed.edqiu.ui.components.StickySectionHeader
import com.ed.edqiu.ui.components.rememberTitleCollapseProgress
import com.ed.edqiu.ui.util.jellyPressScale
import java.io.File
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val LIBRARY_PERIODIC_SCAN_INTERVAL_MS = 45_000L

// 应用启动每日自动扫描：同一天只扫一次，隔天重置（2026-08-02 优化）
private const val KEY_LAST_SCAN_DATE = "media_library_last_scan_date"

private enum class LibraryScanTrigger {
    AutoEnter,
    Periodic,
    Manual
}

/** 媒体库筛选 */
enum class LibraryFilter(val label: String) {
    ALL("全部"),
    VIDEO("视频"),
    IMAGE("图片"),
    // 阶段4 v18 收藏智能合集入口（收藏数据仍在客户端过滤，S4 再下推 SQL）
    FAVORITES("收藏")
}

/**
 * 媒体库排序模式（2026-10-24 排序重构；阶段4 S4 排序维度扩展并下推 SQL）：
 * - DOWNLOAD（默认）：按下载完成时间倒序——用户心智=下载管理器「刚下完的在最上」。
 * - PUBLISH：按发布时间倒序（旧默认，保留为可切换项）。
 * - SIZE/DURATION/RESOLUTION/FAVORITE：阶段4 S4 新增维度，全部按真实数据列 SQL 排序
 *   （fileSize / duration / mediaWidth*mediaHeight / isFavorite+favoritedAt）。
 * 点击排序 pill 依次循环，选择持久化。
 */
enum class LibrarySortMode(val label: String) {
    DOWNLOAD("按下载时间"),
    PUBLISH("按发布时间"),
    SIZE("按大小"),
    DURATION("按时长"),
    RESOLUTION("按分辨率"),
    FAVORITE("按收藏");

    /** 映射到 S4 下推排序枚举（MediaLibRepository.observeMedia 消费）。 */
    val mediaSort: MediaSort
        get() = when (this) {
            DOWNLOAD -> MediaSort.DOWNLOAD_DATE
            PUBLISH -> MediaSort.PUBLISH_DATE
            SIZE -> MediaSort.SIZE
            DURATION -> MediaSort.DURATION
            RESOLUTION -> MediaSort.RESOLUTION
            FAVORITE -> MediaSort.FAVORITE
        }

    fun next(): LibrarySortMode = entries[(ordinal + 1) % entries.size]
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaLibraryScreen(
    historyViewModel: HistoryViewModel,
    // 2026-09-30 共享封面过渡：coverBounds = 点击卡片的封面区域（窗口坐标），
    // 播放器封面据此从卡片位置飞入全屏；null（不可用时）播放器降级为滑入
    onNavigateToPlayer: (filePath: String, coverBounds: Rect?) -> Unit,
    // 2026-09-30 v1.6.8 播放返回定位：非空时把列表滚动到该视频的卡片，
    // 滚动落定后通过 onLocateBounds 上报卡片封面矩形，供退场封面精准落点
    locateFilePath: String? = null,
    onLocateBounds: (Rect) -> Unit = {},
    // 容器变形退场（2026-09-30 第二版）：播放层从全屏缩小到该卡片封面的过程中，
    // 目标卡片的信息区（作者/文案/下载信息）先隐藏；infoRevealed 置真后淡入
    infoHiddenFor: String? = null,
    infoRevealed: Boolean = false
) {
    val context = LocalContext.current
    // 2026-11-07 审计修复：collectAsStateWithLifecycle——后台页面不再持续重组（与其余页面口径统一）
    val allItems by historyViewModel.historyList.collectAsStateWithLifecycle()
    // 2026-11-07 卡顿修复：统计值包 remember——此前每次重组（含转场动画逐帧重组）都全量 count/sumOf
    val (videoCount, imageCount, totalBytes) = remember(allItems) {
        Triple(
            allItems.count { it.mediaType == MediaType.VIDEO },
            allItems.count { it.mediaType == MediaType.IMAGE },
            allItems.sumOf { it.fileSize.coerceAtLeast(0L) }
        )
    }
    // 阶段4 v18：收藏数量（收藏筛选胶囊）
    val favoriteCount = remember(allItems) { allItems.count { it.isFavorite } }
    val scope = rememberCoroutineScope()
    var syncMessage by remember { mutableStateOf<String?>(null) }
    var syncToken by remember { mutableStateOf(0) }
    var filter by remember { mutableStateOf(LibraryFilter.ALL) }
    var grouped by remember { mutableStateOf(false) }
    // 2026-10-24 排序重构：默认按下载时间（刚下完的在最上）；选择持久化
    // 阶段4 S4：排序维度扩展至 6 类（下载/发布/大小/时长/分辨率/收藏），全部下推 SQL
    val sortPrefs = remember { context.getSharedPreferences("media_library_ui", android.content.Context.MODE_PRIVATE) }
    var sortMode by remember {
        mutableStateOf(
            runCatching { LibrarySortMode.valueOf(sortPrefs.getString("sort_mode", "") ?: "") }
                .getOrDefault(LibrarySortMode.DOWNLOAD)
        )
    }
    val onSortToggle = {
        sortMode = sortMode.next()
        sortPrefs.edit().putString("sort_mode", sortMode.name).apply()
    }
    // 2026-09-15 v2 批次5（P1-4 文本语义搜索）：文案/作者/文件名模糊搜索
    var searchActive by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    // 2026-09-15 v2 批次3（P1-4① pHash 查重）
    var showDuplicates by remember { mutableStateOf(false) }

    // ══ 阶段4 S3/S4/S5：合集/标签/智能合集/批量/回收站 ══
    val mediaLibVm: MediaLibViewModel = viewModel()
    val mediaItems by mediaLibVm.mediaList.collectAsStateWithLifecycle()
    val collections by mediaLibVm.collections.collectAsStateWithLifecycle()
    val memberCounts by mediaLibVm.memberCounts.collectAsStateWithLifecycle()
    val collectionCovers by mediaLibVm.collectionCovers.collectAsStateWithLifecycle()
    val tagList by mediaLibVm.tags.collectAsStateWithLifecycle()
    val tagCounts by mediaLibVm.tagCounts.collectAsStateWithLifecycle()
    val trashEntries by mediaLibVm.trash.collectAsStateWithLifecycle()

    var showCollectionsSheet by remember { mutableStateOf(false) }
    // 合集面板点选动作：null=浏览模式；非空=选择目标执行（单媒体加入/批量加入）
    var collectionsPickAction by remember { mutableStateOf<((MediaCollectionEntity) -> Unit)?>(null) }
    var showTagsSheet by remember { mutableStateOf(false) }
    // 标签面板模式：tagsSheetMediaId 非空=单媒体打标；tagsPickAction 非空=批量打标；均空=筛选
    var tagsSheetMediaId by remember { mutableStateOf<String?>(null) }
    var tagsPickAction by remember { mutableStateOf<((com.ed.edqiu.data.database.media.TagEntity) -> Unit)?>(null) }
    var showTrash by remember { mutableStateOf(false) }
    var showAuthorPicker by remember { mutableStateOf(false) }
    var showTimeRangePicker by remember { mutableStateOf(false) }
    var authorPickerCandidates by remember { mutableStateOf<List<String>>(emptyList()) }
    // 当前浏览视图标题（合集名 / 智能合集名），非空时显示浏览横幅
    var browsingLabel by remember { mutableStateOf<String?>(null) }
    var activeCollection by remember { mutableStateOf<MediaCollectionEntity?>(null) }

    // ── S5 多选模式 ──
    var selectionMode by remember { mutableStateOf(false) }
    val selectedIds = remember { androidx.compose.runtime.mutableStateListOf<String>() }
    val expandedPostStacks = remember { mutableStateMapOf<String, Boolean>() }
    var showBatchDeleteConfirm by remember { mutableStateOf(false) }

    // ── S7 重定位（SAF 文件选择器）与「文件缺失」面板 ──
    var showMissing by remember { mutableStateOf(false) }
    var relocateTarget by remember { mutableStateOf<DownloadHistoryEntity?>(null) }
    val relocatePicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        val target = relocateTarget
        relocateTarget = null
        if (uri != null && target != null) mediaLibVm.relocateMissing(target, uri)
    }
    val launchRelocate: (DownloadHistoryEntity) -> Unit = { entity ->
        relocateTarget = entity
        runCatching { relocatePicker.launch(arrayOf("image/*", "video/*")) }
            .onFailure { syncMessage = "无法打开文件选择器" }
    }

    fun exitSelection() {
        selectionMode = false
        selectedIds.clear()
    }

    // 操作反馈 → 消息条
    androidx.compose.runtime.LaunchedEffect(Unit) {
        mediaLibVm.events.collect { message ->
            syncMessage = message
            delay(3200)
            if (syncMessage == message) syncMessage = null
        }
    }
    // 筛选/搜索/排序 → S4 SQL 下推
    androidx.compose.runtime.LaunchedEffect(filter) {
        mediaLibVm.updateQuery { q ->
            when (filter) {
                LibraryFilter.ALL -> q.copy(mediaType = null, favoritesOnly = false)
                LibraryFilter.VIDEO -> q.copy(mediaType = MediaType.VIDEO, favoritesOnly = false)
                LibraryFilter.IMAGE -> q.copy(mediaType = MediaType.IMAGE, favoritesOnly = false)
                LibraryFilter.FAVORITES -> q.copy(mediaType = null, favoritesOnly = true)
            }
        }
    }
    androidx.compose.runtime.LaunchedEffect(searchQuery) {
        mediaLibVm.updateQuery { it.copy(search = searchQuery.trim()) }
    }
    androidx.compose.runtime.LaunchedEffect(sortMode) {
        mediaLibVm.updateQuery { it.copy(sort = sortMode.mediaSort) }
    }

    // 智能合集打开（S4 8 类；FAVORITES 走筛选 chip，DUPLICATES 走既有查重 Sheet 占位）
    val openSmartCollection: (SmartCollection) -> Unit = { smart ->
        exitSelection()
        when (smart) {
            SmartCollection.FAVORITES -> {
                filter = LibraryFilter.FAVORITES
            }
            SmartCollection.DUPLICATES -> {
                showDuplicates = true
            }
            SmartCollection.BY_AUTHOR -> {
                scope.launch {
                    authorPickerCandidates = mediaLibVm.loadAuthors()
                    showAuthorPicker = true
                }
            }
            SmartCollection.TIME_RANGE -> {
                showTimeRangePicker = true
            }
            else -> {
                filter = LibraryFilter.ALL
                activeCollection = null
                mediaLibVm.clearBrowsing()
                mediaLibVm.updateQuery { q ->
                    when (smart) {
                        SmartCollection.RECENT -> q.copy(smart = smart)
                        SmartCollection.UNORGANIZED ->
                            q.copy(smart = smart, unorganizedOnly = true)
                        SmartCollection.HIGH_RESOLUTION ->
                            q.copy(smart = smart, minPixels = SMART_HIGH_RESOLUTION_PIXELS)
                        SmartCollection.LARGE_FILES ->
                            q.copy(smart = smart, minBytes = SMART_LARGE_FILE_BYTES)
                        else -> q
                    }
                }
                browsingLabel = "智能合集 · ${smart.label}"
            }
        }
    }
    val openCollection: (MediaCollectionEntity) -> Unit = { collection ->
        exitSelection()
        filter = LibraryFilter.ALL
        mediaLibVm.clearBrowsing()
        mediaLibVm.updateQuery { it.copy(collectionId = collection.id) }
        activeCollection = collection
        browsingLabel = "合集 · ${collection.name}"
    }
    val exitBrowsing: () -> Unit = {
        mediaLibVm.clearBrowsing()
        activeCollection = null
        browsingLabel = null
    }
    val scanCoordinator = remember { MediaLibraryAutoScanCoordinator() }
    val startLibraryScan: (LibraryScanTrigger) -> Unit = { trigger ->
        val token = syncToken + 1
        val accepted = scanCoordinator.requestScan { markComplete ->
            syncToken = token
            if (trigger != LibraryScanTrigger.Periodic) {
                syncMessage = if (trigger == LibraryScanTrigger.AutoEnter) "正在自动刷新媒体库..." else "正在同步媒体库..."
            }
            val acceptedByViewModel = historyViewModel.scanLocalVideos {
                markComplete()
                if (trigger != LibraryScanTrigger.Periodic) {
                    syncMessage = if (trigger == LibraryScanTrigger.AutoEnter) "媒体库已自动刷新" else "同步完成，媒体库已刷新"
                    scope.launch {
                        delay(2200)
                        if (syncToken == token) syncMessage = null
                    }
                }
            }
            if (!acceptedByViewModel && trigger != LibraryScanTrigger.Periodic) {
                syncMessage = "已有媒体库刷新任务正在进行"
            }
            acceptedByViewModel
        }
        if (!accepted && trigger == LibraryScanTrigger.Manual) {
            syncMessage = "媒体库正在刷新中..."
        }
    }
    val latestStartLibraryScan by rememberUpdatedState(startLibraryScan)
    val lifecycleOwner = LocalLifecycleOwner.current
    val scanPrefs = remember(context) {
        context.getSharedPreferences("media_library_scan", android.content.Context.MODE_PRIVATE)
    }
    // 自动刷新策略（2026-08-02 优化）：不再每次进入媒体库就刷新；
    // 改为「应用启动时自动扫描一次，同一天多次进入不重复扫描，隔天重置」
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                // 2026-11-07 卡顿修复：Tab 切换的 ON_RESUME 在 300ms 转场窗口内即触发，
                // 三个 backfill IO + 扫描的数据流/重组风暴正好砸进双页同屏渲染峰值——
                // 延后到转场落定再跑（scope 随组合销毁自动取消，无泄漏）
                scope.launch {
                    delay(350)
                    // 发布时间补拉（内部 10 分钟节流）：旧记录联网补齐排序键
                    historyViewModel.backfillPublishedTimes()
                    // 画质升级检测（内部档位节流；慢网自动暂停）：换更高码率/分辨率版本
                    historyViewModel.upgradeMediaQuality()
                    // pHash 补算（内部 10 分钟节流，纯 CPU）：重复媒体检测底料（2026-09-15 批次3）
                    historyViewModel.backfillPhashes()
                    val lastScanDate = scanPrefs.getString(KEY_LAST_SCAN_DATE, null)
                    val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
                    if (lastScanDate != today) {
                        scanPrefs.edit().putString(KEY_LAST_SCAN_DATE, today).apply()
                        latestStartLibraryScan(LibraryScanTrigger.AutoEnter)
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }
    androidx.compose.runtime.LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                delay(LIBRARY_PERIODIC_SCAN_INTERVAL_MS)
                latestStartLibraryScan(LibraryScanTrigger.Periodic)
            }
        }
    }
    val syncLibrary = { startLibraryScan(LibraryScanTrigger.Manual) }

    // 发布时间补拉 / 画质升级实时状态（2026-09-15）：升级 pill 实时显示
    // 「补齐 done/total · 网络档位」/「升级 done/total · 网络档位」，完成消息进消息条
    val backfillState by com.ed.edqiu.service.PublishedAtBackfiller.uiState.collectAsState()
    val upgradeState by com.ed.edqiu.service.MediaQualityUpgrader.uiState.collectAsState()
    val upgradingNow = backfillState?.running == true || upgradeState?.running == true
    val upgradePillText = when {
        backfillState?.running == true ->
            "补齐 ${backfillState!!.done}/${backfillState!!.total} · ${backfillState!!.tier.label}"
        upgradeState?.running == true ->
            "升级 ${upgradeState!!.done}/${upgradeState!!.total} · ${upgradeState!!.tier.label}"
        else -> "升级"
    }
    androidx.compose.runtime.LaunchedEffect(backfillState?.at) {
        val state = backfillState
        if (state != null && !state.running && state.message != null) {
            syncMessage = state.message
            delay(4000)
            if (syncMessage == state.message) syncMessage = null
        }
    }
    androidx.compose.runtime.LaunchedEffect(upgradeState?.at) {
        val state = upgradeState
        if (state != null && !state.running && state.message != null) {
            syncMessage = state.message
            delay(4000)
            if (syncMessage == state.message) syncMessage = null
        }
    }

    // 2026-11-07 审计修复：筛选/搜索链包 remember——旧实现每次重组都产出新 List 实例，
    // 下方 displayItems/authorSeq/authorTotal/groups 的 remember(items…) key 每帧失效
    // 全量重算（filter+映射+sort O(n log n)+分组）；补拉/升级进度流高频发射时形成重组风暴
    // ── 阶段4 S4（2026-11-28）：筛选/搜索/排序全部下推 SQL（MediaLibViewModel.mediaList），
    // 客户端内存过滤链退役；收藏 chip 同步下推（WHERE isFavorite=1）
    val items = mediaItems

    // P1-4① 重复检测（2026-09-15 批次3）→ 阶段4 S6 分层查重（2026-11-28）：
    // SHA-256 完全相同 + pHash 视觉相似两层标注，聚合在 MediaLibRepository（Default 线程，
    // Lazily 常驻跨 Tab 存活）；查重 Sheet 内用户自选保留策略，绝不自动删除
    val duplicateGroupsList by mediaLibVm.duplicateGroups.collectAsStateWithLifecycle()
    // S7 缺失条目（「文件缺失」面板 + 卡片重定位）
    val missingItems by mediaLibVm.missingMedia.collectAsStateWithLifecycle()

    // 同作者序号：为每条媒体分配它在作者内的递增序号；作者总数 ≥2 时显示徽章（区分重复视频）
    val authorSeq: Map<String, Int> = remember(items) {
        val counts = mutableMapOf<String, Int>()
        buildMap {
            items.forEach { entity ->
                val author = mediaAuthorOf(entity)
                val next = (counts[author] ?: 0) + 1
                counts[author] = next
                put(entity.id, next)
            }
        }
    }
    val authorTotal: Map<String, Int> = remember(items) {
        items.groupingBy { mediaAuthorOf(it) }.eachCount()
    }
    // 平铺展示序：S4 排序已下推 SQL（六维度 ORDER BY），客户端不再重排
    val displayItems = items
    // 分组：发布模式=作者·发布日（旧语义）；其余维度=下载日（今天/昨天/日期）
    val groups = remember(displayItems, grouped, sortMode) {
        when {
            !grouped -> emptyList()
            sortMode == LibrarySortMode.PUBLISH -> groupLibraryByTweet(displayItems)
            else -> groupLibraryByDownloadDay(displayItems)
        }
    }
    // A post stack is independent from the author/day section; only verified status IDs are combined.
    val postStacks = remember(displayItems) { groupLibraryMediaByPost(displayItems) }
    val groupedPostStacks = remember(groups) { groups.map { groupLibraryMediaByPost(it.items) } }
    val expandedStackKeys = expandedPostStacks.filterValues { it }.keys.toSet()

    // ── 播放返回定位（2026-09-30 v1.6.8；2026-09-30 v1.6.9 修复定位失效；2026-10-03 批次D 目标卡片屏幕居中 + 落位高亮）──
    // 卡片封面矩形表（onGloballyPositioned 持续上报，仅可见卡片在表内）
    val coverBoundsMap = remember { mutableStateMapOf<String, Rect>() }
    // 2026-10-24 卡片新方案：双列封面网格（LazyVerticalGrid）；定位/居中逻辑 API 同构移植
    val listState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    // 2026-10-03 批次D：落位高亮确认——居中完成且矩形上报后置为目标 filePath，
    // 目标卡片主色描边脉冲 1.2s 自动淡出。
    // 2026-10-03 终验修正：高亮计时独立成 effect——定位 effect 的生命周期绑定
    // locateFilePath，而宿主在收缩落定（onBack）即清空该值并把本 effect 取消，
    // 原先 delay(1200) 放在定位 effect 内会被 finally 立即清掉（高亮只活几十毫秒）。
    // 现在定位 effect 只点亮，独立 effect 负责到点熄灭，不受 locateFilePath 清空影响。
    var highlightedPath by remember { mutableStateOf<String?>(null) }
    androidx.compose.runtime.LaunchedEffect(highlightedPath) {
        if (highlightedPath != null) {
            delay(1200L)
            highlightedPath = null
        }
    }
    // When returning to a member hidden inside a collapsed stack, expand that exact post first.
    androidx.compose.runtime.LaunchedEffect(locateFilePath, postStacks) {
        val target = locateFilePath ?: return@LaunchedEffect
        postStacks.firstOrNull { stack -> stack.isStack && stack.items.any { it.filePath == target } }
            ?.let { expandedPostStacks[it.key] = true }
    }
    androidx.compose.runtime.LaunchedEffect(
        locateFilePath, items.size, grouped, filter, sortMode, selectionMode, expandedStackKeys
    ) {
        val target = locateFilePath ?: return@LaunchedEffect
        // Grid index includes the main header, section headers, and one stack preview or expanded stack header.
        val lazyIndex = if (grouped) {
            var acc = 1
            var found = -1
            groups.forEachIndexed { groupIndex, _ ->
                acc += 1 // author/day section header
                groupedPostStacks.getOrNull(groupIndex).orEmpty().forEach { stack ->
                    val expanded = stack.isStack && (selectionMode || stack.key in expandedStackKeys)
                    val position = stack.items.indexOfFirst { it.filePath == target }
                    if (found < 0 && position >= 0) found = acc + if (expanded) 1 + position else 0
                    acc += when {
                        !stack.isStack -> 1
                        expanded -> 1 + stack.items.size
                        else -> 1
                    }
                }
            }
            found
        } else {
            var acc = 1 // main LibraryHeader
            var found = -1
            postStacks.forEach { stack ->
                val expanded = stack.isStack && (selectionMode || stack.key in expandedStackKeys)
                val position = stack.items.indexOfFirst { it.filePath == target }
                if (found < 0 && position >= 0) found = acc + if (expanded) 1 + position else 0
                acc += when {
                    !stack.isStack -> 1
                    expanded -> 1 + stack.items.size
                    else -> 1
                }
            }
            found
        }
        if (lazyIndex < 0) {
            // 2026-10-03 批次D 筛选兜底：目标不在当前筛选视图时切回「全部作品」后返回，
            // effect key 含 filter（items.size 亦随列表变化），列表刷新后自动重跑定位；
            // 已是全部作品仍找不到则按现状放弃（只兜一次，避免死循环）
            if (filter != LibraryFilter.ALL) filter = LibraryFilter.ALL
            return@LaunchedEffect
        }
        // 2026-09-30 v1.6.9 的经验保留：
        // ① 瞬时 scrollToItem（animateScrollToItem 在 460ms 收尾动画内滚不完）；
        // ② 滚动后 onGloballyPositioned 要到下一帧布局才把矩形写入 coverBoundsMap，
        //   上报必须等矩形表出现新值。
        val boundsBeforeLocate = coverBoundsMap[target]
        // 2026-10-03 批次D 两段式居中第一段：目标不在可见区才瞬跳（列表在浮层背后，
        // 用户不可见）；目标本就在 visibleItemsInfo 中则跳过瞬跳，避免无谓跳变
        val targetVisibleNow = listState.layoutInfo.visibleItemsInfo.any { it.index == lazyIndex }
        if (!targetVisibleNow) {
            runCatching { listState.scrollToItem(lazyIndex) }
        }
        // 第二段：读最新布局找目标项，按「项中心 - 视口中心」差值平滑滚到竖直居中。
        // layoutInfo 的 item offset 与 viewportStart/EndOffset 同属内容坐标系，视口占
        // [viewportStartOffset, viewportEndOffset]。订阅首帧若已拿到目标（目标本就可见 /
        // scrollToItem 已强制重测布局）则立即返回，否则等瞬跳后的新布局（200ms 兜底直读）。
        // 220ms 平滑滚动发生在播放层收缩动画（460ms）期间、浮层背后，视觉安全；
        // 首尾滚不够时 animateScrollBy 自然钳制（卡片停在端头），无需特判
        val targetInfo = withTimeoutOrNull(200L) {
            androidx.compose.runtime.snapshotFlow { listState.layoutInfo }
                .map { layout -> layout.visibleItemsInfo.firstOrNull { it.index == lazyIndex } }
                .filterNotNull()
                .first()
        } ?: listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == lazyIndex }
        if (targetInfo != null) {
            val layout = listState.layoutInfo
            val viewportCenter = (layout.viewportStartOffset + layout.viewportEndOffset) / 2
            val delta = (targetInfo.offset.y + targetInfo.size.height / 2) - viewportCenter
            if (delta != 0) {
                // 2026-10-05 定位失效修复：居中改瞬时（scrollBy）——旧 220ms 平滑动画
                // 使终点矩形上报晚于播放器收缩窗口（远处卡片必现「定位无效果」）；
                // 居中发生在浮层背后用户不可见，瞬时无观感代价、上报提前 ~260ms
                runCatching { listState.animateScrollBy(delta.toFloat(), androidx.compose.animation.core.snap()) }
            }
        }
        // 居中完成后立即上报矩形（瞬时居中后 1-2 帧内 onGloballyPositioned 已写入新值）。
        kotlinx.coroutines.delay(60L)
        val boundsAfterLocate = coverBoundsMap[target]
            ?: withTimeoutOrNull(400L) {
                androidx.compose.runtime.snapshotFlow { coverBoundsMap[target] }
                    .drop(1)
                    .filterNotNull()
                    .first()
            }
        // 超时回退：优先当前表值，再退定位前现值
        (boundsAfterLocate ?: boundsBeforeLocate)?.let { bounds ->
            onLocateBounds(bounds)
            // 2026-10-03 批次D：落位高亮确认（1.2s 计时由上方独立 effect 负责，
            // 不随本协程被 locateFilePath 清空而取消——终验修正）
            highlightedPath = target
        }
    }

    // ── 方案A v4（2026-10-22）：固定标题条（主行+数据副行折叠）对称收件箱；
    // 搜索条/视图行/筛选数据卡留在列表内随内容滚走 ──
    // Grid 折叠进度（rememberTitleCollapseProgress 只支持 LazyListState，网格内联同语义）：
    // 首项滚出即视为完全折叠，首项内按滚动量线性收敛
    val titleCollapse by remember {
        androidx.compose.runtime.derivedStateOf {
            if (listState.firstVisibleItemIndex > 0) 1f
            else (listState.firstVisibleItemScrollOffset / 160f).coerceIn(0f, 1f)
        }
    }
    Column(modifier = Modifier.fillMaxSize()) {
        MediaLibraryFixedBar(
            allCount = allItems.size,
            totalBytes = totalBytes,
            // 2026-10-24 排版重排：筛选胶囊行固定在 title 正下方（用户要求滚动时吸顶）；
            // 升级 pill 下移到列表内操作行（标题行只留 搜索/刷新，按钮不再拥挤）
            filter = filter,
            videoCount = videoCount,
            imageCount = imageCount,
            favoriteCount = favoriteCount,
            onFilterChange = { filter = it },
            searchActive = searchActive,
            onSearchToggle = {
                searchActive = !searchActive
                if (!searchActive) searchQuery = ""
            },
            onScan = syncLibrary,
            collapse = titleCollapse
        )
    // ── 方案A 软着陆（2026-10-22）：列表边缘渐隐缓冲（与收件箱同款）──
    Box(modifier = Modifier.fillMaxSize()) {
    androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
        state = listState,
        columns = androidx.compose.foundation.lazy.grid.GridCells.Fixed(2),
        modifier = Modifier.fillMaxSize().background(Color.Transparent),  // 透出 GlassBackground
        contentPadding = PaddingValues(start = 14.dp, top = 10.dp, end = 14.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(2) }) {
            LibraryHeader(
                syncMessage = syncMessage,
                grouped = grouped,
                onGroupToggle = { grouped = !grouped },
                sortMode = sortMode,
                onSortToggle = onSortToggle,
                searchActive = searchActive,
                searchQuery = searchQuery,
                onSearchQueryChange = { searchQuery = it },
                duplicateCount = duplicateGroupsList.size,
                onOpenDuplicates = { showDuplicates = true },
                // ── 阶段4 S7：缺失条目入口（角标显示缺失数）──
                missingCount = missingItems.size,
                onOpenMissing = { showMissing = true },
                // 2026-10-24 排版重排：升级入口从固定条标题行移入操作行（原位置让位给筛选胶囊）
                upgrading = upgradingNow,
                upgradeLabel = upgradePillText,
                onUpgrade = {
                    scope.launch {
                        val summary = historyViewModel.manualUpgradeNow()
                        syncMessage = summary
                        delay(4000)
                        if (syncMessage == summary) syncMessage = null
                    }
                },
                // ── 阶段4 S3/S4/S5：合集/标签/回收站/多选入口 + 浏览横幅 ──
                browsingLabel = browsingLabel,
                onExitBrowsing = exitBrowsing,
                onOpenCollections = {
                    collectionsPickAction = null
                    showCollectionsSheet = true
                },
                onOpenTags = {
                    tagsPickAction = null
                    tagsSheetMediaId = null
                    showTagsSheet = true
                },
                onOpenTrash = { showTrash = true },
                trashCount = trashEntries.size,
                collectionCount = collections.size,
                tagCount = tagList.size,
                selectionMode = selectionMode,
                onToggleSelection = {
                    if (selectionMode) exitSelection() else selectionMode = true
                }
            )
        }

        if (items.isEmpty()) {
            item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(2) }) { EmptyLibraryState(onScan = syncLibrary) }
        } else {
            val cardFor: @Composable (DownloadHistoryEntity) -> Unit = { entity ->
                GridMediaCard(
                    entity = entity,
                    onPlay = { coverBounds ->
                        if (!selectionMode) onNavigateToPlayer(entity.filePath, coverBounds)
                    },
                    onCoverBounds = { coverBoundsMap[entity.filePath] = it },
                    // 容器变形退场：播放层缩小落定过程中隐藏该卡片信息区，落定后淡入
                    infoHidden = entity.filePath == infoHiddenFor && !infoRevealed,
                    // 2026-10-03 批次D：播放返回定位落定后的目标卡片高亮脉冲（1.2s 自动淡出）
                    highlighted = entity.filePath == highlightedPath,
                    // 阶段4 v18 收藏链路
                    onToggleFavorite = { historyViewModel.toggleFavorite(entity) },
                    // ── 阶段4 S5 多选：长按进入多选并选中，点按切换选中 ──
                    selectionMode = selectionMode,
                    selected = entity.id in selectedIds,
                    onToggleSelect = {
                        if (entity.id in selectedIds) selectedIds.remove(entity.id)
                        else selectedIds.add(entity.id)
                    },
                    onLongPress = {
                        if (!selectionMode) {
                            selectionMode = true
                            selectedIds.add(entity.id)
                        }
                    },
                    // ── 阶段4 S3 卡片菜单扩展 ──
                    onAddToCollection = {
                        collectionsPickAction = { target ->
                            mediaLibVm.addMediaToCollection(target.id, entity.id)
                            syncMessage = "已加入「${target.name}」"
                        }
                        showCollectionsSheet = true
                    },
                    onManageTags = {
                        tagsPickAction = null
                        tagsSheetMediaId = entity.id
                        showTagsSheet = true
                    },
                    // 合集浏览视图内：移出合集 / 设为封面
                    onRemoveFromCollection = activeCollection?.let { c ->
                        { mediaLibVm.removeMediaFromCollection(c.id, entity.id) }
                    },
                    onSetCover = activeCollection?.let { c ->
                        { mediaLibVm.setCollectionCover(c.id, entity.id) }
                    },
                    // 阶段4 S7：缺失条目「重新定位」（SAF 文件选择器）
                    onRelocate = { launchRelocate(entity) },
                    onShare = {
                        runCatching {
                            val file = File(entity.filePath)
                            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                            context.startActivity(
                                Intent.createChooser(
                                    Intent(Intent.ACTION_SEND).apply {
                                        type = "*/*"
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    },
                                    "分享媒体"
                                )
                            )
                        }
                    },
                    // 阶段4 S5：删除一律走回收站（文件移入 .trash/，30 天内可恢复）
                    onDelete = { deleteLocal ->
                        if (deleteLocal) {
                            mediaLibVm.moveToTrash(listOf(entity))
                        } else {
                            historyViewModel.deleteHistory(entity, false)
                        }
                    }
                )
            }
            if (grouped) {
                groups.forEachIndexed { groupIndex, group ->
                    val headerKey = "group_${group.author}_${group.dayLabel}"
                    // 2026-10-20：分组节头改吸顶 + 共享组件 StickySectionHeader
                    //（对齐 edqiu-screens-content.html 媒体库规格：82% 表面 + 头像 + 作者·日期 + 计数）
                    item(key = "group_header_$headerKey", span = { androidx.compose.foundation.lazy.grid.GridItemSpan(2) }) {
                        // 2026-10-24：下载日分组（author 空）只渲染日期标签；作者·发布日分组保持原样
                        if (group.author.isEmpty()) {
                            StickySectionHeader(
                                title = group.dayLabel,
                                modifier = Modifier.padding(vertical = 4.dp),
                                trailingText = "${group.items.size} 个媒体"
                            )
                        } else {
                            StickySectionHeader(
                                title = "${group.author} · ${group.dayLabel}",
                                modifier = Modifier.padding(vertical = 4.dp),
                                avatarInitial = group.author.firstOrNull()?.toString(),
                                trailingText = "${group.items.size} 个媒体"
                            )
                        }
                    }
                    renderLibraryPostStacks(
                        stacks = groupedPostStacks.getOrNull(groupIndex).orEmpty(),
                        selectionMode = selectionMode,
                        expandedPostKeys = expandedStackKeys,
                        onToggleExpanded = { key ->
                            if (expandedPostStacks[key] == true) expandedPostStacks.remove(key)
                            else expandedPostStacks[key] = true
                        },
                        onStartSelection = { stack ->
                            if (!selectionMode) {
                                selectionMode = true
                                selectedIds.addAll(stack.items.map { it.id })
                            }
                        },
                        cardFor = cardFor,
                    )
                }
            } else {
                renderLibraryPostStacks(
                    stacks = postStacks,
                    selectionMode = selectionMode,
                    expandedPostKeys = expandedStackKeys,
                    onToggleExpanded = { key ->
                        if (expandedPostStacks[key] == true) expandedPostStacks.remove(key)
                        else expandedPostStacks[key] = true
                    },
                    onStartSelection = { stack ->
                        if (!selectionMode) {
                            selectionMode = true
                            selectedIds.addAll(stack.items.map { it.id })
                        }
                    },
                    cardFor = cardFor,
                )
            }
        }
    }

    // 边缘渐隐：顶部 24dp 三段缓曲线 + 底部 24dp 沉降带（与收件箱同款软着陆）
    EdgeFadeScrim(
        edge = EdgeFadeEdge.Top,
        color = Color.Black,
        height = 24.dp,
        maxAlpha = 0.26f,
        modifier = Modifier.align(Alignment.TopCenter)
    )
    EdgeFadeScrim(
        edge = EdgeFadeEdge.Bottom,
        color = Color.Black,
        height = 24.dp,
        maxAlpha = 0.30f,
        modifier = Modifier.align(Alignment.BottomCenter)
    )

    // ── 阶段4 S5 多选操作底栏（数量实时显示）──
    if (selectionMode) {
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
        ) {
            SelectionBottomBar(
                selectedCount = selectedIds.size,
                totalCount = displayItems.size,
                allSelected = selectedIds.size == displayItems.size && displayItems.isNotEmpty(),
                onToggleSelectAll = {
                    if (selectedIds.size == displayItems.size) {
                        selectedIds.clear()
                    } else {
                        selectedIds.clear()
                        displayItems.forEach { selectedIds.add(it.id) }
                    }
                },
                onFavorite = {
                    mediaLibVm.batchSetFavorite(selectedIds.toList(), favorite = true)
                    exitSelection()
                },
                onOpenCollections = {
                    collectionsPickAction = { target ->
                        mediaLibVm.batchAddToCollection(target.id, selectedIds.toList())
                        exitSelection()
                    }
                    showCollectionsSheet = true
                },
                onOpenTags = {
                    tagsPickAction = { tag ->
                        mediaLibVm.batchTagMedia(tag.id, selectedIds.toList())
                        exitSelection()
                    }
                    tagsSheetMediaId = null
                    showTagsSheet = true
                },
                onDelete = { showBatchDeleteConfirm = true },
                onExit = { exitSelection() }
            )
        }
    }

    // ── 阶段4 S5 回收站视图（查看/恢复/彻底删除）──
    if (showTrash) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .statusBarsPadding()
        ) {
            TrashOverlay(
                entries = trashEntries,
                onBack = { showTrash = false },
                onRestore = { mediaLibVm.restoreFromTrash(it) },
                onPurge = { mediaLibVm.purgeForever(it) }
            )
        }
    }
    }
    }

    // ── 阶段4 S3/S4 合集/智能合集面板 ──
    if (showCollectionsSheet) {
        CollectionsManageSheet(
            vm = mediaLibVm,
            collections = collections,
            memberCounts = memberCounts,
            covers = collectionCovers,
            onDismiss = { showCollectionsSheet = false },
            onOpenCollection = openCollection,
            onOpenSmart = openSmartCollection,
            pickMode = collectionsPickAction
        )
    }

    // ── 阶段4 S3 标签面板（筛选 / 单媒体打标 / 批量打标）──
    if (showTagsSheet) {
        TagsManageSheet(
            vm = mediaLibVm,
            tags = tagList,
            tagCounts = tagCounts,
            manageMediaId = tagsSheetMediaId,
            pickMode = tagsPickAction,
            onDismiss = {
                showTagsSheet = false
                tagsSheetMediaId = null
                tagsPickAction = null
            },
            onFilterTag = { tag ->
                exitSelection()
                filter = LibraryFilter.ALL
                mediaLibVm.clearBrowsing()
                mediaLibVm.updateQuery { it.copy(tagId = tag.id) }
                browsingLabel = "标签 · ${tag.name}"
            }
        )
    }

    // ── 阶段4 S4 智能合集「指定作者」选择 ──
    if (showAuthorPicker) {
        AuthorPickerDialog(
            authors = authorPickerCandidates,
            onDismiss = { showAuthorPicker = false },
            onPick = { author ->
                filter = LibraryFilter.ALL
                activeCollection = null
                mediaLibVm.clearBrowsing()
                mediaLibVm.updateQuery { it.copy(smart = SmartCollection.BY_AUTHOR, author = author) }
                browsingLabel = "智能合集 · 作者 $author"
            }
        )
    }

    // ── 阶段4 S4 智能合集「时间范围」预设 ──
    if (showTimeRangePicker) {
        TimeRangePickerDialog(
            onDismiss = { showTimeRangePicker = false },
            onPick = { fromMs, label ->
                filter = LibraryFilter.ALL
                activeCollection = null
                mediaLibVm.clearBrowsing()
                mediaLibVm.updateQuery { it.copy(smart = SmartCollection.TIME_RANGE, fromTime = fromMs) }
                browsingLabel = "智能合集 · $label"
            }
        )
    }

    // ── 阶段4 S5 批量删除二次确认（任务书 7.4：必须显示数量与大小）──
    if (showBatchDeleteConfirm) {
        val targets = displayItems.filter { it.id in selectedIds }
        val totalBytes = targets.sumOf { it.fileSize.coerceAtLeast(0L) }
        SmoothAlertDialog(
            onDismissRequest = { showBatchDeleteConfirm = false },
            title = { Text("删除 ${targets.size} 个文件") },
            text = {
                Text(
                    "将删除 ${targets.size} 个文件 · 共 ${formatFileSize(totalBytes)}。\n" +
                        "文件移入回收站，30 天内可恢复，之后自动彻底删除。"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showBatchDeleteConfirm = false
                    mediaLibVm.moveToTrash(targets)
                    exitSelection()
                }) { Text("移入回收站", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showBatchDeleteConfirm = false }) { Text("取消") }
            }
        )
    }

    // ── 查重 Sheet（阶段4 S6：两层标注 + 预览对比 + 用户自选保留策略）──
    if (showDuplicates) {
        ModalBottomSheet(onDismissRequest = { showDuplicates = false }) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "重复媒体",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Black,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "「完全相同」= SHA-256 内容哈希一致（文件逐字节相同）；「视觉相似」= 画面指纹 pHash 汉明距离 ≤4。" +
                        "每组先预览对比，再由你指定保留哪一条，其余条目手动点「移入回收站」（30 天内可恢复）——应用绝不自动删除。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (duplicateGroupsList.isEmpty()) {
                    Text(
                        text = "未发现重复。新下载的媒体会由后台任务自动计算内容哈希与画面指纹（电量/存储充足时），稍后再看。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                duplicateGroupsList.forEach { group ->
                    // 用户保留策略：未选 = 全部保留（无任何默认删除）
                    var keepId by remember { mutableStateOf<String?>(null) }
                    val largest = group.items.maxByOrNull { it.fileSize.coerceAtLeast(0L) }
                    com.ed.edqiu.ui.components.ContentSurface(
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                        allowRealRefraction = false
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "${group.kind.label} · ${group.items.size} 条",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            // 预览对比：组内成员缩略图并排（64dp 方块，与卡片封面同源）
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                group.items.forEach { member ->
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.size(64.dp)
                                    ) {
                                        ThumbnailWithFallback(
                                            thumbnailUrl = member.thumbnail,
                                            videoFilePath = member.filePath,
                                            modifier = Modifier.fillMaxSize(),
                                            contentScale = ContentScale.Crop,
                                            preferLocalFrame = member.thumbnail.isBlank()
                                        )
                                    }
                                }
                            }
                            largest?.let {
                                Text(
                                    text = "建议保留（最大文件）：${it.title.take(24)} · ${formatFileSize(it.fileSize)}。默认全部保留，删除只由你逐条点按。",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            group.items.forEach { member ->
                                val isKeep = keepId == member.id
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = member.title.take(30).ifBlank {
                                                member.filePath.substringAfterLast('/')
                                            },
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${formatFileSize(member.fileSize)} · ${member.quality}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    TextButton(onClick = {
                                        keepId = if (isKeep) null else member.id
                                    }) {
                                        Text(
                                            if (isKeep) "保留中" else "设为保留",
                                            color = if (isKeep) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    // 删除永远显式逐条确认走回收站；保留中的条目不给删除钮
                                    if (!isKeep) {
                                        TextButton(onClick = {
                                            // 阶段4 S5 红线：删除一律走回收站（不直删文件）
                                            mediaLibVm.moveToTrash(listOf(member))
                                        }) { Text("移入回收站", color = MaterialTheme.colorScheme.error) }
                                    }
                                }
                            }
                            TextButton(onClick = { keepId = null }) {
                                Text("全部保留", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }
    }

    // ── S7 文件缺失面板（查看 / 重新定位；扫描入口=刷新媒体库）──
    if (showMissing) {
        ModalBottomSheet(onDismissRequest = { showMissing = false }) {
            MissingMediaPanel(
                entries = missingItems,
                onRelocate = launchRelocate,
                onDismiss = { showMissing = false }
            )
        }
    }
}

/**
 * 媒体库固定标题条（2026-10-22 方案A v4，对称收件箱；2026-11-07 对称重排）。
 *
 * 主行元素固定不滚：搜索（左）+ 「媒体库」标题 + 数据副行（件数·占用，随
 * collapse 折叠收 0）+ 刷新（右）——两侧 44dp 圆钮等宽，标题真居中；
 * E 徽章退役（品牌已在开屏/头像体现）。搜索条/视图行/筛选数据卡
 * 仍在列表内随内容滚走——滚动后顶上只剩一条紧凑标题行。
 */

@Composable
private fun LibraryHeader(
    syncMessage: String?,
    grouped: Boolean,
    onGroupToggle: () -> Unit,
    // 2026-10-24 排序重构：下载时间（默认）/发布时间可切换
    sortMode: LibrarySortMode,
    onSortToggle: () -> Unit,
    // 2026-10-24 排版重排：升级入口从固定条移入本操作行
    upgrading: Boolean,
    upgradeLabel: String,
    onUpgrade: () -> Unit,
    // 2026-09-15 v2 批次5：文本搜索（文案/作者/文件名）
    searchActive: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    // 2026-09-15 v2 批次3：pHash 查重入口
    duplicateCount: Int,
    onOpenDuplicates: () -> Unit,
    // ── 阶段4 S7：缺失条目入口 ──
    missingCount: Int,
    onOpenMissing: () -> Unit,
    // ── 阶段4 S3/S4/S5：合集/标签/回收站/多选 ──
    browsingLabel: String?,
    onExitBrowsing: () -> Unit,
    onOpenCollections: () -> Unit,
    onOpenTags: () -> Unit,
    onOpenTrash: () -> Unit,
    trashCount: Int,
    // 合集/标签数量角标
    collectionCount: Int,
    tagCount: Int,
    selectionMode: Boolean,
    onToggleSelection: () -> Unit
) {
    // 方案A v4（2026-10-22）→ 2026-10-24 排版精简：主行已上移固定条；本区从
    // 「L2 大卡整块包裹」改为直接浮在壁纸上的轻量元素（搜索条/筛选胶囊/视图行）——
    // 与收件箱筛选胶囊同语言，削减头部栈高度与视觉噪音（用户反馈排版怪）。
    Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // ── 搜索条（展开时出现，2026-09-15 批次5）──
            AnimatedVisibility(visible = searchActive) {
                EdqiuTextField(
                    value = searchQuery,
                    onValueChange = onSearchQueryChange,
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = "搜索文案、作者或文件名",
                    singleLine = true
                )
            }
            // ── 视图行：排序切换 + 分组切换 pill（低频操作次行）──
            // 2026-10-24 排序重构：默认「按下载时间」（刚下完的在最上——旧发布时间排序
            // 让今天下载的老作品沉底，用户困惑根源）；点击在 下载/发布 时间间切换并持久化
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 升级 pill（2026-10-24 自固定条标题行移入）
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                    modifier = Modifier.pressableNoRipple(enabled = !upgrading) { onUpgrade() }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        if (upgrading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(12.dp),
                                strokeWidth = 1.5.dp,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Text(
                            text = upgradeLabel,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                    modifier = Modifier.pressableNoRipple { onSortToggle() }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.Sort,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = sortMode.label,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                Surface(
                    shape = CircleShape,
                    color = if (grouped) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f)
                    else MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.55f),
                    border = BorderStroke(
                        1.dp,
                        if (grouped) MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                        else MaterialTheme.colorScheme.outline.copy(alpha = 0.18f)
                    ),
                    modifier = Modifier.pressableNoRipple { onGroupToggle() }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            if (grouped) Icons.Outlined.ViewStream else Icons.Outlined.ViewAgenda,
                            contentDescription = null,
                            tint = if (grouped) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = if (grouped) "按作者·日期分组" else "作品分组",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = if (grouped) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                // 查重入口（2026-09-15 批次3）：仅检出重复组时显示
                if (duplicateCount > 0) {
                    Spacer(Modifier.width(8.dp))
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f)),
                        modifier = Modifier.pressableNoRipple { onOpenDuplicates() }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                Icons.Outlined.FileCopy,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "重复 $duplicateCount 组",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
            // 筛选胶囊行已上移固定区（title 正下方）

            // ── 浏览横幅（阶段4：合集/标签/智能合集成员视图）──
            browsingLabel?.let { label ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Outlined.Collections,
                            null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(7.dp))
                        Text(
                            text = label,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "退出",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.pressableNoRipple(onClick = onExitBrowsing)
                        )
                    }
                }
            }

            // ── 管理操作行（阶段4 S3/S4/S5）：合集 / 标签 / 回收站 / 多选 ──
            Row(verticalAlignment = Alignment.CenterVertically) {
                HeaderManagePill(
                    icon = { Icon(Icons.Outlined.Collections, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(14.dp)) },
                    label = "合集 $collectionCount",
                    onClick = onOpenCollections
                )
                Spacer(Modifier.width(8.dp))
                HeaderManagePill(
                    icon = { Icon(Icons.Outlined.Label, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(14.dp)) },
                    label = "标签 $tagCount",
                    onClick = onOpenTags
                )
                Spacer(Modifier.width(8.dp))
                HeaderManagePill(
                    icon = { Icon(Icons.Outlined.DeleteSweep, null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(14.dp)) },
                    label = if (trashCount > 0) "回收站 $trashCount" else "回收站",
                    onClick = onOpenTrash
                )
                Spacer(Modifier.width(8.dp))
                HeaderManagePill(
                    icon = { Icon(Icons.Outlined.FolderOpen, null, tint = if (missingCount > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(14.dp)) },
                    label = if (missingCount > 0) "缺失 $missingCount" else "缺失",
                    onClick = onOpenMissing
                )
                Spacer(Modifier.width(8.dp))
                HeaderManagePill(
                    icon = {
                        Icon(
                            if (selectionMode) Icons.Filled.CheckCircle else Icons.Outlined.AddToPhotos,
                            null,
                            tint = if (selectionMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp)
                        )
                    },
                    label = if (selectionMode) "退出多选" else "多选",
                    onClick = onToggleSelection
                )
            }

            // 同步状态
            syncMessage?.let { message ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.45f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Outlined.Refresh,
                            null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(7.dp))
                        Text(
                            message,
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
}

/** 管理操作 pill（阶段4 S3/S4/S5 管理行，样式对齐视图行 pill）。 */
@Composable
private fun HeaderManagePill(
    icon: @Composable () -> Unit,
    label: String,
    onClick: () -> Unit
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
        modifier = Modifier.pressableNoRipple(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            icon()
            Text(
                text = label,
                fontSize = 11.sp,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
internal fun LibraryHeaderIconButton(
    onClick: () -> Unit,
    contentDescription: String,
    content: @Composable () -> Unit
) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .semantics {
                this.contentDescription = contentDescription
                role = Role.Button
            }
            .pressableNoRipple { onClick() },
        contentAlignment = Alignment.Center
    ) {
        GlassSurface(
            tier = GlassTier.L3,
            shape = CircleShape,
            modifier = Modifier.size(44.dp)
        ) {
            // 固定视觉圆钮 44dp；外层 48dp 负责满足最小触控目标。
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                content()
            }
        }
    }
}

@Composable
private fun EmptyLibraryState(onScan: () -> Unit) {
    com.ed.edqiu.ui.components.ContentSurface(
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                modifier = Modifier.size(58.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Movie, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(30.dp))
                }
            }
            Text("还没有可播放媒体", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            Text(
                "下载完成的视频、图片和本地扫描结果会统一放在这里。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
            Button(onClick = onScan) {
                Icon(Icons.Outlined.FolderOpen, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(8.dp))
                Text("扫描下载目录")
            }
        }
    }
}

private fun LazyGridScope.renderLibraryPostStacks(
    stacks: List<LibraryMediaStack>,
    selectionMode: Boolean,
    expandedPostKeys: Set<String>,
    onToggleExpanded: (String) -> Unit,
    onStartSelection: (LibraryMediaStack) -> Unit,
    cardFor: @Composable (DownloadHistoryEntity) -> Unit,
) {
    stacks.forEach { stack ->
        when {
            !stack.isStack -> items(stack.items, key = { it.id }) { cardFor(it) }
            selectionMode || stack.key in expandedPostKeys -> {
                item(
                    key = "post_stack_header_${stack.key}",
                    span = { androidx.compose.foundation.lazy.grid.GridItemSpan(2) },
                ) {
                    PostStackExpandedHeader(
                        stack = stack,
                        canCollapse = !selectionMode,
                        onCollapse = { onToggleExpanded(stack.key) },
                    )
                }
                items(stack.items, key = { it.id }) { cardFor(it) }
            }
            else -> item(key = "post_stack_${stack.key}") {
                PostMediaStackCard(
                    stack = stack,
                    onExpand = { onToggleExpanded(stack.key) },
                    onLongPress = { onStartSelection(stack) },
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PostMediaStackCard(
    stack: LibraryMediaStack,
    onExpand: () -> Unit,
    onLongPress: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val gesturePolicy = mediaLibraryGesturePolicy(LocalPrivacyBlur.current)
    val previewItems = stack.items.take(3).asReversed()
    val imageCount = stack.items.count { it.mediaType == MediaType.IMAGE }
    val videoCount = stack.items.count { it.mediaType == MediaType.VIDEO }
    com.ed.edqiu.ui.components.ContentSurface(
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .jellyPressScale(pressed)
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onExpand,
                onLongClick = if (gesturePolicy.selectOnLongPress) onLongPress else null,
            ),
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clipToBounds(),
            ) {
                PrivacyGateBox(
                    enabled = gesturePolicy.revealOnLongPress,
                    modifier = Modifier.matchParentSize().clipToBounds(),
                ) {
                    previewItems.forEachIndexed { index, entity ->
                        val inset = ((previewItems.lastIndex - index) * 7).dp
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(inset)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.Black),
                        ) {
                            ThumbnailWithFallback(
                                thumbnailUrl = entity.thumbnail,
                                videoFilePath = entity.filePath,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop,
                                frameOffsetSeconds = ((entity.mediaIndex ?: 1).coerceAtLeast(1) * 1.7f).coerceAtMost(12f),
                                preferLocalFrame = entity.thumbnail.isBlank(),
                            )
                            if (entity.mediaType == MediaType.VIDEO) {
                                Surface(
                                    color = Color.Black.copy(alpha = 0.45f),
                                    shape = CircleShape,
                                    modifier = Modifier.align(Alignment.Center),
                                ) {
                                    Icon(
                                        Icons.Outlined.PlayArrow,
                                        contentDescription = "视频",
                                        tint = Color.White,
                                        modifier = Modifier.padding(5.dp).size(16.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                if (stack.items.size > previewItems.size) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.62f),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
                    ) {
                        Text(
                            text = "+${stack.items.size - previewItems.size}",
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
                if (gesturePolicy.revealOnLongPress) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.55f),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp),
                    ) {
                        Text(
                            text = "按住 3 秒查看",
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    Icons.Outlined.Collections,
                    contentDescription = "同一链接下的媒体作品堆叠预览",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(15.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "同一链接 · ${stack.items.size} 个媒体",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = listOfNotNull(
                            "${imageCount} 张图片".takeIf { imageCount > 0 },
                            "${videoCount} 个视频".takeIf { videoCount > 0 },
                        ).joinToString(" · "),
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(Icons.Outlined.ViewAgenda, contentDescription = "展开媒体", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun PostStackExpandedHeader(
    stack: LibraryMediaStack,
    canCollapse: Boolean,
    onCollapse: () -> Unit,
) {
    val imageCount = stack.items.count { it.mediaType == MediaType.IMAGE }
    val videoCount = stack.items.count { it.mediaType == MediaType.VIDEO }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "同一链接 · ${stack.items.size} 个媒体",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "${imageCount} 张图片 · ${videoCount} 个视频，可逐项操作",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (canCollapse) TextButton(onClick = onCollapse) { Text("收起") }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GridMediaCard(
    entity: DownloadHistoryEntity,
    onPlay: (coverBounds: Rect?) -> Unit,
    onShare: () -> Unit,
    onDelete: (deleteLocalFile: Boolean) -> Unit,
    // 阶段4 v18 收藏链路：卡片菜单「收藏/取消收藏」
    onToggleFavorite: () -> Unit = {},
    // ── 阶段4 S5 多选 ──
    selectionMode: Boolean = false,
    selected: Boolean = false,
    onToggleSelect: () -> Unit = {},
    onLongPress: () -> Unit = {},
    // ── 阶段4 S3 卡片菜单扩展：加入合集 / 打标 / 合集视图专属动作 ──
    onAddToCollection: () -> Unit = {},
    onManageTags: () -> Unit = {},
    onRemoveFromCollection: (() -> Unit)? = null,
    onSetCover: (() -> Unit)? = null,
    // ── 阶段4 S7：文件缺失条目「重新定位」（SAF 文件选择器）──
    onRelocate: () -> Unit = {},
    // 播放返回定位的落点来源
    onCoverBounds: ((Rect) -> Unit)? = null,
    // 容器变形退场：true 时信息行隐藏（播放层正缩小飞向本卡片）
    infoHidden: Boolean = false,
    // 落位确认高亮（主色描边脉冲，限时 3s）
    highlighted: Boolean = false
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    var showDelete by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    // 共享封面过渡：封面区域窗口坐标边界，点击时作为「封面飞入全屏」几何起点
    var coverBounds by remember { mutableStateOf<Rect?>(null) }
    val frameOffset = ((entity.mediaIndex ?: 1).coerceAtLeast(1) * 1.7f).coerceAtMost(12f)
    val privacyMode = LocalPrivacyBlur.current
    val gesturePolicy = mediaLibraryGesturePolicy(privacyMode)

    // 落位脉冲（限时 3s 后转静态描边——无限脉冲=持续帧源，冻结攻坚定案）
    val pulseColor = MaterialTheme.colorScheme.primary
    val pulseAlpha = if (highlighted) {
        var pulsing by remember { mutableStateOf(true) }
        androidx.compose.runtime.LaunchedEffect(Unit) {
            kotlinx.coroutines.delay(3000L)
            pulsing = false
        }
        if (pulsing) {
            rememberInfiniteTransition(label = "locatePulse").animateFloat(
                initialValue = 0.9f,
                targetValue = 0.25f,
                animationSpec = infiniteRepeatable(
                    animation = androidx.compose.animation.core.tween(durationMillis = 300, easing = LinearEasing),
                    repeatMode = androidx.compose.animation.core.RepeatMode.Reverse
                ),
                label = "locatePulseAlpha"
            ).value
        } else 0.6f
    } else null

    com.ed.edqiu.ui.components.ContentSurface(
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .jellyPressScale(pressed)
            .drawWithContent {
                drawContent()
                val alpha = pulseAlpha ?: return@drawWithContent
                val strokeWidth = 2.5.dp.toPx()
                drawRoundRect(
                    color = pulseColor.copy(alpha = alpha),
                    topLeft = Offset(strokeWidth / 2f, strokeWidth / 2f),
                    size = Size(size.width - strokeWidth, size.height - strokeWidth),
                    cornerRadius = CornerRadius(16.dp.toPx()),
                    style = Stroke(width = strokeWidth)
                )
            }
            // 多选模式：点按=切换选中；常态：点按=播放，长按=进入多选并选中（S5）
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = { if (selectionMode) onToggleSelect() else onPlay(coverBounds) },
                onLongClick = if (gesturePolicy.selectOnLongPress) onLongPress else null
            )
    ) {
        Column {
            // ── 封面区：1:1 方形（双列网格），点击即播放 ──
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .onGloballyPositioned {
                        coverBounds = it.boundsInWindow()
                        onCoverBounds?.invoke(it.boundsInWindow())
                    }
            ) {
                // 隐私模式（2026-11-07）：封面模糊+按住查看；播放钮/时长/菜单保持清晰。
                // clipToBounds 把模糊外溢裁回封面矩形，不污染下方信息行
                PrivacyGateBox(
                    enabled = gesturePolicy.revealOnLongPress,
                    modifier = Modifier.matchParentSize().clipToBounds()
                ) {
                    ThumbnailWithFallback(
                        thumbnailUrl = entity.thumbnail,
                        videoFilePath = entity.filePath,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                        frameOffsetSeconds = frameOffset,
                        preferLocalFrame = entity.thumbnail.isBlank()
                    )
                    Box(modifier = Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.08f)))
                }
                if (gesturePolicy.revealOnLongPress) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.55f),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp),
                    ) {
                        Text(
                            text = "按住 3 秒查看",
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
                // 播放指示（视频）：中央半透明圆钮
                if (entity.mediaType == MediaType.VIDEO) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.38f),
                        shape = CircleShape,
                        modifier = Modifier.align(Alignment.Center)
                    ) {
                        Icon(
                            Icons.Outlined.PlayArrow, null, tint = Color.White,
                            modifier = Modifier.padding(8.dp).size(20.dp)
                        )
                    }
                }
                // 阶段4 v18 收藏角标（左上角红心；多选模式下让位给勾选框）
                if (entity.isFavorite && !selectionMode) {
                    Icon(
                        Icons.Filled.Favorite,
                        contentDescription = "已收藏",
                        tint = Color(0xFFE11D48),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(8.dp)
                            .size(16.dp)
                    )
                }
                // 阶段4 S5 多选勾选框（左上角）
                if (selectionMode) {
                    Icon(
                        if (selected) Icons.Filled.CheckCircle else Icons.Outlined.AddToPhotos,
                        contentDescription = if (selected) "已选中" else "未选中",
                        tint = if (selected) MaterialTheme.colorScheme.primary else Color.White,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(8.dp)
                            .size(18.dp)
                    )
                }
                // 阶段4 S7：文件缺失角标（左下角；与时长胶囊同款样式）
                if (entity.fileMissing && !selectionMode) {
                    Surface(
                        color = Color(0xFFE11D48).copy(alpha = 0.85f),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.align(Alignment.BottomStart).padding(8.dp)
                    ) {
                        Text(
                            text = "文件缺失",
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Black,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                }
                // 时长胶囊（视频，右下角）
                if (entity.mediaType == MediaType.VIDEO && entity.duration > 0) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.52f),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp)
                    ) {
                        Text(
                            text = formatDuration(entity.duration),
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Black,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                }
                // 菜单（右上角）：分享 / 删除
                Box(modifier = Modifier.align(Alignment.TopEnd).padding(6.dp)) {
                    CircleIconAction(onClick = { showMenu = true }) {
                        Icon(Icons.Outlined.MoreVert, null, tint = Color.White, modifier = Modifier.size(15.dp))
                    }
                    DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                        DropdownMenuItem(
                            text = { Text("分享") },
                            leadingIcon = { Icon(Icons.Outlined.Share, null) },
                            onClick = { showMenu = false; onShare() }
                        )
                        // 阶段4 v18 收藏（卡片菜单项，对齐现有 分享/删除 菜单风格）
                        DropdownMenuItem(
                            text = { Text(if (entity.isFavorite) "取消收藏" else "收藏") },
                            leadingIcon = {
                                Icon(
                                    if (entity.isFavorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                                    null,
                                    tint = if (entity.isFavorite) Color(0xFFE11D48) else MaterialTheme.colorScheme.onSurface
                                )
                            },
                            onClick = { showMenu = false; onToggleFavorite() }
                        )
                        // ── 阶段4 S3：加入合集 / 打标 ──
                        DropdownMenuItem(
                            text = { Text("加入合集") },
                            leadingIcon = { Icon(Icons.Outlined.Collections, null) },
                            onClick = { showMenu = false; onAddToCollection() }
                        )
                        DropdownMenuItem(
                            text = { Text("标签") },
                            leadingIcon = { Icon(Icons.Outlined.Label, null) },
                            onClick = { showMenu = false; onManageTags() }
                        )
                        // ── 阶段4 S3：合集浏览视图专属（移出合集 / 设为封面）──
                        if (onRemoveFromCollection != null) {
                            DropdownMenuItem(
                                text = { Text("移出合集") },
                                leadingIcon = { Icon(Icons.Outlined.Delete, null) },
                                onClick = { showMenu = false; onRemoveFromCollection() }
                            )
                        }
                        if (onSetCover != null) {
                            DropdownMenuItem(
                                text = { Text("设为合集封面") },
                                leadingIcon = { Icon(Icons.Outlined.Image, null) },
                                onClick = { showMenu = false; onSetCover() }
                            )
                        }
                        // ── 阶段4 S7：文件缺失条目提供「重新定位」（SAF 选定新位置，
                        // 内容拷回下载目录并清标记，不静默清行）──
                        if (entity.fileMissing) {
                            DropdownMenuItem(
                                text = { Text("重新定位") },
                                leadingIcon = { Icon(Icons.Outlined.FolderOpen, null) },
                                onClick = { showMenu = false; onRelocate() }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("删除") },
                            leadingIcon = { Icon(Icons.Outlined.Delete, null, tint = Color(0xFFE11D48)) },
                            onClick = { showMenu = false; showDelete = true }
                        )
                    }
                }
            }
            // ── 信息行：作者 + 画质（容器变形退场时隐藏）──
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer { alpha = if (infoHidden) 0f else 1f }
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                Icon(
                    if (entity.mediaType == MediaType.IMAGE) Icons.Outlined.Image else Icons.Outlined.VideoLibrary,
                    null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    text = mediaAuthorOf(entity),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = entity.quality.ifBlank { "·" },
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
    }

    if (showDelete) {
        // 阶段4 S5：删除一律走回收站——文件移入 .trash/（30 天内可恢复），绝不直接真删
        SmoothAlertDialog(
            onDismissRequest = { showDelete = false },
            title = { Text("删除媒体") },
            text = { Text("文件将移入回收站（30 天内可恢复，之后自动清除）。也可以只移除媒体库记录、保留文件。") },
            confirmButton = { TextButton(onClick = { showDelete = false; onDelete(true) }) { Text("移入回收站") } },
            dismissButton = { TextButton(onClick = { showDelete = false; onDelete(false) }) { Text("仅移除记录") } }
        )
    }
}

@Composable
private fun CircleIconAction(onClick: () -> Unit, danger: Boolean = false, content: @Composable () -> Unit) {
    // 48dp 为可触控区域，内部胶囊维持 30dp 视觉尺寸，避免图标显得突兀。
    Box(
        modifier = Modifier.size(48.dp).pressableNoRipple { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Surface(
            color = if (danger) Color(0xFFE11D48).copy(alpha = 0.78f) else Color.Black.copy(alpha = 0.48f),
            shape = CircleShape,
            modifier = Modifier.size(30.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                content()
            }
        }
    }
}

private fun mediaAuthorOf(entity: DownloadHistoryEntity): String =
    entity.uploader.ifBlank {
        entity.title.substringBefore("_").takeIf { it.isNotBlank() && it != entity.title }
            ?: File(entity.filePath).nameWithoutExtension.substringBefore("_").ifBlank { "unknown" }
    }

private fun formatDuration(millis: Long): String {
    val totalSec = (millis / 1000).coerceAtLeast(0L)
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) String.format(Locale.getDefault(), "%d:%02d:%02d", h, m, s)
    else String.format(Locale.getDefault(), "%02d:%02d", m, s)
}

internal fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val mb = bytes / 1024f / 1024f
    return if (mb >= 1024f) String.format(Locale.getDefault(), "%.1f GB", mb / 1024f)
    else String.format(Locale.getDefault(), "%.1f MB", mb)
}

/**
 * 文件缺失面板（阶段4 S7）：缺失条目清单 + 逐条「重新定位」。
 * 标记由 DirectoryScanner 扫描核验写入（刷新媒体库/自动扫描/周期扫描都是批量入口）；
 * 重定位走 SAF 文件选择器，选定文件内容拷回下载目录并清标记——绝不静默清行。
 */
@Composable
private fun MissingMediaPanel(
    entries: List<DownloadHistoryEntity>,
    onRelocate: (DownloadHistoryEntity) -> Unit,
    onDismiss: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "文件缺失",
            fontSize = 17.sp,
            fontWeight = FontWeight.Black,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = "以下 ${entries.size} 条记录的文件不在原位置（被移动/删除，或存储卷未挂载）。记录已保留、收藏与合集不受影响：点「重新定位」选定现位置的文件即可恢复；也可在文件管理器中把文件放回原路径后刷新媒体库。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (entries.isEmpty()) {
            Text(
                text = "没有缺失条目。文件被外部移动后，刷新媒体库即可在此看到。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        entries.forEach { entity ->
            GlassSurface(
                tier = GlassTier.L1,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = entity.title.take(32).ifBlank {
                                entity.filePath.substringAfterLast('/')
                            },
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${formatFileSize(entity.fileSize)} · ${entity.quality}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(onClick = { onRelocate(entity) }) {
                        Text("重新定位", color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
        TextButton(onClick = onDismiss) { Text("关闭") }
    }
}
