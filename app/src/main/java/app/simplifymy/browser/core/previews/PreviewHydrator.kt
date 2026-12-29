package app.simplifymy.browser.core.previews

import android.graphics.BitmapFactory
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
import java.util.concurrent.TimeUnit

data class HydrationProgress(
    val active: Boolean = false,
    val stage: String = "",
    val completed: Int = 0,
    val total: Int = 0,
    val currentTitle: String = "",
    val paused: Boolean = false,
)

/**
 * 2-stage non-blocking preview hydrator:
 * - Stage 1 (Metadata): concurrent IO fetch of HTML `<head>` to extract `<title>` and `og:image`/`twitter:image`.
 *   Never overwrites existing AUTO_VIEWPORT, PINNED_VIEWPORT, CUSTOM_CROP, or CUSTOM_IMAGE previews.
 * - Stage 2 (Offscreen Gecko Render): publishes a live queue of URLs that an optional offscreen GeckoView
 *   renders one-at-a-time (8s timeout, pause/cancel supported) and unmounts immediately upon completion.
 */
class PreviewHydrator(
    private val scope: CoroutineScope,
    private val client: Client,
    private val dao: TabGroupDao,
    private val previewStore: PermanentPreviewStore,
) {
    private val _progress = MutableStateFlow(HydrationProgress())
    val progress: StateFlow<HydrationProgress> = _progress.asStateFlow()

    private val _renderQueue = MutableStateFlow<List<SavedTabEntity>>(emptyList())
    val renderQueue: StateFlow<List<SavedTabEntity>> = _renderQueue.asStateFlow()

    private val _paused = MutableStateFlow(false)
    private var metadataJob: Job? = null

    fun hydrateMetadataAsync(tabs: List<SavedTabEntity>? = null) {
        metadataJob?.cancel()
        metadataJob = scope.launch(Dispatchers.IO) {
            val targets = (tabs ?: dao.getTabsNeedingPreview())
                .filter { PreviewOverwritePolicy.canMetadataOverwrite(it.parsedPreviewMode) }
            if (targets.isEmpty()) return@launch

            _progress.value = HydrationProgress(
                active = true,
                stage = "Fetching previews",
                completed = 0,
                total = targets.size,
            )
            val semaphore = Semaphore(4)
            var done = 0
            try {
                coroutineScope {
                    targets.map { tab ->
                        async {
                            semaphore.withPermit {
                                val meta = fetchMetadata(tab.url)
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
                                                }
                                            } finally {
                                                bitmap.recycle()
                                            }
                                        }
                                    }
                                }
                                done++
                                _progress.value = HydrationProgress(
                                    active = true,
                                    stage = "Fetching previews",
                                    completed = done,
                                    total = targets.size,
                                    currentTitle = meta.title ?: tab.title.ifBlank { tab.domain },
                                )
                            }
                        }
                    }.awaitAll()
                }
            } catch (_: CancellationException) {
                // cleanly cancelled
            } finally {
                if (_renderQueue.value.isEmpty()) {
                    _progress.value = HydrationProgress()
                }
            }
        }
    }

    fun startLiveRenderQueue(tabs: List<SavedTabEntity>, onlyMissing: Boolean = true) {
        val eligible = tabs.filter { tab ->
            if (onlyMissing) {
                tab.parsedPreviewMode == PreviewMode.NONE
            } else {
                PreviewOverwritePolicy.canAutoOverwrite(tab.parsedPreviewMode)
            }
        }
        if (eligible.isEmpty()) return
        _paused.value = false
        _renderQueue.value = eligible
        _progress.value = HydrationProgress(
            active = true,
            stage = "Rendering live previews",
            completed = 0,
            total = eligible.size,
            currentTitle = eligible.first().title.ifBlank { eligible.first().domain },
        )
    }

    fun setPaused(paused: Boolean) {
        _paused.value = paused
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
        )
    }

    fun finishLiveRenderQueue() {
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
    }
}
