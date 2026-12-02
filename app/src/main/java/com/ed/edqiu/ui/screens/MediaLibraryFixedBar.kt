package com.ed.edqiu.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ed.edqiu.ui.components.GlassSurface
import com.ed.edqiu.ui.components.GlassTier
import com.ed.edqiu.ui.util.pressableNoRipple

@Composable
internal fun MediaLibraryFixedBar(
    allCount: Int,
    totalBytes: Long,
    // 2026-10-24 排版重排：筛选胶囊进固定区（title 正下方），升级移列表操作行
    filter: LibraryFilter,
    videoCount: Int,
    imageCount: Int,
    // 阶段4 v18：收藏筛选胶囊
    favoriteCount: Int,
    onFilterChange: (LibraryFilter) -> Unit,
    searchActive: Boolean,
    onSearchToggle: () -> Unit,
    onScan: () -> Unit,
    collapse: Float
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // 2026-11-07 对称排版：标题居中，搜索（左）/ 刷新（右）两侧 44dp 圆钮等宽；
        // E 徽章退役（品牌已在开屏/我的页头像体现，标题行不再挤色块）
        Row(verticalAlignment = Alignment.CenterVertically) {
        // 搜索入口（2026-09-15 批次5）：文案/作者/文件名模糊搜索
        LibraryHeaderIconButton(onClick = onSearchToggle, contentDescription = "搜索媒体库") {
            Icon(
                if (searchActive) Icons.Outlined.SearchOff else Icons.Outlined.Search,
                contentDescription = null,
                tint = if (searchActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "媒体库",
                // 2026-10-24 与收件箱折叠语言对齐：标题随滚动 20→17sp 收缩
                fontSize = com.ed.edqiu.ui.components.titleCollapseSize(collapse, 20.sp, 17.sp),
                lineHeight = 25.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = (-0.02).sp,
                color = MaterialTheme.colorScheme.onSurface
            )
            // 数据副行：随 collapse 高度收到 0（空间真正让位，对齐收件箱副标题）
            if (collapse < 0.98f) {
                Text(
                    text = "$allCount 件作品 · 共 ${formatFileSize(totalBytes)}",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .height((16 * (1f - collapse)).dp)
                        .graphicsLayer { alpha = 1f - collapse }
                )
            }
        }
        LibraryHeaderIconButton(onClick = onScan, contentDescription = "刷新媒体库") {
            Icon(Icons.Outlined.Refresh, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(21.dp))
        }
        }

        // ── 筛选胶囊行（2026-10-24 用户要求：固定在 title 正下方，滚动不离开）──
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val options = listOf(
                Triple(LibraryFilter.ALL, "全部", allCount),
                Triple(LibraryFilter.VIDEO, "视频", videoCount),
                Triple(LibraryFilter.IMAGE, "图片", imageCount),
                Triple(LibraryFilter.FAVORITES, "收藏", favoriteCount)
            )
            options.forEach { (value, label, count) ->
                val selected = filter == value
                GlassSurface(
                    tier = if (selected) GlassTier.L2 else GlassTier.L1,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .pressableNoRipple { onFilterChange(value) }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = label,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "$count",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
                        )
                    }
                }
            }
        }
    }
}