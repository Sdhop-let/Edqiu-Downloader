package com.ed.edqiu.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.navigation.NavType
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.ed.edqiu.ui.screens.DownloadScreen
import com.ed.edqiu.ui.screens.MediaLibraryScreen
import com.ed.edqiu.ui.screens.PlayerScreen
import com.ed.edqiu.viewmodel.DownloadViewModel
import com.ed.edqiu.viewmodel.HistoryViewModel
import com.ed.edqiu.viewmodel.PlayerViewModel
import com.ed.edqiu.ui.components.EdqiuIcons
import com.ed.edqiu.ui.components.LiquidTab
import com.ed.edqiu.ui.components.LiquidTabBar
import com.ed.edqiu.ui.components.LocalAppBackdrop
import com.ed.edqiu.ui.util.rememberReduceMotion
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import kotlinx.coroutines.flow.map

/** 二级页 Shared Axis 过渡曲线（2026-09-30 规格）：spring 回弹 */
private fun secondarySpringFloat() = spring<Float>(dampingRatio = 0.85f, stiffness = 380f)

/**
 * 把缩放坐标系（Scaffold graphicsLayer 中心锚点缩放）中的矩形换算回原尺寸坐标。
 * 2026-09-30 v1.6.9 退场定位用：媒体库卡片在收尾动画期间上报的窗口矩形
 * 处于 0.92~1 的实时缩放空间内，必须除以当时缩放比展开回 reveal=1 的位置，
 * 播放层才能精确缩小落到卡片封面上（否则落点整体向屏幕中心偏移最多 ~8%）。
 */
private fun Rect.scaleBackAroundScreenCenter(center: Offset, scale: Float): Rect {
    if (scale <= 0.001f) return this
    val inv = 1f / scale
    return Rect(
        center.x + (left - center.x) * inv,
        center.y + (top - center.y) * inv,
        center.x + (right - center.x) * inv,
        center.y + (bottom - center.y) * inv
    )
}

private fun secondarySpringOffset() = spring<IntOffset>(
    dampingRatio = 0.85f,
    stiffness = 380f,
    visibilityThreshold = IntOffset.VisibilityThreshold
)

/** 二级页前进：详情页自右滑入整屏 + 淡入 */
private fun secondaryEnter() = slideInHorizontally(secondarySpringOffset()) { it } +
    fadeIn(secondarySpringFloat())

/** 二级页前进时下层列表页：向左滑出 1/4 屏 + 淡出 */
private fun secondaryExit() = slideOutHorizontally(secondarySpringOffset()) { -it / 4 } +
    fadeOut(secondarySpringFloat())

/** 二级页返回（自动反向）：列表页自左 1/4 滑回 + 淡入 */
private fun secondaryPopEnter() = slideInHorizontally(secondarySpringOffset()) { -it / 4 } +
    fadeIn(secondarySpringFloat())

/** 二级页返回（自动反向）：详情页向右滑出整屏 + 淡出 */
private fun secondaryPopExit() = slideOutHorizontally(secondarySpringOffset()) { it } +
    fadeOut(secondarySpringFloat())

/** Tab 切换进入：水平位移 + 轻微放大（0.95→1）+ 淡入，新页延迟 50ms 与旧页重叠 */
private fun tabSwitchEnter(fromLeft: Boolean) =
    slideInHorizontally(tween(300, delayMillis = 50, easing = FastOutSlowInEasing)) {
        if (fromLeft) -it else it
    } +
    scaleIn(tween(300, delayMillis = 50, easing = FastOutSlowInEasing), initialScale = 0.95f) +
    fadeIn(tween(300, delayMillis = 50, easing = FastOutSlowInEasing))

/** Tab 切换退出：向左/右滑出 + 轻微缩小（1→0.95）+ 淡出 */
private fun tabSwitchExit(toLeft: Boolean) =
    slideOutHorizontally(tween(300, easing = FastOutSlowInEasing)) {
        if (toLeft) -it else it
    } +
    scaleOut(tween(300, easing = FastOutSlowInEasing), targetScale = 0.95f) +
    fadeOut(tween(300, easing = FastOutSlowInEasing))

sealed class Screen(val route: String, val label: String, val icon: ImageVector) {
    data object Download : Screen("download", "下载", Icons.Outlined.TaskAlt)
    data object Library : Screen("library", "媒体库", EdqiuIcons.Media)
    data object Inbox : Screen("edqiu_inbox", "收件箱", EdqiuIcons.Inbox)
    data object Trash : Screen("edqiu_trash", "回收站", Icons.Outlined.Delete)
    data object Settings : Screen("settings", "我的", EdqiuIcons.Profile)
    /** 二级页：收件箱设置（分组过滤） */
    data object EdqiuSettings : Screen("edqiu_settings", "收件箱设置", Icons.Outlined.Settings)
    /** 二级页：下载诊断（阶段 2 任务书 5.5 下载监控中心） */
    data object Diagnostics : Screen("edqiu_diagnostics", "下载诊断", Icons.Outlined.TaskAlt)
    /** 二级页：作者作品 */
    data object Authors : Screen("edqiu_authors", "作者作品", EdqiuIcons.Profile)
}

/**
 * 「我的」页二级导航能力（由 AppNavigation 构造，注入给 settingsContent）。
 */
class MineNav(
    val openDownloadCenter: () -> Unit,
    val openTrash: () -> Unit,
    val openEdqiuSection: (String) -> Unit,
    val openAuthors: () -> Unit,
    /** 作品订阅页（2026-10 真正作品订阅，独立二级页浮层）。 */
    val openSubscription: () -> Unit = {},
    /** 备份中心（2026-10 独立中心：连接/进度/历史 + 立即同步，复用媒体备份浮层）。 */
    val openBackupCenter: () -> Unit = {},
)

@Composable
fun AppNavigation(
    inboxContent: (@Composable () -> Unit)? = null,
    trashContent: (@Composable (onBack: () -> Unit) -> Unit)? = null,
    settingsContent: (@Composable (mineNav: MineNav) -> Unit)? = null,
    edqiuSettingsContent: (@Composable (section: String?, onBack: () -> Unit, onOpenDiagnostics: () -> Unit) -> Unit)? = null,
    /** 下载诊断二级页（阶段 2 任务书 5.5，设置「更新与工具」入口跳转）。 */
    diagnosticsContent: (@Composable (onBack: () -> Unit) -> Unit)? = null,
    onOpenMediaBackup: (() -> Unit)? = null,
    onOpenSubscription: (() -> Unit)? = null,
    authorsContent: (@Composable (onBack: () -> Unit) -> Unit)? = null,
    // 2026-10：胶囊反馈回调（宿主全局 CapsuleFeedbackController），接线到 PlayerScreen
    onFeedback: ((com.ed.edqiu.ui.components.FeedbackKind, String) -> Unit)? = null,
    floatingTabBarEnabled: Boolean = true,
    liquidGlassEnabled: Boolean = true,
    predictiveBackEnabled: Boolean = true,
    // 2026-10 修复：浮层（详情/网盘备份/媒体备份）打开时须屏蔽 NavHost 的返回处理——
    // BackHandler 后注册者优先，本文件的返回 Handler 注册晚于 AppNav 的浮层返回，
    // 若不屏蔽，浮层开着按返回会先弹走底下的导航栈（肉眼不可见），连按数次后
    // 浮层关闭时露出的已是起点页（如收件箱），用户视角=「返回后页面不对/返回无效」
    navBackGated: Boolean = false
) {
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination

    // 返回处理（2026-09-29 二分实验）：恢复普通 BackHandler——18:44 实证存在它时
    // mIsAnimationCallback=true（predictive progress 正常分发），删除后变 false。
    // 疑似其 enabled 状态变化触发 dispatcher 重新向平台注册 ANIMATION 回调
    BackHandler(enabled = !navBackGated && navController.previousBackStackEntry != null) {
        android.util.Log.e("BackDispatch", "NAVHOST BH fired gated=$navBackGated")
        navController.popBackStack()
    }
    // 2026-10-21 清理：旧「下载器」Home 模式（edqiuMode=false 分支）已随
    // HomeScreen / HomeViewModel / UrlInputBar / VideoInfoCard 一并删除——
    // EdqiuApp 恒定注入 inboxContent，该分支从未生效（死代码）。
    // 「下载」路由保留（功能在路由与我的页入口，不在 Tab）
    val tabScreens = remember { listOf(Screen.Inbox, Screen.Library, Screen.Settings) }
    val startDestination = Screen.Inbox.route

    // Tab 切换统一入口：悬浮底栏与标准底栏共用（popUpTo 起点 + saveState/restoreState）
    val selectTab: (Int) -> Unit = { index ->
        val screen = tabScreens[index]
        navController.navigate(screen.route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    val downloadViewModel: DownloadViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
    val historyViewModel: HistoryViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
    val playerViewModel: PlayerViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
    // 屏幕中心（Scaffold 缩放锚点）：退场定位矩形的缩放换算基准
    val locateConfiguration = LocalConfiguration.current
    val locateDensity = LocalDensity.current
    val screenCenter = remember(locateConfiguration, locateDensity) {
        with(locateDensity) {
            Offset(
                locateConfiguration.screenWidthDp.dp.toPx() / 2f,
                locateConfiguration.screenHeightDp.dp.toPx() / 2f
            )
        }
    }

    var playerFilePath by rememberSaveable { mutableStateOf<String?>(null) }
    var playerVisible by rememberSaveable { mutableStateOf(false) }
    // 2026-09-30 v1.6.8 播放返回定位：退场时 PlayerScreen 回调当前视频路径，
    // 媒体库滚动定位该视频卡片（滑动切过视频后返回定位切到的那条）。
    // 打开播放器时必须清空，避免沿用上一次的定位目标
    var playerLocatePath by remember { mutableStateOf<String?>(null) }
    // Slidr 背景（2026-09-30）：背景还原进度 0=播放层盖住（页面缩至 0.92+压暗），
    // 1=播放层完全滑出（页面复原）。由 PlayerScreen 拖拽/滑入滑出实时上报
    var playerBgReveal by remember { mutableStateOf(1f) }
    // 容器变形转场（2026-09-30 第二版）：
    // - originBounds = 进场几何起点（媒体库点击卡片回传的封面矩形）
    // - targetBounds = 退场几何终点（媒体库定位滚动后回传的目标卡片封面矩形）
    // - infoHiddenFor/infoRevealed = 退场期间隐藏目标卡片信息区（作者/文案/下载），
    //   播放层缩小落定后放行 → 卡片信息淡入
    var playerOriginBounds by remember { mutableStateOf<Rect?>(null) }
    var playerTargetBounds by remember { mutableStateOf<Rect?>(null) }
    var infoHiddenFor by remember { mutableStateOf<String?>(null) }
    var infoRevealed by remember { mutableStateOf(false) }
    // 2026-09-30 v1.6.9：移除退场后的迷你播放条胶囊（用户反馈不符合预期：
    // 退出到媒体库后底部多出一条显示标题的胶囊，且仅短暂闪现 620ms 即消失）。
    // 播放器退场即完全收起，媒体库恢复原样。

    val showBottomBar = currentDestination?.route in tabScreens.map { it.route } && playerFilePath == null
    val selectedTabIndex = tabScreens.indexOfFirst { currentDestination?.hierarchy?.any { h -> h.route == it.route } == true }
        .coerceAtLeast(0)

    // 收件箱用户线待处理数（2026-10-24 死功能救活 + 2026-11-07 上提作用域）：
    // 悬浮栏与回退标准栏都要用（回退栏旧实现没有红点，两形态功能不对等）
    val badgeContext = androidx.compose.ui.platform.LocalContext.current
    val inboxPendingBadge by remember {
        com.ed.edqiu.data.db.EdqiuDatabase.getDatabase(badgeContext)
            .savedLinkDao().observeUserPendingCount()
    }.collectAsStateWithLifecycle(initialValue = 0)

    // ---- 液态玻璃（Backdrop 库）：内层 shell 捕获层 ----
    // shellBackdrop 只记录页面内容（NavHost）；底栏位于捕获链外，
    // 真折射采样「正下方的列表内容」。此处覆盖外层 LocalAppBackdrop 值。
    // 2026-10-22 壁纸舞台配套：捕获底**不再铺 backdropBase 纯色**——透明捕获让
    // 半透明内容（卡片玻璃）以 alpha 进入纹理，底栏 drawBackdrop 输出半透明，
    // 下层 GlassBackground 的壁纸/色场才能透过底栏玻璃可见（透字+透壁纸）。
    // 旧纯色底会把底栏区域盖成不透明色块，壁纸永远被挡。
    val shellBackdrop = rememberLayerBackdrop {
        drawContent()
    }
    CompositionLocalProvider(LocalAppBackdrop provides shellBackdrop) {
    // Tab 路由顺序索引：底栏转场的方向判断用（收件箱/首页 0 → 媒体库 1 → 我的 2）
    val tabRouteIndex = remember(tabScreens) {
        tabScreens.map { it.route }.withIndex().associate { (i, r) -> r to i }
    }
    // 系统「减少动画」（无障碍移除动画/动画时长缩放=0）：全部转场降级为纯淡变
    val reduceMotion = rememberReduceMotion()
    val activePlayerPath = playerFilePath
    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier
                // 容器变形底衬（2026-09-30 第二版）：播放层盖住时页面缩至 0.92，
                // 拖拽/缩小回卡片时随 playerBgReveal（0→1）复原；Scaffold 铺满全屏，
                // graphicsLayer 缩放锚点即屏幕中心。块内读状态 = 逐帧更新层参数不触发重组
                .graphicsLayer {
                    val scale = androidx.compose.ui.util.lerp(0.92f, 1f, playerBgReveal)
                    scaleX = scale
                    scaleY = scale
                },
            containerColor = Color.Transparent,
            // 内容延伸到状态栏后（每个页面 HeaderPanel 自己加 statusBarsPadding）
            contentWindowInsets = WindowInsets(0),
            bottomBar = {
                // 2026-09-28 修复"关闭悬浮底栏后没有任何底栏、无法切换 Tab（卡死当前页）"：
                // 悬浮底栏关闭时回退标准 M3 底部导航栏（containerColor 取 surface，
                // 固定配色下跟随主题中性面），保证两种开关状态下 Tab 切换能力都不缺失
                if (showBottomBar && !floatingTabBarEnabled) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f)
                    ) {
                        tabScreens.forEachIndexed { index, screen ->
                            NavigationBarItem(
                                selected = index == selectedTabIndex,
                                onClick = { selectTab(index) },
                                // 2026-11-07 审计修复：回退底栏补齐红点（旧实现只有悬浮
                                // 栏有 badge，两形态功能不对等）
                                icon = {
                                    if (index == 0 && inboxPendingBadge > 0) {
                                        BadgedBox(badge = {
                                            Badge { Text(if (inboxPendingBadge > 99) "99+" else inboxPendingBadge.toString()) }
                                        }) {
                                            Icon(screen.icon, contentDescription = screen.label)
                                        }
                                    } else {
                                        Icon(screen.icon, contentDescription = screen.label)
                                    }
                                },
                                label = { Text(screen.label) }
                            )
                        }
                    }
                }
            }
        ) { paddingValues ->
            NavHost(
                navController = navController,
                startDestination = startDestination,
                modifier = Modifier
                    // 仅保留系统 inset（状态栏/导航栏），不再为 Tab 额外占位
                    .padding(paddingValues)
                    // 液态玻璃捕获：底栏/卡片折射的采样源 = 此 NavHost 的页面内容
                    .layerBackdrop(shellBackdrop)
                // 底部滚动渐隐（DstOut 擦除带）已于 2026-10-22 移除：
                // ①它把滚入底栏前的内容 alpha 擦成 0，底栏玻璃采样到的是空区域——
                //   「底部透字」直接被它吃掉（对标网易云播放条透字的核心反馈）；
                // ②graphicsLayer(Offscreen) 与 layerBackdrop 同链，离屏 RenderNode 既是
                //   捕获源又是渲染目标，item 内 drawBackdrop 采样后画回同一纹理 = GPU
                //   feedback loop → RenderThread SIGSEGV（2026-10-22 A+ 实机事故）。
                //   移除后结构 = 库 demo 同构（捕获链内无离屏合成层），卡片真折射重开。
                // 内容过渡交给底栏玻璃自身的 vibrancy+blur+lens（真磨砂天然渐变），不再需要擦除带。
                ,
                // 转场（2026-09-30 统一动画规格；系统「减少动画」全部降级为纯淡变）：
                // - Tab↔Tab：水平位移 + 轻微缩放（0.95↔1）+ 淡变，300ms FastOutSlowIn，
                //   新页延迟 50ms 起步形成 ~50ms 轻微重叠；
                // - Tab↔二级页（Shared Axis X，spring 0.85/380）：前进 = 详情自右滑入+淡入、
                //   列表左滑 1/4 屏+淡出；返回自动反向。
                enterTransition = {
                    val from = tabRouteIndex[initialState.destination.route]
                    val to = tabRouteIndex[targetState.destination.route]
                    when {
                        reduceMotion -> fadeIn(tween(150))
                        from == null || to == null -> secondaryEnter()
                        to > from -> tabSwitchEnter(fromLeft = false)
                        else -> tabSwitchEnter(fromLeft = true)
                    }
                },
                exitTransition = {
                    val from = tabRouteIndex[initialState.destination.route]
                    val to = tabRouteIndex[targetState.destination.route]
                    when {
                        reduceMotion -> fadeOut(tween(150))
                        from == null || to == null -> secondaryExit()
                        to > from -> tabSwitchExit(toLeft = true)
                        else -> tabSwitchExit(toLeft = false)
                    }
                },
                popEnterTransition = {
                    val from = tabRouteIndex[initialState.destination.route]
                    val to = tabRouteIndex[targetState.destination.route]
                    when {
                        reduceMotion -> fadeIn(tween(150))
                        // 二级页返回：下层页随 Shared Axis 反向滑回（1/4 视差 + 淡入）
                        from == null || to == null -> secondaryPopEnter()
                        to > from -> tabSwitchEnter(fromLeft = false)
                        else -> tabSwitchEnter(fromLeft = true)
                    }
                },
                popExitTransition = {
                    val from = tabRouteIndex[initialState.destination.route]
                    val to = tabRouteIndex[targetState.destination.route]
                    when {
                        reduceMotion -> fadeOut(tween(150))
                        // 二级页返回：详情页整屏右滑出 + 淡出（前进的自动反向）
                        from == null || to == null -> secondaryPopExit()
                        to > from -> tabSwitchExit(toLeft = true)
                        else -> tabSwitchExit(toLeft = false)
                    }
                }
            ) {
                composable(Screen.Download.route) {
                    DownloadScreen(
                        downloadViewModel = downloadViewModel,
                        historyViewModel = historyViewModel,
                        onBack = { navController.popBackStack() },
                        // 2026-10-24：扫描本地完成反馈走全局胶囊
                        onFeedback = onFeedback,
                        onNavigateToPlayer = { filePath ->
                            // 2026-09-30 容器变形：入口只定位/预载不起播（autoStart=false），
                            // 真正 play() 由 PlayerScreen 展开落定后触发，进场期间无声；
                            // 2026-09-30 v1.6.9：openPlayer 建立类型分流的会话列表
                            // （视频会话只翻视频 / 图片会话只翻图片）
                            playerViewModel.openPlayer(filePath)
                            playerLocatePath = null
                            playerOriginBounds = null
                            playerTargetBounds = null
                            playerFilePath = filePath
                            playerVisible = true
                        }
                    )
                }
                composable(Screen.Library.route) {
                    MediaLibraryScreen(
                        historyViewModel = historyViewModel,
                        onNavigateToPlayer = { filePath, coverBounds ->
                            // 2026-09-30 容器变形：卡片封面矩形作为进场几何起点；
                            // 只预载不起播，play() 在展开落定后触发。
                            // 2026-09-30 v1.6.9：openPlayer 建立类型分流的会话列表
                            playerViewModel.openPlayer(filePath)
                            playerLocatePath = null
                            playerOriginBounds = coverBounds
                            playerTargetBounds = null
                            playerFilePath = filePath
                            playerVisible = true
                        },
                        locateFilePath = playerLocatePath,
                        // 定位滚动落定后回传目标卡片封面矩形（退场缩小终点）
                        // 2026-09-30 v1.6.9：上报矩形处于 Scaffold 实时缩放坐标系
                        //（0.92~1 随背景还原变化），按上报时的缩放比换算回原尺寸坐标，
                        // 播放层收尾才能精确落在卡片封面上（换算基准=上报时刻的 reveal）
                        onLocateBounds = { rect ->
                            val scale = androidx.compose.ui.util.lerp(0.92f, 1f, playerBgReveal)
                            playerTargetBounds = rect.scaleBackAroundScreenCenter(screenCenter, scale)
                        },
                        // 退场期间隐藏目标卡片信息区，落定后淡入（见 PlayerScreen onBack）
                        infoHiddenFor = infoHiddenFor,
                        infoRevealed = infoRevealed
                    )
                }
                if (inboxContent != null) {
                    composable(Screen.Inbox.route) {
                        inboxContent()
                    }
                }
                if (trashContent != null) {
                    composable(Screen.Trash.route) {
                        trashContent { navController.popBackStack() }
                    }
                }
                if (authorsContent != null) {
                    composable(Screen.Authors.route) {
                        authorsContent({ navController.popBackStack() })
                    }
                }
                // 二级页：下载诊断（任务编排 / 引擎健康 / 降级链路监控中心）
                if (diagnosticsContent != null) {
                    composable(Screen.Diagnostics.route) {
                        diagnosticsContent { navController.popBackStack() }
                    }
                }
                composable(Screen.Settings.route) {
                    // 2026-10-21：settingsContent 是唯一入口（EdqiuApp 恒注入「我的」页），
                    // 原先 else { downloaderSettings() } 的兜底分支永不可达，已随设置页合并删除
                    if (settingsContent != null) {
                        val mineNav = MineNav(
                            openDownloadCenter = {
                                navController.navigate(Screen.Download.route) { launchSingleTop = true }
                            },
                            openTrash = {
                                if (trashContent != null) {
                                    navController.navigate(Screen.Trash.route) { launchSingleTop = true }
                                }
                            },
                            openEdqiuSection = { section ->
                                navController.navigate(Screen.EdqiuSettings.route + "?section=$section") {
                                    launchSingleTop = true
                                }
                            },
                            openSubscription = { onOpenSubscription?.invoke() },
                            openBackupCenter = { onOpenMediaBackup?.invoke() },
                            openAuthors = {
                                if (authorsContent != null) {
                                    navController.navigate(Screen.Authors.route) { launchSingleTop = true }
                                }
                            }
                        )
                        settingsContent(mineNav)
                    }
                }

                // 二级页：收件箱设置（分组过滤，返回箭头）
                composable(
                    route = Screen.EdqiuSettings.route + "?section={section}",
                    arguments = listOf(navArgument("section") { defaultValue = "" })
                ) { entry ->
                    val section = entry.arguments?.getString("section")?.takeIf { it.isNotBlank() }
                    if (edqiuSettingsContent != null) {
                        edqiuSettingsContent(
                            section,
                            { navController.popBackStack() },
                            {
                                // 「下载诊断」入口（更新与工具分区行项）
                                navController.navigate(Screen.Diagnostics.route) { launchSingleTop = true }
                            }
                        )
                    }
                }
            }
        }

        // 背景压暗（容器变形）：播放层盖住时 45% 黑，随缩小回卡片/展开实时还原到全透明
        if (activePlayerPath != null) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = (1f - playerBgReveal).coerceIn(0f, 1f) * 0.45f }
                    .background(Color.Black)
            )
        }

        // 悬浮液态胶囊 Tab 栏：navigationBarsPadding + 24dp 适配不同设备导航栏高度
        // （2026-10-21：手势导航下 navigationBars inset=0——ColorOS mode=3 无底部手势
        //  inset，原 8dp 让 Tab 栏贴死屏幕底缘、与系统手势暗条紧挨，「不完全呈现」。
        //  基础间距提到 24dp：手势设备距屏底 24dp，三键设备由 navigationBarsPadding
        //  先吃掉导航栏高度——两种设备视觉间距一致（都是距系统底部构件 24dp）。）
        if (showBottomBar && floatingTabBarEnabled) {
            // 2026-10-24 死功能救活：badgeCount 参数此前从未被喂值——接入收件箱用户线
            // 待处理数（Room Flow，捕获/下载完成/删除实时刷新），Tab 栏红点=下载队列积压
            //（2026-11-07：状态上提到 Scaffold 外层，供回退底栏共用）
            // 2026-10-25 Tab 图形换新：轮廓版（未选中）/ 实底版（选中）成对切换——
            // 配合动态胶囊布局（选中=胶囊内图标+文字，未选中=纯图标）
            LiquidTabBar(
                tabs = tabScreens.mapIndexed { index, screen ->
                    LiquidTab(
                        label = screen.label,
                        icon = when (index) {
                            0 -> Icons.Outlined.Inbox
                            1 -> Icons.Outlined.VideoLibrary
                            else -> Icons.Outlined.Person
                        },
                        selectedIcon = when (index) {
                            0 -> Icons.Filled.Inbox
                            1 -> Icons.Filled.VideoLibrary
                            else -> Icons.Filled.Person
                        }
                    )
                },
                selectedIndex = selectedTabIndex,
                onSelect = selectTab,
                badgeCount = inboxPendingBadge,
                // 红点归属收件箱 Tab（2026-11-07 审计修复：旧实现钉在整条栏右上角）
                badgeTabIndex = 0,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 24.dp),
                liquidGlassEnabled = liquidGlassEnabled
            )
        }

        if (activePlayerPath != null) {
            AnimatedVisibility(
                visible = playerVisible,
                // 2026-09-30 第二版：浮层进出场为 None，进场展开/拖拽跟手/
                // 缩小回卡片全部由 PlayerScreen 内部 geoT 容器变形引擎驱动
                enter = EnterTransition.None,
                exit = ExitTransition.None,
                modifier = Modifier.fillMaxSize()
            ) {
                PlayerScreen(
                    playerViewModel = playerViewModel,
                    historyViewModel = historyViewModel,
                    autoPlayFilePath = activePlayerPath,
                    // 2026-10：宿主全局胶囊反馈（未接线时为空回调，行为不变）
                    onFeedback = onFeedback ?: { _, _ -> },
                    // 进场几何起点（媒体库卡片封面矩形；下载页入口为 null 走中央降级矩形）
                    originBounds = playerOriginBounds,
                    // 退场几何终点（媒体库定位滚动回传，实时跟随更新）
                    targetBounds = playerTargetBounds,
                    // 2026-10-05 定位失效修复：实时取值器供播放器退场等待定位回传
                    targetBoundsNow = { playerTargetBounds },
                    // 拖拽/缩小进度 → 背景缩放+压暗实时还原
                    onDragProgress = { playerBgReveal = it },
                    // 退场定位链路：记录当前视频 → 媒体库滚动定位；
                    // 同帧隐藏目标卡片信息区（等播放层缩小落定后再淡入）
                    onRequestExitLocate = { path ->
                        playerLocatePath = path
                        infoHiddenFor = path
                        infoRevealed = false
                        playerTargetBounds = null
                    },
                    onBack = {
                        // PlayerScreen 缩小落定后才回调：同帧收起浮层与全部会话状态。
                        // 2026-09-30 v1.6.9：迷你条已移除，退场即完全收起，不留任何悬浮件；
                        // 背景复原全尺寸、不压暗；放行卡片信息区淡入
                        playerVisible = false
                        playerFilePath = null
                        playerBgReveal = 1f
                        playerLocatePath = null
                        playerOriginBounds = null
                        playerTargetBounds = null
                        infoHiddenFor = null
                        infoRevealed = true
                    }
                )
            }
        }
    }
    }
}



