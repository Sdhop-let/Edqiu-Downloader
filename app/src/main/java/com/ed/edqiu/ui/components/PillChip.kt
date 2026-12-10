package com.ed.edqiu.ui.components

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ed.edqiu.ui.util.pressableNoRipple

/**
 * 统一分段胶囊选择 chip（2026-10-10 固定配色重构）。
 *
 * 替代 M3 FilterChip 的默认形态，采用分段控制语义与全局玻璃材质：
 * 选中态使用高一层镜面与强调色，未选中态保持轻薄，按压走全局果冻反馈。
 */
@Composable
fun PillChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val content = if (selected) MaterialTheme.colorScheme.onSurface
    else MaterialTheme.colorScheme.onSurfaceVariant
    GlassSurface(
        modifier = modifier.pressableNoRipple(enabled = enabled) { onClick() },
        tier = if (selected) GlassTier.L2 else GlassTier.L1,
        shape = RoundedCornerShape(12.dp),
        tint = if (selected) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.surfaceContainer
    ) {
        Text(
            text = label,
            color = if (enabled) content else content.copy(alpha = 0.38f),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
        )
    }
}
