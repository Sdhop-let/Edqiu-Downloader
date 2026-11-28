package com.ed.edqiu.orchestrator

/**
 * 任务 ID 前缀契约（纯生成函数；本阶段只统一生成口径，不接管解析口径）。
 *
 * 既有前缀语义散落数据层（DownloaderClient.kt:108/331/400/549/785），与两处 UI 聚合正则
 * 隐式耦合（download 聚合 DownloadRepository.kt:27 含 bgimg 且要求数字 id；收件箱聚合
 * InboxDownloadProgress.kt:11 不含 bgimg 且允许字母数字 rkey）。波 2 收敛规则：
 *
 * 1. orchestrator 生成的 taskId 一律经由本 object，禁止裸字符串拼接；
 * 2. 收件箱进场的任务只允许 [pending]/[ytdlp]/[internal]/[thirdParty] 前缀；
 *    [backgroundImage]（bgimg）专供混合推文补拉图片，不进收件箱聚合（DownloaderClient.kt:694）；
 * 3. 任何新前缀必须同步更新 DownloadRepository.TASK_TWEET_ID、InboxDownloadProgress.TASK_ID
 *    两处正则及对应测试（InboxDownloadProgressTest 等），否则视为契约破坏；
 * 4. DB 历史数据兼容：saved_links/download_history 以文件名与 sidecar 关联，不含 taskId，
 *    前缀调整不涉及库迁移；Bus 任务是内存态，重启即清。
 */
object TaskIdScheme {
    /** 引擎一（FXTwitter 直连）任务前缀（InternalMediaDownloader 默认 taskPrefix，InternalMediaDownloader.kt:78）。 */
    const val PREFIX_INTERNAL = "xinvox"

    /** 引擎二（yt-dlp 回退）任务前缀（DownloaderClient.kt:549）。 */
    const val PREFIX_YTDLP = "ytdlp"

    /** 引擎三（第三方 API 兜底）任务前缀（DownloaderClient.kt:785）。 */
    const val PREFIX_THIRD_PARTY = "tpapi"

    /** 混合推文后台补拉图片专用前缀（不进收件箱聚合，DownloaderClient.kt:694）。 */
    const val PREFIX_BGIMG = "bgimg"

    /** 引擎链启动期占位任务前缀（DownloaderClient.kt:108/331）。 */
    const val PREFIX_PENDING = "pending"

    /** 引擎一任务 id（{uploader}_{tweetId}_{n} 落盘文件的 Bus 任务身份）。 */
    fun internal(postId: String, mediaIndex: Int): String = "${PREFIX_INTERNAL}_${postId}_$mediaIndex"

    fun ytdlp(postId: String): String = "${PREFIX_YTDLP}_$postId"

    fun thirdParty(postId: String, mediaIndex: Int): String = "${PREFIX_THIRD_PARTY}_${postId}_$mediaIndex"

    fun backgroundImage(postId: String, mediaIndex: Int): String = "${PREFIX_BGIMG}_${postId}_$mediaIndex"

    fun pending(postId: String): String = "${PREFIX_PENDING}_$postId"
}
