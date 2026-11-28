package com.ed.edqiu.data.repository

import android.content.Context
import com.ed.edqiu.data.database.AppDatabase
import com.ed.edqiu.data.database.DownloadHistoryEntity
import com.ed.edqiu.data.model.DownloadTask
import kotlinx.coroutines.flow.Flow
import java.io.File

class HistoryRepository(context: Context) {

    private val dao = AppDatabase.getInstance(context).downloadHistoryDao()

    val allHistory: Flow<List<DownloadHistoryEntity>> = dao.getAllHistory()
    val historyCount: Flow<Int> = dao.getCount()

        suspend fun delete(entity: DownloadHistoryEntity) = dao.delete(entity)

    suspend fun deleteById(id: String) = dao.deleteById(id)

    suspend fun getByUrl(url: String) = dao.getByUrl(url)

    suspend fun getSingleByUrl(url: String) = dao.getSingleByUrl(url)

    suspend fun getRecentUploaders(limit: Int = 10) = dao.getRecentUploaders(limit)

    suspend fun getByUrlAndMediaIndex(url: String, mediaIndex: Int) =
        dao.getByUrlAndMediaIndex(url, mediaIndex)

    suspend fun getByTweetId(tweetId: String) = dao.getByTweetId(tweetId, tweetId)

    // 2026-10-02 批次B：存量媒体宽高回填（MediaDimensionsBackfillWorker 用）。
    /** 宽高缺失记录清单（mediaWidth IS NULL）。 */
    suspend fun historyNeedingDimensions(): List<DownloadHistoryEntity> =
        dao.historyNeedingDimensions()

    /** 回填单条记录的媒体显示宽高。 */
    suspend fun updateMediaDimensions(id: String, width: Int, height: Int) =
        dao.updateMediaDimensions(id, width, height)

    // ── 阶段4 v18 收藏链路（2026-11-28）──
    /** 收藏/取消收藏（取消时清收藏时间）。 */
    suspend fun setFavorite(id: String, favorite: Boolean) =
        dao.setFavorite(id, favorite, if (favorite) System.currentTimeMillis() else null)

    /** 收藏视图（收藏智能合集；收藏时间倒序）。 */
    fun observeFavorites(): Flow<List<DownloadHistoryEntity>> = dao.observeFavorites()

    suspend fun clearAll() = dao.clearAll()
}
