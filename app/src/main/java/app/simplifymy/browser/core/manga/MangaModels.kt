package app.simplifymy.browser.core.manga

import kotlin.math.max
import kotlin.math.min

data class BoxRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val centerX: Float get() = (left + right) * 0.5f
    val centerY: Float get() = (top + bottom) * 0.5f
    val area: Int get() = width * height

    fun expanded(pad: Int, maxW: Int, maxH: Int): BoxRect = BoxRect(
        left = (left - pad).coerceAtLeast(0),
        top = (top - pad).coerceAtLeast(0),
        right = (right + pad).coerceAtMost(maxW),
        bottom = (bottom + pad).coerceAtMost(maxH),
    )

    fun expandedXY(padX: Int, padY: Int, maxW: Int, maxH: Int): BoxRect = BoxRect(
        left = (left - padX).coerceAtLeast(0),
        top = (top - padY).coerceAtLeast(0),
        right = (right + padX).coerceAtMost(maxW),
        bottom = (bottom + padY).coerceAtMost(maxH),
    )

    fun intersects(other: BoxRect): Boolean =
        left < other.right && right > other.left && top < other.bottom && bottom > other.top

    fun contains(x: Int, y: Int): Boolean =
        x in left until right && y in top until bottom

    fun union(other: BoxRect): BoxRect = BoxRect(
        left = min(left, other.left),
        top = min(top, other.top),
        right = max(right, other.right),
        bottom = max(bottom, other.bottom),
    )

    fun iou(other: BoxRect): Float {
        val ix1 = max(left, other.left)
        val iy1 = max(top, other.top)
        val ix2 = min(right, other.right)
        val iy2 = min(bottom, other.bottom)
        if (ix2 <= ix1 || iy2 <= iy1) return 0f
        val inter = ((ix2 - ix1) * (iy2 - iy1)).toFloat()
        val denom = (area + other.area - inter).coerceAtLeast(1f)
        return inter / denom
    }
}

data class OcrLine(
    val text: String,
    val box: BoxRect,
    val vertical: Boolean,
    val elementBoxes: List<BoxRect> = listOf(box),
    val extraEraseBoxes: List<BoxRect> = emptyList(),
)

enum class BackgroundStyle {
    BUBBLE_LIGHT,
    BUBBLE_DARK,
    ON_ARTWORK,
}

data class TextCluster(
    val id: Int,
    val text: String,
    val box: BoxRect,
    val lineBoxes: List<BoxRect>,
    val elementBoxes: List<BoxRect>,
    val vertical: Boolean,
    val backgroundStyle: BackgroundStyle,
    val bgColorArgb: Int,
    val bgStdDev: Float,
    val eraseBoxes: List<BoxRect> = lineBoxes,
)

/**
 * Downsampled binary/probability text segmentation mask produced by comic-text-detector.onnx.
 * Each byte is 0..255 probability of Japanese text/stroke at (x, y) in mask coordinates.
 */
class MangaSegMask(
    val width: Int,
    val height: Int,
    val data: ByteArray,
    val scaleX: Float,
    val scaleY: Float,
    val padX: Float,
    val padY: Float,
) {
    /** Returns true if original image pixel (imgX, imgY) is marked as text/stroke by CTD. */
    fun isTextAt(imgX: Int, imgY: Int, threshold: Int = 96): Boolean {
        val mx = (imgX * scaleX + padX).toInt()
        val my = (imgY * scaleY + padY).toInt()
        if (mx !in 0 until width || my !in 0 until height) return false
        return (data[my * width + mx].toInt() and 0xFF) >= threshold
    }
}

data class OcrPageResult(
    val lines: List<OcrLine>,
    val segMask: MangaSegMask? = null,
    val engineName: String = "ML Kit",
)

data class TranslatedCluster(
    val cluster: TextCluster,
    val translatedText: String,
)

data class ExtraDetectedBubble(
    /** Normalized [ymin, xmin, ymax, xmax] in 0..1000 */
    val boxNorm: IntArray,
    val text: String,
)

data class StoryContextUpdate(
    val summary: String,
    val glossary: Map<String, String>,
)

data class TranslationBatchResult(
    val translations: Map<Int, String>,
    val usedEngine: String,
    val extraBubbles: List<ExtraDetectedBubble> = emptyList(),
    val contextUpdate: StoryContextUpdate? = null,
    val fallbackNote: String? = null,
)

data class MangaTranslationLogEntry(
    val timestampMs: Long,
    val pageLabel: String,
    val engine: String,
    val ocrEngine: String,
    val clusterCount: Int,
    val ocrMs: Long,
    val translateMs: Long,
    val renderMs: Long,
    val totalMs: Long,
    val isPrefetch: Boolean,
    val fallbackNote: String? = null,
)

sealed interface MangaTranslatorStatus {
    data object Idle : MangaTranslatorStatus
    data class Translating(val activeCount: Int) : MangaTranslatorStatus
    data object DownloadingModel : MangaTranslatorStatus
    data class Ready(val clusterCount: Int, val elapsedMs: Long, val usedEngine: String) : MangaTranslatorStatus
    data class Error(val message: String) : MangaTranslatorStatus
}

interface PixelSampler {
    val width: Int
    val height: Int
    fun pixelAt(x: Int, y: Int): Int
}

internal fun argbLuma(argb: Int): Float {
    val r = (argb ushr 16) and 0xFF
    val g = (argb ushr 8) and 0xFF
    val b = argb and 0xFF
    return 0.299f * r + 0.587f * g + 0.114f * b
}

internal fun colorDistanceRgb(c1: Int, c2: Int): Float {
    val dr = ((c1 ushr 16) and 0xFF) - ((c2 ushr 16) and 0xFF)
    val dg = ((c1 ushr 8) and 0xFF) - ((c2 ushr 8) and 0xFF)
    val db = (c1 and 0xFF) - (c2 and 0xFF)
    return kotlin.math.sqrt((dr * dr + dg * dg + db * db).toFloat())
}

internal fun containsJapaneseScript(text: String): Boolean {
    for (ch in text) {
        val code = ch.code
        if (code in 0x3040..0x309F || // Hiragana
            code in 0x30A0..0x30FF || // Katakana
            code in 0x3400..0x4DBF || // CJK Ext A
            code in 0x4E00..0x9FFF || // CJK Unified Ideographs
            code in 0xFF66..0xFF9F    // Half-width Katakana
        ) {
            return true
        }
    }
    return false
}

internal fun isAllKanaOrPunct(text: String): Boolean {
    if (text.isEmpty()) return false
    var hasKana = false
    for (ch in text) {
        val code = ch.code
        val isKana = code in 0x3040..0x309F || code in 0x30A0..0x30FF || code in 0xFF66..0xFF9F
        val isPunct = ch in "・ー―～〜。.、…っッャュョぁぃぅぇぉ"
        if (isKana) {
            hasKana = true
        } else if (!isPunct && !ch.isWhitespace()) {
            return false
        }
    }
    return hasKana
}
