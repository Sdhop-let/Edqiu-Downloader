package com.ed.edqiu.ui.screens

import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import com.ed.edqiu.data.database.DownloadHistoryEntity
import kotlin.math.min
import kotlin.math.roundToInt

/** 根据媒体实体尺寸返回媒体框比例；尺寸未知时交由布局保留默认比例。 */
internal fun mediaFrameRatio(entity: DownloadHistoryEntity, isImage: Boolean): Float? {
    val w = entity.mediaWidth
    val h = entity.mediaHeight
    if (w != null && h != null && w > 0 && h > 0) return w.toFloat() / h.toFloat()
    return null
}

/** 比例驱动的媒体框布局；比例及全屏状态在测量阶段读取，动画只触发重测量。 */
internal fun Modifier.mediaFrame(
    ratio: () -> Float,
    fullscreen: () -> Boolean
): Modifier = layout { measurable, constraints ->
    val placeable = if (fullscreen() || !constraints.hasBoundedWidth || !constraints.hasBoundedHeight) {
        measurable.measure(constraints)
    } else {
        val r = ratio().takeIf { it > 0f } ?: 16f / 9f
        val frameW = min(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat() * r)
        val w = frameW.roundToInt().coerceIn(0, constraints.maxWidth)
        val h = (frameW / r).roundToInt().coerceIn(0, constraints.maxHeight)
        measurable.measure(Constraints.fixed(w, h))
    }
    layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
}
