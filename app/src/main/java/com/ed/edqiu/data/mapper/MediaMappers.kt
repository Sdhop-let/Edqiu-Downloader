package com.ed.edqiu.data.mapper

import com.ed.edqiu.data.database.DownloadHistoryEntity
import com.ed.edqiu.data.model.MediaType

/**
 * 阶段 4 S2 收藏链路 Mapper：Entity → UI 模型（设计文档 §7 S2）。
 *
 * 收敛方向说明：媒体域数据层目前以 DownloadHistoryEntity 直接穿透到 UI
 * （GridMediaCard/PlayerUiState 等直依赖实体）。本次不重构既有链路，只为收藏视图
 * 建立「实体 → UI 模型」的第一条映射通道；后续合集/智能合集页面沿用同一模式，
 * 逐步把 UI 对实体的直接依赖收敛到 mapper 层。
 */

/** 收藏条目的 UI 模型（收藏视图/收藏智能合集用，含渲染所需最小字段集）。 */
data class FavoriteMediaItem(
    /** = download_history.id（画质升级换路径保 id）。 */
    val id: String,
    val title: String,
    val thumbnail: String,
    val mediaType: MediaType,
    val filePath: String,
    val fileSize: Long,
    val duration: Long,
    val uploader: String,
    /** 作者显示名（null=用 uploader handle 兜底）。 */
    val authorName: String?,
    /** 收藏时间（epoch ms；旧实现 null 由排序兜底）。 */
    val favoritedAt: Long?
)

fun DownloadHistoryEntity.toFavoriteMediaItem(): FavoriteMediaItem = FavoriteMediaItem(
    id = id,
    title = title,
    thumbnail = thumbnail,
    mediaType = mediaType,
    filePath = filePath,
    fileSize = fileSize,
    duration = duration,
    uploader = uploader,
    authorName = authorName,
    favoritedAt = favoritedAt
)
