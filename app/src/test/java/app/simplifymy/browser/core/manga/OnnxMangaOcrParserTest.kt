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

    @Test
    fun mergesSplitVerticalBubbleTextWithoutDuplicateBoundary() {
        assertEquals("今日は学校が楽しい", OnnxMangaOcrEngine.mergeSplitBubbleText("今日は学校", "学校が楽しい"))
        assertEquals("逃げるな！戦え！", OnnxMangaOcrEngine.mergeSplitBubbleText("逃げるな！", "戦え！"))
    }

    @Test
    fun splitsGiantCtdBoxWhenMultipleMlKitColumnsSitInside() {
        val giant = BoxRect(0, 0, 300, 400)
        val colR = BoxRect(180, 20, 270, 360)
        val colL = BoxRect(30, 20, 120, 360)
        val refined = OnnxMangaOcrEngine.refineCtdBoxesWithMlKit(listOf(giant), listOf(colR, colL))
        assertEquals(2, refined.size)
        assertEquals(listOf(colR, colL), refined)
    }

    @Test
    fun refusesToSplitGiantCtdBoxWhenSegMaskHasUncoveredMiddleColumn() {
        val giant = BoxRect(0, 0, 300, 400)
        val colR = BoxRect(210, 20, 280, 360)
        val colL = BoxRect(20, 20, 90, 360)
        // Build a 1:1 segMask with dense text pixels in the middle column (x=120..180)
        val maskData = ByteArray(300 * 400) { 0 }
        for (y in 40 until 320) {
            for (x in 120 until 180) {
                maskData[y * 300 + x] = 220.toByte()
            }
        }
        val segMask = MangaSegMask(width = 300, height = 400, data = maskData, scaleX = 1f, scaleY = 1f, padX = 0f, padY = 0f)
        val refined = OnnxMangaOcrEngine.refineCtdBoxesWithMlKit(listOf(giant), listOf(colR, colL), segMask)
        assertEquals(1, refined.size)
        assertEquals(giant, refined[0])
    }

    @Test
    fun suppressesContainedSmallerBoxInCtdNms() {
        // Outer box: [cx=200, cy=200, w=200, h=200] -> BoxRect(100,100,300,300) score 0.855
        // Inner smaller box fully inside: [cx=200, cy=200, w=80, h=80] -> low IoU (~0.16) but 100% contained
        val arr = floatArrayOf(
            200f, 200f, 200f, 200f, 0.90f, 0.95f, 0.05f,
            200f, 200f, 80f, 80f, 0.70f, 0.90f, 0.10f,
        )
        val boxes = OnnxMangaOcrEngine.parseCtdYoloDetections(
            blkBuf = FloatBuffer.wrap(arr),
            numRows = 2,
            cols = 7,
            scale = 1f,
            origW = 500,
            origH = 500,
            confThresh = 0.25f,
            iouThresh = 0.25f,
        )
        assertEquals(1, boxes.size)
        assertEquals(BoxRect(100, 100, 300, 300), boxes[0])
    }
}
