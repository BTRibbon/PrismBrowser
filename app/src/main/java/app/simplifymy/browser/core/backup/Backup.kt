package app.simplifymy.browser.core.backup

import android.content.ContentResolver
import android.net.Uri
import app.simplifymy.browser.core.database.PreviewMode
import app.simplifymy.browser.core.database.SavedTabEntity
import app.simplifymy.browser.core.database.SpeedDialDao
import app.simplifymy.browser.core.database.TabGroupDao
import app.simplifymy.browser.core.database.TabGroupEntity
import app.simplifymy.browser.core.database.TabGroupMembershipEntity
import app.simplifymy.browser.core.previews.PermanentPreviewStore
import app.simplifymy.browser.core.settings.SettingsRepository
import app.simplifymy.browser.core.settings.SpeedDialStyle
import app.simplifymy.browser.core.tabgroups.UrlNormalizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import mozilla.components.concept.storage.BookmarksStorage
import mozilla.components.concept.storage.HistoryStorage
import mozilla.components.concept.storage.VisitType
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

private val WEB_URL = Regex("^https?://\\S", RegexOption.IGNORE_CASE)

data class BackupCounts(
    val tiles: Int = 0,
    val bookmarks: Int = 0,
    val groups: Int = 0,
    val savedTabs: Int = 0,
    val previews: Int = 0,
    val history: Int = 0,
)

class Backup(
    private val resolver: ContentResolver,
    private val speedDial: SpeedDialDao,
    private val bookmarks: BookmarksStorage,
    private val settings: SettingsRepository,
    private val tabGroupDao: TabGroupDao? = null,
    private val previewStore: PermanentPreviewStore? = null,
    private val historyStorage: HistoryStorage? = null,
) {

    /** Exports full browser state (JSON v2) without preview image binaries. */
    suspend fun export(uri: Uri): BackupCounts = exportFullJson(uri)

    suspend fun exportFullJson(uri: Uri): BackupCounts {
        val (json, counts) = buildFullBackupJson()
        withContext(Dispatchers.IO) {
            (resolver.openOutputStream(uri, "wt") ?: throw IOException("Cannot open $uri"))
                .bufferedWriter(Charsets.UTF_8)
                .use { it.write(json.toString(2)) }
        }
        return counts
    }

    /** Exports full browser state PLUS all permanent `.webp` tab previews in one `.zip` archive. */
    suspend fun exportFullZip(uri: Uri): BackupCounts {
        val (json, baseCounts) = buildFullBackupJson()
        val previewFiles = withContext(Dispatchers.IO) {
            previewStore?.listSavedPreviewFiles().orEmpty()
        }
        withContext(Dispatchers.IO) {
            val out = resolver.openOutputStream(uri, "wt") ?: throw IOException("Cannot open $uri")
            ZipOutputStream(out.buffered()).use { zip ->
                zip.putNextEntry(ZipEntry("backup.json"))
                zip.write(json.toString(2).toByteArray(Charsets.UTF_8))
                zip.closeEntry()

                previewFiles.forEach { file ->
                    zip.putNextEntry(ZipEntry("tab_previews/${file.name}"))
                    file.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
        }
        return baseCounts.copy(previews = previewFiles.size)
    }

    /**
     * Exports universal Netscape Bookmark HTML (`<!DOCTYPE NETSCAPE-Bookmark-file-1>`),
     * directly importable into Chrome, Edge, Firefox, Safari, Brave, and Vivaldi.
     */
    suspend fun exportNetscapeHtml(uri: Uri): BackupCounts {
        val tiles = speedDial.tiles().first().map { it.title to it.url }
        val marks = mobileBookmarks()
        val groupDao = tabGroupDao
        val groupFolders = if (groupDao != null) {
            val groups = groupDao.getAllGroups()
            groups.map { g ->
                val tabs = groupDao.getTabsInGroup(g.id).map { it.tab.title.ifBlank { it.tab.domain } to it.tab.url }
                g.name to tabs
            }
        } else {
            emptyList()
        }
        val html = buildNetscapeHtml(
            groupFolders = groupFolders,
            bookmarks = marks,
            speedDial = tiles,
        )
        withContext(Dispatchers.IO) {
            (resolver.openOutputStream(uri, "wt") ?: throw IOException("Cannot open $uri"))
                .bufferedWriter(Charsets.UTF_8)
                .use { it.write(html) }
        }
        return BackupCounts(
            tiles = tiles.size,
            bookmarks = marks.size,
            groups = groupFolders.size,
            savedTabs = groupFolders.sumOf { it.second.size },
        )
    }

    /** Auto-detects `.zip`, `.html` (Netscape), or `.json` (v1/v2 backup) and restores non-destructively. */
    suspend fun import(uri: Uri): BackupCounts {
        val rawBytes = withContext(Dispatchers.IO) {
            (resolver.openInputStream(uri) ?: throw IOException("Cannot open $uri")).use { it.readBytes() }
        }
        if (rawBytes.size >= 4 && rawBytes[0] == 0x50.toByte() && rawBytes[1] == 0x4B.toByte()) {
            return importZipBytes(rawBytes)
        }
        val text = rawBytes.toString(Charsets.UTF_8).trimStart('\uFEFF').trimStart()
        return if (text.startsWith("<") && (text.contains("<DL", ignoreCase = true) || text.contains("NETSCAPE-Bookmark", ignoreCase = true))) {
            importNetscapeHtmlText(text)
        } else {
            importJsonObject(JSONObject(text))
        }
    }

    private suspend fun importZipBytes(zipBytes: ByteArray): BackupCounts {
        var jsonText: String? = null
        var importedPreviews = 0
        withContext(Dispatchers.IO) {
            ZipInputStream(zipBytes.inputStream()).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    if (!entry.isDirectory) {
                        val name = entry.name.replace('\\', '/')
                        val baos = ByteArrayOutputStream()
                        zis.copyTo(baos)
                        val data = baos.toByteArray()
                        when {
                            name == "backup.json" || name.endsWith("/backup.json") -> {
                                jsonText = data.toString(Charsets.UTF_8)
                            }
                            name.startsWith("tab_previews/") && name.endsWith(".webp") -> {
                                if (previewStore?.importSavedPreviewBytes(name, data) == true) {
                                    importedPreviews++
                                }
                            }
                        }
                    }
                    zis.closeEntry()
                }
            }
        }
        val base = jsonText?.let { importJsonObject(JSONObject(it)) } ?: BackupCounts()
        return base.copy(previews = importedPreviews)
    }

    private suspend fun importNetscapeHtmlText(html: String): BackupCounts {
        val parsed = parseNetscapeHtml(html)
        val groupDao = tabGroupDao
        var importedGroups = 0
        var importedTabs = 0
        if (groupDao != null && parsed.folders.isNotEmpty()) {
            val existingGroups = groupDao.getAllGroups().associateBy { it.name.lowercase() }
            val existingTabs = groupDao.getAllSavedTabs().associateBy { it.normalizedUrl }.toMutableMap()
            var nextOrder = groupDao.nextGroupSortOrder()
            val newGroups = mutableListOf<TabGroupEntity>()
            val newTabs = mutableListOf<SavedTabEntity>()
            val newMemberships = mutableListOf<TabGroupMembershipEntity>()
            parsed.folders.forEach { (folderName, links) ->
                if (links.isEmpty()) return@forEach
                val group = existingGroups[folderName.lowercase()] ?: TabGroupEntity(
                    id = UUID.randomUUID().toString(),
                    name = folderName,
                    colorArgb = 0xFF6E8BFFL,
                    sortOrder = nextOrder++,
                ).also { newGroups.add(it) }
                importedGroups++
                var pos = 0
                links.forEach { (title, url) ->
                    val norm = UrlNormalizer.normalize(url)
                    if (norm.isEmpty()) return@forEach
                    val tab = existingTabs[norm] ?: SavedTabEntity(
                        id = UUID.randomUUID().toString(),
                        url = url,
                        normalizedUrl = norm,
                        title = title.ifBlank { UrlNormalizer.domainOf(url) },
                        domain = UrlNormalizer.domainOf(url),
                        previewKey = PermanentPreviewStore.previewKeyFor(norm),
                    ).also {
                        existingTabs[norm] = it
                        newTabs.add(it)
                    }
                    newMemberships.add(TabGroupMembershipEntity(group.id, tab.id, position = pos++))
                    importedTabs++
                }
            }
            if (newGroups.isNotEmpty()) groupDao.insertGroupsBatch(newGroups)
            if (newTabs.isNotEmpty()) groupDao.insertSavedTabsBatch(newTabs)
            if (newMemberships.isNotEmpty()) groupDao.insertMembershipsBatch(newMemberships)
        }
        val knownMarks = mobileBookmarks().map { it.second }.toSet()
        val newMarks = parsed.rootLinks.filter { (_, url) -> url !in knownMarks }
        newMarks.forEach { (title, url) -> bookmarks.addItem(MOBILE_BOOKMARKS, url, title, null) }
        return BackupCounts(
            bookmarks = newMarks.size,
            groups = importedGroups,
            savedTabs = importedTabs,
        )
    }

    private suspend fun buildFullBackupJson(): Pair<JSONObject, BackupCounts> {
        val current = settings.settings.first()
        val tiles = speedDial.tiles().first()
        val marks = mobileBookmarks()

        val groupsArr = JSONArray()
        val savedTabsArr = JSONArray()
        val membershipsArr = JSONArray()
        var groupCount = 0
        var savedTabCount = 0
        tabGroupDao?.let { dao ->
            val groups = dao.getAllGroups()
            val savedTabs = dao.getAllSavedTabs()
            val memberships = dao.observeAllMemberships().first()
            groupCount = groups.size
            savedTabCount = savedTabs.size
            groups.forEach { g ->
                groupsArr.put(
                    JSONObject()
                        .put("id", g.id)
                        .put("name", g.name)
                        .put("colorArgb", g.colorArgb)
                        .put("iconKey", g.iconKey)
                        .put("sortOrder", g.sortOrder)
                        .put("sortMode", g.sortMode)
                        .put("gridColumns", g.gridColumns)
                        .put("isPinned", g.isPinned)
                        .put("createdAt", g.createdAt)
                        .put("updatedAt", g.updatedAt),
                )
            }
            savedTabs.forEach { t ->
                savedTabsArr.put(
                    JSONObject()
                        .put("id", t.id)
                        .put("url", t.url)
                        .put("normalizedUrl", t.normalizedUrl)
                        .put("title", t.title)
                        .put("domain", t.domain)
                        .put("previewKey", t.previewKey)
                        .put("previewMode", t.previewMode)
                        .put("previewUpdatedAt", t.previewUpdatedAt)
                        .put("previewScrollY", t.previewScrollY.toDouble())
                        .put("addedAt", t.addedAt)
                        .put("lastVisitedAt", t.lastVisitedAt)
                        .put("visitCount", t.visitCount),
                )
            }
            memberships.forEach { m ->
                membershipsArr.put(
                    JSONObject()
                        .put("groupId", m.groupId)
                        .put("savedTabId", m.savedTabId)
                        .put("position", m.position)
                        .put("addedToGroupAt", m.addedToGroupAt),
                )
            }
        }

        val historyArr = JSONArray()
        var historyCount = 0
        historyStorage?.let { storage ->
            val visits = runCatching { storage.getVisitsPaginated(0, MAX_EXPORT_HISTORY) }.getOrDefault(emptyList())
            val seen = HashSet<String>()
            visits.forEach { v ->
                if (WEB_URL.containsMatchIn(v.url) && seen.add(v.url)) {
                    historyArr.put(
                        JSONObject()
                            .put(TITLE, v.title.orEmpty())
                            .put(URL, v.url)
                            .put("visitTime", v.visitTime),
                    )
                    historyCount++
                }
            }
        }

        val json = JSONObject()
            .put(VERSION, FORMAT_VERSION)
            .put("exportedAt", System.currentTimeMillis())
            .put(
                SPEED_DIAL,
                JSONObject()
                    .put(COLUMNS, current.speedDialColumns)
                    .put(TILE_STYLE, current.speedDialStyle.name)
                    .put(TILE_LIST, links(tiles.map { it.title to it.url })),
            )
            .put(BOOKMARKS, links(marks))
            .put(
                "settings",
                JSONObject()
                    .put("previewDefaultDelayMs", current.previewDefaultDelayMs)
                    .put("previewDomainDelaysJson", current.previewDomainDelaysJson)
                    .put("maxWarmGroupTabs", current.maxWarmGroupTabs)
                    .put("adBlockEnabled", current.adBlockEnabled)
                    .put("hapticsEnabled", current.hapticsEnabled)
                    .put("soundEffectsEnabled", current.soundEffectsEnabled),
            )
            .put("tabGroups", groupsArr)
            .put("savedTabs", savedTabsArr)
            .put("memberships", membershipsArr)
            .put("history", historyArr)

        return json to BackupCounts(
            tiles = tiles.size,
            bookmarks = marks.size,
            groups = groupCount,
            savedTabs = savedTabCount,
            history = historyCount,
        )
    }

    private suspend fun importJsonObject(json: JSONObject): BackupCounts {
        val dial = json.optJSONObject(SPEED_DIAL)
        dial?.optInt(COLUMNS, 0)?.takeIf { it > 0 }?.let { settings.setSpeedDialColumns(it) }
        dial?.optString(TILE_STYLE)?.let { name -> SpeedDialStyle.entries.find { it.name == name } }?.let { settings.setSpeedDialStyle(it) }

        json.optJSONObject("settings")?.let { s ->
            if (s.has("previewDefaultDelayMs")) settings.setPreviewDefaultDelayMs(s.optLong("previewDefaultDelayMs", 1_000L))
            if (s.has("previewDomainDelaysJson")) settings.setPreviewDomainDelaysJson(s.optString("previewDomainDelaysJson", "{}"))
            if (s.has("maxWarmGroupTabs")) settings.setMaxWarmGroupTabs(s.optInt("maxWarmGroupTabs", 15))
            if (s.has("adBlockEnabled")) settings.setAdBlockEnabled(s.optBoolean("adBlockEnabled", true))
            if (s.has("hapticsEnabled")) settings.setHapticsEnabled(s.optBoolean("hapticsEnabled", true))
            if (s.has("soundEffectsEnabled")) settings.setSoundEffectsEnabled(s.optBoolean("soundEffectsEnabled", true))
        }

        val knownTiles = speedDial.tiles().first().map { it.url }.toSet()
        val newTiles = importedLinks(dial?.optJSONArray(TILE_LIST)).filter { (_, url) -> url !in knownTiles }
        newTiles.forEach { (title, url) -> speedDial.add(title, url) }

        val knownMarks = mobileBookmarks().map { it.second }.toSet()
        val newMarks = importedLinks(json.optJSONArray(BOOKMARKS)).filter { (_, url) -> url !in knownMarks }
        newMarks.forEach { (title, url) -> bookmarks.addItem(MOBILE_BOOKMARKS, url, title, null) }

        var importedGroups = 0
        var importedTabs = 0
        tabGroupDao?.let { dao ->
            val groupsArr = json.optJSONArray("tabGroups")
            val tabsArr = json.optJSONArray("savedTabs")
            val memArr = json.optJSONArray("memberships")
            if (groupsArr != null && groupsArr.length() > 0) {
                val existingGroupIds = dao.getAllGroups().map { it.id }.toMutableSet()
                val existingByNorm = dao.getAllSavedTabs().associateBy { it.normalizedUrl }.toMutableMap()
                val tabIdRemap = HashMap<String, String>()
                val toInsertGroups = mutableListOf<TabGroupEntity>()
                for (i in 0 until groupsArr.length()) {
                    val obj = groupsArr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").ifBlank { UUID.randomUUID().toString() }
                    val name = obj.optString("name").ifBlank { continue }
                    if (id !in existingGroupIds) {
                        toInsertGroups.add(
                            TabGroupEntity(
                                id = id,
                                name = name,
                                colorArgb = obj.optLong("colorArgb", 0xFF6E8BFFL),
                                iconKey = obj.optString("iconKey", "folder"),
                                sortOrder = obj.optInt("sortOrder", i),
                                sortMode = obj.optString("sortMode", "ADDED_DESC"),
                                gridColumns = obj.optInt("gridColumns", 0),
                                isPinned = obj.optBoolean("isPinned", false),
                                createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
                                updatedAt = obj.optLong("updatedAt", System.currentTimeMillis()),
                            ),
                        )
                        existingGroupIds.add(id)
                        importedGroups++
                    }
                }
                if (toInsertGroups.isNotEmpty()) dao.insertGroupsBatch(toInsertGroups)

                val toInsertTabs = mutableListOf<SavedTabEntity>()
                if (tabsArr != null) {
                    for (i in 0 until tabsArr.length()) {
                        val obj = tabsArr.optJSONObject(i) ?: continue
                        val url = obj.optString("url")
                        if (!WEB_URL.containsMatchIn(url)) continue
                        val oldId = obj.optString("id")
                        val norm = obj.optString("normalizedUrl").ifBlank { UrlNormalizer.normalize(url) }
                        val existing = existingByNorm[norm]
                        if (existing != null) {
                            if (oldId.isNotEmpty()) tabIdRemap[oldId] = existing.id
                        } else {
                            val newId = oldId.ifBlank { UUID.randomUUID().toString() }
                            val mode = obj.optString("previewMode", PreviewMode.NONE.name)
                            val entity = SavedTabEntity(
                                id = newId,
                                url = url,
                                normalizedUrl = norm,
                                title = obj.optString("title").ifBlank { UrlNormalizer.domainOf(url) },
                                domain = obj.optString("domain").ifBlank { UrlNormalizer.domainOf(url) },
                                previewKey = obj.optString("previewKey").ifBlank { PermanentPreviewStore.previewKeyFor(norm) },
                                previewMode = mode,
                                previewUpdatedAt = obj.optLong("previewUpdatedAt", 0L),
                                previewScrollY = obj.optDouble("previewScrollY", 0.0).toFloat(),
                                addedAt = obj.optLong("addedAt", System.currentTimeMillis()),
                                lastVisitedAt = obj.optLong("lastVisitedAt", System.currentTimeMillis()),
                                visitCount = obj.optInt("visitCount", 1).coerceAtLeast(1),
                            )
                            toInsertTabs.add(entity)
                            existingByNorm[norm] = entity
                            if (oldId.isNotEmpty()) tabIdRemap[oldId] = newId
                            importedTabs++
                        }
                    }
                }
                if (toInsertTabs.isNotEmpty()) dao.insertSavedTabsBatch(toInsertTabs)

                val toInsertMemberships = mutableListOf<TabGroupMembershipEntity>()
                if (memArr != null) {
                    for (i in 0 until memArr.length()) {
                        val obj = memArr.optJSONObject(i) ?: continue
                        val gid = obj.optString("groupId")
                        val oldSid = obj.optString("savedTabId")
                        val mappedSid = tabIdRemap[oldSid] ?: oldSid
                        if (gid in existingGroupIds && mappedSid.isNotEmpty()) {
                            toInsertMemberships.add(
                                TabGroupMembershipEntity(
                                    groupId = gid,
                                    savedTabId = mappedSid,
                                    position = obj.optInt("position", i),
                                    addedToGroupAt = obj.optLong("addedToGroupAt", System.currentTimeMillis()),
                                ),
                            )
                        }
                    }
                }
                if (toInsertMemberships.isNotEmpty()) dao.insertMembershipsBatch(toInsertMemberships)
            }
        }

        var importedHistory = 0
        historyStorage?.let { storage ->
            val histArr = json.optJSONArray("history")
            if (histArr != null) {
                for (i in 0 until histArr.length()) {
                    val obj = histArr.optJSONObject(i) ?: continue
                    val url = obj.optString(URL)
                    if (!WEB_URL.containsMatchIn(url)) continue
                    val title = obj.optString(TITLE).takeIf { it.isNotBlank() }
                    runCatching {
                        storage.recordVisit(url, mozilla.components.concept.storage.PageVisit(VisitType.LINK))
                        if (title != null) {
                            storage.recordObservation(url, mozilla.components.concept.storage.PageObservation(title))
                        }
                        importedHistory++
                    }
                }
            }
        }

        return BackupCounts(
            tiles = newTiles.size,
            bookmarks = newMarks.size,
            groups = importedGroups,
            savedTabs = importedTabs,
            history = importedHistory,
        )
    }

    private suspend fun mobileBookmarks() = bookmarks.getTree(MOBILE_BOOKMARKS).getOrNull()?.children.orEmpty()
        .mapNotNull { node -> node.url?.let { node.title.orEmpty() to it } }

    private fun links(items: List<Pair<String, String>>) = JSONArray().apply {
        items.forEach { (title, url) -> put(JSONObject().put(TITLE, title).put(URL, url)) }
    }

    data class ParsedNetscape(
        val folders: List<Pair<String, List<Pair<String, String>>>>,
        val rootLinks: List<Pair<String, String>>,
    )

    internal companion object {
        private const val MAX_EXPORT_HISTORY = 5000L

        fun importedLinks(array: JSONArray?): List<Pair<String, String>> = if (array == null) emptyList() else (0 until array.length())
            .mapNotNull { array.optJSONObject(it) }
            .map { item -> item.optString(TITLE) to item.optString(URL) }
            .filter { (_, url) -> WEB_URL.containsMatchIn(url) }
            .distinctBy { it.second }

        fun buildNetscapeHtml(
            groupFolders: List<Pair<String, List<Pair<String, String>>>>,
            bookmarks: List<Pair<String, String>>,
            speedDial: List<Pair<String, String>>,
        ): String = buildString {
            appendLine("<!DOCTYPE NETSCAPE-Bookmark-file-1>")
            appendLine("<!-- Exported by PrismBrowser — importable into Chrome, Edge, Firefox, Safari, Brave -->")
            appendLine("<META HTTP-EQUIV=\"Content-Type\" CONTENT=\"text/html; charset=UTF-8\">")
            appendLine("<TITLE>PrismBrowser Export</TITLE>")
            appendLine("<H1>PrismBrowser Export</H1>")
            appendLine("<DL><p>")
            groupFolders.forEach { (folderName, items) ->
                appendLine("    <DT><H3>${escapeHtml(folderName)}</H3>")
                appendLine("    <DL><p>")
                items.forEach { (title, url) ->
                    if (WEB_URL.containsMatchIn(url)) {
                        appendLine("        <DT><A HREF=\"${escapeHtml(url)}\">${escapeHtml(title.ifBlank { url })}</A>")
                    }
                }
                appendLine("    </DL><p>")
            }
            if (speedDial.isNotEmpty()) {
                appendLine("    <DT><H3>Speed Dial</H3>")
                appendLine("    <DL><p>")
                speedDial.forEach { (title, url) ->
                    if (WEB_URL.containsMatchIn(url)) {
                        appendLine("        <DT><A HREF=\"${escapeHtml(url)}\">${escapeHtml(title.ifBlank { url })}</A>")
                    }
                }
                appendLine("    </DL><p>")
            }
            bookmarks.forEach { (title, url) ->
                if (WEB_URL.containsMatchIn(url)) {
                    appendLine("    <DT><A HREF=\"${escapeHtml(url)}\">${escapeHtml(title.ifBlank { url })}</A>")
                }
            }
            appendLine("</DL><p>")
        }

        fun parseNetscapeHtml(html: String): ParsedNetscape {
            val h3Regex = Regex("<H3[^>]*>(.*?)</H3>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            val linkRegex = Regex("<A[^>]+HREF=[\"']([^\"']+)[\"'][^>]*>(.*?)</A>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            val folders = LinkedHashMap<String, MutableList<Pair<String, String>>>()
            val rootLinks = mutableListOf<Pair<String, String>>()
            val folderStack = ArrayDeque<String>()

            html.lineSequence().forEach { line ->
                val trimmed = line.trim()
                val h3 = h3Regex.find(trimmed)
                if (h3 != null) {
                    val name = unescapeHtml(h3.groupValues[1]).trim()
                    if (name.isNotEmpty()) {
                        folderStack.addLast(name)
                        folders.getOrPut(name) { mutableListOf() }
                    }
                    return@forEach
                }
                if (trimmed.contains("</DL>", ignoreCase = true)) {
                    if (folderStack.isNotEmpty()) folderStack.removeLast()
                    return@forEach
                }
                val link = linkRegex.find(trimmed)
                if (link != null) {
                    val url = unescapeHtml(link.groupValues[1]).trim()
                    val title = unescapeHtml(link.groupValues[2]).trim().ifBlank { url }
                    if (WEB_URL.containsMatchIn(url)) {
                        val current = folderStack.lastOrNull()
                        if (current != null) {
                            folders.getOrPut(current) { mutableListOf() }.add(title to url)
                        } else {
                            rootLinks.add(title to url)
                        }
                    }
                }
            }
            return ParsedNetscape(
                folders = folders.entries.map { it.key to it.value.distinctBy { pair -> pair.second } },
                rootLinks = rootLinks.distinctBy { it.second },
            )
        }

        private fun escapeHtml(text: String): String = text
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")

        private fun unescapeHtml(text: String): String = text
            .replace("&quot;", "\"")
            .replace("&gt;", ">")
            .replace("&lt;", "<")
            .replace("&#39;", "'")
            .replace("&amp;", "&")

        const val FORMAT_VERSION = 2
        const val VERSION = "version"
        const val SPEED_DIAL = "speedDial"
        const val COLUMNS = "columns"
        const val TILE_STYLE = "tiles"
        const val TILE_LIST = "items"
        const val BOOKMARKS = "bookmarks"
        const val TITLE = "title"
        const val URL = "url"
    }
}
