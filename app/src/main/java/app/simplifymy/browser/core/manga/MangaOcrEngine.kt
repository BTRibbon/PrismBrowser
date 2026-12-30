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
import kotlin.math.max
import kotlin.math.roundToInt

class MangaOcrEngine {

    private val recognizer by lazy {
        TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
    }

    suspend fun recognize(bitmap: Bitmap): List<OcrLine> {
        val origW = bitmap.width
        val origH = bitmap.height
        if (origW < 64 || origH < 64) return emptyList()

        // Slight upscale for smaller manga images (<1400px) improves stylized/stroked SFX recall
        val maxDim = max(origW, origH)
        val scale = if (maxDim > MAX_OCR_DIM) {
            MAX_OCR_DIM.toFloat() / maxDim.toFloat()
        } else if (maxDim < 1200) {
            (1400f / maxDim.toFloat()).coerceAtMost(1.6f)
        } else {
            1f
        }
        val ocrBitmap = if (kotlin.math.abs(scale - 1f) > 0.02f) {
            val scaledW = (origW * scale).roundToInt().coerceAtLeast(1)
            val scaledH = (origH * scale).roundToInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(bitmap, scaledW, scaledH, true)
        } else {
            bitmap
        }

        val invScale = 1f / scale
        val result = try {
            val input = InputImage.fromBitmap(ocrBitmap, 0)
            recognizer.process(input).awaitResult()
        } finally {
            if (ocrBitmap !== bitmap) ocrBitmap.recycle()
        }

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

    private fun isMangaPunctuation(text: String): Boolean =
        text.all { it in "!?！？…・ー―～〜。.、，「」『』()（）" }

    private fun Rect.scaledClamped(invScale: Float, maxW: Int, maxH: Int): BoxRect = BoxRect(
        left = (left * invScale).roundToInt().coerceIn(0, maxW),
        top = (top * invScale).roundToInt().coerceIn(0, maxH),
        right = (right * invScale).roundToInt().coerceIn(0, maxW),
        bottom = (bottom * invScale).roundToInt().coerceIn(0, maxH),
    )

    private companion object {
        const val MAX_OCR_DIM = 2048
        const val MIN_LINE_PX = 10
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
