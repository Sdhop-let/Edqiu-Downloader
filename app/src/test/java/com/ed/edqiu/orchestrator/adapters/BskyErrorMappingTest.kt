package com.ed.edqiu.orchestrator.adapters

import com.ed.edqiu.downloader.BlueskyPostResolver
import com.ed.edqiu.orchestrator.EngineError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException

/**
 * Bluesky 链错误映射矩阵（任务书 6.3，阶段 3 独立补测）。
 *
 * 两层映射分工：
 * - [BskyDownloadEngine.download] 内特判 Resolver 三类确定性/限流异常：
 *   PostNotFoundException→PostGone、NoMediaException→NoMedia、RateLimitedException→RateLimited；
 * - [BskyErrorMapping.classify]（纯函数）兜底 IO 层：Timeout/Network/Unknown。
 *
 * EngineError 封闭分类的 retriable 语义一并回归（编排层重试/降级决策依据）。
 * 未授权场景说明：AppView 公共端点匿名访问，私密账号帖子与已删帖同形状
 * （查无此帖），不产生独立 401 错误——归入 PostGone 同路，无独立映射项。
 */
class BskyErrorMappingTest {

    // ==================== classify：IO 层异常 → 封闭分类 ====================

    @Test fun socketTimeoutMapsToTimeout() {
        val error = BskyErrorMapping.classify("解析超时样本", SocketTimeoutException("read timed out"))
        assertTrue(error is EngineError.Timeout)
        assertEquals("解析超时样本", error.detail)
        assertTrue(error.retriable)
    }

    @Test fun ioExceptionMapsToNetwork() {
        val error = BskyErrorMapping.classify("网络样本", IOException("connection reset"))
        assertTrue(error is EngineError.Network)
        assertTrue(error.retriable)
    }

    @Test fun unknownThrowableMapsToUnknownWithCausePreserved() {
        val cause = IllegalStateException("响应形状不符样本")
        val error = BskyErrorMapping.classify("解析失败样本", cause)
        assertTrue(error is EngineError.Unknown)
        assertSame(cause, (error as EngineError.Unknown).cause)
        assertTrue(error.retriable)
    }

    @Test fun nullCauseMapsToUnknown() {
        val error = BskyErrorMapping.classify("未知错误样本", null)
        assertTrue(error is EngineError.Unknown)
        assertNull((error as EngineError.Unknown).cause)
    }

    @Test fun resolverResolveExceptionFallsToUnknown() {
        // ResolveException（HTTP 5xx/结构异常等）不特判 → Unknown（可降级）
        val error = BskyErrorMapping.classify(
            "AppView getPosts HTTP 502",
            BlueskyPostResolver.ResolveException("AppView getPosts HTTP 502")
        )
        assertTrue(error is EngineError.Unknown)
    }

    // ==================== Resolver 异常 → download 特判映射（语义回归） ====================

    @Test fun postNotFoundIsDeterministicKnowledge() {
        // 400/404 与私密不可见同形状 → PostGone：不重试、不回退、不计熔断
        val ex = BlueskyPostResolver.PostNotFoundException("帖子不存在或已被删除（样本）")
        assertTrue(ex is Exception)
        assertFalse(EngineError.PostGone(detail = ex.message).retriable)
    }

    @Test fun noMediaIsDeterministicKnowledge() {
        // 纯文字/引用帖/外链卡 → NoMedia：不重试（帖子存在，重下也不会有媒体）
        val error = EngineError.NoMedia(detail = "帖子中没有任何可下载的图片或视频（样本）")
        assertFalse(error.retriable)
        assertEquals("帖子中没有任何可下载的图片或视频（样本）", error.detail)
    }

    @Test fun rateLimitedCarriesRetryAfterAndRetriable() {
        // 429 → RateLimited：可退避重试，retryAfterMs 来自 retry-after 头（秒→毫秒）
        val error = EngineError.RateLimited(detail = "AppView getPosts HTTP 429", retryAfterMs = 30_000L)
        assertTrue(error.retriable)
        assertEquals(30_000L, error.retryAfterMs)
        // 头缺失时 null 交上层退避
        assertNull(EngineError.RateLimited(detail = "HTTP 429", retryAfterMs = null).retryAfterMs)
        assertEquals(30_000L, BlueskyPostResolver.RateLimitedException("限流样本", 30_000L).retryAfterMs)
    }

    // ==================== EngineError retriable 全景（bsky 链消费到的分类） ====================

    @Test fun retriableSemanticsMatrix() {
        val retriable = listOf<EngineError>(
            EngineError.PartialIncomplete("部分补齐样本"),
            EngineError.AuthFailed("auth 样本"),
            EngineError.RateLimited(),
            EngineError.Timeout(),
            EngineError.Network(),
            EngineError.IntegrityFailed("hash 样本"),
            EngineError.EngineCrash(),
            EngineError.Unknown(),
        )
        assertTrue(retriable.all { it.retriable })

        val permanent = listOf<EngineError>(
            EngineError.PostGone(),
            EngineError.NoMedia(),
            EngineError.Cancelled,
        )
        assertTrue(permanent.none { it.retriable })
    }

    @Test fun noMediaDefaultDetailPresent() {
        assertEquals("帖子里没有可下载的媒体", EngineError.NoMedia().detail)
    }
}
