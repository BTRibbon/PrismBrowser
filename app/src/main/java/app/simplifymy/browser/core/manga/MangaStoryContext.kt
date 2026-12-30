package app.simplifymy.browser.core.manga

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Persistent rolling cross-page story summary, character pronoun glossary & last-page dialogue lines
 * per manga series. Saved atomically as JSON under [storageDir] so story memory survives app restarts.
 */
class MangaStoryContext(
    private val storageDir: File? = null,
    private val maxSeries: Int = 20,
) {
    data class SeriesMemoryStats(
        val pageCount: Int,
        val glossaryCount: Int,
        val lastLineCount: Int,
    )

    private class SeriesState {
        val glossary = LinkedHashMap<String, String>()
        val recentSummaries = ArrayDeque<String>()
        val lastPageLines = ArrayDeque<String>()
        var updatedAtMs: Long = 0L
    }

    private val lock = Any()
    private val bySeries = object : LinkedHashMap<String, SeriesState>(maxSeries + 2, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SeriesState>?): Boolean =
            size > maxSeries
    }

    private fun getOrLoadLocked(seriesKey: String): SeriesState? {
        bySeries[seriesKey]?.let { return it }
        val file = seriesFile(seriesKey) ?: return null
        if (!file.exists()) return null
        val loaded = runCatching {
            val obj = JSONObject(file.readText(Charsets.UTF_8))
            SeriesState().apply {
                updatedAtMs = obj.optLong("updatedAtMs", 0L)
                val gObj = obj.optJSONObject("glossary")
                if (gObj != null) {
                    val keys = gObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next().trim()
                        val v = gObj.optString(k, "").trim()
                        if (k.isNotEmpty() && v.isNotEmpty()) glossary[k] = v
                    }
                }
                val sArr = obj.optJSONArray("recentSummaries")
                if (sArr != null) {
                    for (i in 0 until sArr.length()) {
                        val s = sArr.optString(i, "").trim()
                        if (s.isNotEmpty()) recentSummaries.addLast(s)
                    }
                }
                val lArr = obj.optJSONArray("lastPageLines")
                if (lArr != null) {
                    for (i in 0 until lArr.length()) {
                        val line = lArr.optString(i, "").trim()
                        if (line.isNotEmpty()) lastPageLines.addLast(line)
                    }
                }
                while (glossary.size > MAX_GLOSSARY_ENTRIES) {
                    val fk = glossary.keys.firstOrNull() ?: break
                    glossary.remove(fk)
                }
                while (recentSummaries.size > MAX_RECENT_SUMMARIES) recentSummaries.removeFirst()
                while (lastPageLines.size > MAX_LAST_PAGE_LINES) lastPageLines.removeFirst()
            }
        }.getOrNull() ?: return null
        bySeries[seriesKey] = loaded
        return loaded
    }

    private fun persistLocked(seriesKey: String, state: SeriesState) {
        val file = seriesFile(seriesKey) ?: return
        runCatching {
            file.parentFile?.mkdirs()
            val gObj = JSONObject()
            for ((k, v) in state.glossary) gObj.put(k, v)
            val sArr = JSONArray()
            for (s in state.recentSummaries) sArr.put(s)
            val lArr = JSONArray()
            for (line in state.lastPageLines) lArr.put(line)
            val payload = JSONObject()
                .put("seriesKey", seriesKey)
                .put("updatedAtMs", state.updatedAtMs)
                .put("glossary", gObj)
                .put("recentSummaries", sArr)
                .put("lastPageLines", lArr)
                .toString()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(payload, Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        }
    }

    private fun seriesFile(seriesKey: String): File? {
        val dir = storageDir ?: return null
        val digest = MessageDigest.getInstance("SHA-256").digest(seriesKey.toByteArray(Charsets.UTF_8))
        val hex = buildString(digest.size * 2) {
            for (b in digest) append(String.format("%02x", b))
        }
        return File(dir, "$hex.json")
    }

    fun buildContextPrompt(seriesKey: String): String {
        if (seriesKey.isBlank()) return ""
        synchronized(lock) {
            val state = getOrLoadLocked(seriesKey) ?: return ""
            if (state.glossary.isEmpty() && state.recentSummaries.isEmpty() && state.lastPageLines.isEmpty()) return ""
            return buildString {
                append("PREVIOUS PAGES CONTEXT (keep pronouns, character names & tone consistent):\n")
                if (state.glossary.isNotEmpty()) {
                    append("Characters / Glossary:\n")
                    state.glossary.entries.forEach { (jp, tr) ->
                        append("- ").append(jp).append(" => ").append(tr).append('\n')
                    }
                }
                if (state.recentSummaries.isNotEmpty()) {
                    append("Recent story:\n")
                    state.recentSummaries.forEachIndexed { idx, s ->
                        append("  ").append(idx + 1).append(". ").append(s).append('\n')
                    }
                }
                if (state.lastPageLines.isNotEmpty()) {
                    append("Previous page tail dialogue:\n")
                    state.lastPageLines.forEach { line ->
                        append("- ").append(line).append('\n')
                    }
                }
            }.trim()
        }
    }

    fun statsForSeries(seriesKey: String): SeriesMemoryStats {
        if (seriesKey.isBlank()) return latestSeriesStats()
        synchronized(lock) {
            val state = getOrLoadLocked(seriesKey) ?: return SeriesMemoryStats(0, 0, 0)
            return SeriesMemoryStats(
                pageCount = state.recentSummaries.size,
                glossaryCount = state.glossary.size,
                lastLineCount = state.lastPageLines.size,
            )
        }
    }

    fun latestSeriesStats(): SeriesMemoryStats {
        synchronized(lock) {
            val newestInMem = bySeries.values.maxByOrNull { it.updatedAtMs }
            if (newestInMem != null) {
                return SeriesMemoryStats(
                    pageCount = newestInMem.recentSummaries.size,
                    glossaryCount = newestInMem.glossary.size,
                    lastLineCount = newestInMem.lastPageLines.size,
                )
            }
            val dir = storageDir ?: return SeriesMemoryStats(0, 0, 0)
            val newestFile = runCatching {
                dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }
                    ?.maxByOrNull { it.lastModified() }
            }.getOrNull() ?: return SeriesMemoryStats(0, 0, 0)
            return runCatching {
                val obj = JSONObject(newestFile.readText(Charsets.UTF_8))
                SeriesMemoryStats(
                    pageCount = obj.optJSONArray("recentSummaries")?.length() ?: 0,
                    glossaryCount = obj.optJSONObject("glossary")?.length() ?: 0,
                    lastLineCount = obj.optJSONArray("lastPageLines")?.length() ?: 0,
                )
            }.getOrDefault(SeriesMemoryStats(0, 0, 0))
        }
    }

    fun recordUpdate(
        seriesKey: String,
        update: StoryContextUpdate?,
        translatedLines: List<String> = emptyList(),
    ) {
        if (seriesKey.isBlank()) return
        val cleanLines = translatedLines
            .map { it.replace('\n', ' ').trim() }
            .filter { it.isNotEmpty() }
            .takeLast(MAX_LAST_PAGE_LINES)
        if (update == null && cleanLines.isEmpty()) return
        synchronized(lock) {
            val state = getOrLoadLocked(seriesKey) ?: SeriesState().also { bySeries[seriesKey] = it }
            var changed = false
            if (update != null) {
                for ((k, v) in update.glossary) {
                    val ck = k.trim()
                    val cv = v.trim()
                    if (ck.isNotEmpty() && cv.isNotEmpty() && ck.length <= 12 && cv.length <= 48) {
                        state.glossary[ck] = cv
                        changed = true
                        while (state.glossary.size > MAX_GLOSSARY_ENTRIES) {
                            val firstKey = state.glossary.keys.firstOrNull() ?: break
                            state.glossary.remove(firstKey)
                        }
                    }
                }
                val sum = update.summary.trim()
                if (sum.isNotEmpty() && state.recentSummaries.lastOrNull() != sum) {
                    state.recentSummaries.addLast(sum)
                    changed = true
                    while (state.recentSummaries.size > MAX_RECENT_SUMMARIES) {
                        state.recentSummaries.removeFirst()
                    }
                }
            }
            if (cleanLines.isNotEmpty()) {
                state.lastPageLines.clear()
                cleanLines.forEach { state.lastPageLines.addLast(it) }
                changed = true
            }
            if (changed) {
                state.updatedAtMs = System.currentTimeMillis()
                persistLocked(seriesKey, state)
            }
        }
    }

    fun clearSeries(seriesKey: String) {
        if (seriesKey.isBlank()) return
        synchronized(lock) {
            bySeries.remove(seriesKey)
            runCatching { seriesFile(seriesKey)?.delete() }
        }
    }

    fun clear() {
        synchronized(lock) {
            bySeries.clear()
            runCatching {
                storageDir?.listFiles { f -> f.isFile && (f.name.endsWith(".json") || f.name.endsWith(".json.tmp")) }
                    ?.forEach { it.delete() }
            }
        }
    }

    companion object {
        const val MAX_GLOSSARY_ENTRIES = 40
        const val MAX_RECENT_SUMMARIES = 8
        const val MAX_LAST_PAGE_LINES = 5

        /**
         * Derives a stable series key from a page/image URL by removing hash fragments,
         * query page parameters, and trailing page numbers so consecutive pages share context.
         */
        fun deriveSeriesKey(referer: String?, imageKey: String): String {
            val raw = referer?.takeIf { it.isNotBlank() } ?: imageKey
            val noHash = raw.substringBefore('#')
            val noQuery = noHash.substringBefore('?')
            val stripped = noQuery
                .replace(Regex("/page[-_]?\\d+\\.(html?|php|aspx)$", RegexOption.IGNORE_CASE), "")
                .replace(Regex("/(chapter|ch|ep|p|page)/\\d+.*$", RegexOption.IGNORE_CASE), "/$1")
                .replace(Regex("/\\d{1,5}\\.(jpg|jpeg|png|webp|gif|html?)$", RegexOption.IGNORE_CASE), "")
                .replace(Regex("[-_]\\d{1,4}\\.(jpg|jpeg|png|webp)$", RegexOption.IGNORE_CASE), "")
                .trimEnd('/')
            return stripped.ifBlank { noQuery }
        }
    }
}
