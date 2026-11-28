package com.ed.edqiu.orchestrator.adapters

import android.content.Context
import android.os.Environment
import com.ed.edqiu.data.model.ProxySettings
import java.io.File

/**
 * 引擎 Adapter 共享 IO 原语（波 2 步骤③-⑤）。
 * 仅做既有代码点的薄提取（每个函数只被 2+ 个 Adapter 复用），不含任何新行为：
 * - 落盘目录：与 InternalMediaDownloader/DownloaderClient 一致
 *   （getExternalFilesDir(Download) ?: filesDir/Download，DownloaderClient.kt:545 口径）；
 * - 文件名消毒：DownloaderClient.sanitizeName:876 同款正则；
 * - 代理 URL → ProxySettings 还原（ResolveOptions.proxyUrl 是 URL 字符串，
 *   InternalMediaDownloader.downloadFile/downloadTweet 需要 ProxySettings 对象）。
 */
internal object AdapterIo {

    /** 既有统一落盘目录（各引擎原样共用）。 */
    fun outputDir(context: Context): File {
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: File(context.filesDir, "Download")
        dir.mkdirs()
        return dir
    }

    /** 文件名消毒（DownloaderClient.sanitizeName 同款）。 */
    fun sanitizeName(name: String): String = name.replace(Regex("[/\\\\:*?\"<>|]"), "_")

    /**
     * ResolveOptions.proxyUrl（http://host:port / socks5://host:port）→ ProxySettings。
     * 解析失败返回 null（直连）。与 ProxySettings.toProxyUrl 互逆。
     */
    fun proxyUrlToSettings(proxyUrl: String?): ProxySettings? {
        val url = proxyUrl?.trim().takeUnless { it.isNullOrEmpty() } ?: return null
        return runCatching {
            val uri = java.net.URI.create(url)
            val host = uri.host ?: return@runCatching null
            val scheme = uri.scheme?.lowercase() ?: return@runCatching null
            val port = if (uri.port > 0) uri.port else if (scheme.startsWith("socks")) 1080 else 80
            ProxySettings(
                enabled = true,
                host = host,
                port = port,
                type = if (scheme.startsWith("socks")) ProxySettings.TYPE_SOCKS5 else ProxySettings.TYPE_HTTP,
            )
        }.getOrNull()
    }

    /**
     * 从既有规约文件名解析媒体序号/类型（{uploader}_{postId}_{n}_{kind}_{quality}.{ext}），
     * 解析不出时退默认值（index=1、kind 按 IMAGE 扩展名白名单推断）。
     * 仅用于 DownloadedFile → DownloadedArtifact 的展示性字段映射；
     * LaunchResult 映射（SavedLinkRepository 消费）不读这两个字段。
     */
    fun parseArtifactMeta(filePath: String): Pair<Int, com.ed.edqiu.orchestrator.MediaKind> {
        val name = filePath.substringAfterLast('/')
        val match = Regex("_([0-9]+)_(image|video)_").find(name)
        val index = match?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 1
        val kindText = match?.groupValues?.getOrNull(2)
        val kind = when {
            kindText == "video" -> com.ed.edqiu.orchestrator.MediaKind.VIDEO
            kindText == "image" -> com.ed.edqiu.orchestrator.MediaKind.IMAGE
            else -> {
                val ext = name.substringAfterLast('.', "").lowercase()
                if (ext in setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "avif")) {
                    com.ed.edqiu.orchestrator.MediaKind.IMAGE
                } else {
                    com.ed.edqiu.orchestrator.MediaKind.VIDEO
                }
            }
        }
        return index to kind
    }
}
