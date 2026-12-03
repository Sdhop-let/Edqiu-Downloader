package com.ed.edqiu.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * LogRedactor 脱敏规则单测（P2-2 修复）。
 * 所有样本均为虚构值，不含任何真实凭证。核心不变式：脱敏而非禁用——
 * 非敏感信息（常规参数、文件名、错误语义）必须保留，调试价值不丢失。
 */
class LogRedactorTest {

    // ==================== 规则 1：URL 敏感查询参数 ====================

    @Test fun urlSensitiveParamsRedacted() {
        val msg = "https://video.twimg.com/extTwVideo/1.mp4?tag=12&expire_ns=1780000000&sig=AbCdEfGhIjKlMnOp&dn=test"
        val out = LogRedactor.redact(msg)
        assertFalse(out.contains("AbCdEfGhIjKlMnOp"))
        assertFalse(out.contains("1780000000"))
        assertTrue(out.contains("tag=12"))
        assertTrue(out.contains("dn=test"))
        assertTrue(out.contains("sig=<redacted>"))
        assertTrue(out.contains("expire_ns=<redacted>"))
    }

    @Test fun urlAllSensitiveKeyVariantsRedacted() {
        val msg = "https://cdn.example.com/v.mp4?signature=s1&token=t1&auth=a1&expires=e1&key=k1&keyed=kd1&hash=h1&ok=keep"
        val out = LogRedactor.redact(msg)
        assertTrue(out.contains("signature=<redacted>"))
        assertTrue(out.contains("token=<redacted>"))
        assertTrue(out.contains("auth=<redacted>"))
        assertTrue(out.contains("expires=<redacted>"))
        assertTrue(out.contains("key=<redacted>"))
        assertTrue(out.contains("keyed=<redacted>"))
        assertTrue(out.contains("hash=<redacted>"))
        assertTrue(out.contains("ok=keep"))
    }

    @Test fun urlNormalParamsPreserved() {
        val msg = "https://host/file?id=123&dn=video&container=mp4&tag=3"
        assertEquals(msg, LogRedactor.redact(msg))
    }

    @Test fun urlSensitiveKeyCaseInsensitive() {
        val out = LogRedactor.redact("https://host/f.mp4?Signature=SECRETVALUE")
        assertFalse(out.contains("SECRETVALUE"))
        assertTrue(out.contains("Signature=<redacted>"))
    }

    // ==================== 规则 2：凭证头 ====================

    @Test fun cookieHeaderRedacted() {
        val out = LogRedactor.redact("request failed with Cookie: auth_token=FAKE123; ct0=FAKE456 and status 400")
        assertFalse(out.contains("FAKE123"))
        assertFalse(out.contains("FAKE456"))
        assertTrue(out.contains("Cookie: <redacted>"))
    }

    @Test fun setCookieHeaderRedacted() {
        val out = LogRedactor.redact("Set-Cookie: guest_id=FAKE789; Max-Age=31536000")
        assertFalse(out.contains("FAKE789"))
        assertTrue(out.contains("Set-Cookie: <redacted>"))
    }

    @Test fun authorizationBearerHeaderRedacted() {
        val out = LogRedactor.redact("Authorization: Bearer AAAAAAAAAAAAAAAAAAAAFAKE%3D")
        assertFalse(out.contains("AAAAAAAAAAAAAAAAAAAAFAKE"))
        assertTrue(out.contains("Authorization: <redacted>"))
    }

    @Test fun bareBearerTokenRedacted() {
        val out = LogRedactor.redact("sent bearer AAAAAAAAAAAAAAAAAAAAFAKE to host")
        assertFalse(out.contains("AAAAAAAAAAAAAAAAAAAAFAKE"))
        assertTrue(out.contains("bearer <redacted>"))
    }

    @Test fun xApiKeyHeaderRedacted() {
        val out = LogRedactor.redact("X-API-Key: fake-key-value-12345 rejected")
        assertFalse(out.contains("fake-key-value-12345"))
        assertTrue(out.contains("X-API-Key: <redacted>"))
    }

    // ==================== URL userinfo（Basic Auth）脱敏 ====================

    @Test fun urlBasicAuthCredentialsRedacted() {
        val out = LogRedactor.redact("sync failed at https://backup-user:FAKE_PASSWORD@nas.example.com/dav")
        assertFalse(out.contains("backup-user"))
        assertFalse(out.contains("FAKE_PASSWORD"))
        assertTrue(out.contains("https://<redacted>@nas.example.com/dav"))
    }

    // ==================== 规则 3：邮箱本地名打码 ====================

    @Test fun emailLocalPartMasked() {
        val out = LogRedactor.redact("account someone@example.com sync failed")
        assertTrue(out.contains("so***@example.com"))
        assertFalse(out.contains("someone@example.com"))
    }

    @Test fun shortEmailLocalPartMasked() {
        val out = LogRedactor.redact("user a@b.co not found")
        assertEquals("user a***@b.co not found", out)
    }

    // ==================== 规则 4：绝对路径缩短 ====================

    @Test fun storageEmulatedPathShortenedKeepsFilename() {
        val out = LogRedactor.redact("scanned /storage/emulated/0/DCIM/Camera/video123.mp4 done")
        assertTrue(out.contains("…/Camera/video123.mp4"))
        assertFalse(out.contains("/storage/emulated/0"))
    }

    @Test fun dataUserPathShortened() {
        val out = LogRedactor.redact("cookie file /data/user/0/com.ed.edqiu/files/yt-dlp-cookies/twitter-1.txt deleted")
        assertTrue(out.contains("…/yt-dlp-cookies/twitter-1.txt"))
        assertFalse(out.contains("/data/user/0"))
    }

    @Test fun dataDataPathShortened() {
        val out = LogRedactor.redact("db at /data/data/com.ed.edqiu/databases/edqiu.db")
        assertTrue(out.contains("…/databases/edqiu.db"))
    }

    // ==================== 规则 5：超长截断 ====================

    @Test fun overlongMessageTruncated() {
        val long = "x".repeat(LogRedactor.MAX_LENGTH + 500)
        val out = LogRedactor.redact(long)
        assertTrue(out.length <= LogRedactor.MAX_LENGTH + "…[truncated]".length)
        assertTrue(out.endsWith("…[truncated]"))
    }

    @Test fun messageAtLimitNotTruncated() {
        val exact = "y".repeat(LogRedactor.MAX_LENGTH)
        assertEquals(exact, LogRedactor.redact(exact))
    }

    // ==================== 综合与边界 ====================

    @Test fun cleanMessageUnchanged() {
        val msg = "下载完成 video.mp4 (2048 字节) 第 1 次尝试"
        assertEquals(msg, LogRedactor.redact(msg))
    }

    @Test fun emptyMessageUnchanged() {
        assertEquals("", LogRedactor.redact(""))
    }

    @Test fun throwableMessageRedactedButStackTraceRetained() {
        val original = IllegalStateException("request https://nas.example.com/dav?token=FAKE_TOKEN")
        val expectedStack = original.stackTrace

        val safe = EdqiuLog.redactThrowableForLog(original)!!

        assertFalse(safe.toString().contains("FAKE_TOKEN"))
        assertTrue(safe.toString().contains("token=<redacted>"))
        assertTrue(safe.stackTrace.contentEquals(expectedStack))
        assertEquals(null, safe.cause)
    }

    @Test fun directoryScannerHistoryEntryStyleRedacted() {
        // 复刻 DirectoryScanner.kt:74 的泄露形态：历史 URL + 路径 + 作者名
        val msg = "Rebuilt history entry: url=https://video.twimg.com/1.mp4?tag=12&sig=FAKESIG&expire_ns=999," +
            " uploader=@someone, file=/storage/emulated/0/edqiu/author/media.mp4"
        val out = LogRedactor.redact(msg)
        assertFalse(out.contains("FAKESIG"))
        assertFalse(out.contains("expire_ns=999"))
        assertFalse(out.contains("/storage/emulated/0"))
        assertTrue(out.contains("sig=<redacted>"))
        assertTrue(out.contains("@someone")) // 作者名保留（非机密，调试有价值）
        assertTrue(out.contains("…/author/media.mp4"))
    }

    @Test fun webdavErrorBodyStyleRedacted() {
        // 复刻 WebDAV 失败日志形态：响应体回显账号邮箱 + 路径
        val msg = "PUT failed HTTP 500 body=<d:error><d:prop>/storage/emulated/0/backup/db.zip</d:prop>" +
            "<d:owner>admin@nas.example.com</d:owner></d:error>"
        val out = LogRedactor.redact(msg)
        assertTrue(out.contains("ad***@nas.example.com"))
        assertFalse(out.contains("/storage/emulated/0"))
        assertTrue(out.contains("…/backup/db.zip"))
    }
}
