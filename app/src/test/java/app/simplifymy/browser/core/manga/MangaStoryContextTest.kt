package app.simplifymy.browser.core.manga

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MangaStoryContextTest {

    @Test
    fun derivesSameSeriesKeyAcrossConsecutivePages() {
        val k1 = MangaStoryContext.deriveSeriesKey("http://10.0.2.2:8787/page1.html", "http://10.0.2.2:8787/img/p1.jpg")
        val k2 = MangaStoryContext.deriveSeriesKey("http://10.0.2.2:8787/page2.html", "http://10.0.2.2:8787/img/p2.jpg")
        assertEquals(k1, k2)

        val h1 = MangaStoryContext.deriveSeriesKey("https://example.com/reader/12345.html#1", "https://cdn/1.webp")
        val h2 = MangaStoryContext.deriveSeriesKey("https://example.com/reader/12345.html#2", "https://cdn/2.webp")
        assertEquals(h1, h2)
    }

    @Test
    fun accumulatesGlossaryAndRecentSummaries() {
        val ctx = MangaStoryContext()
        ctx.recordUpdate(
            "series-a",
            StoryContextUpdate(
                summary = "Keitaro gặp Yayoi lần đầu với tư cách gia sư.",
                glossary = mapOf("螢多朗" to "Keitaro (anh/tôi)", "夜宵" to "Yayoi (em/nhóc)"),
            ),
        )
        val prompt = ctx.buildContextPrompt("series-a")
        assertTrue(prompt.contains("Keitaro (anh/tôi)"))
        assertTrue(prompt.contains("Yayoi (em/nhóc)"))
        assertTrue(prompt.contains("gặp Yayoi"))

        ctx.clear()
        assertEquals("", ctx.buildContextPrompt("series-a"))
    }
}
