package com.ed.edqiu.data.database.media

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.ed.edqiu.data.database.DownloadHistoryEntity

/**
 * 阶段 4（2026-11-28 S1 已接线）：媒体资源管理中心 6 实体。
 *
 * 本文件实体已注册到 AppDatabase entities 数组（v18），由 MIGRATION_17_18 建表。
 *
 * 外键删除策略总则（设计文档 §3.2）：子表全部 ON DELETE CASCADE——
 * 删媒体行自动清关联与播放进度；删合集/标签自动清关联；媒体本体永不被级联删除。
 */

/**
 * 自定义合集（7.2 Collection）。智能合集不落表，纯查询定义（见 MediaLibDaos）。
 */
@Entity(
    tableName = "media_collections",
    indices = [Index(value = ["name"], unique = true)]
)
data class MediaCollectionEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    /** 合集名（唯一）。 */
    val name: String,
    val createdAt: Long,
    val updatedAt: Long
)

/**
 * 合集 ↔ 媒体 多对多交叉表（7.2 CollectionMediaCrossRef）。
 * mediaId = download_history.id（同 PlaybackProgress 的键论证：画质升级换路径保 id，
 * DownloadHistoryDao.updateMediaFile 只改路径不改 id）。
 */
@Entity(
    tableName = "collection_media_cross_ref",
    primaryKeys = ["collectionId", "mediaId"],
    foreignKeys = [
        ForeignKey(
            entity = MediaCollectionEntity::class,
            parentColumns = ["id"],
            childColumns = ["collectionId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = DownloadHistoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["mediaId"],
            onDelete = ForeignKey.CASCADE
        ),
    ],
    indices = [
        // 反向索引：按媒体查所属合集（Room 对复合 PK 第二列不自动建索引）
        Index(value = ["mediaId"])
    ]
)
data class CollectionMediaCrossRef(
    val collectionId: Long,
    val mediaId: String,
    val addedAt: Long
)

/**
 * 标签（7.2 Tag）。
 */
@Entity(
    tableName = "tags",
    indices = [Index(value = ["name"], unique = true)]
)
data class TagEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val name: String
)

/**
 * 媒体 ↔ 标签 多对多交叉表（7.2 MediaTagCrossRef）。
 */
@Entity(
    tableName = "media_tag_cross_ref",
    primaryKeys = ["tagId", "mediaId"],
    foreignKeys = [
        ForeignKey(
            entity = TagEntity::class,
            parentColumns = ["id"],
            childColumns = ["tagId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = DownloadHistoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["mediaId"],
            onDelete = ForeignKey.CASCADE
        ),
    ],
    indices = [Index(value = ["mediaId"])]
)
data class MediaTagCrossRef(
    val tagId: Long,
    val mediaId: String
)

/**
 * 播放进度（7.2 PlaybackProgress；现状仅会话内 PlayerViewModel.syncPlaybackPosition，
 * 无跨会话持久化）。PK 按媒体 id 而非 filePath：画质升级换路径保 id。
 */
@Entity(
    tableName = "playback_progress",
    foreignKeys = [
        ForeignKey(
            entity = DownloadHistoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["mediaId"],
            onDelete = ForeignKey.CASCADE
        ),
    ],
    indices = [Index(value = ["updatedAt"])]
)
data class PlaybackProgressEntity(
    /** = download_history.id。 */
    @PrimaryKey
    val mediaId: String,
    @ColumnInfo(name = "positionMs")
    val positionMs: Long,
    @ColumnInfo(name = "durationMs")
    val durationMs: Long,
    val updatedAt: Long
)

/**
 * 媒体文件回收站（7.4；设计文档 §6.2）。
 *
 * 注意：**无 FK**——download_history 行删除后回收站行仍需独立存活；
 * 文件本体移动到 <下载目录>/.trash/（同卷 rename 原子），30 天过期真删。
 */
@Entity(
    tableName = "deleted_media",
    indices = [Index(value = ["deletedAt"])]
)
data class DeletedMediaEntity(
    /** = 原 download_history.id。 */
    @PrimaryKey
    val id: String,
    val filePath: String,
    val fileName: String,
    val fileSize: Long,
    /** 删除时间（epoch ms，30 天保留期基准）。 */
    val deletedAt: Long,
    /** 删除时的内容哈希（重定位/恢复校验；v18 download_history.sha256 透传，可空）。 */
    val sha256: String?
)
