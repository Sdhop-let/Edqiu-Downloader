package com.ed.edqiu.ui.settings

import com.ed.edqiu.ui.util.pressableNoRipple
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.AccessibilityNew
import androidx.compose.material.icons.outlined.AspectRatio
import androidx.compose.material.icons.outlined.BlurOn
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Style
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Vibration
import androidx.compose.material.icons.outlined.Visibility
import com.ed.edqiu.ui.components.SmoothAlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ed.edqiu.data.backup.HistoryBackupRepository
import com.ed.edqiu.data.backup.RestoreMode
import com.ed.edqiu.data.preferences.DownloadPathPreferences
import com.ed.edqiu.data.preferences.SettingsRepository
import com.ed.edqiu.BuildConfig
import com.ed.edqiu.ui.components.DynamicSwitch
import com.ed.edqiu.ui.components.EdqiuTextField
import com.ed.edqiu.ui.components.FeedbackKind
import com.ed.edqiu.ui.components.FeedbackMessage
import com.ed.edqiu.ui.components.EdqiuSlider
import com.ed.edqiu.ui.components.GlassSurface
import com.ed.edqiu.ui.components.GlassTier
import com.ed.edqiu.ui.components.FeedbackDialog
import com.ed.edqiu.ui.navigation.LocalSnackbarController
import com.ed.edqiu.ui.navigation.SnackbarController
import com.ed.edqiu.ui.theme.ThemeMode
import com.ed.edqiu.ui.theme.ThemeStyle
import com.ed.edqiu.ui.theme.GlassTokens
import com.ed.edqiu.ui.theme.ThemeEffects
import java.io.File
import java.text.DateFormat
import java.util.Date
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

// 2026-10-10 固定配色重构：Accent→MaterialTheme.colorScheme.primary（用户强调色 tint），
// Ink→onBackground（修复深色模式下近黑标题不可读的遗留 bug），Muted 固定 iOS secondaryLabel
private val Muted = Color(0xFF8A8A8E)

/** 收件箱设置分组标识（二级菜单入口用） */
object XSection {
    const val APPEARANCE = "appearance"
    // 2026-11-12 精简：备份与恢复并入存储分区（section=storage），下载行为并入网络分区
    const val STORAGE = "storage"
    /** 播放与媒体库（2026-10-03 批次F 定案：真双播放器开关在此分区） */
    const val PLAYBACK = "playback"
    // 2026-10-21 设置页合并：原先独立的「下载器设置」页（ui/screens/SettingsScreen）
    // 拆成以下四个分区并并入本页——值与其 DlSection 常量逐字一致，便于直接透传。
    const val NETWORK = "network"
    const val WEBDAV = "webdav"
    const val UPDATE = "update"
    const val ABOUT = "about"
}

@Composable
fun SettingsScreen(
    settings: SettingsRepository,
    backupVm: BackupViewModel,
    /** 阶段 6：加密备份 + 恢复向导（工厂未装配时为 null，分区自动隐藏）。 */
    encryptedBackupVm: EncryptedBackupViewModel? = null,
    onBack: () -> Unit,
    showBack: Boolean = false,
    section: String? = null,
    /** 备份中心浮层入口（网盘同步分区里的「同步情况详情」用）。 */
    onOpenMediaBackup: () -> Unit = {},
    /** 下载诊断中心入口（更新与工具分区行项，阶段 2 任务书 5.5）。 */
    onOpenDiagnostics: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbarController.current
    val monitorUri by settings.monitorDirUriFlow.collectAsStateWithLifecycle(initialValue = null)
    // 2026-10-03 批次F 定案：真双播放器开关（默认开；生效还需旗舰硬件，见卡片内说明）
    val dualPlayer by settings.dualPlayerFlow.collectAsStateWithLifecycle(initialValue = true)
    // 波2（2026-11-29）：播放页手势（默认关=误触保护）与画中画（默认开）开关
    val playerGestures by settings.playerGesturesFlow.collectAsStateWithLifecycle(initialValue = false)
    val pipEnabled by settings.pipEnabledFlow.collectAsStateWithLifecycle(initialValue = true)
    val backupDirUri by backupVm.backupDirUri.collectAsStateWithLifecycle()
    val automaticBackup by backupVm.automaticBackup.collectAsStateWithLifecycle()
    val lastBackupAt by backupVm.lastBackupAt.collectAsStateWithLifecycle()
    val lastBackupError by backupVm.lastBackupError.collectAsStateWithLifecycle()
    val pendingImport by backupVm.pendingImport.collectAsStateWithLifecycle()
    val busy by backupVm.busy.collectAsStateWithLifecycle()
    val feedback by backupVm.feedback.collectAsStateWithLifecycle()
    var manualMonitorPath by remember { mutableStateOf("") }
    var manualBackupPath by remember { mutableStateOf("") }
    var confirmReplace by remember { mutableStateOf(false) }

    LaunchedEffect(onBack) {
        // Keep the callback part of the signature for navigation parity with other screens.
    }

    LaunchedEffect(monitorUri) {
        manualMonitorPath = when (monitorUri) {
            null, SettingsRepository.DEFAULT_MONITOR_URI -> DEFAULT_DOWNLOAD_PATH
            else -> monitorUri.orEmpty().removePrefix("file://")
        }
    }

    LaunchedEffect(backupDirUri) {
        manualBackupPath = backupDirUri.orEmpty().removePrefix("file://")
    }

    // 内联反馈：操作结果固定显示在触发按钮所属卡片内，5s 后动画消失（替代全局顶部 Snackbar）
    var backupFeedback by remember { mutableStateOf<FeedbackMessage?>(null) }

    LaunchedEffect(feedback) {
        feedback?.let {
            backupFeedback = it
            backupVm.clearFeedback()
        }
    }

    var monitorFeedback by remember { mutableStateOf<FeedbackMessage?>(null) }
    var backupPathFeedback by remember { mutableStateOf<FeedbackMessage?>(null) }

    // ── 存储路径整合页（2026-09-28）：下载存储路径（下载器输出）配置态 ──
    val downloadPathPrefs = remember { DownloadPathPreferences(context) }
    var useCustomDownloadPath by remember { mutableStateOf(false) }
    var downloadManualPath by remember { mutableStateOf("") }
    var downloadDisplayPath by remember { mutableStateOf("") }
    var downloadPathFeedback by remember { mutableStateOf<FeedbackMessage?>(null) }
    val downloadDirPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        uri?.let {
            val persisted = context.persistTreePermission(it)
            if (!persisted) {
                downloadPathFeedback = FeedbackMessage("无法持久化目录授权，保存失败，请重试", FeedbackKind.ERROR)
            } else {
                val display = uriToDisplayPath(context, it) ?: it.toString()
                downloadPathPrefs.saveCustomTreeUri(it.toString(), display)
                useCustomDownloadPath = true
                downloadDisplayPath = downloadPathPrefs.displayDownloadDir(context)
                downloadPathFeedback = FeedbackMessage("下载存储路径已更新", FeedbackKind.SUCCESS)
            }
        }
    }
    LaunchedEffect(Unit) {
        useCustomDownloadPath = downloadPathPrefs.useCustomPath
        downloadManualPath = downloadPathPrefs.customPath
        downloadDisplayPath = downloadPathPrefs.displayDownloadDir(context)
    }

    val monitorPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null && context.persistTreePermission(uri)) {
            scope.launch { settings.setMonitorDirUri(uri.toString()) }
            monitorFeedback = FeedbackMessage("监控目录已更新", FeedbackKind.SUCCESS)
        }
    }
    val backupDirectoryPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null && context.persistTreePermission(uri)) backupVm.setBackupDirectory(uri)
    }
    val exportPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(HistoryBackupRepository.MIME_TYPE)) { uri ->
        uri?.let(backupVm::exportTo)
    }
    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(backupVm::prepareImport)
    }

    pendingImport?.let { backup ->
        SmoothAlertDialog(
            onDismissRequest = backupVm::cancelImport,
            title = { Text("导入备份") },
            text = { Text("备份包含 ${backup.preview.activeCount} 条收件箱记录和 ${backup.preview.historyCount} 条回收站记录。已下载状态、文件路径和错误重试信息会一起恢复。") },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { backupVm.restorePending(RestoreMode.MERGE) }) { Text("合并导入") }
                    // 破坏性操作视觉分级：替换全部不可逆，用 error 色与「合并导入」区分
                    TextButton(
                        onClick = { confirmReplace = true },
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        )
                    ) { Text("替换全部") }
                }
            },
            dismissButton = { TextButton(onClick = backupVm::cancelImport) { Text("取消") } }
        )
    }

    if (confirmReplace) {
        SmoothAlertDialog(
            onDismissRequest = { confirmReplace = false },
            title = { Text("确认替换全部数据？") },
            text = { Text("当前数据会先生成安全快照，然后由备份内容替换。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmReplace = false
                        backupVm.restorePending(RestoreMode.REPLACE)
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) { Text("确认替换") }
            },
            dismissButton = { TextButton(onClick = { confirmReplace = false }) { Text("取消") } }
        )
    }

    // 2026-10-21 设置页合并：网络/网盘同步/更新与工具/关于 四个分区由下载器设置渲染器
    // 承载（内容与状态机较重，本轮不做 UI 重写），但**入口、导航、头部与标题层级已统一到
    // 本页**——用户从「我的」任意入口进来都是同一套设置，不再有第二个「下载器设置」App。
    if (section == XSection.NETWORK || section == XSection.WEBDAV ||
        section == XSection.UPDATE || section == XSection.ABOUT
    ) {
        com.ed.edqiu.ui.screens.DownloaderSettingsPage(
            onBack = onBack,
            section = section,
            onOpenMediaBackup = onOpenMediaBackup,
            onOpenDiagnostics = onOpenDiagnostics,
            settings = settings
        )
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            // statusBarsPadding + 顶部 14dp 视觉呼吸 → 返回箭头明显避开状态栏
            .statusBarsPadding()
            .padding(start = 18.dp, top = 14.dp, end = 18.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())

        if (showBack) {
            // 二级页返回箭头 + 标题
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 二级页返回箭头（L3 玻璃圆钮，与下载中心/订阅/网盘备份返回钮同层级）
                GlassSurface(
                    tier = GlassTier.L3,
                    shape = CircleShape,
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pressableNoRipple { onBack() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    // 二级页标题按分区映射（2026-09-15）：不再一律「收件箱设置」
                    Text(
                        text = when (section) {
                            XSection.APPEARANCE -> "外观设置"
                            XSection.STORAGE -> "存储与备份"
                            XSection.NETWORK -> "网络与认证"
                            XSection.WEBDAV -> "网盘同步"
                            XSection.UPDATE -> "更新与工具"
                            XSection.ABOUT -> "关于本机"
                            else -> "收件箱设置"
                        },
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Black,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = when (section) {
                            XSection.APPEARANCE -> "颜色 / 玻璃与底栏 / 玻璃外观 / 显示 / 手势与触感"
                            XSection.STORAGE -> "下载存储 · 监控目录 · 数据备份 · 导入导出"
                            XSection.NETWORK -> "代理、Cookie、第三方解析与下载行为"
                            XSection.WEBDAV -> "WebDAV 连接、双向同步与自动备份"
                            XSection.UPDATE -> "yt-dlp 解析器与 App 版本更新"
                            XSection.ABOUT -> "版本信息与使用说明"
                            else -> "外观、存储与备份、网络与同步"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (section == null || section == XSection.APPEARANCE) {
            // 主题设置页（2026-08-15 按设计稿重构）
            ThemeSettingsSection(
                settings = settings,
                scope = scope,
                snackbar = snackbar
            )
        }

        if (section == null || section == XSection.STORAGE) {
        SectionCard(
            title = "存储路径",
            subtitle = "下载存储、监控目录与数据备份，各司其职",
            icon = Icons.Default.Save
        ) {
            // ── ① 下载存储路径：下载器输出（2026-09-28 自下载器设置整合至此） ──
            GroupLabel("① 下载存储路径 · 下载输出")
            Text(
                text = "下载器把视频 / 图片写到这里。只影响「新文件存哪」，不影响收件箱的扫描范围。",
                style = MaterialTheme.typography.bodySmall,
                color = Muted
            )
            Spacer(Modifier.height(8.dp))
            SettingRow(
                icon = Icons.Default.FolderOpen,
                title = "当前下载存储路径",
                subtitle = downloadDisplayPath.ifBlank { "默认应用下载目录" },
                trailing = { Icon(Icons.Default.ChevronRight, contentDescription = null, tint = Muted) },
                onClick = { downloadDirPicker.launch(null) }
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("使用自定义路径", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                    Text("关闭则始终使用 App 默认下载目录", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                DynamicSwitch(
                    checked = useCustomDownloadPath,
                    onCheckedChange = {
                        useCustomDownloadPath = it
                        downloadPathPrefs.useCustomPath = it
                        downloadDisplayPath = downloadPathPrefs.displayDownloadDir(context)
                    }
                )
            }
            if (useCustomDownloadPath) {
                Spacer(Modifier.height(8.dp))
                EdqiuTextField(
                    value = downloadManualPath.takeIf { !it.startsWith("content://") } ?: "",
                    onValueChange = { downloadManualPath = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = "手动保存路径",
                    singleLine = true
                )
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { downloadDirPicker.launch(null) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(16.dp)
                    ) { Text("浏览目录") }
                    FilledTonalButton(
                        onClick = {
                            if (downloadManualPath.startsWith("content://")) {
                                downloadPathPrefs.saveCustomTreeUri(downloadManualPath, downloadDisplayPath.ifBlank { downloadManualPath })
                            } else {
                                downloadPathPrefs.customPath = downloadPathPrefs.normalizeManualPath(downloadManualPath)
                            }
                            downloadPathPrefs.useCustomPath = true
                            useCustomDownloadPath = true
                            downloadDisplayPath = downloadPathPrefs.displayDownloadDir(context)
                            downloadPathFeedback = FeedbackMessage("下载存储路径已保存", FeedbackKind.SUCCESS)
                        },
                        enabled = downloadManualPath.isNotBlank(),
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(16.dp)
                    ) { Text("保存") }
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 10.dp), color = MaterialTheme.colorScheme.outlineVariant)

            // ── ② 下载监控目录：收件箱扫描来源（自「下载与监控」整合至此） ──
            GroupLabel("② 下载监控目录 · 收件箱扫描")
            Text(
                text = "收件箱状态刷新与媒体备份扫描的来源目录，通常指向下载存储路径本身或其上级目录。",
                style = MaterialTheme.typography.bodySmall,
                color = Muted
            )
            Spacer(Modifier.height(8.dp))
            SettingRow(
                icon = Icons.Default.FolderOpen,
                title = "选择监控目录",
                subtitle = displayMonitorUri(monitorUri),
                trailing = { Icon(Icons.Default.ChevronRight, contentDescription = null, tint = Muted) },
                onClick = { monitorPicker.launch(null) }
            )
            EdqiuTextField(
                value = manualMonitorPath,
                onValueChange = { manualMonitorPath = it },
                modifier = Modifier.fillMaxWidth(),
                label = "手动监控路径",
                singleLine = true
            )
            var detecting by remember { mutableStateOf(false) }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = {
                        val normalized = normalizeMonitorPath(manualMonitorPath)
                        scope.launch { settings.setMonitorDirUri(normalized) }
                        monitorFeedback = FeedbackMessage("监控目录已更新", FeedbackKind.SUCCESS)
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(16.dp)
                ) { Text("保存") }
                OutlinedButton(
                    onClick = {
                        // 检测目标：手动框里填了路径就检测该路径（保存前预检），
                        // 否则检测当前生效的监控目录
                        val target = manualMonitorPath.trim()
                            .takeIf { it.isNotBlank() }
                            ?.let { runCatching { normalizeMonitorPath(it) }.getOrNull() }
                            ?: monitorUri.orEmpty()
                        detecting = true
                        scope.launch(Dispatchers.IO) {
                            val result = detectMonitorDirectory(context, target)
                            monitorFeedback = FeedbackMessage(result, FeedbackKind.NEUTRAL)
                            detecting = false
                        }
                    },
                    enabled = !detecting,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(16.dp)
                ) { Text(if (detecting) "检测中…" else "检测目录") }
            }
            TextButton(onClick = {
                scope.launch { settings.setMonitorDirUri(null) }
                monitorFeedback = FeedbackMessage("已恢复默认监控目录", FeedbackKind.SUCCESS)
            }) {
                Text("恢复默认监控目录")
            }
            HorizontalDivider(Modifier.padding(vertical = 10.dp), color = MaterialTheme.colorScheme.outlineVariant)

            // ── ③ 数据备份路径：数据备份（自「存储与备份」整合至此） ──
            GroupLabel("③ 数据备份路径 · 数据备份")
            Text(
                text = "收件箱 / 回收站数据备份（JSON）的存放目录，默认 ${SettingsRepository.DEFAULT_BACKUP_DIR}，首次备份自动新建 edqiu 文件夹。",
                style = MaterialTheme.typography.bodySmall,
                color = Muted
            )
            Spacer(Modifier.height(8.dp))
            SettingRow(
                icon = Icons.Default.Backup,
                title = "选择备份目录",
                subtitle = backupDirUri ?: "未设置",
                trailing = { Icon(Icons.Default.ChevronRight, contentDescription = null, tint = Muted) },
                onClick = { backupDirectoryPicker.launch(null) }
            )
            // 文件访问权限门控（2026-09-28 备份目录默认重定向到 /storage/emulated/0/edqiu）：
            // 纯路径写入在 Android 11+ 需要「所有文件访问」权限，未授予时给出入口
            // 而不是让备份默默报 EACCES；用户改用 SAF 目录（content://）时无需此权限
            val currentBackupDir = backupDirUri
            val usingPlainBackupDir = currentBackupDir != null && !currentBackupDir.startsWith("content://")
            var storageAccessGranted by remember { mutableStateOf(checkStorageAccess(context)) }
            val storageLifecycleOwner = LocalLifecycleOwner.current
            DisposableEffect(storageLifecycleOwner) {
                val observer = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_RESUME) {
                        storageAccessGranted = checkStorageAccess(context)
                    }
                }
                storageLifecycleOwner.lifecycle.addObserver(observer)
                onDispose { storageLifecycleOwner.lifecycle.removeObserver(observer) }
            }
            val storagePermissionLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { storageAccessGranted = checkStorageAccess(context) }
            if (usingPlainBackupDir && !storageAccessGranted) {
                StatusLine(
                    icon = Icons.Default.Warning,
                    text = "写入 ${SettingsRepository.DEFAULT_BACKUP_DIR} 需要「所有文件访问」权限",
                    color = MaterialTheme.colorScheme.error
                )
                OutlinedButton(
                    onClick = {
                        if (android.os.Build.VERSION.SDK_INT >= 30) {
                            runCatching {
                                context.startActivity(
                                    Intent(
                                        android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                        Uri.parse("package:${context.packageName}")
                                    )
                                )
                            }.onFailure {
                                context.startActivity(
                                    Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                                )
                            }
                        } else {
                            storagePermissionLauncher.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp)
                ) { Text("去授予文件访问权限") }
            }
            EdqiuTextField(
                value = manualBackupPath,
                onValueChange = { manualBackupPath = it },
                modifier = Modifier.fillMaxWidth(),
                label = "手动备份路径",
                singleLine = true
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(
                    onClick = {
                        backupVm.setBackupDirectoryPath(normalizeMonitorPath(manualBackupPath))
                        backupPathFeedback = FeedbackMessage("备份路径已更新", FeedbackKind.SUCCESS)
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(16.dp)
                ) { Text("保存") }
                OutlinedButton(
                    onClick = {
                        backupVm.setBackupDirectoryPath(SettingsRepository.DEFAULT_BACKUP_DIR)
                        backupPathFeedback = FeedbackMessage("已恢复默认备份目录", FeedbackKind.SUCCESS)
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(16.dp)
                ) { Text("恢复默认") }
            }
        }
        }

        if (section == null || section == XSection.STORAGE) {
        SectionCard(
            title = "备份与恢复",
            subtitle = "自动备份开关与导出导入（备份目录在上方「存储路径」页设置）",
            icon = Icons.Default.Backup
        ) {
            // ── 自动备份（2026-09-28 分组说明化） ──
            GroupLabel("自动备份")
            Text(
                text = "按「存储路径」页设定的备份目录，每日生成一份数据备份 JSON，自动清理超过 7 天的旧备份",
                style = MaterialTheme.typography.bodySmall,
                color = Muted
            )
            SwitchRow("每日自动备份", "每天自动备份，并清理超过 7 天的旧备份", automaticBackup, backupVm::setAutomaticBackup)
            Button(
                onClick = backupVm::backupNow,
                enabled = !busy && backupDirUri != null,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp)
            ) {
                Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("立即备份")
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
            // ── 手动导出 / 导入 ──
            GroupLabel("手动导出 / 导入")
            Text(
                text = "导出生成一份备份文件，可自行分享或存到网盘；导入支持合并恢复，或生成安全快照后整体替换",
                style = MaterialTheme.typography.bodySmall,
                color = Muted
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { exportPicker.launch(HistoryBackupRepository.backupFileName(System.currentTimeMillis())) },
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(16.dp)
                ) { Text("导出") }
                OutlinedButton(
                    onClick = { importPicker.launch(arrayOf("application/json", "text/plain")) },
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(16.dp)
                ) { Text("导入") }
            }
            // 原「关于与诊断」的导入语义提示，归位到导入按钮旁边（2026-09-28）
            StatusLine(Icons.Default.Restore, "导入恢复会保留已下载状态、文件路径和下载时间")
            HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
            // ── 备份状态 ──
            GroupLabel("备份状态")
            lastBackupAt?.let {
                StatusLine(Icons.Default.CloudDone, "最近备份：${DateFormat.getDateTimeInstance().format(Date(it))}")
            }
            if (lastBackupAt == null) {
                StatusLine(Icons.Default.Info, "尚未备份过；点「立即备份」或开启每日自动备份")
            }
            lastBackupError?.let {
                Text("最近错误：$it", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
            // ── 阶段 6：加密备份 + 恢复向导（分步状态机；口令不落盘） ──
            EncryptedBackupSection(encryptedBackupVm)
        }
        }

        // ── 播放与媒体库（2026-10-03 批次F 定案）：真双播放器开关 + 详细说明 + 设备状态 ──
        if (section == null || section == XSection.PLAYBACK) {
        SectionCard(
            title = "播放与媒体库",
            subtitle = "滑动播放、真双播放器、手势与画中画",
            icon = Icons.Filled.SmartDisplay
        ) {
            Text(
                text = "「真双播放器」：在播放页上下滑动切换视频时，相邻一页在手指拖拽期间就用" +
                    "第二个静音播放器实时渲染视频画面（两个页面都是活视频），松手后声音由主播放器无缝接管；" +
                    "滑走的旧视频在翻过一半时自动暂停，省电且切换更干脆。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "硬件门槛与回退：该功能需要两个解码器同时工作，仅对运行内存 ≥ 16GB 的设备生效；" +
                    "设备未达标或本开关关闭时自动回退为「相邻页真帧预览」——滑动时邻页显示该视频的真实首帧，" +
                    "落定后才起播，功能无损、更省电。开关状态即时生效，无需重启。",
                style = MaterialTheme.typography.bodySmall,
                color = Muted
            )
            Spacer(Modifier.height(6.dp))
            val ramText = remember { com.ed.edqiu.domain.FlagshipDetector.totalMemText(context) }
            val meetsHardware = remember {
                com.ed.edqiu.domain.FlagshipDetector.isFlagship(context)
            }
            StatusLine(
                Icons.Default.Info,
                if (meetsHardware) {
                    "当前设备：${ramText}运存 —— 已达 16GB 门槛，开关开启时生效"
                } else {
                    "当前设备：${ramText}运存 —— 未达 16GB 门槛，自动使用真帧预览"
                },
                color = if (meetsHardware) MaterialTheme.colorScheme.primary else Muted
            )
            SwitchRow(
                "真双播放器（滑动时两页都是活视频）",
                "需 16GB 运存设备；关闭或未达标时回退真帧预览",
                dualPlayer
            ) {
                scope.launch { settings.setDualPlayer(it) }
            }
            // ── 波2（2026-11-29）：播放页手势（默认关 = 误触保护）──
            Text(
                text = "「播放页手势」：双击画面左/右侧快退/快进 10 秒；按住画面临时 2 倍速，" +
                    "松手恢复；水平拖拽快进快退（预览落点、松手生效）。误触保护：画面上下" +
                    "边缘各 20% 的竖滑用于调节亮度/音量，画面中部竖滑仍然是切换上/下一条视频；" +
                    "总开关默认关闭，开启前所有增强手势均不生效、行为与旧版一致。",
                style = MaterialTheme.typography.bodySmall,
                color = Muted
            )
            Spacer(Modifier.height(4.dp))
            SwitchRow(
                "播放页手势（双击快进快退 / 长按倍速 / 拖拽 seek）",
                "默认关闭；开启后画面中部竖滑仍为切视频",
                playerGestures
            ) {
                scope.launch { settings.setPlayerGestures(it) }
            }
            // ── 波2（2026-11-29）：画中画（默认开，Android 12+ autoEnter）──
            SwitchRow(
                "播放时按 Home 进入画中画",
                "播放中回桌面/Home 手势自动切小窗继续播放（窗口比例随视频画面）",
                pipEnabled
            ) {
                scope.launch { settings.setPipEnabled(it) }
            }
        }
        }

        // 卡片内嵌通知 → 统一弹窗反馈（2026-09-28）：存储路径/备份等操作结果改弹窗展示
        FeedbackDialog(
            message = downloadPathFeedback ?: monitorFeedback ?: backupPathFeedback ?: backupFeedback,
            onDismiss = {
                downloadPathFeedback = null
                monitorFeedback = null
                backupPathFeedback = null
                backupFeedback = null
            }
        )

        // 「关于与诊断」区块已移除（2026-09-28）：版本信息在下载器设置「更新与工具」
        // 与我的页 AppInfoCard 均有展示；输入法诊断随剪贴板/无障碍捕获一并失去意义。
    }
}

@Composable
private fun SectionCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    content: @Composable ColumnScope.() -> Unit
) {
    GlassSurface(
        modifier = Modifier.fillMaxWidth(),
        tier = GlassTier.L1,
        shape = RoundedCornerShape(22.dp)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(color = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f), shape = CircleShape) {
                    Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(10.dp).size(22.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.onBackground)
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Muted)
                }
            }
            Spacer(Modifier.height(2.dp))
            content()
        }
    }
}

@Composable
private fun SettingRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    trailing: @Composable (() -> Unit)? = null,
    onClick: (() -> Unit)? = null
) {
    val modifier = if (onClick == null) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().pressableNoRipple { onClick() }
    Row(
        modifier = modifier.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onBackground)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        trailing?.invoke()
    }
}

/** 卡片内功能分组小标题（2026-09-14 分类重排：下载 / 下载器 / 捕获）。 */
@Composable
private fun GroupLabel(text: String) {
    Text(
        text = text,
        fontSize = 11.sp,
        fontWeight = FontWeight.ExtraBold,
        color = MaterialTheme.colorScheme.primary,
        letterSpacing = 0.06.sp,
        modifier = Modifier.padding(top = 2.dp, bottom = 2.dp)
    )
}

/** 浏览模式单选行（2026-11-07）：左侧选择圆点 + 标题/副标题，整行可点 */
@Composable
private fun PrivacyModeOptionRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressableNoRipple { onClick() }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .border(
                    width = 2.dp,
                    color = if (selected) MaterialTheme.colorScheme.primary else Muted,
                    shape = CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            if (selected) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .background(MaterialTheme.colorScheme.primary, CircleShape)
                )
            }
        }
        Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
            // 2026-11-11 对比度修复：onBackground/Muted 写死灰在玻璃背景（尤其滚动渐隐带）
            // 上对比度崩掉，与全页其他行（onSurface/onSurfaceVariant）不匹配——统一主题语义色
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onBackground)
            Text(description, style = MaterialTheme.typography.bodySmall, color = Muted)
        }
        DynamicSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun StatusLine(
    icon: ImageVector,
    text: String,
    color: Color = Muted
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = color, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

private fun displayMonitorUri(uri: String?): String = when (uri) {
    null, SettingsRepository.DEFAULT_MONITOR_URI -> DEFAULT_DOWNLOAD_PATH
    else -> uri.removePrefix("file://")
}

/** SAF 目录 URI → 人类可读路径（"primary:Download/Edqiu" → "/内部存储/Download/Edqiu"）。 */
private fun uriToDisplayPath(context: Context, uri: Uri): String? = runCatching {
    val treeId = android.provider.DocumentsContract.getTreeDocumentId(uri)
    if (treeId.contains("primary:")) {
        "/内部存储/" + treeId.substringAfter("primary:").replace(':', '/')
    } else {
        uri.path ?: uri.toString()
    }
}.getOrElse { uri.path ?: uri.toString() }

private val DETECT_VIDEO_EXTS = setOf("mp4", "mkv", "webm", "mov", "m4v")
private val DETECT_IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "gif")

/**
 * 检测监控目录（2026-09-28 新增「检测目录」按钮）：
 * 可访问性 + 可扫描到的媒体数量（视频/图片分计）。只读不复制——SAF 目录直接列条目，
 * 不走 BackupFiles.scanMediaFiles 的 cache 暂存拷贝，避免大目录检测卡顿。
 */
private fun detectMonitorDirectory(context: Context, monitorUri: String?): String {
    val uri = monitorUri.orEmpty().trim()
    return when {
        uri.isBlank() || uri == SettingsRepository.DEFAULT_MONITOR_URI -> {
            val root = context.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS)
                ?: context.filesDir
            if (!root.exists()) "默认下载目录尚未创建，开始下载后自动生成"
            else scanMediaTree(root, "默认下载目录")
        }
        uri.startsWith("content://") -> {
            val tree = androidx.documentfile.provider.DocumentFile.fromTreeUri(context, Uri.parse(uri))
                ?: return "无法访问该目录（授权可能已失效，请重新选择）"
            if (!tree.isDirectory || !tree.canRead()) return "目录不可读，授权可能已失效，请重新选择"
            var videos = 0
            var images = 0
            tree.listFiles().forEach { child ->
                if (!child.isFile) return@forEach
                val ext = child.name?.substringAfterLast('.', "").orEmpty().lowercase()
                when (ext) {
                    in DETECT_VIDEO_EXTS -> videos++
                    in DETECT_IMAGE_EXTS -> images++
                }
            }
            "目录可读：视频 $videos 个 · 图片 $images 个"
        }
        uri.startsWith("file://") || uri.startsWith("/") -> {
            val file = if (uri.startsWith("file://")) {
                File(uri.removePrefix("file://"))
            } else {
                File(uri)
            }
            when {
                !file.exists() -> "路径不存在：${file.absolutePath}"
                !file.isDirectory -> "该路径不是文件夹：${file.absolutePath}"
                !file.canRead() -> "文件夹存在但不可读（权限不足）：${file.absolutePath}"
                else -> scanMediaTree(file, "目录")
            }
        }
        else -> "无法识别的路径格式：$uri"
    }
}

private fun scanMediaTree(root: File, label: String): String {
    var videos = 0
    var images = 0
    root.walkTopDown().forEach { file ->
        if (!file.isFile) return@forEach
        when (file.extension.lowercase()) {
            in DETECT_VIDEO_EXTS -> videos++
            in DETECT_IMAGE_EXTS -> images++
        }
    }
    return "${label}可读：视频 $videos 个 · 图片 $images 个"
}

/**
 * 备份目录（公共路径）写入权限检查：API 30+ 走「所有文件访问」，API 29- 走写存储权限
 * （配合 application 的 requestLegacyExternalStorage）。
 */
private fun checkStorageAccess(context: android.content.Context): Boolean =
    if (android.os.Build.VERSION.SDK_INT >= 30) {
        android.os.Environment.isExternalStorageManager()
    } else {
        androidx.core.content.ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.WRITE_EXTERNAL_STORAGE
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }

private fun normalizeMonitorPath(value: String): String {
    val trimmed = value.trim().trim('"')
    if (trimmed.isBlank()) return SettingsRepository.DEFAULT_MONITOR_URI
    if (trimmed == SettingsRepository.DEFAULT_MONITOR_URI || trimmed.startsWith("content://")) return trimmed
    val withoutFileScheme = trimmed.removePrefix("file://")
    if (withoutFileScheme.startsWith("/")) return withoutFileScheme
    val clean = withoutFileScheme
        .removePrefix("内部存储/")
        .removePrefix("内置存储/")
        .removePrefix("sdcard/")
        .removePrefix("/sdcard/")
        .trimStart('/')
    return File(Environment.getExternalStorageDirectory(), clean).absolutePath
}

private fun android.content.Context.persistTreePermission(uri: Uri): Boolean {
    val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    return runCatching {
        contentResolver.takePersistableUriPermission(uri, flags)
        true
    }.getOrElse { error ->
        Log.w("SettingsScreen", "Failed to persist tree permission for $uri", error)
        false
    }
}

private const val DEFAULT_DOWNLOAD_PATH =
    "/storage/emulated/0/Android/data/com.ed.Edqiu/files/Download"


/**
 * 主题设置页（2026-08-15 按设计稿重构）
 *
 * 布局：顶部预览卡 + 主题模式 segmented + 效果 / 玻璃外观 / 显示 / 手势卡组
 * （2026-10-21：「颜色」卡组移除，主题固定 iOS 绿）。
 * 所有开关 / 下拉接 SettingsRepository 持久化。
 */
@Composable
private fun ThemeSettingsSection(
    settings: SettingsRepository,
    scope: kotlinx.coroutines.CoroutineScope,
    snackbar: SnackbarController
) {
    val themeMode by settings.themeModeFlow.collectAsStateWithLifecycle(initialValue = ThemeMode.SYSTEM)
    val themeStyle by settings.themeStyleFlow.collectAsStateWithLifecycle(initialValue = ThemeStyle.CLASSIC)
    val blurIntensity by settings.blurIntensityFlow.collectAsStateWithLifecycle(initialValue = 0.6f)
    val glassTransparency by settings.glassTransparencyFlow.collectAsStateWithLifecycle(initialValue = 0.6f)
    val refractionIntensity by settings.refractionIntensityFlow.collectAsStateWithLifecycle(initialValue = 0.6f)
    val floatingTabBar by settings.floatingTabBarFlow.collectAsStateWithLifecycle(initialValue = true)
    val liquidGlass by settings.liquidGlassEnabledFlow.collectAsStateWithLifecycle(initialValue = true)
    // 玻璃外观（v1.8.0；2026-10-21 描边颜色已移除，新增光学三项）
    val glassEdgeWidth by settings.glassEdgeWidthFlow
        .collectAsStateWithLifecycle(initialValue = SettingsRepository.DEFAULT_GLASS_EDGE_WIDTH)
    val glassLightStrength by settings.glassEdgeLightStrengthFlow
        .collectAsStateWithLifecycle(initialValue = SettingsRepository.DEFAULT_GLASS_LIGHT_STRENGTH)
    val glassDimAmount by settings.glassDimAmountFlow
        .collectAsStateWithLifecycle(initialValue = SettingsRepository.DEFAULT_GLASS_DIM_AMOUNT)
    // 光学三项（对齐 iOS 液态玻璃）：光源角度 / 亮度 / 色散
    val glassLightAngle by settings.glassLightAngleFlow
        .collectAsStateWithLifecycle(initialValue = SettingsRepository.DEFAULT_GLASS_LIGHT_ANGLE)
    val glassLightIntensity by settings.glassLightIntensityFlow
        .collectAsStateWithLifecycle(initialValue = SettingsRepository.DEFAULT_GLASS_LIGHT_INTENSITY)
    val glassDispersion by settings.glassDispersionFlow
        .collectAsStateWithLifecycle(initialValue = SettingsRepository.DEFAULT_GLASS_DISPERSION)
    val glassAppearanceIsDefault by settings.glassAppearanceIsDefaultFlow
        .collectAsStateWithLifecycle(initialValue = true)
    val highRefreshRate by settings.highRefreshRateFlow.collectAsStateWithLifecycle(initialValue = true)
    // 应用内「减少动效」（阶段 7 无障碍）：与系统动画缩放偏好合并生效
    val appReduceMotion by settings.reduceMotionFlow.collectAsStateWithLifecycle(initialValue = false)
    val hapticStrength by settings.hapticStrengthFlow.collectAsStateWithLifecycle(initialValue = 2)
    // 2026-10：「返回手势」假开关已移除（predictiveBackFlow 全工程无消费者，
    // manifest enableOnBackInvokedCallback=false 固定关闭），不再读取该配置。
    val displayScale by settings.displayScaleFlow.collectAsStateWithLifecycle(initialValue = 0.8f)
    // 浏览模式（2026-11-07 隐私模式）：PrivacyModeStore 为 SharedPreferences 同步读存储
    //（启动防闪现），设置页只做 StateFlow 转发
    val privacyContext = LocalContext.current
    val privacyMode by com.ed.edqiu.data.preferences.PrivacyModeStore
        .modeFlow(privacyContext)
        .collectAsStateWithLifecycle(initialValue = com.ed.edqiu.data.preferences.PrivacyMode.PRIVATE)
    val privacyAskOnStartup by com.ed.edqiu.data.preferences.PrivacyModeStore
        .askOnStartupFlow(privacyContext)
        .collectAsStateWithLifecycle(initialValue = true)

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // 顶部预览卡（2026-10-21 强调色设置项已移除，主题全局固定 iOS 绿，预览色块直接取主题 primary）
        ThemePreviewCard(accentColor = MaterialTheme.colorScheme.primary, liquidGlassEnabled = liquidGlass)

        // 主题模式 segmented
        ThemeSegmented(
            selected = themeMode,
            onSelect = { mode -> scope.launch { settings.setThemeMode(mode) } }
        )

        GroupCard(
            title = "界面风格",
            description = "与深浅色模式独立；经典保持原样，COUI 使用暖色与柔圆角，不改字号或玻璃强度"
        ) {
            ThemeStyleSegmented(
                selected = themeStyle,
                onSelect = { style -> scope.launch { settings.setThemeStyle(style) } }
            )
        }

        // ===== 浏览模式（2026-11-07 隐私模式）：隐私模式=媒体全量模糊+按住查看 =====
        GroupCard(
            title = "浏览模式",
            description = "隐私模式会模糊视频与图片，按住可临时查看；可设置为每次启动时询问"
        ) {
            PrivacyModeOptionRow(
                title = "标准模式",
                subtitle = "媒体原样显示，适合独处时浏览",
                selected = privacyMode == com.ed.edqiu.data.preferences.PrivacyMode.PRIVATE,
                onClick = {
                    com.ed.edqiu.data.preferences.PrivacyModeStore.setMode(
                        privacyContext, com.ed.edqiu.data.preferences.PrivacyMode.PRIVATE
                    )
                }
            )
            PrivacyModeOptionRow(
                title = "隐私模式",
                subtitle = "公共场合防偷看；按住可临时查看",
                selected = privacyMode == com.ed.edqiu.data.preferences.PrivacyMode.PUBLIC,
                onClick = {
                    com.ed.edqiu.data.preferences.PrivacyModeStore.setMode(
                        privacyContext, com.ed.edqiu.data.preferences.PrivacyMode.PUBLIC
                    )
                }
            )
            SwitchRow(
                "每次启动询问浏览模式",
                "冷启动时先选模式再进入；关闭后始终使用上方所选",
                privacyAskOnStartup
            ) {
                com.ed.edqiu.data.preferences.PrivacyModeStore.setAskOnStartup(privacyContext, it)
            }
        }

        // 2026-10-21：「颜色」卡组已整组移除——主题全局固定「月白 · 石墨」对（FixedScheme.FIXED_ACCENT，
        // 2026-12-09 素白 v2），强调色不可配置，取色器相关 UI 与死代码一并清理

        // ===== 玻璃与底栏卡组（2026-09-28 二次重组：模糊/玻璃/底栏同属材质形态） =====
        GroupCard(
            title = "玻璃与底栏",
            description = "玻璃透明度、磨砂度与边缘折射，以及底栏形态；下方强度滑块随液态玻璃开关联动调节对象"
        ) {
            // 玻璃质感（2026-09-28 拆分独立滑块）：透明度 / 磨砂强度 / 折射强度各自独立调节——
            // 透明度与磨砂对玻璃态、普通态都生效；折射仅液态玻璃（Android 13+ 真折射）生效
            SettingItemRow(
                icon = Icons.Outlined.BlurOn,
                title = "玻璃质感",
                subtitle = if (liquidGlass) "液态玻璃模式：透明度 / 磨砂 / 折射独立可调" else "普通模式：透明度 / 磨砂可调（折射在液态玻璃开启后生效）"
            )
            Text(
                text = "透明度 ${(glassTransparency * 100).toInt()}%",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, top = 4.dp)
            )
            EdqiuSlider(
                value = glassTransparency,
                onValueChange = { scope.launch { settings.setGlassTransparency(it) } },
                valueRange = 0f..1f,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)
            )
            Text(
                text = "磨砂强度 ${(blurIntensity * 100).toInt()}%",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp)
            )
            EdqiuSlider(
                value = blurIntensity,
                onValueChange = { scope.launch { settings.setBlurIntensity(it) } },
                valueRange = 0f..1f,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)
            )
            Text(
                text = "折射强度 ${(refractionIntensity * 100).toInt()}%" +
                    if (liquidGlass) "" else "（液态玻璃开启后生效）",
                fontSize = 12.sp,
                color = if (liquidGlass) MaterialTheme.colorScheme.onSurfaceVariant else Muted,
                modifier = Modifier.padding(start = 16.dp)
            )
            EdqiuSlider(
                value = refractionIntensity,
                onValueChange = { scope.launch { settings.setRefractionIntensity(it) } },
                valueRange = 0f..1f,
                enabled = liquidGlass,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)
            )
            // 玻璃实时预览（2026-10-20）：三滑块驱动的 L2 玻璃卡，彩色渐变底上直接验证
            // 透明度 / 磨砂观感——对齐 edqiu-screens-tools.html 设置页规格。
            // 底色取主题色板（primary→tertiary→primaryContainer），守单一色源；
            // alphaScale 与真折射 blur 直接读取玻璃渲染令牌及当前壁纸亮度修正值。
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                MaterialTheme.colorScheme.primary,
                                MaterialTheme.colorScheme.tertiary,
                                MaterialTheme.colorScheme.primaryContainer
                            )
                        )
                    )
                    .padding(18.dp)
            ) {
                GlassSurface(
                    modifier = Modifier.fillMaxWidth(),
                    tier = GlassTier.L2,
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 13.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = "玻璃预览",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = String.format(
                                java.util.Locale.US,
                                "alphaScale %.2f · 磨砂 blur %.1fdp",
                                1.10f - 0.75f * glassTransparency,
                                GlassTokens.frostBlur(
                                    GlassTokens.wallpaperAdjustedFrost(
                                        blurIntensity,
                                        ThemeEffects.WallpaperLuminance.current
                                    )
                                ).value
                            ),
                            fontSize = 10.5.sp,
                            color = Muted
                        )
                    }
                }
            }
            ThinDivider()
            SettingItemRow(
                icon = Icons.Outlined.Layers,
                title = "液态玻璃",
                subtitle = "全局玻璃质感（半透明/磨砂/折射），各层级统一生效",
                trailing = {
                    DynamicSwitch(
                        checked = liquidGlass,
                        onCheckedChange = { scope.launch { settings.setLiquidGlassEnabled(it) } }
                    )
                }
            )
            ThinDivider()
            SettingItemRow(
                icon = Icons.Outlined.Visibility,
                title = "悬浮底栏",
                subtitle = "开启使用 Apple 风格悬浮底栏；关闭回退标准底部导航栏",
                trailing = {
                    DynamicSwitch(
                        checked = floatingTabBar,
                        onCheckedChange = { scope.launch { settings.setFloatingTabBar(it) } }
                    )
                }
            )
        }

        // ===== 玻璃外观卡组（v1.8.0：外观三项；2026-10-21 描边颜色移除、新增光学三项） =====
        GroupCard(
            title = "玻璃外观",
            description = "描边与光效的细调参数（粗细/强度/压暗）与光学三项（光源角度/亮度/色散，对齐 iOS 液态玻璃）；改动实时生效"
        ) {
            // 数据驱动渲染：规格表 → 滑块。新增一个标量参数只需往表里加一行，
            // 不必改动布局代码——避免设置页随参数增长线性膨胀。
            val specs = listOf(
                GlassSliderSpec(
                    label = "玻璃描边粗细",
                    value = glassEdgeWidth,
                    range = 0f..2.5f,
                    format = { v ->
                        if (v <= 0.01f) "无描边" else String.format(java.util.Locale.US, "%.2f dp", v)
                    },
                    onChange = { scope.launch { settings.setGlassEdgeWidth(it) } }
                ),
                GlassSliderSpec(
                    label = "玻璃亮边强度",
                    value = glassLightStrength,
                    range = 0f..1.6f,
                    // 用「倍数」而非百分比：中性值 1.0 若按 1.0/1.6 显示会变成 63%，
                    // 看起来像"没拉满"，容易被误读为默认未生效
                    format = { v -> String.format(java.util.Locale.US, "%.2f×", v) },
                    onChange = { scope.launch { settings.setGlassEdgeLightStrength(it) } }
                ),
                GlassSliderSpec(
                    label = "玻璃压暗程度",
                    value = glassDimAmount,
                    range = 0f..1f,
                    format = { v -> "${(v * 100f).roundToInt()}%" },
                    onChange = { scope.launch { settings.setGlassDimAmount(it) } }
                ),
                // 光学三项（2026-10-21，对齐 iOS 液态玻璃）：仅液态玻璃模式下有视觉效果，
                // 与压暗一致不做 enabled 联动，保持随时可调
                GlassSliderSpec(
                    label = "光源角度",
                    value = glassLightAngle,
                    range = -180f..180f,
                    // -45° 表示左上方光源（默认值），度数即光源在玻璃边缘的方位角
                    format = { v -> String.format(java.util.Locale.US, "%.0f°", v) },
                    onChange = { scope.launch { settings.setGlassLightAngle(it) } }
                ),
                GlassSliderSpec(
                    label = "光源亮度",
                    value = glassLightIntensity,
                    range = 0f..1f,
                    format = { v -> "${(v * 100f).roundToInt()}%" },
                    onChange = { scope.launch { settings.setGlassLightIntensity(it) } }
                ),
                GlassSliderSpec(
                    label = "色散强度",
                    value = glassDispersion,
                    range = 0f..1f,
                    format = { v -> "${(v * 100f).roundToInt()}%" },
                    onChange = { scope.launch { settings.setGlassDispersion(it) } }
                )
            )
            specs.forEach { spec ->
                Text(
                    text = "${spec.label}  ${spec.format(spec.value)}",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 16.dp, top = 6.dp)
                )
                EdqiuSlider(
                    value = spec.value,
                    onValueChange = spec.onChange,
                    valueRange = spec.range,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)
                )
            }

            // 2026-10-21：「玻璃描边颜色」设置项已移除——ThemeEffects.GlassEdgeColor 删除后
            // 描边统一走主题派生色，保持单一色源

            ThinDivider()
            Text(
                text = "深色模式下压暗程度自动 ×1.5 补偿——深色背景上同等压暗更难被感知。",
                fontSize = 11.sp,
                color = Muted,
                lineHeight = 15.sp,
                modifier = Modifier.padding(start = 16.dp, top = 10.dp, end = 16.dp)
            )
            // 分组级恢复默认：只回退本组六项，不动透明度 / 磨砂 / 折射 / 液态玻璃开关
            OutlinedButton(
                onClick = { scope.launch { settings.resetGlassAppearance() } },
                enabled = !glassAppearanceIsDefault,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                shape = RoundedCornerShape(16.dp)
            ) { Text("恢复默认（本组）") }
        }

        // ===== 显示卡组（二次重组：缩放与刷新率同属显示体验） =====
        GroupCard(
            title = "显示",
            description = "全局显示比例与画面流畅度"
        ) {
            SettingItemRow(
                icon = Icons.Outlined.AspectRatio,
                title = "界面缩放",
                subtitle = "调整全局显示比例（50%~100%），字体、卡片与排版同步缩放",
                trailing = {
                    // 2026-09-15：去掉 ChevronRight 假 affordance——本行不可点，交互在下方滑杆
                    Text(
                        "${(displayScale * 100).toInt()}%",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            )
            EdqiuSlider(
                value = displayScale,
                onValueChange = { scope.launch { settings.setDisplayScale(it) } },
                valueRange = 0.5f..1.0f,
                steps = 9, // 5% 步进：0.5 / 0.55 / … / 1.0
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)
            )
            ThinDivider()
            // 强制高刷新率（2026-09-14 v1.4.15）：锁定设备最高刷新率（PLK110=120Hz）
            SettingItemRow(
                icon = Icons.Outlined.Speed,
                title = "强制高刷新率",
                subtitle = "锁定设备最高刷新率（120Hz），动画更顺滑，耗电略增",
                trailing = {
                    DynamicSwitch(
                        checked = highRefreshRate,
                        onCheckedChange = { scope.launch { settings.setHighRefreshRate(it) } }
                    )
                }
            )
            ThinDivider()
            // 减少动效（阶段 7 无障碍）：装饰性动画降级为淡入淡出/跳变。
            // 系统已在「无障碍 → 移除动画」或开发者选项把动画缩放调为 0 时会自动生效，
            // 此时本开关为冗余（两处开启互不冲突，任一生效即可）
            SettingItemRow(
                icon = Icons.Outlined.AccessibilityNew,
                title = "减少动效",
                subtitle = "关闭按压缩放、转场滑动等装饰性动画，仅保留淡入淡出；系统「移除动画」开启时自动生效，此开关为冗余",
                trailing = {
                    DynamicSwitch(
                        checked = appReduceMotion,
                        onCheckedChange = { scope.launch { settings.setReduceMotion(it) } }
                    )
                }
            )
        }

        // ===== 手势与触感卡组（二次重组：返回手势与按压反馈同属交互体验） =====
        GroupCard(
            title = "手势与触感",
            description = "返回手势的跟手动画与按压触感反馈"
        ) {
            // 2026-10 整改：移除「返回手势」假开关——manifest 已固定 enableOnBackInvokedCallback=false
            //（ColorOS 17 上真手指侧滑必然叠加系统缩放预览，App 侧无法抑制），predictiveBackFlow
            // 全工程无消费者，开关实际不产生任何效果，保留只会误导用户。
            ThinDivider()
            // 按压震动档位（2026-09-14）：无感按压的震动强度可调
            // v1.4.12：DropdownMenu 改行内分段控件 —— 下拉菜单空间不足时向上展开会
            // 遮挡上方卡片（用户反馈"出现位置不合理"）；分段 chip 零遮挡、点选即生效
            SettingItemRow(
                icon = Icons.Outlined.Vibration,
                title = "按压震动",
                subtitle = "点击行级元素时的触感反馈强度"
            )
            HapticSegmented(selected = hapticStrength) { level ->
                scope.launch { settings.setHapticStrength(level) }
            }
        }
    }
}

/**
 * 「玻璃外观」标量参数规格（v1.8.0 数据驱动渲染）。
 *
 * 一个参数 = 一条规格，设置页据此自动渲染「标签 + 当前值 + 滑块」，
 * 新增参数无需改动布局代码。命名沿用「对象 × 属性」正交法。
 */
private data class GlassSliderSpec(
    val label: String,
    val value: Float,
    val range: ClosedFloatingPointRange<Float>,
    val format: (Float) -> String,
    val onChange: (Float) -> Unit
)

// 2026-10-21：强调色/描边颜色取色器（AccentSwatch / AccentPresets / AccentColorPickerDialog /
// HueSatValSlider / colorToHsv）随「颜色」卡组移除一并删除，主题固定 iOS 绿后无引用

/** 顶部预览卡：mini header + tab 栏 + 4 色块（按设计稿） */
@Composable
private fun ThemePreviewCard(accentColor: Color, liquidGlassEnabled: Boolean) {
    GlassSurface(
        modifier = Modifier.fillMaxWidth(),
        tier = GlassTier.L1,
        shape = RoundedCornerShape(20.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // header 预览（灰色矩形）
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
            )
            // tab 栏预览（玻璃时高一点，圆角更大）
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (liquidGlassEnabled) 40.dp else 32.dp)
                    .clip(RoundedCornerShape(if (liquidGlassEnabled) 14.dp else 10.dp))
                    .background(
                        if (liquidGlassEnabled) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.85f)
                        .height(8.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.30f))
                )
            }
            // 4 色块（强调色 + 3 深色）
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Box(modifier = Modifier.size(20.dp).clip(RoundedCornerShape(6.dp)).background(accentColor))
                Box(modifier = Modifier.size(20.dp).clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)))
                Box(modifier = Modifier.size(20.dp).clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.40f)))
                Box(modifier = Modifier.size(20.dp).clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.20f)))
            }
        }
    }
}

/** 主题模式 segmented：跟随系统 / 浅色 / 深色 */
@Composable
private fun ThemeSegmented(selected: ThemeMode, onSelect: (ThemeMode) -> Unit) {
    GlassSurface(
        modifier = Modifier.fillMaxWidth(),
        tier = GlassTier.L1,
        shape = RoundedCornerShape(16.dp)
    ) {
        Row(modifier = Modifier.padding(4.dp)) {
            ThemeMode.entries.forEach { mode ->
                val isSelected = mode == selected
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (isSelected) MaterialTheme.colorScheme.surface.copy(alpha = 0.92f) else Color.Transparent)
                        .clickable { onSelect(mode) }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        mode.label,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        fontSize = 14.sp,
                        color = if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

/** Palette selector stays independent of the existing system/light/dark control. */
@Composable
private fun ThemeStyleSegmented(selected: ThemeStyle, onSelect: (ThemeStyle) -> Unit) {
    GlassSurface(
        modifier = Modifier.fillMaxWidth(),
        tier = GlassTier.L1,
        shape = RoundedCornerShape(16.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth().padding(4.dp)) {
            ThemeStyle.entries.forEach { style ->
                val isSelected = style == selected
                val foreground = if (isSelected) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            if (isSelected) MaterialTheme.colorScheme.primaryContainer
                            else Color.Transparent
                        )
                        .selectable(
                            selected = isSelected,
                            role = Role.RadioButton,
                            onClick = { onSelect(style) }
                        )
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = if (style == ThemeStyle.COUI) Icons.Outlined.Palette else Icons.Outlined.Style,
                        contentDescription = null,
                        tint = foreground,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = style.label,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        fontSize = 13.sp,
                        color = foreground
                    )
                    Text(
                        text = if (style == ThemeStyle.COUI) "暖色与柔圆角" else "原配色与圆角",
                        fontSize = 10.sp,
                        color = foreground.copy(alpha = if (isSelected) 0.88f else 0.78f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/** 按压震动 segmented：关闭 / 轻 / 中 / 明确（与主题模式分段同语言） */
@Composable
private fun HapticSegmented(selected: Int, onSelect: (Int) -> Unit) {
    val labels = listOf("关闭", "轻", "中", "明确")
    GlassSurface(
        modifier = Modifier.fillMaxWidth(),
        tier = GlassTier.L1,
        shape = RoundedCornerShape(16.dp)
    ) {
        Row(modifier = Modifier.padding(4.dp)) {
            labels.forEachIndexed { index, label ->
                val isSelected = index == selected
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (isSelected) MaterialTheme.colorScheme.surface.copy(alpha = 0.92f) else Color.Transparent)
                        .clickable { onSelect(index) }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        label,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        fontSize = 14.sp,
                        color = if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

/**
 * 玻璃卡组容器（2026-09-28 二次重组）：支持可选的分组标题 + 职责说明，
 * 让每组"管什么、不管什么"在页面上直接可读，不再是一摞无标题的开关。
 */
@Composable
private fun GroupCard(
    title: String? = null,
    description: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    GlassSurface(
        modifier = Modifier.fillMaxWidth(),
        tier = GlassTier.L1,
        shape = RoundedCornerShape(20.dp)
    ) {
        Column(modifier = Modifier.padding(vertical = 6.dp)) {
            if (title != null) {
                Text(
                    text = title,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.primary,
                    letterSpacing = 0.06.sp,
                    modifier = Modifier.padding(start = 16.dp, top = 8.dp)
                )
                if (description != null) {
                    Text(
                        text = description,
                        fontSize = 11.sp,
                        // 2026-11-11 对比度修复：写死灰 Muted 在玻璃背景对比不足，统一 onSurfaceVariant
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        lineHeight = 15.sp,
                        modifier = Modifier.padding(start = 16.dp, top = 3.dp, end = 16.dp)
                    )
                }
                Spacer(Modifier.height(4.dp))
            }
            content()
        }
    }
}

/** 设置项：图标 + 标题 + 副标题 + 右侧控件 */
@Composable
private fun SettingItemRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    trailing: @Composable (() -> Unit)? = null,
    onClick: (() -> Unit)? = null
) {
    val rowMod = if (onClick != null) Modifier.fillMaxWidth().pressableNoRipple { onClick() } else Modifier.fillMaxWidth()
    Row(
        modifier = rowMod.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface)
            if (!subtitle.isNullOrBlank()) Text(
                subtitle,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        trailing?.invoke()
    }
}

/**
 * 分段选项 chips（2026-09-15）：替代行内 DropdownMenu。
 * 零遮挡、点选即生效；选项过多时 FlowRow 自动换行，选中年份主色高亮。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> OptionChips(
    options: List<T>,
    label: (T) -> String,
    isSelected: (T) -> Boolean,
    onSelect: (T) -> Unit
) {
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        options.forEach { option ->
            val selected = isSelected(option)
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                        else MaterialTheme.colorScheme.surface.copy(alpha = 0.6f)
                    )
                    .border(
                        width = 1.dp,
                        color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                        else MaterialTheme.colorScheme.outline.copy(alpha = 0.2f),
                        shape = RoundedCornerShape(12.dp)
                    )
                    .clickable { onSelect(option) }
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Text(
                    label(option),
                    fontSize = 12.5.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = if (selected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/** 卡组内细分割线 */
@Composable
private fun ThinDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 52.dp),
        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.18f)
    )
}
