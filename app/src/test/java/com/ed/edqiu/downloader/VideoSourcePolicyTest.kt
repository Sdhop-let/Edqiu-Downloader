package com.ed.edqiu.downloader

import org.junit.Assert.*
import org.junit.Test

class VideoSourcePolicyTest {
    private val baseline = VideoSourcePolicy.Format("mp4", 1920, 1080, 30.0, 2_000_000)

    @Test fun equivalentSourceDoesNotRouteToAnotherDownload() {
        assertNull(VideoSourcePolicy.selectBetter(baseline, listOf(
            baseline.copy(id = "hls"), baseline.copy(id = "noise", bitrate = 2_100_000))))
    }

    @Test fun higherResolutionWinsEvenWithLowerBitrate() {
        // video-only 候选必须配套音频流才可入选（有声源不得回退为纯视频）。
        val better = VideoSourcePolicy.Format("2160", 3840, 2160, 30.0, 1_800_000, false, "bestaudio")
        assertEquals(better, VideoSourcePolicy.selectBetter(baseline, listOf(better)))
        assertEquals("2160+bestaudio", better.selector)
        assertEquals(2, better.streams)
    }

    @Test fun videoOnlyWithoutAudioMateIsRejected() {
        // requiresAudio 任务的纯视频流（无 audioId）不可播，选源必须拒绝，交回直连源。
        val mute = VideoSourcePolicy.Format("2160", 3840, 2160, 30.0, 1_800_000, false)
        assertNull(VideoSourcePolicy.selectBetter(baseline, listOf(mute)))
    }

    @Test fun higherFrameRateWinsAndLowerResolutionDoesNot() {
        val fps = baseline.copy(id = "60fps", fps = 60.0, bitrate = 1_800_000)
        val lower = baseline.copy(id = "720", width = 1280, height = 720, bitrate = 8_000_000)
        assertEquals(fps, VideoSourcePolicy.selectBetter(baseline, listOf(lower, fps)))
        assertNull(VideoSourcePolicy.selectBetter(baseline, listOf(lower)))
    }

    @Test fun unavailableOrUnsafeFormatsKeepExistingSource() {
        assertNull(VideoSourcePolicy.selectBetter(baseline, emptyList()))
        assertNull(VideoSourcePolicy.selectBetter(baseline, listOf(
            baseline.copy(id = "best/bad", bitrate = 9_000_000))))
    }

    @Test fun combinedFormatNeedsOneStream() {
        val selected = baseline.copy(id = "1080", bitrate = 3_000_000)
        assertEquals(selected, VideoSourcePolicy.selectBetter(baseline, listOf(selected)))
        assertEquals("1080", selected.selector)
        assertEquals(1, selected.streams)
    }

    @Test fun unknownBaselineNeverDowngradesToAnyCandidate() {
        // P2 审计修复（2026-11-21）：基准无尺寸且无码率时无从判断优劣——
        // 旧实现任何 tbr>0 候选（含 240p HLS）恒判「更优」，可反向降质。
        val unknown = VideoSourcePolicy.Format("progressive", 0, 0, 0.0, 0)
        val lowQualityHls = VideoSourcePolicy.Format("240", 426, 240, 30.0, 400_000, false, "bestaudio")
        assertNull(VideoSourcePolicy.selectBetter(unknown, listOf(lowQualityHls)))
        assertNull(VideoSourcePolicy.selectBetter(unknown, listOf(unknown.copy(id = "hls", bitrate = 9_000_000))))
    }

    @Test fun knownBitrateBaselineStillComparesByBitrate() {
        // 尺寸未知但码率已知：码率比较口径保持不变（显著更高才换源）
        val knownBitrate = VideoSourcePolicy.Format("progressive", 0, 0, 0.0, 2_000_000)
        val higher = knownBitrate.copy(id = "hls", bitrate = 3_000_000)
        assertEquals(higher, VideoSourcePolicy.selectBetter(knownBitrate, listOf(higher)))
        assertNull(VideoSourcePolicy.selectBetter(knownBitrate, listOf(knownBitrate.copy(id = "hls", bitrate = 2_100_000))))
    }

    @Test fun maximumResolutionWinsAcrossCandidatesEvenWithLowerBitrate() {
        val baseline = VideoSourcePolicy.Format("720", 1280, 720, 30.0, 2_000_000)
        val format1440 = VideoSourcePolicy.Format("1440", 2560, 1440, 30.0, 8_000_000, false, "audio")
        val format2160 = VideoSourcePolicy.Format("2160", 3840, 2160, 30.0, 3_000_000, false, "audio")

        assertEquals(format2160, VideoSourcePolicy.selectBetter(baseline, listOf(format1440, format2160)))
        assertEquals("2160+audio", VideoSourcePolicy.selectBetter(baseline, listOf(format1440, format2160))?.selector)
    }
}
