package com.ed.edqiu.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import com.ed.edqiu.ui.privacy.privacyRevealGesture
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import com.ed.edqiu.ui.util.rememberReduceMotion
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import com.ed.edqiu.data.model.LinkStatus
import com.ed.edqiu.ui.privacy.LocalPrivacyBlur
import com.ed.edqiu.ui.privacy.PrivacyBlurBox
import com.ed.edqiu.ui.privacy.PrivacyText
import com.ed.edqiu.data.model.SavedLink
import com.ed.edqiu.ui.components.GlassSurface
import com.ed.edqiu.ui.components.GlassTier
import com.ed.edqiu.ui.theme.statusColor
import com.ed.edqiu.ui.util.formatRelativeTime

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LinkCard(
    link: SavedLink,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    onSelectionToggle: () -> Unit = {},
    onQuickDelete: (() -> Unit)? = null,
    // 卡片直接下载（待处理/失败时显示，免进详情页即可下载）
    onDownload: (() -> Unit)? = null,
    // 实时下载进度（2026-09-15）：0..99，null = 该条当前未在下载中。
    // 数据来自 DownloadTaskBus（双引擎 300ms 节流回写），下载中显示
    // 「下载中 xx%」pill + 细进度条，下载完成即由 DB 的 DOWNLOADED 状态接管。
    downloadProgress: Int? = null
) {
    // 2026-11-11 真机修复：DB 状态优先——DOWNLOADED 条目即使 Bus 残留聚合值也不显示
    // 「下载中」pill（注释声称的「由 DB 接管」此前并未实现，isDownloading 只看进度非空）
    val isDownloading = downloadProgress != null && link.status != LinkStatus.DOWNLOADED
    val accent = if (isDownloading) {
        MaterialTheme.colorScheme.primary
    } else {
        statusColor(link.status)
    }
    val author = link.authorName?.takeIf { it.isNotBlank() }
        ?: link.authorId?.takeIf { it.isNotBlank() }
        ?: "未知作者"
    val preview = link.caption?.takeIf { it.isNotBlank() } ?: link.rawUrl
    // E-0.1.3（2026-11-28）多平台口径：metadata 兜底不再硬编码 x.com——Bluesky 条目
    // （authorId 缺失时）此前显示 "x.com/status/{rkey}" 纯属误导
    val isBsky = link.rawUrl.contains("bsky.app", ignoreCase = true)
    val metadata = link.authorId?.takeIf { it.isNotBlank() }
        ?: if (isBsky) "bsky.app/post/${link.tweetId.takeLast(8)}"
        else "x.com/status/${link.tweetId.takeLast(8)}"

    // 隐私模式（2026-11-12）：文字 + 缩略图统一由整卡 reveal 控制，按住期间临时显示。
    val privacyActive = LocalPrivacyBlur.current
    var reveal by remember(link.tweetId, privacyActive) { mutableStateOf(false) }
    val hideText = privacyActive && !reveal
    val reduceMotion = rememberReduceMotion()
    val isSelectedForSemantics = selected

    // Inbox entries are content, not transient controls: keep the card surface quiet so URLs,
    // status and thumbnail remain primary; Liquid Glass is reserved for the floating toolbar.
    // 按压反馈（2026-09-14）：iOS 风按压缩放（0.975）替代涟漪 —— 按下即跟手，松手弹性回位
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    // 隐私模式下手势不走 interactionSource，用 reveal 补按压缩放反馈
    val effectivePressed = if (privacyActive) reveal else pressed
    val cardScale by animateFloatAsState(
        targetValue = if (effectivePressed && !reduceMotion) 0.975f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 1100f),
        label = "linkCardPress"
    )
    // 隐私模式手势（2026-12-09 二次定案）：按住 0.5 秒直接揭示内容（松手复位打码）+ 短按点击。
    // 长按弹「隐藏条目」脱敏菜单的设计已移除——用户实测反馈菜单是干扰（长按意图就是看内容，
    // 按住时长落在菜单区间反而弹出无用弹窗）；多选入口收敛为顶栏「多选」按钮。
    // onLongPress 参数不传：隐私分支松手一律按短按处理。
    // 非隐私模式：点击 + 长按弹菜单，保持原行为。
    val gestureModifier = if (privacyActive) {
        Modifier.privacyRevealGesture(
            enabled = privacyActive,
            gestureKey = link.tweetId,
            onRevealChange = { reveal = it },
            onTap = { if (selectionMode) onSelectionToggle() else onClick() },
        )
    } else {
        Modifier.combinedClickable(
            interactionSource = interactionSource,
            indication = null,
            onClick = if (selectionMode) onSelectionToggle else onClick,
            onLongClick = onLongClick
        )
    }
    // 2026-12-09 材质统一（方案 A 用户拍板）：收件箱卡片泛白修复。
    // 旧壳 ContentSurface = 不透明 surfaceContainerLow（浅色 #F7F7FA 实底），
    // 在壁纸舞台上与统计卡/搜索栏/筛选胶囊的 GlassSurface 玻璃语言割裂成"死白块"。
    // 现迁回 GlassSurface L2——与统计总览卡（信息密集组件先例，ListScreen
    // InboxOverviewCard）同材质同层级：浅色 bgAlpha 0.38 + 0.12 白衬底保证文字
    // 可读性，深色走 DarkGlassBase；真折射/磨砂/边缘光自动跟随全局玻璃三滑块。
    // 按压缩放/选中态淡底/隐私模糊/状态 pill 全部保留，仅换壳。
    GlassSurface(
        tier = GlassTier.L2,
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = cardScale
                scaleY = cardScale
            }
            .then(gestureModifier)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                this.selected = isSelectedForSemantics
            }
    ) {
        // 选中态：状态色描边 + 淡底
        Box(
            Modifier
                .matchParentSize()
                .background(
                    if (selected) accent.copy(alpha = 0.08f) else Color.Transparent
                )
        )
        Row(
            modifier = Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (selectionMode) {
                CheckCircle(
                    checked = selected,
                    onCheckedChange = { onSelectionToggle() },
                    // 补偿原 M3 Checkbox 的 48dp 触达占位，行左缘节奏不变
                    modifier = Modifier.padding(horizontal = 8.dp)
                )
            }
            // 批量模式下也保留视频/图片预览缩略图（勾选框与缩略图并排）
            LinkPreviewImage(link = link, accent = accent, privacyEnabled = hideText)

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PrivacyText(
                        text = author,
                        enabled = hideText,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    // 下载中：pill 换成「下载中 xx%」（主题蓝），下载完成由 DOWNLOADED 状态接管
                    if (isDownloading) {
                        // isDownloading 已蕴含 downloadProgress != null，见其定义
                        DownloadingPill(progress = downloadProgress)
                    } else {
                        StatusPill(status = link.status)
                    }
                    // 待处理/失败记录直接下载：免进详情页，点卡片旁下载键即触发（推文不存在则无意义）
                    // 下载中不显示下载键，防止重复触发
                    if ((link.status == LinkStatus.PENDING || link.status == LinkStatus.FAILED) &&
                        !isDownloading &&
                        !selectionMode && onDownload != null
                    ) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Surface(
                            onClick = onDownload,
                            shape = CircleShape,
                            color = accent.copy(alpha = 0.10f),
                            border = BorderStroke(1.dp, accent.copy(alpha = 0.30f))
                        ) {
                            Icon(
                                Icons.Default.Download,
                                contentDescription = "下载",
                                tint = accent,
                                modifier = Modifier.padding(4.dp).size(16.dp)
                            )
                        }
                    }
                    // 失败/推文不存在记录快速删除键：非批量选择模式时显示（死链最需要一键清理）
                    if ((link.status == LinkStatus.FAILED || link.status == LinkStatus.DELETED) &&
                        !selectionMode && onQuickDelete != null
                    ) {
                        Spacer(modifier = Modifier.width(6.dp))
                        val deleteTint = if (link.status == LinkStatus.DELETED) {
                            statusColor(LinkStatus.DELETED)
                        } else {
                            MaterialTheme.colorScheme.error
                        }
                        Surface(
                            onClick = onQuickDelete,
                            shape = CircleShape,
                            color = deleteTint.copy(alpha = 0.10f),
                            border = BorderStroke(1.dp, deleteTint.copy(alpha = 0.25f))
                        ) {
                            Icon(
                                Icons.Default.Delete,
                                contentDescription = "删除失败记录",
                                tint = deleteTint,
                                modifier = Modifier.padding(4.dp).size(16.dp)
                            )
                        }
                    }
                }

                PrivacyText(
                    text = preview,
                    enabled = hideText,
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    minLines = 1
                )

                // 失败原因行（2026-10-22 用户要求「失败告知具体内容」）：FAILED/DELETED
                // 且有 lastError 时直接在卡片上显示引擎链失败详情（单行截断，长按进详情看全）
                if (link.lastError != null &&
                    (link.status == LinkStatus.FAILED || link.status == LinkStatus.DELETED)
                ) {
                    Text(
                        text = "失败原因：${link.lastError}",
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        color = if (link.status == LinkStatus.FAILED) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                // 实时下载进度条（仅下载中显示）：4dp 细条 + 主题蓝，随百分比平滑推进
                if (isDownloading) {
                    // isDownloading 已蕴含 downloadProgress != null，见其定义
                    val animatedProgress by animateFloatAsState(
                        targetValue = downloadProgress / 100f,
                        animationSpec = tween(durationMillis = 280),
                        label = "linkCardDownloadProgress"
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(animatedProgress.coerceIn(0.02f, 1f))
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary)
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PrivacyText(
                        text = metadata,
                        enabled = hideText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = formatRelativeTime(link.savedAt),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun LinkPreviewImage(link: SavedLink, accent: Color, privacyEnabled: Boolean) {
    Box(
        modifier = Modifier
            .size(80.dp)
            .clip(MaterialTheme.shapes.medium)
            // 2026-08-17 去蓝：不再用 primary→tertiary→accent 的蓝色渐变底（滚动时形成
            // "蓝色方块遮挡卡片"的视觉），改为中性浅底 + 状态色淡 tint；有封面图时仍显示封面
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        MaterialTheme.colorScheme.surfaceContainerHigh,
                        MaterialTheme.colorScheme.surfaceContainer,
                        accent.copy(alpha = 0.30f)
                    )
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        if (!link.thumbnailUrl.isNullOrBlank()) {
            // 隐私模式（2026-11-12）：预览图模糊由整卡 reveal 统一控制（头像/状态点/播放钮保持清晰）
            PrivacyBlurBox(enabled = privacyEnabled, modifier = Modifier.fillMaxSize()) {
                AsyncImage(
                    model = link.thumbnailUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
        } else {
            // E-0.1.3：无封面占位字按平台区分（X 推文 / Bluesky 帖子），不再恒显 "X"
            Text(
                text = if (link.rawUrl.contains("bsky.app", ignoreCase = true)) "B" else "X",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Black,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
            shadowElevation = 1.dp
        ) {
            Icon(
                imageVector = Icons.Default.PlayArrow,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .padding(5.dp)
                    .size(18.dp)
            )
        }

        if (!link.avatarUrl.isNullOrBlank()) {
            AsyncImage(
                model = link.avatarUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(7.dp)
                    .size(28.dp)
                    .clip(CircleShape)
                    .border(2.dp, MaterialTheme.colorScheme.surface, CircleShape)
            )
        } else {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(7.dp)
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF38BDF8))
                    .border(2.dp, MaterialTheme.colorScheme.surface, CircleShape)
            )
        }

        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(8.dp)
                .size(12.dp)
                .clip(CircleShape)
                .background(accent)
                .border(2.dp, MaterialTheme.colorScheme.surface, CircleShape)
        )
    }
}

@Composable
private fun StatusPill(status: LinkStatus) {
    val color = statusColor(status)
    val label = when (status) {
        LinkStatus.PENDING -> "未下载"
        LinkStatus.DOWNLOADED -> "已下载"
        LinkStatus.FAILED -> "失败"
        LinkStatus.DELETED -> "推文不存在"
    }
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = color,
        fontWeight = FontWeight.ExtraBold,
        modifier = Modifier
            .clip(CircleShape)
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = 8.dp, vertical = 4.dp)
    )
}

/** 下载中状态 pill：「下载中 43%」，主题蓝，与 [StatusPill] 同形态。 */
@Composable
private fun DownloadingPill(progress: Int) {
    Text(
        text = "下载中 $progress%",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.ExtraBold,
        modifier = Modifier
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
            .padding(horizontal = 8.dp, vertical = 4.dp)
    )
}
