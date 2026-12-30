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
)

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
    private var batchJob: Job? = null

    fun isActive(): Boolean = _progress.value.active
    fun isPaused(): Boolean = pausedFlag.get()

    fun setPaused(paused: Boolean) {
        pausedFlag.set(paused)
        _progress.value = _progress.value.copy(paused = paused)
    }

    fun cancel() {
        val chId = _progress.value.chapterId
        pausedFlag.set(false)
        batchJob?.cancel()
        batchJob = null
        if (chId.isNotEmpty()) {
            chapterStore.markStatus(chId, "cancelled")
        }
        _progress.value = BatchTranslateProgress()
    }

    fun startBatch(request: BatchTranslateRequest) {
        batchJob?.cancel()
        pausedFlag.set(false)

        val baseSettings = settingsProvider()
        val chosenLangs = request.targetLangs
            .ifEmpty { listOf(request.targetLangOverride ?: baseSettings.mangaTargetLang) }
            .distinct()
        val primaryLang = chosenLangs.first()
        val effectiveSettings = baseSettings.copy(mangaTargetLang = primaryLang)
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
        )

        batchJob = scope.launch(Dispatchers.Default) {
            var completedCount = 0
            try {
                chapterStore.createChapter(
                    chapterId = chapterId,
                    title = cleanTitle,
                    sourceUrl = request.sourceUrl,
                    targetLang = primaryLang.code,
                    fromPage = fromP,
                    toPage = toP,
                    totalTarget = total,
                    totalSourcePages = request.chapterInfo.totalPages.coerceAtLeast(toP),
                    sourceImageUrls = request.chapterInfo.images.filter { it.isNotBlank() },
                    initialLayers = chosenLangs.map { it.code },
                )

                val chapterUrl = TranslatedChapterStore.chapterUrl(chapterId)
                val savedTab = tabGroupRepository.savePageToGroups(
                    url = chapterUrl,
                    title = tabTitle,
                    liveTabId = null,
                    selectedGroupIds = setOf(request.targetGroupId),
                    liveBitmap = null,
                    pinCurrentView = false,
                )

                withContext(Dispatchers.Main) {
                    MangaBatchTranslateService.startSafely(context)
                }

                // Resolve page image URLs sequentially (multi-img chapter OR HTML next-page crawl)
                var rollingAvgMs = DEFAULT_AVG_PAGE_MS
                var nextHtmlUrl: String? = request.sourceUrl
                var firstCoverSaved = false

                for (pageNum in fromP..toP) {
                    while (pausedFlag.get()) {
                        delay(350)
                    }

                    val remaining = (toP - pageNum + 1).coerceAtLeast(1)
                    _progress.value = _progress.value.copy(
                        currentPage = pageNum,
                        estimatedRemainingMs = rollingAvgMs * remaining,
                        avgPageMs = rollingAvgMs,
                    )

                    val pageStart = System.currentTimeMillis()
                    val imgUrl: String?
                    val refererUrl: String
                    if (request.chapterInfo.images.size >= pageNum && request.chapterInfo.mode == "multi_img") {
                        imgUrl = request.chapterInfo.images[pageNum - 1]
                        refererUrl = request.sourceUrl
                    } else if (pageNum == request.chapterInfo.currentPage && request.chapterInfo.images.isNotEmpty()) {
                        imgUrl = request.chapterInfo.images.first()
                        refererUrl = request.sourceUrl
                        nextHtmlUrl = request.chapterInfo.nextUrl.takeIf { it.isNotBlank() }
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
                    }

                    if (imgUrl.isNullOrBlank()) {
                        Log.w(TAG, "No manga image found for page $pageNum")
                        continue
                    }

                    val bmp = translatorController.fetchImageBitmap(imgUrl, refererUrl)
                    if (bmp == null) {
                        Log.w(TAG, "Failed decoding bitmap for page $pageNum: $imgUrl")
                        continue
                    }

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
                        if (!firstCoverSaved) {
                            firstCoverSaved = true
                            val coverBytes = layerMap[primaryLang.code] ?: res.originalWebp
                            val coverBmp = BitmapFactory.decodeByteArray(coverBytes, 0, coverBytes.size)
                            if (coverBmp != null) {
                                tabGroupRepository.pinViewportPreview(savedTab.id, coverBmp)
                                coverBmp.recycle()
                            }
                        }
                        completedCount++
                        val dt = (System.currentTimeMillis() - pageStart).coerceIn(2_000L, 120_000L)
                        rollingAvgMs = if (completedCount == 1) dt else ((rollingAvgMs * 0.55) + (dt * 0.45)).toLong()
                        val leftAfter = (toP - pageNum).coerceAtLeast(0)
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
                _progress.value = BatchTranslateProgress()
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
                Log.i(TAG, "Batch DONE chapter=$chapterId pages=$completedCount/$total group=${request.targetGroupName}")
            } catch (_: CancellationException) {
                chapterStore.markStatus(chapterId, "cancelled")
                _progress.value = BatchTranslateProgress()
            } catch (e: Throwable) {
                Log.e(TAG, "Batch failed: ${e.message}", e)
                chapterStore.markStatus(chapterId, "error")
                _progress.value = _progress.value.copy(active = false, error = e.message ?: "Lỗi dịch hàng loạt")
            }
        }
    }

    /**
     * Continues translating additional pages (e.g. page 5..42) and appends them straight into
     * the existing offline chapter inside its Tab Group.
     */
    fun continueChapter(
        chapterId: String,
        fromPage: Int,
        toPage: Int,
        targetLangsOverride: List<MangaTargetLang>? = null,
    ) {
        val meta = chapterStore.loadMeta(chapterId) ?: return
        batchJob?.cancel()
        pausedFlag.set(false)

        val baseSettings = settingsProvider()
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
        )

        batchJob = scope.launch(Dispatchers.Default) {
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
                _progress.value = BatchTranslateProgress()
                _completionNotice.tryEmit(ev)
                withContext(Dispatchers.Main) {
                    MangaBatchTranslateService.notifyCompleted(context, chapterId, meta.title, "Chapter", completedCount)
                }
                Log.i(TAG, "Continue DONE chapter=$chapterId added=$completedCount/$totalAdd langs=${chosenLangs.map { it.code }}")
            } catch (_: CancellationException) {
                chapterStore.markStatus(chapterId, "cancelled")
                _progress.value = BatchTranslateProgress()
            } catch (e: Throwable) {
                Log.e(TAG, "Continue failed: ${e.message}", e)
                chapterStore.markStatus(chapterId, "error")
                _progress.value = _progress.value.copy(active = false, error = e.message ?: "Lỗi dịch tiếp")
            }
        }
    }

    /**
     * Non-destructively translates & ADDS one or more language layers (e.g. `[English]`, `[Romaji]`,
     * or `[Vietnamese, Romaji]`) directly from saved `orig_XXXX.webp` pages WITHOUT deleting any
     * existing language layer!
     */
    fun addLanguagesToChapter(
        chapterId: String,
        langs: List<MangaTargetLang>,
        switchPrimaryToFirst: Boolean = true,
    ) {
        val meta = chapterStore.loadMeta(chapterId) ?: return
        val chosenLangs = langs.distinct()
        if (meta.pages.isEmpty() || chosenLangs.isEmpty()) return
        batchJob?.cancel()
        pausedFlag.set(false)

        val primaryLang = chosenLangs.first()
        val effectiveSettings = settingsProvider().copy(mangaTargetLang = primaryLang)
        val total = meta.pages.size
        val defaultMs = if (chosenLangs == listOf(MangaTargetLang.Romaji)) 2_200L else DEFAULT_AVG_PAGE_MS
        val labelTag = chosenLangs.joinToString("+") { it.code.uppercase() }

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
        )

        batchJob = scope.launch(Dispatchers.Default) {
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
                _progress.value = BatchTranslateProgress()
                _completionNotice.tryEmit(ev)
                withContext(Dispatchers.Main) {
                    MangaBatchTranslateService.notifyCompleted(context, chapterId, meta.title, labelTag, completedCount)
                }
                Log.i(TAG, "AddLanguages DONE chapter=$chapterId langs=${chosenLangs.map { it.code }} pages=$completedCount/$total")
            } catch (_: CancellationException) {
                chapterStore.markStatus(chapterId, "cancelled")
                _progress.value = BatchTranslateProgress()
            } catch (e: Throwable) {
                Log.e(TAG, "AddLanguages failed: ${e.message}", e)
                chapterStore.markStatus(chapterId, "error")
                _progress.value = _progress.value.copy(active = false, error = e.message ?: "Lỗi dịch thêm")
            }
        }
    }

    companion object {
        private const val TAG = "PrismMangaBatch"
        private const val DEFAULT_AVG_PAGE_MS = 16_000L

        internal fun inferPageUrl(sourceUrl: String, currentPage: Int, targetPage: Int): String? {
            if (targetPage == currentPage) return sourceUrl
            val m = Regex("""^(.*?(?:/page/|/p/|page[-_]?))(\d+)(\.(?:html?|php|aspx)|/)?(\?.*)?$""", RegexOption.IGNORE_CASE)
                .matchEntire(sourceUrl.substringBefore('#'))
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
            if (relNext != null) return resolveUrl(baseUrl, relNext.groupValues[1])
            return null
        }

        private fun resolveUrl(baseUrl: String, relative: String): String? = runCatching {
            URI(baseUrl).resolve(relative).toString()
        }.getOrNull()
    }
}
