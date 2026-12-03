package com.ed.edqiu.downloader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SafeMediaUrlTest {
    @Test fun removesUserInfoQueryAndFragmentButKeepsDiagnosticHostAndPath() {
        val safe = safeMediaUrlForLog("https://user:fakepass123@cdn.example/media/video.mp4?token=secret&sig=signature#part")
        assertEquals("https://cdn.example/media/video.mp4", safe)
        assertFalse(safe.contains("user"))
        assertFalse(safe.contains("token"))
        assertFalse(safe.contains("signature"))
    }

    @Test fun invalidUrlNeverFallsBackToRawInput() {
        assertEquals("<invalid-url>", safeMediaUrlForLog("not a URL?token=secret"))
    }
}
