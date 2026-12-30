package app.simplifymy.browser.core.manga

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.Base64
import android.util.Log
import android.util.LruCache
import app.simplifymy.browser.core.settings.BrowserSettings
import app.simplifymy.browser.core.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import mozilla.components.concept.engine.webextension.MessageHandler
import mozilla.components.concept.engine.webextension.Port
import mozilla.components.concept.engine.webextension.WebExtension
import mozilla.components.concept.fetch.Client
import mozilla.components.concept.fetch.MutableHeaders
import mozilla.components.concept.fetch.Request
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class MangaTranslatorController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val client: Client,
    private val settingsRepo: SettingsRepository,
) {
    private val ocrEngine by lazy { MangaOcrEngine() }
    private val clusterer by lazy { MangaTextClusterer() }
    private val translator by lazy { MangaTextTranslator() }
    private val storyContext by lazy { MangaStoryContext() }
    private val cleanerAndTypesetter by lazy { MangaCleanerAndTypesetter(context) }

    private val _status = MutableStateFlow<MangaTranslatorStatus>(MangaTranslatorStatus.Idle)
    val status: StateFlow<MangaTranslatorStatus> = _status.asStateFlow()

    @Volatile
    private var latestSettings = BrowserSettings()

    @Volatile
    private var connectedPort: Port? = null

    private val activeHighCount = AtomicInteger(0)
    private val highPriorityGate = Semaphore(1)
    private val prefetchGate = Semaphore(1)
    private val inFlight = ConcurrentHashMap<String, Deferred<TranslatedPayload?>>()

    // ~36 MB byte-sized LRU cache (up to ~30–40 WebP manga pages)
    private val pageCache = object : LruCache<String, ByteArray>(36 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ByteArray): Int = value.size
    }

    init {
        scope.launch {
            settingsRepo.settings.collect { next ->
                val prev = latestSettings
                latestSettings = next
                val configChanged = prev.mangaTranslateEnabled != next.mangaTranslateEnabled ||
                    prev.mangaPretranslateNext != next.mangaPretranslateNext
                val translationChanged = prev.mangaTargetLang != next.mangaTargetLang ||
                    prev.mangaEngineMode != next.mangaEngineMode ||
                    prev.mangaGeminiModel != next.mangaGeminiModel ||
                    prev.mangaCustomEndpoint != next.mangaCustomEndpoint ||
                    prev.mangaCustomModel != next.mangaCustomModel ||
                    prev.mangaTranslateNoBubble != next.mangaTranslateNoBubble ||
                    prev.mangaVisionContext != next.mangaVisionContext ||
                    prev.mangaCrossPageContext != next.mangaCrossPageContext
                if (configChanged) {
                    pushConfigToPort()
                    if (!next.mangaTranslateEnabled) {
                        _status.value = MangaTranslatorStatus.Idle
                    }
                }
                if (translationChanged && next.mangaTranslateEnabled) {
                    retranslateActive()
                }
            }
        }
    }

    fun attachExtension(extension: WebExtension) {
        Log.i(TAG, "Attaching native message handler for ${extension.id}")
        extension.registerBackgroundMessageHandler(
            NATIVE_APP_NAME,
            object : MessageHandler {
                override fun onPortConnected(port: Port) {
                    Log.i(TAG, "Native port connected: ${port.name()}")
                    connectedPort = port
                    pushConfigToPort()
                }

                override fun onPortDisconnected(port: Port) {
                    Log.i(TAG, "Native port disconnected: ${port.name()}")
                    if (connectedPort === port) connectedPort = null
                }

                override fun onPortMessage(message: Any, port: Port) {
                    connectedPort = port
                    val json = when (message) {
                        is JSONObject -> message
                        is String -> runCatching { JSONObject(message) }.getOrNull()
                        else -> null
                    } ?: return
                    handleIncomingMessage(json)
                }
            },
        )
    }

    fun clearCache(): Int {
        val count = pageCache.size()
        pageCache.evictAll()
        storyContext.clear()
        return count
    }

    fun retranslateActive() {
        val msg = JSONObject().put("type", "retranslate_active")
        postToPort(msg)
    }

    private fun pushConfigToPort() {
        val s = latestSettings
        val msg = JSONObject()
            .put("type", "config")
            .put("enabled", s.mangaTranslateEnabled)
            .put("pretranslateNext", s.mangaPretranslateNext)
        postToPort(msg)
    }

    private fun postToPort(msg: JSONObject) {
        scope.launch(Dispatchers.Main) {
            val port = connectedPort ?: return@launch
            runCatching { port.postMessage(msg) }
                .onFailure { Log.w(TAG, "Failed posting message: ${it.message}") }
        }
    }

    private fun handleIncomingMessage(json: JSONObject) {
        when (json.optString("type")) {
            "hello" -> pushConfigToPort()
            "translate_image" -> {
                val requestId = json.optString("requestId")
                val tabId = json.optInt("tabId", -1)
                val imageKey = json.optString("imageKey")
                val dataUrl = json.optString("dataUrl", "").takeIf { it.isNotEmpty() }
                val imageUrl = json.optString("imageUrl", "").takeIf { it.isNotEmpty() }
                val referer = json.optString("referer", "").takeIf { it.isNotEmpty() }
                val isPrefetch = json.optString("priority") == "prefetch"
                val forceRefresh = json.optBoolean("force", false)
                if (requestId.isEmpty() || imageKey.isEmpty()) return

                processTranslateRequest(
                    requestId = requestId,
                    tabId = tabId,
                    imageKey = imageKey,
                    dataUrl = dataUrl,
                    imageUrl = imageUrl,
                    referer = referer,
                    isPrefetch = isPrefetch,
                    forceRefresh = forceRefresh,
                )
            }
        }
    }

    private data class TranslatedPayload(
        val webpBytes: ByteArray?,
        val clusterCount: Int,
        val elapsedMs: Long,
        val usedEngine: String,
    )

    private fun processTranslateRequest(
        requestId: String,
        tabId: Int,
        imageKey: String,
        dataUrl: String?,
        imageUrl: String?,
        referer: String?,
        isPrefetch: Boolean,
        forceRefresh: Boolean,
    ) {
        val s = latestSettings
        if (!s.mangaTranslateEnabled) return

        val cacheKey = buildString {
            append(imageKey)
            append('|').append(s.mangaTargetLang.code)
            append('|').append(s.mangaEngineMode.name)
            append('|').append(s.mangaGeminiModel.apiModel)
            append('|').append(s.mangaCustomEndpoint)
            append('|').append(s.mangaCustomModel)
            append('|').append(s.mangaTranslateNoBubble)
            append('|').append(s.mangaVisionContext)
            append('|').append(s.mangaCrossPageContext)
        }

        if (forceRefresh) {
            pageCache.remove(cacheKey)
        } else {
            val cached = pageCache.get(cacheKey)
            if (cached != null) {
                Log.i(TAG, "CACHE HIT key=$imageKey (${cached.size / 1024}KB) prefetch=$isPrefetch")
                if (!isPrefetch) {
                    _status.value = MangaTranslatorStatus.Ready(0, 0L, "Cache")
                }
                replyTranslated(requestId, tabId, imageKey, cached, 0, 0L, "Cache")
                return
            }
        }

        scope.launch {
            if (!isPrefetch) {
                _status.value = MangaTranslatorStatus.Translating(activeHighCount.incrementAndGet())
            }
            try {
                val existing = inFlight[cacheKey]
                val payload = if (existing != null && !forceRefresh) {
                    existing.await()
                } else {
                    val gate = if (isPrefetch) prefetchGate else highPriorityGate
                    val job = scope.async(Dispatchers.Default) {
                        gate.withPermit {
                            runPipeline(cacheKey, imageKey, dataUrl, imageUrl, referer, s, isPrefetch)
                        }
                    }
                    inFlight[cacheKey] = job
                    try {
                        job.await()
                    } finally {
                        inFlight.remove(cacheKey, job)
                    }
                }

                if (payload == null || payload.webpBytes == null) {
                    replyNoText(requestId, tabId, imageKey)
                } else {
                    if (!isPrefetch) {
                        _status.value = MangaTranslatorStatus.Ready(
                            clusterCount = payload.clusterCount,
                            elapsedMs = payload.elapsedMs,
                            usedEngine = payload.usedEngine,
                        )
                    }
                    replyTranslated(
                        requestId = requestId,
                        tabId = tabId,
                        imageKey = imageKey,
                        webpBytes = payload.webpBytes,
                        clusterCount = payload.clusterCount,
                        elapsedMs = payload.elapsedMs,
                        engine = payload.usedEngine,
                    )
                }
            } catch (e: Throwable) {
                Log.e(TAG, "Translation failed for $imageKey: ${e.message}", e)
                if (!isPrefetch) {
                    _status.value = MangaTranslatorStatus.Error(e.message ?: "Lỗi dịch manga")
                }
                replyError(requestId, tabId, imageKey, e.message ?: "Error")
            } finally {
                if (!isPrefetch) {
                    val rem = activeHighCount.decrementAndGet().coerceAtLeast(0)
                    if (rem > 0) {
                        _status.value = MangaTranslatorStatus.Translating(rem)
                    }
                }
            }
        }
    }

    private suspend fun runPipeline(
        cacheKey: String,
        imageKey: String,
        dataUrl: String?,
        imageUrl: String?,
        referer: String?,
        s: BrowserSettings,
        isPrefetch: Boolean,
    ): TranslatedPayload? {
        val t0 = System.currentTimeMillis()
        val bitmap = decodeSourceBitmap(dataUrl, imageUrl, referer) ?: return null
        try {
            val tOcrStart = System.currentTimeMillis()
            val ocrLines = ocrEngine.recognize(bitmap)
            val tOcrEnd = System.currentTimeMillis()

            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            val sampler = object : PixelSampler {
                override val width: Int = bitmap.width
                override val height: Int = bitmap.height
                override fun pixelAt(x: Int, y: Int): Int = pixels[y * width + x]
            }

            val clusters = clusterer.cluster(ocrLines, sampler, includeNoBubble = s.mangaTranslateNoBubble)
            val canUseVisionRecovery = s.mangaVisionContext &&
                s.mangaEngineMode != app.simplifymy.browser.core.settings.MangaEngineMode.Offline &&
                (s.mangaCustomEndpoint.isNotBlank() || s.mangaGeminiApiKey.isNotBlank())
            if (clusters.isEmpty() && !canUseVisionRecovery) {
                Log.i(TAG, "No JP text in $imageKey (ocr=${tOcrEnd - tOcrStart}ms)")
                return TranslatedPayload(null, 0, tOcrEnd - t0, "None")
            }

            val seriesKey = MangaStoryContext.deriveSeriesKey(referer, imageKey)
            // When prefetching the next page, briefly wait for any active foreground page to finish
            // so the GPU isn't contested and the prefetched page inherits fresh cross-page context!
            if (isPrefetch && activeHighCount.get() > 0) {
                var waited = 0
                while (activeHighCount.get() > 0 && waited < 45) {
                    kotlinx.coroutines.delay(500)
                    waited++
                }
            }
            val ctxPrompt = if (s.mangaCrossPageContext) storyContext.buildContextPrompt(seriesKey) else ""

            val tTrStart = System.currentTimeMillis()
            val batch = translator.translateBatch(
                clusters = clusters,
                targetLang = s.mangaTargetLang,
                engineMode = s.mangaEngineMode,
                geminiApiKey = s.mangaGeminiApiKey,
                geminiModel = s.mangaGeminiModel,
                customEndpoint = s.mangaCustomEndpoint,
                customModel = s.mangaCustomModel,
                pageBitmap = bitmap,
                storyContextPrompt = ctxPrompt,
                useVisionContext = s.mangaVisionContext,
                onStatus = { st -> if (!isPrefetch) _status.value = st },
            )
            val tTrEnd = System.currentTimeMillis()

            if (s.mangaCrossPageContext && batch.contextUpdate != null) {
                storyContext.recordUpdate(seriesKey, batch.contextUpdate)
                Log.i(TAG, "CONTEXT [$seriesKey] summary='${batch.contextUpdate.summary}' glossary=${batch.contextUpdate.glossary.size}")
            }

            val translatedItems = mutableListOf<TranslatedCluster>()
            for (c in clusters) {
                val tr = batch.translations[c.id]?.trim()
                if (!tr.isNullOrEmpty()) translatedItems += TranslatedCluster(c, tr)
            }

            // Convert VLM-recovered missed bubbles (normalized 0..1000) into full classified clusters
            var nextId = (clusters.maxOfOrNull { it.id } ?: -1) + 1
            var recoveredCount = 0
            val imgW = bitmap.width
            val imgH = bitmap.height
            for (extra in batch.extraBubbles) {
                val b = extra.boxNorm
                val rect = BoxRect(
                    left = (b[1] * imgW / 1000f).toInt().coerceIn(0, imgW),
                    top = (b[0] * imgH / 1000f).toInt().coerceIn(0, imgH),
                    right = (b[3] * imgW / 1000f).toInt().coerceIn(0, imgW),
                    bottom = (b[2] * imgH / 1000f).toInt().coerceIn(0, imgH),
                )
                if (rect.width < 18 || rect.height < 18) continue
                if (rect.area > imgW * imgH * 0.45f) continue
                val overlapsExisting = translatedItems.any { it.cluster.box.iou(rect) > 0.20f }
                if (overlapsExisting) continue
                // Reject hallucinated extra boxes over flat/blank areas (require real text contrast inside rect)
                if (!hasTextContrastInside(pixels, imgW, imgH, rect)) continue
                val extraCluster = clusterer.classifySingleBox(nextId++, rect, extra.text, sampler)
                if (!s.mangaTranslateNoBubble && extraCluster.backgroundStyle == BackgroundStyle.ON_ARTWORK) continue
                translatedItems += TranslatedCluster(extraCluster, extra.text)
                recoveredCount++
            }

            if (translatedItems.isEmpty()) {
                return TranslatedPayload(null, 0, System.currentTimeMillis() - t0, batch.usedEngine)
            }

            val tRenStart = System.currentTimeMillis()
            val rendered = cleanerAndTypesetter.render(bitmap, translatedItems)
            val webpBytes = encodeWebp(rendered)
            rendered.recycle()
            val tRenEnd = System.currentTimeMillis()

            pageCache.put(cacheKey, webpBytes)
            val totalMs = tRenEnd - t0
            Log.i(
                TAG,
                "DONE $imageKey clusters=${translatedItems.size} (extra=$recoveredCount) prefetch=$isPrefetch " +
                    "engine=${batch.usedEngine} ctx=${ctxPrompt.isNotEmpty()} " +
                    "ocr=${tOcrEnd - tOcrStart}ms tr=${tTrEnd - tTrStart}ms ren=${tRenEnd - tRenStart}ms " +
                    "total=${totalMs}ms size=${webpBytes.size / 1024}KB",
            )
            return TranslatedPayload(webpBytes, translatedItems.size, totalMs, batch.usedEngine)
        } finally {
            bitmap.recycle()
        }
    }

    private fun hasTextContrastInside(pixels: IntArray, w: Int, h: Int, rect: BoxRect): Boolean {
        val step = maxOf(2, (rect.width + rect.height) / 50)
        var minL = 255f
        var maxL = 0f
        for (y in rect.top until rect.bottom step step) {
            val row = y * w
            for (x in rect.left until rect.right step step) {
                val l = argbLuma(pixels[row + x])
                if (l < minL) minL = l
                if (l > maxL) maxL = l
                if (maxL - minL > 90f) return true
            }
        }
        return (maxL - minL) > 90f
    }

    private suspend fun decodeSourceBitmap(
        dataUrl: String?,
        imageUrl: String?,
        referer: String?,
    ): Bitmap? = withContext(Dispatchers.IO) {
        val rawBytes = when {
            !dataUrl.isNullOrEmpty() -> {
                val comma = dataUrl.indexOf(',')
                val b64 = if (comma >= 0) dataUrl.substring(comma + 1) else dataUrl
                runCatching { Base64.decode(b64, Base64.DEFAULT) }.getOrNull()
            }
            !imageUrl.isNullOrEmpty() -> {
                runCatching {
                    val headers = MutableHeaders()
                    if (!referer.isNullOrEmpty()) headers.set("Referer", referer)
                    client.fetch(Request(url = imageUrl, headers = headers)).use { resp ->
                        if (resp.status in 200..299) {
                            resp.body.useStream { it.readBytes() }
                        } else {
                            null
                        }
                    }
                }.getOrNull()
            }
            else -> null
        } ?: return@withContext null

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth / sample, bounds.outHeight / sample) > MAX_IMAGE_DIM) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, opts)
    }

    private fun encodeWebp(bitmap: Bitmap): ByteArray {
        val out = ByteArrayOutputStream(bitmap.width * bitmap.height / 6)
        val fmt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            @Suppress("DEPRECATION")
            Bitmap.CompressFormat.WEBP
        }
        bitmap.compress(fmt, 86, out)
        return out.toByteArray()
    }

    private fun replyTranslated(
        requestId: String,
        tabId: Int,
        imageKey: String,
        webpBytes: ByteArray,
        clusterCount: Int,
        elapsedMs: Long,
        engine: String,
    ) {
        val b64 = Base64.encodeToString(webpBytes, Base64.NO_WRAP)
        val msg = JSONObject()
            .put("type", "translated_image")
            .put("requestId", requestId)
            .put("tabId", tabId)
            .put("imageKey", imageKey)
            .put("dataUrl", "data:image/webp;base64,$b64")
            .put("clusters", clusterCount)
            .put("elapsedMs", elapsedMs)
            .put("engine", engine)
        postToPort(msg)
    }

    private fun replyNoText(requestId: String, tabId: Int, imageKey: String) {
        val msg = JSONObject()
            .put("type", "no_text")
            .put("requestId", requestId)
            .put("tabId", tabId)
            .put("imageKey", imageKey)
        postToPort(msg)
    }

    private fun replyError(requestId: String, tabId: Int, imageKey: String, error: String) {
        val msg = JSONObject()
            .put("type", "error")
            .put("requestId", requestId)
            .put("tabId", tabId)
            .put("imageKey", imageKey)
            .put("error", error)
        postToPort(msg)
    }

    companion object {
        private const val TAG = "PrismManga"
        const val NATIVE_APP_NAME = "prism_manga"
        private const val MAX_IMAGE_DIM = 2048
    }
}
