package com.ed.edqiu.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * 引擎更新完整性门禁（2026-11-28 P1-1 加固）单测：
 * 哈希校验通过 / 失败 / 无哈希拒绝（镜像降级安全失败）+ 官方 SHA2-256SUMS 解析。
 */
class YtdlpEngineHashGuardTest {

    @Test fun allowDownloadPolicyRejectsMirrorWithoutHash() {
        // 官方直连信任根 = GitHub TLS：无哈希可放行（等价旧链路）
        assertTrue(YtdlpEngineUpdater.allowDownload(viaMirror = false, expectedSha256 = null))
        assertTrue(YtdlpEngineUpdater.allowDownload(viaMirror = false, expectedSha256 = "ab"))
        // 镜像通道无哈希 = 拒绝安装（安全失败），有 pinned/官方 SUMS 哈希才放行
        assertFalse(YtdlpEngineUpdater.allowDownload(viaMirror = true, expectedSha256 = null))
        assertTrue(YtdlpEngineUpdater.allowDownload(viaMirror = true, expectedSha256 = "ab"))
    }

    @Test fun sha256HexMatchesKnownVectorAndCaseInsensitiveVerify() {
        val file = java.io.File.createTempFile("hash-guard", ".bin")
        try {
            file.writeBytes("abc".toByteArray())
            // SHA-256 已知向量：sha256("abc")
            assertEquals(
                "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                YtdlpEngineUpdater.sha256Hex(file)
            )
            // 哈希校验通过（期望值大小写不敏感）
            assertTrue(
                YtdlpEngineUpdater.verifyFileSha256(
                    file,
                    "BA7816BF8F01CFEA414140DE5DAE2223B00361A396177A9CB410FF61F20015AD"
                )
            )
            // 哈希校验失败（哪怕只差一位）
            assertFalse(
                YtdlpEngineUpdater.verifyFileSha256(
                    file,
                    "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ae"
                )
            )
        } finally {
            file.delete()
        }
    }

    @Test fun sha256HexStreamsLargeFile() {
        // 3MB（真实 zipapp 量级）流式读取稳定且输出形状合法
        val file = java.io.File.createTempFile("hash-guard-large", ".bin")
        try {
            val chunk = ByteArray(128 * 1024) { (it % 251).toByte() }
            file.outputStream().use { out -> repeat(24) { out.write(chunk) } }
            val hex = YtdlpEngineUpdater.sha256Hex(file)
            assertTrue(hex.matches(Regex("^[0-9a-f]{64}$")))
            assertEquals(hex, YtdlpEngineUpdater.sha256Hex(file))
            // 任意单字节被篡改后哈希必然变化（内容完整性语义）
            val bytes = file.readBytes()
            bytes[bytes.size / 2] = (bytes[bytes.size / 2] + 1).toByte()
            file.writeBytes(bytes)
            assertTrue(YtdlpEngineUpdater.sha256Hex(file) != hex)
        } finally {
            file.delete()
        }
    }

    @Test fun parseSha256SumsExtractsExactAssetEntry() {
        // 2025.11.12 官方 SHA2-256SUMS 实取形态：`<hash>␠␠<filename>` 每资产一行
        val sums = """
            9f8b03a37125854895a7eebf50a605e34e7ec3bd2444931eff377f3ccec50e96  yt-dlp.exe
            89a0d9058ea9018e380b7771898ff46e393a1986dcd13fef331693c87ce1fca4  yt-dlp
            561ead2e2991f11789d3cd9f9b5a2eee2641a587e2cfc1ee9631c7c1d851c0ec  yt-dlp.tar.gz
        """.trimIndent()
        // 文件名精确匹配，不误中 yt-dlp.exe / yt-dlp.tar.gz 等前缀兄弟资产
        assertEquals(
            "89a0d9058ea9018e380b7771898ff46e393a1986dcd13fef331693c87ce1fca4",
            YtdlpEngineUpdater.parseSha256Sums(sums, "yt-dlp")
        )
        // 单空格分隔同样解析
        assertEquals(
            "89a0d9058ea9018e380b7771898ff46e393a1986dcd13fef331693c87ce1fca4",
            YtdlpEngineUpdater.parseSha256Sums(sums.replace("  ", " "), "yt-dlp")
        )
    }

    @Test fun parseSha256SumsRejectsMissingOrMalformed() {
        val malformed = listOf(
            "no sums here",                                             // 无任何条目
            "zz7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad  yt-dlp", // 非 hex
            "ba7816bf  yt-dlp",                                         // 哈希过短
            "89a0d9058ea9018e380b7771898ff46e393a1986dcd13fef331693c87ce1fca4  yt-dlp.exe" // 只有兄弟资产
        )
        malformed.forEach { body ->
            try {
                YtdlpEngineUpdater.parseSha256Sums(body, "yt-dlp")
                fail("应拒绝: $body")
            } catch (expected: IllegalStateException) {
                assertTrue(expected.message!!.contains("yt-dlp"))
            }
        }
    }

    @Test fun sha256SumsUrlDerivesOnlyFromOfficialDomain() {
        // 官方 github.com 资产 → 同目录 SHA2-256SUMS
        assertEquals(
            "https://github.com/yt-dlp/yt-dlp/releases/download/2025.11.12/SHA2-256SUMS",
            YtdlpEngineUpdater.sha256SumsUrlFor(
                "https://github.com/yt-dlp/yt-dlp/releases/download/2025.11.12/yt-dlp"
            )
        )
        // 镜像前缀 URL 不派生（镜像 SUMS 与镜像二进制同源，绝不作哈希来源）
        assertNull(
            YtdlpEngineUpdater.sha256SumsUrlFor(
                "https://gh-proxy.com/https://github.com/yt-dlp/yt-dlp/releases/download/2025.11.12/yt-dlp"
            )
        )
        assertNull(YtdlpEngineUpdater.sha256SumsUrlFor("https://github.com/"))
    }

    @Test fun parseReleaseCarriesSumsAssetUrl() {
        // release JSON 显式含 SHA2-256SUMS 资产时直接采用
        val withSums = """
            {
              "tag_name": "2026.11.23",
              "name": "yt-dlp 2026.11.23",
              "assets": [
                {"name": "yt-dlp", "browser_download_url": "https://github.com/yt-dlp/yt-dlp/releases/download/2026.11.23/yt-dlp", "size": 3073072},
                {"name": "SHA2-256SUMS", "browser_download_url": "https://github.com/yt-dlp/yt-dlp/releases/download/2026.11.23/SHA2-256SUMS", "size": 1596}
              ]
            }
        """.trimIndent()
        assertEquals(
            "https://github.com/yt-dlp/yt-dlp/releases/download/2026.11.23/SHA2-256SUMS",
            YtdlpEngineUpdater.parseRelease(withSums).sha256SumsUrl
        )
        // 无 SUMS 资产时从官方直链派生（官方 release 每版均随发）
        val withoutSums = """
            {
              "tag_name": "2026.11.23",
              "name": "yt-dlp 2026.11.23",
              "assets": [
                {"name": "yt-dlp", "browser_download_url": "https://github.com/yt-dlp/yt-dlp/releases/download/2026.11.23/yt-dlp", "size": 3073072}
              ]
            }
        """.trimIndent()
        assertEquals(
            "https://github.com/yt-dlp/yt-dlp/releases/download/2026.11.23/SHA2-256SUMS",
            YtdlpEngineUpdater.parseRelease(withoutSums).sha256SumsUrl
        )
    }

    @Test fun parseManifestAcceptsOptionalPinnedSha256() {
        val manifest = """
            {
              "lastKnownGood": {
                "version": "2025.11.12",
                "assetUrl": "https://github.com/yt-dlp/yt-dlp/releases/download/2025.11.12/yt-dlp",
                "size": 3170726,
                "sha256": "89A0D9058EA9018E380B7771898FF46E393A1986DCD13FEF331693C87CE1FCA4"
              }
            }
        """.trimIndent()
        // pinned 哈希归一为小写带回（大小写不敏感校验的依据）
        assertEquals(
            "89a0d9058ea9018e380b7771898ff46e393a1986dcd13fef331693c87ce1fca4",
            YtdlpEngineUpdater.parseManifest(manifest).sha256
        )
        // 无 sha256 字段 = 旧清单，向后兼容
        val legacy = """
            {"lastKnownGood":{"version":"2025.11.12","assetUrl":"https://github.com/x/yt-dlp","size":1}}
        """.trimIndent()
        assertNull(YtdlpEngineUpdater.parseManifest(legacy).sha256)
        // 形状非法（非 64 hex）必须拒绝
        try {
            YtdlpEngineUpdater.parseManifest(
                """{"lastKnownGood":{"version":"v1","assetUrl":"https://github.com/x/yt-dlp","sha256":"not-hex"}}"""
            )
            fail("sha256 形状非法应被拒绝")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message!!.contains("sha256"))
        }
    }
}
