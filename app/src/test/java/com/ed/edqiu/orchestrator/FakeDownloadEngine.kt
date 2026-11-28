package com.ed.edqiu.orchestrator

import com.ed.edqiu.downloader.DownloadEngineHealth
import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.atomic.AtomicInteger

/**
 * Fake DownloadEngine（设计文档 §7）：可编程 preflight/download/cancel 与结果，
 * 经由 [DefaultDownloadOrchestrator] 跑全链做自动化回归。
 *
 * 健康记账契约模拟真实 Adapter（唯一健康真源 [DownloadEngineHealth] 的写路径在
 * 引擎 Adapter 执行点）：成功/PostGone → recordEngineSuccess；通用失败 → 仅用户线
 * recordEngineFailure + 恒 markTweetFailed；Partial → markTweetFailed；取消不记账。
 *
 * 样本全部虚构，纯 JVM 测试件，不依赖 Android 类型。
 */
class FakeDownloadEngine(
    override val id: String,
    platforms: Set<Platform> = setOf(Platform.X, Platform.BLUESKY),
    mediaKinds: Set<MediaKind> = setOf(MediaKind.VIDEO, MediaKind.IMAGE),
    /** preflight 可编程结果（F7 全被挡场景）。 */
    var preflightOutcome: EnginePreflight = EnginePreflight.Ready(),
    /** download 可编程结果工厂（F2 超时/F3 限流/F5 不存在/F6 部分成功等）。 */
    var resultFactory: (DownloadRequest) -> EngineResult = {
        EngineResult.Completed(listOf(fakeArtifact(it.input.postId)))
    },
    /** F9：true 时 download 挂起在 [gate] 上，等待测试方放行后按 cancelRequested 返回。 */
    var suspendOnDownload: Boolean = false,
) : DownloadEngine {

    override val capabilities: EngineCapability = EngineCapability(
        engineId = id,
        platforms = platforms,
        mediaKinds = mediaKinds,
    )

    val preflightCalls = AtomicInteger(0)
    val downloadRequests = mutableListOf<DownloadRequest>()
    var cancelRequested = false
    val gate = CompletableDeferred<Unit>()

    override suspend fun preflight(request: DownloadRequest, health: EngineHealthSnapshot): EnginePreflight {
        preflightCalls.incrementAndGet()
        return preflightOutcome
    }

    override suspend fun download(request: DownloadRequest, sink: DownloadSink): EngineResult {
        downloadRequests += request
        if (suspendOnDownload) {
            gate.await()
            if (cancelRequested) return EngineResult.Cancelled
        }
        val result = resultFactory(request)
        val health = DownloadEngineHealth
        val manual = request.options.countTowardBreaker
        when (result) {
            is EngineResult.Completed -> {
                health.recordEngineSuccess(id)
                health.markTweetSuccess(request.input.postId)
            }
            is EngineResult.Cancelled -> Unit // 取消不是失败：不记账
            is EngineResult.Failed -> when (val error = result.error) {
                is EngineError.PostGone -> health.recordEngineSuccess(id) // 确定性知识不计失败
                is EngineError.PartialIncomplete -> {
                    if (manual) health.recordEngineFailure(id, error.detail)
                    health.markTweetFailed(request.input.postId, id)
                }
                is EngineError.Cancelled -> Unit
                else -> {
                    if (manual) health.recordEngineFailure(id, error.detail)
                    health.markTweetFailed(request.input.postId, id)
                }
            }
            is EngineResult.Partial -> {
                if (manual) health.recordEngineFailure(id, result.error.detail)
                health.markTweetFailed(request.input.postId, id)
            }
        }
        return result
    }

    override fun cancel(requestId: String) {
        cancelRequested = true
        gate.complete(Unit) // 挂起中的 download 立即放行，按 cancelRequested 返回 Cancelled
    }
}

/** Fake 平台 resolver（非融合型：驱动编排层 RESOLVING 阶段，F1 断言消费）。 */
class FakePlatformResolver(
    override val fusedResolution: Boolean = false,
) : PlatformResolver {
    override val resolverId: String = "fake-resolver"
    override val platform: Platform = Platform.X

    override fun canHandle(rawUrl: String): MatchResult = MatchResult(
        resolverId = resolverId,
        platform = Platform.X,
        confidence = MatchConfidence.EXACT,
        postId = rawUrl.substringAfterLast("/"),
    )

    override suspend fun resolve(input: MediaInput, options: ResolveOptions): ResolveResult =
        ResolveResult(
            postId = input.postId,
            platform = Platform.X,
            authorHandle = "fakeauthor",
            medias = listOf(
                ResolvedMedia(url = "https://fake.example/media/${input.postId}", kind = MediaKind.VIDEO, ext = "mp4"),
            ),
        )
}

/** 虚构成品 artifact。 */
fun fakeArtifact(postId: String, index: Int = 1, path: String = "/fake/${postId}_$index.mp4") =
    DownloadedArtifact(
        postId = postId,
        filePath = path,
        mediaKind = MediaKind.VIDEO,
        mediaIndex = index,
        downloadedAt = 1_700_000_000_000L,
        sizeBytes = 1024L,
        sidecarWritten = true,
    )
