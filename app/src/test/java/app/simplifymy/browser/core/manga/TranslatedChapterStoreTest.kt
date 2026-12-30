package app.simplifymy.browser.core.manga

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class TranslatedChapterStoreTest {

    @Test
    fun createsAppendsTogglesAndDeletesChapterCompletely() {
        val tempRoot = Files.createTempDirectory("prism_chapter_test").toFile()
        try {
            val store = TranslatedChapterStore(tempRoot)
            val id = "ch_test123"
            val url = TranslatedChapterStore.chapterUrl(id)
            assertEquals(id, TranslatedChapterStore.extractChapterId(url))
            assertNull(TranslatedChapterStore.extractChapterId("https://example.com/manga"))

            store.createChapter(
                chapterId = id,
                title = "Test Chapter",
                sourceUrl = "https://example.com/ch1",
                targetLang = "vi",
                fromPage = 1,
                toPage = 3,
                totalTarget = 3,
            )
            store.appendPage(id, 1, byteArrayOf(1, 2, 3), byteArrayOf(4, 5, 6, 7), 800, 1200)
            store.appendPage(id, 2, byteArrayOf(8, 9), byteArrayOf(10, 11, 12), 800, 1200)

            val meta = store.loadMeta(id)
            assertNotNull(meta)
            assertEquals(2, meta!!.pages.size)
            assertTrue(meta.showTranslatedFirst)
            assertTrue(store.chapterDiskSizeBytes(id) > 10L)

            store.setShowTranslatedFirst(id, false)
            assertFalse(store.loadMeta(id)!!.showTranslatedFirst)

            // Deleting URL removes ALL translated & original images + meta.json on disk
            val removed = store.deleteChaptersForUrls(listOf(url, "https://example.com/other"))
            assertEquals(1, removed)
            assertNull(store.loadMeta(id))
            assertEquals(0L, store.chapterDiskSizeBytes(id))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun preservesAllLanguageLayersAndSupportsCustomPrimarySecondaryPair() {
        val tempRoot = Files.createTempDirectory("prism_multilayer_test").toFile()
        try {
            val store = TranslatedChapterStore(tempRoot)
            val id = "ch_multi"
            store.createChapter(
                chapterId = id,
                title = "Multi Chapter",
                sourceUrl = "https://example.com/multi",
                targetLang = "vi",
                fromPage = 1,
                toPage = 2,
                totalTarget = 2,
                initialLayers = listOf("vi", "romaji"),
            )
            store.appendPageLayers(
                chapterId = id,
                pageNumber = 1,
                origWebp = byteArrayOf(1, 2, 3),
                layerWebps = mapOf("vi" to byteArrayOf(4, 5), "romaji" to byteArrayOf(6, 7, 8)),
                width = 800,
                height = 1200,
            )

            // Adding EN later MUST keep orig, vi, and romaji intact on disk!
            store.putPageLayers(id, 1, mapOf("en" to byteArrayOf(9, 10, 11, 12)))

            val meta = store.loadMeta(id)!!
            assertEquals(listOf("orig", "vi", "romaji", "en"), meta.availableLayers)
            val p1 = meta.pages.first()
            assertNotNull(p1.fileForLayer("orig"))
            assertNotNull(p1.fileForLayer("vi"))
            assertNotNull(p1.fileForLayer("romaji"))
            assertNotNull(p1.fileForLayer("en"))
            assertTrue(store.pageFile(id, p1.fileForLayer("vi")!!).exists())
            assertTrue(store.pageFile(id, p1.fileForLayer("romaji")!!).exists())
            assertTrue(store.pageFile(id, p1.fileForLayer("en")!!).exists())

            // Custom pair: show Vietnamese as primary and Romaji as secondary/original comparison
            store.setLayerPair(id, primaryLayer = "vi", secondaryLayer = "romaji")
            val updated = store.loadMeta(id)!!
            assertEquals("vi", updated.primaryLayer)
            assertEquals("romaji", updated.secondaryLayer)
            assertTrue(updated.showTranslatedFirst)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun readsLegacyMetaJsonWithoutLayersField() {
        val tempRoot = Files.createTempDirectory("prism_legacy_meta_test").toFile()
        try {
            val id = "ch_legacy"
            val dir = File(tempRoot, id).apply { mkdirs() }
            File(dir, "orig_0001.webp").writeBytes(byteArrayOf(1, 2))
            File(dir, "tr_0001.webp").writeBytes(byteArrayOf(3, 4))
            File(dir, "meta.json").writeText(
                """{"chapterId":"ch_legacy","title":"Old","sourceUrl":"https://x","targetLang":"vi","fromPage":1,"toPage":1,"totalTarget":1,"status":"done","pages":[{"pageNumber":1,"origFile":"orig_0001.webp","transFile":"tr_0001.webp","width":700,"height":1000}]}""",
            )

            val store = TranslatedChapterStore(tempRoot)
            val meta = store.loadMeta(id)!!
            assertEquals("vi", meta.primaryLayer)
            assertEquals("orig", meta.secondaryLayer)
            assertTrue(meta.availableLayers.containsAll(listOf("orig", "vi")))
            assertEquals("orig_0001.webp", meta.pages[0].fileForLayer("orig"))
            assertEquals("tr_0001.webp", meta.pages[0].fileForLayer("vi"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
