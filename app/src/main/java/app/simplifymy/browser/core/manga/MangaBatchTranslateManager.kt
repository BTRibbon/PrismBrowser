package app.simplifymy.browser.core.manga

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Log
import app.simplifymy.browser.MangaBatchTranslateService
import app.simplifymy.browser.core.settings.BrowserSettings
import app.simplifymy.browser.core.settings.MangaTargetLang
import app.simplifymy.browser.core.tabgroups.TabGroupRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URI
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

enum class BatchSaveMode {
    NORMAL,
    SAVE_AND_CONTINUE,
    SAVE_ONLY_TRANSLATED,
}

data class BatchTranslateRequest(
    val title: String,
    val sourceUrl: String,
    val chapterInfo: MangaTranslatorController.ChapterInspectInfo,
    val fromPage: Int,
    val toPage: Int,
    val targetGroupId: String,
    val targetGroupName: String,
    val targetLangOverride: MangaTargetLang? = null,
    val targetLangs: List<MangaTargetLang> = emptyList(),
    val saveMode: BatchSaveMode = BatchSaveMode.NORMAL,
    val placeNextToSource: Boolean = false,
    val sourceSavedTabId: String? = null,
)

data class QueuedBatchSummary(
    val id: String,
    val title: String,
    val detail: String,
)

data class BatchTranslateProgress(
    val active: Boolean = false,
    val paused: Boolean = false,
    val chapterId: String = "",
    val title: String = "",
    val groupName: String = "",
    val completed: Int = 0,
    val total: Int = 0,
    val currentPage: Int = 0,
    val estimatedRemainingMs: Long = 0L,
    val avgPageMs: Long = 16_000L,
    val error: String? = null,
    val queuedCount: Int = 0,
    val queuedItems: List<QueuedBatchSummary> = emptyList(),
)

private sealed interface QueuedBatchTask {
    val id: String
    val summaryTitle: String
    val summaryDetail: String
    val settingsSnapshot: BrowserSettings

    data class NewBatch(
        override val id: String,
        val request: BatchTranslateRequest,
        override val settingsSnapshot: BrowserSettings,
    ) : QueuedBatchTask {
        override val summaryTitle: String = request.title.ifBlank { "Manga Chapter" }.take(40)
        override val summaryDetail: String = "Trang ${request.fromPage}–${request.toPage}"
    }

    data class ContinueChapter(
        override val id: String,
        val chapterId: String,
        val title: String,
        val fromPage: Int,
        val toPage: Int,
        val targetLangsOverride: List<MangaTargetLang>?,
        override val settingsSnapshot: BrowserSettings,
    ) : QueuedBatchTask {
        override val summaryTitle: String = title.ifBlank { "Chapter" }.take(40)
        override val summaryDetail: String = "Tiếp $fromPage–$toPage"
    }

    data class AddLanguages(
        override val id: String,
        val chapterId: String,
        val title: String,
        val langs: List<MangaTargetLang>,
        val switchPrimaryToFirst: Boolean,
        override val settingsSnapshot: BrowserSettings,
    ) : QueuedBatchTask {
        override val summaryTitle: String = title.ifBlank { "Chapter" }.take(40)
        override val summaryDetail: String = "+${langs.joinToString("+") { it.code.uppercase() }}"
    }
}

data class BatchCompletionEvent(
    val chapterId: String,
    val title: String,
    val groupName: String,
    val completedPages: Int,
)

class MangaBatchTranslateManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val translatorController: MangaTranslatorController,
    private val chapterStore: TranslatedChapterStore,
    private val tabGroupRepository: TabGroupRepository,
    private val settingsProvider: () -> BrowserSettings,
) {
    private val _progress = MutableStateFlow(BatchTranslateProgress())
    val progress: StateFlow<BatchTranslateProgress> = _progress.asStateFlow()

    private val _completionNotice = MutableSharedFlow<BatchCompletionEvent>(extraBufferCapacity = 4)
    val completionNotice: SharedFlow<BatchCompletionEvent> = _completionNotice.asSharedFlow()

    private val pausedFlag = AtomicBoolean(false)
    private val queueLock = Any()
    private val taskQueue = ArrayDeque<QueuedBatchTask>()
    private var workerJob: Job? = null
    @Volatile private var activeTask: QueuedBatchTask? = null
    @Volatile private var currentTaskJob: Job? = null

    fun isActive(): Boolean = _progress.value.active
    fun isPaused(): Boolean = pausedFlag.get()

    private fun publishQueueState() {
        val items = synchronized(queueLock) {
            taskQueue.map { QueuedBatchSummary(it.id, it.summaryTitle, it.summaryDetail) }
        }
        _progress.value = _progress.value.copy(
            queuedCount = items.size,
            queuedItems = items,
        )
    }

    fun removeQueued(taskId: String) {
        synchronized(queueLock) {
            taskQueue.removeAll { it.id == taskId }
        }
        publishQueueState()
    }

    fun setPaused(paused: Boolean) {
        pausedFlag.set(paused)
        _progress.value = _progress.value.copy(paused = paused)
    }

    fun cancel() {
        val chId = _progress.value.chapterId
        pausedFlag.set(false)
        currentTaskJob?.cancel()
        if (chId.isNotEmpty()) {
            chapterStore.markStatus(chId, "cancelled")
        }
    }

    fun cancelAll() {
        synchronized(queueLock) { taskQueue.clear() }
        val chId = _progress.value.chapterId
        pausedFlag.set(false)
        workerJob?.cancel()
        workerJob = null
        currentTaskJob?.cancel()
        currentTaskJob = null
        activeTask = null
        if (chId.isNotEmpty()) {
            chapterStore.markStatus(chId, "cancelled")
        }
        _progress.value = BatchTranslateProgress()
    }

    /**
     * Stops an active batch gracefully while KEEPING every already-translated page inside its Tab Group,
     * then automatically continues with the next queued job if any.
     */
    fun finishAndKeepProgress() {
        val cur = _progress.value
        if (!cur.active || cur.chapterId.isEmpty()) return
        pausedFlag.set(false)
        chapterStore.markStatus(cur.chapterId, "done")
        val ev = BatchCompletionEvent(cur.chapterId, cur.title, cur.groupName, cur.completed)
        _completionNotice.tryEmit(ev)
        Log.i(TAG, "Batch FINISH_KEEP chapter=${cur.chapterId} kept=${cur.completed}/${cur.total}")
        currentTaskJob?.cancel()
    }

    private fun enqueueTask(task: QueuedBatchTask): Int {
        val position = synchronized(queueLock) {
            val runningOffset = if (workerJob?.isActive == true || activeTask != null) 1 else 0
            val pos = runningOffset + taskQueue.size
            taskQueue.addLast(task)
            pos
        }
        publishQueueState()
        ensureWorkerRunning()
        return position
    }

    private fun ensureWorkerRunning() {
        synchronized(queueLock) {
            if (workerJob?.isActive == true) return
            workerJob = scope.launch(Dispatchers.Default) {
                while (true) {
                    val next = synchronized(queueLock) { taskQueue.removeFirstOrNull() } ?: break
                    activeTask = next
                    pausedFlag.set(false)
                    publishQueueState()
                    val job = launch {
                        when (next) {
                            is QueuedBatchTask.NewBatch -> runNewBatchTask(next.request, next.settingsSnapshot)
                            is QueuedBatchTask.ContinueChapter -> runContinueChapterTask(
                                chapterId = next.chapterId,
                                fromPage = next.fromPage,
                                toPage = next.toPage,
                                targetLangsOverride = next.targetLangsOverride,
                                baseSettings = next.settingsSnapshot,
                            )
                            is QueuedBatchTask.AddLanguages -> runAddLanguagesTask(
                                chapterId = next.chapterId,
                                langs = next.langs,
                                switchPrimaryToFirst = next.switchPrimaryToFirst,
                                baseSettings = next.settingsSnapshot,
                            )
                        }
                    }
                    currentTaskJob = job
                    job.join()
                    currentTaskJob = null
                    activeTask = null
                }
                val hasMore = synchronized(queueLock) { taskQueue.isNotEmpty() }
                if (!hasMore) {
                    _progress.value = BatchTranslateProgress()
                }
            }
        }
    }

    /**
     * Enqueues a batch translation job capturing an immutable [BrowserSettings] snapshot right now.
     * Returns `0` if started immediately, or `>= 1` if queued behind an active batch.
     * [BatchSaveMode.SAVE_ONLY_TRANSLATED] runs instantly on its own coroutine without touching the queue.
     */
    fun startBatch(request: BatchTranslateRequest): Int {
        val baseSettings = settingsProvider()
        if (request.saveMode == BatchSaveMode.SAVE_ONLY_TRANSLATED) {
            scope.launch(Dispatchers.Default) {
                runSaveOnlyTask(request, baseSettings)
            }
            return 0
        }
        val task = QueuedBatchTask.NewBatch(
            id = "bt_${UUID.randomUUID().toString().take(10)}",
            request = request,
            settingsSnapshot = baseSettings,
        )
        return enqueueTask(task)
    }

    private suspend fun runSaveOnlyTask(request: BatchTranslateRequest, baseSettings: BrowserSettings) {
        val chosenLangs = request.targetLangs
            .ifEmpty { listOf(request.targetLangOverride ?: baseSettings.mangaTargetLang) }
            .distinct()
        val seriesKey = MangaStoryContext.deriveSeriesKey(request.sourceUrl, request.sourceUrl)
        val vaultMatches = translatorController.liveVault.matchChapterPages(seriesKey, request.chapterInfo)
        val saveOnlyEntries: Map<Int, LiveVaultPage> = if (vaultMatches.isNotEmpty()) {
            vaultMatches
        } else {
            translatorController.liveVault.listSeriesPages(seriesKey)
                .mapIndexed { idx, p -> (p.pageNumberHint ?: (idx + 1)) to p }
                .associateTo(LinkedHashMap()) { it.first to it.second }
        }
        val fromP = saveOnlyEntries.keys.minOrNull() ?: request.fromPage.coerceAtLeast(1)
        val toP = saveOnlyEntries.keys.maxOrNull() ?: fromP
        val total = saveOnlyEntries.size.coerceAtLeast(1)
        val chapterId = "ch_${UUID.randomUUID().toString().take(12)}"
        val cleanTitle = request.title.trim().ifBlank { "Manga Chapter" }.take(64)
        val allSavedLangs = saveOnlyEntries.values.flatMap { it.layerFiles.keys }.distinct()
        val langTag = when {
            allSavedLangs.size >= 2 && allSavedLangs.contains(TranslatedChapterStore.LAYER_ROMAJI) -> "Dịch+Romaji"
            allSavedLangs.contains(TranslatedChapterStore.LAYER_EN) && !allSavedLangs.contains(TranslatedChapterStore.LAYER_VI) -> "EN"
            allSavedLangs.contains(TranslatedChapterStore.LAYER_ROMAJI) && allSavedLangs.size == 1 -> "Romaji"
            else -> "Dịch"
        }
        val tabTitle = "[$langTag $fromP–$toP] $cleanTitle"
        val initialLayerList = allSavedLangs.ifEmpty { chosenLangs.map { it.code } }
        var completedCount = 0
        try {
            chapterStore.createChapter(
                chapterId = chapterId,
                title = cleanTitle,
                sourceUrl = request.sourceUrl,
                targetLang = initialLayerList.first(),
                fromPage = fromP,
                toPage = toP,
                totalTarget = total,
                totalSourcePages = request.chapterInfo.totalPages.coerceAtLeast(toP),
                sourceImageUrls = request.chapterInfo.images.filter { it.isNotBlank() },
                initialLayers = initialLayerList,
                sourceSavedTabId = request.sourceSavedTabId.orEmpty(),
            )
            val chapterUrl = TranslatedChapterStore.chapterUrl(chapterId)
            val savedTab = if (request.placeNextToSource) {
                tabGroupRepository.savePageAdjacentToSource(
                    url = chapterUrl,
                    title = tabTitle,
                    targetGroupId = request.targetGroupId,
                    sourceSavedTabId = request.sourceSavedTabId,
                    sourceUrl = request.sourceUrl,
                )
            } else {
                tabGroupRepository.savePageToGroups(
                    url = chapterUrl,
                    title = tabTitle,
                    liveTabId = null,
                    selectedGroupIds = setOf(request.targetGroupId),
                    liveBitmap = null,
                    pinCurrentView = false,
                )
            }
            var firstCoverSaved = false
            for ((pageNum, vp) in saveOnlyEntries) {
                val layerMap = LinkedHashMap<String, ByteArray>()
                for ((lang, fName) in vp.layerFiles) {
                    translatorController.liveVault.readFileBytes(seriesKey, fName)?.let { layerMap[lang] = it }
                }
                if (layerMap.isEmpty()) continue
                val origBytes = translatorController.liveVault.readFileBytes(seriesKey, vp.origFile)
                    ?: layerMap.values.first()
                chapterStore.appendPageLayers(
                    chapterId = chapterId,
                    pageNumber = pageNum,
                    origWebp = origBytes,
                    layerWebps = layerMap,
                    width = vp.width,
                    height = vp.height,
                )
                if (!firstCoverSaved) {
                    val coverBytes = layerMap[initialLayerList.first()] ?: layerMap.values.first()
                    val coverBmp = BitmapFactory.decodeByteArray(coverBytes, 0, coverBytes.size)
                    if (coverBmp != null) {
                        firstCoverSaved = true
                        scope.launch {
                            try {
                                tabGroupRepository.pinViewportPreview(savedTab.id, coverBmp)
                            } finally {
                                if (!coverBmp.isRecycled) coverBmp.recycle()
                            }
                        }
                    }
                }
                completedCount++
            }
            chapterStore.markStatus(chapterId, "done")
            val ev = BatchCompletionEvent(chapterId, cleanTitle, request.targetGroupName, completedCount)
            _completionNotice.tryEmit(ev)
            withContext(Dispatchers.Main) {
                MangaBatchTranslateService.notifyCompleted(
                    context = context,
                    chapterId = chapterId,
                    title = cleanTitle,
                    groupName = request.targetGroupName,
                    completedPages = completedCount,
                )
            }
            Log.i(TAG, "Batch SAVE_ONLY DONE chapter=$chapterId pages=$completedCount group=${request.targetGroupName}")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.e(TAG, "SAVE_ONLY failed: ${e.message}", e)
            chapterStore.markStatus(chapterId, "error")
        }
    }

    private suspend fun runNewBatchTask(request: BatchTranslateRequest, baseSettings: BrowserSettings) {
        val chosenLangs = request.targetLangs
            .ifEmpty { listOf(request.targetLangOverride ?: baseSettings.mangaTargetLang) }
            .distinct()
        val primaryLang = chosenLangs.first()
        val effectiveSettings = baseSettings.copy(mangaTargetLang = primaryLang)
        val seriesKey = MangaStoryContext.deriveSeriesKey(request.sourceUrl, request.sourceUrl)
        val vaultMatches = translatorController.liveVault.matchChapterPages(seriesKey, request.chapterInfo)
        val fromP = request.fromPage.coerceAtLeast(1)
        val toP = request.toPage.coerceAtLeast(fromP)
        val total = (toP - fromP + 1).coerceAtLeast(1)
        val chapterId = "ch_${UUID.randomUUID().toString().take(12)}"
        val cleanTitle = request.title.trim().ifBlank { "Manga Chapter" }.take(64)
        val langTag = when {
            chosenLangs.size >= 2 && chosenLangs.contains(MangaTargetLang.Romaji) -> {
                val main = chosenLangs.first { it != MangaTargetLang.Romaji }
                if (main == MangaTargetLang.English) "EN+Romaji" else "VI+Romaji"
            }
            primaryLang == MangaTargetLang.English -> "EN"
            primaryLang == MangaTargetLang.Romaji -> "Romaji"
            else -> "Dịch"
        }
        val tabTitle = "[$langTag $fromP–$toP] $cleanTitle"
        val qItems = synchronized(queueLock) { taskQueue.map { QueuedBatchSummary(it.id, it.summaryTitle, it.summaryDetail) } }

        _progress.value = BatchTranslateProgress(
            active = true,
            paused = false,
            chapterId = chapterId,
            title = cleanTitle,
            groupName = request.targetGroupName,
            completed = 0,
            total = total,
            currentPage = fromP,
            estimatedRemainingMs = total * DEFAULT_AVG_PAGE_MS,
            avgPageMs = DEFAULT_AVG_PAGE_MS,
            queuedCount = qItems.size,
            queuedItems = qItems,
        )

        run {
            var completedCount = 0
            try {
                val initialLayerList = chosenLangs.map { it.code }

                chapterStore.createChapter(
                    chapterId = chapterId,
                    title = cleanTitle,
                    sourceUrl = request.sourceUrl,
                    targetLang = initialLayerList.first(),
                    fromPage = fromP,
                    toPage = toP,
                    totalTarget = total,
                    totalSourcePages = request.chapterInfo.totalPages.coerceAtLeast(toP),
                    sourceImageUrls = request.chapterInfo.images.filter { it.isNotBlank() },
                    initialLayers = initialLayerList,
                    sourceSavedTabId = request.sourceSavedTabId.orEmpty(),
                )

                val chapterUrl = TranslatedChapterStore.chapterUrl(chapterId)
                val savedTab = if (request.placeNextToSource) {
                    tabGroupRepository.savePageAdjacentToSource(
                        url = chapterUrl,
                        title = tabTitle,
                        targetGroupId = request.targetGroupId,
                        sourceSavedTabId = request.sourceSavedTabId,
                        sourceUrl = request.sourceUrl,
                    )
                } else {
                    tabGroupRepository.savePageToGroups(
                        url = chapterUrl,
                        title = tabTitle,
                        liveTabId = null,
                        selectedGroupIds = setOf(request.targetGroupId),
                        liveBitmap = null,
                        pinCurrentView = false,
                    )
                }

                var firstCoverSaved = false
                fun pinCoverIfNeeded(coverBytes: ByteArray) {
                    if (firstCoverSaved || coverBytes.isEmpty()) return
                    firstCoverSaved = true
                    val coverBmp = BitmapFactory.decodeByteArray(coverBytes, 0, coverBytes.size)
                    if (coverBmp != null) {
                        scope.launch { tabGroupRepository.pinViewportPreview(savedTab.id, coverBmp) }
                    }
                }

                withContext(Dispatchers.Main) {
                    MangaBatchTranslateService.startSafely(context)
                }

                // First pass: immediately copy every page in [fromP..toP] that is already fully translated in liveVault
                val reusedPages = HashSet<Int>()
                for (pageNum in fromP..toP) {
                    val vp = vaultMatches[pageNum] ?: continue
                    val hasAll = chosenLangs.all { l -> vp.layerFiles.containsKey(l.code) }
                    if (!hasAll) continue
                    val layerMap = LinkedHashMap<String, ByteArray>()
                    for ((lang, fName) in vp.layerFiles) {
                        translatorController.liveVault.readFileBytes(seriesKey, fName)?.let { layerMap[lang] = it }
                    }
                    if (!chosenLangs.all { l -> layerMap.containsKey(l.code) }) continue
                    val origBytes = translatorController.liveVault.readFileBytes(seriesKey, vp.origFile)
                        ?: layerMap[primaryLang.code]
                        ?: continue
                    chapterStore.appendPageLayers(
                        chapterId = chapterId,
                        pageNumber = pageNum,
                        origWebp = origBytes,
                        layerWebps = layerMap,
                        width = vp.width,
                        height = vp.height,
                    )
                    pinCoverIfNeeded(layerMap[primaryLang.code] ?: layerMap.values.first())
                    reusedPages.add(pageNum)
                    completedCount++
                    Log.i(TAG, "REUSED_LIVE page=$pageNum langs=${layerMap.keys} (0 re-translation)")
                }
                if (reusedPages.isNotEmpty()) {
                    _progress.value = _progress.value.copy(completed = completedCount)
                }

                // Second pass: translate remaining pages (reusing vault orig/layers when partially present!)
                var rollingAvgMs = if (chosenLangs == listOf(MangaTargetLang.Romaji)) 2_500L else DEFAULT_AVG_PAGE_MS
                var nextHtmlUrl: String? = request.sourceUrl
                var freshlyTranslated = 0

                for (pageNum in fromP..toP) {
                    if (pageNum in reusedPages) continue
                    while (pausedFlag.get()) {
                        delay(350)
                    }

                    val remaining = (total - completedCount).coerceAtLeast(1)
                    _progress.value = _progress.value.copy(
                        currentPage = pageNum,
                        estimatedRemainingMs = rollingAvgMs * remaining,
                        avgPageMs = rollingAvgMs,
                    )

                    val pageStart = System.currentTimeMillis()
                    val vp = vaultMatches[pageNum]
                    val cachedOrigBytes = vp?.let { translatorController.liveVault.readFileBytes(seriesKey, it.origFile) }
                    val existingLayerMap = LinkedHashMap<String, ByteArray>()
                    if (vp != null) {
                        for ((lang, fName) in vp.layerFiles) {
                            translatorController.liveVault.readFileBytes(seriesKey, fName)?.let { existingLayerMap[lang] = it }
                        }
                    }

                    val imgUrl: String?
                    val refererUrl: String
                    val bmp = if (cachedOrigBytes != null) {
                        imgUrl = vp.imageKey
                        refererUrl = vp.referer.ifBlank { request.sourceUrl }
                        BitmapFactory.decodeByteArray(cachedOrigBytes, 0, cachedOrigBytes.size)
                    } else if (request.chapterInfo.images.size >= pageNum && request.chapterInfo.mode == "multi_img") {
                        imgUrl = request.chapterInfo.images[pageNum - 1]
                        refererUrl = request.sourceUrl
                        translatorController.fetchImageBitmap(imgUrl, refererUrl)
                    } else if (pageNum == request.chapterInfo.currentPage && request.chapterInfo.images.isNotEmpty()) {
                        imgUrl = request.chapterInfo.images.first()
                        refererUrl = request.sourceUrl
                        nextHtmlUrl = request.chapterInfo.nextUrl.takeIf { it.isNotBlank() }
                        translatorController.fetchImageBitmap(imgUrl, refererUrl)
                    } else {
                        val candidatePageUrl = inferPageUrl(request.sourceUrl, request.chapterInfo.currentPage, pageNum)
                            ?: nextHtmlUrl
                        if (candidatePageUrl.isNullOrBlank()) {
                            Log.w(TAG, "Batch stopped early: no page URL for page $pageNum")
                            break
                        }
                        refererUrl = candidatePageUrl
                        val html = translatorController.fetchHtml(candidatePageUrl, request.sourceUrl)
                        if (html.isNullOrBlank()) {
                            Log.w(TAG, "Failed fetching HTML for page $pageNum: $candidatePageUrl")
                            nextHtmlUrl = null
                            continue
                        }
                        imgUrl = extractMainImageUrlFromHtml(html, candidatePageUrl)
                        nextHtmlUrl = extractNextPageUrlFromHtml(html, candidatePageUrl)
                        if (imgUrl.isNullOrBlank()) {
                            Log.w(TAG, "No manga image found for page $pageNum")
                            continue
                        }
                        translatorController.fetchImageBitmap(imgUrl, refererUrl)
                    }

                    if (bmp == null || imgUrl.isNullOrBlank()) {
                        Log.w(TAG, "Failed decoding bitmap for page $pageNum: $imgUrl")
                        continue
                    }

                    try {
                        val missingLangs = chosenLangs.filterNot { it.code in existingLayerMap }.ifEmpty { chosenLangs }
                        val res = translatorController.translateBitmapMultiLang(
                            bitmap = bmp,
                            imageKey = imgUrl,
                            referer = refererUrl,
                            s = effectiveSettings,
                            targetLangs = missingLangs,
                        )
                        val layerMap = LinkedHashMap<String, ByteArray>(existingLayerMap)
                        for (l in missingLangs) {
                            layerMap[l.code] = res.renderedByLang[l.code] ?: res.originalWebp
                        }
                        chapterStore.appendPageLayers(
                            chapterId = chapterId,
                            pageNumber = pageNum,
                            origWebp = cachedOrigBytes ?: res.originalWebp,
                            layerWebps = layerMap,
                            width = res.width,
                            height = res.height,
                        )
                        pinCoverIfNeeded(layerMap[primaryLang.code] ?: res.originalWebp)
                        completedCount++
                        freshlyTranslated++
                        val dt = (System.currentTimeMillis() - pageStart).coerceIn(800L, 120_000L)
                        rollingAvgMs = if (freshlyTranslated == 1) dt else ((rollingAvgMs * 0.55) + (dt * 0.45)).toLong()
                        val leftAfter = (total - completedCount).coerceAtLeast(0)
                        _progress.value = _progress.value.copy(
                            completed = completedCount,
                            estimatedRemainingMs = rollingAvgMs * leftAfter,
                            avgPageMs = rollingAvgMs,
                        )
                    } finally {
                        bmp.recycle()
                    }
                }

                chapterStore.markStatus(chapterId, "done")
                val ev = BatchCompletionEvent(chapterId, cleanTitle, request.targetGroupName, completedCount)
                _completionNotice.tryEmit(ev)
                withContext(Dispatchers.Main) {
                    MangaBatchTranslateService.notifyCompleted(
                        context = context,
                        chapterId = chapterId,
                        title = cleanTitle,
                        groupName = request.targetGroupName,
                        completedPages = completedCount,
                    )
                }
                Log.i(TAG, "Batch DONE chapter=$chapterId pages=$completedCount/$total (reused=${reusedPages.size}) group=${request.targetGroupName}")
            } catch (_: CancellationException) {
                chapterStore.markStatus(chapterId, "cancelled")
            } catch (e: Throwable) {
                Log.e(TAG, "Batch failed: ${e.message}", e)
                chapterStore.markStatus(chapterId, "error")
                _progress.value = _progress.value.copy(error = e.message ?: "Lỗi dịch hàng loạt")
            }
        }
    }

    /**
     * Continues translating additional pages (e.g. page 5..42) and appends them straight into
     * the existing offline chapter inside its Tab Group. Queues safely if another batch is active.
     */
    fun continueChapter(
        chapterId: String,
        fromPage: Int,
        toPage: Int,
        targetLangsOverride: List<MangaTargetLang>? = null,
    ): Int {
        val meta = chapterStore.loadMeta(chapterId) ?: return -1
        val task = QueuedBatchTask.ContinueChapter(
            id = "ct_${UUID.randomUUID().toString().take(10)}",
            chapterId = chapterId,
            title = meta.title,
            fromPage = fromPage,
            toPage = toPage,
            targetLangsOverride = targetLangsOverride,
            settingsSnapshot = settingsProvider(),
        )
        return enqueueTask(task)
    }

    private suspend fun runContinueChapterTask(
        chapterId: String,
        fromPage: Int,
        toPage: Int,
        targetLangsOverride: List<MangaTargetLang>?,
        baseSettings: BrowserSettings,
    ) {
        val meta = chapterStore.loadMeta(chapterId) ?: return
        val chosenLangs = targetLangsOverride?.distinct()?.takeIf { it.isNotEmpty() }
            ?: meta.availableLayers
                .filter { it != TranslatedChapterStore.LAYER_ORIG }
                .mapNotNull { code -> MangaTargetLang.entries.find { it.code == code } }
                .distinct()
                .ifEmpty {
                    listOf(MangaTargetLang.entries.find { it.code == meta.targetLang } ?: baseSettings.mangaTargetLang)
                }
        val primaryLang = chosenLangs.first()
        val effectiveSettings = baseSettings.copy(mangaTargetLang = primaryLang)
        val fromP = fromPage.coerceAtLeast(1)
        val toP = toPage.coerceAtLeast(fromP)
        val totalAdd = (toP - fromP + 1).coerceAtLeast(1)
        val defaultMs = if (chosenLangs == listOf(MangaTargetLang.Romaji)) 2_500L else DEFAULT_AVG_PAGE_MS
        val qItems = synchronized(queueLock) { taskQueue.map { QueuedBatchSummary(it.id, it.summaryTitle, it.summaryDetail) } }

        _progress.value = BatchTranslateProgress(
            active = true,
            paused = false,
            chapterId = chapterId,
            title = meta.title,
            groupName = "",
            completed = 0,
            total = totalAdd,
            currentPage = fromP,
            estimatedRemainingMs = totalAdd * defaultMs,
            avgPageMs = defaultMs,
            queuedCount = qItems.size,
            queuedItems = qItems,
        )

        run {
            var completedCount = 0
            try {
                chapterStore.markStatus(chapterId, "running")
                val newFrom = minOf(meta.fromPage, fromP)
                val newTo = maxOf(meta.toPage, toP)
                val newTotal = maxOf(meta.totalTarget, (meta.pages.map { it.pageNumber }.toSet() + (fromP..toP).toSet()).size)
                chapterStore.updateChapterLanguageAndRange(chapterId, primaryLang.code, newFrom, newTo, newTotal)
                withContext(Dispatchers.Main) { MangaBatchTranslateService.startSafely(context) }

                var rollingAvgMs = defaultMs
                var nextHtmlUrl: String? = meta.sourceUrl
                for (pageNum in fromP..toP) {
                    while (pausedFlag.get()) delay(350)
                    val remaining = (toP - pageNum + 1).coerceAtLeast(1)
                    _progress.value = _progress.value.copy(
                        currentPage = pageNum,
                        estimatedRemainingMs = rollingAvgMs * remaining,
                        avgPageMs = rollingAvgMs,
                    )
                    val pageStart = System.currentTimeMillis()
                    val imgUrl: String?
                    val refererUrl: String
                    if (meta.sourceImageUrls.size >= pageNum) {
                        imgUrl = meta.sourceImageUrls[pageNum - 1]
                        refererUrl = meta.sourceUrl
                    } else {
                        val candidate = inferPageUrl(meta.sourceUrl, meta.fromPage, pageNum) ?: nextHtmlUrl
                        if (candidate.isNullOrBlank()) break
                        refererUrl = candidate
                        val html = translatorController.fetchHtml(candidate, meta.sourceUrl) ?: continue
                        imgUrl = extractMainImageUrlFromHtml(html, candidate)
                        nextHtmlUrl = extractNextPageUrlFromHtml(html, candidate)
                    }
                    if (imgUrl.isNullOrBlank()) continue
                    val bmp = translatorController.fetchImageBitmap(imgUrl, refererUrl) ?: continue
                    try {
                        val res = translatorController.translateBitmapMultiLang(
                            bitmap = bmp,
                            imageKey = imgUrl,
                            referer = refererUrl,
                            s = effectiveSettings,
                            targetLangs = chosenLangs,
                        )
                        val layerMap = chosenLangs.associate { l ->
                            l.code to (res.renderedByLang[l.code] ?: res.originalWebp)
                        }
                        chapterStore.appendPageLayers(
                            chapterId = chapterId,
                            pageNumber = pageNum,
                            origWebp = res.originalWebp,
                            layerWebps = layerMap,
                            width = res.width,
                            height = res.height,
                        )
                        completedCount++
                        val dt = (System.currentTimeMillis() - pageStart).coerceIn(800L, 120_000L)
                        rollingAvgMs = if (completedCount == 1) dt else ((rollingAvgMs * 0.55) + (dt * 0.45)).toLong()
                        _progress.value = _progress.value.copy(
                            completed = completedCount,
                            estimatedRemainingMs = rollingAvgMs * (toP - pageNum).coerceAtLeast(0),
                            avgPageMs = rollingAvgMs,
                        )
                    } finally {
                        bmp.recycle()
                    }
                }
                chapterStore.markStatus(chapterId, "done")
                val ev = BatchCompletionEvent(chapterId, meta.title, "", completedCount)
                _completionNotice.tryEmit(ev)
                withContext(Dispatchers.Main) {
                    MangaBatchTranslateService.notifyCompleted(context, chapterId, meta.title, "Chapter", completedCount)
                }
                Log.i(TAG, "Continue DONE chapter=$chapterId added=$completedCount/$totalAdd langs=${chosenLangs.map { it.code }}")
            } catch (_: CancellationException) {
                chapterStore.markStatus(chapterId, "cancelled")
            } catch (e: Throwable) {
                Log.e(TAG, "Continue failed: ${e.message}", e)
                chapterStore.markStatus(chapterId, "error")
                _progress.value = _progress.value.copy(error = e.message ?: "Lỗi dịch tiếp")
            }
        }
    }

    /**
     * Non-destructively translates & ADDS one or more language layers directly from saved
     * `orig_XXXX.webp` pages WITHOUT deleting any existing language layer! Queues safely.
     */
    fun addLanguagesToChapter(
        chapterId: String,
        langs: List<MangaTargetLang>,
        switchPrimaryToFirst: Boolean = true,
    ): Int {
        val meta = chapterStore.loadMeta(chapterId) ?: return -1
        val chosenLangs = langs.distinct()
        if (meta.pages.isEmpty() || chosenLangs.isEmpty()) return -1
        val task = QueuedBatchTask.AddLanguages(
            id = "al_${UUID.randomUUID().toString().take(10)}",
            chapterId = chapterId,
            title = meta.title,
            langs = chosenLangs,
            switchPrimaryToFirst = switchPrimaryToFirst,
            settingsSnapshot = settingsProvider(),
        )
        return enqueueTask(task)
    }

    private suspend fun runAddLanguagesTask(
        chapterId: String,
        langs: List<MangaTargetLang>,
        switchPrimaryToFirst: Boolean,
        baseSettings: BrowserSettings,
    ) {
        val meta = chapterStore.loadMeta(chapterId) ?: return
        val chosenLangs = langs.distinct()
        if (meta.pages.isEmpty() || chosenLangs.isEmpty()) return

        val primaryLang = chosenLangs.first()
        val effectiveSettings = baseSettings.copy(mangaTargetLang = primaryLang)
        val total = meta.pages.size
        val defaultMs = if (chosenLangs == listOf(MangaTargetLang.Romaji)) 2_200L else DEFAULT_AVG_PAGE_MS
        val labelTag = chosenLangs.joinToString("+") { it.code.uppercase() }
        val qItems = synchronized(queueLock) { taskQueue.map { QueuedBatchSummary(it.id, it.summaryTitle, it.summaryDetail) } }

        _progress.value = BatchTranslateProgress(
            active = true,
            paused = false,
            chapterId = chapterId,
            title = meta.title,
            groupName = labelTag,
            completed = 0,
            total = total,
            currentPage = meta.pages.first().pageNumber,
            estimatedRemainingMs = total * defaultMs,
            avgPageMs = defaultMs,
            queuedCount = qItems.size,
            queuedItems = qItems,
        )

        run {
            var completedCount = 0
            try {
                chapterStore.markStatus(chapterId, "running")
                withContext(Dispatchers.Main) { MangaBatchTranslateService.startSafely(context) }

                var rollingAvgMs = defaultMs
                meta.pages.forEachIndexed { idx, page ->
                    while (pausedFlag.get()) delay(350)
                    _progress.value = _progress.value.copy(
                        currentPage = page.pageNumber,
                        estimatedRemainingMs = rollingAvgMs * (total - idx).coerceAtLeast(1),
                        avgPageMs = rollingAvgMs,
                    )
                    val pageStart = System.currentTimeMillis()
                    val origFile = chapterStore.pageFile(chapterId, page.origFile)
                    val bmp = BitmapFactory.decodeFile(origFile.absolutePath) ?: return@forEachIndexed
                    try {
                        val res = translatorController.translateBitmapMultiLang(
                            bitmap = bmp,
                            imageKey = "${chapterId}_p${page.pageNumber}_${chosenLangs.joinToString("_") { it.code }}",
                            referer = meta.sourceUrl,
                            s = effectiveSettings,
                            targetLangs = chosenLangs,
                        )
                        val layerMap = chosenLangs.associate { l ->
                            l.code to (res.renderedByLang[l.code] ?: res.originalWebp)
                        }
                        chapterStore.putPageLayers(
                            chapterId = chapterId,
                            pageNumber = page.pageNumber,
                            layerWebps = layerMap,
                        )
                        completedCount++
                        val dt = (System.currentTimeMillis() - pageStart).coerceIn(500L, 120_000L)
                        rollingAvgMs = if (completedCount == 1) dt else ((rollingAvgMs * 0.55) + (dt * 0.45)).toLong()
                        _progress.value = _progress.value.copy(
                            completed = completedCount,
                            estimatedRemainingMs = rollingAvgMs * (total - idx - 1).coerceAtLeast(0),
                            avgPageMs = rollingAvgMs,
                        )
                    } finally {
                        bmp.recycle()
                    }
                }
                if (switchPrimaryToFirst) {
                    val prevPrimary = meta.primaryLayer
                    val nextPrimary = primaryLang.code
                    val nextSecondary = if (meta.secondaryLayer == nextPrimary) prevPrimary else meta.secondaryLayer
                    chapterStore.setLayerPair(chapterId, nextPrimary, nextSecondary)
                }
                chapterStore.markStatus(chapterId, "done")
                val ev = BatchCompletionEvent(chapterId, meta.title, labelTag, completedCount)
                _completionNotice.tryEmit(ev)
                withContext(Dispatchers.Main) {
                    MangaBatchTranslateService.notifyCompleted(context, chapterId, meta.title, labelTag, completedCount)
                }
                Log.i(TAG, "AddLanguages DONE chapter=$chapterId langs=${chosenLangs.map { it.code }} pages=$completedCount/$total")
            } catch (_: CancellationException) {
                chapterStore.markStatus(chapterId, "cancelled")
            } catch (e: Throwable) {
                Log.e(TAG, "AddLanguages failed: ${e.message}", e)
                chapterStore.markStatus(chapterId, "error")
                _progress.value = _progress.value.copy(error = e.message ?: "Lỗi dịch thêm")
            }
        }
    }

    companion object {
        private const val TAG = "PrismMangaBatch"
        private const val DEFAULT_AVG_PAGE_MS = 16_000L

        internal fun inferPageUrl(sourceUrl: String, currentPage: Int, targetPage: Int): String? {
            if (targetPage == currentPage) return sourceUrl
            val clean = sourceUrl.substringBefore('#')
            // nhentai.net reader URL: https://nhentai.net/g/552244/1/
            val nhReader = Regex("""^(https?://[^/]*nhentai\.net/g/\d+/)(\d+)(/?)(\?.*)?$""", RegexOption.IGNORE_CASE)
                .matchEntire(clean)
            if (nhReader != null) {
                val prefix = nhReader.groupValues[1]
                val slash = nhReader.groupValues[3]
                val query = nhReader.groupValues[4]
                return "$prefix$targetPage$slash$query"
            }
            // nhentai.net gallery URL: https://nhentai.net/g/552244/
            val nhGallery = Regex("""^(https?://[^/]*nhentai\.net/g/\d+)/?(\?.*)?$""", RegexOption.IGNORE_CASE)
                .matchEntire(clean)
            if (nhGallery != null) {
                return "${nhGallery.groupValues[1]}/$targetPage/${nhGallery.groupValues[2]}"
            }
            val m = Regex("""^(.*?(?:/page/|/p/|page[-_]?))(\d+)(\.(?:html?|php|aspx)|/)?(\?.*)?$""", RegexOption.IGNORE_CASE)
                .matchEntire(clean)
            if (m != null) {
                val prefix = m.groupValues[1]
                val suffix = m.groupValues[3]
                val query = m.groupValues[4]
                return "$prefix$targetPage$suffix$query"
            }
            return null
        }

        internal fun extractMainImageUrlFromHtml(html: String, baseUrl: String): String? {
            val imgRegex = Regex("""<img\b[^>]*>""", RegexOption.IGNORE_CASE)
            val srcRegex = Regex("""\b(?:src|data-src|data-original)\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            var bestUrl: String? = null
            var bestScore = Int.MIN_VALUE
            for (tag in imgRegex.findAll(html)) {
                val rawTag = tag.value
                val srcMatch = srcRegex.find(rawTag) ?: continue
                val rawSrc = srcMatch.groupValues[1].trim()
                if (rawSrc.isEmpty() || rawSrc.startsWith("data:")) continue
                var score = 100
                val low = rawTag.lowercase()
                if (low.contains("manga") || low.contains("page") || low.contains("comic") || low.contains("reader")) score += 500
                if (low.contains("logo") || low.contains("avatar") || low.contains("icon") || low.contains("thumb") || low.contains("banner")) score -= 400
                if (score > bestScore) {
                    bestScore = score
                    bestUrl = resolveUrl(baseUrl, rawSrc)
                }
            }
            return bestUrl
        }

        internal fun extractNextPageUrlFromHtml(html: String, baseUrl: String): String? {
            val relNext = Regex("""<(?:a|link)\b[^>]*rel\s*=\s*["']next["'][^>]*href\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                .find(html)
                ?: Regex("""<(?:a|link)\b[^>]*href\s*=\s*["']([^"']+)["'][^>]*rel\s*=\s*["']next["']""", RegexOption.IGNORE_CASE)
                    .find(html)
                ?: Regex("""<a\b[^>]*class\s*=\s*["'][^"']*\bnext\b[^"']*["'][^>]*href\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                    .find(html)
                ?: Regex("""<a\b[^>]*href\s*=\s*["']([^"']+)["'][^>]*class\s*=\s*["'][^"']*\bnext\b[^"']*["']""", RegexOption.IGNORE_CASE)
                    .find(html)
            if (relNext != null) return resolveUrl(baseUrl, relNext.groupValues[1])
            return null
        }

        private fun resolveUrl(baseUrl: String, relative: String): String? = runCatching {
            URI(baseUrl).resolve(relative).toString()
        }.getOrNull()
    }
}
