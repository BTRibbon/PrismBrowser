package app.simplifymy.browser.core.previews

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PreviewRateLimitTest {

    @Test
    fun `matches exact host and subdomains after stripping www`() {
        val cfg = PreviewRateLimitConfig(
            defaultDelayMs = 1_000L,
            domainDelaysMs = mapOf(
                "youtube.com" to 5_000L,
                "pixiv.net" to 3_000L,
            ),
        )
        assertEquals(5_000L, cfg.delayForUrl("https://www.youtube.com/watch?v=123"))
        assertEquals(5_000L, cfg.delayForUrl("https://m.youtube.com/results?search_query=test"))
        assertEquals("youtube.com", cfg.matchedRuleHost("https://music.youtube.com/"))
        assertEquals(3_000L, cfg.delayForUrl("https://pixiv.net/artworks/1"))
        assertEquals(1_000L, cfg.delayForUrl("https://example.com/page"))
        assertNull(cfg.matchedRuleHost("https://example.com/page"))
    }

    @Test
    fun `serializes and restores rules from json`() {
        val original = PreviewRateLimitConfig(
            defaultDelayMs = 2_000L,
            domainDelaysMs = mapOf("youtube.com" to 7_000L, "reddit.com" to 4_000L),
        )
        val json = original.toJson()
        val restored = PreviewRateLimitConfig.fromJson(2_000L, json)
        assertEquals(original, restored)
    }

    @Test
    fun `normalizes pasted urls to bare lowercase host`() {
        assertEquals("youtube.com", PreviewRateLimitConfig.normalizeHost("https://WWW.YouTube.com/watch?v=1"))
        assertEquals("github.com", PreviewRateLimitConfig.normalizeHost("  github.com/BTRibbon  "))
    }
}
