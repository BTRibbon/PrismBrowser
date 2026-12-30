package app.simplifymy.browser.core.manga

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class LiveTranslatedVaultTest {

    @Test
    fun normalizesAvifAndWebpCrossCdnHashesAndMatchesChapterPages() {
        val avifUrl = "https://a2.gold-usergeneratedcontent.net/1798628401/3035/c0200870000d648b457ea39096dc92a5e074e59746563b2d183ae26f93d5fdbb.avif"
        val webpUrl = "https://w1.gold-usergeneratedcontent.net/1798628401/3035/c0200870000d648b457ea39096dc92a5e074e59746563b2d183ae26f93d5fdbb.webp"
        assertEquals(
            LiveTranslatedVault.normalizeImageMatchKey(avifUrl),
            LiveTranslatedVault.normalizeImageMatchKey(webpUrl),
        )
        assertEquals(3, LiveTranslatedVault.extractPageNumberHint("https://hitomi.la/reader/4441238.html#3", avifUrl))
        assertEquals(2, LiveTranslatedVault.extractPageNumberHint("http://127.0.0.1:8799/reader.html#1", "http://127.0.0.1:8799/img/page2.png"))

        val root = Files.createTempDirectory("prism_live_vault_test").toFile()
        try {
            val vault = LiveTranslatedVault(root, maxSeries = 2)
            val series = "https://hitomi.la/reader/4441238.html"
            val hash2 = "11112222333344445555666677778888"
            vault.recordPage(series, avifUrl, "$series#1", "vi", byteArrayOf(1, 2), byteArrayOf(3, 4), 800, 1200)
            vault.recordPage(series, avifUrl, "$series#1", "romaji", byteArrayOf(1, 2), byteArrayOf(5, 6), 800, 1200)
            vault.recordPage(series, "https://a1.cdn/$hash2.avif", "$series#2", "vi", byteArrayOf(7), byteArrayOf(8), 800, 1200)

            assertEquals(2, vault.countSeriesPages(series))

            val partialInfo = MangaTranslatorController.ChapterInspectInfo(
                title = "Demo",
                pageUrl = "$series#2",
                mode = "multi_img",
                currentPage = 2,
                totalPages = 4,
                images = listOf(
                    webpUrl,
                    "https://w1.cdn/$hash2.webp",
                    "https://w1.cdn/aaaabbbbccccddddeeeeffff00001111.webp",
                    "https://w1.cdn/99998888777766665555444433332222.webp",
                ),
                nextUrl = "",
                prevUrl = "",
            )
            val matched = vault.matchChapterPages(series, partialInfo)
            assertEquals(setOf(1, 2), matched.keys)
            val p1 = matched[1]!!
            assertTrue(p1.layerFiles.containsKey("vi"))
            assertTrue(p1.layerFiles.containsKey("romaji"))
            assertArrayEquals(byteArrayOf(3, 4), vault.readFileBytes(series, p1.layerFiles["vi"]!!))
            assertArrayEquals(byteArrayOf(5, 6), vault.readFileBytes(series, p1.layerFiles["romaji"]!!))

            // Add pages 3 & 4 -> full 4/4 match
            vault.recordPage(series, "https://a1.cdn/aaaabbbbccccddddeeeeffff00001111.avif", "$series#3", "vi", byteArrayOf(9), byteArrayOf(10), 800, 1200)
            vault.recordPage(series, "https://a1.cdn/99998888777766665555444433332222.avif", "$series#4", "vi", byteArrayOf(11), byteArrayOf(12), 800, 1200)
            assertEquals(setOf(1, 2, 3, 4), vault.matchChapterPages(series, partialInfo).keys)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun evictsOldestSeriesBeyondMaxSeries() {
        val root = Files.createTempDirectory("prism_live_vault_evict").toFile()
        try {
            val vault = LiveTranslatedVault(root, maxSeries = 2)
            vault.recordPage("s1", "http://x/1.png", "http://x/#1", "vi", byteArrayOf(1), byteArrayOf(2), 500, 700)
            Thread.sleep(15)
            vault.recordPage("s2", "http://y/1.png", "http://y/#1", "vi", byteArrayOf(1), byteArrayOf(2), 500, 700)
            Thread.sleep(15)
            vault.recordPage("s3", "http://z/1.png", "http://z/#1", "vi", byteArrayOf(1), byteArrayOf(2), 500, 700)

            assertEquals(0, vault.countSeriesPages("s1"))
            assertEquals(1, vault.countSeriesPages("s2"))
            assertEquals(1, vault.countSeriesPages("s3"))
            assertNotNull(vault.listSeriesPages("s3").firstOrNull())
        } finally {
            root.deleteRecursively()
        }
    }
}
