package com.ed.edqiu.ui.screens.diagnostics

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ed.edqiu.orchestrator.TaskPhase
import com.ed.edqiu.ui.components.EmptyState
import com.ed.edqiu.ui.components.GlassSurface
import com.ed.edqiu.ui.components.GlassTier
import com.ed.edqiu.ui.theme.EdqiuTheme
import com.ed.edqiu.ui.theme.StatusDownloaded
import com.ed.edqiu.ui.theme.StatusDownloadedDark
import com.ed.edqiu.ui.theme.StatusFailed
import com.ed.edqiu.ui.theme.StatusFailedDark
import com.ed.edqiu.ui.theme.StatusGone
import com.ed.edqiu.ui.theme.StatusGoneDark
import com.ed.edqiu.ui.theme.StatusPending
import com.ed.edqiu.ui.theme.StatusPendingDark
import com.ed.edqiu.ui.theme.ThemeMode
import com.ed.edqiu.ui.util.pressableNoRipple

/** 任务操作（透传 DownloadOrchestrator 对应方法）。 */
enum class TaskAction { PAUSE, RESUME, CANCEL, RETRY }

/**
 * 下载诊断页（任务书 5.5 下载监控中心）。
 *
 * 区块（自上而下）：
 * - 返回头 + 「复制诊断信息」（汇总先经 LogRedactor.redact() 再入剪贴板，Toast 反馈）；
 * - 编排器未接线提示（装配前如实呈现，不编造数据）；
 * - 任务列表：阶段 / 当前引擎 / 数据源摘要（脱敏，不含完整 URL）/ 进度与预计剩余 /
 *   重试次数 / 错误分类 / 降级链 + 暂停/继续/取消/重试操作；
 * - 引擎状态：健康（可用/熔断/冷却）、成功率快照、能力徽章。
 *
 * 展示铁律：编排器未上报的字段（字节量/速度/成功率/最近检查时间）显示「等待数据/暂无」。
 */
@Composable
fun DiagnosticsScreen(vm: DiagnosticsViewModel, onBack: () -> Unit) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    DiagnosticsContent(
        state = state,
        onBack = onBack,
        onTaskAction = { taskId, action ->
            when (action) {
                TaskAction.PAUSE -> vm.pause(taskId)
                TaskAction.RESUME -> vm.resume(taskId)
                TaskAction.CANCEL -> vm.cancel(taskId)
                TaskAction.RETRY -> vm.retry(taskId)
            }
        },
        onCopy = {
            // 复制前强制过 LogRedactor（buildDiagnosticReport 内部已脱敏，双保险）
            clipboard.setText(AnnotatedString(vm.buildDiagnosticReport()))
            Toast.makeText(context, "诊断信息已复制（敏感字段已脱敏）", Toast.LENGTH_SHORT).show()
        },
    )
}

@Composable
private fun DiagnosticsContent(
    state: DiagnosticsUiState,
    onBack: () -> Unit,
    onTaskAction: (String, TaskAction) -> Unit,
    onCopy: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(start = 18.dp, top = 14.dp, end = 18.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // ===== 返回头（与收件箱设置二级页同款：L3 玻璃圆钮 + 标题） =====
        Row(verticalAlignment = Alignment.CenterVertically) {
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
                Text(
                    text = "下载诊断",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Black,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "任务编排 · 引擎健康 · 降级链路",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // ===== 复制诊断信息（先脱敏再入剪贴板） =====
        FilledTonalButton(
            onClick = onCopy,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
        ) {
            Text("复制诊断信息（自动脱敏）", fontWeight = FontWeight.SemiBold)
        }

        // ===== 编排器未接线提示（装配前唯一入口：如实说明，不展示假数据） =====
        if (!state.wired) {
            GlassSurface(tier = GlassTier.L1, shape = RoundedCornerShape(20.dp)) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "诊断数据源未接线",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.error
                    )
                    Text(
                        text = "下载编排器尚未装配完成，任务与引擎数据暂不可用。此为装配状态提示，不代表下载功能异常。",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        lineHeight = 16.sp
                    )
                }
            }
        }

        // ===== 区块一：任务列表 =====
        SectionTitle("任务列表", "阶段 · 引擎 · 进度 · 降级链")

        if (state.tasks.isEmpty()) {
            val allHealthy = state.engines.isNotEmpty() && state.engines.all { it.available }
            EmptyState(
                icon = if (allHealthy) "✅" else "🛰️",
                title = if (allHealthy) "一切正常" else "暂无活动任务",
                description = if (allHealthy) "当前没有下载任务，全部引擎健康可用" else "新的下载任务开始后，这里会显示实时诊断",
                modifier = Modifier.fillMaxWidth().height(360.dp)
            )
        } else {
            state.tasks.forEach { task ->
                TaskCard(task = task, onAction = onTaskAction)
            }
        }

        // ===== 区块二：引擎状态 =====
        SectionTitle("引擎状态", "健康快照 · 能力标签")

        if (state.engines.isEmpty() && state.wired) {
            Text(
                text = "暂无已注册引擎",
                fontSize = 12.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp)
            )
        }
        state.engines.forEach { engine ->
            EngineCard(engine)
        }
    }
}

// ================= 任务卡 =================

@Composable
private fun TaskCard(task: TaskDiagnostics, onAction: (String, TaskAction) -> Unit) {
    val phaseColor = phaseColor(task.phase)
    GlassSurface(tier = GlassTier.L1, shape = RoundedCornerShape(20.dp)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // 行 1：阶段徽章 + 车道 + 当前引擎
            Row(verticalAlignment = Alignment.CenterVertically) {
                PhasePill(text = taskPhaseLabel(task.phase), color = phaseColor)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = task.laneLabel,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = engineDisplayName(task.currentEngineId),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            // 行 2：taskId（等宽）+ 数据源摘要（脱敏）
            Text(
                text = task.taskId,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = task.dataSourceSummary,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            // 行 3：进度（仅进行中阶段展示；字节量/速度编排器未上报 → 等待数据）
            val inFlight = task.phase == TaskPhase.DOWNLOADING || task.phase == TaskPhase.RETRY_WAITING
            if (inFlight) {
                LinearProgressIndicator(
                    progress = { task.progress.coerceIn(0f, 1f) },
                    color = phaseColor,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "进度 ${(task.progress * 100).toInt()}%",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = formatEta(task.etaSeconds),
                        fontSize = 11.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    text = "字节量 / 实时速度 / 平均速度：等待数据（编排器未上报）",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // 行 4：重试计数
            if (task.retryCount > 0) {
                Text(
                    text = "重试 ${task.retryCount} 次",
                    fontSize = 11.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // 行 5：降级历史（引擎切换链）
            task.degradationChain.forEach { step ->
                Text(
                    text = "降级 · $step",
                    fontSize = 11.5.sp,
                    color = phaseColor(TaskPhase.RETRY_WAITING),
                    lineHeight = 15.sp
                )
            }

            // 行 6：错误（已脱敏）
            task.errorMessage?.let { message ->
                Text(
                    text = "错误 · $message",
                    fontSize = 11.5.sp,
                    color = phaseColor(TaskPhase.FAILED),
                    lineHeight = 15.sp
                )
            }

            // 行 7：操作（触控目标 ≥ 48dp）
            TaskActions(task, onAction)
        }
    }
}

/** 按阶段给出可用操作：进行中=暂停+取消；暂停=继续+取消；失败/重试等待=重试；终态=重试。 */
@Composable
private fun TaskActions(task: TaskDiagnostics, onAction: (String, TaskAction) -> Unit) {
    val actions: List<Pair<TaskAction, String>> = when (task.phase) {
        TaskPhase.PENDING, TaskPhase.RESOLVING, TaskPhase.SELECTING, TaskPhase.DOWNLOADING ->
            listOf(TaskAction.PAUSE to "暂停", TaskAction.CANCEL to "取消")
        TaskPhase.PAUSED ->
            listOf(TaskAction.RESUME to "继续", TaskAction.CANCEL to "取消")
        TaskPhase.RETRY_WAITING ->
            listOf(TaskAction.RETRY to "立即重试", TaskAction.CANCEL to "取消")
        TaskPhase.FAILED, TaskPhase.CANCELLED, TaskPhase.COMPLETED ->
            listOf(TaskAction.RETRY to "重试")
    }
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        actions.forEach { (action, label) ->
            TextButton(
                onClick = { onAction(task.taskId, action) },
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(label)
            }
        }
    }
}

private fun formatEta(etaSeconds: Long): String {
    if (etaSeconds <= 0) return "预计剩余：等待数据"
    return if (etaSeconds < 60) {
        "预计剩余约 ${etaSeconds}s"
    } else {
        "预计剩余约 ${etaSeconds / 60} 分 ${etaSeconds % 60} 秒"
    }
}

// ================= 引擎卡 =================

@Composable
private fun EngineCard(engine: EngineDiagnostics) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val healthColor = if (engine.available) {
        if (dark) StatusDownloadedDark else StatusDownloaded
    } else {
        if (dark) StatusFailedDark else StatusFailed
    }
    GlassSurface(tier = GlassTier.L1, shape = RoundedCornerShape(20.dp)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = engine.displayName,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = engine.engineId,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                PhasePill(
                    text = if (engine.available) "可用" else "熔断冷却中",
                    color = healthColor
                )
            }

            // 健康快照：成功率/最近检查暂无统计源 → 如实显示「暂无」
            Text(
                text = "成功率：${engine.recentSuccessRate?.let { "${(it * 100).toInt()}%" } ?: "暂无"}" +
                    " · 最近检查：暂无 · ${engine.rateLimitRiskLabel}",
                fontSize = 11.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            engine.breakerNote?.let { note ->
                Text(
                    text = "熔断$note",
                    fontSize = 11.5.sp,
                    color = healthColor,
                    lineHeight = 15.sp
                )
            }
            engine.lastError?.let { error ->
                Text(
                    text = "最近错误 · $error",
                    fontSize = 11.5.sp,
                    color = phaseColor(TaskPhase.FAILED),
                    lineHeight = 15.sp
                )
            }

            // 能力徽章：平台 / 媒体类型 / 特性
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                engine.platformLabels.forEach { CapabilityBadge(it) }
                engine.mediaKindLabels.forEach { CapabilityBadge(it) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (engine.requiresAuth) CapabilityBadge("需认证")
                if (engine.supportsMuxing) CapabilityBadge("可合并音视频")
                if (engine.supportsRangeResumption) CapabilityBadge("断点续传")
            }
        }
    }
}

// ================= 通用小组件 =================

@Composable
private fun SectionTitle(title: String, subtitle: String) {
    Column {
        Text(
            text = title,
            fontSize = 15.sp,
            fontWeight = FontWeight.Black,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = subtitle,
            fontSize = 11.5.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** 彩色文本 + 同色 12% 底胶囊（项目状态色用法约定）。 */
@Composable
private fun PhasePill(text: String, color: Color) {
    Text(
        text = text,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        color = color,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = 10.dp, vertical = 4.dp)
    )
}

@Composable
private fun CapabilityBadge(label: String) {
    Text(
        text = label,
        fontSize = 10.5.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.72f))
            .padding(horizontal = 8.dp, vertical = 3.dp)
    )
}

/** 阶段语义色（iOS 系统色口径，浅/深两档，与 ui/theme/Color.kt 同源）。 */
@Composable
fun phaseColor(phase: TaskPhase): Color {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    return when (phase) {
        TaskPhase.PENDING, TaskPhase.RETRY_WAITING ->
            if (dark) StatusPendingDark else StatusPending
        TaskPhase.RESOLVING, TaskPhase.SELECTING, TaskPhase.DOWNLOADING ->
            if (dark) Color(0xFFD1D1D6) else Color(0xFF333338)
        TaskPhase.COMPLETED ->
            if (dark) StatusDownloadedDark else StatusDownloaded
        TaskPhase.FAILED ->
            if (dark) StatusFailedDark else StatusFailed
        TaskPhase.CANCELLED, TaskPhase.PAUSED ->
            if (dark) StatusGoneDark else StatusGone
    }
}

// ================= 预览（Fake 状态流，独立于编排器装配） =================

@Preview(name = "下载诊断 · 有任务", showBackground = true, widthDp = 420)
@Composable
private fun DiagnosticsPreviewPopulated() {
    EdqiuTheme(themeMode = ThemeMode.LIGHT) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            DiagnosticsContent(
                state = DiagnosticsUiState(
                    wired = true,
                    tasks = listOf(
                        TaskDiagnostics(
                            taskId = "x_1945123456_1",
                            phase = TaskPhase.DOWNLOADING,
                            platformLabel = "X（Twitter）",
                            postId = "1945123456",
                            dataSourceSummary = "X（Twitter）· 帖子 1945123456",
                            laneLabel = "用户下载",
                            currentEngineId = "ytdlp",
                            progress = 0.42f,
                            etaSeconds = 96,
                            retryCount = 1,
                            degradationChain = listOf("FXTwitter 直连 → yt-dlp（网络错误）"),
                            errorMessage = null,
                        ),
                        TaskDiagnostics(
                            taskId = "x_1945999999_2",
                            phase = TaskPhase.RETRY_WAITING,
                            platformLabel = "X（Twitter）",
                            postId = "1945999999",
                            dataSourceSummary = "X（Twitter）· 帖子 1945999999",
                            laneLabel = "订阅自动",
                            currentEngineId = "fxtwitter",
                            progress = 0f,
                            etaSeconds = 0,
                            retryCount = 2,
                            degradationChain = emptyList(),
                            errorMessage = "网络请求失败（已脱敏）",
                        ),
                    ),
                    engines = listOf(
                        EngineDiagnostics(
                            engineId = "fxtwitter", displayName = "FXTwitter 直连",
                            available = true, breakerNote = null,
                            recentSuccessRate = null, lastError = null,
                            platformLabels = listOf("X（Twitter）"),
                            mediaKindLabels = listOf("图片", "视频"),
                            requiresAuth = false, supportsMuxing = false,
                            supportsRangeResumption = true, rateLimitRiskLabel = "限流风险：低",
                        ),
                        EngineDiagnostics(
                            engineId = "ytdlp", displayName = "yt-dlp",
                            available = false, breakerNote = "（连续失败 3 次，冷却 10 分钟）",
                            recentSuccessRate = null, lastError = null,
                            platformLabels = listOf("X（Twitter）", "Bluesky"),
                            mediaKindLabels = listOf("视频"),
                            requiresAuth = true, supportsMuxing = true,
                            supportsRangeResumption = false, rateLimitRiskLabel = "限流风险：中",
                        ),
                        EngineDiagnostics(
                            engineId = "bsky", displayName = "Bluesky 通道",
                            available = true, breakerNote = null,
                            recentSuccessRate = null, lastError = null,
                            platformLabels = listOf("Bluesky"),
                            mediaKindLabels = listOf("图片", "视频"),
                            requiresAuth = false, supportsMuxing = false,
                            supportsRangeResumption = false, rateLimitRiskLabel = "限流风险：无",
                        ),
                    ),
                ),
                onTaskAction = { _, _ -> },
                onCopy = {},
                onBack = {},
            )
        }
    }
}

@Preview(name = "下载诊断 · 未接线", showBackground = true, widthDp = 420)
@Composable
private fun DiagnosticsPreviewNotWired() {
    EdqiuTheme(themeMode = ThemeMode.LIGHT) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            DiagnosticsContent(
                state = DiagnosticsUiState(wired = false),
                onTaskAction = { _, _ -> },
                onCopy = {},
                onBack = {},
            )
        }
    }
}
