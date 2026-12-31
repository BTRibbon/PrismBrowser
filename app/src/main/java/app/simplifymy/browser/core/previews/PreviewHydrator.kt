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
    val scanned: Int = 0,
    val phase: String = "",
    val activeWaitMs: Long = 0L,
)

/**
 * 2-stage non-blocking, background-safe preview hydrator with unified progress & accurate ETA:
 * - Stage 1 (Metadata / OG image): concurrent IO fetch inside [scope] so it keeps running even
 *   while the app is in the background. Never overwrites existing AUTO_VIEWPORT, PINNED_VIEWPORT,
 *   CUSTOM_CROP, or CUSTOM_IMAGE previews.
 * - Stage 2 (Offscreen Gecko Render): continues the SAME overall `completed/total` counter for
 *   only the tabs still needing a live capture (never resets 300/300 → 0/300!).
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
    private val activeCooldownByHost = ConcurrentHashMap<String, Pair<Long, Boolean>>()
    @Volatile private var lastGlobalRequestMs = 0L

    @Volatile private var stageStartedMs = 0L
    @Volatile private var lastStepMs = 0L
    @Volatile private var pausedAtMs = 0L
    @Volatile private var ewmaMsPerItem = 0.0
    @Volatile private var totalTargetCount = 0
    private val metadataResolvedCount = AtomicInteger(0)

    private fun resetTiming(initialMsPerItem: Double) {
        val now = SystemClock.elapsedRealtime()
        stageStartedMs = now
        lastStepMs = now
        pausedAtMs = 0L
        ewmaMsPerItem = initialMsPerItem
    }

    internal fun buildActiveCooldownState(now: Long = SystemClock.elapsedRealtime()): Pair<String, Long> =
        formatActiveCooldownState(activeCooldownByHost, now)

    internal fun computeEtaMs(
        completed: Int,
        total: Int,
        activeWaitMs: Long = buildActiveCooldownState().second,
        advanceStep: Boolean = true,
    ): Long? {
        val now = SystemClock.elapsedRealtime()
        val rateDelayFloor = rateLimitProvider().defaultDelayMs.toDouble()
        val (eta, nextEwma) = computeHydrationEtaMs(
            completed = completed,
            total = total,
            activeWaitMs = activeWaitMs,
            nowMs = now,
            stageStartedMs = stageStartedMs,
            lastStepMs = lastStepMs,
            ewmaMsPerItem = ewmaMsPerItem,
            rateDelayFloorMs = rateDelayFloor,
            advanceStep = advanceStep,
        )
        if (advanceStep && completed > 0 && completed < total) {
            lastStepMs = now
            ewmaMsPerItem = nextEwma
        }
        return eta
    }

    fun hydrateMetadataAsync(tabs: List<SavedTabEntity>? = null) {
        metadataJob?.cancel()
        metadataJob = scope.launch(Dispatchers.IO) {
            val targets = (tabs ?: dao.getTabsNeedingPreview())
                .filter { PreviewOverwritePolicy.canMetadataOverwrite(it.parsedPreviewMode) }
            if (targets.isEmpty()) return@launch

            totalTargetCount = targets.size
            metadataResolvedCount.set(0)
            activeCooldownByHost.clear()
            resetTiming(initialMsPerItem = 1_500.0)
            _progress.value = HydrationProgress(
                active = true,
                stage = "Fetching previews",
                completed = 0,
                total = targets.size,
                currentTitle = targets.first().title.ifBlank { targets.first().domain },
                estimatedRemainingMs = computeEtaMs(0, targets.size, 0L, advanceStep = false),
                scanned = 0,
                phase = "metadata",
            )
            onHydrationStarted?.invoke()
            runMetadataBatch(targets)
            if (_renderQueue.value.isEmpty()) {
                finishLiveRenderQueue()
            }
        }
    }

    private suspend fun runMetadataBatch(targets: List<SavedTabEntity>): List<SavedTabEntity> {
        val semaphore = Semaphore(3)
        val scanned = AtomicInteger(0)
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
                            val resolvedNow = if (savedImage) {
                                metadataResolvedCount.incrementAndGet()
                            } else {
                                stillMissing.add(tab.id)
                                metadataResolvedCount.get()
                            }
                            val scannedNow = scanned.incrementAndGet()
                            val (cooldownNote, activeWaitMs) = buildActiveCooldownState()
                            _progress.value = HydrationProgress(
                                active = true,
                                stage = "Fetching previews",
                                completed = resolvedNow,
                                total = totalTargetCount.coerceAtLeast(targets.size),
                                currentTitle = meta.title ?: tab.title.ifBlank { tab.domain },
                                paused = _paused.value,
                                estimatedRemainingMs = computeEtaMs(scannedNow, targets.size, activeWaitMs),
                                cooldownNote = cooldownNote,
                                scanned = scannedNow,
                                phase = "metadata",
                                activeWaitMs = activeWaitMs,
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
        activeCooldownByHost.remove(host)
    }

    /**
     * 2-phase background-safe preview loader with a single unified `completed/total` counter:
     * - If [onlyMissing] is true and [skipMetadataPhase] is false, Phase A scans metadata/og:image
     *   first, then Phase B renders only the remaining tabs while keeping `total` unchanged so the
     *   banner smoothly progresses `14/300 → 15/300 → ... → 300/300`.
     * - If [skipMetadataPhase] is true (e.g. repairing bad/rate-limited previews) or [onlyMissing]
     *   is false, jumps straight to Phase B live GeckoView capture with adaptive backoff.
     */
    fun startLiveRenderQueue(
        tabs: List<SavedTabEntity>,
        onlyMissing: Boolean = true,
        skipMetadataPhase: Boolean = false,
    ) {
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
        activeCooldownByHost.clear()
        metadataResolvedCount.set(0)
        totalTargetCount = eligible.size
        _paused.value = false

        if (onlyMissing && !skipMetadataPhase) {
            resetTiming(initialMsPerItem = 1_500.0)
            _progress.value = HydrationProgress(
                active = true,
                stage = "Fetching previews",
                completed = 0,
                total = totalTargetCount,
                currentTitle = eligible.first().title.ifBlank { eligible.first().domain },
                estimatedRemainingMs = computeEtaMs(0, totalTargetCount, 0L, advanceStep = false),
                scanned = 0,
                phase = "metadata",
            )
            onHydrationStarted?.invoke()
            metadataJob = scope.launch(Dispatchers.IO) {
                val remaining = runMetadataBatch(eligible)
                if (remaining.isEmpty()) {
                    finishLiveRenderQueue()
                    return@launch
                }
                val alreadyDone = metadataResolvedCount.get().coerceIn(0, totalTargetCount)
                resetTiming(initialMsPerItem = 3_500.0)
                _renderQueue.value = remaining
                _progress.value = HydrationProgress(
                    active = true,
                    stage = "Rendering live previews",
                    completed = alreadyDone,
                    total = totalTargetCount,
                    currentTitle = remaining.first().title.ifBlank { remaining.first().domain },
                    estimatedRemainingMs = computeEtaMs(alreadyDone, totalTargetCount, 0L, advanceStep = false),
                    scanned = totalTargetCount,
                    phase = "rendering",
                )
            }
        } else {
            resetTiming(initialMsPerItem = 3_500.0)
            _renderQueue.value = eligible
            _progress.value = HydrationProgress(
                active = true,
                stage = "Rendering live previews",
                completed = 0,
                total = totalTargetCount,
                currentTitle = eligible.first().title.ifBlank { eligible.first().domain },
                estimatedRemainingMs = computeEtaMs(0, totalTargetCount, 0L, advanceStep = false),
                scanned = totalTargetCount,
                phase = "rendering",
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
        val wasPaused = _paused.value
        _paused.value = paused
        val now = SystemClock.elapsedRealtime()
        if (paused && !wasPaused) {
            pausedAtMs = now
        } else if (!paused && wasPaused) {
            if (pausedAtMs > 0L) {
                val pausedDuration = (now - pausedAtMs).coerceAtLeast(0L)
                stageStartedMs += pausedDuration
                pausedAtMs = 0L
            }
            lastStepMs = now
        }
        _progress.value = _progress.value.copy(paused = paused)
    }

    fun isPaused(): Boolean = _paused.value

    /**
     * Reports render step progress using unified run totals (`metadataResolvedCount + completed`
     * over `totalTargetCount`) so Phase B seamlessly continues from Phase A.
     */
    fun reportRenderStep(completed: Int, total: Int, currentTitle: String) {
        val overallTotal = if (totalTargetCount > 0) maxOf(totalTargetCount, total) else total
        val overallDone = (metadataResolvedCount.get() + completed).coerceIn(0, overallTotal.coerceAtLeast(0))
        val (cooldownNote, activeWaitMs) = buildActiveCooldownState()
        _progress.value = HydrationProgress(
            active = true,
            stage = "Rendering live previews",
            completed = overallDone,
            total = overallTotal,
            currentTitle = currentTitle,
            paused = _paused.value,
            estimatedRemainingMs = computeEtaMs(overallDone, overallTotal, activeWaitMs),
            cooldownNote = cooldownNote,
            scanned = overallTotal,
            phase = "rendering",
            activeWaitMs = activeWaitMs,
        )
    }

    fun finishLiveRenderQueue() {
        renderedIds.clear()
        activeCooldownByHost.clear()
        metadataResolvedCount.set(0)
        totalTargetCount = 0
        pausedAtMs = 0L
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
     * Honors global and per-domain cooldowns before issuing a preview request.
     * Registers active waits in [activeCooldownByHost] and emits ETA/countdown updates at 1 Hz
     * (only when rounded seconds change) so concurrent workers never cause banner flicker.
     */
    suspend fun awaitRateLimit(url: String, title: String) {
        val cfg = rateLimitProvider()
        val host = PreviewRateLimitConfig.extractNormalizedHost(url)
        val matchedRule = cfg.matchedRuleHost(url)
        val domainKey = matchedRule ?: host
        val noteHost = matchedRule ?: host ?: ""
        val strikes = if (host != null) domainStrikeCount[host] ?: 0 else 0
        val adaptiveFloorMs = if (strikes > 0) 4_000L else 0L
        val delayMs = maxOf(cfg.delayForUrl(url), adaptiveFloorMs)
        val backoffUntil = if (host != null) domainBackoffUntilMs[host] ?: 0L else 0L

        val now = SystemClock.elapsedRealtime()
        val lastForDomain = if (domainKey != null) lastRequestByDomain[domainKey] ?: 0L else 0L
        val lastRef = if (matchedRule != null) lastForDomain else maxOf(lastGlobalRequestMs, lastForDomain)
        val configuredUntil = if (lastRef == 0L || delayMs <= 0L) 0L else lastRef + delayMs
        val targetUntil = maxOf(configuredUntil, backoffUntil)
        val isBackoff = backoffUntil > configuredUntil && backoffUntil > now
        var waitRemaining = (targetUntil - now).coerceAtLeast(0L)
        var lastEmittedSec = -1L

        if (waitRemaining > 0L && noteHost.isNotEmpty()) {
            activeCooldownByHost.compute(noteHost) { _, existing ->
                if (existing == null || targetUntil >= existing.first) targetUntil to isBackoff else existing
            }
        }
        try {
            while (waitRemaining > 0L) {
                waitWhilePaused()
                val curNow = SystemClock.elapsedRealtime()
                waitRemaining = (targetUntil - curNow).coerceAtLeast(0L)
                if (waitRemaining <= 0L) break
                val (note, maxWaitMs) = buildActiveCooldownState(curNow)
                val roundedSec = ((maxWaitMs + 999L) / 1000L).coerceAtLeast(1L)
                if (roundedSec != lastEmittedSec) {
                    lastEmittedSec = roundedSec
                    val cur = _progress.value
                    val progressForEta = if (cur.phase == "metadata") cur.scanned else cur.completed
                    val eta = computeEtaMs(progressForEta, cur.total, maxWaitMs, advanceStep = false)
                    _progress.value = cur.copy(
                        currentTitle = title,
                        cooldownNote = note,
                        activeWaitMs = maxWaitMs,
                        estimatedRemainingMs = eta,
                    )
                }
                val slice = minOf(200L, waitRemaining)
                delay(slice)
            }
        } finally {
            if (noteHost.isNotEmpty()) {
                activeCooldownByHost.remove(noteHost, targetUntil to isBackoff)
            }
        }
        val stamp = SystemClock.elapsedRealtime()
        lastGlobalRequestMs = stamp
        if (domainKey != null) lastRequestByDomain[domainKey] = stamp
        val (remainingNote, remainingWaitMs) = buildActiveCooldownState(stamp)
        val cur = _progress.value
        if (cur.cooldownNote != remainingNote || cur.activeWaitMs != remainingWaitMs) {
            val progressForEta = if (cur.phase == "metadata") cur.scanned else cur.completed
            _progress.value = cur.copy(
                cooldownNote = remainingNote,
                activeWaitMs = remainingWaitMs,
                estimatedRemainingMs = computeEtaMs(progressForEta, cur.total, remainingWaitMs, advanceStep = false),
            )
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

        internal fun formatActiveCooldownState(
            entries: MutableMap<String, Pair<Long, Boolean>>,
            now: Long,
        ): Pair<String, Long> {
            var bestHost = ""
            var bestRem = 0L
            var bestIsBackoff = false
            val it = entries.entries.iterator()
            while (it.hasNext()) {
                val entry = it.next()
                val rem = entry.value.first - now
                if (rem <= 0L) {
                    it.remove()
                } else if (rem > bestRem) {
                    bestRem = rem
                    bestHost = entry.key
                    bestIsBackoff = entry.value.second
                }
            }
            if (bestRem <= 0L) return "" to 0L
            val sec = ((bestRem + 999L) / 1000L).coerceAtLeast(1L)
            val note = when {
                bestIsBackoff && bestHost.isNotEmpty() -> "Bị giới hạn tốc độ ($bestHost) · chờ ${sec}s"
                bestIsBackoff -> "Bị giới hạn tốc độ · chờ ${sec}s"
                bestHost.isNotEmpty() -> "Chờ ${sec}s ($bestHost)"
                else -> "Chờ ${sec}s"
            }
            return note to bestRem
        }

        internal fun computeHydrationEtaMs(
            completed: Int,
            total: Int,
            activeWaitMs: Long,
            nowMs: Long,
            stageStartedMs: Long,
            lastStepMs: Long,
            ewmaMsPerItem: Double,
            rateDelayFloorMs: Double,
            advanceStep: Boolean,
        ): Pair<Long?, Double> {
            val remaining = (total - completed).coerceAtLeast(0)
            if (total <= 0) return null to ewmaMsPerItem
            if (remaining == 0) return 0L to ewmaMsPerItem
            var nextEwma = ewmaMsPerItem
            val avgMs = if (completed > 0) {
                val cumulativeAvg = (nowMs - stageStartedMs).coerceAtLeast(100L).toDouble() / completed.toDouble()
                if (advanceStep) {
                    val stepDelta = (nowMs - lastStepMs).coerceIn(50L, 35_000L).toDouble()
                    nextEwma = ewmaMsPerItem * 0.65 + stepDelta * 0.35
                }
                (cumulativeAvg * 0.55 + nextEwma * 0.45).coerceAtLeast(maxOf(150.0, rateDelayFloorMs * 0.5))
            } else {
                (ewmaMsPerItem + rateDelayFloorMs).coerceAtLeast(300.0)
            }
            val safeWait = activeWaitMs.coerceAtLeast(0L)
            val remainingAfterWait = (remaining - 1).coerceAtLeast(0)
            val eta = if (remaining == 1) {
                maxOf(safeWait, safeWait + 1_500L)
            } else {
                val baseWorkMs = (remainingAfterWait * avgMs).roundToLong()
                maxOf(safeWait, safeWait + baseWorkMs)
            }
            return eta.coerceAtLeast(safeWait) to nextEwma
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
