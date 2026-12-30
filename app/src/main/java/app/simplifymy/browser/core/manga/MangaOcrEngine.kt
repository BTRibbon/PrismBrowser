package app.simplifymy.browser.core.manga

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

class MangaOcrEngine {

    private val recognizer by lazy {
        TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
    }

    /**
     * 2-pass dual-polarity OCR:
     *  - Pass 1: normal polarity (catches dark text on white bubbles / light artwork)
     *  - Pass 2: luminance-inverted + contrast-boosted (catches white-on-black narration panels & dark SFX)
     */
    suspend fun recognize(bitmap: Bitmap): List<OcrLine> {
        val origW = bitmap.width
        val origH = bitmap.height
        if (origW < 64 || origH < 64) return emptyList()

        val maxDim = max(origW, origH)
        val scale = if (maxDim > MAX_OCR_DIM) {
            MAX_OCR_DIM.toFloat() / maxDim.toFloat()
        } else if (maxDim < 1200) {
            (1400f / maxDim.toFloat()).coerceAtMost(1.5f)
        } else {
            1f
        }
        val ocrBitmap = if (abs(scale - 1f) > 0.02f) {
            val scaledW = (origW * scale).roundToInt().coerceAtLeast(1)
            val scaledH = (origH * scale).roundToInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(bitmap, scaledW, scaledH, true)
        } else {
            bitmap
        }

        val invScale = 1f / scale
        val pass1Lines = try {
            runPass(ocrBitmap, invScale, origW, origH)
        } catch (e: Throwable) {
            if (ocrBitmap !== bitmap) ocrBitmap.recycle()
            throw e
        }

        val invertedBitmap = runCatching { buildInvertedContrastBitmap(ocrBitmap) }.getOrNull()
        val pass2Lines = if (invertedBitmap != null) {
            try {
                runPass(invertedBitmap, invScale, origW, origH)
            } catch (_: Throwable) {
                emptyList()
            } finally {
                invertedBitmap.recycle()
            }
        } else {
            emptyList()
        }

        if (ocrBitmap !== bitmap) ocrBitmap.recycle()
        return mergeDualPassLines(pass1Lines, pass2Lines)
    }

    private suspend fun runPass(bmp: Bitmap, invScale: Float, origW: Int, origH: Int): List<OcrLine> {
        val result = recognizer.process(InputImage.fromBitmap(bmp, 0)).awaitResult()
        val lines = mutableListOf<OcrLine>()
        for (block in result.textBlocks) {
            val blockHasJp = containsJapaneseScript(block.text)
            for (line in block.lines) {
                val raw = line.text.trim()
                if (raw.isEmpty()) continue
                if (!containsJapaneseScript(raw) && !(blockHasJp && isMangaPunctuation(raw))) continue
                val rect = line.boundingBox ?: continue
                val mapped = rect.scaledClamped(invScale, origW, origH)
                if (mapped.width < MIN_LINE_PX || mapped.height < MIN_LINE_PX) continue

                val elementBoxes = line.elements.mapNotNull { el ->
                    val eb = el.boundingBox ?: return@mapNotNull null
                    val mb = eb.scaledClamped(invScale, origW, origH)
                    mb.takeIf { it.width >= 4 && it.height >= 4 }
                }.ifEmpty { listOf(mapped) }

                val isVertical = mapped.height > mapped.width * 1.18f && raw.length >= 2
                lines += OcrLine(
                    text = raw,
                    box = mapped,
                    vertical = isVertical,
                    elementBoxes = elementBoxes,
                )
            }
        }
        return lines
    }

    private fun buildInvertedContrastBitmap(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            val luma = ((299 * r + 587 * g + 114 * b) / 1000)
            // Invert and mildly stretch contrast around midtones so white-on-black becomes crisp black-on-white
            val inv = 255 - luma
            val boosted = (((inv - 128) * 1.25f) + 128f).roundToInt().coerceIn(0, 255)
            pixels[i] = (0xFF shl 24) or (boosted shl 16) or (boosted shl 8) or boosted
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun isMangaPunctuation(text: String): Boolean =
        text.all { it in "!?！？…・ー―～〜。.、，「」『』()（）" }

    private fun Rect.scaledClamped(invScale: Float, maxW: Int, maxH: Int): BoxRect = BoxRect(
        left = (left * invScale).roundToInt().coerceIn(0, maxW),
        top = (top * invScale).roundToInt().coerceIn(0, maxH),
        right = (right * invScale).roundToInt().coerceIn(0, maxW),
        bottom = (bottom * invScale).roundToInt().coerceIn(0, maxH),
    )

    companion object {
        private const val MAX_OCR_DIM = 2048
        private const val MIN_LINE_PX = 10

        internal fun mergeDualPassLines(pass1: List<OcrLine>, pass2: List<OcrLine>): List<OcrLine> {
            if (pass2.isEmpty()) return pass1
            val merged = pass1.toMutableList()
            for (cand in pass2) {
                val cx = cand.box.centerX.toInt()
                val cy = cand.box.centerY.toInt()
                val overlaps = pass1.any { existing ->
                    existing.box.iou(cand.box) > 0.35f ||
                        existing.box.contains(cx, cy) ||
                        cand.box.contains(existing.box.centerX.toInt(), existing.box.centerY.toInt())
                }
                if (!overlaps) {
                    merged += cand
                }
            }
            return merged
        }
    }
}

internal suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { value ->
        if (cont.isActive) cont.resume(value)
    }
    addOnFailureListener { err ->
        if (cont.isActive) cont.resumeWithException(err)
    }
    addOnCanceledListener {
        if (cont.isActive) cont.cancel()
    }
}
