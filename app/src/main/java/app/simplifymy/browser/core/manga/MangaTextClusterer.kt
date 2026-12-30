package app.simplifymy.browser.core.manga

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

class MangaTextClusterer {

    fun cluster(
        lines: List<OcrLine>,
        sampler: PixelSampler,
        includeNoBubble: Boolean = true,
    ): List<TextCluster> {
        if (lines.isEmpty()) return emptyList()

        // Disjoint-set union to group lines belonging to the same speech bubble / text block
        val n = lines.size
        val parent = IntArray(n) { it }

        fun find(x: Int): Int {
            var r = x
            while (parent[r] != r) r = parent[r]
            var c = x
            while (parent[c] != r) {
                val next = parent[c]
                parent[c] = r
                c = next
            }
            return r
        }

        fun union(a: Int, b: Int) {
            val ra = find(a)
            val rb = find(b)
            if (ra != rb) parent[rb] = ra
        }

        for (i in 0 until n) {
            for (j in i + 1 until n) {
                if (shouldMerge(lines[i], lines[j], sampler)) {
                    union(i, j)
                }
            }
        }

        val groups = lines.indices.groupBy { find(it) }.values.toList()
        val rawClusters = groups.map { idxs ->
            val groupLines = idxs.map { lines[it] }
            val verticalCount = groupLines.count { it.vertical }
            val isVertical = verticalCount * 2 >= groupLines.size

            val ordered = if (isVertical) {
                groupLines.sortedWith(
                    compareByDescending<OcrLine> { it.box.centerX }.thenBy { it.box.top },
                )
            } else {
                groupLines.sortedWith(
                    compareBy<OcrLine> { it.box.centerY }.thenBy { it.box.left },
                )
            }

            val joinedText = ordered.joinToString(separator = "") { it.text.trim() }
                .trimStart(':', '：', '・')
                .trim()
            val unionBox = ordered.map { it.box }.reduce { acc, r -> acc.union(r) }
            val lineBoxes = ordered.map { it.box }
            val elementBoxes = ordered.flatMap { it.elementBoxes }
            val bg = classifyBackground(lineBoxes, elementBoxes, sampler)

            TextCluster(
                id = 0,
                text = joinedText,
                box = unionBox,
                lineBoxes = lineBoxes,
                elementBoxes = elementBoxes,
                vertical = isVertical,
                backgroundStyle = bg.style,
                bgColorArgb = bg.medianArgb,
                bgStdDev = bg.stdDev,
            )
        }

        val filtered = if (includeNoBubble) {
            rawClusters
        } else {
            rawClusters.filter { it.backgroundStyle != BackgroundStyle.ON_ARTWORK }
        }

        // True manga reading order: top-to-bottom horizontal bands, right-to-left within each band
        val bandHeight = (sampler.height * 0.14f).coerceAtLeast(100f)
        val sorted = filtered.sortedWith(
            compareBy<TextCluster> { (it.box.top / bandHeight).toInt() }
                .thenByDescending { it.box.centerX }
                .thenBy { it.box.top },
        )

        return sorted.mapIndexed { index, cluster -> cluster.copy(id = index) }
    }

    private fun shouldMerge(a: OcrLine, b: OcrLine, sampler: PixelSampler): Boolean {
        val singleA = a.text.length <= 1
        val singleB = b.text.length <= 1
        if (a.vertical != b.vertical && !singleA && !singleB) return false

        val vertical = if (!singleA) a.vertical else b.vertical
        val charSizeA = (if (vertical) a.box.width else a.box.height).coerceAtLeast(10)
        val charSizeB = (if (vertical) b.box.width else b.box.height).coerceAtLeast(10)
        val avgChar = (charSizeA + charSizeB) * 0.5f

        val sizeRatio = max(charSizeA, charSizeB).toFloat() / min(charSizeA, charSizeB).toFloat()
        if (sizeRatio > 2.4f) return false

        val perpGap: Int
        val mainGap: Int
        if (vertical) {
            // Vertical manga lines sit side-by-side horizontally (X is perpendicular, Y is main)
            perpGap = intervalGap(a.box.left, a.box.right, b.box.left, b.box.right)
            mainGap = intervalGap(a.box.top, a.box.bottom, b.box.top, b.box.bottom)
        } else {
            // Horizontal lines stack vertically (Y is perpendicular, X is main)
            perpGap = intervalGap(a.box.top, a.box.bottom, b.box.top, b.box.bottom)
            mainGap = intervalGap(a.box.left, a.box.right, b.box.left, b.box.right)
        }

        val maxPerpGap = max(14f, avgChar * 1.45f)
        val maxMainGap = max(10f, avgChar * 0.70f)
        if (perpGap > maxPerpGap || mainGap > maxMainGap) return false

        // If separated by a visible dark border / panel wall, NEVER merge adjacent bubbles!
        if (perpGap >= 4 && hasBorderBarrierBetween(a.box, b.box, vertical, sampler)) {
            return false
        }
        return true
    }

    private fun intervalGap(startA: Int, endA: Int, startB: Int, endB: Int): Int {
        if (endA < startB) return startB - endA
        if (endB < startA) return startA - endB
        return 0
    }

    internal fun hasBorderBarrierBetween(
        a: BoxRect,
        b: BoxRect,
        vertical: Boolean,
        sampler: PixelSampler,
    ): Boolean {
        val w = sampler.width
        val h = sampler.height
        if (w <= 0 || h <= 0) return false

        val (first, second) = if (vertical) {
            if (a.right <= b.left) a to b else b to a
        } else {
            if (a.bottom <= b.top) a to b else b to a
        }

        val start = if (vertical) first.right else first.bottom
        val end = if (vertical) second.left else second.top
        if (end - start < 3) return false

        val overlapStart = if (vertical) max(first.top, second.top) else max(first.left, second.left)
        val overlapEnd = if (vertical) min(first.bottom, second.bottom) else min(first.right, second.right)
        if (overlapEnd <= overlapStart) return false

        val fracs = floatArrayOf(0.25f, 0.5f, 0.75f)
        var barrierHits = 0
        for (f in fracs) {
            val cross = (overlapStart + (overlapEnd - overlapStart) * f).toInt()
                .coerceIn(0, (if (vertical) h else w) - 1)
            var darkRun = 0
            var sawBrightBefore = false
            var crossedWall = false
            for (pos in start..end) {
                val x = if (vertical) pos.coerceIn(0, w - 1) else cross
                val y = if (vertical) cross else pos.coerceIn(0, h - 1)
                val luma = argbLuma(sampler.pixelAt(x, y))
                if (luma > 165f) {
                    if (darkRun >= 2 && sawBrightBefore) {
                        crossedWall = true
                        break
                    }
                    sawBrightBefore = true
                    darkRun = 0
                } else if (luma < 60f) {
                    darkRun++
                    if (darkRun >= 4 && sawBrightBefore) {
                        crossedWall = true
                        break
                    }
                } else {
                    if (darkRun >= 2 && sawBrightBefore) {
                        crossedWall = true
                        break
                    }
                    darkRun = 0
                }
            }
            if (crossedWall) barrierHits++
        }
        return barrierHits >= 2
    }

    internal data class BackgroundSample(
        val style: BackgroundStyle,
        val medianArgb: Int,
        val meanLuma: Float,
        val stdDev: Float,
        val uniformFraction: Float,
    )

    internal fun classifyBackground(
        lineBoxes: List<BoxRect>,
        elementBoxes: List<BoxRect>,
        sampler: PixelSampler,
    ): BackgroundSample {
        val w = sampler.width
        val h = sampler.height
        val rs = ArrayList<Int>(256)
        val gs = ArrayList<Int>(256)
        val bs = ArrayList<Int>(256)
        val lumas = ArrayList<Float>(256)

        val union = lineBoxes.reduce { acc, r -> acc.union(r) }
        val innerPad = 1
        val outerPad = 5
        val outer = union.expanded(outerPad, w, h)
        val inner = union.expanded(innerPad, w, h)

        val step = max(1, ((outer.width + outer.height) / 140).coerceAtLeast(1))

        fun addSample(x: Int, y: Int) {
            if (x !in 0 until w || y !in 0 until h) return
            for (el in elementBoxes) {
                if (x in (el.left - 1)..el.right && y in (el.top - 1)..el.bottom) return
            }
            val c = sampler.pixelAt(x, y)
            rs += (c ushr 16) and 0xFF
            gs += (c ushr 8) and 0xFF
            bs += c and 0xFF
            lumas += argbLuma(c)
        }

        // Outer ring bands (top, bottom, left, right)
        for (x in outer.left until outer.right step step) {
            for (y in outer.top until inner.top) addSample(x, y)
            for (y in inner.bottom until outer.bottom) addSample(x, y)
        }
        for (y in inner.top until inner.bottom step step) {
            for (x in outer.left until inner.left) addSample(x, y)
            for (x in inner.right until outer.right) addSample(x, y)
        }

        // Also include safe gaps between lines inside the union box
        if (lumas.size < 24) {
            for (y in inner.top until inner.bottom step max(2, step * 2)) {
                for (x in inner.left until inner.right step max(2, step * 2)) {
                    addSample(x, y)
                }
            }
        }

        if (lumas.isEmpty()) {
            return BackgroundSample(BackgroundStyle.ON_ARTWORK, 0xFFFFFFFF.toInt(), 128f, 64f, 0f)
        }

        rs.sort()
        gs.sort()
        bs.sort()
        val sortedLuma = lumas.sorted()
        val mid = lumas.size / 2
        val medR = rs[mid]
        val medG = gs[mid]
        val medB = bs[mid]
        val medLuma = sortedLuma[mid]
        val medArgb = (0xFF shl 24) or (medR shl 16) or (medG shl 8) or medB

        var sum = 0.0
        for (l in lumas) sum += l
        val mean = (sum / lumas.size).toFloat()

        var sqSum = 0.0
        var uniformCount = 0
        for (l in lumas) {
            val d = l - mean
            sqSum += d * d
            if (abs(l - medLuma) <= 18f) uniformCount++
        }
        val stdDev = sqrt(sqSum / lumas.size).toFloat()
        val uniformFraction = uniformCount.toFloat() / lumas.size.toFloat()

        val style = when {
            medLuma >= 185f && stdDev < 26f && uniformFraction >= 0.72f -> BackgroundStyle.BUBBLE_LIGHT
            medLuma <= 70f && stdDev < 26f && uniformFraction >= 0.72f -> BackgroundStyle.BUBBLE_DARK
            else -> BackgroundStyle.ON_ARTWORK
        }

        return BackgroundSample(style, medArgb, mean, stdDev, uniformFraction)
    }
}
