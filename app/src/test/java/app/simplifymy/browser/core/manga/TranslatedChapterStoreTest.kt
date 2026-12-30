package app.simplifymy.browser.core.manga

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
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
}
