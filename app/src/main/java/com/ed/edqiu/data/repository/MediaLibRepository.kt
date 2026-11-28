package com.ed.edqiu.data.repository

import android.content.Context
import com.ed.edqiu.data.database.AppDatabase
import com.ed.edqiu.data.database.DownloadHistoryEntity
import com.ed.edqiu.data.database.media.DeletedMediaEntity
import com.ed.edqiu.data.database.media.MediaCollectionEntity
import com.ed.edqiu.data.database.media.RefCount
import com.ed.edqiu.data.database.media.TagEntity
import com.ed.edqiu.data.preferences.DownloadPathPreferences
import com.ed.edqiu.data.preferences.HiddenHistoryPreferences
import com.ed.edqiu.log.EdqiuLog
import java.io.File
import kotlinx.coroutines.flow.Flow

/** 智能合集（阶段4 S4，设计文档 §3.6）：纯查询定义，不落表。 */
enum class SmartCollection(val label: String) {
    RECENT("最近下载"),
    FAVORITES("收藏"),
    UNORGANIZED("未整理"),
    BY_AUTHOR("指定作者"),
    TIME_RANGE("时间范围"),
    HIGH_RESOLUTION("高分辨率"),
    LARGE_FILES("大文件"),
    DUPLICATES("重复媒体")
}

/**
 * 媒体库排序维度（阶段4 S4 排序下推）：全部按现有真实数据列排序，无虚构列。
 * 分辨率 = mediaWidth*mediaHeight（null 记 0 垫底，存量由回填 Worker 补齐）。
 */
enum class MediaSort(val label: String) {
    DOWNLOAD_DATE("按下载时间"),
    PUBLISH_DATE("按发布时间"),
    SIZE("按大小"),
    DURATION("按时长"),
    RESOLUTION("按分辨率"),
    FAVORITE("按收藏")
}

/** 高分辨率智能合集阈值：≥ 1080p 像素总数。 */
const val SMART_HIGH_RESOLUTION_PIXELS = 1920L * 1080L

/** 大文件智能合集阈值：≥ 50 MB。 */
const val SMART_LARGE_FILE_BYTES = 50L * 1024 * 1024

/**
 * 媒体库查询（S4 下推）：筛选+排序+搜索全部由 SQL 承担（[MediaLibRepository.observeMedia]）。
 * collectionId/tagId/smart 非空时优先于常规筛选（互斥的浏览视图）。
 */
data class MediaLibQuery(
    val mediaType: com.ed.edqiu.data.model.MediaType? = null,
    val favoritesOnly: Boolean = false,
    val smart: SmartCollection? = null,
    val author: String = "",
    val fromTime: Long = 0,
    val toTime: Long = 0,
    val minBytes: Long = 0,
    val minDurationMs: Long = 0,
    val minPixels: Long = 0,
    val unorganizedOnly: Boolean = false,
    val collectionId: Long? = null,
    val tagId: Long? = null,
    val search: String = "",
    val sort: MediaSort = MediaSort.DOWNLOAD_DATE
)

/**
 * 回收站目录与文件操作（阶段4 S5，设计文档 §6.2）。
 *
 * 红线（设计文档 §5.4 / R-7）：本层只提供「用户显式确认后」的删除动作——
 * 文件只进 .trash/（30 天可恢复），真删仅发生在回收站过期清理或用户在回收站内
 * 二次确认。绝不提供任何「自动删除疑似重复」类接口（mergeRedownloadedVideos
 * 的自动删模式不可复制）。
 */
object MediaTrashStore {

    const val TRASH_DIR_NAME = ".trash"
    private const val TRASH_META_SUFFIX = ".trash.json"
    private const val TAG = "MediaTrash"

    fun trashDir(context: Context): File {
        val root = DownloadPathPreferences(context).resolveDownloadDir(context)
        return File(root, TRASH_DIR_NAME).apply { if (!exists()) mkdirs() }
    }

    /** 文件（或目录项）是否位于回收站目录内（DirectoryScanner 扫描根过滤，设计 R-8）。 */
    fun isInsideTrash(file: File): Boolean =
        file.path.split('/', '\\').contains(TRASH_DIR_NAME)

    /** 回收站内文件名冲突规避：追加 " (n)" 序号（保留扩展名）。 */
    fun uniqueTrashTarget(dir: File, originalName: String): File {
        var target = File(dir, originalName)
        if (!target.exists()) return target
        val base = originalName.substringBeforeLast('.')
        val ext = originalName.substringAfterLast('.', "")
        var n = 1
        while (target.exists()) {
            val name = if (ext.isBlank()) "$base ($n)" else "$base ($n).$ext"
            target = File(dir, name)
            n++
        }
        return target
    }

    /**
     * 删除流第一步：文件移入回收站（同卷 rename 原子；跨卷回退流式拷贝）。
     * @return 回收站内的实际文件（重名时已加序号）；失败返回 null（调用方跳过该条）。
     */
    fun moveIntoTrash(context: Context, source: File): File? {
        if (!source.exists()) return null
        val dir = trashDir(context)
        val target = uniqueTrashTarget(dir, source.name)
        return runCatching {
            if (!source.renameTo(target)) {
                source.inputStream().use { input -> target.outputStream().use { input.copyTo(it) } }
                if (!source.delete()) {
                    target.delete()
                    return null
                }
            }
            target
        }.onFailure { EdqiuLog.w(TAG, "moveIntoTrash failed: ${source.name}", it) }.getOrNull()
    }

    /** sidecar（.meta.json）随媒体文件一同进出回收站（扫描重建依赖它）。 */
    fun moveSidecar(sourceMediaPath: String, trashFile: File, intoTrash: Boolean) {
        val sidecar = File("$sourceMediaPath.meta.json")
        if (!sidecar.exists()) return
        val target = if (intoTrash) File(trashFile.absolutePath + ".meta.json")
        else File(trashFile.absolutePath.removeSuffix(".meta.json"))
        runCatching {
            if (intoTrash) sidecar.renameTo(target) else sidecar.renameTo(target)
        }
    }

    /** 删除时快照完整 download_history 行（恢复时原样回插，收藏/合集外的字段零丢失）。 */
    fun writeSnapshot(context: Context, trashFile: File, entity: DownloadHistoryEntity) {
        runCatching {
            val json = org.json.JSONObject().apply {
                put("id", entity.id)
                put("url", entity.url)
                put("title", entity.title)
                put("thumbnail", entity.thumbnail)
                put("uploader", entity.uploader)
                put("quality", entity.quality)
                if (entity.mediaIndex != null) put("mediaIndex", entity.mediaIndex)
                put("mediaType", entity.mediaType.name)
                put("filePath", entity.filePath)
                put("fileSize", entity.fileSize)
                put("duration", entity.duration)
                put("createdAt", entity.createdAt)
                put("completedAt", entity.completedAt)
                if (entity.publishedAt != null) put("publishedAt", entity.publishedAt)
                if (entity.phash != null) put("phash", entity.phash)
                if (entity.avatarUrl != null) put("avatarUrl", entity.avatarUrl)
                if (entity.authorName != null) put("authorName", entity.authorName)
                if (entity.mediaWidth != null) put("mediaWidth", entity.mediaWidth)
                if (entity.mediaHeight != null) put("mediaHeight", entity.mediaHeight)
                put("isFavorite", entity.isFavorite)
                if (entity.favoritedAt != null) put("favoritedAt", entity.favoritedAt)
                if (entity.sha256 != null) put("sha256", entity.sha256)
                if (entity.videoCodec != null) put("videoCodec", entity.videoCodec)
                if (entity.videoBitrate != null) put("videoBitrate", entity.videoBitrate)
                if (entity.videoFrameRate != null) put("videoFrameRate", entity.videoFrameRate)
                put("fileMissing", entity.fileMissing)
            }
            File(trashFile.absolutePath + TRASH_META_SUFFIX).writeText(json.toString())
        }.onFailure { EdqiuLog.w(TAG, "writeSnapshot failed: ${trashFile.name}", it) }
    }

    /** 恢复时读回快照；无快照（快照写失败/旧条目）返回 null，走扫描重建兜底。 */
    fun readSnapshot(trashFile: File): DownloadHistoryEntity? {
        val snapshot = File(trashFile.absolutePath + TRASH_META_SUFFIX)
        if (!snapshot.exists()) return null
        return runCatching {
            val json = org.json.JSONObject(snapshot.readText())
            DownloadHistoryEntity(
                id = json.getString("id"),
                url = json.optString("url", ""),
                title = json.optString("title", ""),
                thumbnail = json.optString("thumbnail", ""),
                uploader = json.optString("uploader", ""),
                quality = json.optString("quality", ""),
                mediaIndex = if (json.has("mediaIndex") && !json.isNull("mediaIndex")) {
                    json.optInt("mediaIndex")
                } else null,
                mediaType = runCatching {
                    com.ed.edqiu.data.model.MediaType.valueOf(json.optString("mediaType", "VIDEO"))
                }.getOrDefault(com.ed.edqiu.data.model.MediaType.VIDEO),
                filePath = json.getString("filePath"),
                fileSize = json.optLong("fileSize", 0L),
                duration = json.optLong("duration", 0L),
                createdAt = json.optLong("createdAt", 0L),
                completedAt = json.optLong("completedAt", 0L),
                publishedAt = if (json.has("publishedAt") && !json.isNull("publishedAt")) {
                    json.optLong("publishedAt")
                } else null,
                phash = if (json.has("phash") && !json.isNull("phash")) json.optLong("phash") else null,
                avatarUrl = json.optString("avatarUrl", "").takeIf { it.isNotBlank() },
                authorName = json.optString("authorName", "").takeIf { it.isNotBlank() },
                mediaWidth = if (json.has("mediaWidth") && !json.isNull("mediaWidth")) {
                    json.optInt("mediaWidth")
                } else null,
                mediaHeight = if (json.has("mediaHeight") && !json.isNull("mediaHeight")) {
                    json.optInt("mediaHeight")
                } else null,
                isFavorite = json.optBoolean("isFavorite", false),
                favoritedAt = if (json.has("favoritedAt") && !json.isNull("favoritedAt")) {
                    json.optLong("favoritedAt")
                } else null,
                sha256 = json.optString("sha256", "").takeIf { it.isNotBlank() },
                videoCodec = json.optString("videoCodec", "").takeIf { it.isNotBlank() },
                videoBitrate = if (json.has("videoBitrate") && !json.isNull("videoBitrate")) {
                    json.optLong("videoBitrate")
                } else null,
                videoFrameRate = if (json.has("videoFrameRate") && !json.isNull("videoFrameRate")) {
                    json.optDouble("videoFrameRate")
                } else null,
                fileMissing = json.optBoolean("fileMissing", false)
            )
        }.onFailure { EdqiuLog.w(TAG, "readSnapshot failed: ${snapshot.name}", it) }.getOrNull()
    }

    /** 彻底删除：媒体 + sidecar + 快照一起真删（仅回收站内经用户二次确认调用）。 */
    fun hardDelete(context: Context, trashFilePath: String): Boolean {
        val media = File(trashFilePath)
        var ok = true
        if (media.exists()) ok = media.delete() && ok
        File("$trashFilePath.meta.json").takeIf { it.exists() }?.let { ok = it.delete() && ok }
        File("$trashFilePath$TRASH_META_SUFFIX").takeIf { it.exists() }?.let { ok = it.delete() && ok }
        return ok
    }
}

/**
 * 媒体资源管理中心仓库（阶段4 S3/S4/S5）：合集 / 标签 / 批量操作 / 媒体回收站。
 * 智能合集为纯查询定义（SmartCollectionQueries），不落表、不在此层建模。
 */
class MediaLibRepository(context: Context) {

    private val appContext = context.applicationContext
    private val db = AppDatabase.getInstance(appContext)
    private val historyDao = db.downloadHistoryDao()
    private val collectionDao = db.mediaCollectionDao()
    private val tagDao = db.mediaTagDao()
    private val trashDao = db.deletedMediaDao()
    private val hiddenPrefs = HiddenHistoryPreferences(appContext)
    private val coverPrefs =
        appContext.getSharedPreferences("media_collection_cover", Context.MODE_PRIVATE)

    // ══ S3 合集 ══

    fun observeCollections(): Flow<List<MediaCollectionEntity>> = collectionDao.observeAll()

    fun observeMemberCounts(): Flow<List<RefCount>> = collectionDao.observeMemberCounts()

    fun observeCollectionsForMedia(mediaId: String): Flow<List<MediaCollectionEntity>> =
        collectionDao.observeCollectionsForMedia(mediaId)

    /** @return 合集 id；-1 = 重名冲突。 */
    suspend fun createCollection(name: String): Long {
        val now = System.currentTimeMillis()
        val id = collectionDao.insert(MediaCollectionEntity(name = name, createdAt = now, updatedAt = now))
        return id
    }

    suspend fun renameCollection(id: Long, name: String) =
        collectionDao.rename(id, name, System.currentTimeMillis())

    /** 删除合集：FK CASCADE 自动清 collection_media_cross_ref，媒体本体不受影响。 */
    suspend fun deleteCollection(id: Long) {
        collectionDao.deleteById(id)
        coverPrefs.edit().remove(id.toString()).apply()
    }

    suspend fun addMediaToCollection(collectionId: Long, mediaId: String) {
        collectionDao.addMedia(collectionId, mediaId, System.currentTimeMillis())
        collectionDao.touch(collectionId, System.currentTimeMillis())
    }

    suspend fun removeMediaFromCollection(collectionId: Long, mediaId: String) =
        collectionDao.removeMedia(collectionId, mediaId)

    /** 用户显式设置的封面媒体 id（null=未设置，取最新成员缩略图兜底）。 */
    fun getCoverMediaId(collectionId: Long): String? =
        coverPrefs.getString(collectionId.toString(), null)

    fun setCoverMediaId(collectionId: Long, mediaId: String) =
        coverPrefs.edit().putString(collectionId.toString(), mediaId).apply()

    suspend fun coverThumbnail(collectionId: Long): String? {
        getCoverMediaId(collectionId)?.let { mediaId ->
            historyDao.getById(mediaId)?.thumbnail?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return collectionDao.latestMemberThumbnail(collectionId)
    }

    // ══ S3 标签 ══

    fun observeTags(): Flow<List<TagEntity>> = tagDao.observeAll()

    fun observeTagCounts(): Flow<List<RefCount>> = tagDao.observeUsageCounts()

    suspend fun tagsForMedia(mediaId: String): List<Long> = tagDao.getTagIdsForMedia(mediaId)

    /** @return 标签 id；-1 = 重名冲突。 */
    suspend fun createTag(name: String): Long =
        tagDao.insert(TagEntity(name = name))

    suspend fun deleteTag(id: Long) = tagDao.deleteById(id)

    suspend fun tagMedia(tagId: Long, mediaId: String) = tagDao.tagMedia(tagId, mediaId)

    suspend fun untagMedia(tagId: Long, mediaId: String) = tagDao.untagMedia(tagId, mediaId)

    // ══ S4 批量（收藏/合集/打标，均为幂等幂小操作，循环逐条即可）══

    suspend fun setFavorites(ids: List<String>, favorite: Boolean) {
        val now = System.currentTimeMillis()
        ids.forEach { historyDao.setFavorite(it, favorite, if (favorite) now else null) }
    }

    suspend fun addToCollection(collectionId: Long, mediaIds: List<String>) {
        mediaIds.forEach { addMediaToCollection(collectionId, it) }
    }

    suspend fun tagMedia(tagId: Long, mediaIds: List<String>) {
        mediaIds.forEach { tagDao.tagMedia(tagId, it) }
    }

    // ══ S4 查询下推 ══

    /** 智能合集「指定作者」候选（uploader，按最近下载排序）。 */
    suspend fun recentAuthors(limit: Int = 20): List<String> =
        historyDao.getRecentUploaders(limit)

    /**
     * 媒体库统一查询入口（S4）：筛选+排序+搜索全部下推 SQL。
     * 浏览视图优先级：合集成员 > 标签成员 > 智能合集 > 常规筛选。
     */
    fun observeMedia(query: MediaLibQuery): Flow<List<DownloadHistoryEntity>> {
        // 浏览视图（成员按既有排序准则返回）
        query.collectionId?.let { return collectionDao.observeCollectionMedia(it) }
        query.tagId?.let { return tagDao.observeMediaForTag(it) }
        when (query.smart) {
            SmartCollection.RECENT ->
                return historyDao.observeRecentDownloads(50)
            // 重复媒体（占位）：真查重 S6 接入后生效，当前仅返回 pHash 候选，
            // 分组复用 HistoryViewModel.duplicateGroups 内存逻辑，绝不自动删除任何文件
            SmartCollection.DUPLICATES ->
                return historyDao.observePhashCandidates()
            else -> {}
        }
        val typeAll = if (query.mediaType == null) 1 else 0
        val favoritesOnly = if (query.favoritesOnly) 1 else 0
        val unorganizedOnly = if (query.unorganizedOnly) 1 else 0
        val mediaType = query.mediaType?.name
        return when (query.sort) {
            MediaSort.DOWNLOAD_DATE ->
                historyDao.observeMediaFilteredDownload(
                    typeAll, mediaType, favoritesOnly, unorganizedOnly, query.author,
                    query.minBytes, query.minDurationMs, query.minPixels,
                    query.fromTime, query.toTime, query.search
                )
            MediaSort.PUBLISH_DATE ->
                historyDao.observeMediaFilteredPublish(
                    typeAll, mediaType, favoritesOnly, unorganizedOnly, query.author,
                    query.minBytes, query.minDurationMs, query.minPixels,
                    query.fromTime, query.toTime, query.search
                )
            MediaSort.SIZE ->
                historyDao.observeMediaFilteredSize(
                    typeAll, mediaType, favoritesOnly, unorganizedOnly, query.author,
                    query.minBytes, query.minDurationMs, query.minPixels,
                    query.fromTime, query.toTime, query.search
                )
            MediaSort.DURATION ->
                historyDao.observeMediaFilteredDuration(
                    typeAll, mediaType, favoritesOnly, unorganizedOnly, query.author,
                    query.minBytes, query.minDurationMs, query.minPixels,
                    query.fromTime, query.toTime, query.search
                )
            MediaSort.RESOLUTION ->
                historyDao.observeMediaFilteredResolution(
                    typeAll, mediaType, favoritesOnly, unorganizedOnly, query.author,
                    query.minBytes, query.minDurationMs, query.minPixels,
                    query.fromTime, query.toTime, query.search
                )
            MediaSort.FAVORITE ->
                historyDao.observeMediaFilteredFavorite(
                    typeAll, mediaType, favoritesOnly, unorganizedOnly, query.author,
                    query.minBytes, query.minDurationMs, query.minPixels,
                    query.fromTime, query.toTime, query.search
                )
        }
    }

    // ══ S5 回收站 ══

    fun observeTrash(): Flow<List<DeletedMediaEntity>> = trashDao.observeAll()

    /**
     * 删除进回收站（唯一合法删除入口）：文件+sidecar 移入 .trash/ →
     * 快照完整行 → deleted_media 落档 → download_history 删行（FK CASCADE 清合集/标签关联）。
     * 失败单项跳过不中断批次（设计 §6.3）。@return 成功入站条数。
     */
    suspend fun moveToTrash(entities: List<DownloadHistoryEntity>): Int {
        var moved = 0
        val now = System.currentTimeMillis()
        entities.forEach { entity ->
            val trashFile = MediaTrashStore.moveIntoTrash(appContext, File(entity.filePath))
            if (entity.filePath.isNotBlank() && trashFile == null && File(entity.filePath).exists()) {
                // 文件存在但移动失败：跳过该条，DB 行保持不动（绝不静默丢数据）
                EdqiuLog.w("MediaTrash", "skip trash (move failed): ${entity.filePath.substringAfterLast('/')}")
                return@forEach
            }
            trashFile?.let { MediaTrashStore.moveSidecar(entity.filePath, it, intoTrash = true) }
            trashFile?.let { MediaTrashStore.writeSnapshot(appContext, it, entity) }
            trashDao.insert(
                DeletedMediaEntity(
                    id = entity.id,
                    filePath = entity.filePath,
                    fileName = entity.filePath.substringAfterLast('/').ifBlank { entity.id },
                    fileSize = entity.fileSize.coerceAtLeast(0L),
                    deletedAt = now,
                    sha256 = entity.sha256
                )
            )
            historyDao.deleteById(entity.id)
            hiddenPrefs.unhide(entity.filePath)
            moved++
            EdqiuLog.i("MediaTrash", "trashed: ${entity.filePath.substringAfterLast('/')}")
        }
        return moved
    }

    /**
     * 恢复：快照回插（收藏等字段零丢失）→ 文件+sidecar 移回原路径（重名追加序号）→
     * 回收站行清除。无快照时移回文件并触发扫描重建兜底（收藏状态丢失，可接受）。
     */
    suspend fun restoreFromTrash(entry: DeletedMediaEntity): Boolean {
        val trashFile = File(MediaTrashStore.trashDir(appContext), File(entry.filePath).name)
        // 移动时可能重名加序号：按 deleted_media 文件名兜底 + 快照文件名探测
        val actual = findTrashFile(entry)
        val snapshotEntity = actual?.let { MediaTrashStore.readSnapshot(it) }
        val originalPath = snapshotEntity?.filePath ?: entry.filePath
        val source = actual ?: trashFile.takeIf { it.exists() }
        if (source != null && source.exists()) {
            val dest = uniqueRestoreTarget(File(originalPath).parentFile ?: return false, source.name)
            if (!runCatching { source.renameTo(dest) || copyDelete(source, dest) }.getOrDefault(false)) {
                EdqiuLog.w("MediaTrash", "restore move failed: ${source.name}")
                return false
            }
            val sidecar = File(source.absolutePath + ".meta.json")
            if (sidecar.exists()) sidecar.renameTo(File("$dest.meta.json"))
            File(source.absolutePath + ".trash.json").takeIf { it.exists() }?.delete()
            snapshotEntity?.let { historyDao.insert(it) }
            hiddenPrefs.unhide(dest.absolutePath)
        } else if (snapshotEntity != null) {
            // 文件已不在回收站（被外部清理）：仅重建 DB 行，fileMissing 标记交 S7 流程
            historyDao.insert(snapshotEntity.copy(fileMissing = true))
        }
        trashDao.deleteById(entry.id)
        EdqiuLog.i("MediaTrash", "restored: ${entry.fileName}")
        return true
    }

    /** 彻底删除（回收站内用户二次确认后）：文件真删 + 回收站行清除。 */
    suspend fun purgeForever(entry: DeletedMediaEntity) {
        val actual = findTrashFile(entry)?.absolutePath ?: entry.filePath
        MediaTrashStore.hardDelete(appContext, actual)
        trashDao.deleteById(entry.id)
        EdqiuLog.i("MediaTrash", "purged: ${entry.fileName}")
    }

    /** 30 天过期清理（TrashCleanupWorker / 启动兜底调用）：逐条真删文件后清行。 */
    suspend fun purgeExpired(threshold: Long): Int {
        val expired = trashDao.getExpired(threshold)
        expired.forEach { purgeForever(it) }
        // 兜底：.trash/ 内无档案行的孤儿文件（快照写失败/历史残留）按 mtime 过期真删
        val dir = MediaTrashStore.trashDir(appContext)
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.lastModified() < threshold && file.delete()) {
                EdqiuLog.i("MediaTrash", "purged orphan trash file: ${file.name}")
            }
        }
        return expired.size
    }

    private fun findTrashFile(entry: DeletedMediaEntity): File? {
        val dir = MediaTrashStore.trashDir(appContext)
        val direct = File(dir, File(entry.filePath).name)
        if (direct.exists()) return direct
        // 重名加序号情形：按 "原名 (n).ext" 模式找最新
        val base = entry.fileName.substringBeforeLast('.')
        val ext = entry.fileName.substringAfterLast('.', "")
        return dir.listFiles()?.filter { file ->
            val name = file.nameWithoutExtension
            name == base || name.startsWith("$base (")
        }?.maxByOrNull { it.lastModified() }
    }

    private fun uniqueRestoreTarget(dir: File, fileName: String): File {
        var target = File(dir, fileName)
        if (!target.exists()) return target
        val base = fileName.substringBeforeLast('.')
        val ext = fileName.substringAfterLast('.', "")
        var n = 1
        while (target.exists()) {
            val name = if (ext.isBlank()) "$base ($n)" else "$base ($n).$ext"
            target = File(dir, name)
            n++
        }
        return target
    }

    private fun copyDelete(source: File, dest: File): Boolean {
        source.inputStream().use { input -> dest.outputStream().use { input.copyTo(it) } }
        return source.delete()
    }
}
