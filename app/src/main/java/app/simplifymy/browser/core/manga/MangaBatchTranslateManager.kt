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
        val effectiveSettings = if (request.targetLangOverride != null) {
            baseSettings.copy(mangaTargetLang = request.targetLangOverride)
        } else {
            baseSettings
        }
        val fromP = request.fromPage.coerceAtLeast(1)
        val toP = request.toPage.coerceAtLeast(fromP)
        val total = (toP - fromP + 1).coerceAtLeast(1)
        val chapterId = "ch_${UUID.randomUUID().toString().take(12)}"
        val cleanTitle = request.title.trim().ifBlank { "Manga Chapter" }.take(64)
        val langTag = if (effectiveSettings.mangaTargetLang == MangaTargetLang.English) "EN" else "Dịch"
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
                    targetLang = effectiveSettings.mangaTargetLang.code,
                    fromPage = fromP,
                    toPage = toP,
                    totalTarget = total,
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
                        val res = translatorController.translateBitmapDirect(
                            bitmap = bmp,
                            imageKey = imgUrl,
                            referer = refererUrl,
                            s = effectiveSettings,
                        )
                        val transBytes = res.translatedWebp ?: res.originalWebp
                        chapterStore.appendPage(
                            chapterId = chapterId,
                            pageNumber = pageNum,
                            origWebp = res.originalWebp,
                            transWebp = transBytes,
                            width = res.width,
                            height = res.height,
                        )
                        if (!firstCoverSaved) {
                            firstCoverSaved = true
                            val coverBmp = BitmapFactory.decodeByteArray(transBytes, 0, transBytes.size)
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
