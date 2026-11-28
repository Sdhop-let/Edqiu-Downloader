package com.ed.edqiu.downloader

import com.ed.edqiu.data.xapi.XApiClient
import com.ed.edqiu.log.EdqiuLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Bluesky 帖子媒体解析器（2026-11-28 E-0.1.3 下载通道）。
 *
 * AppView（根地址走 [XApiClient.bskyEndpoint] 云控）两步解析：
 *  1. `app.bsky.actor.resolveHandle`：handle → did（进程内缓存，联邦制下 handle 可换 did 稳定）；
 *  2. `app.bsky.feed.getPosts`：`at://{did}/app.bsky.feed.post/{rkey}` → post JSON。
 *
 * 媒体提取口径（与 X 引擎一「只收本帖媒体」一致）：
 * - `embed.images` / `recordWithMedia.media.images` → fullsize 图 URL（cdn.bsky.app），直下；
 * - `embed.video` / `recordWithMedia.media.video` → playlist（PDS blob HLS m3u8），交
 *   yt-dlp 引擎二拉流合并——蓝视频转码产物是 HLS 分段 blob，直拼 mp4 不可行；
 * - 引用帖（`embed.record`）与外链卡（`embed.external`）的媒体**不属于本帖**，跳过。
 *
 * 媒体主机替换（`bskyMediaHosts` 云控，2026-11-28）：图片/封面 URL 的主机不可达时
 * 按清单序替换主机重试（getBlob/getImage 类端点对 PDS 域名迁移具有可替换性——did/cid
 * 在 query 里，主机只决定由谁代理）。默认空 = 原样下载。
 *
 * 代理与连接池：与 SubscriptionManager 蓝通道同构（共享 base client，代理动态派生）。
 */
object BlueskyPostResolver {

    private const val TAG = "BlueskyPostResolver"

    /** 单帖媒体项（kind 口径与 InternalMediaDownloader.MediaItem 对齐：image|video）。 */
    data class BskyMedia(
        val kind: String,
        val url: String,
        val ext: String,
        val quality: String,
        val thumbnail: String?,
    )

    /** 帖子解析结果（作者/文案/封面随解析一次带出，入库即有展示数据）。 */
    data class BskyPostData(
        val did: String,
        val authorHandle: String,
        val authorName: String?,
        val avatarUrl: String?,
        val caption: String?,
        val publishedAt: Long?,
        val medias: List<BskyMedia>,
    )

    /** 帖子不存在/已删除（确定性知识——对应 X 链 TweetGone 语义，不重试）。
     *  覆盖场景：AppView 400 InvalidRequest/404、getPosts 返回空命中。私密账号（未登录
     *  不可见）同样表现为「查无此帖」，与删除帖同路映射，无独立的未授权错误形状。 */
    class PostNotFoundException(message: String) : Exception(message)

    /** 帖子存在但无本帖媒体（纯文字/引用帖/外链卡——确定性知识，不重试）。 */
    class NoMediaException(message: String) : Exception(message)

    /** AppView 匿名限流（HTTP 429，可退避重试；AppView 公共端点有未登录速率配额）。 */
    class RateLimitedException(message: String, val retryAfterMs: Long? = null) : Exception(message)

    /** 解析失败（网络/代理/结构异常，可重试）。 */
    class ResolveException(message: String, cause: Throwable? = null) : Exception(message, cause)

    /** AppView 共享客户端（连接池复用；代理按请求派生，与 SubscriptionManager 同构）。 */
    private val baseClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    /** handle → did 进程内缓存（handle 换绑极少见，缓存过期即下次进程）。 */
    private val didCache = ConcurrentHashMap<String, String>()

    /**
     * 解析帖子媒体清单。
     * @throws PostNotFoundException 帖子不存在/删除/私密不可见
     * @throws NoMediaException 帖子存在但无本帖媒体（纯文字/引用帖/外链卡）
     * @throws RateLimitedException AppView 匿名限流（HTTP 429）
     * @throws ResolveException 网络/结构失败
     */
    suspend fun resolve(handle: String, rkey: String, proxyUrl: String?): BskyPostData =
        withContext(Dispatchers.IO) {
            val appview = XApiClient.bskyEndpoint().trimEnd('/')
            val did = resolveDid(appview, handle, proxyUrl)
            val uri = "at://$did/app.bsky.feed.post/$rkey"
            val url = "$appview/xrpc/app.bsky.feed.getPosts?uris=${enc(uri)}"
            val body = fetchJson(url, proxyUrl, "getPosts")
            val posts = body.optJSONArray("posts")
                ?: throw ResolveException("getPosts 响应缺 posts 数组")
            val post = (0 until posts.length()).asSequence()
                .mapNotNull { posts.optJSONObject(it) }
                .firstOrNull { it.optString("uri") == uri }
                ?: throw PostNotFoundException("帖子不存在或已被删除（$handle/$rkey）")

            val author = post.optJSONObject("author")
            val record = post.optJSONObject("record")
            val medias = extractMedias(post.optJSONObject("embed"))
            if (medias.isEmpty()) {
                throw NoMediaException("帖子中没有任何可下载的图片或视频（纯文字/引用帖）")
            }
            BskyPostData(
                did = did,
                authorHandle = author?.optString("handle")?.takeIf { it.isNotBlank() } ?: handle,
                authorName = author?.optString("displayName")?.takeIf { it.isNotBlank() },
                avatarUrl = author?.optString("avatar")?.takeIf { it.isNotBlank() },
                caption = record?.optString("text")?.takeIf { it.isNotBlank() },
                publishedAt = record?.optString("createdAt")?.let(::parseIso8601),
                medias = medias,
            )
        }

    // ==================== 媒体提取 ====================

    /**
     * 从 embed 提取媒体（全序保持：images 先、video 后，与帖子视觉顺序一致）。
     * recordWithMedia：媒体在 `media` 子对象，引用帖在 `record`（跳过）；嵌套结构
     * 两侧（embed 与 embed.embed）统一用 `$type` 判定，不依赖具体类名猜测。
     */
    internal fun extractMedias(embed: org.json.JSONObject?): List<BskyMedia> {
        embed ?: return emptyList()
        val out = mutableListOf<BskyMedia>()
        // ATProto 类型标记字段名是 "$type"（$ 非法作 Kotlin 标识符，须转义防字符串模板插值）
        val direct = embed.optString("\$type")
        val mediaObject = if (direct == "app.bsky.embed.recordWithMedia") {
            embed.optJSONObject("media")
        } else {
            embed
        } ?: return emptyList()
        when (mediaObject.optString("\$type")) {
            "app.bsky.embed.images" -> collectImages(mediaObject, out)
            "app.bsky.embed.video" -> collectVideo(mediaObject, out)
        }
        return out
    }

    private fun collectImages(node: org.json.JSONObject, out: MutableList<BskyMedia>) {
        val images = node.optJSONArray("images") ?: return
        for (i in 0 until images.length()) {
            val img = images.optJSONObject(i) ?: continue
            // fullsize 与 thumb 同 cid 不同尺寸档；fullsize 缺失退 thumb（至少有产物）
            val url = img.optString("fullsize").takeIf { it.isNotBlank() }
                ?: img.optString("thumb").takeIf { it.isNotBlank() }
                ?: continue
            out += BskyMedia(
                kind = "image",
                url = url,
                ext = imageExtension(url),
                quality = "orig",
                thumbnail = img.optString("thumb").takeIf { it.isNotBlank() },
            )
        }
    }

    private fun collectVideo(node: org.json.JSONObject, out: MutableList<BskyMedia>) {
        val playlist = node.optString("playlist").takeIf { it.isNotBlank() } ?: return
        out += BskyMedia(
            kind = "video",
            url = playlist,
            ext = "mp4",
            quality = "hls",
            thumbnail = node.optString("thumbnail").takeIf { it.isNotBlank() },
        )
    }

    /** 图片扩展名从 URL 尾部尺寸后缀推断（cdn.bsky.app 形态 `...@jpeg`）。 */
    private fun imageExtension(url: String): String = when {
        url.endsWith("@png", true) -> "png"
        url.endsWith("@webp", true) -> "webp"
        else -> "jpg"
    }

    // ==================== 传输 ====================

    private suspend fun resolveDid(appview: String, handle: String, proxyUrl: String?): String {
        didCache[handle]?.let { return it }
        val body = fetchJson("$appview/xrpc/app.bsky.actor.resolveHandle?handle=${enc(handle)}", proxyUrl, "resolveHandle")
        val did = body.optString("did").takeIf { it.startsWith("did:") }
            ?: throw ResolveException("resolveHandle 未返回有效 did（@$handle）")
        didCache[handle] = did
        return did
    }

    private fun fetchJson(url: String, proxyUrl: String?, tag: String): org.json.JSONObject {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "Edqiu-Download/1.0")
            .build()
        val builder = baseClient.newBuilder()
        proxyUrl?.let { p ->
            toJavaProxy(p)?.let { builder.proxy(it) }
        }
        return builder.build().newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            when {
                response.code == 400 || response.code == 404 -> {
                    // AppView 对不存在资源返回 400 InvalidRequest + error 字段
                    throw PostNotFoundException("帖子不存在或已被删除（HTTP ${response.code}）")
                }
                response.code == 429 -> {
                    // AppView 匿名限流：retry-after 头可选（秒），缺省 null 交上层退避
                    val retryAfter = response.header("retry-after")?.toLongOrNull()?.times(1000L)
                    throw RateLimitedException("AppView $tag HTTP 429（匿名限流）", retryAfter)
                }
                !response.isSuccessful -> throw ResolveException("AppView $tag HTTP ${response.code}")
                else -> runCatching { org.json.JSONObject(text) }.getOrElse {
                    throw ResolveException("AppView $tag 响应非 JSON", it)
                }
            }
        }
    }

    /**
     * 媒体 URL 的主机替换候选序列（云控 `bskyMediaHosts`）：原 URL 主机优先，
     * 替换主机按清单序追加。用于图片直下与封面补拉的主机不可达重试。
     */
    fun mediaUrlCandidates(url: String): List<String> {
        val hosts = XApiClient.bskyMediaHosts()
        if (hosts.isEmpty()) return listOf(url)
        val original = runCatching { java.net.URI.create(url).host }.getOrNull()
        val candidates = buildList {
            add(url)
            hosts.forEach { host ->
                if (!host.endsWith("/")) {
                    val rewritten = url.replaceFirst(Regex("^https://[^/]+"), host)
                    if (rewritten != url) add(rewritten)
                }
            }
        }
        if (original != null) {
            EdqiuLog.d(TAG, "媒体主机候选：$original → ${candidates.size} 个候选")
        }
        return candidates.distinct()
    }

    /** ISO8601 → epoch ms（record.createdAt，如 2025-11-12T08:00:00.000Z）；失败 null。 */
    private fun parseIso8601(raw: String?): Long? = runCatching {
        java.time.Instant.parse(raw)?.toEpochMilli()
    }.getOrNull()

    private fun enc(value: String): String = java.net.URLEncoder.encode(value, "UTF-8")

    private fun toJavaProxy(proxyUrl: String): java.net.Proxy? = runCatching {
        val uri = java.net.URI.create(proxyUrl)
        val host = uri.host ?: return@runCatching null
        val port = if (uri.port > 0) uri.port else when (uri.scheme) {
            "http", "https" -> 80
            "socks", "socks5" -> 1080
            else -> return@runCatching null
        }
        val type = if (uri.scheme.startsWith("socks")) java.net.Proxy.Type.SOCKS else java.net.Proxy.Type.HTTP
        java.net.Proxy(type, java.net.InetSocketAddress(host, port))
    }.getOrNull()
}
