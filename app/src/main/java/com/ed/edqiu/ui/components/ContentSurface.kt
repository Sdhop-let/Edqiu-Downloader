package com.ed.edqiu.ui.components

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Quiet liquid-glass content plane for information-heavy cards.
 *
 * It shares the live backdrop refraction and theme controls with other glass surfaces while
 * keeping the lowest surface tier and a light outline for text and media content.
 */
@Composable
fun ContentSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(20.dp),
    color: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    borderColor: Color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.52f),
    borderWidth: Dp = 1.dp,
    allowRealRefraction: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    GlassSurface(
        modifier = modifier,
        tier = GlassTier.L1,
        shape = shape,
        tint = color,
        allowRealRefraction = allowRealRefraction
    ) {
        content()
        Box(
            modifier = Modifier
                .matchParentSize()
                .border(borderWidth, borderColor, shape)
        )
    }
}
