package app.simplifymy.browser.core.previews

import android.graphics.Bitmap
import android.graphics.Color
import app.simplifymy.browser.core.database.PreviewMode
import app.simplifymy.browser.core.database.SavedTabEntity
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.math.sqrt

enum class BadPreviewReason {
    RATE_LIMITED,
    ERROR_PAGE,
    BLANK_OR_BROKEN,
}

data class BadPreviewMatch(
    val tab: SavedTabEntity,
    val reason: BadPreviewReason,
)

data class BadPreviewScanProgress(
    val scanning: Boolean = false,
    val scanned: Int = 0,
    val total: Int = 0,
)

/**
 * Detects rate-limit cards (e.g. nhentai Cerberus "You're being rate limited", Cloudflare 1015),
 * error pages, and blank/broken captures — both live inside `OffscreenPreviewRenderer` BEFORE
 * saving and retroactively across already-saved `AUTO_VIEWPORT` / `OG_IMAGE` previews.
 *
 * Uses the already-bundled ML Kit Japanese recognizer (which reads Latin English text natively
 * with 0 extra APK size), combined with fast 64-bit dHash clustering & palette heuristics so
 * scanning 2,000+ previews finishes in a few seconds on-device.
 */
object BadPreviewDetector {

    private val RATE_LIMIT_KEYWORDS = listOf(
        "being rate limited",
        "rate limited",
        "rate limit",
        "too many requests",
        "please wait a moment",
        "error 1015",
        "just a moment",
        "checking your browser",
        "attention required",
    )

    private val ERROR_PAGE_KEYWORDS = listOf(
        "return to homepage",
        "403 forbidden",
        "access denied",
        "502 bad gateway",
        "503 service unavailable",
        "504 gateway timeout",
        "error 404",
        "page not found",
    )

    private val recognizer by lazy {
        TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
    }

    fun matchesRateLimitText(text: String): Boolean {
        if (text.isBlank()) return false
        val low = text.lowercase()
        return RATE_LIMIT_KEYWORDS.any { low.contains(it) }
    }

    fun matchesErrorPageText(text: String): Boolean {
        if (text.isBlank()) return false
        val low = text.lowercase()
        return ERROR_PAGE_KEYWORDS.any { low.contains(it) }
    }

    fun hammingDistance(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)

    /**
     * Groups items sharing similar 64-bit dHashes (`hammingDistance <= maxHamming`).
     * Pure Kotlin & unit-testable without Android Bitmap dependencies.
     */
    fun clusterSimilarHashes(items: List<Pair<String, Long>>, maxHamming: Int = 6): List<List<String>> {
        if (items.isEmpty()) return emptyList()
        val visited = BooleanArray(items.size)
        val clusters = ArrayList<List<String>>()
        for (i in items.indices) {
            if (visited[i]) continue
            visited[i] = true
            val seedHash = items[i].second
            val group = ArrayList<String>()
            group += items[i].first
            for (j in i + 1 until items.size) {
                if (visited[j]) continue
                if (hammingDistance(seedHash, items[j].second) <= maxHamming) {
                    visited[j] = true
                    group += items[j].first
                }
            }
            clusters += group
        }
        return clusters
    }

    /** Computes a 64-bit horizontal gradient difference hash (9×8 luminance grid). */
    fun computeDHash(bitmap: Bitmap): Long {
        val scaled = Bitmap.createScaledBitmap(bitmap, 9, 8, true)
        try {
            var hash = 0L
            var bit = 0
            for (y in 0 until 8) {
                for (x in 0 until 8) {
                    val left = luminance(scaled.getPixel(x, y))
                    val right = luminance(scaled.getPixel(x + 1, y))
                    if (left > right) hash = hash or (1L shl bit)
                    bit++
                }
            }
            return hash
        } finally {
            if (scaled !== bitmap && !scaled.isRecycled) scaled.recycle()
        }
    }

    /** Detects nearly solid black/white/flat broken captures (e.g., blank "Page 7" error tile). */
    fun isBlankOrUniform(bitmap: Bitmap): Boolean {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 8 || h < 8) return true
        val samples = FloatArray(24 * 24)
        var idx = 0
        var sum = 0.0
        for (gy in 0 until 24) {
            val y = ((gy + 0.5f) * h / 24f).toInt().coerceIn(0, h - 1)
            for (gx in 0 until 24) {
                val x = ((gx + 0.5f) * w / 24f).toInt().coerceIn(0, w - 1)
                val l = luminance(bitmap.getPixel(x, y))
                samples[idx++] = l
                sum += l
            }
        }
        val mean = sum / samples.size
        var variance = 0.0
        for (v in samples) {
            val d = v - mean
            variance += d * d
        }
        val stdDev = sqrt(variance / samples.size)
        if (stdDev >= 11.5) return false
        val sorted = samples.sortedArray()
        val median = sorted[sorted.size / 2]
        val closeCount = samples.count { kotlin.math.abs(it - median) <= 14f }
        return closeCount.toFloat() / samples.size >= 0.92f
    }

    /**
     * Instant 0ms signature for nhentai.net's dark Cerberus rate-limit screen with crimson-pink buttons
     * (`#0D0D0D` background + `#ED2553` `Reload` / `Return to homepage` pill buttons in lower third).
     */
    fun matchesNhentaiRateLimitPalette(bitmap: Bitmap): Boolean {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 40 || h < 40) return false
        var darkCount = 0
        var total = 0
        var crimsonCount = 0
        var lowerTotal = 0
        for (gy in 0 until 28) {
            val ny = (gy + 0.5f) / 28f
            val y = (ny * h).toInt().coerceIn(0, h - 1)
            val inButtonBand = ny in 0.64f..0.95f
            for (gx in 0 until 20) {
                val x = (((gx + 0.5f) / 20f) * w).toInt().coerceIn(0, w - 1)
                val px = bitmap.getPixel(x, y)
                val r = Color.red(px)
                val g = Color.green(px)
                val b = Color.blue(px)
                total++
                if (r in 6..36 && g in 6..36 && b in 6..40) darkCount++
                if (inButtonBand) {
                    lowerTotal++
                    if (r > 190 && g < 90 && b in 50..145) crimsonCount++
                }
            }
        }
        val darkRatio = darkCount.toFloat() / total.coerceAtLeast(1)
        val crimsonRatio = crimsonCount.toFloat() / lowerTotal.coerceAtLeast(1)
        return darkRatio >= 0.48f && crimsonRatio >= 0.04f
    }

    private fun luminance(px: Int): Float =
        0.299f * Color.red(px) + 0.587f * Color.green(px) + 0.114f * Color.blue(px)

    suspend fun recognizeText(bitmap: Bitmap): String = suspendCancellableCoroutine { cont ->
        runCatching {
            val image = InputImage.fromBitmap(bitmap, 0)
            recognizer.process(image)
                .addOnSuccessListener { result ->
                    if (cont.isActive) cont.resume(result.text.orEmpty())
                }
                .addOnFailureListener {
                    if (cont.isActive) cont.resume("")
                }
        }.onFailure {
            if (cont.isActive) cont.resume("")
        }
    }

    /**
     * Live guard invoked by `OffscreenPreviewRenderer` right BEFORE saving a captured bitmap.
     * Returns null when the preview looks healthy.
     */
    suspend fun isBadCapturedPreview(bitmap: Bitmap, pageTitle: String): BadPreviewReason? {
        if (matchesRateLimitText(pageTitle)) return BadPreviewReason.RATE_LIMITED
        if (matchesErrorPageText(pageTitle)) return BadPreviewReason.ERROR_PAGE
        if (isBlankOrUniform(bitmap)) return BadPreviewReason.BLANK_OR_BROKEN
        if (matchesNhentaiRateLimitPalette(bitmap)) {
            val text = recognizeText(bitmap)
            if (matchesRateLimitText(text)) return BadPreviewReason.RATE_LIMITED
            if (matchesErrorPageText(text)) return BadPreviewReason.ERROR_PAGE
        }
        return null
    }

    /**
     * Retroactively scans already-saved `AUTO_VIEWPORT` / `OG_IMAGE` previews (NEVER touches
     * user-pinned `PINNED_VIEWPORT`, `CUSTOM_CROP`, or `CUSTOM_IMAGE`!).
     */
    suspend fun scanExistingPreviews(
        tabs: List<SavedTabEntity>,
        previewStore: PermanentPreviewStore,
        onProgress: (scanned: Int, total: Int) -> Unit,
    ): List<BadPreviewMatch> = withContext(Dispatchers.Default) {
        val candidates = tabs.filter {
            it.parsedPreviewMode == PreviewMode.AUTO_VIEWPORT || it.parsedPreviewMode == PreviewMode.OG_IMAGE
        }
        if (candidates.isEmpty()) return@withContext emptyList()
        val total = candidates.size
        val tabById = candidates.associateBy { it.id }
        val flagged = LinkedHashMap<String, BadPreviewReason>()
        val hashesByDomain = HashMap<String, MutableList<Pair<String, Long>>>()
        val paletteSuspects = ArrayList<SavedTabEntity>()

        candidates.forEachIndexed { idx, tab ->
            if (idx % 6 == 0 || idx == total - 1) onProgress(idx + 1, total)
            if (matchesRateLimitText(tab.title)) {
                flagged[tab.id] = BadPreviewReason.RATE_LIMITED
                return@forEachIndexed
            }
            if (!previewStore.hasSavedPreview(tab.previewKey)) return@forEachIndexed
            val bmp = previewStore.loadSavedPreview(tab.previewKey, targetWidthPx = 180) ?: return@forEachIndexed
            if (bmp.isRecycled) return@forEachIndexed
            if (isBlankOrUniform(bmp)) {
                flagged[tab.id] = BadPreviewReason.BLANK_OR_BROKEN
                return@forEachIndexed
            }
            val domain = PreviewRateLimitConfig.extractNormalizedHost(tab.url) ?: tab.domain.lowercase()
            val dHash = computeDHash(bmp)
            hashesByDomain.getOrPut(domain) { ArrayList() }.add(tab.id to dHash)
            if (matchesNhentaiRateLimitPalette(bmp)) {
                paletteSuspects += tab
            }
        }

        // Check duplicate visual clusters per domain (catches repeated rate-limit / Cloudflare pages in 1 OCR call/cluster)
        for ((_, domainItems) in hashesByDomain) {
            val clusters = clusterSimilarHashes(domainItems, maxHamming = 6)
            for (cluster in clusters) {
                if (cluster.size < 2) continue
                val repId = cluster.firstOrNull { it !in flagged } ?: continue
                val repTab = tabById[repId] ?: continue
                val bmp = previewStore.loadSavedPreview(repTab.previewKey, targetWidthPx = 480) ?: continue
                if (bmp.isRecycled) continue
                val ocrText = recognizeText(bmp)
                val reason = when {
                    matchesRateLimitText(ocrText) -> BadPreviewReason.RATE_LIMITED
                    matchesErrorPageText(ocrText) -> BadPreviewReason.ERROR_PAGE
                    matchesNhentaiRateLimitPalette(bmp) && cluster.size >= 3 -> BadPreviewReason.RATE_LIMITED
                    else -> null
                }
                if (reason != null) {
                    cluster.forEach { memberId -> flagged[memberId] = reason }
                }
            }
        }

        // Also inspect any singleton nhentai-palette suspects
        for (suspect in paletteSuspects) {
            if (suspect.id in flagged) continue
            val bmp = previewStore.loadSavedPreview(suspect.previewKey, targetWidthPx = 480) ?: continue
            if (bmp.isRecycled) continue
            val ocrText = recognizeText(bmp)
            when {
                matchesRateLimitText(ocrText) -> flagged[suspect.id] = BadPreviewReason.RATE_LIMITED
                matchesErrorPageText(ocrText) -> flagged[suspect.id] = BadPreviewReason.ERROR_PAGE
            }
        }

        onProgress(total, total)
        flagged.entries.mapNotNull { (id, reason) -> tabById[id]?.let { BadPreviewMatch(it, reason) } }
    }
}
