package com.ed.edqiu.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * PostUrlParser 平台分派解析测试（E-0.1.3）。
 * 核心回归点：X 链接解析行为与 TweetIdExtractor 存量口径完全一致（不变式）。
 */
class PostUrlParserTest {

    // ==================== X/Twitter（存量行为不变） ====================

    @Test fun xCanonicalStatusUrl() {
        assertEquals(PostRef.Tweet("1234567890123"), PostUrlParser.parse("https://x.com/user/status/1234567890123"))
    }

    @Test fun twitterLegacyDomain() {
        assertEquals(PostRef.Tweet("1234567890123"), PostUrlParser.parse("https://twitter.com/user/status/1234567890123"))
    }

    @Test fun xInternalStatusPath() {
        assertEquals(PostRef.Tweet("1234567890123"), PostUrlParser.parse("https://x.com/i/web/status/1234567890123"))
    }

    @Test fun xSchemelessBareLink() {
        assertEquals(PostRef.Tweet("1234567890123"), PostUrlParser.parse("x.com/user/status/1234567890123"))
    }

    @Test fun xInsideTextExtractsFirst() {
        assertEquals(
            PostRef.Tweet("1234567890123"),
            PostUrlParser.parse("看看这条 https://x.com/who/status/1234567890123?utm=x 分享")
        )
    }

    @Test fun xSimilarDomainsNotMatched() {
        // 负向断言：fox.com / box.com 内部的 x.com 不误命中
        assertNull(PostUrlParser.parse("https://fox.com/article/status/1234567890123"))
        assertNull(PostUrlParser.parse("https://box.com/article/status/1234567890123"))
    }

    // ==================== Bluesky（E-0.1.3 新增） ====================

    @Test fun bskyCanonicalProfilePost() {
        assertEquals(
            PostRef.BskyPost(
                handle = "alice.bsky.social",
                rkey = "3lia2pxyzab",
                url = "https://bsky.app/profile/alice.bsky.social/post/3lia2pxyzab",
            ),
            PostUrlParser.parse("https://bsky.app/profile/alice.bsky.social/post/3lia2pxyzab")
        )
    }

    @Test fun bskyDidProfileForm() {
        // did 形态 handle（含冒号）——订阅兜底/老链接可能出现
        assertEquals(
            PostRef.BskyPost("did:plc:abc123def", "3lia2pxyzab", "https://bsky.app/profile/did:plc:abc123def/post/3lia2pxyzab"),
            PostUrlParser.parse("https://bsky.app/profile/did:plc:abc123def/post/3lia2pxyzab")
        )
    }

    @Test fun bskyAtPrefixAndWwwTolerated() {
        assertEquals(
            PostRef.BskyPost("alice.bsky.social", "3lia2pxyzab", "https://bsky.app/profile/alice.bsky.social/post/3lia2pxyzab"),
            PostUrlParser.parse("https://www.bsky.app/profile/@alice.bsky.social/post/3lia2pxyzab")
        )
    }

    @Test fun bskyInsideTextExtracts() {
        assertEquals(
            PostRef.BskyPost("alice.bsky.social", "3lia2pxyzab", "https://bsky.app/profile/alice.bsky.social/post/3lia2pxyzab"),
            PostUrlParser.parse("蓝sky 好图 https://bsky.app/profile/alice.bsky.social/post/3lia2pxyzab 收了")
        )
    }

    @Test fun bskyRkeyMustBeAlphanumeric() {
        // rkey 含非法字符（路径穿越/垃圾输入）不匹配——防伪 post 引用
        assertNull(PostUrlParser.parse("https://bsky.app/profile/alice/post/../../etc/passwd"))
        assertNull(PostUrlParser.parse("https://bsky.app/profile/alice/post/"))
    }

    @Test fun bskyWithoutPostSegmentNotMatched() {
        assertNull(PostUrlParser.parse("https://bsky.app/profile/alice.bsky.social"))
    }

    // ==================== Instagram（识别不下载占位） ====================

    @Test fun instagramPostRecognized() {
        assertEquals(
            PostRef.Instagram("C9_abCD-ef"),
            PostUrlParser.parse("https://www.instagram.com/p/C9_abCD-ef/")
        )
        assertEquals(
            PostRef.Instagram("C9abCDef"),
            PostUrlParser.parse("https://instagram.com/reel/C9abCDef/")
        )
    }

    // ==================== 分派优先级与兜底 ====================

    @Test fun xTakesPriorityWhenBothPresent() {
        assertEquals(
            PostRef.Tweet("1234567890123"),
            PostUrlParser.parse("https://x.com/u/status/1234567890123 https://bsky.app/profile/a/post/3lia2pxyzab")
        )
    }

    @Test fun nullOrBlankOrGarbage() {
        assertNull(PostUrlParser.parse(null))
        assertNull(PostUrlParser.parse(""))
        assertNull(PostUrlParser.parse("https://example.com/random"))
        assertNull(PostUrlParser.parse("纯文本没有链接"))
    }
}
