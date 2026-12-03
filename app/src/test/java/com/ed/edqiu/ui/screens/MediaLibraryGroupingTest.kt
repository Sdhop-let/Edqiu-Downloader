package com.ed.edqiu.ui.screens

import com.ed.edqiu.data.database.DownloadHistoryEntity
import com.ed.edqiu.data.model.MediaType
import com.ed.edqiu.ui.privacy.PRIVACY_REVEAL_HOLD_DURATION_MS
import com.ed.edqiu.ui.privacy.shouldRevealAfterPrivacyHold
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 媒体库分组测试（分组单位已由「推文」升级为「作者 + 发布日」，见 MediaLibraryGrouping.kt）。
 */
class MediaLibraryGroupingTest {
    @Test
    fun groupsByAuthorAndDayKeepsOtherAuthorsSeparate() {
        val items = listOf(
            history("a", uploader = "u", completedAt = DAY1 + 30),
            history("b", uploader = "u", completedAt = DAY1 + 20),
            history("c", uploader = "v", completedAt = DAY1 + 10)
        )

        val groups = groupLibraryByAuthorDay(items)

        assertEquals(2, groups.size)
        // 组间按组内最新媒体时间倒序：u 组（最新 30）在前，组内保持传入顺序
        assertEquals(listOf("a", "b"), groups[0].items.map { it.id })
        assertEquals(listOf("c"), groups[1].items.map { it.id })
    }

    @Test
    fun sameAuthorDifferentDaysSplitIntoSeparateGroups() {
        val items = listOf(
            history("a", uploader = "u", completedAt = DAY2),
            history("b", uploader = "u", completedAt = DAY1)
        )

        val groups = groupLibraryByAuthorDay(items)

        assertEquals(2, groups.size)
        assertEquals(listOf("a"), groups[0].items.map { it.id })
        assertEquals(listOf("b"), groups[1].items.map { it.id })
    }

    @Test
    fun blankUploaderFallsBackToUnknownAuthor() {
        val groups = groupLibraryByAuthorDay(listOf(history("c", uploader = "", completedAt = DAY1)))

        assertEquals(1, groups.size)
        assertEquals("未知作者", groups.single().author)
    }

    @Test
    fun stacksMixedMediaByNormalizedPostUrlAndSeparatesDifferentStatusIds() {
        val statusId = "1234567890123"
        val items = listOf(
            history(
                "photo",
                uploader = "same-author",
                completedAt = DAY1,
                url = "https://x.com/alice/status/$statusId/photo/1",
                mediaType = MediaType.IMAGE,
            ),
            history(
                "video",
                uploader = "same-author",
                completedAt = DAY1 + 1,
                url = "https://mobile.twitter.com/alice/status/$statusId/video/1",
                mediaType = MediaType.VIDEO,
            ),
            history(
                "another-post",
                uploader = "same-author",
                completedAt = DAY1 + 2,
                url = "https://x.com/alice/status/1234567890124/photo/1",
                mediaType = MediaType.IMAGE,
            ),
        )

        val stacks = groupLibraryMediaByPost(items)

        assertEquals(2, stacks.size)
        assertEquals("x:$statusId", stacks.first().postKey)
        assertEquals(listOf("photo", "video"), stacks.first().items.map { it.id })
        assertTrue(stacks.first().isStack)
        assertEquals("x:1234567890124", stacks.last().postKey)
        assertFalse(stacks.last().isStack)
    }

    @Test
    fun stacksBskyMediaByCanonicalPostUrl() {
        val url = "https://bsky.app/profile/alice.bsky.social/post/rkey123"
        val stacks = groupLibraryMediaByPost(
            listOf(
                history("bsky-image", "alice", DAY1, url = url, mediaType = MediaType.IMAGE),
                history("bsky-video", "alice", DAY1 + 1, url = url, mediaType = MediaType.VIDEO),
            )
        )

        assertEquals(1, stacks.size)
        assertEquals("bsky:alice.bsky.social:rkey123", stacks.single().postKey)
        assertEquals(listOf("bsky-image", "bsky-video"), stacks.single().items.map { it.id })
    }

    @Test
    fun directoryScannedIdsProvideStrictLegacyFallback() {
        val stacks = groupLibraryMediaByPost(
            listOf(
                history("1234567890123_1_IMAGE", "alice", DAY1, mediaType = MediaType.IMAGE),
                history("1234567890123_2_VIDEO", "alice", DAY1, mediaType = MediaType.VIDEO),
            )
        )

        assertEquals(1, stacks.size)
        assertEquals("x:1234567890123", stacks.single().postKey)
        assertTrue(stacks.single().isStack)
    }

    @Test
    fun unverifiedImportsNeverStackByAuthorDateOrUnrelatedUrl() {
        val sameUrl = "https://example.com/media/42"
        val stacks = groupLibraryMediaByPost(
            listOf(
                history("import-a", "same-author", DAY1, url = sameUrl),
                history("import-b", "same-author", DAY1, url = sameUrl),
            )
        )

        assertEquals(2, stacks.size)
        assertTrue(stacks.all { it.postKey == null && !it.isStack })
    }

    @Test
    fun privacyModeReservesLongPressForRevealAndStandardModeKeepsQuickSelection() {
        assertEquals(MediaLibraryGesturePolicy(revealOnLongPress = false, selectOnLongPress = true), mediaLibraryGesturePolicy(false))
        assertEquals(MediaLibraryGesturePolicy(revealOnLongPress = true, selectOnLongPress = false), mediaLibraryGesturePolicy(true))
    }

    @Test
    fun privacyRevealRequiresThreeSecondStationaryHoldAndResetsOnRelease() {
        assertEquals(3_000L, PRIVACY_REVEAL_HOLD_DURATION_MS)
        assertFalse(shouldRevealAfterPrivacyHold(holdTimedOut = false, gestureCancelled = false, releasedBeforeThreshold = true))
        assertTrue(shouldRevealAfterPrivacyHold(holdTimedOut = true, gestureCancelled = false, releasedBeforeThreshold = false))
        assertFalse(shouldRevealAfterPrivacyHold(holdTimedOut = true, gestureCancelled = true, releasedBeforeThreshold = false))
        assertFalse(shouldRevealAfterPrivacyHold(holdTimedOut = true, gestureCancelled = false, releasedBeforeThreshold = false, pointerStillPressed = false))
    }

    private fun history(
        id: String,
        uploader: String,
        completedAt: Long,
        url: String = "",
        mediaType: MediaType = MediaType.VIDEO,
    ): DownloadHistoryEntity =
        DownloadHistoryEntity(
            id = id,
            url = url,
            title = "title $id",
            mediaType = mediaType,
            thumbnail = "",
            uploader = uploader,
            quality = "720p",
            filePath = "/tmp/$id.mp4",
            createdAt = completedAt,
            completedAt = completedAt
        )

    private companion object {
        // 2026-01-01 与 2026-02-01 本地时区零点，保证落在不同「发布日」
        val DAY1: Long = java.util.Calendar.getInstance().apply {
            clear(); set(2026, 0, 1)
        }.timeInMillis
        val DAY2: Long = java.util.Calendar.getInstance().apply {
            clear(); set(2026, 1, 1)
        }.timeInMillis
    }
}
