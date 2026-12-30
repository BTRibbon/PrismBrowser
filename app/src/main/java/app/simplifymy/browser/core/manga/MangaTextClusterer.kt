package app.simplifymy.browser.core.manga

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

class MangaTextClusterer {

    fun cluster(
        rawLines: List<OcrLine>,
        sampler: PixelSampler,
        includeNoBubble: Boolean = true,
    ): List<TextCluster> {
        if (rawLines.isEmpty()) return emptyList()

        // Step 1: Detach furigana from OCR text while keeping its boxes in extraEraseBoxes for spotless cleaning
        val lines = filterAndAttachFurigana(rawLines)
        if (lines.isEmpty()) return emptyList()

        // Step 2: Disjoint-set union to group lines belonging to the same speech bubble / text block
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
            val eraseBoxes = lineBoxes + ordered.flatMap { it.extraEraseBoxes }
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
                eraseBoxes = eraseBoxes,
            )
        }.filter { it.text.isNotEmpty() }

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

    /**
     * Classifies a single bounding box (e.g., a VLM-recovered missed bubble) using the exact same
     * 3-tier background detector.
     */
    fun classifySingleBox(id: Int, box: BoxRect, text: String, sampler: PixelSampler): TextCluster {
        val bg = classifyBackground(listOf(box), listOf(box), sampler)
        val isVert = box.height > box.width * 1.15f
        return TextCluster(
            id = id,
            text = text,
            box = box,
            lineBoxes = listOf(box),
            elementBoxes = listOf(box),
            vertical = isVert,
            backgroundStyle = bg.style,
            bgColorArgb = bg.medianArgb,
            bgStdDev = bg.stdDev,
            eraseBoxes = listOf(box),
        )
    }

    /**
     * Detects tiny Japanese furigana lines hugging the right side of vertical kanji lines
     * (or directly above horizontal kanji lines), strips them from OCR text so they don't
     * pollute translation, and attaches their boxes to the host line's [OcrLine.extraEraseBoxes].
     */
    internal fun filterAndAttachFurigana(lines: List<OcrLine>): List<OcrLine> {
        if (lines.size <= 1) return lines
        val hostOf = IntArray(lines.size) { -1 }

        for (i in lines.indices) {
            val cand = lines[i]
            if (!isAllKanaOrPunct(cand.text)) continue

            var bestHost = -1
            var bestDist = Int.MAX_VALUE
            for (j in lines.indices) {
                if (i == j) continue
                val host = lines[j]
                if (hostOf[j] != -1) continue

                if (host.vertical) {
                    // Furigana sits right of vertical kanji line and is much narrower
                    if (cand.box.width >= host.box.width * 0.60f) continue
                    val gapX = cand.box.left - host.box.right
                    if (gapX < -host.box.width * 0.15f || gapX > host.box.width * 0.62f) continue
                    val overlapY = min(cand.box.bottom, host.box.bottom) - max(cand.box.top, host.box.top)
                    if (overlapY < cand.box.height * 0.45f) continue
                    val d = abs(gapX)
                    if (d < bestDist) {
                        bestDist = d
                        bestHost = j
                    }
                } else {
                    // Horizontal furigana sits immediately above horizontal kanji line
                    if (cand.box.height >= host.box.height * 0.58f) continue
                    val gapY = host.box.top - cand.box.bottom
                    if (gapY < -host.box.height * 0.15f || gapY > host.box.height * 0.65f) continue
                    val overlapX = min(cand.box.right, host.box.right) - max(cand.box.left, host.box.left)
                    if (overlapX < cand.box.width * 0.45f) continue
                    val d = abs(gapY)
                    if (d < bestDist) {
                        bestDist = d
                        bestHost = j
                    }
                }
            }
            if (bestHost != -1) {
                hostOf[i] = bestHost
            }
        }

        val attached = Array(lines.size) { mutableListOf<BoxRect>() }
        for (i in lines.indices) {
            val h = hostOf[i]
            if (h != -1) {
                attached[h] += lines[i].box
            }
        }

        return lines.indices
            .filter { hostOf[it] == -1 }
            .map { idx ->
                val l = lines[idx]
                if (attached[idx].isEmpty()) l else l.copy(extraEraseBoxes = l.extraEraseBoxes + attached[idx])
            }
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
        if (sizeRatio > 2.2f) return false

        val perpGap: Int
        val mainGap: Int
        if (vertical) {
            perpGap = intervalGap(a.box.left, a.box.right, b.box.left, b.box.right)
            mainGap = intervalGap(a.box.top, a.box.bottom, b.box.top, b.box.bottom)
        } else {
            perpGap = intervalGap(a.box.top, a.box.bottom, b.box.top, b.box.bottom)
            mainGap = intervalGap(a.box.left, a.box.right, b.box.left, b.box.right)
        }

        val maxPerpGap = max(12f, avgChar * 1.25f)
        val maxMainGap = max(10f, avgChar * 0.65f)
        if (perpGap > maxPerpGap || mainGap > maxMainGap) return false

        // Separate bubbles/boxes divided by a black border or sharp background jump MUST stay separate
        if (perpGap >= 2 && hasBorderBarrierBetween(a.box, b.box, vertical, sampler)) {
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
        if (end - start < 2) return false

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
                } else if (luma < 65f) {
                    darkRun++
                    if (darkRun >= 3 && sawBrightBefore) {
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
        val outerPad = 6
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

        for (x in outer.left until outer.right step step) {
            for (y in outer.top until inner.top) addSample(x, y)
            for (y in inner.bottom until outer.bottom) addSample(x, y)
        }
        for (y in inner.top until inner.bottom step step) {
            for (x in outer.left until inner.left) addSample(x, y)
            for (x in inner.right until outer.right) addSample(x, y)
        }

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
            medLuma >= 185f && ((stdDev < 28f && uniformFraction >= 0.70f) || uniformFraction >= 0.62f) -> BackgroundStyle.BUBBLE_LIGHT
            medLuma <= 72f && ((stdDev < 28f && uniformFraction >= 0.70f) || uniformFraction >= 0.62f) -> BackgroundStyle.BUBBLE_DARK
            else -> BackgroundStyle.ON_ARTWORK
        }

        return BackgroundSample(style, medArgb, mean, stdDev, uniformFraction)
    }
}
