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

    fun render(source: Bitmap, items: List<TranslatedCluster>): Bitmap {
        val out = source.copy(Bitmap.Config.ARGB_8888, true)
        val w = out.width
        val h = out.height
        if (items.isEmpty()) return out

        val pixels = IntArray(w * h)
        out.getPixels(pixels, 0, w, 0, 0, w, h)

        // Phase 1: Clean original Japanese text from image
        for (item in items) {
            val c = item.cluster
            when (c.backgroundStyle) {
                BackgroundStyle.BUBBLE_LIGHT, BackgroundStyle.BUBBLE_DARK -> {
                    cleanUniformBubbleCluster(pixels, w, h, c)
                }
                BackgroundStyle.ON_ARTWORK -> {
                    cleanOnArtworkCluster(pixels, w, h, c)
                }
            }
        }
        out.setPixels(pixels, 0, w, 0, 0, w, h)

        // Phase 2: Render scanlation-grade Vietnamese / English lettering
        val canvas = Canvas(out)
        for (item in items) {
            val text = item.translatedText.trim()
            if (text.isEmpty()) continue
            when (item.cluster.backgroundStyle) {
                BackgroundStyle.BUBBLE_LIGHT, BackgroundStyle.BUBBLE_DARK -> {
                    drawBubbleText(canvas, pixels, w, h, item.cluster, text)
                }
                BackgroundStyle.ON_ARTWORK -> {
                    drawArtworkText(canvas, pixels, w, h, item.cluster, text)
                }
            }
        }
        return out
    }

    private fun cleanUniformBubbleCluster(
        pixels: IntArray,
        w: Int,
        h: Int,
        cluster: TextCluster,
    ) {
        val fill = cluster.bgColorArgb
        val isLight = cluster.backgroundStyle == BackgroundStyle.BUBBLE_LIGHT
        val boxes = cluster.lineBoxes.ifEmpty { listOf(cluster.box) }

        for (rawBox in boxes) {
            // Generous 10px margin inside uniform bubble clears orphan dots/tails like '!' bottom dot
            val b = rawBox.expanded(10, w, h)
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

                    // Preserve exterior curved dark bubble outlines touching outer 2px edge
                    if (isLight && edgeDist <= 3 && luma < 75f && touchesDarkOutside(pixels, w, h, x, y, b)) {
                        continue
                    }
                    if (!isLight && edgeDist <= 3 && luma > 185f && touchesLightOutside(pixels, w, h, x, y, b)) {
                        continue
                    }

                    // 2px feathered alpha edge blend so transitions inside bubble are invisible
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

    private fun touchesDarkOutside(
        pixels: IntArray,
        w: Int,
        h: Int,
        x: Int,
        y: Int,
        box: BoxRect,
    ): Boolean {
        for (dy in -2..2) {
            for (dx in -2..2) {
                val nx = x + dx
                val ny = y + dy
                if (nx !in 0 until w || ny !in 0 until h) continue
                if (!box.contains(nx, ny) && argbLuma(pixels[ny * w + nx]) < 75f) return true
            }
        }
        return false
    }

    private fun touchesLightOutside(
        pixels: IntArray,
        w: Int,
        h: Int,
        x: Int,
        y: Int,
        box: BoxRect,
    ): Boolean {
        for (dy in -2..2) {
            for (dx in -2..2) {
                val nx = x + dx
                val ny = y + dy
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
    ) {
        val margin = 18
        val region = cluster.box.expanded(margin, w, h)
        val rw = region.width
        val rh = region.height
        if (rw <= 2 || rh <= 2) return

        val sub = IntArray(rw * rh)
        for (y in 0 until rh) {
            System.arraycopy(pixels, (region.top + y) * w + region.left, sub, y * rw, rw)
        }

        val mask = BooleanArray(rw * rh)
        val targetBoxes = cluster.elementBoxes.ifEmpty { cluster.lineBoxes }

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
                    val dist = colorDistanceRgb(c, stats.medianArgb)
                    val dl = abs(argbLuma(c) - stats.medianLuma)
                    if (dist >= thresholdDist || dl >= thresholdLuma) {
                        mask[rowOff + x] = true
                    }
                }
            }
        }

        // Guard against masking an entire box if local contrast was super noisy
        val maskedCount = mask.count { it }
        if (maskedCount == 0) return
        val maxReasonable = (cluster.box.area * 0.78f).toInt().coerceAtLeast(1)
        if (maskedCount > maxReasonable) {
            // Re-mask strictly with higher contrast threshold so we never blotch character artwork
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

        val dilated = dilateMask(mask, rw, rh, radius = 2)
        inpaintMaskedPixels(sub, rw, rh, dilated, maxRayDist = 28)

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
        if (lumas.isEmpty()) {
            return LocalBgStats(0xFF808080.toInt(), 128f, 32f)
        }

        rs.sort()
        gs.sort()
        bs.sort()
        val sortedL = lumas.sorted()
        val mid = lumas.size / 2
        val medArgb = (0xFF shl 24) or (rs[mid] shl 16) or (gs[mid] shl 8) or bs[mid]
        val medLuma = sortedL[mid]
        val mean = lumas.average().toFloat()
        var sq = 0.0
        for (l in lumas) {
            val d = l - mean
            sq += d * d
        }
        val stdDev = sqrt(sq / lumas.size).toFloat()
        return LocalBgStats(medArgb, medLuma, stdDev)
    }

    private fun drawBubbleText(
        canvas: Canvas,
        pixels: IntArray,
        w: Int,
        h: Int,
        cluster: TextCluster,
        text: String,
    ) {
        val rect = computeBubbleTextRect(pixels, w, h, cluster)
        val textColor = if (cluster.backgroundStyle == BackgroundStyle.BUBBLE_DARK) {
            Color.rgb(250, 250, 252)
        } else {
            Color.rgb(20, 20, 24)
        }

        val minSize = max(14f, min(w, h) * 0.018f)
        val maxSize = min(64f, rect.height() * 0.44f).coerceAtLeast(minSize)
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = comicTypeface
            color = textColor
            style = Paint.Style.FILL
        }

        val fitted = fitTextLayout(text, rect.width().roundToInt().coerceAtLeast(24), rect.height().roundToInt().coerceAtLeast(24), paint, minSize, maxSize)
        val tx = rect.left + (rect.width() - fitted.width) * 0.5f
        val ty = rect.top + (rect.height() - fitted.height) * 0.5f
        canvas.save()
        canvas.translate(tx, ty)
        fitted.draw(canvas)
        canvas.restore()
    }

    private fun drawArtworkText(
        canvas: Canvas,
        pixels: IntArray,
        w: Int,
        h: Int,
        cluster: TextCluster,
        text: String,
    ) {
        val box = cluster.box
        val targetW = if (cluster.vertical && box.height > box.width * 1.4f) {
            max(box.width, min((box.height * 0.90f).roundToInt(), (w * 0.46f).roundToInt()))
        } else {
            max(box.width, (w * 0.22f).roundToInt()).coerceAtMost((w * 0.85f).roundToInt())
        }
        val targetH = max(box.height, (min(w, h) * 0.07f).roundToInt())
        val cx = box.centerX
        val cy = box.centerY
        val left = (cx - targetW * 0.5f).coerceIn(8f, (w - 8f - targetW).coerceAtLeast(8f))
        val top = (cy - targetH * 0.5f).coerceIn(8f, (h - 8f - targetH).coerceAtLeast(8f))
        val rect = RectF(left, top, (left + targetW).coerceAtMost(w - 8f), (top + targetH).coerceAtMost(h - 8f))

        // Sample freshly inpainted background inside text rect to pick optimal contrast halo & fill
        val (meanLuma, stdDev) = measureRegionLumaStats(
            pixels,
            w,
            h,
            rect.left.roundToInt(),
            rect.top.roundToInt(),
            rect.right.roundToInt(),
            rect.bottom.roundToInt(),
        )
        val lightArt = meanLuma >= 128f
        val fillColor = if (lightArt) Color.rgb(18, 18, 22) else Color.WHITE
        val strokeColor = if (lightArt) Color.WHITE else Color.rgb(14, 14, 18)

        val minSize = max(16f, min(w, h) * 0.022f)
        val maxSize = min(64f, max(box.width, box.height) * 0.34f).coerceAtLeast(minSize + 4f)
        val fillPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = comicTypeface
            color = fillColor
            style = Paint.Style.FILL
        }

        val layoutW = rect.width().roundToInt().coerceAtLeast(36)
        val layoutH = rect.height().roundToInt().coerceAtLeast(36)
        val fitted = fitTextLayout(text, layoutW, layoutH, fillPaint, minSize, maxSize)
        val fontSize = fillPaint.textSize

        val tx = rect.left + (rect.width() - fitted.width) * 0.5f
        val ty = rect.top + (rect.height() - fitted.height) * 0.5f

        // Optional ultra-subtle translucent rounded pill ONLY if artwork behind text is extremely noisy
        if (stdDev > 52f) {
            val padX = (fontSize * 0.36f).coerceIn(6f, 14f)
            val padY = (fontSize * 0.24f).coerceIn(4f, 10f)
            val pillRect = RectF(
                tx - padX,
                ty - padY,
                tx + fitted.width + padX,
                ty + fitted.height + padY,
            )
            val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (lightArt) Color.argb(60, 255, 255, 255) else Color.argb(68, 0, 0, 0)
                style = Paint.Style.FILL
            }
            val r = min(pillRect.width(), pillRect.height()) * 0.35f
            canvas.drawRoundRect(pillRect, r, r, haloPaint)
        }

        // Pass 1: Thick crisp scanlation outline stroke
        val strokePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = comicTypeface
            textSize = fontSize
            color = strokeColor
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            strokeWidth = (fontSize * 0.24f).coerceIn(4.0f, 10.5f)
        }
        val strokeLayout = buildLayout(text, layoutW, strokePaint)

        canvas.save()
        canvas.translate(tx, ty)
        strokeLayout.draw(canvas)
        // Pass 2: Sharp solid fill right over stroke
        fitted.draw(canvas)
        canvas.restore()
    }

    private fun computeBubbleTextRect(
        pixels: IntArray,
        w: Int,
        h: Int,
        cluster: TextCluster,
    ): RectF {
        val box = cluster.box
        val pad = 4
        var left = (box.left - pad).coerceAtLeast(0)
        var right = (box.right + pad).coerceAtMost(w)
        val top = (box.top - pad).coerceAtLeast(0)
        val bottom = (box.bottom + pad).coerceAtMost(h)

        // Expand speech bubbles horizontally into the uniform bubble interior so Vietnamese fits comfortably
        if (box.height > box.width * 1.15f) {
            val targetMaxW = min((box.height * 1.05f).roundToInt(), (w * 0.46f).roundToInt())
            val maxExpandEach = ((targetMaxW - (right - left)) / 2).coerceAtLeast(0)
            val cy = (top + bottom) / 2
            val probeYs = intArrayOf(
                (top + (bottom - top) * 0.30f).toInt().coerceIn(0, h - 1),
                cy.coerceIn(0, h - 1),
                (top + (bottom - top) * 0.70f).toInt().coerceIn(0, h - 1),
            )
            val bg = cluster.bgColorArgb
            val maxColorDist = 38f

            var expandL = 0
            while (expandL < maxExpandEach && left - expandL - 6 >= 0) {
                val px = left - expandL - 6
                if (probeYs.any { py -> colorDistanceRgb(pixels[py * w + px], bg) > maxColorDist }) break
                expandL += 2
            }
            var expandR = 0
            while (expandR < maxExpandEach && right + expandR + 6 < w) {
                val px = right + expandR + 6
                if (probeYs.any { py -> colorDistanceRgb(pixels[py * w + px], bg) > maxColorDist }) break
                expandR += 2
            }
            left -= expandL
            right += expandR
        }

        return RectF(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())
    }

    private fun fitTextLayout(
        text: String,
        maxW: Int,
        maxH: Int,
        paint: TextPaint,
        minSize: Float,
        maxSize: Float,
    ): StaticLayout {
        var lo = minSize
        var hi = maxSize
        var best: StaticLayout? = null
        var bestSize = minSize

        repeat(8) {
            val mid = (lo + hi) * 0.5f
            paint.textSize = mid
            val layout = buildLayout(text, maxW, paint)
            if (layout.height <= maxH) {
                best = layout
                bestSize = mid
                lo = mid
            } else {
                hi = mid
            }
        }
        paint.textSize = bestSize
        return best ?: buildLayout(text, maxW, paint)
    }

    private fun buildLayout(text: String, width: Int, paint: TextPaint): StaticLayout {
        val builder = StaticLayout.Builder.obtain(text, 0, text.length, paint, width.coerceAtLeast(16))
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setLineSpacing(0f, 0.96f)
            .setIncludePad(false)
            .setBreakStrategy(Layout.BREAK_STRATEGY_BALANCED)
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

        /**
         * Fast 8-direction boundary-ray inverse-distance-squared weighted inpainting
         * followed by a single 3x3 smoothing pass strictly inside [mask].
         */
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

            // 1-pass 3x3 smoothing strictly inside masked pixels for seamless gradients
            for (y in 0 until h) {
                val rowOff = y * w
                for (x in 0 until w) {
                    val idx = rowOff + x
                    if (!mask[idx]) {
                        pixels[idx] = filled[idx]
                        continue
                    }
                    var rSum = 0
                    var gSum = 0
                    var bSum = 0
                    var cnt = 0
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
