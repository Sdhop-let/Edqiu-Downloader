package com.ed.edqiu.data.xapi

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNotNull
import org.junit.Test

class XApiClientEndpointTest {

    @Test fun validFxHostsAcceptsHttpsHostList() {
        // 2026-11-28 P1-3：默认域后缀白名单（fxtwitter.com 系）内主机 + 可选端口
        val raw = JSONArray().put("https://api.fxtwitter.com").put("https://mirror.fxtwitter.com:8443")
        assertEquals(
            listOf("https://api.fxtwitter.com", "https://mirror.fxtwitter.com:8443"),
            XApiClient.validFxHosts(raw)
        )
    }

    @Test fun validFxHostsRejectsGarbageAndOversized() {
        // 形状白名单：非 https / 带路径 / 超过 5 条 / 空数组——一律整体拒绝（保留原值）
        assertNull(XApiClient.validFxHosts(JSONArray().put("http://api.fxtwitter.com")))
        assertNull(XApiClient.validFxHosts(JSONArray().put("https://api.fxtwitter.com/Twitter/status/")))
        assertNull(XApiClient.validFxHosts(JSONArray().put("not a url")))
        assertNull(XApiClient.validFxHosts(JSONArray()))
        assertNull(
            XApiClient.validFxHosts(
                JSONArray().apply {
                    repeat(6) { put("https://h$it.example.com") }
                }
            )
        )
    }

    @Test fun validBskyEndpointAcceptsOnlyHttpsHost() {
        assertEquals("https://public.api.bsky.app", XApiClient.validBskyEndpoint("https://public.api.bsky.app"))
        assertNull(XApiClient.validBskyEndpoint("http://public.api.bsky.app"))
        assertNull(XApiClient.validBskyEndpoint("https://public.api.bsky.app/xrpc/app.bsky.feed.getAuthorFeed"))
        assertNull(XApiClient.validBskyEndpoint(""))
        assertNull(XApiClient.validBskyEndpoint(null))
    }

    @Test fun validBskyMediaHostsAcceptsHttpsHostList() {
        // E-0.1.3：媒体直下主机替换列表——与 fxHosts 同形状（https 主机 + 可选端口），
        // 白名单基准 bsky.app / bsky.social 生态域
        assertEquals(
            listOf("https://cdn.bsky.app", "https://mirror.bsky.social:8443"),
            XApiClient.validBskyMediaHosts(
                JSONArray().put("https://cdn.bsky.app").put("https://mirror.bsky.social:8443")
            )
        )
    }

    @Test fun validBskyMediaHostsRejectsGarbage() {
        // 垃圾值整体拒绝（保留原值），绝不清空回默认
        assertNull(XApiClient.validBskyMediaHosts(JSONArray().put("http://bsky.social")))
        assertNull(XApiClient.validBskyMediaHosts(JSONArray().put("https://h/xrpc/com.atproto.sync.getBlob")))
        assertNull(XApiClient.validBskyMediaHosts(JSONArray()))
        assertNull(XApiClient.validBskyMediaHosts(null))
    }

    @Test fun manifestWithFxAndBskyFieldsIsValidated() {
        // 与仓库 x_api_manifest.json 同构：fxHosts + bskyEndpoint 可选字段全部校验通过
        val body = """
            {
              "schema": 1,
              "bearer": "AAAAAAAAAAAAAAAAAAAAANRILgAAAAAAnNwIzUejRCOuH5E6I8xnZz4puTs%3D1Zv7ttfk8LF81IUq16cHjhLTvJu4FA33AGWWjCpTnA",
              "queryIds": {"userByScreenName": "sLVLhk0bGj3MVFEKTdax1w", "userTweets": "E3opETHurmVJflFsUBVuUQ"},
              "fxHosts": ["https://api.fxtwitter.com", "https://api-mirror.fxtwitter.com"],
              "bskyEndpoint": "https://public.api.bsky.app"
            }
        """.trimIndent()
        val json = org.json.JSONObject(body)
        val hosts = XApiClient.validFxHosts(json.optJSONArray("fxHosts"))
        assertEquals(listOf("https://api.fxtwitter.com", "https://api-mirror.fxtwitter.com"), hosts)
        assertEquals("https://public.api.bsky.app", XApiClient.validBskyEndpoint(json.optString("bskyEndpoint")))
    }

    @Test fun validWebdavPresetsAcceptsCompleteCloudOwnedProviderList() {
        val raw = org.json.JSONArray(
            """
            [
              {"id":"alipan_cd2","name":"阿里云盘（经 CloudDrive2）","serverUrlTemplate":"http://<内网IP>:19798/dav","remotePathTemplate":"/阿里/Edqiu","description":"先在 CloudDrive2 挂载","needsMembership":false},
              {"id":"jianguoyun","name":"坚果云","serverUrlTemplate":"https://dav.jianguoyun.com/dav/","remotePathTemplate":"/Edqiu","description":"使用应用密码","needsMembership":false}
            ]
            """.trimIndent()
        )
        val out = checkNotNull(XApiClient.validWebdavPresets(raw)) { "完整云控列表应通过" }
        assertEquals(2, out.size)
        assertEquals("alipan_cd2", out[0].id)
        assertEquals("/阿里/Edqiu", out[0].remotePathTemplate)
        assertEquals("坚果云", out[1].name)
        assertEquals("https://dav.jianguoyun.com/dav/", out[1].serverUrlTemplate)
    }

    @Test fun validWebdavPresetsAcceptsCloudCreatedProvidersAndExtendedFields() {
        val raw = JSONArray(
            """
            [
              {"id":"alipan_cd2","name":"阿里云盘（经 CloudDrive2）","serverUrlTemplate":"http://<内网IP>:19798/dav","remotePathTemplate":"/阿里云盘/Edqiu","description":"先在 CloudDrive2 挂载阿里云盘。","needsMembership":false},
              {"id":"jianguoyun","name":"坚果云","serverUrlTemplate":"https://dav.jianguoyun.com/dav/","remotePathTemplate":"/Edqiu","description":"使用第三方应用密码","needsMembership":true}
            ]
            """.trimIndent()
        )
        val out = checkNotNull(XApiClient.validWebdavPresets(raw))
        assertEquals(2, out.size)
        assertEquals("/阿里云盘/Edqiu", out[0].remotePathTemplate)
        assertEquals(false, out[0].needsMembership)
        assertEquals(true, out[1].needsMembership)
    }

    @Test fun validWebdavPresetsRejectsIncompleteCloudRecordAndReservedCustomId() {
        assertNull(XApiClient.validWebdavPresets(JSONArray("""[{"id":"new_drive","name":"新网盘"}]""")))
        assertNull(XApiClient.validWebdavPresets(JSONArray("""[{"id":"custom","name":"覆盖自定义","serverUrlTemplate":"https://example.com/dav"}]""")))
    }

    @Test fun validWebdavPresetsAllowsExplicitEmptyListToClearCloudProviders() {
        assertEquals(0, XApiClient.validWebdavPresets(JSONArray())?.size)
    }

    @Test fun validWebdavPresetsRejectsDuplicateIds() {
        assertNull(XApiClient.validWebdavPresets(JSONArray("""[{"id":"new_drive","name":"A","serverUrlTemplate":"https://a.example"},{"id":"new_drive","name":"B","serverUrlTemplate":"https://b.example"}]""")))
    }

    @Test fun webdavCloudMergeAddsProviderAndKeepsCustomLast() {
        val override = checkNotNull(XApiClient.validWebdavPresets(
            JSONArray("""[{"id":"alipan_cd2","name":"阿里云盘（经 CD2）","serverUrlTemplate":"http://<内网IP>:19798/dav","remotePathTemplate":"/阿里","description":"挂载后连接","needsMembership":false}]""")
        )).single()
        val providers = com.ed.edqiu.ui.screens.webDavProvidersWithCloud(listOf(override))
        assertEquals(2, providers.size)
        assertEquals("阿里云盘（经 CD2）", providers[0].name)
        assertEquals("/阿里", providers[0].remotePathTemplate)
        assertEquals("custom", providers.last().id)
        assertTrue(providers.none { it.id == "123pan" })
        assertEquals(listOf("custom"), com.ed.edqiu.ui.screens.webDavProvidersWithCloud(emptyList()).map { it.id })
    }

    @Test fun webdavFormDefaultsFillTemplatesAndKeepSavedValues() {
        val overrides = checkNotNull(
            XApiClient.validWebdavPresets(
                JSONArray(
                    """[
                    {"id":"clouddrive2","name":"WebDAV 服务","serverUrlTemplate":"http://<内网IP>:19798/dav","remotePathTemplate":"/","description":"局域网 WebDAV"},
                    {"id":"alipan_clouddrive2","name":"阿里云盘（经 WebDAV 中转）","serverUrlTemplate":"http://<内网IP>:19798/dav","remotePathTemplate":"/阿里云盘/Edqiu","description":"先挂载，非官方直连"},
                    {"id":"ctfile","name":"城通网盘","serverUrlTemplate":"https://dav.ctfile.com/ws<用户ID>","remotePathTemplate":"","description":"仅会员可用","needsMembership":true}
                    ]""".trimIndent()
                )
            )
        )
        val providers = com.ed.edqiu.ui.screens.webDavProvidersWithCloud(overrides)

        val cloudDrive = checkNotNull(providers.firstOrNull { it.id == "clouddrive2" })
        val cloudDriveDefaults = com.ed.edqiu.ui.screens.webDavProviderFormDefaults(
            cloudDrive, savedServerUrl = "", savedRemotePath = "", hasSavedConfig = false,
        )
        assertEquals("http://<内网IP>:19798/dav", cloudDriveDefaults.serverUrl)
        assertEquals("/", cloudDriveDefaults.remotePath)

        val aliPan = checkNotNull(providers.firstOrNull { it.id == "alipan_clouddrive2" })
        val aliPanDefaults = com.ed.edqiu.ui.screens.webDavProviderFormDefaults(aliPan, "", "", hasSavedConfig = false)
        assertTrue(aliPan.description.contains("非官方直连"))
        assertEquals("/阿里云盘/Edqiu", aliPanDefaults.remotePath)
        val saved = com.ed.edqiu.ui.screens.webDavProviderFormDefaults(
            aliPan, "https://saved.example/dav", "/mine", hasSavedConfig = true,
        )
        assertEquals("https://saved.example/dav", saved.serverUrl)
        assertEquals("/mine", saved.remotePath)
        // An intentionally blank path in a tested/saved account stays blank instead of being reset to the cloud template.
        assertEquals("", com.ed.edqiu.ui.screens.webDavProviderFormDefaults(
            aliPan, "https://saved.example/dav", "", hasSavedConfig = true,
        ).remotePath)

        val ctfile = checkNotNull(providers.firstOrNull { it.id == "ctfile" })
        assertTrue(ctfile.needsMembership)
        assertEquals("", com.ed.edqiu.ui.screens.webDavProviderFormDefaults(ctfile, "", "", hasSavedConfig = false).remotePath)
        assertEquals("", com.ed.edqiu.ui.screens.webDavProviderFormDefaults(
            ctfile, "https://saved.example/dav", "/legacy-subdir", hasSavedConfig = true,
        ).remotePath)
        val custom = checkNotNull(providers.firstOrNull { it.id == "custom" })
        val customDefaults = com.ed.edqiu.ui.screens.webDavProviderFormDefaults(custom, "", "", hasSavedConfig = false)
        assertEquals("", customDefaults.serverUrl)
        assertEquals("", customDefaults.remotePath)
    }

    @Test fun validWebdavPresetsRejectsMalformed() {
        val cases = listOf(
            """[{"id": "UPPER", "serverUrlTemplate": "https://x.com"}]""",   // id 大写
            """[{"id": "123pan", "serverUrlTemplate": "ftp://x.com"}]""",    // 非 http(s)
            """[{"id": "123pan", "serverUrlTemplate": "https://x.com  空格"}]""", // 含空白
            """[{"id": "123pan", "name": ""}]""",                            // name 显式空串
            """[{"no_id": true}]""",
        )
        cases.forEach { body ->
            try {
                XApiClient.validWebdavPresets(org.json.JSONArray(body))
                error("应拒绝: $body")
            } catch (expected: Exception) {
                assertTrue(expected is IllegalArgumentException || expected is IllegalStateException)
            }
        }
        assertEquals(0, XApiClient.validWebdavPresets(JSONArray())?.size)
    }

    @Test fun validAnnouncementsAcceptsWellFormed() {
        val raw = org.json.JSONArray(
            """
            [
              {"id": "e012-signature-note", "severity": "warn", "text": "v1.9.10 以下须卸载重装", "url": "https://github.com/Sdhop-let/Edqiu-Downloader/releases", "maxApp": 101},
              {"id": "maintenance-1", "text": "FXTwitter 官方实例故障中，已自动切换镜像", "once": false}
            ]
            """.trimIndent()
        )
        val out = checkNotNull(XApiClient.validAnnouncements(raw)) { "合法公告应通过" }
        assertEquals(2, out.size)
        assertEquals("warn", out[0].severity)
        assertEquals(101, out[0].maxApp)
        assertEquals(false, out[1].once)
        assertNull(out[1].url)
    }

    @Test fun validAnnouncementsRejectsMalformed() {
        val cases = listOf(
            """[{"text": "缺 id"}]""",
            """[{"id": "a", "text": ""}]""",                                     // 空 text
            """[{"id": "a", "text": "x", "severity": "critical"}]""",            // severity 白名单外
            """[{"id": "a", "text": "x", "url": "http://insecure.example.com"}]""", // 非 https
            """[{"id": "a", "text": "x", "minApp": -1}]""",                      // 负数版本
            """[]""",
            """[{"id": "a", "text": "x"}, {"id": "b", "text": "y"}]"""           // 2 条合法
        )
        cases.dropLast(1).forEach { body ->
            try {
                XApiClient.validAnnouncements(org.json.JSONArray(body))
                error("应拒绝: $body")
            } catch (expected: Exception) {
                assertTrue(expected is IllegalArgumentException || expected is IllegalStateException)
            }
        }
        assertEquals(2, XApiClient.validAnnouncements(org.json.JSONArray(cases.last()))?.size)
    }
}
