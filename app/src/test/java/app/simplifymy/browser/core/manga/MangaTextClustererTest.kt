package app.simplifymy.browser.core.manga

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MangaTextClustererTest {

    private class ArraySampler(
        override val width: Int,
        override val height: Int,
        private val pixels: IntArray,
    ) : PixelSampler {
        override fun pixelAt(x: Int, y: Int): Int = pixels[y * width + x]
    }

    @Test
    fun verticalLinesInSameBubbleMergeRightToLeft() {
        val w = 400
        val h = 400
        val pixels = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        val sampler = ArraySampler(w, h, pixels)

        val rightLine = OcrLine("待って！", BoxRect(220, 80, 250, 220), vertical = true)
        val leftLine = OcrLine("今行くよ", BoxRect(180, 85, 210, 225), vertical = true)

        val clusters = MangaTextClusterer().cluster(listOf(leftLine, rightLine), sampler)
        assertEquals(1, clusters.size)
        assertEquals("待って！今行くよ", clusters[0].text)
        assertEquals(BackgroundStyle.BUBBLE_LIGHT, clusters[0].backgroundStyle)
        assertTrue(clusters[0].vertical)
    }

    @Test
    fun adjacentBubblesSeparatedByBlackBorderDoNotMerge() {
        val w = 400
        val h = 400
        val pixels = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        // Draw a 4px thick vertical black bubble wall at x = 200..203
        for (y in 0 until h) {
            for (x in 200..203) {
                pixels[y * w + x] = 0xFF101010.toInt()
            }
        }
        val sampler = ArraySampler(w, h, pixels)

        val rightBubble = OcrLine("やめて", BoxRect(212, 80, 242, 220), vertical = true)
        val leftBubble = OcrLine("いやだ", BoxRect(160, 80, 190, 220), vertical = true)

        val clusters = MangaTextClusterer().cluster(listOf(leftBubble, rightBubble), sampler)
        assertEquals(2, clusters.size)
        // Manga reading order: right bubble first, then left bubble
        assertEquals("やめて", clusters[0].text)
        assertEquals("いやだ", clusters[1].text)
    }

    @Test
    fun classifiesDarkBubbleAndNoBubbleArtwork() {
        val w = 300
        val h = 300
        val darkPixels = IntArray(w * h) { 0xFF18181C.toInt() }
        val darkCluster = MangaTextClusterer().cluster(
            listOf(OcrLine("静かな夜", BoxRect(100, 100, 220, 130), vertical = false)),
            ArraySampler(w, h, darkPixels),
        )
        assertEquals(1, darkCluster.size)
        assertEquals(BackgroundStyle.BUBBLE_DARK, darkCluster[0].backgroundStyle)

        // Striped vibrant gradient simulating artwork behind floating SFX
        val artPixels = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val r = if ((x / 8) % 2 == 0) (x * 255 / w) else 255 - (y * 200 / h)
                val g = ((y * 255) / h)
                val b = 220 - ((x * 180) / w)
                artPixels[y * w + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        val artCluster = MangaTextClusterer().cluster(
            listOf(OcrLine("ドキドキ", BoxRect(90, 120, 210, 160), vertical = false)),
            ArraySampler(w, h, artPixels),
        )
        assertEquals(1, artCluster.size)
        assertEquals(BackgroundStyle.ON_ARTWORK, artCluster[0].backgroundStyle)
    }

    @Test
    fun detachesVerticalFuriganaFromTextButKeepsEraseBox() {
        val w = 300
        val h = 300
        val pixels = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        val sampler = ArraySampler(w, h, pixels)

        val main = OcrLine("真人間", BoxRect(100, 60, 140, 200), vertical = true)
        val furi = OcrLine("まにんげん", BoxRect(144, 65, 160, 195), vertical = true)
        val clusters = MangaTextClusterer().cluster(listOf(main, furi), sampler)
        assertEquals(1, clusters.size)
        assertEquals("真人間", clusters[0].text)
        assertEquals(2, clusters[0].eraseBoxes.size)
    }
}
