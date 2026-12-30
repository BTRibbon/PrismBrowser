package app.simplifymy.browser.core.manga

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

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
            translatedLines = listOf("Xin chào Sensei", "Hôm nay em đến sớm ạ"),
        )
        val prompt = ctx.buildContextPrompt("series-a")
        assertTrue(prompt.contains("Keitaro (anh/tôi)"))
        assertTrue(prompt.contains("Yayoi (em/nhóc)"))
        assertTrue(prompt.contains("gặp Yayoi"))
        assertTrue(prompt.contains("Hôm nay em đến sớm ạ"))

        val stats = ctx.statsForSeries("series-a")
        assertEquals(1, stats.pageCount)
        assertEquals(2, stats.glossaryCount)
        assertEquals(2, stats.lastLineCount)

        ctx.clear()
        assertEquals("", ctx.buildContextPrompt("series-a"))
    }

    @Test
    fun persistsAcrossInstancesAndEnforcesExpandedCaps() {
        val tmpDir: File = Files.createTempDirectory("prism_story_ctx_test").toFile()
        try {
            val ctx1 = MangaStoryContext(storageDir = tmpDir)
            val hugeGlossary = (1..50).associate { "語$it" to "Val$it" }
            for (p in 1..11) {
                ctx1.recordUpdate(
                    "series-persist",
                    StoryContextUpdate(
                        summary = "Trang $p diễn ra.",
                        glossary = if (p == 1) hugeGlossary else mapOf("サキ" to "Saki (em/Sensei)"),
                    ),
                    translatedLines = (1..7).map { "Câu $p-$it" },
                )
            }

            // Fresh instance reads directly from disk
            val ctx2 = MangaStoryContext(storageDir = tmpDir)
            val stats = ctx2.statsForSeries("series-persist")
            assertEquals(MangaStoryContext.MAX_RECENT_SUMMARIES, stats.pageCount)
            assertEquals(MangaStoryContext.MAX_GLOSSARY_ENTRIES, stats.glossaryCount)
            assertEquals(MangaStoryContext.MAX_LAST_PAGE_LINES, stats.lastLineCount)

            val prompt = ctx2.buildContextPrompt("series-persist")
            assertFalse(prompt.contains("Trang 1 diễn ra."))
            assertTrue(prompt.contains("Trang 11 diễn ra."))
            assertTrue(prompt.contains("Saki (em/Sensei)"))
            assertFalse(prompt.contains("Câu 11-1"))
            assertTrue(prompt.contains("Câu 11-7"))

            // Clearing one series deletes its file
            ctx2.clearSeries("series-persist")
            val ctx3 = MangaStoryContext(storageDir = tmpDir)
            assertEquals("", ctx3.buildContextPrompt("series-persist"))
            assertEquals(0, ctx3.statsForSeries("series-persist").pageCount)
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}
