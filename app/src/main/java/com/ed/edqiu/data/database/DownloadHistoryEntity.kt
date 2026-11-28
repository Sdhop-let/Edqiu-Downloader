package com.ed.edqiu.data.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.ed.edqiu.data.model.MediaType

// 2026-10 整改：补齐热查询索引（pHash 补算/发布时间回填/URL 配对等周期 Worker 反复全表扫描）
@Entity(
    tableName = "download_history",
    indices = [
        Index(value = ["filePath"]),
        Index(value = ["url"]),
        Index(value = ["publishedAt"]),
        Index(value = ["phash"]),
        // 阶段4 v18（设计文档 §3.3）：智能合集按作者过滤 + 收藏视图
        Index(value = ["uploader"]),
        Index(value = ["isFavorite"]),
    ]
)
data class DownloadHistoryEntity(
    @PrimaryKey
    val id: String,
    val url: String,
    val title: String,
    val thumbnail: String,
    val uploader: String,
    val quality: String,
    val mediaIndex: Int? = null,
    val mediaType: MediaType = MediaType.VIDEO,
    val filePath: String,
    val fileSize: Long = 0,
    val duration: Long = 0,
    val createdAt: Long,
    val completedAt: Long,
    /** 推文发布时间（epoch ms，来自 sidecar；2026-09-15 媒体库按发布时间排序，null 垫底）。 */
    val publishedAt: Long? = null,
    /** 感知哈希（64bit DCT pHash，2026-09-15 批次3 重复媒体检测；NULL=未计算）。 */
    val phash: Long? = null,
    /** 作者头像 URL（FXTwitter author.avatar_url，2026-09-16 播放页真头像；null=字母块回退）。 */
    val avatarUrl: String? = null,
    /** 作者显示名（X 昵称，如 "Elon Musk"；null=用 uploader handle 兜底）。 */
    val authorName: String? = null,
    // 2026-10-02 批次B：媒体显示宽高（px）。视频为旋转校正后的显示尺寸（rotation 90/270 已交换），
    // 图片为原始像素。null=未知（旧记录/来源缺失），由 MediaDimensionsBackfillWorker 回填，
    // 供播放器「滑动切条时比例变动过渡动画」取比例，避免 UI 层再读文件探测。
    /** 媒体显示宽（px）；null=未知。 */
    val mediaWidth: Int? = null,
    /** 媒体显示高（px）；null=未知。 */
    val mediaHeight: Int? = null,
    // ── 阶段4 v18 新增列（设计文档 §3.2；迁移 MIGRATION_17_18 逐字段对应，默认值必须一致）──
    /** 收藏（2026-11-28 v18；全部存量行默认 false）。 */
    @ColumnInfo(name = "isFavorite", defaultValue = "0")
    val isFavorite: Boolean = false,
    /** 收藏时间（epoch ms；null=未收藏/旧数据，收藏智能合集排序用）。 */
    val favoritedAt: Long? = null,
    /** 内容 SHA-256（null=未计算；查重第一层，文件内容不进 Room、哈希进）。 */
    val sha256: String? = null,
    /** 视频编码（null=未探测，MediaMetadataRetriever 回填）。 */
    val videoCodec: String? = null,
    /** 视频码率（bps；null=未探测）。 */
    val videoBitrate: Long? = null,
    /** 视频帧率（fps；null=未探测）。 */
    val videoFrameRate: Double? = null,
    /** 文件缺失标记（S7 接管 cleanGhostRows 删行语义；存量默认 false）。 */
    @ColumnInfo(name = "fileMissing", defaultValue = "0")
    val fileMissing: Boolean = false
)
