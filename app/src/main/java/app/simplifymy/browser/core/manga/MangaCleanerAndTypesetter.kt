package app.simplifymy.browser.core.manga

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.res.ResourcesCompat
import app.simplifymy.browser.R
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

class MangaCleanerAndTypesetter(private val context: Context) {

    private val comicTypeface: Typeface by lazy {
        runCatching { ResourcesCompat.getFont(context, R.font.manga_comic) }.getOrNull()
            ?: Typeface.DEFAULT_BOLD
    }

    private data class PreparedBubble(
        val item: TranslatedCluster,
        val rect: RectF,
        val layout: StaticLayout,
        val paint: TextPaint,
        val fontSize: Float,
        val textScaleX: Float,
        val needsCalloutPill: Boolean,
        val lightBg: Boolean,
        val bgStdDev: Float,
    )

    private data class BubbleInterior(
        val gridW: Int,
        val gridH: Int,
        val step: Int,
        val originX: Int,
        val originY: Int,
        val mask: BooleanArray,
        val unErodedMask: BooleanArray,
        val areaPx: Int,
        val inscribedRect: RectF,
    )

    fun render(source: Bitmap, items: List<TranslatedCluster>, segMask: MangaSegMask? = null): Bitmap {
        val out = source.copy(Bitmap.Config.ARGB_8888, true)
        val w = out.width
        val h = out.height
        if (items.isEmpty()) return out

        val pixels = IntArray(w * h)
        out.getPixels(pixels, 0, w, 0, 0, w, h)

        val interiors = HashMap<Int, BubbleInterior>(items.size)

        // Phase 1: Flood-fill true bubble interiors + clean Japanese text & furigana cleanly
        for (item in items) {
            val c = item.cluster
            when (c.backgroundStyle) {
                BackgroundStyle.BUBBLE_LIGHT, BackgroundStyle.BUBBLE_DARK -> {
                    val interior = findBubbleInterior(pixels, w, h, c)
                    if (interior != null) {
                        interiors[c.id] = interior
                        cleanFloodFilledBubble(pixels, w, h, c, interior)
                        if (segMask != null) {
                            cleanStrayInnerEdgeGlyphs(pixels, w, h, c, interior, segMask)
                        }
                    } else {
                        cleanUniformBubbleCluster(pixels, w, h, c)
                    }
                }
                BackgroundStyle.ON_ARTWORK -> {
                    cleanOnArtworkCluster(pixels, w, h, c, segMask)
                }
            }
        }
        out.setPixels(pixels, 0, w, 0, 0, w, h)

        // Phase 2: Prepare optimal zero-clip text rects & layouts, then resolve overlaps
        val prepared = items.mapNotNull { item ->
            val text = item.translatedText.trim()
            if (text.isEmpty()) return@mapNotNull null
            prepareBubble(pixels, w, h, item, text, interiors[item.cluster.id])
        }.toMutableList()

        resolveRectOverlaps(prepared, w.toFloat(), h.toFloat())

        // Phase 3: Render scanlation-grade lettering
        val canvas = Canvas(out)
        for (p in prepared) {
            drawPreparedBubble(canvas, p, pixels, w, h)
        }
        return out
    }

    /**
     * Fast BFS flood-fill on a 2x-downsampled grid around [cluster.box] to recover the exact
     * speech-bubble shape (works for ovals, rectangles, cloud bubbles & dark narration bars).
     */
    private fun findBubbleInterior(
        pixels: IntArray,
        w: Int,
        h: Int,
        cluster: TextCluster,
    ): BubbleInterior? {
        val box = cluster.box
        val maxExpandX = max(box.width * 1.45f, w * 0.14f).roundToInt()
        val maxExpandY = max(box.height * 0.65f, h * 0.06f).roundToInt()
        val roi = box.expandedXY(maxExpandX, maxExpandY, w, h)
        val step = 2
        val gw = (roi.width / step).coerceAtLeast(1)
        val gh = (roi.height / step).coerceAtLeast(1)
        if (gw < 8 || gh < 8 || gw * gh > 180_000) return null

        val bg = cluster.bgColorArgb
        val bgLuma = argbLuma(bg)
        val lumaTol = 54f
        val distTol = 62f

        fun isBg(gx: Int, gy: Int): Boolean {
            val px = (roi.left + gx * step).coerceIn(0, w - 1)
            val py = (roi.top + gy * step).coerceIn(0, h - 1)
            val c = pixels[py * w + px]
            return abs(argbLuma(c) - bgLuma) <= lumaTol && colorDistanceRgb(c, bg) <= distTol
        }

        val visited = BooleanArray(gw * gh)
        val queue = IntArray(gw * gh)
        var head = 0
        var tail = 0

        // Seed from background-matching points along a grid inside the original text box
        val sx0 = ((box.left - roi.left) / step).coerceIn(0, gw - 1)
        val sx1 = ((box.right - roi.left) / step).coerceIn(sx0, gw - 1)
        val sy0 = ((box.top - roi.top) / step).coerceIn(0, gh - 1)
        val sy1 = ((box.bottom - roi.top) / step).coerceIn(sy0, gh - 1)
        val stepX = max(1, (sx1 - sx0) / 8)
        val stepY = max(1, (sy1 - sy0) / 8)
        for (gy in sy0..sy1 step stepY) {
            for (gx in sx0..sx1 step stepX) {
                val idx = gy * gw + gx
                if (!visited[idx] && isBg(gx, gy)) {
                    visited[idx] = true
                    queue[tail++] = idx
                }
            }
        }
        if (tail == 0) return null

        var touchedRoiBorder = 0
        var count = 0
        while (head < tail) {
            val cur = queue[head++]
            val gx = cur % gw
            val gy = cur / gw
            count++
            if (gx == 0 || gy == 0 || gx == gw - 1 || gy == gh - 1) touchedRoiBorder++

            if (gx > 0) {
                val n = cur - 1
                if (!visited[n] && isBg(gx - 1, gy)) { visited[n] = true; queue[tail++] = n }
            }
            if (gx + 1 < gw) {
                val n = cur + 1
                if (!visited[n] && isBg(gx + 1, gy)) { visited[n] = true; queue[tail++] = n }
            }
            if (gy > 0) {
                val n = cur - gw
                if (!visited[n] && isBg(gx, gy - 1)) { visited[n] = true; queue[tail++] = n }
            }
            if (gy + 1 < gh) {
                val n = cur + gw
                if (!visited[n] && isBg(gx, gy + 1)) { visited[n] = true; queue[tail++] = n }
            }
        }

        val areaPx = count * step * step
        val borderFrac = touchedRoiBorder.toFloat() / max(1, 2 * (gw + gh))
        // Reject leaked flood-fills (open white manga page margin!) or tiny failed masks
        if (borderFrac > 0.24f) return null
        if (areaPx < box.area * 0.45f || areaPx > box.area * 8.5f) return null

        // Close interior holes (kanji, furigana, dots) enclosed inside the bubble outline:
        // BFS from all non-visited ROI border cells marks the true "outside"; everything else is inside!
        val exterior = BooleanArray(gw * gh)
        var extHead = 0
        var extTail = 0
        for (gx in 0 until gw) {
            val topIdx = gx
            if (!visited[topIdx] && !exterior[topIdx]) { exterior[topIdx] = true; queue[extTail++] = topIdx }
            val botIdx = (gh - 1) * gw + gx
            if (!visited[botIdx] && !exterior[botIdx]) { exterior[botIdx] = true; queue[extTail++] = botIdx }
        }
        for (gy in 1 until gh - 1) {
            val leftIdx = gy * gw
            if (!visited[leftIdx] && !exterior[leftIdx]) { exterior[leftIdx] = true; queue[extTail++] = leftIdx }
            val rightIdx = gy * gw + (gw - 1)
            if (!visited[rightIdx] && !exterior[rightIdx]) { exterior[rightIdx] = true; queue[extTail++] = rightIdx }
        }
        while (extHead < extTail) {
            val cur = queue[extHead++]
            val gx = cur % gw
            val gy = cur / gw
            if (gx > 0) {
                val n = cur - 1
                if (!visited[n] && !exterior[n]) { exterior[n] = true; queue[extTail++] = n }
            }
            if (gx + 1 < gw) {
                val n = cur + 1
                if (!visited[n] && !exterior[n]) { exterior[n] = true; queue[extTail++] = n }
            }
            if (gy > 0) {
                val n = cur - gw
                if (!visited[n] && !exterior[n]) { exterior[n] = true; queue[extTail++] = n }
            }
            if (gy + 1 < gh) {
                val n = cur + gw
                if (!visited[n] && !exterior[n]) { exterior[n] = true; queue[extTail++] = n }
            }
        }
        // Only absorb enclosed holes when hole count stays sane (guards against enclosing big artwork/face)
        var closedCount = 0
        val solidInside = BooleanArray(gw * gh)
        for (i in solidInside.indices) {
            if (!exterior[i]) {
                solidInside[i] = true
                closedCount++
            }
        }
        val finalInside = if (closedCount <= count * 2.4f) solidInside else visited

        // Erode mask by 1 grid cell (2px) so bubble outlines stay razor sharp
        val eroded = BooleanArray(gw * gh)
        var minGX = gw; var maxGX = 0; var minGY = gh; var maxGY = 0
        for (gy in 1 until gh - 1) {
            val row = gy * gw
            for (gx in 1 until gw - 1) {
                val i = row + gx
                if (finalInside[i] && finalInside[i - 1] && finalInside[i + 1] && finalInside[i - gw] && finalInside[i + gw]) {
                    eroded[i] = true
                    if (gx < minGX) minGX = gx
                    if (gx > maxGX) maxGX = gx
                    if (gy < minGY) minGY = gy
                    if (gy > maxGY) maxGY = gy
                }
            }
        }
        if (maxGX <= minGX || maxGY <= minGY) return null

        // Measure comfortable inscribed rect over the middle 16%..84% of bubble height
        val yA = (minGY + (maxGY - minGY) * 0.16f).roundToInt().coerceIn(minGY, maxGY)
        val yB = (minGY + (maxGY - minGY) * 0.84f).roundToInt().coerceIn(yA, maxGY)
        val lefts = ArrayList<Int>(yB - yA + 1)
        val rights = ArrayList<Int>(yB - yA + 1)
        for (gy in yA..yB) {
            val row = gy * gw
            var l = -1; var r = -1
            for (gx in minGX..maxGX) {
                if (eroded[row + gx]) {
                    if (l == -1) l = gx
                    r = gx
                }
            }
            if (l != -1 && r - l >= 4) {
                lefts += l
                rights += r
            }
        }
        if (lefts.isEmpty()) return null
        lefts.sort()
        rights.sort()
        // Use 25th percentile left & 75th percentile right for wide oval fit without touching curved corners
        val insL = lefts[(lefts.size * 0.28f).toInt().coerceIn(0, lefts.lastIndex)]
        val insR = rights[(rights.size * 0.72f).toInt().coerceIn(0, rights.lastIndex)]

        val rLeft = roi.left + insL * step
        val rRight = roi.left + (insR + 1) * step
        val rTop = roi.top + yA * step
        val rBottom = roi.top + (yB + 1) * step
        val padX = ((rRight - rLeft) * 0.10f).coerceIn(8f, 20f)
        val padY = ((rBottom - rTop) * 0.08f).coerceIn(6f, 16f)
        val inscribed = RectF(
            rLeft + padX,
            rTop + padY,
            (rRight - padX).coerceAtLeast(rLeft + padX + 16f),
            (rBottom - padY).coerceAtLeast(rTop + padY + 16f),
        )

        return BubbleInterior(gw, gh, step, roi.left, roi.top, eroded, finalInside, areaPx, inscribed)
    }

    private fun cleanStrayInnerEdgeGlyphs(
        pixels: IntArray,
        w: Int,
        h: Int,
        cluster: TextCluster,
        interior: BubbleInterior,
        segMask: MangaSegMask,
    ) {
        val fill = cluster.bgColorArgb
        val box = cluster.box
        val x0 = box.left.coerceIn(0, w - 1)
        val x1 = box.right.coerceIn(x0, w)
        val y0 = box.top.coerceIn(0, h - 1)
        val y1 = box.bottom.coerceIn(y0, h)
        val step = interior.step
        val gw = interior.gridW
        val gh = interior.gridH
        for (y in y0 until y1) {
            val gy = (y - interior.originY) / step
            if (gy !in 0 until gh) continue
            val rowOff = y * w
            val gRow = gy * gw
            for (x in x0 until x1) {
                val gx = (x - interior.originX) / step
                if (gx !in 0 until gw) continue
                if (interior.unErodedMask[gRow + gx] && segMask.isTextAt(x, y, threshold = 95)) {
                    pixels[rowOff + x] = fill
                }
            }
        }
    }

    private fun cleanFloodFilledBubble(
        pixels: IntArray,
        w: Int,
        h: Int,
        cluster: TextCluster,
        interior: BubbleInterior,
    ) {
        val fill = cluster.bgColorArgb
        val step = interior.step
        val gw = interior.gridW
        val gh = interior.gridH
        // Fill every eroded cell strictly inside the true bubble interior
        for (gy in 0 until gh) {
            val row = gy * gw
            val py0 = (interior.originY + gy * step).coerceIn(0, h - 1)
            val py1 = min(h, py0 + step)
            for (gx in 0 until gw) {
                if (!interior.mask[row + gx]) continue
                val px0 = (interior.originX + gx * step).coerceIn(0, w - 1)
                val px1 = min(w, px0 + step)
                for (y in py0 until py1) {
                    val off = y * w
                    for (x in px0 until px1) {
                        pixels[off + x] = fill
                    }
                }
            }
        }
    }

    private fun cleanUniformBubbleCluster(
        pixels: IntArray,
        w: Int,
        h: Int,
        cluster: TextCluster,
    ) {
        val fill = cluster.bgColorArgb
        val isLight = cluster.backgroundStyle == BackgroundStyle.BUBBLE_LIGHT
        val boxes = cluster.eraseBoxes.ifEmpty { cluster.lineBoxes.ifEmpty { listOf(cluster.box) } }

        for (rawBox in boxes) {
            val b = rawBox.expanded(4, w, h)
            val bw = b.width
            val bh = b.height
            if (bw <= 0 || bh <= 0) continue

            for (y in b.top until b.bottom) {
                val edgeDistY = min(y - b.top, b.bottom - 1 - y)
                val rowOff = y * w
                for (x in b.left until b.right) {
                    val edgeDistX = min(x - b.left, b.right - 1 - x)
                    val edgeDist = min(edgeDistX, edgeDistY)
                    val orig = pixels[rowOff + x]
                    val luma = argbLuma(orig)

                    if (isLight && edgeDist <= 3 && luma < 75f && touchesDarkOutside(pixels, w, h, x, y, b)) {
                        continue
                    }
                    if (!isLight && edgeDist <= 3 && luma > 185f && touchesLightOutside(pixels, w, h, x, y, b)) {
                        continue
                    }

                    val alpha = when {
                        edgeDist == 0 -> 0.55f
                        edgeDist == 1 -> 0.85f
                        else -> 1f
                    }
                    pixels[rowOff + x] = if (alpha >= 0.99f) fill else blendArgb(orig, fill, alpha)
                }
            }
        }
    }

    private fun touchesDarkOutside(pixels: IntArray, w: Int, h: Int, x: Int, y: Int, box: BoxRect): Boolean {
        for (dy in -2..2) {
            for (dx in -2..2) {
                val nx = x + dx; val ny = y + dy
                if (nx !in 0 until w || ny !in 0 until h) continue
                if (!box.contains(nx, ny) && argbLuma(pixels[ny * w + nx]) < 75f) return true
            }
        }
        return false
    }

    private fun touchesLightOutside(pixels: IntArray, w: Int, h: Int, x: Int, y: Int, box: BoxRect): Boolean {
        for (dy in -2..2) {
            for (dx in -2..2) {
                val nx = x + dx; val ny = y + dy
                if (nx !in 0 until w || ny !in 0 until h) continue
                if (!box.contains(nx, ny) && argbLuma(pixels[ny * w + nx]) > 185f) return true
            }
        }
        return false
    }

    private fun cleanOnArtworkCluster(
        pixels: IntArray,
        w: Int,
        h: Int,
        cluster: TextCluster,
        segMask: MangaSegMask? = null,
    ) {
        val margin = 18
        val union = cluster.eraseBoxes.ifEmpty { listOf(cluster.box) }.reduce { acc, r -> acc.union(r) }
        val region = union.expanded(margin, w, h)
        val rw = region.width
        val rh = region.height
        if (rw <= 2 || rh <= 2) return

        val sub = IntArray(rw * rh)
        for (y in 0 until rh) {
            System.arraycopy(pixels, (region.top + y) * w + region.left, sub, y * rw, rw)
        }

        val mask = BooleanArray(rw * rh)
        val targetBoxes = cluster.elementBoxes.ifEmpty { cluster.eraseBoxes.ifEmpty { cluster.lineBoxes } }

        // If comic-text-detector pixel segmentation mask is available, use it first for spotless dark/textured removal!
        if (segMask != null) {
            for (rawBox in targetBoxes) {
                val local = BoxRect(
                    left = (rawBox.left - region.left - 6).coerceIn(0, rw),
                    top = (rawBox.top - region.top - 6).coerceIn(0, rh),
                    right = (rawBox.right - region.left + 6).coerceIn(0, rw),
                    bottom = (rawBox.bottom - region.top + 6).coerceIn(0, rh),
                )
                for (y in local.top until local.bottom) {
                    val imgY = region.top + y
                    val rowOff = y * rw
                    for (x in local.left until local.right) {
                        val imgX = region.left + x
                        if (segMask.isTextAt(imgX, imgY, threshold = 80)) {
                            mask[rowOff + x] = true
                        }
                    }
                }
            }
        }

        val ctdCount = mask.count { it }
        if (ctdCount < 16) {
            for (rawBox in targetBoxes) {
                val local = BoxRect(
                    left = (rawBox.left - region.left - 2).coerceIn(0, rw),
                    top = (rawBox.top - region.top - 2).coerceIn(0, rh),
                    right = (rawBox.right - region.left + 2).coerceIn(0, rw),
                    bottom = (rawBox.bottom - region.top + 2).coerceIn(0, rh),
                )
                val stats = sampleLocalBorderColor(sub, rw, rh, local)
                val thresholdDist = max(28f, stats.stdDev * 0.90f + 16f)
                val thresholdLuma = max(24f, stats.stdDev * 0.78f + 12f)

                for (y in local.top until local.bottom) {
                    val rowOff = y * rw
                    for (x in local.left until local.right) {
                        val c = sub[rowOff + x]
                        if (colorDistanceRgb(c, stats.medianArgb) >= thresholdDist || abs(argbLuma(c) - stats.medianLuma) >= thresholdLuma) {
                            mask[rowOff + x] = true
                        }
                    }
                }
            }
        }

        val maskedCount = mask.count { it }
        if (maskedCount == 0) return
        val maxReasonable = (union.area * 0.88f).toInt().coerceAtLeast(1)
        if (ctdCount < 16 && maskedCount > maxReasonable) {
            mask.fill(false)
            for (rawBox in targetBoxes) {
                val local = BoxRect(
                    left = (rawBox.left - region.left - 1).coerceIn(0, rw),
                    top = (rawBox.top - region.top - 1).coerceIn(0, rh),
                    right = (rawBox.right - region.left + 1).coerceIn(0, rw),
                    bottom = (rawBox.bottom - region.top + 1).coerceIn(0, rh),
                )
                val stats = sampleLocalBorderColor(sub, rw, rh, local)
                for (y in local.top until local.bottom) {
                    val rowOff = y * rw
                    for (x in local.left until local.right) {
                        val c = sub[rowOff + x]
                        if (abs(argbLuma(c) - stats.medianLuma) >= 58f || colorDistanceRgb(c, stats.medianArgb) >= 68f) {
                            mask[rowOff + x] = true
                        }
                    }
                }
            }
        }

        val dilateRad = if (ctdCount >= 16) 4 else 2
        val dilated = dilateMask(mask, rw, rh, radius = dilateRad)
        inpaintMaskedPixels(sub, rw, rh, dilated, maxRayDist = if (ctdCount >= 16) 36 else 28)

        for (y in 0 until rh) {
            System.arraycopy(sub, y * rw, pixels, (region.top + y) * w + region.left, rw)
        }
    }

    private data class LocalBgStats(val medianArgb: Int, val medianLuma: Float, val stdDev: Float)

    private fun sampleLocalBorderColor(sub: IntArray, rw: Int, rh: Int, local: BoxRect): LocalBgStats {
        val rs = ArrayList<Int>(64)
        val gs = ArrayList<Int>(64)
        val bs = ArrayList<Int>(64)
        val lumas = ArrayList<Float>(64)
        val outer = local.expanded(5, rw, rh)
        fun add(x: Int, y: Int) {
            val c = sub[y * rw + x]
            rs += (c ushr 16) and 0xFF
            gs += (c ushr 8) and 0xFF
            bs += c and 0xFF
            lumas += argbLuma(c)
        }
        for (x in outer.left until outer.right) {
            for (y in outer.top until local.top) add(x, y)
            for (y in local.bottom until outer.bottom) add(x, y)
        }
        for (y in local.top until local.bottom) {
            for (x in outer.left until local.left) add(x, y)
            for (x in local.right until outer.right) add(x, y)
        }
        if (lumas.isEmpty()) return LocalBgStats(0xFF808080.toInt(), 128f, 32f)
        rs.sort(); gs.sort(); bs.sort()
        val sortedL = lumas.sorted()
        val mid = lumas.size / 2
        val mean = lumas.average().toFloat()
        var sq = 0.0
        for (l in lumas) { val d = l - mean; sq += d * d }
        return LocalBgStats((0xFF shl 24) or (rs[mid] shl 16) or (gs[mid] shl 8) or bs[mid], sortedL[mid], sqrt(sq / lumas.size).toFloat())
    }

    private fun prepareBubble(
        pixels: IntArray,
        w: Int,
        h: Int,
        item: TranslatedCluster,
        text: String,
        interior: BubbleInterior?,
    ): PreparedBubble {
        val c = item.cluster
        val isArtwork = c.backgroundStyle == BackgroundStyle.ON_ARTWORK

        // Minimum comfortable readable font size scaled proportionally to page width
        val minReadableSize = max(14f, w * 0.0135f)
        val baseRect: RectF = when {
            isArtwork -> {
                val box = c.box
                val targetW = if (c.vertical && box.height > box.width * 1.3f) {
                    max(box.width, min((box.height * 0.95f).roundToInt(), (w * 0.44f).roundToInt()))
                } else {
                    max(box.width, (w * 0.24f).roundToInt()).coerceAtMost((w * 0.88f).roundToInt())
                }
                val targetH = max(box.height, (min(w, h) * 0.075f).roundToInt())
                val left = (box.centerX - targetW * 0.5f).coerceIn(8f, (w - 8f - targetW).coerceAtLeast(8f))
                val top = (box.centerY - targetH * 0.5f).coerceIn(8f, (h - 8f - targetH).coerceAtLeast(8f))
                RectF(left, top, (left + targetW).coerceAtMost(w - 8f), (top + targetH).coerceAtMost(h - 8f))
            }
            interior != null -> RectF(interior.inscribedRect)
            else -> computeFallbackBubbleRect(pixels, w, h, c)
        }

        val (meanLuma, stdDev) = if (isArtwork) {
            measureRegionLumaStats(
                pixels, w, h,
                baseRect.left.roundToInt(), baseRect.top.roundToInt(),
                baseRect.right.roundToInt(), baseRect.bottom.roundToInt(),
            )
        } else {
            argbLuma(c.bgColorArgb) to 0f
        }

        val lightBg = if (isArtwork) meanLuma >= 128f else c.backgroundStyle != BackgroundStyle.BUBBLE_DARK
        val textColor = if (lightBg) Color.rgb(18, 18, 22) else Color.rgb(252, 252, 255)
        val maxSize = if (isArtwork) {
            min(66f, max(c.box.width, c.box.height) * 0.34f).coerceAtLeast(minReadableSize + 4f)
        } else {
            min(62f, max(baseRect.height(), baseRect.width()) * 0.32f).coerceAtLeast(minReadableSize + 4f)
        }

        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = comicTypeface
            color = textColor
            style = Paint.Style.FILL
            textScaleX = 1f
        }

        // Wide flat narration bar (e.g. Page 2 black horizontal bar): keep text strictly inside bar height!
        val isWideFlatBar = !isArtwork && c.box.width > c.box.height * 3.2f
        val barRect = if (isWideFlatBar) {
            val l = (c.box.left - 24f).coerceAtLeast(12f)
            val r = (c.box.right + 24f).coerceAtMost(w - 12f)
            val t = (c.box.top - 6f).coerceAtLeast(4f)
            val b = (c.box.bottom + 6f).coerceAtMost(h - 4f)
            RectF(l, t, r, b)
        } else {
            baseRect
        }

        // Pass 1: Fit comfortably inside true bubble interior with ZERO mid-word breaks
        var rect = RectF(barRect)
        val pass1Floor = if (isWideFlatBar) max(12f, w * 0.011f) else minReadableSize
        var layout = fitTextLayout(text, rect.width().roundToInt(), rect.height().roundToInt(), paint, pass1Floor, maxSize, 0.94f)
        var usedScaleX = 1f
        var needsPill = false

        // Pass 2: If clipped OR any word broke mid-syllable inside a skinny vertical box, condense gently (0.85x) and allow slightly smaller legible size
        val tinyFloor = max(11.5f, w * 0.0095f)
        if (!isArtwork && (layout.height > rect.height() * 1.03f || !allWordsFitWidth(text, rect.width().roundToInt(), paint))) {
            usedScaleX = if (isWideFlatBar) 0.90f else 0.85f
            paint.textScaleX = usedScaleX
            layout = fitTextLayout(text, rect.width().roundToInt(), rect.height().roundToInt(), paint, tinyFloor, maxSize, 0.90f)
        }

        // Pass 3: Zero-clip & zero-word-break guarantee — expand skinny box cleanly & back with crisp rounded callout pill!
        if (!isWideFlatBar && (layout.height > rect.height() * 1.04f || !allWordsFitWidth(text, rect.width().roundToInt(), paint))) {
            val desiredW = max(rect.width() * 1.45f, w * 0.16f).coerceAtMost(w * 0.44f)
            val cx = rect.centerX()
            val left = (cx - desiredW * 0.5f).coerceIn(10f, (w - 10f - desiredW).coerceAtLeast(10f))
            rect = RectF(left, rect.top, (left + desiredW).coerceAtMost(w - 10f), rect.bottom)
            usedScaleX = 0.90f
            paint.textScaleX = usedScaleX
            val expandedMaxH = max(rect.height(), (h * 0.34f)).roundToInt()
            layout = fitTextLayout(text, rect.width().roundToInt(), expandedMaxH, paint, tinyFloor, maxSize, 0.92f)
            if (layout.height > rect.height()) {
                val cy = rect.centerY()
                val newH = layout.height + 14f
                val top = (cy - newH * 0.5f).coerceIn(8f, (h - 8f - newH).coerceAtLeast(8f))
                rect = RectF(rect.left, top, rect.right, (top + newH).coerceAtMost(h - 8f))
            }
            if (!isArtwork) needsPill = true
        }

        return PreparedBubble(
            item = item,
            rect = rect,
            layout = layout,
            paint = paint,
            fontSize = paint.textSize,
            textScaleX = usedScaleX,
            needsCalloutPill = needsPill,
            lightBg = lightBg,
            bgStdDev = stdDev,
        )
    }

    private fun computeFallbackBubbleRect(pixels: IntArray, w: Int, h: Int, cluster: TextCluster): RectF {
        val box = cluster.box
        val pad = 4
        var left = (box.left - pad).coerceAtLeast(0)
        var right = (box.right + pad).coerceAtMost(w)
        val top = (box.top - pad).coerceAtLeast(0)
        val bottom = (box.bottom + pad).coerceAtMost(h)

        if (box.height > box.width * 1.15f) {
            val targetMaxW = min((box.height * 0.85f).roundToInt(), (w * 0.34f).roundToInt())
            val maxExpandEach = ((targetMaxW - (right - left)) / 2).coerceAtLeast(0)
            val probeYs = intArrayOf(
                (top + (bottom - top) * 0.12f).toInt().coerceIn(0, h - 1),
                (top + (bottom - top) * 0.25f).toInt().coerceIn(0, h - 1),
                (top + (bottom - top) * 0.38f).toInt().coerceIn(0, h - 1),
                ((top + bottom) / 2).coerceIn(0, h - 1),
                (top + (bottom - top) * 0.62f).toInt().coerceIn(0, h - 1),
                (top + (bottom - top) * 0.75f).toInt().coerceIn(0, h - 1),
                (top + (bottom - top) * 0.88f).toInt().coerceIn(0, h - 1),
            )
            val bg = cluster.bgColorArgb
            val bgLuma = argbLuma(bg)
            var expandL = 0
            while (expandL < maxExpandEach && left - expandL - 6 >= 0) {
                val px = left - expandL - 6
                if (probeYs.any { py ->
                        val c = pixels[py * w + px]
                        colorDistanceRgb(c, bg) > 34f || abs(argbLuma(c) - bgLuma) > 32f
                    }
                ) break
                expandL += 2
            }
            var expandR = 0
            while (expandR < maxExpandEach && right + expandR + 6 < w) {
                val px = right + expandR + 6
                if (probeYs.any { py ->
                        val c = pixels[py * w + px]
                        colorDistanceRgb(c, bg) > 34f || abs(argbLuma(c) - bgLuma) > 32f
                    }
                ) break
                expandR += 2
            }
            left -= expandL
            right += expandR
        }
        return RectF(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())
    }

    private fun resolveRectOverlaps(bubbles: MutableList<PreparedBubble>, pageW: Float, pageH: Float) {
        if (bubbles.size <= 1) return
        repeat(2) {
            bubbles.sortBy { it.rect.top }
            for (i in bubbles.indices) {
                for (j in i + 1 until bubbles.size) {
                    val a = bubbles[i].rect
                    val b = bubbles[j].rect
                    if (a.intersects(b.left, b.top, b.right, b.bottom)) {
                        val overlapY = min(a.bottom, b.bottom) - max(a.top, b.top)
                        val overlapX = min(a.right, b.right) - max(a.left, b.left)
                        if (overlapX > 6f && overlapY > 6f && overlapX < overlapY * 1.8f) {
                            val shift = overlapX * 0.52f + 2f
                            if (a.centerX() <= b.centerX()) {
                                a.offset(-shift, 0f)
                                b.offset(shift, 0f)
                            } else {
                                a.offset(shift, 0f)
                                b.offset(-shift, 0f)
                            }
                        } else if (overlapY > 6f) {
                            val shift = overlapY * 0.52f + 2f
                            a.offset(0f, -shift)
                            b.offset(0f, shift)
                        }
                        clampRect(a, pageW, pageH)
                        clampRect(b, pageW, pageH)
                    }
                }
            }
        }
    }

    private fun clampRect(r: RectF, pageW: Float, pageH: Float) {
        val dx = when {
            r.left < 6f -> 6f - r.left
            r.right > pageW - 6f -> (pageW - 6f) - r.right
            else -> 0f
        }
        val dy = when {
            r.top < 6f -> 6f - r.top
            r.bottom > pageH - 6f -> (pageH - 6f) - r.bottom
            else -> 0f
        }
        r.offset(dx, dy)
    }

    private fun drawPreparedBubble(
        canvas: Canvas,
        p: PreparedBubble,
        pixels: IntArray,
        imgW: Int,
        imgH: Int,
    ) {
        val isArtwork = p.item.cluster.backgroundStyle == BackgroundStyle.ON_ARTWORK
        val tx = p.rect.left + (p.rect.width() - p.layout.width) * 0.5f
        val ty = p.rect.top + (p.rect.height() - p.layout.height) * 0.5f

        if (p.needsCalloutPill) {
            val padX = (p.fontSize * 0.42f).coerceIn(8f, 16f)
            val padY = (p.fontSize * 0.30f).coerceIn(6f, 12f)
            val pill = RectF(tx - padX, ty - padY, tx + p.layout.width + padX, ty + p.layout.height + padY)
            val rad = min(pill.width(), pill.height()) * 0.22f
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = p.item.cluster.bgColorArgb
                style = Paint.Style.FILL
            }
            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (p.lightBg) Color.argb(180, 20, 20, 24) else Color.argb(180, 235, 238, 245)
                style = Paint.Style.STROKE
                strokeWidth = 2f
            }
            canvas.drawRoundRect(pill, rad, rad, bgPaint)
            canvas.drawRoundRect(pill, rad, rad, borderPaint)
        }

        if (isArtwork) {
            if (p.bgStdDev > 38f) {
                val padX = (p.fontSize * 0.42f).coerceIn(7f, 15f)
                val padY = (p.fontSize * 0.28f).coerceIn(5f, 11f)
                val pillRect = RectF(tx - padX, ty - padY, tx + p.layout.width + padX, ty + p.layout.height + padY)
                val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = if (p.lightBg) Color.argb(110, 255, 255, 255) else Color.argb(115, 0, 0, 0)
                    style = Paint.Style.FILL
                }
                val r = min(pillRect.width(), pillRect.height()) * 0.34f
                canvas.drawRoundRect(pillRect, r, r, haloPaint)
            }
            val strokeColor = if (p.lightBg) Color.WHITE else Color.rgb(14, 14, 18)
            val strokePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = comicTypeface
                textSize = p.fontSize
                textScaleX = p.textScaleX
                color = strokeColor
                style = Paint.Style.STROKE
                strokeJoin = Paint.Join.ROUND
                strokeCap = Paint.Cap.ROUND
                strokeWidth = (p.fontSize * 0.24f).coerceIn(4.5f, 11.5f)
            }
            val strokeLayout = buildLayout(p.item.translatedText.trim(), p.layout.width, strokePaint, 0.94f)
            canvas.save()
            canvas.translate(tx, ty)
            strokeLayout.draw(canvas)
            p.layout.draw(canvas)
            canvas.restore()
            return
        }

        // Auto high-contrast protective stroke when non-artwork bubble text touches dark hair/coat/border
        var clashFrac = 0f
        if (!p.needsCalloutPill) {
            val sx0 = p.rect.left.roundToInt().coerceIn(0, imgW - 1)
            val sy0 = p.rect.top.roundToInt().coerceIn(0, imgH - 1)
            val sx1 = p.rect.right.roundToInt().coerceIn(sx0, imgW)
            val sy1 = p.rect.bottom.roundToInt().coerceIn(sy0, imgH)
            var total = 0
            var clashes = 0
            for (y in sy0 until sy1 step 6) {
                val off = y * imgW
                for (x in sx0 until sx1 step 6) {
                    val luma = argbLuma(pixels[off + x])
                    total++
                    if ((p.lightBg && luma < 145f) || (!p.lightBg && luma > 110f)) {
                        clashes++
                    }
                }
            }
            if (total > 0) clashFrac = clashes.toFloat() / total.toFloat()
        }

        canvas.save()
        canvas.translate(tx, ty)
        if (clashFrac > 0.12f) {
            val strokePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = comicTypeface
                textSize = p.fontSize
                textScaleX = p.textScaleX
                color = if (p.lightBg) Color.argb(242, 255, 255, 255) else Color.argb(242, 16, 16, 22)
                style = Paint.Style.STROKE
                strokeJoin = Paint.Join.ROUND
                strokeCap = Paint.Cap.ROUND
                strokeWidth = (p.fontSize * 0.22f).coerceIn(4f, 9f)
            }
            val strokeLayout = buildLayout(p.item.translatedText.trim(), p.layout.width, strokePaint, 0.94f)
            strokeLayout.draw(canvas)
        }
        p.layout.draw(canvas)
        canvas.restore()
    }

    private fun allWordsFitWidth(text: String, maxW: Int, paint: TextPaint): Boolean {
        val safeW = maxW.coerceAtLeast(16).toFloat()
        val tokens = text.split(Regex("\\s+"))
        for (tok in tokens) {
            if (tok.isEmpty() || tok.length > 20) continue
            // Ignore standalone short ellipsis/punctuation when measuring word breaks
            if (tok.all { it == '.' || it == '…' || it == '!' || it == '?' || it == ',' }) continue
            if (paint.measureText(tok) > safeW * 0.93f) return false
        }
        return true
    }

    private fun fitTextLayout(
        text: String,
        maxW: Int,
        maxH: Int,
        paint: TextPaint,
        minSize: Float,
        maxSize: Float,
        lineSpacingMult: Float,
    ): StaticLayout {
        val safeW = maxW.coerceAtLeast(24)
        val safeH = maxH.coerceAtLeast(24)
        var lo = minSize
        var hi = maxSize
        var best: StaticLayout? = null
        var bestSize = minSize

        repeat(10) {
            val mid = (lo + hi) * 0.5f
            paint.textSize = mid
            val layout = buildLayout(text, safeW, paint, lineSpacingMult)
            if (layout.height <= safeH && allWordsFitWidth(text, safeW, paint)) {
                best = layout
                bestSize = mid
                lo = mid
            } else {
                hi = mid
            }
        }
        paint.textSize = bestSize
        return best ?: buildLayout(text, safeW, paint, lineSpacingMult)
    }

    private fun buildLayout(text: String, width: Int, paint: TextPaint, lineSpacingMult: Float): StaticLayout {
        val builder = StaticLayout.Builder.obtain(text, 0, text.length, paint, width.coerceAtLeast(16))
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setLineSpacing(0f, lineSpacingMult)
            .setIncludePad(false)
            .setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            builder.setUseLineSpacingFromFallbacks(true)
        }
        return builder.build()
    }

    private fun measureRegionLumaStats(
        pixels: IntArray,
        w: Int,
        h: Int,
        l: Int,
        t: Int,
        r: Int,
        b: Int,
    ): Pair<Float, Float> {
        val left = l.coerceIn(0, w - 1)
        val top = t.coerceIn(0, h - 1)
        val right = r.coerceIn(left + 1, w)
        val bottom = b.coerceIn(top + 1, h)
        val step = max(2, ((right - left) + (bottom - top)) / 60)

        var sum = 0.0
        var sumSq = 0.0
        var count = 0
        for (y in top until bottom step step) {
            val rowOff = y * w
            for (x in left until right step step) {
                val luma = argbLuma(pixels[rowOff + x])
                sum += luma
                sumSq += luma * luma
                count++
            }
        }
        if (count == 0) return 128f to 0f
        val mean = (sum / count).toFloat()
        val variance = (sumSq / count - mean * mean).coerceAtLeast(0.0)
        return mean to sqrt(variance).toFloat()
    }

    companion object {
        internal fun dilateMask(mask: BooleanArray, w: Int, h: Int, radius: Int): BooleanArray {
            if (radius <= 0) return mask
            val horiz = BooleanArray(w * h)
            for (y in 0 until h) {
                val rowOff = y * w
                for (x in 0 until w) {
                    if (!mask[rowOff + x]) continue
                    val x0 = max(0, x - radius)
                    val x1 = min(w - 1, x + radius)
                    for (nx in x0..x1) horiz[rowOff + nx] = true
                }
            }
            val out = BooleanArray(w * h)
            for (y in 0 until h) {
                val y0 = max(0, y - radius)
                val y1 = min(h - 1, y + radius)
                for (x in 0 until w) {
                    if (!horiz[y * w + x]) continue
                    for (ny in y0..y1) out[ny * w + x] = true
                }
            }
            return out
        }

        internal fun inpaintMaskedPixels(
            pixels: IntArray,
            w: Int,
            h: Int,
            mask: BooleanArray,
            maxRayDist: Int = 28,
        ) {
            val filled = pixels.copyOf()
            val dxs = intArrayOf(-1, 1, 0, 0, -1, 1, -1, 1)
            val dys = intArrayOf(0, 0, -1, 1, -1, -1, 1, 1)

            for (y in 0 until h) {
                val rowOff = y * w
                for (x in 0 until w) {
                    val idx = rowOff + x
                    if (!mask[idx]) continue

                    var wSum = 0.0
                    var rSum = 0.0
                    var gSum = 0.0
                    var bSum = 0.0

                    for (d in 0 until 8) {
                        val dx = dxs[d]
                        val dy = dys[d]
                        val stepLen = if (dx != 0 && dy != 0) 1.4142135 else 1.0
                        for (s in 1..maxRayDist) {
                            val nx = x + dx * s
                            val ny = y + dy * s
                            if (nx !in 0 until w || ny !in 0 until h) break
                            val nIdx = ny * w + nx
                            if (!mask[nIdx]) {
                                val dist = s * stepLen
                                val weight = 1.0 / (dist * dist + 0.35)
                                val c = pixels[nIdx]
                                rSum += ((c ushr 16) and 0xFF) * weight
                                gSum += ((c ushr 8) and 0xFF) * weight
                                bSum += (c and 0xFF) * weight
                                wSum += weight
                                break
                            }
                        }
                    }

                    if (wSum > 0.0) {
                        val r = (rSum / wSum).roundToInt().coerceIn(0, 255)
                        val g = (gSum / wSum).roundToInt().coerceIn(0, 255)
                        val b = (bSum / wSum).roundToInt().coerceIn(0, 255)
                        filled[idx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    }
                }
            }

            for (y in 0 until h) {
                val rowOff = y * w
                for (x in 0 until w) {
                    val idx = rowOff + x
                    if (!mask[idx]) {
                        pixels[idx] = filled[idx]
                        continue
                    }
                    var rSum = 0; var gSum = 0; var bSum = 0; var cnt = 0
                    for (dy in -1..1) {
                        val ny = y + dy
                        if (ny !in 0 until h) continue
                        val nRow = ny * w
                        for (dx in -1..1) {
                            val nx = x + dx
                            if (nx !in 0 until w) continue
                            val c = filled[nRow + nx]
                            rSum += (c ushr 16) and 0xFF
                            gSum += (c ushr 8) and 0xFF
                            bSum += c and 0xFF
                            cnt++
                        }
                    }
                    pixels[idx] = if (cnt > 0) {
                        (0xFF shl 24) or ((rSum / cnt) shl 16) or ((gSum / cnt) shl 8) or (bSum / cnt)
                    } else {
                        filled[idx]
                    }
                }
            }
        }

        private fun blendArgb(bg: Int, fg: Int, alpha: Float): Int {
            val inv = 1f - alpha
            val r = (((bg ushr 16) and 0xFF) * inv + ((fg ushr 16) and 0xFF) * alpha).roundToInt().coerceIn(0, 255)
            val g = (((bg ushr 8) and 0xFF) * inv + ((fg ushr 8) and 0xFF) * alpha).roundToInt().coerceIn(0, 255)
            val b = ((bg and 0xFF) * inv + (fg and 0xFF) * alpha).roundToInt().coerceIn(0, 255)
            return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
    }
}
