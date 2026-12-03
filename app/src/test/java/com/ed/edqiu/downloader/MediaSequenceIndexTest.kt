package com.ed.edqiu.downloader

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class MediaSequenceIndexTest {
    @Test fun canonicalMediaAllOrderPreservesInterleavedImagesAndVideos() {
        val tweet = JSONObject(
            """{"media":{"videos":[{"type":"video","url":"v1"},{"type":"video","url":"v2"}],"photos":[{"type":"photo","url":"i1"},{"type":"photo","url":"i2"}],"all":[{"type":"photo","url":"i1"},{"type":"video","url":"v1"},{"type":"photo","url":"i2"},{"type":"video","url":"v2"}]}}"""
        )
        val ordered = canonicalPostMediaItems(tweet)
        assertEquals(listOf("i1", "v1", "i2", "v2"), ordered.map { it.optString("url") })
        val videoIndices = ordered.mapIndexedNotNull { index, item ->
            if (item.optString("type") == "video") index + 1 else null
        }
        assertEquals(listOf(2, 4), videoIndices)
        assertEquals(2, ytdlpOutputMediaIndex(videoIndices, 0, 2))
        assertEquals(4, ytdlpOutputMediaIndex(videoIndices, 1, 2))
    }

    @Test fun mixedImageVideoPostMapsYtdlpOutputsToPostWideIndices() {
        val videoIndices = listOf(2, 4) // image, video, image, video
        assertEquals(2, ytdlpOutputMediaIndex(videoIndices, 0, 2))
        assertEquals(4, ytdlpOutputMediaIndex(videoIndices, 1, 2))
    }

    @Test fun fallsBackToVideoOrdinalWhenResolverCouldNotSupplyPostSequence() {
        assertEquals(1, ytdlpOutputMediaIndex(emptyList(), 0, 2))
        assertEquals(2, ytdlpOutputMediaIndex(listOf(2), 1, 2))
    }
}
