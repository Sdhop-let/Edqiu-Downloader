package com.ed.edqiu.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Bluesky URL 规则矩阵（任务书 6.3，E-0.1.3 阶段 3 独立补测）。
 *
 * 与 PostUrlParserTest 的差异：那份是分派回归（X 优先不变式），本文件是 bsky 规则
 * 全矩阵——规范形态/宽容变体/查询参数/无效输入/handle 形态/rkey 形态逐项覆盖。
 *
 * 订阅侧审计结论（fetchBlueskyPostIds/getAuthorFeed 链路，任务书第 3 项，只标注不重构）：
 * - 已覆盖：getAuthorFeed filter=posts_with_media 只收带媒体帖子；reason=ReasonRepost
 *   转推过滤（只收订阅作者本人作品）；rkey 从 at:// URI 尾段提取（substringAfterLast）；
 *   AppView 根地址走 bskyEndpoint 云控；失败静默返回 null 下轮再试（不烧额度）。
 * - 缺口：无分页游标（每轮只取 TIMELINE_SCAN 条，长尾新帖可能漏）；rkey 未做字母数字
 *   校验（信任 at:// URI 形状，畸形数据会被下载链 AppView 400→PostGone 兜底，安全）；
 *   rkey 非纯数字导致 fromConventionFileName 扫描导入不识别——主链路靠 sidecar
 *   tweetId=rkey 配对 DownloadMonitor，不产生幽灵条目（设计取舍，非缺陷）。
 * - IG 对照（仅占位现状）：fetchInstagramPostIds 走 yt-dlp flat-playlist，实验性。
 */
class BskyUrlParserMatrixTest {

    // ==================== 规范形态 ====================

    @Test fun canonicalUrl() {
        assertEquals(
            PostRef.BskyPost("alice.bsky.social", "3lia2pxyzab",
                "https://bsky.app/profile/alice.bsky.social/post/3lia2pxyzab"),
            PostUrlParser.parse("https://bsky.app/profile/alice.bsky.social/post/3lia2pxyzab")
        )
    }

    @Test fun schemelessBareLink() {
        assertEquals(
            PostRef.BskyPost("alice.bsky.social", "3lia2pxyzab",
                "https://bsky.app/profile/alice.bsky.social/post/3lia2pxyzab"),
            PostUrlParser.parse("bsky.app/profile/alice.bsky.social/post/3lia2pxyzab")
        )
    }

    @Test fun trailingSlashTolerated() {
        assertEquals(
            PostRef.BskyPost("alice.bsky.social", "3lia2pxyzab",
                "https://bsky.app/profile/alice.bsky.social/post/3lia2pxyzab"),
            PostUrlParser.parse("https://bsky.app/profile/alice.bsky.social/post/3lia2pxyzab/")
        )
    }

    // ==================== 变体宽容 ====================

    @Test fun atPrefixStrippedAndLowercased() {
        assertEquals(
            PostRef.BskyPost("bob.test", "3lia2pxyzab",
                "https://bsky.app/profile/bob.test/post/3lia2pxyzab"),
            PostUrlParser.parse("https://bsky.app/profile/@bob.test/post/3lia2pxyzab")
        )
    }

    @Test fun wwwHostTolerated() {
        assertEquals(
            PostRef.BskyPost("alice.bsky.social", "3lia2pxyzab",
                "https://bsky.app/profile/alice.bsky.social/post/3lia2pxyzab"),
            PostUrlParser.parse("https://www.bsky.app/profile/alice.bsky.social/post/3lia2pxyzab")
        )
    }

    @Test fun uppercaseHostAndPathCaseInsensitive() {
        // (?i)：主机/路径大小写宽容；handle 统一小写，rkey 保留原样（TID 口径）
        assertEquals(
            PostRef.BskyPost("alice.bsky.social", "3LIA2PXYZAB",
                "https://bsky.app/profile/alice.bsky.social/post/3LIA2PXYZAB"),
            PostUrlParser.parse("HTTPS://BSKY.APP/PROFILE/ALICE.BSKY.SOCIAL/POST/3LIA2PXYZAB")
        )
    }

    @Test fun didFormHandleWithColons() {
        assertEquals(
            PostRef.BskyPost("did:plc:abc123def", "3lia2pxyzab",
                "https://bsky.app/profile/did:plc:abc123def/post/3lia2pxyzab"),
            PostUrlParser.parse("https://bsky.app/profile/did:plc:abc123def/post/3lia2pxyzab")
        )
    }

    @Test fun didFormHandleWithAtPrefix() {
        assertEquals(
            PostRef.BskyPost("did:plc:abc123def", "3lia2pxyzab",
                "https://bsky.app/profile/did:plc:abc123def/post/3lia2pxyzab"),
            PostUrlParser.parse("https://bsky.app/profile/@did:plc:abc123def/post/3lia2pxyzab")
        )
    }

    @Test fun handleWithDashUnderscoreSegments() {
        assertEquals(
            PostRef.BskyPost("al-ice_boo.test", "3lia2pxyzab",
                "https://bsky.app/profile/al-ice_boo.test/post/3lia2pxyzab"),
            PostUrlParser.parse("https://bsky.app/profile/al-ice_boo.test/post/3lia2pxyzab")
        )
    }

    @Test fun cjkBoundaryBeforeHostMatches() {
        // 前导字符是 CJK（非 [A-Za-z0-9.]）→ lookbehind 放行，文本内嵌链接可提取
        assertEquals(
            PostRef.BskyPost("alice", "3lia2pxyzab",
                "https://bsky.app/profile/alice/post/3lia2pxyzab"),
            PostUrlParser.parse("蓝sky好图 bsky.app/profile/alice/post/3lia2pxyzab 收了")
        )
    }

    @Test fun firstLinkWinsWhenTextContainsMultiple() {
        assertEquals(
            PostRef.BskyPost("first.bsky.social", "3aaa2aaaaaa",
                "https://bsky.app/profile/first.bsky.social/post/3aaa2aaaaaa"),
            PostUrlParser.parse(
                "a https://bsky.app/profile/first.bsky.social/post/3aaa2aaaaaa " +
                    "b https://bsky.app/profile/second.bsky.social/post/3bbb2bbbbbb"
            )
        )
    }

    // ==================== 查询参数/锚点 ====================

    @Test fun queryParametersStrippedFromNormalizedUrl() {
        // rkey 后接 ?query：rkey 组在 ? 前截断，规范化 URL 不带查询串
        assertEquals(
            PostRef.BskyPost("alice.bsky.social", "3lia2pxyzab",
                "https://bsky.app/profile/alice.bsky.social/post/3lia2pxyzab"),
            PostUrlParser.parse("https://bsky.app/profile/alice.bsky.social/post/3lia2pxyzab?utm=x&ref=share")
        )
    }

    @Test fun fragmentAfterRkeyTolerated() {
        assertEquals(
            PostRef.BskyPost("alice.bsky.social", "3lia2pxyzab",
                "https://bsky.app/profile/alice.bsky.social/post/3lia2pxyzab"),
            PostUrlParser.parse("https://bsky.app/profile/alice.bsky.social/post/3lia2pxyzab#top")
        )
    }

    // ==================== 无效输入（负样本） ====================

    @Test fun subdomainLookalikeBlockedByLookbehind() {
        // notbsky.app / a.bsky.app：候选起点前是字母或点 → 负向断言拦截，不误命中
        assertNull(PostUrlParser.parse("https://notbsky.app/profile/alice/post/3lia2pxyzab"))
        assertNull(PostUrlParser.parse("https://a.bsky.app/profile/alice/post/3lia2pxyzab"))
    }

    @Test fun pathTraversalRkeyRejected() {
        assertNull(PostUrlParser.parse("https://bsky.app/profile/alice/post/../../etc/passwd"))
        assertNull(PostUrlParser.parse("https://bsky.app/profile/alice/post/"))
    }

    @Test fun missingPostSegmentRejected() {
        assertNull(PostUrlParser.parse("https://bsky.app/profile/alice.bsky.social"))
        assertNull(PostUrlParser.parse("https://bsky.app/profile/alice.bsky.social/feeds"))
    }

    @Test fun garbageAndEmptyRejected() {
        assertNull(PostUrlParser.parse(null))
        assertNull(PostUrlParser.parse(""))
        assertNull(PostUrlParser.parse("https://example.com/profile/alice/post/3lia2pxyzab"))
        assertNull(PostUrlParser.parse("纯文本没有链接"))
    }

    @Test fun otherPlatformLinkNotMisroutedToBsky() {
        // IG / X 链接不吃 bsky 规则（各自分派）
        assertEquals(PostRef.Tweet("1234567890123"), PostUrlParser.parse("https://x.com/u/status/1234567890123"))
        assertEquals(PostRef.Instagram("C9_abCD"), PostUrlParser.parse("https://www.instagram.com/p/C9_abCD/"))
    }

    // ==================== rkey 形态 ====================

    @Test fun rkeyStandardTidLength() {
        // 真实 rkey 是 13 字符 base32 TID；样本用字母数字同长度虚构
        assertEquals(
            PostRef.BskyPost("alice", "3k2txyz123ab",
                "https://bsky.app/profile/alice/post/3k2txyz123ab"),
            PostUrlParser.parse("https://bsky.app/profile/alice/post/3k2txyz123ab")
        )
    }

    @Test fun rkeyNonAlnumTerminatesMatchAtBoundary() {
        // 现状行为：rkey 组是贪心字母数字，遇 '-' 截断——残缺 rkey 也会被收，
        // 但下游 AppView getPosts 对无效 rkey 回 400→PostGone 确定性失败，不产生幽灵产物
        assertEquals(
            PostRef.BskyPost("alice", "3lia",
                "https://bsky.app/profile/alice/post/3lia"),
            PostUrlParser.parse("https://bsky.app/profile/alice/post/3lia-2pxyzab")
        )
    }

    @Test fun rkeyFollowedByPunctuationMatches() {
        // rkey 后接句号/括号等标点（文本引用形态）可命中
        assertEquals(
            PostRef.BskyPost("alice", "3lia2pxyzab",
                "https://bsky.app/profile/alice/post/3lia2pxyzab"),
            PostUrlParser.parse("(https://bsky.app/profile/alice/post/3lia2pxyzab.)")
        )
    }

    // ==================== atUri 生成 ====================

    @Test fun atUriJoinsDidAndRkey() {
        val ref = PostUrlParser.parse("https://bsky.app/profile/alice/post/3lia2pxyzab") as PostRef.BskyPost
        assertEquals("at://did:plc:abc123/app.bsky.feed.post/3lia2pxyzab", ref.atUri("did:plc:abc123"))
    }
}
