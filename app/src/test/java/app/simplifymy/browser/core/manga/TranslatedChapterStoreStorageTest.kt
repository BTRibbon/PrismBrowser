package app.simplifymy.browser.core.manga

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TranslatedChapterStoreStorageTest {

    @Test
    fun hasLocalDataAndDiskSizeTrackChapterFilesAccurately() {
        val root = File.createTempFile("ch_store_test", "").apply { delete(); mkdirs() }
        try {
            val store = TranslatedChapterStore(root)
            val id = "test_ch_1"

            assertFalse(store.hasLocalData(id))
            assertEquals(0L, store.getChapterDiskSizeBytes(id))
            assertEquals(0L, store.getTotalDiskSizeBytes())

            store.createChapter(
                chapterId = id,
                title = "Test",
                sourceUrl = "https://nhentai.net/g/1/",
                targetLang = "vi",
                fromPage = 1,
                toPage = 2,
                totalTarget = 2,
            )
            // No pages appended yet
            assertFalse(store.hasLocalData(id))

            val origBytes = ByteArray(1024) { 1 }
            val viBytes = ByteArray(2048) { 2 }
            store.appendPageLayers(id, 1, origBytes, mapOf("vi" to viBytes), 800, 1200)

            assertTrue(store.hasLocalData(id))
            val chSize = store.getChapterDiskSizeBytes(id)
            assertTrue("Expected > 3072 bytes, got $chSize", chSize > 3072L)
            assertEquals(chSize, store.getTotalDiskSizeBytes())

            assertTrue(store.deleteChapter(id))
            assertFalse(store.hasLocalData(id))
            assertEquals(0L, store.getChapterDiskSizeBytes(id))
            assertEquals(0L, store.getTotalDiskSizeBytes())
        } finally {
            root.deleteRecursively()
        }
    }
}
