package app.simplifymy.browser.core.manga

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class MangaCleanerAndTypesetterTest {

    @Test
    fun inpaintReconstructsGradientInsteadOfWhiteBox() {
        val w = 80
        val h = 60
        val pixels = IntArray(w * h)
        val mask = BooleanArray(w * h)

        // Smooth colorful gradient (blue-ish left to orange-ish right)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val r = 40 + (x * 180) / w
                val g = 100 + (y * 100) / h
                val b = 220 - (x * 140) / w
                pixels[y * w + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        val expectedCenter = pixels[30 * w + 40]

        // Stamp a dark Japanese-like ink cross in the center and mask it
        for (y in 26..34) {
            for (x in 36..44) {
                if (x in 39..41 || y in 29..31) {
                    pixels[y * w + x] = 0xFF000000.toInt()
                    mask[y * w + x] = true
                }
            }
        }

        MangaCleanerAndTypesetter.inpaintMaskedPixels(pixels, w, h, mask, maxRayDist = 24)

        val restored = pixels[30 * w + 40]
        val er = (expectedCenter ushr 16) and 0xFF
        val eg = (expectedCenter ushr 8) and 0xFF
        val eb = expectedCenter and 0xFF
        val rr = (restored ushr 16) and 0xFF
        val rg = (restored ushr 8) and 0xFF
        val rb = restored and 0xFF

        // Restored pixel should match the underlying colorful gradient closely (never black or white!)
        assertTrue("Expected R~$er got $rr", abs(er - rr) < 22)
        assertTrue("Expected G~$eg got $rg", abs(eg - rg) < 22)
        assertTrue("Expected B~$eb got $rb", abs(eb - rb) < 22)
    }
}
