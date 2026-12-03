package com.ed.edqiu.data.xapi

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 云控配置文件（cloud_config.json，2026-11-29）单测：
 * forceUpdate/flags 白名单校验矩阵 + 强更门槛合并语义（cloud 权威 / legacy 回退）。
 * 纯 JVM（org.json test 依赖），无 Robolectric/Android 框架依赖。
 */
class CloudConfigTest {

    // ── validForceUpdate 校验矩阵 ──

    @Test
    fun `forceUpdate 合法形态全通过`() {
        val raw = JSONObject(
            """{"enabled": true, "minVersionCode": 103, "title": "重要更新", "message": "请升级"}"""
        )
        val f = XApiClient.validForceUpdate(raw)
        assertEquals(true, f?.enabled)
        assertEquals(103, f?.minVersionCode)
        assertEquals("重要更新", f?.title)
        assertEquals("请升级", f?.message)
    }

    @Test
    fun `forceUpdate 最小合法形态（仅 enabled）`() {
        val f = XApiClient.validForceUpdate(JSONObject("""{"enabled": false}"""))
        assertEquals(false, f?.enabled)
        assertEquals(0, f?.minVersionCode) // 缺省 0 = 不强制
        assertNull(f?.title)
        assertNull(f?.message)
    }

    @Test
    fun `forceUpdate 空白文案视为未提供`() {
        val f = XApiClient.validForceUpdate(
            JSONObject("""{"enabled": true, "minVersionCode": 104, "title": "  ", "message": ""}""")
        )
        assertNull(f?.title)
        assertNull(f?.message)
    }

    @Test
    fun `forceUpdate 非法形态整体拒绝`() {
        assertNull(XApiClient.validForceUpdate(null)) // 字段缺省 → null（不动落盘值）
        assertNull(XApiClient.validForceUpdate(JSONObject("""{"minVersionCode": 103}"""))) // 缺 enabled
        assertNull(XApiClient.validForceUpdate(JSONObject("""{"enabled": true, "minVersionCode": -1}""")))
        assertNull(XApiClient.validForceUpdate(JSONObject("""{"enabled": true, "minVersionCode": 1000000}""")))
        assertNull(XApiClient.validForceUpdate(JSONObject("""{"enabled": true, "title": "${"长".repeat(41)}"}""")))
        assertNull(XApiClient.validForceUpdate(JSONObject("""{"enabled": true, "message": "${"长".repeat(301)}"}""")))
    }

    // ── validFlags 校验矩阵 ──

    @Test
    fun `flags 合法形态全通过`() {
        val raw = JSONObject(
            """{"showBadge": true, "retryLimit": 3, "tipText": "自定义文本", "maxDays": 7}"""
        )
        val flags = XApiClient.validFlags(raw)
        assertEquals(4, flags?.size)
        assertEquals(true, flags?.get("showBadge"))
        assertEquals(3, flags?.get("retryLimit"))
        assertEquals("自定义文本", flags?.get("tipText"))
    }

    @Test
    fun `flags 空对象合法（显式清空）`() {
        assertEquals(emptyMap<String, Any>(), XApiClient.validFlags(JSONObject("{}")))
    }

    @Test
    fun `flags 非法形态整体拒绝`() {
        assertNull(XApiClient.validFlags(null)) // 字段缺省 → null（不动落盘值）
        assertNull(XApiClient.validFlags(JSONObject("""{"Uppercase": true}"""))) // key 形态不符
        assertNull(XApiClient.validFlags(JSONObject("""{"1num": true}"""))) // key 首字符数字
        assertNull(XApiClient.validFlags(JSONObject("""{"ok": [1,2]}"""))) // 数组值拒绝
        assertNull(XApiClient.validFlags(JSONObject("""{"ok": {"n": 1}}"""))) // 对象值拒绝
        assertNull(XApiClient.validFlags(JSONObject("""{"ok": 1.5}"""))) // 浮点拒绝
        assertNull(XApiClient.validFlags(JSONObject("""{"ok": "${"长".repeat(201)}"}"""))) // 文本超长
    }

    @Test
    fun `showDownloadDiagnostics is a typed flag consumer with safe default`() {
        val parsed = XApiClient.validFlags(JSONObject("""{"showDownloadDiagnostics": false}"""))!!
        val key = XApiClient.CloudFlagKeys.SHOW_DOWNLOAD_DIAGNOSTICS
        assertFalse(XApiClient.cloudFlagBooleanValue(parsed, key, default = true))
        assertTrue(XApiClient.cloudFlagBooleanValue(emptyMap(), key, default = true))
        assertTrue(XApiClient.cloudFlagBooleanValue(mapOf(key to "false"), key, default = true))
    }

    @Test
    fun `flags 整数越界与长文本边界`() {
        assertNull(XApiClient.validFlags(JSONObject("""{"big": 2147483648}"""))) // Int 溢出
        assertEquals(2147483647, XApiClient.validFlags(JSONObject("""{"max": 2147483647}"""))?.get("max"))
        assertEquals(
            "长".repeat(200),
            XApiClient.validFlags(JSONObject("""{"t": "${"长".repeat(200)}"}"""))?.get("t"),
        )
    }

    // ── effectiveForceMinVersionCode 合并语义 ──

    @Test
    fun `强更门槛合并 cloud 未落盘回退 legacy`() {
        assertEquals(103, CloudGateSupport.effectiveForceMinVersionCode(false, true, 104, 103))
        assertEquals(0, CloudGateSupport.effectiveForceMinVersionCode(false, true, 0, 0))
    }

    @Test
    fun `强更门槛合并 cloud 权威可关闭`() {
        // 作者云控 enabled=false → 强更关闭（即使 legacy 仍有门槛）
        assertEquals(0, CloudGateSupport.effectiveForceMinVersionCode(true, false, 104, 103))
        // enabled=true 且门槛 0 → 关闭
        assertEquals(0, CloudGateSupport.effectiveForceMinVersionCode(true, true, 0, 103))
        // enabled=true 门槛生效（不再回退 legacy）
        assertEquals(104, CloudGateSupport.effectiveForceMinVersionCode(true, true, 104, 103))
    }

    @Test
    fun `合并后走 shouldForceUpdate 判定一致`() {
        val gate = CloudGateSupport.effectiveForceMinVersionCode(true, true, 104, 103)
        assertTrue(CloudGateSupport.shouldForceUpdate(gate, 103))
        assertFalse(CloudGateSupport.shouldForceUpdate(gate, 104))
    }

    @Test
    fun `cloud config TTL is independent from a freshly updated manifest`() {
        val now = 10_000_000L
        val plan = XApiClient.cloudRefreshPlan(
            nowMs = now,
            manifestAtMs = now - 30_000L,
            manifestTtlMs = 24L * 60 * 60 * 1000,
            cloudConfigAtMs = now - XApiClient.CLOUD_CONFIG_TTL_MS - 1L,
        )
        assertFalse(plan.refreshManifest)
        assertTrue(plan.refreshCloudConfig)
    }

    @Test
    fun `first cloud config fetch is not hidden by a recent manifest timestamp`() {
        val now = 10_000_000L
        val plan = XApiClient.cloudRefreshPlan(
            nowMs = now,
            manifestAtMs = now - 1_000L,
            manifestTtlMs = 24L * 60 * 60 * 1000,
            cloudConfigAtMs = 0L,
        )
        assertFalse(plan.refreshManifest)
        assertTrue(plan.refreshCloudConfig)
    }

    @Test
    fun `manual refresh plan can force both cache families stale`() {
        val plan = XApiClient.cloudRefreshPlan(
            nowMs = 20_000L,
            manifestAtMs = 19_999L,
            manifestTtlMs = 0L,
            cloudConfigAtMs = 19_999L,
            cloudConfigTtlMs = 0L,
        )
        assertTrue(plan.refreshManifest)
        assertTrue(plan.refreshCloudConfig)
    }

    @Test
    fun `automatic cloud-control plan refreshes manifest and policy on the short control TTL`() {
        val now = 10_000_000L
        val lastSuccess = now - XApiClient.CLOUD_CONFIG_TTL_MS - 1L
        val plan = XApiClient.automaticCloudRefreshPlan(
            nowMs = now,
            manifestAtMs = lastSuccess,
            cloudConfigAtMs = lastSuccess,
            callerTtlMs = 7L * 24 * 60 * 60 * 1000,
            announcementTtlMs = 24L * 60 * 60 * 1000,
        )
        assertTrue(plan.refreshManifest)
        assertTrue(plan.refreshCloudConfig)
    }
}
