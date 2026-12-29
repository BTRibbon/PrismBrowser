package app.simplifymy.browser.core.tabgroups

import kotlin.math.roundToInt

/**
 * Pure row-based grid scrollbar math so multi-column grids (`2×..8×`) scrub smoothly
 * pixel-for-pixel instead of jumping wildly across item indices within the same row.
 */
object ScrollbarMath {

    data class GridMetrics(
        val totalRows: Int,
        val totalContentPx: Int,
        val maxScrollPx: Int,
    )

    data class ScrollTarget(
        val itemIndex: Int,
        val subOffsetPx: Int,
        val rowIndex: Int,
        val displayItemNumber: Int,
    )

    fun computeGridMetrics(
        itemCount: Int,
        columns: Int,
        rowStridePx: Int,
        viewportHeightPx: Int,
    ): GridMetrics {
        if (itemCount <= 0 || rowStridePx <= 0) return GridMetrics(0, 0, 0)
        val safeCols = columns.coerceAtLeast(1)
        val totalRows = (itemCount + safeCols - 1) / safeCols
        val totalContentLong = totalRows.toLong() * rowStridePx.toLong()
        val totalContentPx = totalContentLong.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val safeViewport = viewportHeightPx.coerceAtLeast(0).toLong()
        val maxScrollPx = (totalContentLong - safeViewport).coerceAtLeast(0L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        return GridMetrics(
            totalRows = totalRows,
            totalContentPx = totalContentPx,
            maxScrollPx = maxScrollPx,
        )
    }

    fun fractionFromGrid(
        firstVisibleItemIndex: Int,
        firstVisibleItemScrollOffset: Int,
        columns: Int,
        itemCount: Int,
        rowStridePx: Int,
        viewportHeightPx: Int,
    ): Float {
        if (itemCount <= 0 || rowStridePx <= 0) return 0f
        val safeCols = columns.coerceAtLeast(1)
        val metrics = computeGridMetrics(itemCount, safeCols, rowStridePx, viewportHeightPx)
        if (metrics.maxScrollPx <= 0) return 0f
        val safeIndex = firstVisibleItemIndex.coerceIn(0, itemCount - 1)
        val firstRow = safeIndex / safeCols
        val scrollPx = (firstRow.toLong() * rowStridePx.toLong() + firstVisibleItemScrollOffset.coerceAtLeast(0).toLong()).toFloat()
        return (scrollPx / metrics.maxScrollPx.toFloat()).coerceIn(0f, 1f)
    }

    fun targetFromFraction(
        fraction: Float,
        itemCount: Int,
        columns: Int,
        rowStridePx: Int,
        viewportHeightPx: Int,
    ): ScrollTarget {
        if (itemCount <= 0) return ScrollTarget(0, 0, 0, 0)
        val safeCols = columns.coerceAtLeast(1)
        val clamped = fraction.coerceIn(0f, 1f)
        val metrics = computeGridMetrics(itemCount, safeCols, rowStridePx, viewportHeightPx)
        if (metrics.maxScrollPx <= 0 || rowStridePx <= 0) {
            return ScrollTarget(itemIndex = 0, subOffsetPx = 0, rowIndex = 0, displayItemNumber = 1)
        }
        val targetScrollPx = clamped * metrics.maxScrollPx.toFloat()
        val maxRow = (metrics.totalRows - 1).coerceAtLeast(0)
        val rowIndex = (targetScrollPx / rowStridePx.toFloat()).toInt().coerceIn(0, maxRow)
        val subOffsetPx = (targetScrollPx - rowIndex.toLong() * rowStridePx.toLong())
            .roundToInt()
            .coerceIn(0, (rowStridePx - 1).coerceAtLeast(0))
        val itemIndex = (rowIndex * safeCols).coerceIn(0, itemCount - 1)
        val displayItemNumber = if (clamped >= 0.999f) {
            itemCount
        } else {
            (itemIndex + 1).coerceIn(1, itemCount)
        }
        return ScrollTarget(
            itemIndex = itemIndex,
            subOffsetPx = subOffsetPx,
            rowIndex = rowIndex,
            displayItemNumber = displayItemNumber,
        )
    }

    /**
     * Computes haptic detent step so huge grids don't buzz continuously on every row.
     */
    fun detentRowStride(totalRows: Int, maxDetents: Int = 36): Int {
        if (totalRows <= 0) return 1
        return ((totalRows + maxDetents - 1) / maxDetents).coerceAtLeast(1)
    }
}
