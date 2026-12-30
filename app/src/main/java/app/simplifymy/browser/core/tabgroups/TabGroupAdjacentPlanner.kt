package app.simplifymy.browser.core.tabgroups

import app.simplifymy.browser.core.database.SavedTabInGroup
import app.simplifymy.browser.core.database.TabGroupSortMode
import app.simplifymy.browser.core.manga.MangaStoryContext
import app.simplifymy.browser.core.manga.TranslatedChapterStore
import java.net.URI

data class MembershipOrderUpdate(
    val savedTabId: String,
    val position: Int,
    val addedToGroupAt: Long,
    val isNew: Boolean,
)

/**
 * Pure Kotlin planner for placing or re-aligning a translated tab strictly adjacent to its source
 * tab across `ADDED_ASC`, `ADDED_DESC`, and `MANUAL` sort modes — even when hundreds of imported
 * Chrome/Edge tabs share identical `addedToGroupAt` timestamps.
 */
object TabGroupAdjacentPlanner {

    private val HITOMI_READER_REGEX = Regex("/reader/(\\d+)\\.html", RegexOption.IGNORE_CASE)
    private val HITOMI_GALLERY_ID_REGEX = Regex("/galleries/(\\d+)\\.html", RegexOption.IGNORE_CASE)
    private val HITOMI_SLUG_ID_REGEX = Regex("/(?:doujinshi|manga|cg|gamecg|imageset)/[^?#]*-(\\d+)\\.html", RegexOption.IGNORE_CASE)
    private val NHENTAI_REGEX = Regex("/g/(\\d+)(?:/\\d+)?/?(?:$|[?#])", RegexOption.IGNORE_CASE)
    private val PIXIV_REGEX = Regex("/artworks/(\\d+)", RegexOption.IGNORE_CASE)
    private val EHENTAI_REGEX = Regex("/g/(\\d+/[0-9a-fA-F]+)", RegexOption.IGNORE_CASE)
    private val MANGADEX_REGEX = Regex("/chapter/([0-9a-fA-F-]+)", RegexOption.IGNORE_CASE)
    private val LEADING_BRACKET_PREFIX_REGEX = Regex("^\\[[^\\]]+\\]\\s*")

    fun isPositionalSort(sortMode: TabGroupSortMode): Boolean = when (sortMode) {
        TabGroupSortMode.ADDED_ASC,
        TabGroupSortMode.ADDED_DESC,
        TabGroupSortMode.MANUAL,
        -> true
        else -> false
    }

    fun plan(
        members: List<SavedTabInGroup>,
        newSavedTabId: String,
        anchorSavedTabId: String,
        sortMode: TabGroupSortMode,
    ): List<MembershipOrderUpdate> {
        val remaining = members.filter { it.tab.id != newSavedTabId }
        val effectiveSort = if (isPositionalSort(sortMode)) sortMode else TabGroupSortMode.ADDED_ASC
        val visual = TabGroupSorter.sort(remaining, effectiveSort)
        val anchorIdx = visual.indexOfFirst { it.tab.id == anchorSavedTabId }
        if (anchorIdx < 0) return emptyList()

        val orderedIds = buildList(visual.size + 1) {
            for (i in 0..anchorIdx) add(visual[i].tab.id)
            add(newSavedTabId)
            for (i in (anchorIdx + 1) until visual.size) add(visual[i].tab.id)
        }
        val existingById = members.associateBy { it.tab.id }

        val updates = ArrayList<MembershipOrderUpdate>()
        when (effectiveSort) {
            TabGroupSortMode.ADDED_ASC -> {
                var prevTs = visual.first().addedToGroupAt
                orderedIds.forEachIndexed { idx, id ->
                    val targetTs = when {
                        idx == 0 -> prevTs
                        id == newSavedTabId -> prevTs + 1L
                        else -> maxOf(existingById[id]!!.addedToGroupAt, prevTs + 10L)
                    }
                    prevTs = targetTs
                    val existing = existingById[id]
                    if (existing == null) {
                        updates += MembershipOrderUpdate(id, idx, targetTs, isNew = true)
                    } else if (existing.position != idx || existing.addedToGroupAt != targetTs) {
                        updates += MembershipOrderUpdate(id, idx, targetTs, isNew = false)
                    }
                }
            }
            TabGroupSortMode.ADDED_DESC -> {
                var prevTs = visual.first().addedToGroupAt
                orderedIds.forEachIndexed { idx, id ->
                    val targetTs = when {
                        idx == 0 -> prevTs
                        id == newSavedTabId -> prevTs - 1L
                        else -> minOf(existingById[id]!!.addedToGroupAt, prevTs - 10L)
                    }
                    prevTs = targetTs
                    val existing = existingById[id]
                    if (existing == null) {
                        updates += MembershipOrderUpdate(id, idx, targetTs, isNew = true)
                    } else if (existing.position != idx || existing.addedToGroupAt != targetTs) {
                        updates += MembershipOrderUpdate(id, idx, targetTs, isNew = false)
                    }
                }
            }
            TabGroupSortMode.MANUAL -> {
                val anchorTs = visual[anchorIdx].addedToGroupAt
                orderedIds.forEachIndexed { idx, id ->
                    val existing = existingById[id]
                    val targetTs = if (id == newSavedTabId) {
                        anchorTs + 1L
                    } else {
                        existing!!.addedToGroupAt
                    }
                    if (existing == null) {
                        updates += MembershipOrderUpdate(id, idx, targetTs, isNew = true)
                    } else if (existing.position != idx || existing.addedToGroupAt != targetTs) {
                        updates += MembershipOrderUpdate(id, idx, targetTs, isNew = false)
                    }
                }
            }
            else -> Unit
        }
        return updates
    }

    fun isAlreadyImmediatelyAdjacent(
        members: List<SavedTabInGroup>,
        targetSavedTabId: String,
        anchorSavedTabId: String,
        sortMode: TabGroupSortMode,
    ): Boolean {
        val visual = TabGroupSorter.sort(members, sortMode)
        val anchorIdx = visual.indexOfFirst { it.tab.id == anchorSavedTabId }
        val targetIdx = visual.indexOfFirst { it.tab.id == targetSavedTabId }
        return anchorIdx >= 0 && targetIdx == anchorIdx + 1
    }

    fun extractMangaGalleryKey(url: String): String? {
        if (url.isBlank()) return null
        val parsed = runCatching { URI(url.trim()) }.getOrNull()
        val host = (parsed?.host ?: return null).lowercase()
            .removePrefix("www.")
            .removePrefix("m.")
        val rawPath = parsed.rawPath ?: return null

        return when {
            host == "hitomi.la" || host.endsWith(".hitomi.la") -> {
                val id = HITOMI_READER_REGEX.find(rawPath)?.groupValues?.get(1)
                    ?: HITOMI_GALLERY_ID_REGEX.find(rawPath)?.groupValues?.get(1)
                    ?: HITOMI_SLUG_ID_REGEX.find(rawPath)?.groupValues?.get(1)
                id?.let { "hitomi:$it" }
            }
            host == "nhentai.net" || host == "nhentai.to" || host == "nhentai.xxx" || host == "nhentai.com" -> {
                NHENTAI_REGEX.find(rawPath)?.groupValues?.get(1)?.let { "nhentai:$it" }
            }
            host == "pixiv.net" || host.endsWith(".pixiv.net") -> {
                PIXIV_REGEX.find(rawPath)?.groupValues?.get(1)?.let { "pixiv:$it" }
            }
            host == "e-hentai.org" || host == "exhentai.org" -> {
                EHENTAI_REGEX.find(rawPath)?.groupValues?.get(1)?.lowercase()?.let { "eh:$it" }
            }
            host == "mangadex.org" || host.endsWith(".mangadex.org") -> {
                MANGADEX_REGEX.find(rawPath)?.groupValues?.get(1)?.lowercase()?.let { "md:$it" }
            }
            else -> null
        }
    }

    fun stripTranslatedTitlePrefix(title: String): String =
        title.trim().replace(LEADING_BRACKET_PREFIX_REGEX, "").trim()

    fun findAnchorTabId(
        groupTabs: List<SavedTabInGroup>,
        excludeSavedTabId: String?,
        sourceSavedTabId: String?,
        sourceUrl: String?,
        translatedTitle: String? = null,
    ): String? {
        val candidates = groupTabs.filter {
            it.tab.id != excludeSavedTabId && TranslatedChapterStore.extractChapterId(it.tab.url) == null
        }
        if (candidates.isEmpty()) return null

        // 1. Exact savedTabId match
        if (!sourceSavedTabId.isNullOrBlank()) {
            candidates.firstOrNull { it.tab.id == sourceSavedTabId }?.let { return it.tab.id }
        }

        val cleanSrc = sourceUrl?.trim().orEmpty()
        if (cleanSrc.isNotEmpty()) {
            // 2. Exact normalized URL match
            val norm = UrlNormalizer.normalize(cleanSrc)
            if (norm.isNotEmpty()) {
                candidates.firstOrNull { it.tab.normalizedUrl == norm }?.let { return it.tab.id }
            }

            // 3. Normalized URL stripping #fragment and ?query
            val baseSrc = cleanSrc.substringBefore('#').substringBefore('?')
            val baseNorm = UrlNormalizer.normalize(baseSrc)
            if (baseNorm.isNotEmpty()) {
                candidates.firstOrNull {
                    UrlNormalizer.normalize(it.tab.url.substringBefore('#').substringBefore('?')) == baseNorm
                }?.let { return it.tab.id }
            }

            // 4. Canonical manga gallery ID match (e.g. hitomi.la/doujinshi/...-4441238.html <-> /reader/4441238.html#3)
            val galleryKey = extractMangaGalleryKey(cleanSrc)
            if (galleryKey != null) {
                candidates.firstOrNull { extractMangaGalleryKey(it.tab.url) == galleryKey }?.let { return it.tab.id }
            }

            // 5. Series key match (cross-page reader URLs)
            val seriesKey = MangaStoryContext.deriveSeriesKey(cleanSrc, cleanSrc)
            if (seriesKey.isNotBlank()) {
                candidates.firstOrNull {
                    MangaStoryContext.deriveSeriesKey(it.tab.url, it.tab.url) == seriesKey
                }?.let { return it.tab.id }
            }
        }

        // 6. Clean title fallback (strips "[Dịch 1–42] " etc.)
        val cleanTitle = stripTranslatedTitlePrefix(translatedTitle.orEmpty())
        if (cleanTitle.length >= 6) {
            val lower = cleanTitle.lowercase()
            candidates.firstOrNull { it.tab.title.trim().equals(cleanTitle, ignoreCase = true) }?.let { return it.tab.id }
            candidates.firstOrNull {
                val ct = it.tab.title.trim().lowercase()
                ct.startsWith(lower) || ct.contains(lower)
            }?.let { return it.tab.id }
        }

        return null
    }
}
