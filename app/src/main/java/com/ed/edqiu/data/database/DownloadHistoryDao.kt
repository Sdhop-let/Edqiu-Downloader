package com.ed.edqiu.data.database

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadHistoryDao {

    // 2026-09-15 排序准则：有发布时间的按「推文发布时间」倒序在前（同作者连续发布的
    // 帖子自然相邻，修复按下载完成时间排序导致的「同一天同作者被拆散」）；
    // 无发布时间（旧记录/yt-dlp 回退/推文不存在）垫底，按完成时间倒序。
    @Query(
        """
        SELECT * FROM download_history
        ORDER BY (publishedAt IS NULL) ASC,
                 COALESCE(publishedAt, completedAt) DESC
        """
    )
    fun getAllHistory(): Flow<List<DownloadHistoryEntity>>

    @Query("SELECT filePath FROM download_history WHERE publishedAt IS NULL")
    suspend fun getFilePathsMissingPublishedAt(): List<String>

    /** 发布时间补拉候选：无发布时间且能从 url 提取 tweetId 的记录（每轮限量，避免首轮网络风暴）。 */
    @Query(
        """
        SELECT * FROM download_history
        WHERE publishedAt IS NULL AND url LIKE '%/status/%'
        ORDER BY completedAt DESC
        LIMIT :limit
        """
    )
    suspend fun getMissingPublishedWithUrl(limit: Int): List<DownloadHistoryEntity>

    @Query(
        "UPDATE download_history SET publishedAt = :publishedAt " +
            "WHERE filePath = :filePath AND publishedAt IS NULL"
    )
    suspend fun backfillPublishedAt(filePath: String, publishedAt: Long)

    /** 无头像记录清单（2026-09-16 播放页真头像：DirectoryScanner 从 sidecar 回填）。 */
    @Query("SELECT filePath FROM download_history WHERE avatarUrl IS NULL OR authorName IS NULL")
    suspend fun getFilePathsMissingAuthorInfo(): List<String>

    /** 从 sidecar 回填作者头像与显示名（仅补空缺，不覆盖已有值）。 */
    @Query(
        "UPDATE download_history SET avatarUrl = :avatarUrl, authorName = :authorName " +
            "WHERE filePath = :filePath AND (avatarUrl IS NULL OR authorName IS NULL)"
    )
    suspend fun backfillAuthorInfo(filePath: String, avatarUrl: String?, authorName: String?)

    /** 画质升级：本地文件被更高画质版本替换（路径/大小/画质标注同步更新）。
     *  @return 实际更新的行数——0 行 = 记录已被删除/路径已变，调用方绝不能再删旧文件。 */
    @Query(
        """
        UPDATE download_history
        SET filePath = :newPath, fileSize = :fileSize, quality = :quality
        WHERE filePath = :oldPath
        """
    )
    suspend fun updateMediaFile(oldPath: String, newPath: String, fileSize: Long, quality: String): Int

    /** 画质升级候选（视频+图片，url 可提取 tweetId 的记录）。 */
    @Query(
        """
        SELECT * FROM download_history
        WHERE url LIKE '%/status/%'
        ORDER BY completedAt DESC
        LIMIT :limit
        """
    )
    suspend fun getQualityUpgradeCandidates(limit: Int): List<DownloadHistoryEntity>

    @Query("SELECT * FROM download_history WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): DownloadHistoryEntity?

    @Query("SELECT * FROM download_history WHERE url = :url LIMIT 1")
    suspend fun getByUrl(url: String): DownloadHistoryEntity?

    @Query("SELECT * FROM download_history WHERE url = :url AND mediaIndex = :mediaIndex LIMIT 1")
    suspend fun getByUrlAndMediaIndex(url: String, mediaIndex: Int): DownloadHistoryEntity?

    @Query("SELECT * FROM download_history WHERE url = :url AND mediaIndex IS NULL LIMIT 1")
    suspend fun getSingleByUrl(url: String): DownloadHistoryEntity?
    @Query("SELECT DISTINCT uploader FROM download_history WHERE uploader IS NOT NULL AND uploader != '' ORDER BY completedAt DESC LIMIT :limit")
    suspend fun getRecentUploaders(limit: Int): List<String>
    // 2026-10 整改：① id LIKE 的 \_ 必须带 ESCAPE '\' 才表示字面下划线（旧写法无 ESCAPE，
    // \_ 被当作"反斜杠+单字符通配"，该分支永不命中）；② url 匹配改为按 /status/{id} 段匹配，
    // 覆盖 .../photo/1、.../video/1 等带后缀的多媒体 URL（旧写法要求 URL 以 tweetId 结尾）；
    // ③ 补 ORDER BY 使 LIMIT 1 结果确定。
    @Query(
        "SELECT * FROM download_history WHERE id LIKE :tweetIdPrefix || '\\_%' ESCAPE '\\' " +
            "OR url LIKE '%/status/' || :tweetId || '%' ORDER BY completedAt DESC LIMIT 1"
    )
    suspend fun getByTweetId(tweetId: String, tweetIdPrefix: String): DownloadHistoryEntity?

    @Query("SELECT filePath FROM download_history")
    suspend fun getAllFilePaths(): List<String>

    /** 全量视频行（一次性快照，2026-10-24 同媒体重下合并用）。 */
    @Query("SELECT * FROM download_history WHERE mediaType = 'VIDEO'")
    suspend fun getAllVideosOnce(): List<DownloadHistoryEntity>

    /** 全量行（一次性快照，2026-10-24 幽灵行清理=文件外部删除后的 DB 残留）。 */
    @Query("SELECT * FROM download_history")
    suspend fun getAllOnce(): List<DownloadHistoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: DownloadHistoryEntity)

    /**
     * 存量重复清理（2026-10-22）：旧版 id 含 quality 的升级竞态 + **路径大小写漂移**
     * （历史扫描入库 com.ed.edqiu 小写、当前 com.ed.Edqiu 大写——Android 大小写不敏感
     * 同一物理目录，但字符串比较/SQL 分组大小写敏感）造成同文件多行（DB 实证 394+391）。
     * 按 lower(filePath) 分组保留最新 rowid，幂等可重复执行（每次扫描入口调用）。
     */
    @Query(
        "DELETE FROM download_history WHERE rowid NOT IN " +
            "(SELECT MAX(rowid) FROM download_history GROUP BY lower(filePath))"
    )
    suspend fun dedupeByFilePath()

    @Delete
    suspend fun delete(entity: DownloadHistoryEntity)

    @Query("DELETE FROM download_history WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM download_history")
    suspend fun clearAll()

    @Query("SELECT COUNT(*) FROM download_history")
    fun getCount(): Flow<Int>

    /** 已下载文件总占用字节（2026-10 我的页统计卡；COALESCE 兜底空表返回 0）。 */
    @Query("SELECT COALESCE(SUM(fileSize), 0) FROM download_history")
    fun observeTotalSize(): Flow<Long>

    /** pHash 补算候选（2026-09-15 批次3 重复检测）：phash 未计算的记录，最新优先。 */
    @Query("SELECT * FROM download_history WHERE phash IS NULL ORDER BY completedAt DESC LIMIT :limit")
    suspend fun getMissingPhash(limit: Int): List<DownloadHistoryEntity>

    @Query("UPDATE download_history SET phash = :phash WHERE filePath = :filePath")
    suspend fun setPhash(filePath: String, phash: Long)

    // 2026-10-02 批次B：媒体宽高回填（播放器比例动画前提）。
    /** 宽高缺失（mediaWidth IS NULL）的记录，供 MediaDimensionsBackfillWorker 逐条本地探测回填。 */
    @Query("SELECT * FROM download_history WHERE mediaWidth IS NULL")
    suspend fun historyNeedingDimensions(): List<DownloadHistoryEntity>

    /** 回填宽高（显示尺寸，视频已旋转校正；仅 id 精确命中，幂等由「null 才查」保证）。 */
    @Query("UPDATE download_history SET mediaWidth = :w, mediaHeight = :h WHERE id = :id")
    suspend fun updateMediaDimensions(id: String, w: Int, h: Int)

    // ── 阶段4 v18（2026-11-28）：收藏 + keyset 分页（设计文档 §3.2/§3.4）──
    /** 收藏/取消收藏（favoritedAt=收藏时刻，取消时置 null）。 */
    @Query(
        "UPDATE download_history SET isFavorite = :favorite, favoritedAt = :favoritedAt WHERE id = :id"
    )
    suspend fun setFavorite(id: String, favorite: Boolean, favoritedAt: Long?)

    /** 收藏视图（收藏智能合集数据源；收藏时间倒序，null 收藏时间垫底）。 */
    @Query(
        """
        SELECT * FROM download_history
        WHERE isFavorite = 1
        ORDER BY (favoritedAt IS NULL) ASC, favoritedAt DESC
        """
    )
    fun observeFavorites(): Flow<List<DownloadHistoryEntity>>

    /**
     * keyset 分页（§3.4，不引入 Paging3）：游标 = (COALESCE(publishedAt, completedAt), id)，
     * 与现有排序准则一致。beforeTime=0 表示取首页。SQL 定义见 SmartCollectionQueries.MEDIA_PAGE。
     */
    @Query(com.ed.edqiu.data.database.media.SmartCollectionQueries.MEDIA_PAGE)
    suspend fun getMediaPage(beforeTime: Long, beforeId: String, limit: Int): List<DownloadHistoryEntity>

    // ── 阶段4 S4（2026-11-28）：过滤/排序 SQL 下推（设计文档 §7 S4）──
    // 媒体库筛选（收藏 chip 等）与排序从客户端内存过滤迁入 SQL；WHERE 参数 0/空串=该维度不限。
    // 六个排序维度共用 MEDIA_FILTER_WHERE，仅 ORDER BY 不同（Room 不能参数化 ORDER BY）。

    @Query(
        "SELECT h.* FROM download_history h " +
            com.ed.edqiu.data.database.media.SmartCollectionQueries.MEDIA_FILTER_WHERE + " " +
            com.ed.edqiu.data.database.media.SmartCollectionQueries.ORDER_PUBLISH
    )
    fun observeMediaFilteredPublish(
        typeAll: Int, mediaType: String?, favoritesOnly: Int, unorganizedOnly: Int,
        author: String, minBytes: Long, minDurationMs: Long, minPixels: Long,
        fromTime: Long, toTime: Long, search: String
    ): Flow<List<DownloadHistoryEntity>>

    @Query(
        "SELECT h.* FROM download_history h " +
            com.ed.edqiu.data.database.media.SmartCollectionQueries.MEDIA_FILTER_WHERE + " " +
            com.ed.edqiu.data.database.media.SmartCollectionQueries.ORDER_DOWNLOAD
    )
    fun observeMediaFilteredDownload(
        typeAll: Int, mediaType: String?, favoritesOnly: Int, unorganizedOnly: Int,
        author: String, minBytes: Long, minDurationMs: Long, minPixels: Long,
        fromTime: Long, toTime: Long, search: String
    ): Flow<List<DownloadHistoryEntity>>

    @Query(
        "SELECT h.* FROM download_history h " +
            com.ed.edqiu.data.database.media.SmartCollectionQueries.MEDIA_FILTER_WHERE + " " +
            com.ed.edqiu.data.database.media.SmartCollectionQueries.ORDER_SIZE
    )
    fun observeMediaFilteredSize(
        typeAll: Int, mediaType: String?, favoritesOnly: Int, unorganizedOnly: Int,
        author: String, minBytes: Long, minDurationMs: Long, minPixels: Long,
        fromTime: Long, toTime: Long, search: String
    ): Flow<List<DownloadHistoryEntity>>

    @Query(
        "SELECT h.* FROM download_history h " +
            com.ed.edqiu.data.database.media.SmartCollectionQueries.MEDIA_FILTER_WHERE + " " +
            com.ed.edqiu.data.database.media.SmartCollectionQueries.ORDER_DURATION
    )
    fun observeMediaFilteredDuration(
        typeAll: Int, mediaType: String?, favoritesOnly: Int, unorganizedOnly: Int,
        author: String, minBytes: Long, minDurationMs: Long, minPixels: Long,
        fromTime: Long, toTime: Long, search: String
    ): Flow<List<DownloadHistoryEntity>>

    @Query(
        "SELECT h.* FROM download_history h " +
            com.ed.edqiu.data.database.media.SmartCollectionQueries.MEDIA_FILTER_WHERE + " " +
            com.ed.edqiu.data.database.media.SmartCollectionQueries.ORDER_RESOLUTION
    )
    fun observeMediaFilteredResolution(
        typeAll: Int, mediaType: String?, favoritesOnly: Int, unorganizedOnly: Int,
        author: String, minBytes: Long, minDurationMs: Long, minPixels: Long,
        fromTime: Long, toTime: Long, search: String
    ): Flow<List<DownloadHistoryEntity>>

    @Query(
        "SELECT h.* FROM download_history h " +
            com.ed.edqiu.data.database.media.SmartCollectionQueries.MEDIA_FILTER_WHERE + " " +
            com.ed.edqiu.data.database.media.SmartCollectionQueries.ORDER_FAVORITE
    )
    fun observeMediaFilteredFavorite(
        typeAll: Int, mediaType: String?, favoritesOnly: Int, unorganizedOnly: Int,
        author: String, minBytes: Long, minDurationMs: Long, minPixels: Long,
        fromTime: Long, toTime: Long, search: String
    ): Flow<List<DownloadHistoryEntity>>

    /** 智能合集「最近下载」（completedAt 倒序限量）。 */
    @Query(
        "SELECT * FROM download_history ORDER BY completedAt DESC LIMIT :limit"
    )
    fun observeRecentDownloads(limit: Int): Flow<List<DownloadHistoryEntity>>

    /** 智能合集「重复媒体」候选（pHash 分组/分层聚合在 Repository 内存做，S6 接入）。 */
    @Query(com.ed.edqiu.data.database.media.SmartCollectionQueries.PHASH_CANDIDATES)
    fun observePhashCandidates(): Flow<List<DownloadHistoryEntity>>

    // ── 阶段4 S6（2026-11-28）：SHA-256 后台计算（查重第一层底料）──
    /** SHA-256 补算候选（sha256 未计算且路径非空，最新优先；Worker 每轮限量）。 */
    @Query(
        """
        SELECT * FROM download_history
        WHERE sha256 IS NULL AND filePath != ''
        ORDER BY completedAt DESC
        LIMIT :limit
        """
    )
    suspend fun getMissingSha256(limit: Int): List<DownloadHistoryEntity>

    /** 写回内容哈希（按 id 精确命中；行已被删除时 0 行更新，调用方忽略）。 */
    @Query("UPDATE download_history SET sha256 = :sha256 WHERE id = :id")
    suspend fun setSha256(id: String, sha256: String)

    // ── 阶段4 S7（2026-11-28）：文件缺失标记制（接管 cleanGhostRows 删行语义）──
    /** 缺失标记置位/清除（按 id 精确命中；扫描核验与重定位共用）。 */
    @Query("UPDATE download_history SET fileMissing = :missing WHERE id = :id")
    suspend fun setFileMissing(id: String, missing: Boolean)

    /** 缺失条目清单（「文件缺失」管理面板数据源）。 */
    @Query("SELECT * FROM download_history WHERE fileMissing = 1 ORDER BY completedAt DESC")
    fun observeMissingMedia(): Flow<List<DownloadHistoryEntity>>
}

