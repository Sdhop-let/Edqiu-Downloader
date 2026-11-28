package com.ed.edqiu.data.repository

import android.content.Context
import com.ed.edqiu.data.database.AppDatabase
import com.ed.edqiu.data.database.media.PlaybackProgressEntity
import com.ed.edqiu.log.EdqiuLog

/**
 * 播放进度持久化仓库（波1 2026-11-28）：playback_progress 表读写。
 * 节流与恢复策略在调用方（PlayerViewModel / PlaybackResumePolicy）；本层只管落库。
 *
 * 历史合规：只存 mediaId / 位置 / 时长 / 时间戳——播放源是本地文件路径（无令牌参数），
 * 本表不落任何 URL。
 */
class PlaybackProgressRepository(context: Context) {

    private val dao = AppDatabase.getInstance(context).playbackProgressDao()

    /** 读取单媒体进度（无记录 / 读库失败返回 null，恢复链路静默降级为从头播）。 */
    suspend fun get(mediaId: String): PlaybackProgressEntity? =
        runCatching { dao.get(mediaId) }.getOrNull()

    /**
     * 合并写单媒体进度（节流由调用方控制；写库失败仅记日志，绝不影响播放）。
     * mediaId 空白或形如文件路径（占位实体 id=filePath）直接忽略——
     * 本表 PK 是 download_history.id，占位条目（扫描滞后）不落进度。
     */
    suspend fun save(mediaId: String, positionMs: Long, durationMs: Long) {
        if (mediaId.isBlank() || mediaId.contains('/')) return
        runCatching {
            dao.upsert(
                PlaybackProgressEntity(
                    mediaId = mediaId,
                    positionMs = positionMs.coerceAtLeast(0L),
                    durationMs = durationMs.coerceAtLeast(0L),
                    updatedAt = System.currentTimeMillis()
                )
            )
        }.onFailure { EdqiuLog.w(TAG, "播放进度落库失败 mediaId=$mediaId", it) }
    }

    companion object {
        private const val TAG = "PlaybackProgress"
    }
}
