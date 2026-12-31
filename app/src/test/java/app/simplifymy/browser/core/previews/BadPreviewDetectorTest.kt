package app.simplifymy.browser.core.previews

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BadPreviewDetectorTest {

    @Test
    fun `matchesRateLimitText detects nhentai and Cloudflare phrases`() {
        assertTrue(BadPreviewDetector.matchesRateLimitText("You're being rate limited. Please wait a moment and try again."))
        assertTrue(BadPreviewDetector.matchesRateLimitText("Error 1015: You are being rate limited"))
        assertTrue(BadPreviewDetector.matchesRateLimitText("HTTP 429 Too Many Requests"))
        assertTrue(BadPreviewDetector.matchesRateLimitText("Just a moment... Checking your browser"))
        assertFalse(BadPreviewDetector.matchesRateLimitText("Kemono - Artist Archive"))
        assertFalse(BadPreviewDetector.matchesRateLimitText(""))
    }

    @Test
    fun `matchesErrorPageText detects common error cards`() {
        assertTrue(BadPreviewDetector.matchesErrorPageText("Reload | Return to homepage"))
        assertTrue(BadPreviewDetector.matchesErrorPageText("403 Forbidden"))
        assertTrue(BadPreviewDetector.matchesErrorPageText("502 Bad Gateway"))
        assertTrue(BadPreviewDetector.matchesErrorPageText("Page not found"))
        assertFalse(BadPreviewDetector.matchesErrorPageText("Chapter 12 - Read Online"))
    }

    @Test
    fun `hammingDistance and clusterSimilarHashes group near-identical hashes`() {
        val h1 = 0b1111000011110000L
        val h2 = 0b1111000011110011L // distance 2
        val h3 = 0b0000111100001111L // distance 16
        assertEquals(2, BadPreviewDetector.hammingDistance(h1, h2))
        assertEquals(16, BadPreviewDetector.hammingDistance(h1, h3))

        val clusters = BadPreviewDetector.clusterSimilarHashes(
            listOf("a" to h1, "b" to h2, "c" to h3),
            maxHamming = 6,
        )
        assertEquals(2, clusters.size)
        assertEquals(listOf("a", "b"), clusters[0])
        assertEquals(listOf("c"), clusters[1])
    }
}
