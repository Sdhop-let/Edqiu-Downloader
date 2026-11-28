package com.ed.edqiu.service

import android.content.Context
import android.os.Environment
import android.util.Log
import com.ed.edqiu.log.EdqiuLog
import com.ed.edqiu.data.database.AppDatabase
import com.ed.edqiu.data.database.DownloadHistoryEntity
import com.ed.edqiu.data.model.MediaFileTypes
import com.ed.edqiu.data.model.MediaType
import com.ed.edqiu.data.preferences.DownloadPathPreferences
import com.ed.edqiu.data.preferences.HiddenHistoryPreferences
import java.io.File

/**
 * Scans the download directory on app startup and rebuilds history from existing files.
 * This ensures data persists across app reinstalls/updates.
 *
 * Filename format: {uploader}_{tweetId}_{mediaIndex}_{format}_{quality}.{ext}
 * Supports both downloaded videos and downloaded images.
 */
object DirectoryScanner {

    private const val TAG = "DirectoryScanner"
    // 2026-10：\\b 对下划线相邻数字不成立（"user_1698…_1" 提取失败）——改用数字前瞻后顾
    private val TWEET_ID_REGEX = Regex("(?<!\\d)\\d{11,25}(?!\\d)")
    /** yt-dlp 中间态产物（{标题}.f137.mp4 等）：merge/规约重命名前不得入库。 */
    private val YTDLP_INTERMEDIATE = Regex("""\.f\d+\.[A-Za-z0-9]+$""")

    /**
     * Scan download directory and insert any new media files into history database.
     * Skips files that already have a matching entry (by file path).
     */
    suspend fun scanAndRebuildHistory(context: Context) {
        try {
            val dao = AppDatabase.getInstance(context).downloadHistoryDao()
            // 存量重复清理（2026-10-22）：旧版 id 含 quality 造成的同 filePath 多行，
            // 幂等删除（每次扫描执行，直到旧格式行耗尽）
            dao.dedupeByFilePath()
            val hiddenHistoryPreferences = HiddenHistoryPreferences(context)
            val existingPaths = dao.getAllFilePaths().toHashSet()
            // 2026-09-15：旧记录（sidecar 已有发布时间但 DB 还没写入）的回填清单
            val missingPublishedPaths = dao.getFilePathsMissingPublishedAt().toHashSet()
            // 2026-09-16：无头像/显示名记录的回填清单（播放页真头像）
            val missingAuthorInfoPaths = dao.getFilePathsMissingAuthorInfo().toHashSet()
            val candidateFiles = scanRoots(context)
                .asSequence()
                .filter { it.exists() && it.isDirectory }
                .flatMap { it.walkTopDown() }
                .filter { MediaFileTypes.isSupportedMediaFile(it) }
                // P3 审计修复（2026-11-21）：跳过 yt-dlp 中间态产物（{标题}.f137.mp4，
                // merge/规约重命名窗口内导入会成幽灵行，事后 cleanGhostRows 不如不收）
                .filter { !YTDLP_INTERMEDIATE.containsMatchIn(it.name) }
                // 阶段4 S5（2026-11-28，设计 R-8）：回收站目录过滤——.trash/ 内文件
                // 不得再被扫描回媒体库（否则「删除」变「移动后复活」）
                .filter { !com.ed.edqiu.data.repository.MediaTrashStore.isInsideTrash(it) }
                // 2026-10-24 排查修复：扫描根含大小写两种拼写（resolveDownloadDir 与
                // getExternalFilesDir 的 download/Download；FUSE 大小写不敏感=同一物理目录），
                // 同一文件被走两遍 → 每轮扫描 ~1191 次重复 parse+MediaMetadataRetriever+
                // 全量 REPLACE（DB 实证 rebuilt=1191 但行数不变）。按小写路径去重；
                // 外置存储是大小写不敏感卷，不存在「仅大小写不同的两个真实文件」
                .distinctBy { it.absolutePath.lowercase() }
                .toList()

            var newCount = 0
            var skippedCount = 0
            var backfilledCount = 0
            candidateFiles.forEach { file ->
                if (hiddenHistoryPreferences.isHidden(file.absolutePath)) {
                    skippedCount++
                    return@forEach
                }
                if (file.absolutePath !in existingPaths) {
                    val entity = parseFileToEntity(file)
                    if (entity != null) {
                        dao.insert(entity)
                        newCount++
                        EdqiuLog.d(TAG, "Rebuilt history entry: url=${entity.url}, uploader=${entity.uploader}, mediaType=${entity.mediaType}, mediaIndex=${entity.mediaIndex}, file=${file.name}")
                    } else {
                        skippedCount++
                    }
                } else if (file.absolutePath in missingPublishedPaths) {
                    // 回填：老记录没有发布时间，从 sidecar 补齐（媒体库排序归位）
                    readPublishedAtFromSidecar(file)?.let { publishedAt ->
                        dao.backfillPublishedAt(file.absolutePath, publishedAt)
                        backfilledCount++
                    }
                } else if (file.absolutePath in missingAuthorInfoPaths) {
                    // 回填：老记录没有头像/显示名，从 sidecar 补齐（2026-09-16 播放页真头像）
                    readAuthorInfoFromSidecar(file)?.let { (avatar, name) ->
                        dao.backfillAuthorInfo(file.absolutePath, avatar, name)
                        backfilledCount++
                    }
                }
            }

            Log.i(
                TAG,
                "Directory scan complete: existing=${existingPaths.size}, files=${candidateFiles.size}, rebuilt=$newCount, backfilled=$backfilledCount, skipped=$skippedCount"
            )

            // 2026-10-24 同媒体重下合并（#1/#2 重复根治）：幂等，每次扫描执行
            val mergedCount = mergeRedownloadedVideos(context, dao)
            if (mergedCount > 0) {
                Log.i(TAG, "Merged $mergedCount redownloaded duplicate video(s)")
            }

            // S7 标记制（2026-11-28，任务书 7.4 不静默清除）：文件缺失 → fileMissing=1
            // （保留 DB 行，用户可「重新定位」；此前删行会静默丢掉收藏/合集/标签等状态）；
            // 文件重现（重定位拷回/外部移回）→ 清标记归位。
            val ghostMarked = cleanGhostRows(context, dao)
            if (ghostMarked > 0) {
                Log.i(TAG, "Missing-file scan done: $ghostMarked row(s) state changed")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Directory scan failed", e)
        }
    }

    /**
     * 同媒体重下合并（2026-10-24，DB 实证驱动）。
     *
     * 现象：媒体库同一作品以 #1/#2 双条目出现。实证（PLK110 库 398 行）：
     * - tweet 2096224407274324225：同一视频（同时长 256697ms、同大小 12.3MB）以 _1/_2/_3 三行共存；
     * - tweet 1699364687128023046：同视频低画质(16.5MB)+高画质(20.0MB)共存——
     *   画质升级意图是「替换」，实际低画质文件未删、且新文件按「下一个可用序号」命名成 _2。
     *
     * 根因：文件名里的 mediaIndex 是下载器「下一个可用位」（_1 被占就写 _2），
     * 不是「推文第几个媒体」——同媒体重下必然产生新序号新 id 新行。
     * 多视频推文的真第 2 个视频时长不同，可区分。
     *
     * 判定同一媒体：同 tweetId + VIDEO + 时长差 <500ms（≥3s 的视频；不同片段
     * 时长几乎不可能精确到 500ms 内）。保留 fileSize 最大者（最高画质）；
     * 大小相当（±1%）保留 mediaIndex 较小者（规范命名）。删除多余行 + 文件 + sidecar。
     * 回收站隐藏条目（HiddenHistoryPreferences）跳过不动。
     */
    private suspend fun mergeRedownloadedVideos(
        context: Context,
        dao: com.ed.edqiu.data.database.DownloadHistoryDao
    ): Int {
        val hidden = HiddenHistoryPreferences(context)
        val videos = dao.getAllVideosOnce().filter {
            it.duration >= 3000L && !hidden.isHidden(it.filePath)
        }
        // 2026-10-24 排查修复（危险 bug）：合成 id（文件名解析不出推文号）的 tweetId
        // 键为 null——groupBy 会把所有 null 键实体归进同一组，两个不相干的视频只要
        // 时长相近就会被误判同媒体删文件。null 键实体直接不参与合并。
        val byTweet = videos.mapNotNull { entity ->
            val key = TWEET_ID_REGEX.find(entity.id)?.value
                ?: com.ed.edqiu.domain.TweetIdExtractor.fromUrl(entity.url)
            key?.to(entity)
        }.groupBy({ it.first }, { it.second })
        var removed = 0
        byTweet.values.forEach { group ->
            if (group.size < 2) return@forEach
            // 按时长聚类：排序后与簇首差 <500ms 归入同簇（与簇尾比会链式放宽——
            // 10000/10400/10800 三个不同视频会串成一簇，2026-10-24 排查修正）
            val sorted = group.sortedBy { it.duration }
            val clusters = mutableListOf<MutableList<DownloadHistoryEntity>>()
            sorted.forEach { entity ->
                val current = clusters.lastOrNull()
                if (current != null && entity.duration - current.first().duration < 500L) {
                    current.add(entity)
                } else {
                    clusters.add(mutableListOf(entity))
                }
            }
            clusters.filter { it.size > 1 }.forEach { cluster ->
                val max = cluster.maxOf { it.fileSize }
                // 大小相当（±1%）取 mediaIndex 较小者（规范命名），否则取最大者（最高画质）
                val top = cluster.filter { it.fileSize >= max * 0.99f }
                val keep = if (top.size > 1) {
                    top.minByOrNull { it.mediaIndex ?: Int.MAX_VALUE } ?: cluster.first()
                } else {
                    cluster.maxBy { it.fileSize }
                }
                cluster.filter { it.id != keep.id }.forEach { dup ->
                    // 守卫：dup 与 keep 指向同一物理文件（历史路径漂移残留）时
                    // 绝不能删文件——那是保留行的文件本身
                    if (dup.filePath != keep.filePath) {
                        runCatching {
                            File(dup.filePath).delete()
                            File(dup.filePath + ".meta.json").delete()
                        }
                    }
                    dao.deleteById(dup.id)
                    removed++
                    Log.i(TAG, "Merged duplicate video: removed ${dup.id} (${dup.fileSize}B), kept ${keep.id} (${keep.fileSize}B)")
                }
            }
        }
        return removed
    }

    /**
     * 缺失核验（S7 标记制，2026-11-28）：逐行比对磁盘。
     * - 文件不在盘 + 未标记 → fileMissing=1（保留 DB 行；回收站隐藏行、.trash/ 内路径跳过不动）；
     * - 文件在盘 + 已标记 → fileMissing=0（重定位/外部移回归位）。
     * 此前语义（2026-10-24 版）是文件缺失即删行——收藏/合集/标签随 FK CASCADE 静默丢失，
     * 且用户无法找回记录；改为标记制后缺失条目在媒体库显示「文件缺失」角标并可重新定位。
     *
     * @return 本轮状态发生变化的行数（置位 + 清除）
     */
    private suspend fun cleanGhostRows(
        context: Context,
        dao: com.ed.edqiu.data.database.DownloadHistoryDao
    ): Int {
        val hidden = HiddenHistoryPreferences(context)
        var changed = 0
        dao.getAllOnce().forEach { row ->
            if (row.filePath.isBlank()) return@forEach
            if (hidden.isHidden(row.filePath)) return@forEach
            // .trash/ 内路径（移动竞态残留）不参与核验——回收站条目有自己的生命周期
            if (com.ed.edqiu.data.repository.MediaTrashStore.isInsideTrash(File(row.filePath))) {
                return@forEach
            }
            val exists = File(row.filePath).exists()
            if (!exists && !row.fileMissing) {
                dao.setFileMissing(row.id, true)
                changed++
                Log.i(TAG, "File missing marked: ${row.id}")
            } else if (exists && row.fileMissing) {
                dao.setFileMissing(row.id, false)
                changed++
                Log.i(TAG, "File missing cleared (relocated/reappeared): ${row.id}")
            }
        }
        return changed
    }

    private fun scanRoots(context: Context): List<File> {
        val pathPreferences = DownloadPathPreferences(context)
        val resolved = File(pathPreferences.resolveDownloadDir(context))
        val appDownload = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
        val packageDownloads = listOf(
            context.packageName,
            "com.ed.edqiu",
            "com.ed.twitterdownload",
        ).flatMap { packageName ->
            listOf("Download", "download", "Downloads").map { dirName ->
                File(
                    Environment.getExternalStorageDirectory(),
                    "Android/data/$packageName/files/$dirName"
                )
            }
        }
        return (listOfNotNull(resolved, appDownload) + packageDownloads)
            .distinctBy { runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) }
            .also { roots -> Log.i(TAG, "Scanning roots: ${roots.joinToString { it.absolutePath }}") }
    }

    /**
     * Parse a media filename into a DownloadHistoryEntity.
     * Also reads the .meta.json sidecar file if it exists for richer metadata.
     */
    private fun parseFileToEntity(file: File): DownloadHistoryEntity? {
        val fileMediaType = MediaFileTypes.fromExtension(file.extension) ?: return null
        val nameWithoutExtension = file.nameWithoutExtension
        val parts = nameWithoutExtension.split("_")

        var uploader: String
        var tweetId: String
        var quality: String
        var mediaIndex: Int? = null
        var mediaType: MediaType = fileMediaType
        var url: String
        var title: String = nameWithoutExtension
        var thumbnail: String = if (fileMediaType == MediaType.IMAGE) file.absolutePath else ""
        var publishedAt: Long? = null
        var avatarUrl: String? = null
        var authorName: String? = null
        // 2026-10-02 批次B：媒体显示宽高透传（仅 sidecar 有值才带；扫描入库本身没有网络元数据，
        // sidecar 无此字段时保持 null，由 MediaDimensionsBackfillWorker 本地回填）
        var mediaWidth: Int? = null
        var mediaHeight: Int? = null

        val tweetIdIndex = parts.indexOfFirst { it.length > 10 && it.all(Char::isDigit) }
        if (tweetIdIndex >= 0) {
            tweetId = parts[tweetIdIndex]
            uploader = parts.take(tweetIdIndex).joinToString("_").ifBlank { "unknown" }
            mediaIndex = parts.getOrNull(tweetIdIndex + 1)?.toIntOrNull()
            quality = parts.drop(tweetIdIndex + 1)
                .dropWhile { it.toIntOrNull() != null || it == "fx" || it == "best" || it == "img" }
                .joinToString("_")
                .ifBlank { if (fileMediaType == MediaType.IMAGE) "图片" else parts.lastOrNull().orEmpty().ifBlank { "unknown" } }
            url = "https://x.com/i/status/$tweetId"
        } else if (parts.size >= 3 && parts[parts.size - 2].length > 10 && parts[parts.size - 2].all(Char::isDigit)) {
            quality = parts.last()
            tweetId = parts[parts.size - 2]
            uploader = parts.dropLast(2).joinToString("_").ifBlank { "unknown" }
            url = "https://x.com/i/status/$tweetId"
        } else if (parts.size >= 3) {
            // 2026-11-07 审计修复：tweetId 段无数字校验——用户改过名的任意文件
            // （如 abc_def_ghi.mp4）会被拼出垃圾 URL（x.com/i/status/def）入库，
            // 详情页跳转/重下指向不存在的推文。降级为合成 id（与 2 段分支同策略）
            quality = parts.last()
            uploader = parts.dropLast(1).joinToString("_").ifBlank { "unknown" }
            tweetId = syntheticFileId(file)
            url = ""
        } else if (parts.size == 2) {
            uploader = parts[0]
            quality = parts[1]
            // 2026-10 整改：合成 id 用路径 SHA-1（旧实现 name.hashCode() 跨扫描根同名文件
            // 生成相同 id，INSERT REPLACE 会静默覆盖另一条记录）
            tweetId = syntheticFileId(file)
            url = ""
        } else {
            uploader = "unknown"
            quality = if (fileMediaType == MediaType.IMAGE) "图片" else "unknown"
            // 2026-10 整改：合成 id 用路径 SHA-1（旧实现 name.hashCode() 跨扫描根同名文件
            // 生成相同 id，INSERT REPLACE 会静默覆盖另一条记录）
            tweetId = syntheticFileId(file)
            url = ""
        }

        // Try to read sidecar .meta.json for richer data
        val metaFile = File(file.absolutePath + ".meta.json")
        if (metaFile.exists()) {
            try {
                val json = org.json.JSONObject(metaFile.readText())
                val metaUrl = json.optString("url", "")
                if (metaUrl.isNotBlank()) url = metaUrl
                val metaTweetId = json.optString("tweetId", "")
                if (metaTweetId.isNotBlank()) tweetId = metaTweetId
                val metaUploader = json.optString("uploader", "")
                if (metaUploader.isNotBlank()) uploader = metaUploader
                val metaTitle = json.optString("title", "")
                if (metaTitle.isNotBlank()) title = metaTitle
                val metaQuality = json.optString("quality", "")
                if (metaQuality.isNotBlank()) quality = metaQuality
                val metaThumbnail = json.optString("thumbnail", "")
                if (metaThumbnail.isNotBlank()) thumbnail = metaThumbnail
                val metaMediaType = json.optString("mediaType", "")
                if (metaMediaType.isNotBlank()) {
                    mediaType = runCatching { MediaType.valueOf(metaMediaType) }.getOrDefault(fileMediaType)
                }
                if (json.has("mediaIndex") && !json.isNull("mediaIndex")) {
                    mediaIndex = json.optInt("mediaIndex")
                }
                if (json.has("publishedAt") && !json.isNull("publishedAt")) {
                    json.optLong("publishedAt", 0L).takeIf { it > 0L }?.let { publishedAt = it }
                }
                if (json.has("avatarUrl") && !json.isNull("avatarUrl")) {
                    avatarUrl = json.optString("avatarUrl", "").takeIf { it.isNotBlank() }
                }
                if (json.has("authorName") && !json.isNull("authorName")) {
                    authorName = json.optString("authorName", "").takeIf { it.isNotBlank() }
                }
                if (json.has("mediaWidth") && !json.isNull("mediaWidth")) {
                    json.optInt("mediaWidth", 0).takeIf { it > 0 }?.let { mediaWidth = it }
                }
                if (json.has("mediaHeight") && !json.isNull("mediaHeight")) {
                    json.optInt("mediaHeight", 0).takeIf { it > 0 }?.let { mediaHeight = it }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to parse sidecar metadata: ${metaFile.name}", e)
            }
        }

        if (mediaType == MediaType.IMAGE && thumbnail.isBlank()) thumbnail = file.absolutePath

        // 时长：优先 meta.json，缺失则用 MediaMetadataRetriever 从媒体文件提取（图片为 0）
        var duration = readDurationFromFile(file, mediaType)

        return DownloadHistoryEntity(
            // 2026-10-22 重复根治：id 去掉 quality——旧公式 tweetId_mediaIndex_quality_mediaType
            // 在画质升级（MediaQualityUpgrader 产新文件名 quality 变化）+ 扫描竞态下，
            // 同一文件被解析出不同 id → REPLACE 不命中 → 同 filePath 多行（DB 实证 394 行 46 组）。
            // 新公式同推文同媒体序号稳定，REPLACE 幂等；画质语义由 quality 列 + updateMediaFile 承担。
            id = listOfNotNull(tweetId, mediaIndex?.toString(), mediaType.name).joinToString("_"),
            url = url,
            title = title,
            thumbnail = thumbnail,
            uploader = uploader,
            quality = quality,
            mediaIndex = mediaIndex,
            mediaType = mediaType,
            filePath = file.absolutePath,
            fileSize = file.length(),
            duration = duration,
            createdAt = file.lastModified(),
            completedAt = file.lastModified(),
            publishedAt = publishedAt,
            avatarUrl = avatarUrl,
            authorName = authorName,
            mediaWidth = mediaWidth,
            mediaHeight = mediaHeight
        )
    }

    /** 只读 sidecar 的推文发布时间（epoch ms），供已有记录回填；无值返回 null。 */
    private fun readPublishedAtFromSidecar(file: File): Long? {
        val metaFile = File(file.absolutePath + ".meta.json")
        if (!metaFile.exists()) return null
        return runCatching {
            val json = org.json.JSONObject(metaFile.readText())
            if (json.has("publishedAt") && !json.isNull("publishedAt")) {
                json.optLong("publishedAt", 0L).takeIf { it > 0L }
            } else null
        }.getOrNull()
    }

    /** 只读 sidecar 的作者头像与显示名，供已有记录回填；两者皆无返回 null。 */
    private fun readAuthorInfoFromSidecar(file: File): Pair<String?, String?>? {
        val metaFile = File(file.absolutePath + ".meta.json")
        if (!metaFile.exists()) return null
        return runCatching {
            val json = org.json.JSONObject(metaFile.readText())
            val avatar = json.optString("avatarUrl", "").takeIf { it.isNotBlank() }
            val name = json.optString("authorName", "").takeIf {
                it.isNotBlank() && it != json.optString("uploader", "")
            }
            if (avatar != null || name != null) avatar to name else null
        }.getOrNull()
    }

    /** 从媒体文件读取时长（毫秒）。图片/读取失败返回 0。 */
    private fun readDurationFromFile(file: File, mediaType: MediaType): Long {
        if (mediaType == MediaType.IMAGE) return 0L
        return runCatching {
            val retriever = android.media.MediaMetadataRetriever()
            try {
                retriever.setDataSource(file.absolutePath)
                retriever
                    .extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()
                    ?: 0L
            } finally {
                runCatching { retriever.release() }
            }
        }.getOrDefault(0L)
    }

    /** 无推文 ID 文件的确定性合成 id：file_ + 路径 SHA-1 前 16 位（跨根同名不冲突）。 */
    private fun syntheticFileId(file: File): String =
        "file_" + java.security.MessageDigest.getInstance("SHA-1")
            .digest(file.absolutePath.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(16)

}
