package app.simplifymy.browser.core.manga

import app.simplifymy.browser.core.database.SavedTabEntity
import app.simplifymy.browser.core.previews.PreviewHydrator
import app.simplifymy.browser.core.tabgroups.ActiveGroupContext
import app.simplifymy.browser.core.tabgroups.GroupBindingsCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MangaBatchQueueAndNhentaiTest {

    @Test
    fun `inferPageUrl handles nhentai reader and gallery URLs`() {
        assertEquals(
            "https://nhentai.net/g/552244/7/",
            MangaBatchTranslateManager.inferPageUrl("https://nhentai.net/g/552244/1/", 1, 7),
        )
        assertEquals(
            "https://nhentai.net/g/552244/3/",
            MangaBatchTranslateManager.inferPageUrl("https://nhentai.net/g/552244/", 1, 3),
        )
        assertEquals(
            "https://example.com/manga/page/5.html",
            MangaBatchTranslateManager.inferPageUrl("https://example.com/manga/page/2.html", 2, 5),
        )
    }

    @Test
    fun `extractNextPageUrlFromHtml supports rel next and class next`() {
        val relHtml = """<link rel="next" href="/page/3/">"""
        assertEquals("https://example.com/page/3/", MangaBatchTranslateManager.extractNextPageUrlFromHtml(relHtml, "https://example.com/page/2/"))

        val nhentaiHtml = """<a class="next" href="/g/552244/2/">Next</a>"""
        assertEquals("https://nhentai.net/g/552244/2/", MangaBatchTranslateManager.extractNextPageUrlFromHtml(nhentaiHtml, "https://nhentai.net/g/552244/1/"))

        val reversedHtml = """<a href="/g/552244/4/" class="btn next">Next</a>"""
        assertEquals("https://nhentai.net/g/552244/4/", MangaBatchTranslateManager.extractNextPageUrlFromHtml(reversedHtml, "https://nhentai.net/g/552244/3/"))

        assertNull(MangaBatchTranslateManager.extractNextPageUrlFromHtml("<div>no next link</div>", "https://nhentai.net/g/552244/3/"))
    }

    @Test
    fun `interleaveByDomain alternates hosts round-robin`() {
        fun tab(id: String, url: String, domain: String) = SavedTabEntity(
            id = id,
            url = url,
            normalizedUrl = url,
            title = id,
            domain = domain,
            previewKey = "p_$id",
        )
        val input = listOf(
            tab("n1", "https://nhentai.net/g/1/", "nhentai.net"),
            tab("n2", "https://nhentai.net/g/2/", "nhentai.net"),
            tab("n3", "https://nhentai.net/g/3/", "nhentai.net"),
            tab("h1", "https://hitomi.la/reader/1.html", "hitomi.la"),
            tab("p1", "https://www.pixiv.net/artworks/1", "pixiv.net"),
        )
        val out = PreviewHydrator.interleaveByDomain(input).map { it.id }
        assertEquals(listOf("n1", "h1", "p1", "n2", "n3"), out)
    }

    @Test
    fun `GroupBindingsCodec round-trips blank new tab bindings inside group`() {
        val original = mapOf(
            "live_1" to ActiveGroupContext("g_1", "", "Manga", 0xFF6E8BFFL, 123456L, ""),
            "live_2" to ActiveGroupContext("g_1", "t_9", "Manga", 0xFF6E8BFFL, 123999L, "https://example.com"),
        )
        val encoded = GroupBindingsCodec.encode(original)
        val decoded = GroupBindingsCodec.decode(encoded)
        assertEquals(original, decoded)
    }
}
