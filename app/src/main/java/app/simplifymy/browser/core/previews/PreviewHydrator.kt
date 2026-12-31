package app.simplifymy.browser.core.previews

import android.graphics.BitmapFactory
import android.os.SystemClock
import app.simplifymy.browser.core.database.PreviewMode
import app.simplifymy.browser.core.database.SavedTabEntity
import app.simplifymy.browser.core.database.TabGroupDao
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import mozilla.components.concept.fetch.Client
import mozilla.components.concept.fetch.Headers
import mozilla.components.concept.fetch.MutableHeaders
import mozilla.components.concept.fetch.Request
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToLong

data class HydrationProgress(
    val active: Boolean = false,
    val stage: String = "",
    val completed: Int = 0,
    val total: Int = 0,
    val currentTitle: String = "",
    val paused: Boolean = false,
    val estimatedRemainingMs: Long? = null,
    val cooldownNote: String = "",
)

/**
 * 2-stage non-blocking, background-safe preview hydrator with ETA estimation:
 * - Stage 1 (Metadata / OG image): concurrent IO fetch inside [scope] so it keeps running even
 *   while the app is in the background. Never overwrites existing AUTO_VIEWPORT, PINNED_VIEWPORT,
 *   CUSTOM_CROP, or CUSTOM_IMAGE previews.
 * - Stage 2 (Offscreen Gecko Render): publishes a live queue of URLs that an optional offscreen
 *   GeckoView renders one-at-a-time (pause/cancel/resume supported) and unmounts once done.
 */
class PreviewHydrator(
    private val scope: CoroutineScope,
    private val client: Client,
    private val dao: TabGroupDao,
    private val previewStore: PermanentPreviewStore,
    private val onHydrationStarted: (() -> Unit)? = null,
    private val rateLimitProvider: () -> PreviewRateLimitConfig = { PreviewRateLimitConfig() },
) {
    private val _progress = MutableStateFlow(HydrationProgress())
    val progress: StateFlow<HydrationProgress> = _progress.asStateFlow()

    private val _renderQueue = MutableStateFlow<List<SavedTabEntity>>(emptyList())
    val renderQueue: StateFlow<List<SavedTabEntity>> = _renderQueue.asStateFlow()

    private val _paused = MutableStateFlow(false)
    private var metadataJob: Job? = null
    private val renderedIds = ConcurrentHashMap.newKeySet<String>()
    private val lastRequestByDomain = ConcurrentHashMap<String, Long>()
    private val domainBackoffUntilMs = ConcurrentHashMap<String, Long>()
    private val domainStrikeCount = ConcurrentHashMap<String, Int>()
    @Volatile private var lastGlobalRequestMs = 0L

    private var stageStartedMs = 0L
    private var lastStepMs = 0L
    private var ewmaMsPerItem = 0.0

    private fun resetTiming(initialMsPerItem: Double) {
        val now = SystemClock.elapsedRealtime()
        stageStartedMs = now
        lastStepMs = now
        ewmaMsPerItem = initialMsPerItem
    }

    private fun computeEtaMs(completed: Int, total: Int): Long? {
        val remaining = (total - completed).coerceAtLeast(0)
        if (total <= 0) return null
        if (remaining == 0) return 0L
        val now = SystemClock.elapsedRealtime()
        val rateDelayFloor = rateLimitProvider().defaultDelayMs.toDouble()
        val avgMs = if (completed > 0) {
            val cumulativeAvg = (now - stageStartedMs).coerceAtLeast(100L).toDouble() / completed.toDouble()
            val stepDelta = (now - lastStepMs).coerceIn(50L, 35_000L).toDouble()
            lastStepMs = now
            ewmaMsPerItem = ewmaMsPerItem * 0.65 + stepDelta * 0.35
            (cumulativeAvg * 0.55 + ewmaMsPerItem * 0.45).coerceAtLeast(maxOf(150.0, rateDelayFloor * 0.5))
        } else {
            (ewmaMsPerItem + rateDelayFloor).coerceAtLeast(300.0)
        }
        return (remaining * avgMs).roundToLong().coerceAtLeast(0L)
    }

    fun hydrateMetadataAsync(tabs: List<SavedTabEntity>? = null) {
        metadataJob?.cancel()
        metadataJob = scope.launch(Dispatchers.IO) {
            val targets = (tabs ?: dao.getTabsNeedingPreview())
                .filter { PreviewOverwritePolicy.canMetadataOverwrite(it.parsedPreviewMode) }
            if (targets.isEmpty()) return@launch

            resetTiming(initialMsPerItem = 1_500.0)
            _progress.value = HydrationProgress(
                active = true,
                stage = "Fetching previews",
                completed = 0,
                total = targets.size,
                currentTitle = targets.first().title.ifBlank { targets.first().domain },
                estimatedRemainingMs = computeEtaMs(0, targets.size),
            )
            onHydrationStarted?.invoke()
            runMetadataBatch(targets)
            if (_renderQueue.value.isEmpty()) {
                _progress.value = HydrationProgress()
            }
        }
    }

    private suspend fun runMetadataBatch(targets: List<SavedTabEntity>): List<SavedTabEntity> {
        val semaphore = Semaphore(3)
        val done = AtomicInteger(0)
        val stillMissing = ConcurrentHashMap.newKeySet<String>()
        try {
            coroutineScope {
                targets.map { tab ->
                    async {
                        semaphore.withPermit {
                            waitWhilePaused()
                            awaitRateLimit(tab.url, tab.title.ifBlank { tab.domain })
                            val meta = fetchMetadata(tab.url)
                            var savedImage = false
                            if (meta.title != null && (tab.title.isBlank() || tab.title == tab.domain)) {
                                dao.updateTabTitle(tab.id, meta.title)
                            }
                            if (meta.imageUrl != null) {
                                val fresh = dao.findSavedTabById(tab.id)
                                if (fresh != null && PreviewOverwritePolicy.canMetadataOverwrite(fresh.parsedPreviewMode)) {
                                    val bitmap = downloadBitmap(meta.imageUrl)
                                    if (bitmap != null) {
                                        try {
                                            if (previewStore.saveTabPreview(fresh.previewKey, bitmap)) {
                                                dao.updatePreviewMetadata(
                                                    fresh.id,
                                                    PreviewMode.OG_IMAGE.name,
                                                    System.currentTimeMillis(),
                                                    0f,
                                                )
                                                savedImage = true
                                            }
                                        } finally {
                                            if (!bitmap.isRecycled) bitmap.recycle()
                                        }
                                    }
                                }
                            }
                            if (!savedImage) {
                                stillMissing.add(tab.id)
                            }
                            val completed = done.incrementAndGet()
                            _progress.value = HydrationProgress(
                                active = true,
                                stage = "Fetching previews",
                                completed = completed,
                                total = targets.size,
                                currentTitle = meta.title ?: tab.title.ifBlank { tab.domain },
                                paused = _paused.value,
                                estimatedRemainingMs = computeEtaMs(completed, targets.size),
                            )
                        }
                    }
                }.awaitAll()
            }
        } catch (_: CancellationException) {
            return emptyList()
        }
        val remaining = targets.filter { it.id in stillMissing }
        return interleaveByDomain(remaining)
    }

    /** Records a rate-limit hit for [url]'s host and applies exponential backoff (15s → 30s → 60s → 120s → 180s). */
    fun reportDomainRateLimited(url: String): Long {
        val host = PreviewRateLimitConfig.extractNormalizedHost(url) ?: return 15_000L
        val strikes = (domainStrikeCount[host] ?: 0) + 1
        domainStrikeCount[host] = strikes
        val backoffMs = (15_000L * (1L shl (strikes - 1).coerceAtMost(4))).coerceAtMost(180_000L)
        domainBackoffUntilMs[host] = SystemClock.elapsedRealtime() + backoffMs
        return backoffMs
    }

    fun reportDomainSuccess(url: String) {
        val host = PreviewRateLimitConfig.extractNormalizedHost(url) ?: return
        domainStrikeCount.remove(host)
        domainBackoffUntilMs.remove(host)
    }

    /**
     * 2-phase background-safe preview loader:
     * - If [onlyMissing] is true, Phase A runs lightweight IO metadata/og:image fetching first
     *   (works even when app is backgrounded!), then Phase B queues only tabs still lacking a
     *   preview for live offscreen GeckoView capture.
     * - If [onlyMissing] is false, queues all unpinned eligible tabs directly for fresh render.
     */
    fun startLiveRenderQueue(tabs: List<SavedTabEntity>, onlyMissing: Boolean = true) {
        val eligible = interleaveByDomain(
            tabs.filter { tab ->
                if (onlyMissing) {
                    tab.parsedPreviewMode == PreviewMode.NONE
                } else {
                    PreviewOverwritePolicy.canAutoOverwrite(tab.parsedPreviewMode)
                }
            },
        )
        if (eligible.isEmpty()) return

        metadataJob?.cancel()
        renderedIds.clear()
        _paused.value = false

        if (onlyMissing) {
            resetTiming(initialMsPerItem = 1_500.0)
            _progress.value = HydrationProgress(
                active = true,
                stage = "Fetching previews",
                completed = 0,
                total = eligible.size,
                currentTitle = eligible.first().title.ifBlank { eligible.first().domain },
                estimatedRemainingMs = computeEtaMs(0, eligible.size),
            )
            onHydrationStarted?.invoke()
            metadataJob = scope.launch(Dispatchers.IO) {
                val remaining = runMetadataBatch(eligible)
                if (remaining.isEmpty()) {
                    _progress.value = HydrationProgress()
                    return@launch
                }
                resetTiming(initialMsPerItem = 3_500.0)
                _renderQueue.value = remaining
                _progress.value = HydrationProgress(
                    active = true,
                    stage = "Rendering live previews",
                    completed = 0,
                    total = remaining.size,
                    currentTitle = remaining.first().title.ifBlank { remaining.first().domain },
                    estimatedRemainingMs = computeEtaMs(0, remaining.size),
                )
            }
        } else {
            resetTiming(initialMsPerItem = 3_500.0)
            _renderQueue.value = eligible
            _progress.value = HydrationProgress(
                active = true,
                stage = "Rendering live previews",
                completed = 0,
                total = eligible.size,
                currentTitle = eligible.first().title.ifBlank { eligible.first().domain },
                estimatedRemainingMs = computeEtaMs(0, eligible.size),
            )
            onHydrationStarted?.invoke()
        }
    }

    fun isAlreadyRendered(tabId: String): Boolean = tabId in renderedIds

    fun markRendered(tabId: String) {
        renderedIds.add(tabId)
    }

    fun completedRenderedCount(): Int = renderedIds.size

    fun setPaused(paused: Boolean) {
        _paused.value = paused
        if (!paused) {
            lastStepMs = SystemClock.elapsedRealtime()
        }
        _progress.value = _progress.value.copy(paused = paused)
    }

    fun isPaused(): Boolean = _paused.value

    fun reportRenderStep(completed: Int, total: Int, currentTitle: String) {
        _progress.value = HydrationProgress(
            active = true,
            stage = "Rendering live previews",
            completed = completed,
            total = total,
            currentTitle = currentTitle,
            paused = _paused.value,
            estimatedRemainingMs = computeEtaMs(completed, total),
        )
    }

    fun finishLiveRenderQueue() {
        renderedIds.clear()
        _renderQueue.value = emptyList()
        _paused.value = false
        _progress.value = HydrationProgress()
    }

    fun cancelAll() {
        metadataJob?.cancel()
        metadataJob = null
        finishLiveRenderQueue()
    }

    suspend fun waitWhilePaused() {
        while (_paused.value) {
            delay(250L)
        }
    }

    /**
     * Honors global and per-domain cooldowns before issuing a preview request so sites like
     * youtube.com never get hammered or rate-limited. Sleeps in 150ms slices for instant Pause/Cancel.
     */
    suspend fun awaitRateLimit(url: String, title: String) {
        val cfg = rateLimitProvider()
        val host = PreviewRateLimitConfig.extractNormalizedHost(url)
        val matchedRule = cfg.matchedRuleHost(url)
        val domainKey = matchedRule ?: host
        val strikes = if (host != null) domainStrikeCount[host] ?: 0 else 0
        val adaptiveFloorMs = if (strikes > 0) 4_000L else 0L
        val delayMs = maxOf(cfg.delayForUrl(url), adaptiveFloorMs)
        val backoffUntil = if (host != null) domainBackoffUntilMs[host] ?: 0L else 0L

        val now = SystemClock.elapsedRealtime()
        val lastForDomain = if (domainKey != null) lastRequestByDomain[domainKey] ?: 0L else 0L
        val lastRef = if (matchedRule != null) lastForDomain else maxOf(lastGlobalRequestMs, lastForDomain)
        val configuredUntil = if (lastRef == 0L || delayMs <= 0L) 0L else lastRef + delayMs
        val targetUntil = maxOf(configuredUntil, backoffUntil)
        var waitRemaining = (targetUntil - now).coerceAtLeast(0L)
        val isBackoff = backoffUntil > configuredUntil && backoffUntil > now

        while (waitRemaining > 0L) {
            waitWhilePaused()
            val sec = ((waitRemaining + 999L) / 1000L).coerceAtLeast(1L)
            val label = matchedRule ?: host ?: ""
            val note = when {
                isBackoff && label.isNotEmpty() -> "Bị giới hạn tốc độ ($label) — chờ ${sec}s…"
                isBackoff -> "Bị giới hạn tốc độ — chờ ${sec}s…"
                label.isNotEmpty() -> "Chờ ${sec}s ($label)…"
                else -> "Chờ ${sec}s…"
            }
            _progress.value = _progress.value.copy(
                currentTitle = title,
                cooldownNote = note,
            )
            val slice = minOf(150L, waitRemaining)
            delay(slice)
            waitRemaining -= slice
        }
        val stamp = SystemClock.elapsedRealtime()
        lastGlobalRequestMs = stamp
        if (domainKey != null) lastRequestByDomain[domainKey] = stamp
        if (_progress.value.cooldownNote.isNotEmpty()) {
            _progress.value = _progress.value.copy(cooldownNote = "")
        }
    }

    private data class PageMeta(val title: String? = null, val imageUrl: String? = null)

    private suspend fun fetchMetadata(url: String): PageMeta = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request(
                url = url,
                connectTimeout = 5L to TimeUnit.SECONDS,
                readTimeout = 6L to TimeUnit.SECONDS,
                headers = MutableHeaders(Headers.Names.USER_AGENT to "Mozilla/5.0 (Android 15) PrismBrowser/1.0"),
            )
            client.fetch(req).use { res ->
                if (res.status == 429 || res.status == 503) {
                    reportDomainRateLimited(url)
                    return@withContext PageMeta()
                }
                if (res.status !in 200..299) return@withContext PageMeta()
                val html = res.body.useStream { stream ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0
                    while (total < buf.size) {
                        val n = stream.read(buf, total, buf.size - total)
                        if (n <= 0) break
                        total += n
                    }
                    String(buf, 0, total, Charsets.UTF_8)
                }
                if (BadPreviewDetector.matchesRateLimitText(html)) {
                    reportDomainRateLimited(url)
                    return@withContext PageMeta()
                }
                reportDomainSuccess(url)
                val head = html.substringBefore("</head>", html)
                val title = TITLE_REGEX.find(head)?.groupValues?.get(1)?.let(::unescapeHtml)?.trim()?.takeIf { it.isNotEmpty() }
                val rawImg = OG_IMAGE_REGEX.find(head)?.groupValues?.get(1)
                    ?: OG_IMAGE_REV_REGEX.find(head)?.groupValues?.get(1)
                    ?: TWITTER_IMAGE_REGEX.find(head)?.groupValues?.get(1)
                val resolvedImg = rawImg?.let(::unescapeHtml)?.trim()?.takeIf { it.isNotEmpty() }?.let { resolveUrl(url, it) }
                PageMeta(title, resolvedImg)
            }
        }.getOrDefault(PageMeta())
    }

    private suspend fun downloadBitmap(imageUrl: String) = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request(
                url = imageUrl,
                connectTimeout = 5L to TimeUnit.SECONDS,
                readTimeout = 8L to TimeUnit.SECONDS,
            )
            client.fetch(req).use { res ->
                if (res.status !in 200..299) return@withContext null
                val bytes = res.body.useStream { stream ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var total = 0
                    while (true) {
                        val n = stream.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > MAX_IMAGE_BYTES) return@useStream null
                        out.write(buf, 0, n)
                    }
                    out.toByteArray()
                } ?: return@withContext null
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outWidth < 120 || bounds.outHeight < 80) return@withContext null
                val sample = if (bounds.outWidth > PermanentPreviewStore.MAX_SAVED_WIDTH_PX) {
                    (bounds.outWidth / PermanentPreviewStore.MAX_SAVED_WIDTH_PX).coerceAtLeast(1)
                } else {
                    1
                }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            }
        }.getOrNull()
    }

    private fun resolveUrl(base: String, ref: String): String? = runCatching {
        URI(base).resolve(ref).toString().takeIf { it.startsWith("http://") || it.startsWith("https://") }
    }.getOrNull()

    private fun unescapeHtml(text: String): String = text
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")

    companion object {
        private const val MAX_IMAGE_BYTES = 4 * 1024 * 1024
        private val TITLE_REGEX = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val OG_IMAGE_REGEX = Regex("<meta[^>]+property=[\"']og:image[\"'][^>]+content=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
        private val OG_IMAGE_REV_REGEX = Regex("<meta[^>]+content=[\"']([^\"']+)[\"'][^>]+property=[\"']og:image[\"']", RegexOption.IGNORE_CASE)
        private val TWITTER_IMAGE_REGEX = Regex("<meta[^>]+(?:name|property)=[\"']twitter:image[\"'][^>]+content=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)

        /** Round-robin interleaves tabs by host so consecutive preview requests don't hammer one domain. */
        internal fun interleaveByDomain(tabs: List<SavedTabEntity>): List<SavedTabEntity> {
            if (tabs.size <= 2) return tabs
            val buckets = LinkedHashMap<String, ArrayDeque<SavedTabEntity>>()
            for (tab in tabs) {
                val host = PreviewRateLimitConfig.extractNormalizedHost(tab.url) ?: tab.domain.lowercase()
                buckets.getOrPut(host) { ArrayDeque() }.addLast(tab)
            }
            if (buckets.size <= 1) return tabs
            val result = ArrayList<SavedTabEntity>(tabs.size)
            while (true) {
                var added = false
                for (q in buckets.values) {
                    val next = q.removeFirstOrNull()
                    if (next != null) {
                        result += next
                        added = true
                    }
                }
                if (!added) break
            }
            return result
        }

        fun formatEta(ms: Long?, isVietnamese: Boolean): String {
            if (ms == null) return ""
            val totalSec = (ms / 1000L).coerceAtLeast(0L)
            if (totalSec < 2L) return if (isVietnamese) "~1 giây" else "~1s"
            val hours = totalSec / 3600L
            val minutes = (totalSec % 3600L) / 60L
            val seconds = totalSec % 60L
            return when {
                hours > 0 -> if (isVietnamese) "~$hours giờ $minutes phút" else "~${hours}h ${minutes}m"
                minutes > 0 -> if (isVietnamese) "~$minutes phút $seconds giây" else "~${minutes}m ${seconds}s"
                else -> if (isVietnamese) "~$seconds giây" else "~${seconds}s"
            }
        }
    }
}
