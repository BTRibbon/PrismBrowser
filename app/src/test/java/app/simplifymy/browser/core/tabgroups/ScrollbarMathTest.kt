package app.simplifymy.browser.core.tabgroups

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScrollbarMathTest {

    @Test
    fun emptyAndSingleItemAreSafe() {
        val empty = ScrollbarMath.targetFromFraction(0.5f, 0, 3, 200, 800)
        assertEquals(0, empty.itemIndex)
        assertEquals(0, empty.displayItemNumber)
        assertEquals(0f, ScrollbarMath.fractionFromGrid(0, 0, 3, 0, 200, 800), 0.0001f)

        val single = ScrollbarMath.targetFromFraction(0.8f, 1, 2, 200, 800)
        assertEquals(0, single.itemIndex)
        assertEquals(1, single.displayItemNumber)
        assertEquals(0f, ScrollbarMath.fractionFromGrid(0, 0, 2, 1, 200, 800), 0.0001f)
    }

    @Test
    fun gridMetricsMatchRowsAcrossColumns() {
        val cols = listOf(1, 2, 3, 4, 8)
        for (c in cols) {
            val metrics = ScrollbarMath.computeGridMetrics(itemCount = 120, columns = c, rowStridePx = 250, viewportHeightPx = 1000)
            val expectedRows = (120 + c - 1) / c
            assertEquals(expectedRows, metrics.totalRows)
            assertEquals(expectedRows * 250, metrics.totalContentPx)
            assertEquals((expectedRows * 250 - 1000).coerceAtLeast(0), metrics.maxScrollPx)
        }
    }

    @Test
    fun targetItemIndexAlwaysStartsRowAndIsMonotonic() {
        val cols = listOf(1, 2, 3, 4, 8)
        val counts = listOf(7, 120, 500)
        val fracs = listOf(0f, 0.1f, 0.25f, 0.5f, 0.75f, 0.9f, 1f)
        for (c in cols) {
            for (n in counts) {
                var prevScrollPx = -1
                for (f in fracs) {
                    val target = ScrollbarMath.targetFromFraction(f, n, c, 240, 900)
                    assertEquals("itemIndex must align to row start for c=$c n=$n f=$f", 0, target.itemIndex % c)
                    assertTrue(target.itemIndex in 0 until n)
                    assertTrue(target.displayItemNumber in 1..n)
                    val curScrollPx = target.rowIndex * 240 + target.subOffsetPx
                    assertTrue("scroll offset must be monotonic for c=$c n=$n", curScrollPx >= prevScrollPx)
                    prevScrollPx = curScrollPx
                }
            }
        }
    }

    @Test
    fun roundTripFractionMatchesGridPosition() {
        val n = 120
        val cols = 4
        val rowStride = 260
        val viewport = 1200
        for (f in listOf(0f, 0.25f, 0.5f, 0.75f, 1f)) {
            val target = ScrollbarMath.targetFromFraction(f, n, cols, rowStride, viewport)
            val back = ScrollbarMath.fractionFromGrid(
                firstVisibleItemIndex = target.itemIndex,
                firstVisibleItemScrollOffset = target.subOffsetPx,
                columns = cols,
                itemCount = n,
                rowStridePx = rowStride,
                viewportHeightPx = viewport,
            )
            assertEquals("round-trip failed for f=$f", f, back, 0.005f)
        }
    }
}
