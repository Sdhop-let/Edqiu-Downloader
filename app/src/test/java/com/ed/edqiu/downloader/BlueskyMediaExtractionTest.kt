package com.ed.edqiu.downloader

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * BlueskyPostResolver.extractMedias 媒体提取矩阵（任务书 6.3，阶段 3 独立补测）。
 *
 * 响应形状按真实解析代码（extractMedias/collectImages/collectVideo）反推，
 * 样本数据全虚构（did/cid/URL 均为占位，不含真实账号）。
 * 覆盖口径（与 BlueskyPostResolver KDoc 一致）：
 * - embed.images / recordWithMedia.media.images → fullsize（缺失退 thumb）；
 * - embed.video / recordWithMedia.media.video → playlist（PDS blob HLS）；
 * - 引用帖（record）与外链卡（external）的媒体不属于本帖 → 跳过；
 * - 类型判定只认 `$type` 标记，不猜类名。
 */
class BlueskyMediaExtractionTest {

    // ==================== 样本构造（形状对齐 AppView getPosts embed 节点） ====================

    private val CDN = "https://cdn.bsky.app"
    private val PDS = "https://pds-fake.example"

    private fun imageJson(thumb: String, fullsize: String): JSONObject =
        JSONObject().put("thumb", thumb).put("fullsize", fullsize).put("alt", "")

    private fun thumbUrl(cid: String) = "$CDN/img/feed_thumbnail/plain/did:plc:fake0001/$cid@jpeg"
    private fun fullsizeUrl(cid: String) = "$CDN/img/feed_fullsize/plain/did:plc:fake0001/$cid@jpeg"

    private fun imagesEmbed(images: List<JSONObject>): JSONObject =
        JSONObject()
            .put("\$type", "app.bsky.embed.images")
            .put("images", JSONArray(images))

    private fun videoEmbed(playlist: String, thumbnail: String? = null): JSONObject {
        val node = JSONObject().put("\$type", "app.bsky.embed.video").put("playlist", playlist)
        thumbnail?.let { node.put("thumbnail", it) }
        return node
    }

    /** recordWithMedia：媒体在 media 子对象，引用帖在 record（应被跳过）。 */
    private fun recordWithMedia(media: JSONObject): JSONObject =
        JSONObject()
            .put("\$type", "app.bsky.embed.recordWithMedia")
            .put("media", media)
            .put("record", JSONObject()
                .put("\$type", "app.bsky.embed.record")
                .put("record", imagesEmbed(listOf(imageJson(thumbUrl("cidQuoted"), fullsizeUrl("cidQuoted"))))))

    private fun extract(embed: JSONObject?) = BlueskyPostResolver.extractMedias(embed)

    // ==================== 图片：embed.images ====================

    @Test fun imagesUseFullsizeWithThumbAsPreview() {
        val embed = imagesEmbed(listOf(
            imageJson(thumbUrl("cidA"), fullsizeUrl("cidA")),
            imageJson(thumbUrl("cidB").replace("jpeg", "png"), fullsizeUrl("cidB").replace("jpeg", "png")),
        ))
        val medias = extract(embed)
        assertEquals(2, medias.size)
        assertEquals("image", medias[0].kind)
        assertEquals(fullsizeUrl("cidA"), medias[0].url)
        assertEquals(thumbUrl("cidA"), medias[0].thumbnail)
        assertEquals("jpg", medias[0].ext)
        assertEquals("orig", medias[0].quality)
        assertEquals("png", medias[1].ext)
    }

    @Test fun imageFallsBackToThumbWhenFullsizeMissing() {
        val embed = imagesEmbed(listOf(imageJson(thumbUrl("cidC"), "")))
        val medias = extract(embed)
        assertEquals(1, medias.size)
        assertEquals(thumbUrl("cidC"), medias[0].url)
    }

    @Test fun imageSkippedWhenBothUrlsBlank() {
        val embed = imagesEmbed(listOf(imageJson("", "")))
        assertTrue(extract(embed).isEmpty())
    }

    @Test fun imageOrderPreserved() {
        val embed = imagesEmbed(listOf(
            imageJson(thumbUrl("cid1"), fullsizeUrl("cid1")),
            imageJson(thumbUrl("cid2"), fullsizeUrl("cid2")),
            imageJson(thumbUrl("cid3"), fullsizeUrl("cid3")),
        ))
        assertEquals(
            listOf(fullsizeUrl("cid1"), fullsizeUrl("cid2"), fullsizeUrl("cid3")),
            extract(embed).map { it.url }
        )
    }

    @Test fun imageExtensionInference() {
        // 从 URL 尾部尺寸后缀推断（@jpeg 默认档；大小写宽容；无后缀退 jpg）
        val exts = listOf(
            "https://cdn.fake/img/a@png" to "png",
            "https://cdn.fake/img/b@webp" to "webp",
            "https://cdn.fake/img/c@JPEG" to "jpg",
            "https://cdn.fake/img/d@PNG" to "png",
            "https://cdn.fake/img/e" to "jpg",
        ).map { (url, _) -> extract(imagesEmbed(listOf(imageJson(url, url)))).single().ext }
        assertEquals(listOf("png", "webp", "jpg", "png", "jpg"), exts)
    }

    // ==================== 视频：embed.video ====================

    @Test fun videoUsesPlaylistAsHlsSource() {
        val embed = videoEmbed(
            "$PDS/xrpc/com.atproto.sync.getBlob?did=did:plc:fake0001&cid=bafyvid1",
            thumbnail = thumbUrl("cidvid")
        )
        val medias = extract(embed)
        assertEquals(1, medias.size)
        assertEquals("video", medias[0].kind)
        assertEquals("mp4", medias[0].ext)
        assertEquals("hls", medias[0].quality)
        assertEquals(thumbUrl("cidvid"), medias[0].thumbnail)
    }

    @Test fun videoThumbnailNullWhenAbsent() {
        val medias = extract(videoEmbed("$PDS/blob1"))
        assertNull(medias.single().thumbnail)
    }

    @Test fun videoWithoutPlaylistSkipped() {
        val embed = JSONObject().put("\$type", "app.bsky.embed.video")
        assertTrue(extract(embed).isEmpty())
    }

    // ==================== recordWithMedia：媒体与引用帖分离 ====================

    @Test fun recordWithMediaImagesCollectedAndQuotedPostIgnored() {
        // 本帖图 1 张 + 引用帖图 1 张 → 只收本帖媒体 1 张（「只收本帖媒体」口径）
        val embed = recordWithMedia(imagesEmbed(listOf(imageJson(thumbUrl("cidMain"), fullsizeUrl("cidMain")))))
        val medias = extract(embed)
        assertEquals(1, medias.size)
        assertEquals(fullsizeUrl("cidMain"), medias[0].url)
    }

    @Test fun recordWithMediaVideoCollected() {
        val embed = recordWithMedia(videoEmbed("$PDS/blob2"))
        assertEquals(listOf("video"), extract(embed).map { it.kind })
    }

    @Test fun recordWithMediaWithoutMediaObjectEmpty() {
        val embed = JSONObject()
            .put("\$type", "app.bsky.embed.recordWithMedia")
            .put("record", JSONObject())
        assertTrue(extract(embed).isEmpty())
    }

    // ==================== 非本帖媒体与未知类型（负样本） ====================

    @Test fun quotedRecordOnlyYieldsNothing() {
        // 纯引用帖（无本帖媒体）→ 空 → resolve 层抛 NoMediaException
        val embed = JSONObject()
            .put("\$type", "app.bsky.embed.record")
            .put("record", JSONObject())
        assertTrue(extract(embed).isEmpty())
    }

    @Test fun externalCardYieldsNothing() {
        // 外链卡（embed.external）媒体不属于本帖
        val embed = JSONObject()
            .put("\$type", "app.bsky.embed.external")
            .put("external", JSONObject().put("uri", "https://example.fake/photo.jpg"))
        assertTrue(extract(embed).isEmpty())
    }

    @Test fun unknownTypeFallsThrough() {
        val embed = JSONObject()
            .put("\$type", "app.bsky.embed.futureUnknown")
            .put("images", JSONArray())
        assertTrue(extract(embed).isEmpty())
    }

    @Test fun embedWithoutTypeMarkerYieldsNothing() {
        // 只认 `$type` 判定，不依赖类名猜测：缺标记不收（防误收形状不符数据）
        val embed = JSONObject().put("images", JSONArray(listOf(imageJson(thumbUrl("x"), fullsizeUrl("x")))))
        assertTrue(extract(embed).isEmpty())
    }

    @Test fun nullEmbedYieldsNothing() {
        assertTrue(extract(null).isEmpty())
    }
}
