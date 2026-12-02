package com.ed.edqiu.data.database.media

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * 阶段 4（2026-11-28 S1 已接线）：合集/标签/播放进度/回收站 DAO。
 * 已在 AppDatabase 中声明 abstract fun，Room 生成实现。
 * 智能合集（8 类）不落表，纯查询定义见本文件 §智能合集。
 */
@Dao
interface MediaCollectionDao {

    @Query("SELECT * FROM media_collections ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<MediaCollectionEntity>>

    @Query("SELECT * FROM media_collections WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): MediaCollectionEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(collection: MediaCollectionEntity): Long

    // ── 阶段4 S3（2026-11-28）：合集管理补齐 ──
    @Query("UPDATE media_collections SET name = :name, updatedAt = :now WHERE id = :id")
    suspend fun rename(id: Long, name: String, now: Long)

    @Query("UPDATE media_collections SET updatedAt = :now WHERE id = :id")
    suspend fun touch(id: Long, now: Long)

    /** 成员计数（合集列表角标）。 */
    @Query(
        "SELECT collectionId AS collectionId, COUNT(*) AS count " +
            "FROM collection_media_cross_ref GROUP BY collectionId"
    )
    fun observeMemberCounts(): Flow<List<RefCount>>

    /** 单媒体的所属合集（卡片菜单「移出合集」状态）。 */
    @Query(
        """
        SELECT c.* FROM media_collections c
        JOIN collection_media_cross_ref r ON r.collectionId = c.id
        WHERE r.mediaId = :mediaId
        ORDER BY c.name ASC
        """
    )
    fun observeCollectionsForMedia(mediaId: String): Flow<List<MediaCollectionEntity>>

    /** 合集封面缺省候选：最新加入成员的缩略图（用户显式设置的封面走 Repository 偏好层）。 */
    @Query(
        """
        SELECT h.thumbnail FROM download_history h
        JOIN collection_media_cross_ref r ON r.mediaId = h.id
        WHERE r.collectionId = :collectionId AND h.thumbnail != ''
        ORDER BY r.addedAt DESC
        LIMIT 1
        """
    )
    suspend fun latestMemberThumbnail(collectionId: Long): String?

    /** 合集成员（媒体按收藏/时间倒序对齐媒体库排序准则）。 */
    @Query(
        """
        SELECT h.* FROM download_history h
        JOIN collection_media_cross_ref r ON r.mediaId = h.id
        WHERE r.collectionId = :collectionId
        ORDER BY (h.publishedAt IS NULL) ASC, COALESCE(h.publishedAt, h.completedAt) DESC
        """
    )
    fun observeCollectionMedia(collectionId: Long): Flow<List<com.ed.edqiu.data.database.DownloadHistoryEntity>>

    @Query(
        "INSERT OR IGNORE INTO collection_media_cross_ref (collectionId, mediaId, addedAt) " +
            "VALUES (:collectionId, :mediaId, :addedAt)"
    )
    suspend fun addMedia(collectionId: Long, mediaId: String, addedAt: Long)

    @Query(
        "DELETE FROM collection_media_cross_ref WHERE collectionId = :collectionId AND mediaId = :mediaId"
    )
    suspend fun removeMedia(collectionId: Long, mediaId: String)

    @Query("DELETE FROM media_collections WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface MediaTagDao {

    @Query("SELECT * FROM tags ORDER BY name ASC")
    fun observeAll(): Flow<List<TagEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(tag: TagEntity): Long

    // ── 阶段4 S3（2026-11-28）：标签管理补齐 ──
    @Query("DELETE FROM tags WHERE id = :id")
    suspend fun deleteById(id: Long)

    /** 标签使用计数（标签列表角标）。 */
    @Query(
        "SELECT tagId AS collectionId, COUNT(*) AS count " +
            "FROM media_tag_cross_ref GROUP BY tagId"
    )
    fun observeUsageCounts(): Flow<List<RefCount>>

    /** 标签成员媒体（点标签看成员）。 */
    @Query(
        """
        SELECT h.* FROM download_history h
        JOIN media_tag_cross_ref r ON r.mediaId = h.id
        WHERE r.tagId = :tagId
        ORDER BY (h.publishedAt IS NULL) ASC, COALESCE(h.publishedAt, h.completedAt) DESC
        """
    )
    fun observeMediaForTag(tagId: Long): Flow<List<com.ed.edqiu.data.database.DownloadHistoryEntity>>

    /** 单媒体当前标签 id 集（打标面板勾选态）。 */
    @Query("SELECT tagId FROM media_tag_cross_ref WHERE mediaId = :mediaId")
    suspend fun getTagIdsForMedia(mediaId: String): List<Long>

    @Query(
        "INSERT OR IGNORE INTO media_tag_cross_ref (tagId, mediaId) VALUES (:tagId, :mediaId)"
    )
    suspend fun tagMedia(tagId: Long, mediaId: String)

    @Query("DELETE FROM media_tag_cross_ref WHERE tagId = :tagId AND mediaId = :mediaId")
    suspend fun untagMedia(tagId: Long, mediaId: String)

    /** 单个媒体的标签集（媒体详情页）。 */
    @Query(
        """
        SELECT t.* FROM tags t
        JOIN media_tag_cross_ref r ON r.tagId = t.id
        WHERE r.mediaId = :mediaId
        """
    )
    fun observeTagsForMedia(mediaId: String): Flow<List<TagEntity>>
}

@Dao
interface PlaybackProgressDao {

    @Query("SELECT * FROM playback_progress WHERE mediaId = :mediaId LIMIT 1")
    suspend fun get(mediaId: String): PlaybackProgressEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(progress: PlaybackProgressEntity)

    /** 清理：媒体行被 CASCADE 删除时进度行自动消失，无需手动清理接口。 */
}

@Dao
interface DeletedMediaDao {

    @Query("SELECT * FROM deleted_media ORDER BY deletedAt DESC")
    fun observeAll(): Flow<List<DeletedMediaEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: DeletedMediaEntity)

    @Query("SELECT * FROM deleted_media WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): DeletedMediaEntity?

    @Query("DELETE FROM deleted_media WHERE id = :id")
    suspend fun deleteById(id: String)

    /** 30 天保留期过期清理（EdqiuApplication 启动清理模式扩展点，设计文档 §6.2）。 */
    @Query("DELETE FROM deleted_media WHERE deletedAt < :threshold")
    suspend fun purgeOlderThan(threshold: Long): Int

    /** 阶段4 S5：过期条目清单（Worker 逐条真删文件后清行）。 */
    @Query("SELECT * FROM deleted_media WHERE deletedAt < :threshold")
    suspend fun getExpired(threshold: Long): List<DeletedMediaEntity>
}

/** 智能合集查询定义（8 类，不落表；MediaLibraryHistoryDao 实接线时迁入）。 */
object SmartCollectionQueries {
    // 全部加列前缀 h.（download_history 别名），便于 JOIN 交叉表时复用。
    // 详见 docs/archive/PHASE4_MEDIA_LIB_DESIGN.md §3.6。

    /** 收藏视图。 */
    const val FAVORITES =
        "SELECT h.* FROM download_history h WHERE h.isFavorite = 1 ORDER BY h.favoritedAt DESC"

    /** 未整理 = 无合集且无标签。 */
    const val UNORGANIZED =
        """
        SELECT h.* FROM download_history h
        WHERE NOT EXISTS (SELECT 1 FROM collection_media_cross_ref r WHERE r.mediaId = h.id)
          AND NOT EXISTS (SELECT 1 FROM media_tag_cross_ref t WHERE t.mediaId = h.id)
        ORDER BY (h.publishedAt IS NULL) ASC, COALESCE(h.publishedAt, h.completedAt) DESC
        """

    /** 指定作者（uploader handle 或显示名）。 */
    const val BY_AUTHOR =
        """
        SELECT h.* FROM download_history h
        WHERE h.uploader = :author OR h.authorName = :author
        ORDER BY (h.publishedAt IS NULL) ASC, COALESCE(h.publishedAt, h.completedAt) DESC
        """

    /** 时间范围（epoch ms，闭区间，null=不限）。 */
    const val IN_TIME_RANGE =
        """
        SELECT h.* FROM download_history h
        WHERE (:from = 0 OR COALESCE(h.publishedAt, h.completedAt) >= :from)
          AND (:to = 0 OR COALESCE(h.publishedAt, h.completedAt) <= :to)
        ORDER BY (h.publishedAt IS NULL) ASC, COALESCE(h.publishedAt, h.completedAt) DESC
        """

    /** 高分辨率：显示像素总数 ≥ 阈值。 */
    const val HIGH_RESOLUTION =
        "SELECT h.* FROM download_history h " +
            "WHERE h.mediaWidth IS NOT NULL AND h.mediaHeight IS NOT NULL " +
            "AND h.mediaWidth * h.mediaHeight >= :minPixels"

    /** 大文件：字节数 ≥ 阈值。 */
    const val LARGE_FILES =
        "SELECT h.* FROM download_history h WHERE h.fileSize >= :minBytes"

    /** 最近下载（n 条）。 */
    const val RECENT_DOWNLOADS =
        "SELECT h.* FROM download_history h ORDER BY h.completedAt DESC LIMIT :limit"

    /** 重复媒体候选（S6 分层聚合在 MediaLibRepository 内存做：SHA-256 完全相同 + pHash 视觉相似）。 */
    const val PHASH_CANDIDATES =
        "SELECT h.* FROM download_history h WHERE h.phash IS NOT NULL AND h.phash != 0"

    /**
     * keyset 分页（7.2 DAO 分页；keyset 游标 = (COALESCE(publishedAt, completedAt), id)）。
     * SQLite 行值比较（3.15+ 支持，minSdk 33 的 sqlite 版本远高于此）。
     */
    const val MEDIA_PAGE =
        """
        SELECT h.* FROM download_history h
        WHERE (:beforeTime = 0 OR (COALESCE(h.publishedAt, h.completedAt), h.id) < (:beforeTime, :beforeId))
        ORDER BY (h.publishedAt IS NULL) ASC, COALESCE(h.publishedAt, h.completedAt) DESC, h.id ASC
        LIMIT :limit
        """

    // ── 阶段4 S4（2026-11-28）：排序/过滤 SQL 下推 ──
    // 统一过滤 WHERE（h. = download_history 别名；数值 0 / 空串 = 该维度不限）。
    // 覆盖：类型 / 收藏 / 未整理 / 指定作者 / 时间范围 / 大文件 / 时长 / 分辨率 / 文本搜索。
    // 与 SmartCollectionQueries 既有定义的语义一致（收藏/未整理/作者/时间范围/大文件/高分辨率）。
    const val MEDIA_FILTER_WHERE =
        """
        WHERE (:typeAll = 1 OR h.mediaType = :mediaType)
          AND (:favoritesOnly = 0 OR h.isFavorite = 1)
          AND (:unorganizedOnly = 0 OR (
                NOT EXISTS (SELECT 1 FROM collection_media_cross_ref r WHERE r.mediaId = h.id)
                AND NOT EXISTS (SELECT 1 FROM media_tag_cross_ref t WHERE t.mediaId = h.id)))
          AND (:author = '' OR h.uploader = :author OR h.authorName = :author)
          AND (:minBytes = 0 OR h.fileSize >= :minBytes)
          AND (:minDurationMs = 0 OR h.duration >= :minDurationMs)
          AND (:minPixels = 0 OR (h.mediaWidth IS NOT NULL AND h.mediaHeight IS NOT NULL
                AND h.mediaWidth * h.mediaHeight >= :minPixels))
          AND (:fromTime = 0 OR COALESCE(h.publishedAt, h.completedAt) >= :fromTime)
          AND (:toTime = 0 OR COALESCE(h.publishedAt, h.completedAt) <= :toTime)
          AND (:search = '' OR h.title LIKE '%' || :search || '%'
                OR h.uploader LIKE '%' || :search || '%'
                OR h.filePath LIKE '%' || :search || '%')
        """

    // 排序维度（Room 无法参数化 ORDER BY，每维度一条常量；与既有排序准则兼容）。
    const val ORDER_PUBLISH =
        "ORDER BY (h.publishedAt IS NULL) ASC, COALESCE(h.publishedAt, h.completedAt) DESC, h.id ASC"
    const val ORDER_DOWNLOAD = "ORDER BY h.completedAt DESC, h.id ASC"
    const val ORDER_SIZE = "ORDER BY h.fileSize DESC, h.id ASC"
    const val ORDER_DURATION = "ORDER BY h.duration DESC, h.id ASC"
    const val ORDER_RESOLUTION =
        "ORDER BY COALESCE(h.mediaWidth, 0) * COALESCE(h.mediaHeight, 0) DESC, h.id ASC"
    const val ORDER_FAVORITE =
        "ORDER BY h.isFavorite DESC, (h.favoritedAt IS NULL) ASC, h.favoritedAt DESC, h.id ASC"
}

/** 交叉表计数 POJO（合集成员数 / 标签使用数共用；Room 按列名映射）。 */
data class RefCount(val collectionId: Long, val count: Int)
