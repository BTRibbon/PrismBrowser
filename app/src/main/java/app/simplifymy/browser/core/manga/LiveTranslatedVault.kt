package app.simplifymy.browser.core.manga

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

data class LiveVaultPage(
    val imageKey: String,
    val matchKey: String,
    val pageNumberHint: Int?,
    val referer: String,
    val width: Int,
    val height: Int,
    val origFile: String,
    val layerFiles: Map<String, String>,
    val updatedAtMs: Long,
)

/**
 * Disk-backed vault of recently live-translated manga pages so users can press 1 tap to:
 *  - "Đưa vào Nhóm & dịch tiếp" (reuses already-translated pages with 0 re-translation, translates the rest), OR
 *  - "Đưa hết vào Nhóm" (instant save of all live-translated pages, 0 OCR / 0 AI calls).
 *
 * Stored under `cacheDir/live_manga_vault`, bounded to [maxSeries] newest series so storage stays small.
 */
class LiveTranslatedVault(
    private val rootDir: File,
    private val maxSeries: Int = 4,
) {
    private val lock = Any()
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version.asStateFlow()

    private fun seriesDir(seriesKey: String): File = File(rootDir, sha256Hex(seriesKey).take(24))
    private fun indexFile(seriesKey: String): File = File(seriesDir(seriesKey), "index.json")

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

    fun recordPage(
        seriesKey: String,
        imageKey: String,
        referer: String?,
        langCode: String,
        origWebp: ByteArray,
        transWebp: ByteArray,
        width: Int,
        height: Int,
    ) {
        if (seriesKey.isBlank() || imageKey.isBlank() || langCode.isBlank()) return
        val matchKey = normalizeImageMatchKey(imageKey)
        val keyHash = sha256Hex(matchKey).take(16)
        val pageHint = extractPageNumberHint(referer, imageKey)
        val origName = "orig_$keyHash.webp"
        val layerName = "${sanitize(langCode)}_$keyHash.webp"

        synchronized(lock) {
            val dir = seriesDir(seriesKey)
            dir.mkdirs()
            val origFile = File(dir, origName)
            if (!origFile.exists() && origWebp.isNotEmpty()) {
                writeAtomic(origFile, origWebp)
            }
            if (transWebp.isNotEmpty()) {
                writeAtomic(File(dir, layerName), transWebp)
            }

            val existing = readIndexLocked(seriesKey).toMutableList()
            val prevIdx = existing.indexOfFirst { it.matchKey == matchKey }
            val now = System.currentTimeMillis()
            val mergedLayers = LinkedHashMap<String, String>()
            if (prevIdx >= 0) {
                mergedLayers.putAll(existing[prevIdx].layerFiles)
            }
            mergedLayers[langCode] = layerName
            val prevHint = if (prevIdx >= 0) existing[prevIdx].pageNumberHint else null
            val updated = LiveVaultPage(
                imageKey = imageKey,
                matchKey = matchKey,
                pageNumberHint = pageHint ?: prevHint,
                referer = referer?.takeIf { it.isNotBlank() } ?: if (prevIdx >= 0) existing[prevIdx].referer else "",
                width = width.coerceAtLeast(1),
                height = height.coerceAtLeast(1),
                origFile = origName,
                layerFiles = mergedLayers,
                updatedAtMs = now,
            )
            if (prevIdx >= 0) existing[prevIdx] = updated else existing.add(updated)
            writeIndexLocked(seriesKey, existing)
            evictOldSeriesLocked()
            _version.value++
        }
    }

    fun countSeriesPages(seriesKey: String): Int = synchronized(lock) {
        if (seriesKey.isBlank()) return@synchronized 0
        readIndexLocked(seriesKey).size
    }

    fun listSeriesPages(seriesKey: String): List<LiveVaultPage> = synchronized(lock) {
        if (seriesKey.isBlank()) return@synchronized emptyList()
        readIndexLocked(seriesKey).sortedWith(
            compareBy<LiveVaultPage> { it.pageNumberHint ?: Int.MAX_VALUE }
                .thenBy { it.updatedAtMs },
        )
    }

    fun readFileBytes(seriesKey: String, fileName: String): ByteArray? = synchronized(lock) {
        if (seriesKey.isBlank() || fileName.isBlank()) return@synchronized null
        val f = File(seriesDir(seriesKey), fileName)
        if (!f.exists() || !f.isFile) return@synchronized null
        runCatching { f.readBytes() }.getOrNull()
    }

    /**
     * Matches vaulted live-translated pages against [chapterInfo]'s ordered page URLs (1-indexed).
     * First matches by [normalizeImageMatchKey] (handles hitomi.la `.avif` vs `.webp` cross-CDN URLs),
     * then falls back to `pageNumberHint` for any remaining pages.
     */
    fun matchChapterPages(
        seriesKey: String,
        chapterInfo: MangaTranslatorController.ChapterInspectInfo,
    ): Map<Int, LiveVaultPage> {
        val vaulted = listSeriesPages(seriesKey)
        if (vaulted.isEmpty()) return emptyMap()
        val byMatch = vaulted.associateBy { it.matchKey }
        val matched = LinkedHashMap<Int, LiveVaultPage>()
        val usedMatchKeys = HashSet<String>()

        if (chapterInfo.images.isNotEmpty()) {
            chapterInfo.images.forEachIndexed { idx, imgUrl ->
                val pageNum = idx + 1
                val mk = normalizeImageMatchKey(imgUrl)
                val hit = byMatch[mk]
                if (hit != null) {
                    matched[pageNum] = hit
                    usedMatchKeys.add(hit.matchKey)
                }
            }
        }

        val maxPage = maxOf(chapterInfo.totalPages, chapterInfo.images.size, vaulted.size)
        for (vp in vaulted) {
            if (vp.matchKey in usedMatchKeys) continue
            val hint = vp.pageNumberHint
            if (hint != null && hint in 1..maxPage && hint !in matched) {
                matched[hint] = vp
                usedMatchKeys.add(vp.matchKey)
            }
        }
        // Final fallback: place any remaining unmatched vault page into the first free slot so count never under-reports!
        for (vp in vaulted) {
            if (vp.matchKey in usedMatchKeys) continue
            val freeSlot = (1..maxPage).firstOrNull { it !in matched } ?: break
            matched[freeSlot] = vp
            usedMatchKeys.add(vp.matchKey)
        }

        return matched.entries.sortedBy { it.key }.associateTo(LinkedHashMap()) { it.key to it.value }
    }

    fun clearSeries(seriesKey: String) = synchronized(lock) {
        if (seriesKey.isBlank()) return@synchronized
        runCatching { seriesDir(seriesKey).deleteRecursively() }
        _version.value++
    }

    fun clear() = synchronized(lock) {
        runCatching {
            if (rootDir.exists()) rootDir.deleteRecursively()
        }
        _version.value++
    }

    private fun evictOldSeriesLocked() {
        val dirs = rootDir.listFiles { f -> f.isDirectory } ?: return
        if (dirs.size <= maxSeries) return
        dirs.sortedByDescending { f ->
            val idx = File(f, "index.json")
            if (idx.exists()) idx.lastModified() else f.lastModified()
        }
            .drop(maxSeries)
            .forEach { old -> runCatching { old.deleteRecursively() } }
    }

    private fun readIndexLocked(seriesKey: String): List<LiveVaultPage> {
        val f = indexFile(seriesKey)
        if (!f.exists()) return emptyList()
        return runCatching {
            val obj = JSONObject(f.readText(Charsets.UTF_8))
            val arr = obj.optJSONArray("pages") ?: return emptyList()
            val out = ArrayList<LiveVaultPage>(arr.length())
            val dir = seriesDir(seriesKey)
            for (i in 0 until arr.length()) {
                val p = arr.optJSONObject(i) ?: continue
                val origFile = p.optString("origFile")
                val layersObj = p.optJSONObject("layerFiles") ?: JSONObject()
                val layers = LinkedHashMap<String, String>()
                val keys = layersObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next().trim()
                    val v = layersObj.optString(k, "").trim()
                    if (k.isNotEmpty() && v.isNotEmpty() && File(dir, v).exists()) {
                        layers[k] = v
                    }
                }
                if (layers.isEmpty()) continue
                val hintVal = if (p.has("pageNumberHint") && !p.isNull("pageNumberHint")) {
                    p.optInt("pageNumberHint").takeIf { it > 0 }
                } else null
                out += LiveVaultPage(
                    imageKey = p.optString("imageKey"),
                    matchKey = p.optString("matchKey"),
                    pageNumberHint = hintVal,
                    referer = p.optString("referer"),
                    width = p.optInt("width", 1000).coerceAtLeast(1),
                    height = p.optInt("height", 1400).coerceAtLeast(1),
                    origFile = origFile,
                    layerFiles = layers,
                    updatedAtMs = p.optLong("updatedAtMs", 0L),
                )
            }
            out
        }.getOrDefault(emptyList())
    }

    private fun writeIndexLocked(seriesKey: String, pages: List<LiveVaultPage>) {
        val arr = JSONArray()
        for (p in pages) {
            val lObj = JSONObject()
            for ((k, v) in p.layerFiles) lObj.put(k, v)
            val item = JSONObject()
                .put("imageKey", p.imageKey)
                .put("matchKey", p.matchKey)
                .put("referer", p.referer)
                .put("width", p.width)
                .put("height", p.height)
                .put("origFile", p.origFile)
                .put("layerFiles", lObj)
                .put("updatedAtMs", p.updatedAtMs)
            if (p.pageNumberHint != null) item.put("pageNumberHint", p.pageNumberHint)
            arr.put(item)
        }
        val payload = JSONObject()
            .put("seriesKey", seriesKey)
            .put("pages", arr)
            .toString()
        writeAtomic(indexFile(seriesKey), payload.toByteArray(Charsets.UTF_8))
    }

    companion object {
        private val IMAGE_EXT_REGEX = Regex("\\.(avif|webp|jpe?g|png|gif)$", RegexOption.IGNORE_CASE)
        private val HEX_HASH_REGEX = Regex("^[0-9a-f]{24,}$", RegexOption.IGNORE_CASE)
        private val HASH_PAGE_REGEX = Regex("#(\\d{1,4})(?:\\D|$)")
        private val PATH_PAGE_REGEX = Regex("(?:^|/)(?:page|p)[-_]?(\\d{1,4})(?:\\.(?:html?|php|aspx)|/|$)", RegexOption.IGNORE_CASE)
        private val IMG_NUM_REGEX = Regex("(?:page|p)?[-_]?(\\d{1,4})$", RegexOption.IGNORE_CASE)

        fun normalizeImageMatchKey(url: String): String {
            val noHash = url.substringBefore('#').substringBefore('?').trim()
            val pathPart = if (noHash.contains("://")) {
                val afterScheme = noHash.substringAfter("://")
                val slashIdx = afterScheme.indexOf('/')
                if (slashIdx >= 0) afterScheme.substring(slashIdx) else afterScheme
            } else {
                noHash
            }
            val withoutExt = pathPart.replace(IMAGE_EXT_REGEX, "")
            val stem = withoutExt.substringAfterLast('/')
            return if (HEX_HASH_REGEX.matches(stem)) stem.lowercase() else withoutExt.lowercase()
        }

        fun extractPageNumberHint(referer: String?, imageKey: String): Int? {
            val imgStem = imageKey.substringBefore('#').substringBefore('?').substringAfterLast('/').replace(IMAGE_EXT_REGEX, "")
            if (!HEX_HASH_REGEX.matches(imgStem)) {
                IMG_NUM_REGEX.find(imgStem)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }?.let { return it }
            }
            if (!referer.isNullOrBlank()) {
                HASH_PAGE_REGEX.find(referer)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }?.let { return it }
                PATH_PAGE_REGEX.find(referer.substringBefore('#').substringBefore('?'))?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }?.let { return it }
            }
            return null
        }

        private fun sha256Hex(raw: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
            return buildString(digest.size * 2) {
                for (b in digest) append(String.format("%02x", b))
            }
        }

        private fun sanitize(raw: String): String =
            raw.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(24)
    }
}
