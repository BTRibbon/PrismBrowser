package app.simplifymy.browser.core.media

import mozilla.components.concept.engine.HitResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebContextMenuTest {

    @Test
    fun parseHtmlLinkMeta_extractsOgAndResolvesRelativeImage() {
        val html = """
            <html><head>
              <title>Fallback &amp; Title</title>
              <meta property="og:title" content="Prism &quot;Live&quot; Preview &#39;Card&#39;">
              <meta property="og:description" content="Rich summary &mdash; fast preview">
              <meta property="og:image" content="/assets/cover.webp">
            </head></html>
        """.trimIndent()
        val meta = ImageContextMenuController.parseHtmlLinkMeta(html, "https://example.com/blog/post-1")
        assertEquals("Prism \"Live\" Preview 'Card'", meta.title)
        assertEquals("Rich summary &mdash; fast preview", meta.description)
        assertEquals("https://example.com/assets/cover.webp", meta.ogImageUrl)
    }

    @Test
    fun parseHtmlLinkMeta_fallsBackToTitleTagAndNumericEntities() {
        val html = "<head><title>Chapter &#49;&#50; &amp; More</title><meta name='description' content='Short'></head>"
        val meta = ImageContextMenuController.parseHtmlLinkMeta(html, "https://manga.test/ch12")
        assertEquals("Chapter 12 & More", meta.title)
        assertEquals("Short", meta.description)
        assertEquals("", meta.ogImageUrl)
    }

    @Test
    fun safeSchemeChecks_blockDangerousUrls() {
        assertTrue(ImageContextMenuController.isSafeLinkUrl("https://example.com"))
        assertTrue(ImageContextMenuController.isSafeLinkUrl("http://127.0.0.1:8798/article"))
        assertTrue(ImageContextMenuController.isSafeLinkUrl("mailto:test@example.com"))
        assertTrue(ImageContextMenuController.isSafeLinkUrl("tel:+84901234567"))
        assertFalse(ImageContextMenuController.isSafeLinkUrl("javascript:alert(1)"))
        assertFalse(ImageContextMenuController.isSafeLinkUrl("file:///etc/passwd"))
        assertFalse(ImageContextMenuController.isSafeImageUrl("javascript:void(0)"))
        assertTrue(ImageContextMenuController.isSafeImageUrl("data:image/png;base64,AAA"))
    }

    @Test
    fun mapHitResult_mapsAllSupportedTargets() {
        val link = ImageContextMenuController.mapHitResult(HitResult.UNKNOWN("https://example.com/a"))
        assertNotNull(link)
        assertEquals(ContextTargetKind.LINK, link!!.first)
        assertEquals("https://example.com/a", link.second)

        val linkedImg = ImageContextMenuController.mapHitResult(
            HitResult.IMAGE_SRC("https://cdn.test/img.png", "https://example.com/article"),
        )
        assertNotNull(linkedImg)
        assertEquals(ContextTargetKind.LINKED_IMAGE, linkedImg!!.first)
        assertEquals("https://example.com/article", linkedImg.second)
        assertEquals("https://cdn.test/img.png", linkedImg.third)

        val img = ImageContextMenuController.mapHitResult(HitResult.IMAGE("https://cdn.test/only.jpg"))
        assertEquals(ContextTargetKind.IMAGE, img?.first)

        val email = ImageContextMenuController.mapHitResult(HitResult.EMAIL("hi@prism.app"))
        assertEquals(ContextTargetKind.EMAIL, email?.first)
        assertEquals("mailto:hi@prism.app", email?.second)

        val phone = ImageContextMenuController.mapHitResult(HitResult.PHONE("0901234567"))
        assertEquals(ContextTargetKind.PHONE, phone?.first)
        assertEquals("tel:0901234567", phone?.second)

        val video = ImageContextMenuController.mapHitResult(HitResult.VIDEO("https://cdn.test/v.mp4"))
        assertEquals(ContextTargetKind.MEDIA, video?.first)

        val unsafe = ImageContextMenuController.mapHitResult(HitResult.UNKNOWN("javascript:alert(1)"))
        assertNull(unsafe)
    }
}
