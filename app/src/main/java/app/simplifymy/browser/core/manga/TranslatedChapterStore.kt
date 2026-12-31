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
    val layers: Map<String, String> = emptyMap(),
) {
    /** Returns the relative image filename for [layer], or null if that layer does not exist on this page. */
    fun fileForLayer(layer: String): String? = layers[layer] ?: when (layer) {
        TranslatedChapterStore.LAYER_ORIG -> origFile
        else -> null
    }
}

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
    val availableLayers: List<String> = emptyList(),
    val primaryLayer: String = targetLang,
    val secondaryLayer: String = TranslatedChapterStore.LAYER_ORIG,
    val sourceSavedTabId: String = "",
)

/**
 * Persistent disk vault for batch-translated manga chapters stored as Tab Group items.
 * Each chapter keeps original (`orig_XXXX.webp`) AND non-destructive per-language layers
 * (`vi_XXXX.webp`, `en_XXXX.webp`, `romaji_XXXX.webp`, plus legacy `tr_XXXX.webp` support)
 * under `filesDir/translated_chapters/<chapterId>/` so deleting the tab cleans 100% of disk data.
 */
class TranslatedChapterStore(private val rootDir: File) {

    constructor(context: Context) : this(File(context.filesDir, "translated_chapters"))

    private val lock = Any()
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version.asStateFlow()

    private fun chapterDir(chapterId: String): File = File(rootDir, sanitizeId(chapterId))
    private fun metaFile(chapterId: String): File = File(chapterDir(chapterId), "meta.json")

    private fun writeAtomic(target: File, bytes: ByteArray) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(target)) {
            target.writeBytes(bytes)
            tmp.delete()
        }
        target.setLastModified(System.currentTimeMillis())
    }

    private fun mergeAvailableLayers(existing: Collection<String>, added: Collection<String>): List<String> {
        val ordered = LinkedHashSet<String>()
        ordered.add(LAYER_ORIG)
        existing.forEach { if (it.isNotBlank()) ordered.add(it) }
        added.forEach { if (it.isNotBlank()) ordered.add(it) }
        return ordered.toList()
    }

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
        initialLayers: List<String> = listOf(targetLang),
        sourceSavedTabId: String = "",
    ): TranslatedChapterMeta = synchronized(lock) {
        val dir = chapterDir(chapterId)
        dir.mkdirs()
        val normInitial = initialLayers.filter { it.isNotBlank() && it != LAYER_ORIG }.distinct()
            .ifEmpty { listOf(targetLang.ifBlank { LAYER_VI }) }
        val primary = normInitial.first()
        val meta = TranslatedChapterMeta(
            chapterId = chapterId,
            title = title,
            sourceUrl = sourceUrl,
            targetLang = primary,
            fromPage = fromPage,
            toPage = toPage,
            totalTarget = totalTarget,
            status = "running",
            showTranslatedFirst = true,
            createdAt = System.currentTimeMillis(),
            pages = emptyList(),
            totalSourcePages = totalSourcePages,
            sourceImageUrls = sourceImageUrls,
            availableLayers = mergeAvailableLayers(emptyList(), normInitial),
            primaryLayer = primary,
            secondaryLayer = LAYER_ORIG,
            sourceSavedTabId = sourceSavedTabId,
        )
        writeMetaLocked(meta)
        _version.value++
        meta
    }

    fun appendPageLayers(
        chapterId: String,
        pageNumber: Int,
        origWebp: ByteArray,
        layerWebps: Map<String, ByteArray>,
        width: Int,
        height: Int,
    ) = synchronized(lock) {
        val dir = chapterDir(chapterId)
        if (!dir.exists()) dir.mkdirs()
        val origName = "orig_%04d.webp".format(pageNumber)
        writeAtomic(File(dir, origName), origWebp)

        val current = readMetaLocked(chapterId) ?: return@synchronized
        val prevPage = current.pages.firstOrNull { it.pageNumber == pageNumber }
        val mergedLayers = LinkedHashMap<String, String>()
        mergedLayers[LAYER_ORIG] = origName
        prevPage?.layers?.forEach { (k, v) -> if (k != LAYER_ORIG && v.isNotBlank()) mergedLayers[k] = v }

        for ((lang, bytes) in layerWebps) {
            if (lang.isBlank() || lang == LAYER_ORIG) continue
            val fileName = "${sanitizeId(lang)}_%04d.webp".format(pageNumber)
            writeAtomic(File(dir, fileName), bytes)
            mergedLayers[lang] = fileName
        }

        val fallbackTransName = mergedLayers[current.primaryLayer]
            ?: mergedLayers.entries.firstOrNull { it.key != LAYER_ORIG }?.value
            ?: origName
        val newPage = TranslatedChapterPage(
            pageNumber = pageNumber,
            origFile = origName,
            transFile = fallbackTransName,
            width = width,
            height = height,
            layers = mergedLayers,
        )
        val mergedPages = (current.pages.filterNot { it.pageNumber == pageNumber } + newPage)
            .sortedBy { it.pageNumber }
        val nextAvail = mergeAvailableLayers(current.availableLayers, mergedLayers.keys)
        writeMetaLocked(
            current.copy(
                pages = mergedPages,
                availableLayers = nextAvail,
            ),
        )
        _version.value++
    }

    fun putPageLayers(
        chapterId: String,
        pageNumber: Int,
        layerWebps: Map<String, ByteArray>,
    ) = synchronized(lock) {
        val dir = chapterDir(chapterId)
        if (!dir.exists()) return@synchronized
        val current = readMetaLocked(chapterId) ?: return@synchronized
        val prevPage = current.pages.firstOrNull { it.pageNumber == pageNumber } ?: return@synchronized
        val mergedLayers = LinkedHashMap<String, String>()
        mergedLayers[LAYER_ORIG] = prevPage.origFile
        prevPage.layers.forEach { (k, v) -> if (k != LAYER_ORIG && v.isNotBlank()) mergedLayers[k] = v }

        for ((lang, bytes) in layerWebps) {
            if (lang.isBlank() || lang == LAYER_ORIG) continue
            val fileName = "${sanitizeId(lang)}_%04d.webp".format(pageNumber)
            writeAtomic(File(dir, fileName), bytes)
            mergedLayers[lang] = fileName
        }

        val primaryFile = mergedLayers[current.primaryLayer] ?: prevPage.transFile
        val updatedPage = prevPage.copy(transFile = primaryFile, layers = mergedLayers)
        val mergedPages = (current.pages.filterNot { it.pageNumber == pageNumber } + updatedPage)
            .sortedBy { it.pageNumber }
        val nextAvail = mergeAvailableLayers(current.availableLayers, mergedLayers.keys)
        writeMetaLocked(
            current.copy(
                pages = mergedPages,
                availableLayers = nextAvail,
            ),
        )
        _version.value++
    }

    fun setLayerPair(
        chapterId: String,
        primaryLayer: String,
        secondaryLayer: String,
    ) = synchronized(lock) {
        val current = readMetaLocked(chapterId) ?: return@synchronized
        val pLayer = primaryLayer.ifBlank { current.primaryLayer }
        val sLayer = secondaryLayer.ifBlank { LAYER_ORIG }
        val updatedPages = current.pages.map { page ->
            val pf = page.fileForLayer(pLayer) ?: page.transFile
            page.copy(transFile = pf)
        }
        writeMetaLocked(
            current.copy(
                targetLang = if (pLayer != LAYER_ORIG) pLayer else current.targetLang,
                primaryLayer = pLayer,
                secondaryLayer = sLayer,
                showTranslatedFirst = true,
                pages = updatedPages,
            ),
        )
        _version.value++
    }

    fun replaceTranslatedPage(
        chapterId: String,
        pageNumber: Int,
        transWebp: ByteArray,
    ) = synchronized(lock) {
        val current = readMetaLocked(chapterId) ?: return@synchronized
        val layer = current.primaryLayer.takeIf { it.isNotBlank() && it != LAYER_ORIG } ?: current.targetLang
        putPageLayers(chapterId, pageNumber, mapOf(layer to transWebp))
    }

    fun updateChapterLanguageAndRange(
        chapterId: String,
        targetLang: String? = null,
        fromPage: Int? = null,
        toPage: Int? = null,
        totalTarget: Int? = null,
    ) = synchronized(lock) {
        val current = readMetaLocked(chapterId) ?: return@synchronized
        val nextAvail = if (targetLang != null && targetLang.isNotBlank()) {
            mergeAvailableLayers(current.availableLayers, listOf(targetLang))
        } else {
            current.availableLayers
        }
        writeMetaLocked(
            current.copy(
                targetLang = targetLang ?: current.targetLang,
                fromPage = fromPage ?: current.fromPage,
                toPage = toPage ?: current.toPage,
                totalTarget = totalTarget ?: current.totalTarget,
                availableLayers = nextAvail,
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
        val current = readMetaLocked(chapterId)
        val layer = current?.targetLang?.takeIf { it.isNotBlank() && it != LAYER_ORIG } ?: LAYER_VI
        appendPageLayers(chapterId, pageNumber, origWebp, mapOf(layer to transWebp), width, height)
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

    fun getChapterDiskSizeBytes(chapterId: String): Long = chapterDiskSizeBytes(chapterId)

    fun hasLocalData(chapterId: String): Boolean = synchronized(lock) {
        val meta = readMetaLocked(chapterId) ?: return@synchronized false
        meta.pages.isNotEmpty()
    }

    fun getTotalDiskSizeBytes(): Long = synchronized(lock) {
        if (!rootDir.exists()) return@synchronized 0L
        rootDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    fun listChapterIds(): List<String> = synchronized(lock) {
        if (!rootDir.exists()) return@synchronized emptyList()
        rootDir.listFiles { f -> f.isDirectory && File(f, "meta.json").exists() }
            ?.map { it.name }
            .orEmpty()
    }

    fun exportChapterZipBytes(chapterId: String): ByteArray? = synchronized(lock) {
        val dir = chapterDir(chapterId)
        if (!dir.exists() || !File(dir, "meta.json").exists()) return@synchronized null
        return runCatching {
            val baos = java.io.ByteArrayOutputStream()
            java.util.zip.ZipOutputStream(baos.buffered()).use { zos ->
                dir.listFiles { f -> f.isFile && !f.name.endsWith(".tmp") }?.forEach { file ->
                    zos.putNextEntry(java.util.zip.ZipEntry(file.name))
                    file.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                }
            }
            baos.toByteArray()
        }.getOrNull()
    }

    fun importChapterZipBytes(chapterId: String, zipBytes: ByteArray): Boolean = synchronized(lock) {
        if (zipBytes.isEmpty()) return@synchronized false
        val targetDir = chapterDir(chapterId)
        val tmpDir = File(rootDir, "${sanitizeId(chapterId)}.tmp_import")
        return runCatching {
            if (tmpDir.exists()) tmpDir.deleteRecursively()
            tmpDir.mkdirs()
            val tmpCanonical = tmpDir.canonicalPath
            java.util.zip.ZipInputStream(zipBytes.inputStream()).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    if (!entry.isDirectory) {
                        val safeName = entry.name.substringAfterLast('/').substringAfterLast('\\')
                        if (safeName.isNotEmpty() && !safeName.contains("..")) {
                            val outFile = File(tmpDir, safeName)
                            if (outFile.canonicalPath.startsWith(tmpCanonical + File.separator)) {
                                outFile.outputStream().use { zis.copyTo(it) }
                            }
                        }
                    }
                    zis.closeEntry()
                }
            }
            if (!File(tmpDir, "meta.json").exists()) {
                tmpDir.deleteRecursively()
                return@synchronized false
            }
            if (targetDir.exists()) targetDir.deleteRecursively()
            if (!tmpDir.renameTo(targetDir)) {
                tmpDir.copyRecursively(targetDir, overwrite = true)
                tmpDir.deleteRecursively()
            }
            _version.value++
            true
        }.getOrElse {
            tmpDir.deleteRecursively()
            false
        }
    }

    private fun readMetaLocked(chapterId: String): TranslatedChapterMeta? {
        val f = metaFile(chapterId)
        if (!f.exists()) return null
        return runCatching {
            val obj = JSONObject(f.readText(Charsets.UTF_8))
            val targetLang = obj.optString("targetLang", LAYER_VI).ifBlank { LAYER_VI }
            val arr = obj.optJSONArray("pages") ?: JSONArray()
            val pages = ArrayList<TranslatedChapterPage>(arr.length())
            val seenLayers = LinkedHashSet<String>()
            seenLayers.add(LAYER_ORIG)
            for (i in 0 until arr.length()) {
                val p = arr.optJSONObject(i) ?: continue
                val origFile = p.optString("origFile")
                val transFile = p.optString("transFile")
                val layersMap = LinkedHashMap<String, String>()
                val lObj = p.optJSONObject("layers")
                if (lObj != null) {
                    val keys = lObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next().trim()
                        val v = lObj.optString(k, "").trim()
                        if (k.isNotEmpty() && v.isNotEmpty()) {
                            layersMap[k] = v
                            seenLayers.add(k)
                        }
                    }
                }
                if (origFile.isNotBlank() && LAYER_ORIG !in layersMap) {
                    layersMap[LAYER_ORIG] = origFile
                }
                // Legacy meta.json fallback: synthesize targetLang -> transFile
                if (transFile.isNotBlank() && layersMap.none { it.key != LAYER_ORIG }) {
                    layersMap[targetLang] = transFile
                    seenLayers.add(targetLang)
                }
                pages += TranslatedChapterPage(
                    pageNumber = p.optInt("pageNumber"),
                    origFile = origFile,
                    transFile = transFile,
                    width = p.optInt("width", 1000).coerceAtLeast(1),
                    height = p.optInt("height", 1400).coerceAtLeast(1),
                    layers = layersMap,
                )
            }
            val rawAvail = obj.optJSONArray("availableLayers")?.let { aArr ->
                List(aArr.length()) { idx -> aArr.optString(idx, "") }.filter { it.isNotBlank() }
            }.orEmpty()
            val avail = mergeAvailableLayers(rawAvail, seenLayers + listOf(targetLang))
            val primaryLayer = obj.optString("primaryLayer", targetLang).ifBlank { targetLang }
            val secondaryLayer = obj.optString("secondaryLayer", LAYER_ORIG).ifBlank { LAYER_ORIG }
            TranslatedChapterMeta(
                chapterId = obj.optString("chapterId", chapterId),
                title = obj.optString("title"),
                sourceUrl = obj.optString("sourceUrl"),
                targetLang = targetLang,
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
                availableLayers = avail,
                primaryLayer = primaryLayer,
                secondaryLayer = secondaryLayer,
                sourceSavedTabId = obj.optString("sourceSavedTabId", ""),
            )
        }.getOrNull()
    }

    private fun writeMetaLocked(meta: TranslatedChapterMeta) {
        val pagesArr = JSONArray()
        for (p in meta.pages) {
            val lObj = JSONObject()
            for ((k, v) in p.layers) lObj.put(k, v)
            pagesArr.put(
                JSONObject()
                    .put("pageNumber", p.pageNumber)
                    .put("origFile", p.origFile)
                    .put("transFile", p.transFile)
                    .put("width", p.width)
                    .put("height", p.height)
                    .put("layers", lObj),
            )
        }
        val srcUrlsArr = JSONArray()
        meta.sourceImageUrls.forEach { srcUrlsArr.put(it) }
        val availArr = JSONArray()
        mergeAvailableLayers(meta.availableLayers, emptyList()).forEach { availArr.put(it) }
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
            .put("availableLayers", availArr)
            .put("primaryLayer", meta.primaryLayer)
            .put("secondaryLayer", meta.secondaryLayer)
            .put("sourceSavedTabId", meta.sourceSavedTabId)
            .put("pages", pagesArr)
        val target = metaFile(meta.chapterId)
        writeAtomic(target, obj.toString().toByteArray(Charsets.UTF_8))
    }

    companion object {
        const val LAYER_ORIG = "orig"
        const val LAYER_VI = "vi"
        const val LAYER_EN = "en"
        const val LAYER_ROMAJI = "romaji"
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
