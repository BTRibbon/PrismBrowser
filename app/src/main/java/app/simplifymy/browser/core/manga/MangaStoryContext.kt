package app.simplifymy.browser.core.manga

/**
 * Rolling cross-page story summary & character pronoun glossary per manga series.
 * Keeps Vietnamese/English pronouns, character names, and tone consistent across pages.
 */
class MangaStoryContext(private val maxSeries: Int = 6) {

    private class SeriesState {
        val glossary = LinkedHashMap<String, String>()
        val recentSummaries = ArrayDeque<String>()
    }

    private val lock = Any()
    private val bySeries = object : LinkedHashMap<String, SeriesState>(maxSeries + 2, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SeriesState>?): Boolean =
            size > maxSeries
    }

    fun buildContextPrompt(seriesKey: String): String {
        if (seriesKey.isBlank()) return ""
        synchronized(lock) {
            val state = bySeries[seriesKey] ?: return ""
            if (state.glossary.isEmpty() && state.recentSummaries.isEmpty()) return ""
            return buildString {
                append("PREVIOUS PAGES CONTEXT (keep pronouns, character names & tone consistent):\n")
                if (state.glossary.isNotEmpty()) {
                    append("Characters / Glossary:\n")
                    state.glossary.entries.forEach { (jp, vi) ->
                        append("- ").append(jp).append(" => ").append(vi).append('\n')
                    }
                }
                if (state.recentSummaries.isNotEmpty()) {
                    append("Recent story:\n")
                    state.recentSummaries.forEachIndexed { idx, s ->
                        append("  ").append(idx + 1).append(". ").append(s).append('\n')
                    }
                }
            }.trim()
        }
    }

    fun recordUpdate(seriesKey: String, update: StoryContextUpdate?) {
        if (seriesKey.isBlank() || update == null) return
        synchronized(lock) {
            val state = bySeries.getOrPut(seriesKey) { SeriesState() }
            for ((k, v) in update.glossary) {
                val ck = k.trim()
                val cv = v.trim()
                if (ck.isNotEmpty() && cv.isNotEmpty() && ck.length <= 12 && cv.length <= 48) {
                    state.glossary[ck] = cv
                    while (state.glossary.size > MAX_GLOSSARY_ENTRIES) {
                        val firstKey = state.glossary.keys.firstOrNull() ?: break
                        state.glossary.remove(firstKey)
                    }
                }
            }
            val sum = update.summary.trim()
            if (sum.isNotEmpty()) {
                if (state.recentSummaries.lastOrNull() != sum) {
                    state.recentSummaries.addLast(sum)
                    while (state.recentSummaries.size > MAX_RECENT_SUMMARIES) {
                        state.recentSummaries.removeFirst()
                    }
                }
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            bySeries.clear()
        }
    }

    companion object {
        private const val MAX_GLOSSARY_ENTRIES = 24
        private const val MAX_RECENT_SUMMARIES = 3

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
