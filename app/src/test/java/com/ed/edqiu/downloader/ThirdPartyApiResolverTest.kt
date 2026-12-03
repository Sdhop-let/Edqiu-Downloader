package com.ed.edqiu.downloader

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThirdPartyApiResolverTest {
    private val resolver = ThirdPartyApiResolver()

    @Test fun infersImageWhenProviderOmitsTypeButProvidesImageUrl() {
        val parsed = resolver.parseMedias(
            JSONObject("""{"data":{"medias":[{"image_url":"https://cdn.example/photo.webp?token=fake","thumbnail":"https://cdn.example/thumb.jpg"}]}}""")
        )
        assertEquals(1, parsed.size)
        assertEquals("image", parsed.single().kind)
        assertEquals("webp", parsed.single().ext)
    }

    @Test fun infersImageFromMimeTypeOrImageExtensionWhenGenericUrlUsed() {
        val parsed = resolver.parseMedias(
            JSONObject(
                """{"data":{"media":[{"url":"https://cdn.example/a?sig=fake","content_type":"image/png"},{"url":"https://cdn.example/b.avif"}]}}"""
            )
        )
        assertEquals(2, parsed.size)
        assertTrue(parsed.all { it.kind == "image" })
        assertEquals("png", parsed[0].ext)
        assertEquals("avif", parsed[1].ext)
    }

    @Test fun explicitVideoTypeWinsEvenIfThumbnailLooksLikeImage() {
        val parsed = resolver.parseMedias(
            JSONObject("""{"data":{"medias":[{"type":"video","url":"https://cdn.example/clip.mp4","thumbnail":"https://cdn.example/thumb.jpg"}]}}""")
        )
        assertEquals("video", parsed.single().kind)
        assertEquals("mp4", parsed.single().ext)
    }

    @Test fun imageExtensionIgnoresUrlFragment() {
        val parsed = resolver.parseMedias(
            JSONObject("""{"data":{"image_url":"https://cdn.example/cover.webp#preview"}}""")
        )
        assertEquals("image", parsed.single().kind)
        assertEquals("webp", parsed.single().ext)
    }

    @Test fun singleImageUrlShapeUsesImagePipelineMetadata() {
        val parsed = resolver.parseMedias(
            JSONObject("""{"data":{"image_url":"https://cdn.example/cover.jpeg?format=jpeg"}}""")
        )
        assertEquals("image", parsed.single().kind)
        assertEquals("jpeg", parsed.single().ext)
    }
}
