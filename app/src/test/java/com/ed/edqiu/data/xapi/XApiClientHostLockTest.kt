package com.ed.edqiu.data.xapi

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 云控清单域后缀白名单（2026-11-28 P1-3 加固）+ 引擎 pinned 哈希校验单测：
 * 白名单命中 / 越权拒绝 / 大小写归一，以及 allowedHostSuffixes 云控扩展与
 * engineHashes（version → sha256）形状校验。
 */
class XApiClientHostLockTest {

    // ---------- hostMatchesSuffixes：后缀整段匹配语义 ----------

    @Test fun hostSuffixMatchingHitsExactAndSubdomain() {
        val suffixes = listOf("fxtwitter.com")
        assertTrue(XApiClient.hostMatchesSuffixes("https://api.fxtwitter.com", suffixes))
        assertTrue(XApiClient.hostMatchesSuffixes("https://fxtwitter.com", suffixes))
        assertTrue(XApiClient.hostMatchesSuffixes("https://api.fxtwitter.com:8443", suffixes)) // 剥端口
        // 前后缀混淆必须不命中
        assertTrue(!XApiClient.hostMatchesSuffixes("https://eviltwitter.com", suffixes))
        assertTrue(!XApiClient.hostMatchesSuffixes("https://fxtwitter.com.evil.com", suffixes))
        assertTrue(!XApiClient.hostMatchesSuffixes("https://notfxtwitter.com", suffixes))
    }

    @Test fun hostSuffixMatchingIsCaseInsensitive() {
        // 域名大小写不敏感：大写主机同样命中白名单
        assertTrue(
            XApiClient.hostMatchesSuffixes(
                "HTTPS://API.FXTWITTER.COM", listOf("fxtwitter.com")
            )
        )
        assertTrue(
            XApiClient.hostMatchesSuffixes(
                "https://API.FxTwitter.COM", listOf("FXTWITTER.COM")
            )
        )
        assertTrue(!XApiClient.hostMatchesSuffixes("https://EVIL.COM", listOf("fxtwitter.com")))
    }

    // ---------- validFxHosts：白名单内命中 / 越权整体拒绝 ----------

    @Test fun validFxHostsAcceptsWhitelistedHosts() {
        // 内置基准 fxtwitter.com
        assertEquals(
            listOf("https://api.fxtwitter.com"),
            XApiClient.validFxHosts(JSONArray().put("https://api.fxtwitter.com"))
        )
        // 云控扩展后缀后，新后缀主机放行（保留热更能力）
        assertEquals(
            listOf("https://api.newfx.example"),
            XApiClient.validFxHosts(
                JSONArray().put("https://api.newfx.example"),
                listOf("fxtwitter.com", "newfx.example")
            )
        )
    }

    @Test fun validFxHostsRejectsOffWhitelistHosts() {
        // 白名单外任意 https 主机一律整体拒绝（保留原值）——清单被篡改时
        // 无法把解析通道重定向到攻击者主机
        assertNull(XApiClient.validFxHosts(JSONArray().put("https://mirror.example.com")))
        assertNull(XApiClient.validFxHosts(JSONArray().put("https://fxtwitter.com.evil.com")))
        assertNull(XApiClient.validFxHosts(JSONArray().put("https://eviltwitter.com")))
        // 混入一条越权主机 → 整批拒绝（防部分写入状态分裂）
        assertNull(
            XApiClient.validFxHosts(
                JSONArray().put("https://api.fxtwitter.com").put("https://evil.com")
            )
        )
        // 形状非法仍然拒绝
        assertNull(XApiClient.validFxHosts(JSONArray().put("http://api.fxtwitter.com")))
        assertNull(XApiClient.validFxHosts(JSONArray().put("https://api.fxtwitter.com/path")))
        assertNull(XApiClient.validFxHosts(JSONArray()))
        assertNull(XApiClient.validFxHosts(null))
    }

    @Test fun validFxHostsCaseInsensitiveWhitelist() {
        assertEquals(
            listOf("https://API.FXTWITTER.COM"),
            XApiClient.validFxHosts(JSONArray().put("https://API.FXTWITTER.COM"))
        )
    }

    // ---------- validBskyEndpoint：仅 *.bsky.app ----------

    @Test fun validBskyEndpointAcceptsOnlyBskyApp() {
        assertEquals(
            "https://public.api.bsky.app",
            XApiClient.validBskyEndpoint("https://public.api.bsky.app")
        )
        // 云控扩展后缀可放行（默认基准之外）
        assertEquals(
            "https://appview.bsky.example",
            XApiClient.validBskyEndpoint(
                "https://appview.bsky.example", listOf("bsky.app", "bsky.example")
            )
        )
    }

    @Test fun validBskyEndpointRejectsOffWhitelist() {
        assertNull(XApiClient.validBskyEndpoint("https://bsky.social"))          // 生态域但非 AppView 基准
        assertNull(XApiClient.validBskyEndpoint("https://evil.com"))             // 越权
        assertNull(XApiClient.validBskyEndpoint("https://bsky.app.evil.com"))    // 前后缀混淆
        assertNull(XApiClient.validBskyEndpoint("http://public.api.bsky.app"))   // 非 https
        assertNull(XApiClient.validBskyEndpoint("https://public.api.bsky.app/xrpc/app.bsky.feed.getAuthorFeed")) // 带路径
        assertNull(XApiClient.validBskyEndpoint(""))
        assertNull(XApiClient.validBskyEndpoint(null))
    }

    // ---------- validBskyMediaHosts：bsky.app / bsky.social 生态基准 ----------

    @Test fun validBskyMediaHostsAcceptsEcosystemDomainsOnly() {
        assertEquals(
            listOf("https://bsky.social"),
            XApiClient.validBskyMediaHosts(JSONArray().put("https://bsky.social"))
        )
        assertNull(XApiClient.validBskyMediaHosts(JSONArray().put("https://mirror.example.com")))
        assertNull(XApiClient.validBskyMediaHosts(JSONArray().put("http://bsky.social")))
    }

    // ---------- validAllowedHostSuffixes：云控白名单扩展形状 ----------

    @Test fun validAllowedHostSuffixesAcceptsWellFormed() {
        assertEquals(
            listOf("fxtwitter.com", "newfx.example"),
            XApiClient.validAllowedHostSuffixes(
                JSONArray().put("fxtwitter.com").put("newfx.example")
            )
        )
        // 大小写归一为小写
        assertEquals(
            listOf("fxtwitter.com"),
            XApiClient.validAllowedHostSuffixes(JSONArray().put("FXTwitter.COM"))
        )
    }

    @Test fun validAllowedHostSuffixesRejectsMalformed() {
        // scheme / 端口 / 通配符 / 路径 / 单标签 / 空数组 / 超量——一律拒绝（不扩展）
        assertNull(XApiClient.validAllowedHostSuffixes(JSONArray().put("https://evil.com")))
        assertNull(XApiClient.validAllowedHostSuffixes(JSONArray().put("evil.com:8443")))
        assertNull(XApiClient.validAllowedHostSuffixes(JSONArray().put("*.evil.com")))
        assertNull(XApiClient.validAllowedHostSuffixes(JSONArray().put("evil.com/path")))
        assertNull(XApiClient.validAllowedHostSuffixes(JSONArray().put("localhost")))
        assertNull(XApiClient.validAllowedHostSuffixes(JSONArray().put("evil..com")))
        assertNull(XApiClient.validAllowedHostSuffixes(JSONArray().put("-evil.com")))
        assertNull(XApiClient.validAllowedHostSuffixes(JSONArray()))
        assertNull(XApiClient.validAllowedHostSuffixes(null))
        assertNull(
            XApiClient.validAllowedHostSuffixes(
                JSONArray().apply { repeat(21) { put("h$it.example.com") } }
            )
        )
        // 混入一条非法 → 整体拒绝
        assertNull(
            XApiClient.validAllowedHostSuffixes(
                JSONArray().put("ok.example").put("*.evil.com")
            )
        )
    }

    // ---------- validEngineHashes：引擎 pinned 哈希形状 ----------

    @Test fun validEngineHashesAcceptsWellFormed() {
        val raw = JSONObject()
            .put("2025.11.12", "89A0D9058EA9018E380B7771898FF46E393A1986DCD13FEF331693C87CE1FCA4")
            .put("2026.11.23", "e8665ed64d6b9172773e812f891fb707a0cb1ee8d9ef4fc1acb00cabee4c5256")
        val out = XApiClient.validEngineHashes(raw)
        // 大写 hash 归一为小写带回（哈希一致性校验大小写不敏感）
        assertEquals(
            "89a0d9058ea9018e380b7771898ff46e393a1986dcd13fef331693c87ce1fca4",
            out?.get("2025.11.12")
        )
        assertTrue(out!!.containsKey("2026.11.23"))
    }

    @Test fun validEngineHashesRejectsMalformed() {
        val cases = listOf(
            JSONObject().put("2025.11.12", "not-a-hash"),                  // 非 hex
            JSONObject().put("2025.11.12", "abc"),                          // 过短
            JSONObject().put("bad version key!", "a".repeat(64)),           // version 形状非法
            JSONObject(),                                                   // 空对象
            JSONObject().put("v1", "a".repeat(64)).put("v2", "b".repeat(64))
                .put("v3", "c".repeat(64)).put("v4", "d".repeat(64))
                .put("v5", "e".repeat(64)).put("v6", "f".repeat(64))
                .put("v7", "0".repeat(64)).put("v8", "1".repeat(64))
                .put("v9", "2".repeat(64)).put("v10", "3".repeat(64))
                .put("v11", "4".repeat(64)).put("v12", "5".repeat(64))
                .put("v13", "6".repeat(64)).put("v14", "7".repeat(64))
                .put("v15", "8".repeat(64)).put("v16", "9".repeat(64))
                .put("v17", "a".repeat(64)).put("v18", "b".repeat(64))
                .put("v19", "c".repeat(64)).put("v20", "d".repeat(64))
                .put("v21", "e".repeat(64))                                  // 超 20 条
        )
        cases.forEach { raw ->
            assertNull("应拒绝: $raw", XApiClient.validEngineHashes(raw))
        }
        assertNull(XApiClient.validEngineHashes(null))
    }
}
