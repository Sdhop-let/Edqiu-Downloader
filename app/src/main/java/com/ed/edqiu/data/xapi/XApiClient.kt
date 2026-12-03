package com.ed.edqiu.data.xapi

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * X (Twitter) GraphQL 客户端（2026-10-17 v1.9.2 修复：作者订阅 twitter 检测通道重建）。
 *
 * 背景：旧实现把 twitter 检测寄托于 yt-dlp 提取 `x.com/<user>` 用户页，而 yt-dlp
 * **从不支持**用户主页时间线（`Unsupported URL`），失败被静默吞掉 → 订阅永远「暂无新作品」。
 * 本客户端改为直连 X 网页版自用的 GraphQL 接口：
 *
 * 1. [activateGuest]——POST `api.x.com/1.1/guest/activate.json`（public bearer）拿 guest token；
 * 2. [userByScreenName]——`UserByScreenName` 查询拿 rest_id；
 * 3. [userTweets]——`UserTweets` 查询拿时间线推文（rest_id + created_at）。
 *
 * 双通道：
 * - **guest 通道**（免登录、零配置，主力）：[Channel.Guest]；
 * - **cookie 通道**（用户 auth_token/ct0，兜底）：[Channel.Cookie]——guest 数据被 X 降级时兜底。
 *
 * queryId 静默轮换：X 定期轮换 GraphQL queryId，失效签名（`query: not found` 等）会触发
 * 远程 manifest 热更新（[refreshManifest]，仓库 x_api_manifest.json）并重试一次；
 * 重试仍失败才向上抛 [XApiError.STALE_QUERY_ID]（UI 弹窗提示升级 App）。
 *
 * 2026-11-21 云控扩展：同一 manifest 额外承载 `fxHosts`（FXTwitter 兼容 API 主机列表，
 * 下载/元数据/画质升级按序回退）与 `bskyEndpoint`（Bluesky 公共 AppView 根地址）——
 * 上游实例故障时改仓库清单即全体切换，无需发版。校验不过保留原值。
 *
 * 2026-11-28 云控扩展：`bskyMediaHosts`（Bluesky 媒体直下主机替换列表）——E-0.1.3
 * Bluesky 下载通道的媒体 URL 主机失败时按序替换重试；默认空 = 原样下载。
 * 校验不过保留原值。
 *
 * 2026-11-28 P1-3 加固：fxHosts / bskyEndpoint / bskyMediaHosts 从「任意 https 主机」
 * 收紧为**域后缀白名单**（内置基准 + 清单 `allowedHostSuffixes` 云控扩展），写入与
 * 读取双侧过滤；另新增 `engineHashes`（引擎 pinned 哈希）云控通道，供
 * YtdlpEngineUpdater 镜像降级下载做哈希校验。旧清单（无新字段）完全向后兼容。
 *
 * 网络要求：api.x.com / x.com 国内不可直连，调用方应传入代理（ProxySettings.toJavaProxy()）；
 * 无代理时本客户端仍会短超时尝试一次，失败按 [XApiError.NO_PROXY] 归类。
 */
object XApiClient {

    private const val TAG = "XApiClient"

    private const val PREFS = "x_api_config"

    /** Product flag keys must be documented and have a concrete app consumer. */
    internal object CloudFlagKeys {
        const val SHOW_DOWNLOAD_DIAGNOSTICS = "showDownloadDiagnostics"
    }

    private val cloudControlRevisionState = MutableStateFlow(0L)

    /** Emits after a manifest or product cloud-config snapshot has been written to preferences. */
    val cloudControlRevision: StateFlow<Long> = cloudControlRevisionState.asStateFlow()

    data class CloudControlRefreshResult(
        val manifestUpdated: Boolean,
        val cloudConfigUpdated: Boolean,
    ) {
        val anyUpdated: Boolean get() = manifestUpdated || cloudConfigUpdated
    }

    internal data class CloudRefreshPlan(val refreshManifest: Boolean, val refreshCloudConfig: Boolean)

    /** Cache clocks are deliberately independent: a successful manifest pull must not suppress
     * retrying a failed cloud_config.json request, and vice versa. */
    internal fun cloudRefreshPlan(
        nowMs: Long,
        manifestAtMs: Long,
        manifestTtlMs: Long,
        cloudConfigAtMs: Long,
        cloudConfigTtlMs: Long = CLOUD_CONFIG_TTL_MS,
    ): CloudRefreshPlan = CloudRefreshPlan(
        refreshManifest = isCloudCacheStale(nowMs, manifestAtMs, manifestTtlMs),
        refreshCloudConfig = isCloudCacheStale(nowMs, cloudConfigAtMs, cloudConfigTtlMs),
    )

    internal fun isCloudCacheStale(nowMs: Long, lastSuccessMs: Long, ttlMs: Long): Boolean =
        lastSuccessMs <= 0L || nowMs < lastSuccessMs || nowMs - lastSuccessMs >= ttlMs.coerceAtLeast(0L)

    /** Effective automatic policy: both cloud files share the short control-plane refresh ceiling,
     * while announcement urgency or a caller-specific TTL may make the manifest refresh sooner. */
    internal fun automaticCloudRefreshPlan(
        nowMs: Long,
        manifestAtMs: Long,
        cloudConfigAtMs: Long,
        callerTtlMs: Long = MANIFEST_TTL_MS,
        announcementTtlMs: Long = MANIFEST_TTL_MS,
    ): CloudRefreshPlan = cloudRefreshPlan(
        nowMs = nowMs,
        manifestAtMs = manifestAtMs,
        manifestTtlMs = minOf(callerTtlMs, announcementTtlMs, CLOUD_CONFIG_TTL_MS),
        cloudConfigAtMs = cloudConfigAtMs,
        cloudConfigTtlMs = minOf(callerTtlMs, CLOUD_CONFIG_TTL_MS),
    )

    private val cloudRefreshLock = Any()

    // ============ 内置默认值（manifest 拉取失败时的兜底，2026-10-17 实测可用）============

    /** X 网页内置 public bearer（非账号机密，X 前端 JS 常量）。 */
    private const val DEFAULT_BEARER =
        "AAAAAAAAAAAAAAAAAAAAANRILgAAAAAAnNwIzUejRCOuH5E6I8xnZz4puTs%3D1Zv7ttfk8LF81IUq16cHjhLTvJu4FA33AGWWjCpTnA"

    private const val DEFAULT_USER_BY_SCREEN_NAME = "sLVLhk0bGj3MVFEKTdax1w"
    private const val DEFAULT_USER_TWEETS = "E3opETHurmVJflFsUBVuUQ"

    /** FXTwitter 兼容 API 主机（2026-11-21 云控）：下载/元数据/升级器的 API_BASE 主机部分。 */
    private val DEFAULT_FX_HOSTS = listOf("https://api.fxtwitter.com")

    /** Bluesky 公共 AppView 根地址（2026-11-21 云控）：订阅检测的 xrpc 调用前缀。 */
    private const val DEFAULT_BSKY_ENDPOINT = "https://public.api.bsky.app"

    /**
     * Bluesky 媒体直下主机替换列表（2026-11-28 云控）：下载链路对 AppView 返回的媒体 URL
     * （图片 cdn.bsky.app / 视频 PDS blob）主机不可达时按序替换主机重试。
     * 默认空 = 原样使用返回 URL（bsky.social 生态当前正常）；上游改 CDN/PDS 域名时
     * 改仓库清单即全体切换，无需发版。
     */
    private val DEFAULT_BSKY_MEDIA_HOSTS = emptyList<String>()

    // ============ 域后缀白名单（2026-11-28 P1-3 加固：云控只可换白名单内主机）============

    /**
     * 域后缀白名单基准（内置常量）：fxHosts 只接受 fxtwitter.com 系主机。
     * 清单被篡改时推送任意 https 主机重定向全体解析通道的攻击面被关闭——
     * 云控热更能力保留：`allowedHostSuffixes` 字段可扩展白名单（新后缀由清单下发）。
     */
    private val DEFAULT_ALLOWED_FX_SUFFIXES = listOf("fxtwitter.com")

    /** bskyEndpoint 白名单基准：仅 *.bsky.app（公共 AppView 官方域）。 */
    private val DEFAULT_ALLOWED_BSKY_SUFFIXES = listOf("bsky.app")

    /** bskyMediaHosts 白名单基准：媒体主机替换目标限于 bsky.app / bsky.social 生态域。 */
    private val DEFAULT_ALLOWED_BSKY_MEDIA_SUFFIXES = listOf("bsky.app", "bsky.social")

    /** 远程 manifest（queryId 热更新源）：仓库 main 分支根目录。 */
    private const val MANIFEST_URL =
        "https://raw.githubusercontent.com/Sdhop-let/Edqiu-Downloader/main/x_api_manifest.json"

    /** X queryId 的默认上限；maybeQuietUpgrade 还会对含云控字段的 manifest 加 2 分钟短 TTL。 */
    private const val MANIFEST_TTL_MS = 7L * 24 * 3600 * 1000

    /** 产品云控配置独立短 TTL：后台编辑后最迟数分钟内自动触达。 */
    const val CLOUD_CONFIG_TTL_MS = 2L * 60 * 1000

    /**
     * 云控配置文件（2026-11-29 新建，仓库 main 分支根目录）：作者云端策略面板——
     * 强制更新开关/门槛/文案（forceUpdate）+ 自定义功能开关（flags）。
     * 与 x_api_manifest.json 职责分离：本文件 = 产品策略（作者在 GitHub 上布置云控内容），
     * 旧清单 = X API 接口细节；两者独立拉取、独立校验、互不影响（任一失败/校验不过不连带）。
     * 生效语义：本文件一旦成功落盘（cloudConfigAt > 0），强制更新策略以本文件为权威，
     * 旧清单 minVersionCode 退化为「从未拉到过云控配置」客户端的回退值。
     */
    private const val CLOUD_CONFIG_URL =
        "https://raw.githubusercontent.com/Sdhop-let/Edqiu-Downloader/main/cloud_config.json"

    /** gh-proxy 镜像前缀：raw.githubusercontent.com 直连被墙时的无代理通道（AppUpdateService 同款，已真机验证）。 */
    private const val GHPROXY_PREFIX = "https://gh-proxy.com/"

    private const val UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    // ==================== 通道、错误与查询结果 ====================

    sealed interface Channel {
        /** guest 通道：免登录。 */
        data class Guest(val token: String) : Channel

        /** cookie 通道：用户登录态。 */
        data class Cookie(val authToken: String, val ct0: String) : Channel
    }

    /** 面向用户分类的失败原因；文案组装在 [XTimelineDetector]。 */
    enum class XApiError {
        /** 未配置代理（X 国内不可直连）。 */
        NO_PROXY,

        /** 代理延迟过高/无响应。 */
        PROXY_TIMEOUT,

        /** 代理不可达（连接被拒/域名解析失败）。 */
        PROXY_UNREACHABLE,

        /** X 限流（429）。 */
        RATE_LIMITED,

        /** cookie 通道认证失效（401/403，auth_token 过期）。 */
        AUTH_EXPIRED,

        /** queryId 陈旧且静默轮换失败（manifest 拉取失败或新 ID 仍失效）。 */
        STALE_QUERY_ID,

        /** 账号对当前通道不可见（游客降级/不存在/冻结）。 */
        ACCOUNT_UNAVAILABLE,

        /** 响应结构异常（X 改版）。 */
        MALFORMED_RESPONSE,

        /** 其他网络错误。 */
        NETWORK,
    }

    class XApiException(val error: XApiError, detail: String?) : Exception(detail ?: error.name)

    /** UserTweets 解析出的单条推文（ID + 原始时间串）。 */
    data class XTimelineTweet(val id: String, val createdAtRaw: String?, val authorHandle: String? = null)

    // ==================== 查询入口 ====================

    /** 激活 guest token（每次轮询新鲜激活，几分钟级时效，调用极轻）。 */
    fun activateGuest(proxyUrl: String?): Result<String> = runCatching {
        val request = Request.Builder()
            .url("https://api.x.com/1.1/guest/activate.json")
            .header("Authorization", "Bearer ${bearer()}")
            .header("User-Agent", UA)
            .post(ByteArray(0).toRequestBody(null))
            .build()
        val body = execute(request, proxyUrl)
        val token = body.optString("guest_token")
        if (token.isBlank()) throw XApiException(XApiError.MALFORMED_RESPONSE, "guest_token 缺失")
        token
    }

    /** UserByScreenName：screenName → rest_id（userId）。 */
    fun userByScreenName(
        screenName: String,
        channel: Channel,
        proxyUrl: String?,
    ): Result<Long> =
        graphql("UserByScreenName", JSONObject().put("screen_name", screenName), channel, proxyUrl)
            .mapCatching { body ->
                val result = body.optJSONObject("data")?.optJSONObject("user")?.optJSONObject("result")
                    ?: throw XApiException(XApiError.ACCOUNT_UNAVAILABLE, "@$screenName 对当前通道不可见")
                decodeRestId(result.optString("id"))
                    ?: throw XApiException(XApiError.MALFORMED_RESPONSE, "rest_id 解析失败")
            }

    /**
     * UserTweets：拿时间线（count 条，含置顶）。
     * @return 推文列表（保持接口返回顺序；新鲜度由调用方按 createdAtRaw 判断）。
     */
    fun userTweets(
        userId: Long,
        count: Int,
        channel: Channel,
        proxyUrl: String?,
    ): Result<List<XTimelineTweet>> =
        graphql(
            operation = "UserTweets",
            variables = JSONObject()
                .put("userId", userId.toString())
                .put("count", count)
                .put("includePromotedContent", false)
                .put("withQuickPromoteEligibilityTweetFields", true)
                .put("withVoice", true),
            channel = channel,
            proxyUrl = proxyUrl,
        ).mapCatching { body -> parseUserTweets(body) }

    // ==================== GraphQL 传输 + queryId 轮换 ====================

    /**
     * 执行一次 GraphQL 查询；queryId 陈旧时静默刷新 manifest 并重试一次，仍失败抛
     * [XApiException] error=[XApiError.STALE_QUERY_ID]。
     */
    private fun graphql(
        operation: String,
        variables: JSONObject,
        channel: Channel,
        proxyUrl: String?,
    ): Result<JSONObject> {
        val firstQid = queryId(operation)
        val first = tryGet(operation, variables, channel, proxyUrl, firstQid)
        if (first.isSuccess) return first
        val firstErr = first.exceptionOrNull()
        // 仅陈旧签名值得花一次 manifest 请求；网络/限流/认证类失败直接上交
        if (firstErr !is XApiException || firstErr.error != XApiError.STALE_QUERY_ID) {
            return first
        }
        if (!refreshManifest(proxyUrl)) return first
        val rotated = queryId(operation)
        if (rotated == firstQid) return first
        return tryGet(operation, variables, channel, proxyUrl, rotated)
    }

    private fun tryGet(
        operation: String,
        variables: JSONObject,
        channel: Channel,
        proxyUrl: String?,
        queryId: String,
    ): Result<JSONObject> {
        val url = "https://x.com/i/api/graphql/$queryId/$operation" +
            "?variables=${java.net.URLEncoder.encode(variables.toString(), "UTF-8")}"
        val builder = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${bearer()}")
            .header("User-Agent", UA)
            .header("x-twitter-active-user", "yes")
        when (channel) {
            is Channel.Guest -> builder.header("x-guest-token", channel.token)
            is Channel.Cookie -> {
                builder.header("Cookie", "auth_token=${channel.authToken}; ct0=${channel.ct0}")
                builder.header("x-csrf-token", channel.ct0)
                builder.header("x-twitter-auth-type", "OAuth2Session")
            }
        }
        val request = builder.build()
        return runCatching { execute(request, proxyUrl) }
    }

    /** 统一 execute + 错误归类。 */
    private fun execute(request: Request, proxyUrl: String?): JSONObject {
        // 2026-11-07 审计修复：共享连接池——旧实现每请求新建 OkHttpClient，
        // TLS 握手/连接池全部不复用（WebDavEngine 已示范 newBuilder 模式）
        val client = clientFor(proxyUrl)
        try {
            client.newCall(request).execute().use { response ->
                val bodyText = runCatching { response.body?.string() }.getOrNull().orEmpty()
                if (response.code == 401 || response.code == 403) {
                    throw XApiException(XApiError.AUTH_EXPIRED, "HTTP ${response.code}")
                }
                if (response.code == 429) {
                    throw XApiException(XApiError.RATE_LIMITED, "HTTP 429")
                }
                if (!response.isSuccessful) {
                    throw XApiException(XApiError.MALFORMED_RESPONSE, "HTTP ${response.code}")
                }
                val trimmed = bodyText.trimStart()
                if (!trimmed.startsWith("{")) {
                    // X 风控页（HTML）/ 空响应：无法区分 queryId 失效与风控，按陈旧处理触发一次轮换
                    throw XApiException(XApiError.STALE_QUERY_ID, "非 JSON: ${trimmed.take(80)}")
                }
                val json = runCatching { JSONObject(bodyText) }.getOrElse {
                    throw XApiException(XApiError.MALFORMED_RESPONSE, "JSON 解析失败")
                }
                val errors = json.optJSONArray("errors")
                if (errors != null && errors.length() > 0) {
                    val first = errors.optJSONObject(0)
                    val msg = first?.optString("message").orEmpty()
                    val code = first?.optInt("code", 0)
                    val looksStale = msg.contains("query: not found", true) ||
                        msg.contains("Invalid query", true) ||
                        code == 34 || code == 32
                    if (looksStale) {
                        throw XApiException(XApiError.STALE_QUERY_ID, msg)
                    }
                }
                if (!json.has("data")) {
                    throw XApiException(XApiError.MALFORMED_RESPONSE, "响应无 data 字段")
                }
                return json
            }
        } catch (e: java.net.SocketTimeoutException) {
            throw XApiException(
                if (proxyUrl != null) XApiError.PROXY_TIMEOUT else XApiError.NETWORK,
                "read timeout",
            )
        } catch (e: java.net.UnknownHostException) {
            throw XApiException(
                if (proxyUrl != null) XApiError.PROXY_UNREACHABLE else XApiError.NO_PROXY,
                "unknown host",
            )
        } catch (e: java.net.ConnectException) {
            throw XApiException(
                if (proxyUrl != null) XApiError.PROXY_UNREACHABLE else XApiError.NO_PROXY,
                e.message,
            )
        } catch (e: java.io.IOException) {
            throw XApiException(XApiError.NETWORK, e.message)
        }
    }

    // ==================== 解析 ====================

    private fun parseUserTweets(body: JSONObject): List<XTimelineTweet> {
        val user = body.optJSONObject("data")?.optJSONObject("user")?.optJSONObject("result")
            ?: throw XApiException(XApiError.ACCOUNT_UNAVAILABLE, "user.result 缺失")
        val timeline = user.optJSONObject("timeline")?.optJSONObject("timeline")
            ?: throw XApiException(XApiError.ACCOUNT_UNAVAILABLE, "timeline 缺失")
        val out = mutableListOf<XTimelineTweet>()
        // 注意：Android org.json.JSONArray 不可 for-in（无 iterator()），按索引遍历
        val instructions = timeline.optJSONArray("instructions") ?: JSONArray()
        for (i in 0 until instructions.length()) {
            val instruction = instructions.optJSONObject(i) ?: continue
            val entries = instruction.optJSONArray("entries") ?: continue
            for (j in 0 until entries.length()) {
                val entry = entries.optJSONObject(j) ?: continue
                val item = entry.optJSONObject("content")?.optJSONObject("itemContent") ?: continue
                if (item.optString("__typename") != "TimelineTweet") continue
                val result = item.optJSONObject("tweet_results")?.optJSONObject("result") ?: continue
                val tweet = result.optJSONObject("tweet") ?: result // TweetWithVisibilityResults 包装
                if (tweet.optString("__typename") != "Tweet") continue
                // 2026-11-07 审计修复：rest_id 可能是 Base64("User:44196397") 编码形态
                // （本文件 UserByScreenName 已做解码、注释明确两种编码）——旧实现取原文，
                // 编码形态下去重键 takeWhile{isDigit} 得空串被静默 continue，订阅整体失效
                val id = decodeRestId(tweet.optString("rest_id"))?.toString() ?: continue
                // 2026-10-24 订阅污染修复：提取推文作者 handle——UserTweets 时间线含转推/引推，
                // 其作者是别人（原创者）；订阅语义=只收订阅作者本人的作品，调用方据此过滤。
                // 结构缺失（字段裁剪的响应）时置 null，调用方保守放行不误杀
                val authorHandle = tweet.optJSONObject("core")
                    ?.optJSONObject("user_results")
                    ?.optJSONObject("result")
                    ?.optJSONObject("legacy")
                    ?.optString("screen_name")
                    ?.takeIf { it.isNotBlank() && it != "null" }
                out += XTimelineTweet(id = id, tweet.optJSONObject("legacy")?.optString("created_at"), authorHandle)
            }
        }
        if (out.isEmpty()) {
            throw XApiException(XApiError.ACCOUNT_UNAVAILABLE, "时间线为空")
        }
        return out
    }

    /** X rest_id 两种编码：纯数字，或 Base64("User:44196397")。 */
    private fun decodeRestId(raw: String): Long? {
        if (raw.isBlank()) return null
        raw.toLongOrNull()?.let { return it }
        return runCatching {
            val decoded = String(android.util.Base64.decode(raw, android.util.Base64.DEFAULT))
            decoded.substringAfterLast(':').toLongOrNull()
        }.getOrNull()
    }

    /**
     * 共享基础客户端 + 按请求派生（连接池/线程池复用，代理参数动态下传即时生效）。
     */
    private val baseClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8L, TimeUnit.SECONDS)
            .readTimeout(20L, TimeUnit.SECONDS)
            .build()
    }

    private fun clientFor(proxyUrl: String?): OkHttpClient =
        if (proxyUrl == null) {
            baseClient
        } else {
            baseClient.newBuilder()
                .connectTimeout(12L, TimeUnit.SECONDS)
                .proxy(toJavaProxy(proxyUrl))
                .build()
        }

    // ==================== manifest 静默轮换 ====================

    /** OkHttp 单次 GET（2xx 返回正文，否则抛错由调用方回落镜像）。 */
    private fun fetchViaOkhttp(url: String, proxyUrl: String?): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", UA)
            .header("Cache-Control", "no-cache, no-store")
            .header("Pragma", "no-cache")
            .build()
        val client = baseClient.newBuilder()
            .connectTimeout(10L, TimeUnit.SECONDS)
            .readTimeout(15L, TimeUnit.SECONDS)
            .apply { proxyUrl?.let { u -> proxy(toJavaProxy(u)) } }
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IllegalStateException("HTTP ${response.code}")
            return response.body?.string().orEmpty()
        }
    }

    /**
     * 云控双通道拉取（2026-11-29 触达修复）：① 直连 / 用户代理；② gh-proxy 镜像前缀
     * （无代理国内可达，AppUpdateService 同款已验证）。镜像响应同样过调用方全部形状校验，
     * 篡改/垃圾值不落盘。此前 manifest 只走代理通道，无代理用户收不到公告/强更门槛。
     * @return 正文；两通道均失败 null（调用方按"未更新"处理，保留原值）。
     */
    private fun fetchRawWithMirror(url: String, proxyUrl: String?): String? {
        try {
            return fetchViaOkhttp(url, proxyUrl)
        } catch (e: Exception) {
            Log.w(TAG, "云控主通道失败，回落镜像：${e.message}")
        }
        return try {
            fetchViaOkhttp(GHPROXY_PREFIX + url, null)
        } catch (e: Exception) {
            Log.w(TAG, "云控镜像通道失败：${e.message}")
            null
        }
    }

    /**
     * 拉取远程 manifest 热更新 queryId/bearer/FX 主机/Bluesky 端点并落 SharedPreferences。
     * 2026-11-29：拉取改走 [fetchRawWithMirror] 双通道（无代理用户也可触达）。
     * @return true = 配置已更新（调用方可重试原查询）。
     */
    fun refreshManifest(proxyUrl: String?): Boolean = runCatching {
        val json = JSONObject(fetchRawWithMirror(MANIFEST_URL, proxyUrl) ?: return false)
        val ids = json.optJSONObject("queryIds") ?: return false
        val userByScreenName = ids.optString("userByScreenName").ifBlank { return false }
        val userTweets = ids.optString("userTweets").ifBlank { return false }
        // 2026-11-07 审计修复：格式白名单校验——旧实现只查非空，垃圾值会覆盖内置
        // 可用默认值且刷新 manifest TTL（当前云控轮询上限 2 分钟）
        val qidShape = Regex("^[A-Za-z0-9_-]{10,}$")
        if (!qidShape.matches(userByScreenName) || !qidShape.matches(userTweets)) {
            Log.w(TAG, "manifest 校验失败（queryId 形状异常），放弃写入：$userByScreenName / $userTweets")
            return false
        }
        // E-0.1.3 云控加密：enc1: 前缀值先解密为明文（失败/空白回落 DEFAULT_BEARER），
        // 旧明文值兼容；解密后的明文再过形状校验（enc1 密文含冒号/base64 不匹配 bearer 形状）
        val bearer = CloudGateSupport.resolveBearer(json.optString("bearer"), DEFAULT_BEARER)
        if (bearer != DEFAULT_BEARER && !Regex("^[A-Za-z0-9%_-]{30,}$").matches(bearer)) {
            Log.w(TAG, "manifest 校验失败（bearer 形状异常），放弃写入")
            return false
        }
        // 显式 WebDAV 列表若无效，不能只刷新 manifestAt 而留下旧列表并延后重试。
        val webDavOverrides = if (json.has("webdavPresets")) {
            validWebdavPresets(json.optJSONArray("webdavPresets")) ?: run {
                Log.w(TAG, "manifest WebDAV 预设校验失败，保留旧缓存且不刷新 TTL")
                return false
            }
        } else null
        prefs().edit()
            .putString("bearer", bearer)
            .putString("qid_userByScreenName", userByScreenName)
            .putString("qid_userTweets", userTweets)
            .putLong("manifestAt", System.currentTimeMillis())
            .apply()
        // 2026-11-21 云控扩展：FX 主机列表 + Bluesky 端点（可选字段——清单缺省或
        // 校验不过时保留原值，绝不清空回默认，防误伤已切换的实例）
        // 2026-11-28 P1-3 加固：主机额外受域后缀白名单约束（内置基准 +
        // 清单 allowedHostSuffixes 云控扩展），白名单外主机整体拒绝（保留原值）
        val cloudSuffixes = validAllowedHostSuffixes(json.optJSONArray("allowedHostSuffixes"))
        validFxHosts(
            json.optJSONArray("fxHosts"),
            DEFAULT_ALLOWED_FX_SUFFIXES + cloudSuffixes.orEmpty()
        )?.let { hosts ->
            prefs().edit().putString("fxHosts", hosts.joinToString("\n")).apply()
        }
        validBskyEndpoint(
            json.optString("bskyEndpoint"),
            DEFAULT_ALLOWED_BSKY_SUFFIXES + cloudSuffixes.orEmpty()
        )?.let { endpoint ->
            prefs().edit().putString("bskyEndpoint", endpoint).apply()
        }
        // 2026-11-28 云控扩展：Bluesky 媒体直下主机替换列表（可选字段——缺省或校验
        // 不过保留原值；空数组合法 = 显式清空替换行为回直用返回 URL）
        validBskyMediaHosts(
            json.optJSONArray("bskyMediaHosts"),
            DEFAULT_ALLOWED_BSKY_MEDIA_SUFFIXES + cloudSuffixes.orEmpty()
        )?.let { hosts ->
            prefs().edit().putString("bskyMediaHosts", hosts.joinToString("\n")).apply()
        }
        // 2026-11-28 云控扩展：引擎 pinned 哈希（version → sha256），镜像降级下载的
        // 哈希来源（与二进制下载通道分离），缺省或校验不过保留原值
        validEngineHashes(json.optJSONObject("engineHashes"))?.let { map ->
            prefs().edit().putString("engineHashes", JSONObject(map).toString()).apply()
        }
        // WebDAV 列表缺省时保留原值；显式值已在更新时间戳前通过整批校验。
        webDavOverrides?.let { overrides ->
            val arr = org.json.JSONArray()
            overrides.forEach { o ->
                val e = JSONObject().put("id", o.id)
                o.name?.let { e.put("name", it) }
                o.serverUrlTemplate?.let { e.put("serverUrlTemplate", it) }
                o.remotePathTemplate?.let { e.put("remotePathTemplate", it) }
                o.description?.let { e.put("description", it) }
                o.needsMembership?.let { e.put("needsMembership", it) }
                arr.put(e)
            }
            prefs().edit().putString("webdavPresets", arr.toString()).apply()
        }
        validAnnouncements(json.optJSONArray("announcements"))?.let { list ->
            prefs().edit().putString("announcements", announcementsToJson(list)).apply()
        }
        // E-0.1.3 强制更新云控：minVersionCode > 当前 versionCode 时启动全屏更新拦截
        // （清单缺省该字段 → optInt=0 → 落 0 = 不强制；形状兜底 0..999_999）
        // 2026-11-29：E-0.1.4 起强更策略以 cloud_config.json 为权威，本字段退化为回退值
        json.optInt("minVersionCode", 0).takeIf { it in 0..999_999 }?.let { minV ->
            prefs().edit().putInt("forceMinVersionCode", minV).apply()
        }
        cloudControlRevisionState.value += 1L
        Log.i(TAG, "manifest 已热更新：$userByScreenName / $userTweets")
        true
    }.getOrElse {
        Log.w(TAG, "manifest 拉取失败：${it.message}")
        false
    }

    /**
     * 拉取云控配置文件（cloud_config.json，2026-11-29 新建）：作者云端策略面板——
     * 强制更新开关/门槛/文案（forceUpdate）+ 自定义功能开关（flags）。
     * 与 [refreshManifest] 相互独立：本文件拉取/校验失败不影响 queryId 保鲜，反之亦然；
     * 校验沿用「白名单形状 + 非法整体拒绝（保留原值）」约定，镜像通道响应同过校验。
     * 可选字段语义：forceUpdate / flags 缺省 → 不动对应落盘值（只刷新 cloudConfigAt 时间戳）。
     * @return true = 配置已更新。
     */
    fun refreshCloudConfig(proxyUrl: String?): Boolean = runCatching {
        val json = JSONObject(fetchRawWithMirror(CLOUD_CONFIG_URL, proxyUrl) ?: return false)
        if (json.optInt("schema", 0) != 1) {
            Log.w(TAG, "cloud_config 校验失败（schema 非 1），放弃写入")
            return false
        }
        // 可选字段缺省时保持旧值；显式给出的非法字段视为整份配置失败，不能只刷新 TTL。
        val forceUpdate = if (json.has("forceUpdate")) {
            validForceUpdate(json.optJSONObject("forceUpdate")) ?: run {
                Log.w(TAG, "cloud_config forceUpdate 校验失败，保留旧缓存且不刷新 TTL")
                return false
            }
        } else null
        val flags = if (json.has("flags")) {
            validFlags(json.optJSONObject("flags")) ?: run {
                Log.w(TAG, "cloud_config flags 校验失败，保留旧缓存且不刷新 TTL")
                return false
            }
        } else null
        val editor = prefs().edit()
        forceUpdate?.let { f ->
            editor.putBoolean("cloudForceEnabled", f.enabled)
                .putInt("cloudForceMinVersionCode", f.minVersionCode)
                .putString("cloudForceTitle", f.title.orEmpty())
                .putString("cloudForceMessage", f.message.orEmpty())
        }
        flags?.let { editor.putString("cloudFlags", JSONObject(it).toString()) }
        editor.putLong("cloudConfigAt", System.currentTimeMillis()).apply()
        cloudControlRevisionState.value += 1L
        Log.i(TAG, "cloud_config 已热更新")
        true
    }.getOrElse {
        Log.w(TAG, "cloud_config 拉取失败：${it.message}")
        false
    }

    /**
     * 按文件各自的成功时间戳决定是否刷新：manifest 维持 queryId/公告的较长 TTL，
     * cloud_config 使用独立短 TTL，任一文件失败都不会用另一个文件的时间戳压住重试。
     * 前台启动/恢复、订阅轮询和下载器都可调用；用户主动刷新使用 refreshCloudControlsNow 绕过 TTL。
     */
    fun maybeQuietUpgrade(proxyUrl: String?, ttlMs: Long = MANIFEST_TTL_MS) {
        synchronized(cloudRefreshLock) {
            val prefs = prefs()
            val now = System.currentTimeMillis()
            val announceTtl = if (prefs.getString("announcements", null).isNullOrBlank()) {
                60L * 60_000L // 未收到过公告：新公告一小时内触达
            } else {
                24L * 3600 * 1000 // 已有公告缓存：公告天级保鲜
            }
            // manifest 同时承载 webdavPresets 等服务商配置，因此也受 2 分钟云控刷新上限约束。
            val plan = automaticCloudRefreshPlan(
                nowMs = now,
                manifestAtMs = prefs.getLong("manifestAt", 0L),
                cloudConfigAtMs = prefs.getLong("cloudConfigAt", 0L),
                callerTtlMs = ttlMs,
                announcementTtlMs = announceTtl,
            )
            // Apply policy config first so a fresh legacy manifest cannot briefly outrank its policy.
            if (plan.refreshCloudConfig) refreshCloudConfig(proxyUrl)
            if (plan.refreshManifest) refreshManifest(proxyUrl)
        }
    }

    /** User-requested refresh bypasses all TTLs and fetches both independently cached cloud files. */
    fun refreshCloudControlsNow(proxyUrl: String?): CloudControlRefreshResult = synchronized(cloudRefreshLock) {
        val cloudConfigUpdated = refreshCloudConfig(proxyUrl)
        val manifestUpdated = refreshManifest(proxyUrl)
        CloudControlRefreshResult(manifestUpdated, cloudConfigUpdated)
    }

    fun lastCloudControlRefreshAt(): Long = runCatching {
        maxOf(prefs().getLong("manifestAt", 0L), prefs().getLong("cloudConfigAt", 0L))
    }.getOrDefault(0L)

    // ==================== 配置存取 ====================

    @Volatile
    private var cachedPrefs: SharedPreferences? = null

    /** 进程启动时装配一次（AppContainer.init 调用）。 */
    fun init(context: Context) {
        if (cachedPrefs == null) {
            synchronized(this) {
                if (cachedPrefs == null) {
                    cachedPrefs = context.applicationContext
                        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                }
            }
        }
    }

    private fun prefs(): SharedPreferences = cachedPrefs
        ?: throw IllegalStateException("XApiClient.init(context) 未调用")

    private fun bearer(): String =
        prefs().getString("bearer", null)?.ifBlank { null } ?: DEFAULT_BEARER

    /** 云控强制更新门槛（versionCode，0=未启用；无 init 安全读取 0）——旧清单回退值。 */
    fun forceUpdateMinVersionCode(): Int = runCatching { prefs().getInt("forceMinVersionCode", 0) }.getOrDefault(0)

    /** 强更生效策略：门槛（0=不拦截）+ 可选自定义标题/文案（null = 用内置文案）。 */
    data class ForceGate(val minVersionCode: Int, val title: String?, val message: String?)

    /**
     * 强制更新生效门槛（2026-11-29，[CloudGateSupport.effectiveForceMinVersionCode] 合并语义）：
     * - cloud_config.json 已成功落盘（cloudConfigAt > 0）→ 以其 forceUpdate 为权威
     *   （enabled=false 或门槛 0 → 0 = 关闭，作者可云控关闭强更）；
     * - 从未落盘（E-0.1.3 存量 / 首装还没拉到）→ 回退旧清单 minVersionCode，行为与 E-0.1.3 一致。
     * 无 init 安全读取（首装 0 = 不拦截，走正常首启流程）。
     */
    fun forceUpdateGate(): ForceGate = runCatching {
        val cloudFetched = prefs().getLong("cloudConfigAt", 0L) > 0L
        if (!cloudFetched) return ForceGate(forceUpdateMinVersionCode(), null, null)
        val enabled = prefs().getBoolean("cloudForceEnabled", true)
        val min = prefs().getInt("cloudForceMinVersionCode", 0)
        val minCode = CloudGateSupport.effectiveForceMinVersionCode(
            cloudFetched = true,
            cloudEnabled = enabled,
            cloudMinVersionCode = min,
            legacyMinVersionCode = forceUpdateMinVersionCode(),
        )
        val title = prefs().getString("cloudForceTitle", null)?.takeIf { it.isNotBlank() }
        val message = prefs().getString("cloudForceMessage", null)?.takeIf { it.isNotBlank() }
        ForceGate(minCode, title, message)
    }.getOrDefault(ForceGate(0, null, null))

    // ==================== 云控 flags（作者自定义开关，2026-11-29） ====================

    /** flags 落盘 JSON 安全解析（无 init 安全读取为空）。 */
    private fun cloudFlagsSafe(): Map<String, Any> = runCatching {
        val raw = prefs().getString("cloudFlags", null) ?: return emptyMap()
        val o = JSONObject(raw)
        val out = mutableMapOf<String, Any>()
        val keys = o.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = o.opt(k) ?: continue
            out[k] = v
        }
        out
    }.getOrDefault(emptyMap())

    /** 云控布尔开关（作者 flags 下发，未配置/类型不符回落 default）。 */
    fun cloudFlagBoolean(name: String, default: Boolean): Boolean =
        cloudFlagBooleanValue(cloudFlagsSafe(), name, default)

    /** Pure typed lookup shared by feature consumers and unit tests. */
    internal fun cloudFlagBooleanValue(flags: Map<String, Any>, name: String, default: Boolean): Boolean =
        flags[name] as? Boolean ?: default

    /** 云控整数开关（作者 flags 下发，未配置/类型不符回落 default）。 */
    fun cloudFlagInt(name: String, default: Int): Int =
        (cloudFlagsSafe()[name] as? Number)?.toInt() ?: default

    /** 云控文本开关（作者 flags 下发，未配置返回 null）。 */
    fun cloudFlagString(name: String): String? =
        cloudFlagsSafe()[name] as? String

    // ==================== 云控端点存取（2026-11-21） ====================

    /** 云控白名单扩展（allowedHostSuffixes 落盘值，无 init 安全读取为空）。 */
    private fun cloudSuffixesSafe(context: Context?): List<String> = runCatching {
        context?.applicationContext
            ?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            ?.getString("allowedHostSuffixes", null)
            ?.split('\n')?.map { it.trim() }?.filter { it.isNotBlank() }
    }.getOrNull().orEmpty()

    /** 云控白名单扩展（init 装配后读取；未装配回空 = 仅内置基准）。 */
    private fun cloudSuffixes(): List<String> = runCatching {
        prefs().getString("allowedHostSuffixes", null)
            ?.split('\n')?.map { it.trim() }?.filter { it.isNotBlank() }
    }.getOrNull().orEmpty()

    /**
     * FXTwitter 兼容 API 主机列表（云控）：下载引擎一 / 元数据 / 画质升级按序回退。
     * 清单 `fxHosts` 校验通过后写入（`\n` 连接），未写入或为空回退内置默认。
     * 2026-11-28 P1-3：读取时按域后缀白名单过滤——旧版本可能已写入越权主机，
     * 白名单外条目直接剔除（全被剔除回退内置默认，绝不用越权主机发请求）。
     */
    fun fxHosts(): List<String> {
        val stored = prefs().getString("fxHosts", null)?.split('\n')
            ?.map { it.trim() }?.filter { it.isNotBlank() }
            ?.takeIf { it.isNotEmpty() }
            ?: return DEFAULT_FX_HOSTS
        val allowed = DEFAULT_ALLOWED_FX_SUFFIXES + cloudSuffixes()
        return stored.filter { hostMatchesSuffixes(it, allowed) }.ifEmpty { DEFAULT_FX_HOSTS }
    }

    /**
     * Bluesky 公共 AppView 根地址（云控）：清单 `bskyEndpoint` 校验通过后写入。
     * 读取同样过白名单（默认 *.bsky.app）——越权存值回退内置默认。
     */
    fun bskyEndpoint(): String {
        val stored = prefs().getString("bskyEndpoint", null)?.ifBlank { null } ?: return DEFAULT_BSKY_ENDPOINT
        val allowed = DEFAULT_ALLOWED_BSKY_SUFFIXES + cloudSuffixes()
        return stored.takeIf { hostMatchesSuffixes(it, allowed) } ?: DEFAULT_BSKY_ENDPOINT
    }

    /**
     * Bluesky 媒体直下主机替换列表（云控，2026-11-28）：清单 `bskyMediaHosts` 校验通过后
     * 写入（`\n` 连接）。空 = 媒体 URL 原样下载（默认）。读取过白名单
     * （bsky.app/bsky.social 生态域），越权条目剔除。
     */
    fun bskyMediaHosts(): List<String> {
        val stored = prefs().getString("bskyMediaHosts", null)?.split('\n')
            ?.map { it.trim() }?.filter { it.isNotBlank() }
            ?.takeIf { it.isNotEmpty() }
            ?: return DEFAULT_BSKY_MEDIA_HOSTS
        val allowed = DEFAULT_ALLOWED_BSKY_MEDIA_SUFFIXES + cloudSuffixes()
        return stored.filter { hostMatchesSuffixes(it, allowed) }
    }

    /**
     * 云控 pinned 引擎哈希（安全读取，无需 init 装配）：x_api_manifest.json
     * `engineHashes` 落盘值（version → sha256 小写 hex）。YtdlpEngineUpdater 镜像
     * 降级下载的哈希来源（与二进制下载通道分离）。
     */
    fun engineHashesSafe(context: Context?): Map<String, String> = runCatching {
        val raw = context?.applicationContext
            ?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            ?.getString("engineHashes", null) ?: return@runCatching emptyMap()
        val obj = JSONObject(raw)
        val out = mutableMapOf<String, String>()
        for (key in obj.keys()) {
            val v = obj.optString(key).trim()
            if (key.isNotBlank() && Regex("^[0-9a-fA-F]{64}$").matches(v)) {
                out[key] = v.lowercase()
            }
        }
        out
    }.getOrDefault(emptyMap())

    /**
     * FXTwitter 探针主机（代理测试用，无需 init 装配的轻量读取）：
     * 优先云控主机（过白名单），装配未完成时回退内置默认。
     */
    fun fxProbeHost(context: Context?): String {
        val stored = context?.applicationContext
            ?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            ?.getString("fxHosts", null)
            ?.split('\n')?.map { it.trim() }?.filter { it.isNotBlank() }
        val allowed = DEFAULT_ALLOWED_FX_SUFFIXES + cloudSuffixesSafe(context)
        return stored?.firstOrNull { hostMatchesSuffixes(it, allowed) }
            ?: DEFAULT_FX_HOSTS.first()
    }

    /**
     * 域后缀匹配（纯函数，可单测）：url 主机（剥端口、大小写归一）恰等后缀或以其
     * `.后缀` 结尾。`api.fxtwitter.com` 命中 `fxtwitter.com`；`eviltwitter.com`、
     * `fxtwitter.com.evil.com` 不命中（后缀必须整段匹配）。
     */
    internal fun hostMatchesSuffixes(url: String, suffixes: List<String>): Boolean {
        val host = url.substringAfter("://").substringBefore('/')
            .substringBefore(':').trim().lowercase()
        if (host.isEmpty()) return false
        return suffixes.any { s ->
            val suffix = s.trim().lowercase()
            suffix.isNotEmpty() && (host == suffix || host.endsWith(".$suffix"))
        }
    }

    /**
     * 云控白名单扩展校验（纯函数，可单测）：每条为合法域后缀（点分标签，字母数字与
     * 连字符，无 scheme/端口/路径/通配符），1-20 条，统一归一为小写。
     * 缺失/空数组/任何一条非法 → null（不扩展白名单，保留已存扩展）。
     */
    internal fun validAllowedHostSuffixes(raw: org.json.JSONArray?): List<String>? {
        raw ?: return null
        if (raw.length() == 0) return null
        if (raw.length() > 20) return null
        val label = Regex("[a-z0-9]([a-z0-9-]*[a-z0-9])?")
        val shape = Regex("^$label(\\.$label)+$")
        val out = (0 until raw.length()).mapNotNull { raw.optString(it).ifBlank { null } }
        if (out.isEmpty()) return null
        return out.takeIf { list -> list.all { shape.matches(it.trim().lowercase()) } }
            ?.map { it.trim().lowercase() }
    }

    /**
     * fxHosts 白名单校验（纯函数，可单测）：https 主机形态（可选端口）+ **域后缀白名单**
     * （内置 fxtwitter.com 基准 + 云控 allowedHostSuffixes 扩展），1-5 条。
     * 条目缺失/非法/越权主机整体返回 null（保留原值，不清空回默认）。
     */
    internal fun validFxHosts(
        raw: org.json.JSONArray?,
        allowedSuffixes: List<String> = DEFAULT_ALLOWED_FX_SUFFIXES,
    ): List<String>? {
        raw ?: return null
        if (raw.length() == 0) return null
        val shape = Regex("^https://[A-Za-z0-9.-]+(:\\d{1,5})?$")
        val hosts = (0 until raw.length()).mapNotNull { raw.optString(it).ifBlank { null } }
        if (hosts.isEmpty() || hosts.size > 5) return null
        return hosts.takeIf { list ->
            list.all { shape.matches(it) && hostMatchesSuffixes(it, allowedSuffixes) }
        }
    }

    /**
     * bskyEndpoint 白名单校验（纯函数，可单测）：https 主机形态（可选端口）+
     * 域后缀白名单（默认仅 *.bsky.app），非法/越权返回 null。
     */
    internal fun validBskyEndpoint(
        raw: String?,
        allowedSuffixes: List<String> = DEFAULT_ALLOWED_BSKY_SUFFIXES,
    ): String? {
        val s = raw?.trim().takeIf { !it.isNullOrBlank() } ?: return null
        val shape = Regex("^https://[A-Za-z0-9.-]+(:\\d{1,5})?$")
        return s.takeIf { shape.matches(it) && hostMatchesSuffixes(it, allowedSuffixes) }
    }

    /**
     * bskyMediaHosts 白名单校验（纯函数，可单测）：与 [validFxHosts] 同形状
     * （https 主机 + 可选端口 + 域后缀白名单，基准 bsky.app/bsky.social），非法整体
     * null（保留原值）。与 fxHosts 语义差异：条目是媒体 URL 的主机**替换目标**，
     * 非 API 实例。
     */
    internal fun validBskyMediaHosts(
        raw: org.json.JSONArray?,
        allowedSuffixes: List<String> = DEFAULT_ALLOWED_BSKY_MEDIA_SUFFIXES,
    ): List<String>? = validFxHosts(raw, allowedSuffixes)

    /**
     * 引擎 pinned 哈希校验（纯函数，可单测）：version → sha256，version 形态宽松
     * （字母数字._-，≤64 字符——作查找键无注入面），hash 须 64 位 hex（统一小写），
     * 1-20 条。缺失/空对象/任何一条非法 → null（保留原值）。
     */
    internal fun validEngineHashes(raw: org.json.JSONObject?): Map<String, String>? {
        raw ?: return null
        if (raw.length() == 0) return null
        if (raw.length() > 20) return null
        val verShape = Regex("^[A-Za-z0-9._-]{1,64}$")
        val hashShape = Regex("^[0-9a-fA-F]{64}$")
        val out = mutableMapOf<String, String>()
        for (key in raw.keys()) {
            if (!verShape.matches(key)) return null
            val h = raw.optString(key).trim()
            if (!hashShape.matches(h)) return null
            out[key] = h.lowercase()
        }
        return out
    }

    // ==================== 云控：WebDAV 预设覆盖 + 公告（2026-11-21） ====================

    /**
     * 单条云控 WebDAV 服务商配置。完整清单为唯一服务商来源；每条必须提供名称与 URL 模板，
     * 仅作为表单模板，不执行云端代码。自定义入口由客户端本地固定提供。
     */
    data class CloudWebDavOverride(
        val id: String,
        val name: String?,
        val serverUrlTemplate: String?,
        val remotePathTemplate: String?,
        val description: String?,
        val needsMembership: Boolean?,
    )

    /** 应用内公告条目：收件箱顶部一次性胶囊展示。 */
    data class Announcement(
        val id: String,
        val severity: String,
        val text: String,
        val url: String?,
        val once: Boolean,
        val minApp: Int?,
        val maxApp: Int?,
    )

    /**
     * webdavPresets 完整列表白名单校验：id `^[a-z0-9_]{1,32}$`（不允许 custom）；
     * 每条必须有 name ≤20 与 HTTP(S) server template ≤180，无空白/引号（允许说明占位符）；
     * remote path ≤200，description ≤600，membership 为 bool。最多 20 条，允许空数组清空云控列表。
     * 任一非法则整批拒绝，防止部分应用导致设置表单状态分裂。
     */
    internal fun validWebdavPresets(raw: org.json.JSONArray?): List<CloudWebDavOverride>? {
        raw ?: return null
        // An explicitly empty array clears all cloud-managed providers; the UI still provides the
        // local manual/custom entry. A missing field leaves the cached list untouched.
        if (raw.length() == 0) return emptyList()
        if (raw.length() > 20) return null
        val idShape = Regex("^[a-z0-9_]{1,32}$")
        val tplShape = Regex("^https?://[^\\s\"']{1,180}$")
        val out = mutableListOf<CloudWebDavOverride>()
        val seenIds = mutableSetOf<String>()
        for (i in 0 until raw.length()) {
            val o = raw.optJSONObject(i) ?: return null
            val id = o.optString("id").trim()
            if (!idShape.matches(id) || !seenIds.add(id)) return null
            val name = if (o.has("name")) {
                o.optString("name").trim().takeIf { it.isNotEmpty() && it.length <= 20 } ?: return null
            } else null
            val tpl = if (o.has("serverUrlTemplate")) {
                o.optString("serverUrlTemplate").trim().takeIf { tplShape.matches(it) } ?: return null
            } else null
            val remotePath = if (o.has("remotePathTemplate")) {
                o.optString("remotePathTemplate").takeIf { it.length <= 200 && !it.contains('\n') } ?: return null
            } else null
            val desc = if (o.has("description")) {
                o.optString("description").takeIf { it.isNotBlank() && it.length <= 600 } ?: return null
            } else null
            val needsMembership = if (o.has("needsMembership")) {
                if (o.opt("needsMembership") !is Boolean) return null
                o.optBoolean("needsMembership")
            } else false
            // Each cloud-owned provider is a complete record; there are no hardcoded provider
            // definitions to inherit fields from. `custom` is a reserved local-only entry.
            if (id == "custom" || name == null || tpl == null) return null
            out += CloudWebDavOverride(id, name, tpl, remotePath, desc, needsMembership)
        }
        return out
    }

    /**
     * announcements 白名单校验（纯函数，可单测）：id 形态 `^[A-Za-z0-9_.-]{1,64}$`；
     * text 1-300 字；url 可选须 https://；severity ∈ {info, warn}（缺省 info）；
     * minApp/maxApp 可选非负 int；once 可选 bool（缺省 true）。整批 ≤10 条。
     * 任何一条非法 → 整体 null（保留原值）。
     */
    internal fun validAnnouncements(raw: org.json.JSONArray?): List<Announcement>? {
        raw ?: return null
        if (raw.length() == 0) return null
        if (raw.length() > 10) return null
        val idShape = Regex("^[A-Za-z0-9_.-]{1,64}$")
        val out = mutableListOf<Announcement>()
        for (i in 0 until raw.length()) {
            val o = raw.optJSONObject(i) ?: return null
            val id = o.optString("id").trim()
            if (!idShape.matches(id)) return null
            val text = o.optString("text").trim()
            if (text.isEmpty() || text.length > 300) return null
            val url = o.optString("url").trim().takeIf { it.isNotBlank() }
            if (url != null && !url.startsWith("https://")) return null
            val severity = o.optString("severity", "info").also {
                if (it != "info" && it != "warn") return null
            }
            val minApp = if (o.has("minApp")) o.optInt("minApp", -1).takeIf { it >= 0 } ?: return null else null
            val maxApp = if (o.has("maxApp")) o.optInt("maxApp", -1).takeIf { it >= 0 } ?: return null else null
            out += Announcement(id, severity, text, url, o.optBoolean("once", true), minApp, maxApp)
        }
        return out
    }

    /** cloud_config forceUpdate 解析结果（校验通过形态）。 */
    data class CloudForceUpdate(
        val enabled: Boolean,
        val minVersionCode: Int,
        val title: String?,
        val message: String?,
    )

    /**
     * forceUpdate 白名单校验（纯函数，可单测；cloud_config.json）：enabled 必填；
     * minVersionCode 0..999_999（缺省 0 = 不强制）；title ≤40 字 / message ≤300 字可选
     * （空白视为未提供）。任何一条非法 → 整体 null（保留原值，防部分写入状态分裂）。
     */
    internal fun validForceUpdate(raw: org.json.JSONObject?): CloudForceUpdate? {
        raw ?: return null
        if (!raw.has("enabled")) return null
        val enabled = raw.optBoolean("enabled", false)
        val min = raw.optInt("minVersionCode", 0)
        if (min !in 0..999_999) return null
        val title = if (raw.has("title")) {
            raw.optString("title").trim().takeIf { it.length <= 40 } ?: return null
        } else null
        val message = if (raw.has("message")) {
            raw.optString("message").trim().takeIf { it.length <= 300 } ?: return null
        } else null
        return CloudForceUpdate(enabled, min, title?.takeIf { it.isNotEmpty() }, message?.takeIf { it.isNotEmpty() })
    }

    /**
     * flags 白名单校验（纯函数，可单测；cloud_config.json）：作者自定义开关下发通道——
     * key 形态 `^[a-z][A-Za-z0-9_]{0,47}$`；value 仅 bool / 整数 / string(≤200 字)；
     * 整批 ≤50 条。任何一条非法 → 整体 null（保留原值）。App 逐版本消费
     * （cloudFlagBoolean/Int/String 安全读取），未消费的 key 仅透传不生效。
     */
    internal fun validFlags(raw: org.json.JSONObject?): Map<String, Any>? {
        raw ?: return null
        if (raw.length() > 50) return null
        val keyShape = Regex("^[a-z][A-Za-z0-9_]{0,47}$")
        val out = mutableMapOf<String, Any>()
        val keys = raw.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (!keyShape.matches(k)) return null
            when (val v = raw.opt(k)) {
                is Boolean -> out[k] = v
                is Number -> {
                    if (v.toDouble() % 1.0 != 0.0) return null // 拒绝浮点，云控开关保持离散值
                    val asLong = v.toLong()
                    if (asLong !in Int.MIN_VALUE..Int.MAX_VALUE) return null
                    out[k] = asLong.toInt()
                }
                is String -> {
                    val s = v.trim()
                    if (s.length > 200) return null
                    out[k] = s
                }
                else -> return null
            }
        }
        return out
    }

    /** 公告落盘为规范化 JSON（与清单原文字解耦，读取侧只认规范化形态）。 */
    private fun announcementsToJson(list: List<Announcement>): String {
        val arr = org.json.JSONArray()
        list.forEach { a ->
            val o = JSONObject().put("id", a.id).put("severity", a.severity)
                .put("text", a.text).put("once", a.once)
            a.url?.let { o.put("url", it) }
            a.minApp?.let { o.put("minApp", it) }
            a.maxApp?.let { o.put("maxApp", it) }
            arr.put(o)
        }
        return arr.toString()
    }

    private fun parseAnnouncementsJson(raw: String?): List<Announcement> = runCatching {
        val arr = org.json.JSONArray(raw ?: return emptyList())
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            Announcement(
                id = id,
                severity = o.optString("severity", "info"),
                text = o.optString("text"),
                url = o.optString("url").takeIf { it.startsWith("https://") },
                once = o.optBoolean("once", true),
                minApp = o.optInt("minApp", -1).takeIf { it >= 0 },
                maxApp = o.optInt("maxApp", -1).takeIf { it >= 0 },
            )
        }
    }.getOrDefault(emptyList())

    /**
     * WebDAV 服务商云控列表（安全读取，无需 init 装配）：这是服务商列表唯一数据源；
     * 设置页只在其后追加本地的「自定义」入口，不与硬编码预设合并。
     */
    fun webdavPresetsSafe(context: Context?): List<CloudWebDavOverride> = runCatching {
        val raw = context?.applicationContext
            ?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            ?.getString("webdavPresets", null) ?: return emptyList()
        val arr = org.json.JSONArray(raw)
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            CloudWebDavOverride(
                id = id,
                name = o.optString("name").takeIf { it.isNotBlank() },
                serverUrlTemplate = o.optString("serverUrlTemplate").takeIf { it.isNotBlank() },
                remotePathTemplate = o.optString("remotePathTemplate").takeIf { o.has("remotePathTemplate") },
                description = o.optString("description").takeIf { it.isNotBlank() },
                needsMembership = if (o.has("needsMembership")) o.optBoolean("needsMembership") else null,
            )
        }
    }.getOrDefault(emptyList())

    /** 公告列表（安全读取，无需 init 装配）：规范化 JSON 解析，容错空列表。 */
    fun announcementsSafe(context: Context?): List<Announcement> = runCatching {
        val raw = context?.applicationContext
            ?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            ?.getString("announcements", null) ?: return emptyList()
        parseAnnouncementsJson(raw)
    }.getOrDefault(emptyList())

    /**
     * 当前适用的公告（安全读取）：按 versionCode 区间过滤 + once 已读过滤，
     * warn 优先于 info。收件箱顶部胶囊展示。
     */
    fun currentAnnouncement(context: Context): Announcement? {
        val seen = dismissedAnnouncementIds(context)
        val appCode = runCatching {
            context.applicationContext.packageManager
                .getPackageInfo(context.applicationContext.packageName, 0).longVersionCode.toInt()
        }.getOrDefault(0)
        return announcementsSafe(context)
            .filter { a -> a.minApp?.let { appCode >= it } ?: true }
            .filter { a -> a.maxApp?.let { appCode <= it } ?: true }
            .filter { a -> !(a.once && a.id in seen) }
            .maxByOrNull { if (it.severity == "warn") 1 else 0 }
    }

    /** 公告「知道了」：once 公告记入已读集合。 */
    fun dismissAnnouncement(context: Context, id: String) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val seen = prefs.getStringSet("announcementsSeen", emptySet())?.toMutableSet() ?: mutableSetOf()
        seen += id
        prefs.edit().putStringSet("announcementsSeen", seen).apply()
    }

    /**
     * 公告落盘监听（2026-11-21 触达修正）：manifest announcements 被静默拉取覆写时
     * 通知 UI 立即重读——收件箱横幅当次会话即时可见，不等下次启动
     * （真机实测：14:46 拉取落盘成功，横幅到 14:47 重启才出现）。
     * 返回反注册闭包；闭包持有 prefs 与 listener 强引用（SharedPreferences 对监听器
     * 只持弱引用，经典回收坑）。
     */
    fun onAnnouncementsChanged(context: Context?, onChange: () -> Unit): () -> Unit {
        val prefs = context?.applicationContext
            ?.getSharedPreferences(PREFS, Context.MODE_PRIVATE) ?: return {}
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "announcements") onChange()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        return { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    private fun dismissedAnnouncementIds(context: Context): Set<String> =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet("announcementsSeen", emptySet()) ?: emptySet()

    private fun queryId(operation: String): String {
        val key = when (operation) {
            "UserByScreenName" -> "qid_userByScreenName"
            "UserTweets" -> "qid_userTweets"
            else -> return ""
        }
        return prefs().getString(key, null)?.ifBlank { null } ?: defaultQueryId(operation)
    }

    private fun defaultQueryId(operation: String): String = when (operation) {
        "UserByScreenName" -> DEFAULT_USER_BY_SCREEN_NAME
        "UserTweets" -> DEFAULT_USER_TWEETS
        else -> ""
    }

    /** 代理 URL → java.net.Proxy（与 Bluesky 通道同规则；失败返回 null = 直连）。 */
    private fun toJavaProxy(proxyUrl: String): java.net.Proxy? = runCatching {
        val uri = java.net.URI.create(proxyUrl)
        val host = uri.host ?: return null
        val port = if (uri.port > 0) uri.port else when (uri.scheme) {
            "http", "https" -> 80
            "socks", "socks5" -> 1080
            else -> return null
        }
        val type = if (uri.scheme.startsWith("socks")) java.net.Proxy.Type.SOCKS else java.net.Proxy.Type.HTTP
        java.net.Proxy(type, java.net.InetSocketAddress(host, port))
    }.getOrNull()
}
