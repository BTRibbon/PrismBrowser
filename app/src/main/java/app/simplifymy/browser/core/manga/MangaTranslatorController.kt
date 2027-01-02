package app.simplifymy.browser.core.manga

import android.content.ComponentCallbacks2
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.Base64
import android.util.Log
import android.util.LruCache
import app.simplifymy.browser.core.settings.BrowserSettings
import app.simplifymy.browser.core.settings.SettingsRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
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
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class MangaTranslatorController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val client: Client,
    private val settingsRepo: SettingsRepository,
    val pcAiDiscovery: PcAiDiscoveryManager = PcAiDiscoveryManager(scope, customEndpointProvider = { "" }),
    var proxyProvider: (url: String, referer: String?) -> java.net.Proxy = { _, _ -> java.net.Proxy.NO_PROXY },
) {
    val modelManager = OnDeviceMangaModelManager(context)
    val localLlama = LocalLlamaServerManager(context)
    private val onnxOcrEngine by lazy { OnnxMangaOcrEngine(modelManager) }
    private val mlkitOcrEngine by lazy { MangaOcrEngine() }
    private val clusterer by lazy { MangaTextClusterer() }
    private val translator by lazy { MangaTextTranslator(modelManager, localLlama, pcAiDiscovery) }
    private val storyContext by lazy {
        MangaStoryContext(storageDir = java.io.File(context.filesDir, "manga_story_context"))
    }
    val liveVault by lazy {
        LiveTranslatedVault(java.io.File(context.cacheDir, "live_manga_vault"))
    }
    private val cleanerAndTypesetter by lazy { MangaCleanerAndTypesetter(context) }

    fun countLiveTranslatedForUrl(pageUrl: String): Int {
        if (pageUrl.isBlank()) return 0
        val key = MangaStoryContext.deriveSeriesKey(pageUrl, pageUrl)
        return liveVault.countSeriesPages(key)
    }

    private val _activeSeriesKey = MutableStateFlow("")
    val activeSeriesKey: StateFlow<String> = _activeSeriesKey.asStateFlow()

    private val _storyMemoryVersion = MutableStateFlow(0)
    val storyMemoryVersion: StateFlow<Int> = _storyMemoryVersion.asStateFlow()

    fun activeStoryStats(): MangaStoryContext.SeriesMemoryStats =
        storyContext.statsForSeries(_activeSeriesKey.value)

    fun clearStoryMemory(seriesKey: String? = null) {
        val key = seriesKey ?: _activeSeriesKey.value
        if (key.isNotBlank()) storyContext.clearSeries(key) else storyContext.clear()
        _storyMemoryVersion.value++
    }

    private val _status = MutableStateFlow<MangaTranslatorStatus>(MangaTranslatorStatus.Idle)
    val status: StateFlow<MangaTranslatorStatus> = _status.asStateFlow()

    private val _translationLog = MutableStateFlow<List<MangaTranslationLogEntry>>(emptyList())
    val translationLog: StateFlow<List<MangaTranslationLogEntry>> = _translationLog.asStateFlow()

    fun clearTranslationLog() {
        _translationLog.value = emptyList()
    }

    private fun recordLog(entry: MangaTranslationLogEntry) {
        val current = _translationLog.value
        _translationLog.value = (listOf(entry) + current).take(20)
    }

    private fun shortPageLabel(imageKey: String): String {
        val base = imageKey.substringBefore('?').substringAfterLast('/').ifBlank { imageKey }
        return if (base.length <= 18) base else "${base.take(8)}…${base.takeLast(6)}"
    }

    private val llmRequestMutex = Mutex()

    val serverState: StateFlow<LocalLlamaServerManager.ServerRunState> = localLlama.runState

    private val _openQuickSheetEvent = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 2)
    val openQuickSheetEvent: kotlinx.coroutines.flow.SharedFlow<Unit> = _openQuickSheetEvent

    @Volatile
    private var bgUnloadJob: kotlinx.coroutines.Job? = null

    @Volatile
    private var latestSettings = BrowserSettings()

    @Volatile
    private var connectedPort: Port? = null

    private val activeHighCount = AtomicInteger(0)
    private val highPriorityGate = Semaphore(1)
    private val prefetchGate = Semaphore(1)
    private val inFlight = ConcurrentHashMap<String, Deferred<TranslatedPayload?>>()
    private val promotedKeys = ConcurrentHashMap.newKeySet<String>()
    private val pendingInspects = ConcurrentHashMap<String, CompletableDeferred<ChapterInspectInfo>>()
    private val inspectSeq = AtomicInteger(0)
    private val settingsEpoch = AtomicInteger(0)
    private val activePrefetchJobs = ConcurrentHashMap.newKeySet<kotlinx.coroutines.Job>()

    var isBatchRunning: () -> Boolean = { false }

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
                    prev.mangaPronounStyle != next.mangaPronounStyle ||
                    prev.mangaEngineMode != next.mangaEngineMode ||
                    prev.mangaGeminiModel != next.mangaGeminiModel ||
                    prev.mangaCustomEndpoint != next.mangaCustomEndpoint ||
                    prev.mangaCustomModel != next.mangaCustomModel ||
                    prev.mangaCustomPrompt != next.mangaCustomPrompt ||
                    prev.mangaTranslateNoBubble != next.mangaTranslateNoBubble ||
                    prev.mangaVisionContext != next.mangaVisionContext ||
                    prev.mangaCrossPageContext != next.mangaCrossPageContext ||
                    prev.mangaOnDeviceModel != next.mangaOnDeviceModel ||
                    prev.mangaOnDeviceVision != next.mangaOnDeviceVision ||
                    prev.mangaPreferPcWhenOnline != next.mangaPreferPcWhenOnline
                if (configChanged || translationChanged) {
                    Log.i(
                        TAG,
                        "Settings changed: enabled=${next.mangaTranslateEnabled} lang=${prev.mangaTargetLang}->${next.mangaTargetLang} " +
                            "vision=${next.mangaVisionContext} pc=${next.mangaPreferPcWhenOnline} mode=${next.mangaEngineMode}",
                    )
                }
                if (configChanged) {
                    pushConfigToPort()
                    if (!next.mangaTranslateEnabled) {
                        _status.value = MangaTranslatorStatus.Idle
                        scope.launch {
                            localLlama.stop()
                            onnxOcrEngine.release()
                        }
                    }
                }
                if (translationChanged) {
                    settingsEpoch.incrementAndGet()
                    activePrefetchJobs.forEach { it.cancel() }
                    activePrefetchJobs.clear()
                    val pcRoutingChanged = prev.mangaTargetLang != next.mangaTargetLang ||
                        prev.mangaVisionContext != next.mangaVisionContext ||
                        prev.mangaPreferPcWhenOnline != next.mangaPreferPcWhenOnline ||
                        prev.mangaEngineMode != next.mangaEngineMode
                    if (pcRoutingChanged && next.mangaPreferPcWhenOnline &&
                        next.mangaTargetLang != app.simplifymy.browser.core.settings.MangaTargetLang.Romaji &&
                        next.mangaEngineMode != app.simplifymy.browser.core.settings.MangaEngineMode.Offline &&
                        next.mangaEngineMode != app.simplifymy.browser.core.settings.MangaEngineMode.Gemini &&
                        next.mangaEngineMode != app.simplifymy.browser.core.settings.MangaEngineMode.OnDevice
                    ) {
                        scope.launch {
                            pcAiDiscovery.syncProfileForTask(next.mangaTargetLang, next.mangaVisionContext)
                        }
                    }
                    if (next.mangaTranslateEnabled) {
                        Log.i(TAG, "Triggering retranslateActive() -> lang=${next.mangaTargetLang}")
                        retranslateActive()
                    }
                }
            }
        }
        // Periodically stop idle on-device llama-server (2 min idle) to free RAM & save battery
        scope.launch {
            while (true) {
                kotlinx.coroutines.delay(30_000L)
                localLlama.stopIfIdle()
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
        liveVault.clear()
        _storyMemoryVersion.value++
        return count
    }

    fun releaseOnLowMemory(level: Int = ComponentCallbacks2.TRIM_MEMORY_COMPLETE) {
        @Suppress("DEPRECATION")
        val isCritical = level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
            level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE
        val busy = isBatchRunning() ||
            activeHighCount.get() > 0 ||
            localLlama.runState.value == LocalLlamaServerManager.ServerRunState.Starting
        if (!isCritical || busy) {
            Log.i(TAG, "Skipping AI unload on onTrimMemory(level=$level, busy=$busy)")
            return
        }
        Log.w(TAG, "Releasing AI on critical memory pressure (level=$level)")
        localLlama.stopAsync()
        scope.launch { onnxOcrEngine.release() }
    }

    suspend fun unloadAiNow() {
        bgUnloadJob?.cancel()
        bgUnloadJob = null
        localLlama.stop()
        onnxOcrEngine.release()
        _status.value = MangaTranslatorStatus.Idle
    }

    fun onAppBackgrounded() {
        if (isBatchRunning()) {
            Log.i(TAG, "Skipping 45s auto-unload because batch manga translation is active")
            return
        }
        if (localLlama.runState.value == LocalLlamaServerManager.ServerRunState.Stopped) return
        bgUnloadJob?.cancel()
        bgUnloadJob = scope.launch {
            kotlinx.coroutines.delay(45_000L)
            if (isBatchRunning()) return@launch
            Log.i(TAG, "Auto-unloading on-device manga AI after 45s in background")
            unloadAiNow()
        }
    }

    fun onAppForegrounded() {
        bgUnloadJob?.cancel()
        bgUnloadJob = null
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

    data class ChapterInspectInfo(
        val title: String,
        val pageUrl: String,
        val mode: String,
        val currentPage: Int,
        val totalPages: Int,
        val images: List<String>,
        val nextUrl: String,
        val prevUrl: String,
    )

    data class DirectTranslationResult(
        val originalWebp: ByteArray,
        val translatedWebp: ByteArray?,
        val width: Int,
        val height: Int,
        val clusterCount: Int,
        val elapsedMs: Long,
    )

    data class DirectMultiLangResult(
        val originalWebp: ByteArray,
        val renderedByLang: Map<String, ByteArray>,
        val width: Int,
        val height: Int,
        val clusterCount: Int,
        val elapsedMs: Long,
    )

    suspend fun inspectActiveChapter(): ChapterInspectInfo? {
        val port = connectedPort ?: return null
        val reqId = "insp_${inspectSeq.incrementAndGet()}_${System.currentTimeMillis()}"
        val def = CompletableDeferred<ChapterInspectInfo>()
        pendingInspects[reqId] = def
        try {
            val msg = JSONObject()
                .put("type", "inspect_chapter")
                .put("requestId", reqId)
            withContext(Dispatchers.Main) {
                runCatching { port.postMessage(msg) }
                    .onFailure { def.cancel() }
            }
            return withTimeoutOrNull(3_500L) { def.await() }
        } finally {
            pendingInspects.remove(reqId)
        }
    }

    suspend fun fetchHtml(url: String, referer: String? = null): String? = withContext(Dispatchers.IO) {
        val cleanRef = referer?.substringBefore('#')
        runCatching {
            val headers = MutableHeaders()
            if (!cleanRef.isNullOrEmpty()) headers.set("Referer", cleanRef)
            val req = Request(url = url, headers = headers, referrerUrl = cleanRef)
            client.fetch(req).use { resp ->
                if (resp.status in 200..299) {
                    resp.body.useStream { it.bufferedReader(Charsets.UTF_8).readText() }
                } else null
            }
        }.getOrNull()
    }

    suspend fun fetchImageBitmap(imageUrl: String, referer: String? = null): Bitmap? =
        decodeSourceBitmap(dataUrl = null, imageUrl = imageUrl, referer = referer)

    suspend fun translateBitmapDirect(
        bitmap: Bitmap,
        imageKey: String,
        referer: String?,
        s: BrowserSettings,
    ): DirectTranslationResult {
        val multi = translateBitmapMultiLang(bitmap, imageKey, referer, s, listOf(s.mangaTargetLang))
        return DirectTranslationResult(
            originalWebp = multi.originalWebp,
            translatedWebp = multi.renderedByLang[s.mangaTargetLang.code],
            width = multi.width,
            height = multi.height,
            clusterCount = multi.clusterCount,
            elapsedMs = multi.elapsedMs,
        )
    }

    /**
     * Runs OCR & clustering ONCE per page, then translates and renders every requested language
     * (e.g. `[Vietnamese, Romaji]` or `[English, Romaji]`) without paying OCR cost twice!
     */
    suspend fun translateBitmapMultiLang(
        bitmap: Bitmap,
        imageKey: String,
        referer: String?,
        s: BrowserSettings,
        targetLangs: List<app.simplifymy.browser.core.settings.MangaTargetLang>,
    ): DirectMultiLangResult = withContext(Dispatchers.Default) {
        val t0 = System.currentTimeMillis()
        val origWebp = encodeWebp(bitmap)
        val width = bitmap.width
        val height = bitmap.height
        val langs = targetLangs.distinct().ifEmpty { listOf(s.mangaTargetLang) }

        val (ocrPage, _, sampler) = runOcrAndSampler(bitmap, s)
        val clusters = buildClusters(ocrPage, sampler, s)
        if (clusters.isEmpty()) {
            return@withContext DirectMultiLangResult(origWebp, emptyMap(), width, height, 0, System.currentTimeMillis() - t0)
        }

        val seriesKey = MangaStoryContext.deriveSeriesKey(referer, imageKey)
        _activeSeriesKey.value = seriesKey
        val renderedByLang = LinkedHashMap<String, ByteArray>()
        var maxClusterCount = 0

        for (lang in langs) {
            val isRomaji = lang == app.simplifymy.browser.core.settings.MangaTargetLang.Romaji
            val ctxPrompt = if (!isRomaji && s.mangaCrossPageContext) storyContext.buildContextPrompt(seriesKey) else ""
            val batch = llmRequestMutex.withLock {
                translator.translateBatch(
                    clusters = clusters,
                    targetLang = lang,
                    engineMode = s.mangaEngineMode,
                    geminiApiKey = s.mangaGeminiApiKey,
                    geminiModel = s.mangaGeminiModel,
                    customEndpoint = s.mangaCustomEndpoint,
                    customModel = s.mangaCustomModel,
                    pageBitmap = bitmap,
                    storyContextPrompt = ctxPrompt,
                    useVisionContext = s.mangaVisionContext,
                    onDeviceModel = s.mangaOnDeviceModel,
                    onDeviceUseVision = s.mangaOnDeviceVision,
                    pronounStyle = s.mangaPronounStyle,
                    wantContextUpdate = !isRomaji && s.mangaCrossPageContext,
                    preferPcWhenOnline = s.mangaPreferPcWhenOnline,
                    customPrompt = s.mangaCustomPrompt,
                )
            }
            val translatedItems = clusters.mapNotNull { c ->
                val rawTr = batch.translations[c.id]?.trim()
                if (rawTr.isNullOrEmpty()) null
                else {
                    val clean = if (isRomaji) rawTr else {
                        MangaTextTranslator.enforceSenseiRule(
                            c.text,
                            MangaTextTranslator.sanitizeCjkLeak(rawTr, lang),
                            lang,
                        )
                    }
                    TranslatedCluster(c, clean)
                }
            }
            if (!isRomaji && s.mangaCrossPageContext && (batch.contextUpdate != null || translatedItems.isNotEmpty())) {
                storyContext.recordUpdate(seriesKey, batch.contextUpdate, translatedItems.map { it.translatedText })
                _storyMemoryVersion.value++
            }
            if (translatedItems.isNotEmpty()) {
                maxClusterCount = maxOf(maxClusterCount, translatedItems.size)
                val rendered = cleanerAndTypesetter.render(bitmap, translatedItems, ocrPage.segMask)
                renderedByLang[lang.code] = encodeWebp(rendered)
                rendered.recycle()
            }
        }

        DirectMultiLangResult(
            originalWebp = origWebp,
            renderedByLang = renderedByLang,
            width = width,
            height = height,
            clusterCount = maxClusterCount,
            elapsedMs = System.currentTimeMillis() - t0,
        )
    }

    private suspend fun runOcrAndSampler(bitmap: Bitmap, s: BrowserSettings): Triple<OcrPageResult, IntArray, PixelSampler> {
        val ocrPage = if (onnxOcrEngine.isAvailable()) {
            runCatching {
                val (ctdDet, mlLines) = kotlinx.coroutines.coroutineScope {
                    val ctdDeferred = async(Dispatchers.Default) { onnxOcrEngine.detectOnly(bitmap) }
                    val mlDeferred = async(Dispatchers.Default) {
                        runCatching { mlkitOcrEngine.recognize(bitmap) }.getOrDefault(emptyList())
                    }
                    ctdDeferred.await() to mlDeferred.await()
                }
                val (rawCtdBoxes, segMask) = ctdDet
                val pixelsTemp = IntArray(bitmap.width * bitmap.height)
                bitmap.getPixels(pixelsTemp, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                val tmpSampler = object : PixelSampler {
                    override val width: Int = bitmap.width
                    override val height: Int = bitmap.height
                    override fun pixelAt(x: Int, y: Int): Int = pixelsTemp[y * width + x]
                }
                val mlClusters = if (mlLines.isNotEmpty()) {
                    clusterer.cluster(mlLines, tmpSampler, includeNoBubble = s.mangaTranslateNoBubble)
                } else emptyList()
                val refinedBoxes = OnnxMangaOcrEngine.refineCtdBoxesWithMlKit(
                    rawCtdBoxes,
                    mlClusters.map { it.box },
                    segMask,
                )
                val horizFromCtd = mutableListOf<OcrLine>()
                val verticalToOcr = mutableListOf<BoxRect>()
                for (box in refinedBoxes) {
                    if (box.width > box.height * 2.3f) {
                        val matchingMl = mlClusters.firstOrNull { mc ->
                            mc.box.iou(box) > 0.25f || mc.box.contains(box.centerX.toInt(), box.centerY.toInt())
                        }
                        if (matchingMl != null) {
                            horizFromCtd += OcrLine(
                                text = matchingMl.text,
                                box = box,
                                vertical = false,
                                elementBoxes = matchingMl.elementBoxes,
                                extraEraseBoxes = matchingMl.eraseBoxes,
                            )
                            continue
                        }
                    }
                    verticalToOcr += box
                }
                val ctdLines = onnxOcrEngine.recognizeCrops(bitmap, verticalToOcr) + horizFromCtd
                val missedClusters = mlClusters.filter { mc ->
                    ctdLines.none { existing ->
                        existing.box.iou(mc.box) > 0.14f ||
                            existing.box.contains(mc.box.centerX.toInt(), mc.box.centerY.toInt()) ||
                            mc.box.contains(existing.box.centerX.toInt(), existing.box.centerY.toInt())
                    }
                }
                val recovered = if (missedClusters.isNotEmpty()) {
                    val horizLines = missedClusters.filter { it.box.width > it.box.height * 2.1f }.map { mc ->
                        OcrLine(mc.text, mc.box, false, mc.elementBoxes, mc.eraseBoxes)
                    }
                    val vertBoxes = missedClusters.filter { it.box.width <= it.box.height * 2.1f }.map { it.box }
                    val vertLines = if (vertBoxes.isNotEmpty()) onnxOcrEngine.recognizeCrops(bitmap, vertBoxes) else emptyList()
                    horizLines + vertLines
                } else emptyList()
                OcrPageResult(deduplicateOcrLines(ctdLines + recovered), segMask, "CTD+MangaOCR")
            }.getOrElse {
                OcrPageResult(mlkitOcrEngine.recognize(bitmap), null, "ML Kit")
            }
        } else {
            OcrPageResult(mlkitOcrEngine.recognize(bitmap), null, "ML Kit")
        }
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val sampler = object : PixelSampler {
            override val width: Int = bitmap.width
            override val height: Int = bitmap.height
            override fun pixelAt(x: Int, y: Int): Int = pixels[y * width + x]
        }
        return Triple(ocrPage, pixels, sampler)
    }

    private fun buildClusters(ocrPage: OcrPageResult, sampler: PixelSampler, s: BrowserSettings): List<TextCluster> {
        return if (ocrPage.engineName == "CTD+MangaOCR") {
            val filtered = if (s.mangaTranslateNoBubble) ocrPage.lines else ocrPage.lines.filter { line ->
                clusterer.classifySingleBox(0, line.box, line.text, sampler).backgroundStyle != BackgroundStyle.ON_ARTWORK
            }
            val bandH = (sampler.height * 0.14f).coerceAtLeast(100f)
            filtered.sortedWith(
                compareBy<OcrLine> { (it.box.top / bandH).toInt() }
                    .thenByDescending { it.box.centerX }
                    .thenBy { it.box.top },
            ).mapIndexed { idx, line ->
                clusterer.classifySingleBox(idx, line.box, line.text, sampler)
            }
        } else {
            clusterer.cluster(ocrPage.lines, sampler, includeNoBubble = s.mangaTranslateNoBubble)
        }
    }

    private fun handleIncomingMessage(json: JSONObject) {
        when (json.optString("type")) {
            "hello" -> pushConfigToPort()
            "open_manga_quick_sheet" -> {
                _openQuickSheetEvent.tryEmit(Unit)
            }
            "chapter_info" -> {
                val reqId = json.optString("requestId")
                val imgArr = json.optJSONArray("images")
                val images = mutableListOf<String>()
                if (imgArr != null) {
                    for (i in 0 until imgArr.length()) {
                        val u = imgArr.optString(i, "").trim()
                        if (u.isNotEmpty()) images += u
                    }
                }
                val info = ChapterInspectInfo(
                    title = json.optString("title", "").trim(),
                    pageUrl = json.optString("pageUrl", "").trim(),
                    mode = json.optString("mode", "single_page"),
                    currentPage = json.optInt("currentPage", 1).coerceAtLeast(1),
                    totalPages = json.optInt("totalPages", 0).coerceAtLeast(0),
                    images = images,
                    nextUrl = json.optString("nextUrl", "").trim(),
                    prevUrl = json.optString("prevUrl", "").trim(),
                )
                pendingInspects[reqId]?.complete(info)
            }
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
        val reqEpoch = settingsEpoch.get()
        _activeSeriesKey.value = MangaStoryContext.deriveSeriesKey(referer, imageKey)

        val cacheKey = buildString {
            append(imageKey)
            append('|').append(s.mangaTargetLang.code)
            append('|').append(s.mangaPronounStyle.name)
            append('|').append(s.mangaEngineMode.name)
            append('|').append(s.mangaGeminiModel.apiModel)
            append('|').append(s.mangaCustomEndpoint)
            append('|').append(s.mangaCustomModel)
            append('|').append(s.mangaCustomPrompt.hashCode())
            append('|').append(s.mangaTranslateNoBubble)
            append('|').append(s.mangaVisionContext)
            append('|').append(s.mangaCrossPageContext)
            append('|').append(s.mangaOnDeviceModel.id)
            append('|').append(s.mangaOnDeviceVision)
            append('|').append(s.mangaPreferPcWhenOnline)
            append('|').append(pcAiDiscovery.activeReady()?.modelName.orEmpty())
            append('|').append(modelManager.installedVersion.value)
        }

        if (forceRefresh) {
            pageCache.remove(cacheKey)
        } else {
            val cached = pageCache.get(cacheKey)
            if (cached != null) {
                Log.i(TAG, "CACHE HIT key=$imageKey (${cached.size / 1024}KB) prefetch=$isPrefetch")
                if (!isPrefetch) {
                    _status.value = MangaTranslatorStatus.Ready(0, 0L, "Cache")
                    recordLog(
                        MangaTranslationLogEntry(
                            timestampMs = System.currentTimeMillis(),
                            pageLabel = shortPageLabel(imageKey),
                            engine = "Cache",
                            ocrEngine = "Cache",
                            clusterCount = 0,
                            ocrMs = 0L,
                            translateMs = 0L,
                            renderMs = 0L,
                            totalMs = 0L,
                            isPrefetch = false,
                        ),
                    )
                }
                replyTranslated(requestId, tabId, imageKey, cached, 0, 0L, "Cache")
                return
            }
        }

        val jobHandle = scope.launch {
            if (!isPrefetch) {
                _status.value = MangaTranslatorStatus.Translating(activeHighCount.incrementAndGet())
            }
            try {
                val existing = inFlight[cacheKey]
                val payload = if (existing != null && !forceRefresh) {
                    if (!isPrefetch) promotedKeys.add(cacheKey)
                    try {
                        existing.await()
                    } finally {
                        if (!isPrefetch) promotedKeys.remove(cacheKey)
                    }
                } else {
                    val gate = if (isPrefetch) prefetchGate else highPriorityGate
                    val job = scope.async(Dispatchers.Default) {
                        gate.withPermit {
                            runPipeline(cacheKey, imageKey, dataUrl, imageUrl, referer, s, isPrefetch, reqEpoch)
                        }
                    }
                    inFlight[cacheKey] = job
                    try {
                        job.await()
                    } finally {
                        inFlight.remove(cacheKey, job)
                    }
                }

                // Drop stale results if user changed language/settings mid-flight
                if (settingsEpoch.get() != reqEpoch) {
                    Log.i(TAG, "Dropping stale translation for $imageKey (reqEpoch=$reqEpoch cur=${settingsEpoch.get()})")
                    return@launch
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
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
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
        if (isPrefetch) {
            activePrefetchJobs.add(jobHandle)
            jobHandle.invokeOnCompletion { activePrefetchJobs.remove(jobHandle) }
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
        reqEpoch: Int = settingsEpoch.get(),
    ): TranslatedPayload? {
        val t0 = System.currentTimeMillis()
        if (isPrefetch && !promotedKeys.contains(cacheKey)) {
            kotlinx.coroutines.delay(900)
            if (activeHighCount.get() > 0 && !promotedKeys.contains(cacheKey)) {
                var waited = 0
                while (activeHighCount.get() > 0 && !promotedKeys.contains(cacheKey) && waited < 225) {
                    kotlinx.coroutines.delay(400)
                    waited++
                }
            }
        }
        val bitmap = decodeSourceBitmap(dataUrl, imageUrl, referer) ?: return null
        try {
            val tOcrStart = System.currentTimeMillis()
            val ocrPage = if (onnxOcrEngine.isAvailable()) {
                runCatching {
                    // Run CTD box detection AND ML Kit 2-Pass in PARALLEL for 2x faster OCR on Snapdragon 8 Elite!
                    val (ctdDet, mlLines) = kotlinx.coroutines.coroutineScope {
                        val ctdDeferred = async(Dispatchers.Default) { onnxOcrEngine.detectOnly(bitmap) }
                        val mlDeferred = async(Dispatchers.Default) {
                            runCatching { mlkitOcrEngine.recognize(bitmap) }.getOrDefault(emptyList())
                        }
                        ctdDeferred.await() to mlDeferred.await()
                    }
                    val (rawCtdBoxes, segMask) = ctdDet

                    val pixelsTemp = IntArray(bitmap.width * bitmap.height)
                    bitmap.getPixels(pixelsTemp, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                    val tmpSampler = object : PixelSampler {
                        override val width: Int = bitmap.width
                        override val height: Int = bitmap.height
                        override fun pixelAt(x: Int, y: Int): Int = pixelsTemp[y * width + x]
                    }
                    val mlClusters = if (mlLines.isNotEmpty()) {
                        clusterer.cluster(mlLines, tmpSampler, includeNoBubble = s.mangaTranslateNoBubble)
                    } else {
                        emptyList()
                    }

                    // Split any giant CTD box that swallowed 2+ separate columns detected by ML Kit
                    val refinedBoxes = OnnxMangaOcrEngine.refineCtdBoxesWithMlKit(
                        rawCtdBoxes,
                        mlClusters.map { it.box },
                        segMask,
                    )

                    // Horizontal wide bars (e.g. narration strips) use accurate ML Kit text directly!
                    val horizFromCtd = mutableListOf<OcrLine>()
                    val verticalToOcr = mutableListOf<BoxRect>()
                    for (box in refinedBoxes) {
                        if (box.width > box.height * 2.3f) {
                            val matchingMl = mlClusters.firstOrNull { mc ->
                                mc.box.iou(box) > 0.25f || mc.box.contains(box.centerX.toInt(), box.centerY.toInt())
                            }
                            if (matchingMl != null) {
                                horizFromCtd += OcrLine(
                                    text = matchingMl.text,
                                    box = box,
                                    vertical = false,
                                    elementBoxes = matchingMl.elementBoxes,
                                    extraEraseBoxes = matchingMl.eraseBoxes,
                                )
                                continue
                            }
                        }
                        verticalToOcr += box
                    }

                    val ctdLines = onnxOcrEngine.recognizeCrops(bitmap, verticalToOcr) + horizFromCtd

                    // Catch any remaining missed boxes (e.g. dark narration strips or floating grey panel text)
                    val missedClusters = mlClusters.filter { mc ->
                        ctdLines.none { existing ->
                            existing.box.iou(mc.box) > 0.14f ||
                                existing.box.contains(mc.box.centerX.toInt(), mc.box.centerY.toInt()) ||
                                mc.box.contains(existing.box.centerX.toInt(), existing.box.centerY.toInt())
                        }
                    }
                    val recovered = if (missedClusters.isNotEmpty()) {
                        val horizLines = missedClusters
                            .filter { it.box.width > it.box.height * 2.1f }
                            .map { mc ->
                                OcrLine(
                                    text = mc.text,
                                    box = mc.box,
                                    vertical = false,
                                    elementBoxes = mc.elementBoxes,
                                    extraEraseBoxes = mc.eraseBoxes,
                                )
                            }
                        val vertBoxes = missedClusters
                            .filter { it.box.width <= it.box.height * 2.1f }
                            .map { it.box }
                        val vertLines = if (vertBoxes.isNotEmpty()) {
                            onnxOcrEngine.recognizeCrops(bitmap, vertBoxes)
                        } else {
                            emptyList()
                        }
                        Log.i(TAG, "HYBRID recall: MLKit split=${refinedBoxes.size - rawCtdBoxes.size}, missed=${missedClusters.size} (horiz=${horizLines.size}, vertOcr=${vertLines.size})")
                        horizLines + vertLines
                    } else {
                        emptyList()
                    }
                    val dedupedLines = deduplicateOcrLines(ctdLines + recovered)
                    OcrPageResult(dedupedLines, segMask, "CTD+MangaOCR")
                }.getOrElse { err ->
                    Log.w(TAG, "ONNX OCR failed (${err.message}), falling back to ML Kit")
                    OcrPageResult(mlkitOcrEngine.recognize(bitmap), null, "ML Kit")
                }
            } else {
                OcrPageResult(mlkitOcrEngine.recognize(bitmap), null, "ML Kit")
            }
            val ocrLines = ocrPage.lines
            val segMask = ocrPage.segMask
            val tOcrEnd = System.currentTimeMillis()
            if (isPrefetch && !promotedKeys.contains(cacheKey)) {
                kotlinx.coroutines.delay(500)
                if (activeHighCount.get() > 0 && !promotedKeys.contains(cacheKey)) {
                    var waited = 0
                    while (activeHighCount.get() > 0 && !promotedKeys.contains(cacheKey) && waited < 90) {
                        kotlinx.coroutines.delay(500)
                        waited++
                    }
                }
            }

            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            val sampler = object : PixelSampler {
                override val width: Int = bitmap.width
                override val height: Int = bitmap.height
                override fun pixelAt(x: Int, y: Int): Int = pixels[y * width + x]
            }

            // When using CTD+MangaOCR, blocks are already cleanly segmented per bubble; don't over-merge across panels!
            val clusters = if (ocrPage.engineName == "CTD+MangaOCR") {
                val filtered = if (s.mangaTranslateNoBubble) ocrLines else ocrLines.filter { line ->
                    clusterer.classifySingleBox(0, line.box, line.text, sampler).backgroundStyle != BackgroundStyle.ON_ARTWORK
                }
                val bandH = (sampler.height * 0.14f).coerceAtLeast(100f)
                filtered.sortedWith(
                    compareBy<OcrLine> { (it.box.top / bandH).toInt() }
                        .thenByDescending { it.box.centerX }
                        .thenBy { it.box.top },
                ).mapIndexed { idx, line ->
                    clusterer.classifySingleBox(idx, line.box, line.text, sampler)
                }
            } else {
                clusterer.cluster(ocrLines, sampler, includeNoBubble = s.mangaTranslateNoBubble)
            }
            val canUseVisionRecovery = s.mangaVisionContext &&
                s.mangaEngineMode != app.simplifymy.browser.core.settings.MangaEngineMode.Offline &&
                (s.mangaCustomEndpoint.isNotBlank() || s.mangaGeminiApiKey.isNotBlank())
            if (clusters.isEmpty() && !canUseVisionRecovery) {
                Log.i(TAG, "No JP text in $imageKey (ocrEngine=${ocrPage.engineName} ocr=${tOcrEnd - tOcrStart}ms)")
                return TranslatedPayload(null, 0, tOcrEnd - t0, "None")
            }

            val seriesKey = MangaStoryContext.deriveSeriesKey(referer, imageKey)
            _activeSeriesKey.value = seriesKey
            val ctxPrompt = if (s.mangaCrossPageContext) storyContext.buildContextPrompt(seriesKey) else ""

            val tTrStart = System.currentTimeMillis()
            val batch = llmRequestMutex.withLock {
                translator.translateBatch(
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
                    onDeviceModel = s.mangaOnDeviceModel,
                    onDeviceUseVision = s.mangaOnDeviceVision,
                    pronounStyle = s.mangaPronounStyle,
                    wantContextUpdate = s.mangaCrossPageContext,
                    preferPcWhenOnline = s.mangaPreferPcWhenOnline,
                    customPrompt = s.mangaCustomPrompt,
                    onStatus = { st -> if (!isPrefetch) _status.value = st },
                )
            }
            val tTrEnd = System.currentTimeMillis()

            val translatedItems = mutableListOf<TranslatedCluster>()
            for (c in clusters) {
                val rawTr = batch.translations[c.id]?.trim()
                if (!rawTr.isNullOrEmpty()) {
                    val rawClean = MangaTextTranslator.sanitizeCjkLeak(rawTr, s.mangaTargetLang)
                    val tr = MangaTextTranslator.enforceSenseiRule(c.text, rawClean, s.mangaTargetLang)
                    if (tr != rawTr) Log.w(TAG, "POST_CLEAN [${c.id}]: '$rawTr' -> '$tr'")
                    Log.i(TAG, "BOX [${c.id}] ${c.backgroundStyle}: ${c.text.take(40)} => ${tr.take(48)}")
                    translatedItems += TranslatedCluster(c, tr)
                }
            }

            if (s.mangaCrossPageContext && (batch.contextUpdate != null || translatedItems.isNotEmpty())) {
                storyContext.recordUpdate(seriesKey, batch.contextUpdate, translatedItems.map { it.translatedText })
                _storyMemoryVersion.value++
                Log.i(TAG, "CONTEXT [$seriesKey] summary='${batch.contextUpdate?.summary.orEmpty()}' glossary=${batch.contextUpdate?.glossary?.size ?: 0} lines=${translatedItems.size.coerceAtMost(5)}")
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
            val rendered = cleanerAndTypesetter.render(bitmap, translatedItems, segMask)
            val webpBytes = encodeWebp(rendered)
            rendered.recycle()
            val tRenEnd = System.currentTimeMillis()

            if (settingsEpoch.get() != reqEpoch) {
                Log.i(TAG, "Skipping cache/log for stale page $imageKey (reqEpoch=$reqEpoch cur=${settingsEpoch.get()})")
                return null
            }

            runCatching {
                val origWebp = encodeWebp(bitmap)
                liveVault.recordPage(
                    seriesKey = seriesKey,
                    imageKey = imageKey,
                    referer = referer,
                    langCode = s.mangaTargetLang.code,
                    origWebp = origWebp,
                    transWebp = webpBytes,
                    width = bitmap.width,
                    height = bitmap.height,
                )
            }

            pageCache.put(cacheKey, webpBytes)
            val ocrMs = tOcrEnd - tOcrStart
            val trMs = tTrEnd - tTrStart
            val renMs = tRenEnd - tRenStart
            val totalMs = tRenEnd - t0
            recordLog(
                MangaTranslationLogEntry(
                    timestampMs = tRenEnd,
                    pageLabel = shortPageLabel(imageKey),
                    engine = batch.usedEngine,
                    ocrEngine = ocrPage.engineName,
                    clusterCount = translatedItems.size,
                    ocrMs = ocrMs,
                    translateMs = trMs,
                    renderMs = renMs,
                    totalMs = totalMs,
                    isPrefetch = isPrefetch,
                    fallbackNote = batch.fallbackNote,
                ),
            )
            Log.i(
                TAG,
                "DONE $imageKey clusters=${translatedItems.size} (extra=$recoveredCount) prefetch=$isPrefetch " +
                    "ocrEngine=${ocrPage.engineName} engine=${batch.usedEngine} ctx=${ctxPrompt.isNotEmpty()} " +
                    "ocr=${ocrMs}ms tr=${trMs}ms ren=${renMs}ms total=${totalMs}ms size=${webpBytes.size / 1024}KB" +
                    (batch.fallbackNote?.let { " fallback='$it'" } ?: ""),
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
                val cleanRef = referer?.substringBefore('#')
                val viaGecko = runCatching {
                    val headers = MutableHeaders()
                    if (!cleanRef.isNullOrEmpty()) headers.set("Referer", cleanRef)
                    val req = Request(url = imageUrl, headers = headers, referrerUrl = cleanRef)
                    client.fetch(req).use { resp ->
                        if (resp.status in 200..299) {
                            resp.body.useStream { it.readBytes() }
                        } else {
                            Log.w(TAG, "Image fetch HTTP ${resp.status} for $imageUrl (ref=$cleanRef)")
                            null
                        }
                    }
                }.onFailure { err ->
                    Log.w(TAG, "Image fetch error for $imageUrl: ${err.message}")
                }.getOrNull()

                viaGecko ?: fetchBytesDirectWithReferer(imageUrl, cleanRef)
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
        val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, opts)
        if (decoded == null) {
            Log.w(TAG, "BitmapFactory failed decoding ${rawBytes.size}B from ${imageUrl ?: "dataUrl"} (${bounds.outWidth}x${bounds.outHeight} ${bounds.outMimeType})")
        }
        decoded
    }

    private fun fetchBytesDirectWithReferer(imageUrl: String, referer: String?): ByteArray? =
        runCatching {
            val proxy = proxyProvider(imageUrl, referer)
            val conn = (URL(imageUrl).openConnection(proxy) as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 10_000
                readTimeout = 20_000
                setRequestProperty("User-Agent", "Mozilla/5.0 (Android 15; Mobile; rv:145.0) Gecko/145.0 Firefox/145.0")
                setRequestProperty("Accept", "image/avif,image/webp,image/*,*/*;q=0.8")
                if (!referer.isNullOrEmpty()) {
                    setRequestProperty("Referer", referer)
                }
            }
            try {
                val code = conn.responseCode
                if (code in 200..299) {
                    conn.inputStream.use { it.readBytes() }
                } else {
                    Log.w(TAG, "Direct HTTP $code for $imageUrl (ref=$referer)")
                    null
                }
            } finally {
                conn.disconnect()
            }
        }.onFailure { err ->
            Log.w(TAG, "Direct fetch error for $imageUrl: ${err.message}")
        }.getOrNull()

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

        internal fun deduplicateOcrLines(lines: List<OcrLine>): List<OcrLine> {
            if (lines.size <= 1) return lines
            val sorted = lines.sortedByDescending { it.text.length }
            val kept = ArrayList<OcrLine>(sorted.size)
            for (line in sorted) {
                val dup = kept.any { existing ->
                    if (existing.box.iou(line.box) > 0.22f) return@any true
                    val ix1 = maxOf(existing.box.left, line.box.left)
                    val iy1 = maxOf(existing.box.top, line.box.top)
                    val ix2 = minOf(existing.box.right, line.box.right)
                    val iy2 = minOf(existing.box.bottom, line.box.bottom)
                    if (ix2 <= ix1 || iy2 <= iy1) false
                    else {
                        val inter = (ix2 - ix1) * (iy2 - iy1)
                        val minArea = minOf(existing.box.area, line.box.area).coerceAtLeast(1)
                        inter >= minArea * 0.45f
                    }
                }
                if (!dup) kept += line
            }
            return kept
        }
    }
}
