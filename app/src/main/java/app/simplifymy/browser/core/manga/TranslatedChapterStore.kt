package app.simplifymy.browser.core.manga

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class TranslatedChapterPage(
    val pageNumber: Int,
    val origFile: String,
    val transFile: String,
    val width: Int,
    val height: Int,
)

data class TranslatedChapterMeta(
    val chapterId: String,
    val title: String,
    val sourceUrl: String,
    val targetLang: String,
    val fromPage: Int,
    val toPage: Int,
    val totalTarget: Int,
    val status: String,
    val showTranslatedFirst: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
    val pages: List<TranslatedChapterPage> = emptyList(),
    val totalSourcePages: Int = 0,
    val sourceImageUrls: List<String> = emptyList(),
)

/**
 * Persistent disk vault for batch-translated manga chapters stored as Tab Group items.
 * Each chapter holds both original (`orig_XXXX.webp`) and translated (`tr_XXXX.webp`) pages
 * under `filesDir/translated_chapters/<chapterId>/` so deleting the tab cleans 100% of disk data.
 */
class TranslatedChapterStore(private val rootDir: File) {

    constructor(context: Context) : this(File(context.filesDir, "translated_chapters"))

    private val lock = Any()
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version.asStateFlow()

    private fun chapterDir(chapterId: String): File = File(rootDir, sanitizeId(chapterId))
    private fun metaFile(chapterId: String): File = File(chapterDir(chapterId), "meta.json")

    fun createChapter(
        chapterId: String,
        title: String,
        sourceUrl: String,
        targetLang: String,
        fromPage: Int,
        toPage: Int,
        totalTarget: Int,
        totalSourcePages: Int = 0,
        sourceImageUrls: List<String> = emptyList(),
    ): TranslatedChapterMeta = synchronized(lock) {
        val dir = chapterDir(chapterId)
        dir.mkdirs()
        val meta = TranslatedChapterMeta(
            chapterId = chapterId,
            title = title,
            sourceUrl = sourceUrl,
            targetLang = targetLang,
            fromPage = fromPage,
            toPage = toPage,
            totalTarget = totalTarget,
            status = "running",
            showTranslatedFirst = true,
            createdAt = System.currentTimeMillis(),
            pages = emptyList(),
            totalSourcePages = totalSourcePages,
            sourceImageUrls = sourceImageUrls,
        )
        writeMetaLocked(meta)
        _version.value++
        meta
    }

    fun replaceTranslatedPage(
        chapterId: String,
        pageNumber: Int,
        transWebp: ByteArray,
    ) = synchronized(lock) {
        val dir = chapterDir(chapterId)
        if (!dir.exists()) return@synchronized
        val current = readMetaLocked(chapterId) ?: return@synchronized
        val page = current.pages.firstOrNull { it.pageNumber == pageNumber } ?: return@synchronized
        val target = File(dir, page.transFile)
        val tmp = File(dir, "${page.transFile}.tmp")
        tmp.writeBytes(transWebp)
        if (!tmp.renameTo(target)) {
            target.writeBytes(transWebp)
            tmp.delete()
        }
        target.setLastModified(System.currentTimeMillis())
        _version.value++
    }

    fun updateChapterLanguageAndRange(
        chapterId: String,
        targetLang: String? = null,
        fromPage: Int? = null,
        toPage: Int? = null,
        totalTarget: Int? = null,
    ) = synchronized(lock) {
        val current = readMetaLocked(chapterId) ?: return@synchronized
        writeMetaLocked(
            current.copy(
                targetLang = targetLang ?: current.targetLang,
                fromPage = fromPage ?: current.fromPage,
                toPage = toPage ?: current.toPage,
                totalTarget = totalTarget ?: current.totalTarget,
            ),
        )
        _version.value++
    }

    fun appendPage(
        chapterId: String,
        pageNumber: Int,
        origWebp: ByteArray,
        transWebp: ByteArray,
        width: Int,
        height: Int,
    ) = synchronized(lock) {
        val dir = chapterDir(chapterId)
        if (!dir.exists()) dir.mkdirs()
        val origName = "orig_%04d.webp".format(pageNumber)
        val transName = "tr_%04d.webp".format(pageNumber)
        File(dir, origName).writeBytes(origWebp)
        File(dir, transName).writeBytes(transWebp)

        val current = readMetaLocked(chapterId) ?: return@synchronized
        val newPage = TranslatedChapterPage(pageNumber, origName, transName, width, height)
        val merged = (current.pages.filterNot { it.pageNumber == pageNumber } + newPage)
            .sortedBy { it.pageNumber }
        writeMetaLocked(current.copy(pages = merged))
        _version.value++
    }

    fun markStatus(chapterId: String, status: String) = synchronized(lock) {
        val current = readMetaLocked(chapterId) ?: return@synchronized
        writeMetaLocked(current.copy(status = status))
        _version.value++
    }

    fun setShowTranslatedFirst(chapterId: String, showTranslatedFirst: Boolean) = synchronized(lock) {
        val current = readMetaLocked(chapterId) ?: return@synchronized
        writeMetaLocked(current.copy(showTranslatedFirst = showTranslatedFirst))
        _version.value++
    }

    fun loadMeta(chapterId: String): TranslatedChapterMeta? = synchronized(lock) {
        readMetaLocked(chapterId)
    }

    fun pageFile(chapterId: String, fileName: String): File = File(chapterDir(chapterId), fileName)

    fun deleteChapter(chapterId: String): Boolean = synchronized(lock) {
        val dir = chapterDir(chapterId)
        if (!dir.exists()) return@synchronized false
        val deleted = dir.deleteRecursively()
        _version.value++
        deleted
    }

    fun deleteChaptersForUrls(urls: Collection<String>): Int {
        var count = 0
        for (url in urls) {
            val id = extractChapterId(url) ?: continue
            if (deleteChapter(id)) count++
        }
        return count
    }

    fun chapterDiskSizeBytes(chapterId: String): Long = synchronized(lock) {
        val dir = chapterDir(chapterId)
        if (!dir.exists()) return@synchronized 0L
        dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    private fun readMetaLocked(chapterId: String): TranslatedChapterMeta? {
        val f = metaFile(chapterId)
        if (!f.exists()) return null
        return runCatching {
            val obj = JSONObject(f.readText(Charsets.UTF_8))
            val arr = obj.optJSONArray("pages") ?: JSONArray()
            val pages = ArrayList<TranslatedChapterPage>(arr.length())
            for (i in 0 until arr.length()) {
                val p = arr.optJSONObject(i) ?: continue
                pages += TranslatedChapterPage(
                    pageNumber = p.optInt("pageNumber"),
                    origFile = p.optString("origFile"),
                    transFile = p.optString("transFile"),
                    width = p.optInt("width", 1000).coerceAtLeast(1),
                    height = p.optInt("height", 1400).coerceAtLeast(1),
                )
            }
            TranslatedChapterMeta(
                chapterId = obj.optString("chapterId", chapterId),
                title = obj.optString("title"),
                sourceUrl = obj.optString("sourceUrl"),
                targetLang = obj.optString("targetLang", "vi"),
                fromPage = obj.optInt("fromPage", 1),
                toPage = obj.optInt("toPage", 1),
                totalTarget = obj.optInt("totalTarget", 1),
                status = obj.optString("status", "done"),
                showTranslatedFirst = obj.optBoolean("showTranslatedFirst", true),
                createdAt = obj.optLong("createdAt", 0L),
                pages = pages,
                totalSourcePages = obj.optInt("totalSourcePages", 0),
                sourceImageUrls = obj.optJSONArray("sourceImageUrls")?.let { srcArr ->
                    List(srcArr.length()) { idx -> srcArr.optString(idx, "") }.filter { it.isNotBlank() }
                }.orEmpty(),
            )
        }.getOrNull()
    }

    private fun writeMetaLocked(meta: TranslatedChapterMeta) {
        val pagesArr = JSONArray()
        for (p in meta.pages) {
            pagesArr.put(
                JSONObject()
                    .put("pageNumber", p.pageNumber)
                    .put("origFile", p.origFile)
                    .put("transFile", p.transFile)
                    .put("width", p.width)
                    .put("height", p.height),
            )
        }
        val srcUrlsArr = JSONArray()
        meta.sourceImageUrls.forEach { srcUrlsArr.put(it) }
        val obj = JSONObject()
            .put("chapterId", meta.chapterId)
            .put("title", meta.title)
            .put("sourceUrl", meta.sourceUrl)
            .put("targetLang", meta.targetLang)
            .put("fromPage", meta.fromPage)
            .put("toPage", meta.toPage)
            .put("totalTarget", meta.totalTarget)
            .put("status", meta.status)
            .put("showTranslatedFirst", meta.showTranslatedFirst)
            .put("createdAt", meta.createdAt)
            .put("totalSourcePages", meta.totalSourcePages)
            .put("sourceImageUrls", srcUrlsArr)
            .put("pages", pagesArr)
        val target = metaFile(meta.chapterId)
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "meta.json.tmp")
        tmp.writeText(obj.toString(), Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            target.writeText(obj.toString(), Charsets.UTF_8)
            tmp.delete()
        }
    }

    companion object {
        const val CHAPTER_URL_PREFIX = "https://prism-manga.local/chapter/"

        fun chapterUrl(chapterId: String): String = "$CHAPTER_URL_PREFIX${sanitizeId(chapterId)}"

        fun extractChapterId(url: String): String? {
            if (!url.startsWith(CHAPTER_URL_PREFIX)) return null
            val rest = url.removePrefix(CHAPTER_URL_PREFIX).substringBefore('?').substringBefore('#').trim('/')
            return rest.takeIf { it.isNotEmpty() }?.let(::sanitizeId)
        }

        private fun sanitizeId(raw: String): String =
            raw.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(48)
    }
}
