package app.simplifymy.browser.core.manga

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.FloatBuffer

class OnnxMangaOcrParserTest {

    @Test
    fun decodesWordPieceTokensWithSubwordsAndPunctuation() {
        val vocab = listOf("[PAD]", "[UNK]", "[CLS]", "[SEP]", "今日", "##は", "いい", "天気", "だ", "...", " ")
        val ids = listOf(2, 4, 5, 10, 6, 10, 7, 8, 9, 3)
        assertEquals("今日はいい天気だ…", OnnxMangaOcrEngine.decodeWordPieceTokens(ids, vocab))
    }

    @Test
    fun parsesCtdYoloDetectionsAndAppliesNms() {
        // 3 candidate rows of 7 floats: [cx, cy, w, h, obj, cls0, cls1]
        val arr = floatArrayOf(
            200f, 300f, 100f, 200f, 0.90f, 0.95f, 0.10f, // kept
            205f, 305f, 100f, 200f, 0.70f, 0.90f, 0.10f, // suppressed (high IoU)
            700f, 600f, 120f, 160f, 0.85f, 0.88f, 0.05f, // kept
        )
        val boxes = OnnxMangaOcrEngine.parseCtdYoloDetections(
            blkBuf = FloatBuffer.wrap(arr),
            numRows = 3,
            cols = 7,
            scale = 0.5f,
            origW = 2048,
            origH = 2048,
            confThresh = 0.40f,
            iouThresh = 0.35f,
        )
        assertEquals(2, boxes.size)
        assertEquals(BoxRect(300, 400, 500, 800), boxes[0])
        assertEquals(BoxRect(1280, 1040, 1520, 1360), boxes[1])
    }

    @Test
    fun mangaSegMaskMapsImageCoordinatesCorrectly() {
        val data = ByteArray(100) { 0 }
        data[2 * 10 + 3] = 200.toByte()
        val mask = MangaSegMask(width = 10, height = 10, data = data, scaleX = 0.5f, scaleY = 0.5f, padX = 0f, padY = 0f)
        assertTrue(mask.isTextAt(6, 4))
    }

    @Test
    fun dropsGiantContainerBoxEnclosingTwoOrMoreColumns() {
        val col1 = BoxRect(10, 10, 60, 200)
        val col2 = BoxRect(80, 10, 130, 200)
        val giant = BoxRect(0, 0, 150, 220)
        val kept = OnnxMangaOcrEngine.dropContainerBoxes(listOf(giant, col1, col2))
        assertEquals(2, kept.size)
        assertEquals(listOf(col1, col2), kept)
    }
}
