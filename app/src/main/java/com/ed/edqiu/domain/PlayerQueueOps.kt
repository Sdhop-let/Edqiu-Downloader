package com.ed.edqiu.domain

import com.ed.edqiu.data.database.DownloadHistoryEntity
import com.ed.edqiu.data.model.MediaFileTypes

/**
 * 播放队列纯操作（波1 2026-11-28）：全部为无副作用纯函数，供 PlayerViewModel 调用与
 * 纯 JVM 单测。队列条目身份 = entity.id（download_history 主键，画质升级换路径保 id）。
 */

/** 连播队列来源（播放页队列面板循环切换）。 */
enum class PlayerQueueSource(val label: String) {
    /** 同类型全部（默认，v1.6.9 会话行为：按入口素材类型全库分流）。 */
    SAME_TYPE_ALL("全部"),
    /** 同作者（uploader 精确匹配）。 */
    SAME_AUTHOR("同作者"),
    /** 同合集（当前媒体所属的第一个合集）。 */
    SAME_COLLECTION("同合集")
}

object PlayerQueueOps {

    /** 添加（按 id 去重：已存在原样返回同一实例，不存在追加到队尾）。 */
    fun add(
        queue: List<DownloadHistoryEntity>,
        entity: DownloadHistoryEntity
    ): List<DownloadHistoryEntity> {
        if (queue.any { it.id == entity.id }) return queue
        return queue + entity
    }

    /** 按 filePath 移除（不存在原样返回）。 */
    fun remove(queue: List<DownloadHistoryEntity>, filePath: String): List<DownloadHistoryEntity> {
        if (queue.none { it.filePath == filePath }) return queue
        return queue.filterNot { it.filePath == filePath }
    }

    /**
     * 移动 fromIndex 条到 toIndex（对齐 Media3 moveMediaItem 语义）。
     * 越界或无变化时返回原列表实例。
     */
    fun move(
        queue: List<DownloadHistoryEntity>,
        fromIndex: Int,
        toIndex: Int
    ): List<DownloadHistoryEntity> {
        if (fromIndex !in queue.indices || toIndex !in queue.indices || fromIndex == toIndex) {
            return queue
        }
        val mutable = queue.toMutableList()
        val item = mutable.removeAt(fromIndex)
        mutable.add(toIndex, item)
        return mutable
    }

    /**
     * 类型分流（会话内同类型，v1.6.9 规则保持）：entryIsImage=true 只留图片，
     * 否则只留非图片。队列来源切换重建时同样适用，视频/图片会话不穿插。
     */
    fun filterSameType(
        candidates: List<DownloadHistoryEntity>,
        entryIsImage: Boolean
    ): List<DownloadHistoryEntity> = candidates.filter { entity ->
        val isImage = MediaFileTypes.isImageFile(entity.filePath)
        if (entryIsImage) isImage else !isImage
    }

    /** 按 id 去重（保留首个出现；队列来源重建的兜底防线）。 */
    fun dedupe(queue: List<DownloadHistoryEntity>): List<DownloadHistoryEntity> {
        val seen = mutableSetOf<String>()
        return queue.filter { seen.add(it.id) }
    }

    /** 入口条目缺失时前置（真实实体或占位），保证会话列表有该页可对齐。 */
    fun ensureEntryPresent(
        queue: List<DownloadHistoryEntity>,
        entry: DownloadHistoryEntity
    ): List<DownloadHistoryEntity> =
        if (queue.any { it.filePath == entry.filePath }) queue else listOf(entry) + queue
}
