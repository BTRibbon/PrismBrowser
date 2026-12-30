package app.simplifymy.browser.core.tabgroups

object PinchGridMath {
    const val MIN_COLUMNS = 1
    const val MAX_COLUMNS = 8

    // Pinching out (zoom > 1) shows fewer, larger cards (e.g. 4 -> 3 -> 2).
    // Pinching in (zoom < 1) shows more, smaller cards (e.g. 2 -> 3 -> 4 -> ... -> 8).
    private const val STEP_OUT_FACTOR = 1.24f
    private const val STEP_IN_FACTOR = 0.80f

    fun stepColumns(current: Int, accumulatedZoom: Float): Pair<Int, Float> {
        val clamped = current.coerceIn(MIN_COLUMNS, MAX_COLUMNS)
        return when {
            accumulatedZoom >= STEP_OUT_FACTOR && clamped > MIN_COLUMNS -> (clamped - 1) to 1f
            accumulatedZoom <= STEP_IN_FACTOR && clamped < MAX_COLUMNS -> (clamped + 1) to 1f
            else -> clamped to accumulatedZoom
        }
    }

    fun defaultColumnsForWidthDp(widthDp: Int): Int = when {
        widthDp >= 1100 -> 5
        widthDp >= 800 -> 4
        widthDp >= 600 -> 3
        else -> 2
    }

    fun targetPreviewWidthPx(columns: Int, containerWidthPx: Int): Int {
        val cols = columns.coerceIn(MIN_COLUMNS, MAX_COLUMNS)
        val raw = if (containerWidthPx > 0) containerWidthPx / cols else 360
        return when {
            raw <= 200 -> 180
            raw <= 340 -> 320
            raw <= 520 -> 480
            raw <= 780 -> 720
            else -> 960
        }
    }
}
