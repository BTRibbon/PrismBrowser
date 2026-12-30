package app.simplifymy.browser.core.sync

import org.json.JSONArray
import org.json.JSONObject

data class SyncGroup(
    val id: String,
    val name: String,
    val colorArgb: Long,
    val iconKey: String = "folder",
    val sortOrder: Int = 0,
    val sortMode: String = "ADDED_DESC",
    val gridColumns: Int = 0,
    val isPinned: Boolean = false,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)

data class SyncSavedTab(
    val id: String,
    val url: String,
    val normalizedUrl: String,
    val title: String,
    val domain: String,
    val previewKey: String,
    val previewMode: String,
    val previewUpdatedAt: Long = 0L,
    val previewScrollY: Float = 0f,
    val addedAt: Long = 0L,
    val lastVisitedAt: Long = 0L,
    val visitCount: Int = 1,
)

data class SyncMembership(
    val groupId: String,
    val normalizedUrl: String,
    val position: Int = 0,
    val addedToGroupAt: Long = 0L,
)

data class SyncLink(
    val title: String,
    val url: String,
    val position: Int = 0,
)

data class SyncHistoryItem(
    val title: String,
    val url: String,
    val visitTime: Long,
)

data class SyncSettingsSnapshot(
    val themeMode: String = "System",
    val accent: String = "Indigo",
    val toolbarPosition: String = "Top",
    val tabStripPosition: String = "Top",
    val switcherBarPosition: String = "Bottom",
    val bottomNavBar: Boolean = true,
    val hideToolbarOnScroll: Boolean = true,
    val adBlockEnabled: Boolean = true,
    val hapticsEnabled: Boolean = true,
    val soundEffectsEnabled: Boolean = true,
    val previewDefaultDelayMs: Long = 1_000L,
    val previewDomainDelaysJson: String = "{}",
    val maxWarmGroupTabs: Int = 15,
    val mangaTargetLang: String = "Vietnamese",
    val mangaPronounStyle: String = "Auto",
    val mangaCustomPrompt: String = "",
    val globalDns1111Enabled: Boolean = false,
    val siteNetworkRulesJson: String = "{}",
)

data class SyncTombstones(
    val deletedGroups: Map<String, Long> = emptyMap(),
    val deletedMemberships: Map<String, Long> = emptyMap(),
    val deletedSpeedDial: Map<String, Long> = emptyMap(),
    val deletedBookmarks: Map<String, Long> = emptyMap(),
    val deletedChapters: Map<String, Long> = emptyMap(),
)

data class SyncStateDocument(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val updatedAt: Long,
    val deviceId: String,
    val deviceName: String,
    val groups: List<SyncGroup> = emptyList(),
    val savedTabs: List<SyncSavedTab> = emptyList(),
    val memberships: List<SyncMembership> = emptyList(),
    val speedDial: List<SyncLink> = emptyList(),
    val bookmarks: List<SyncLink> = emptyList(),
    val history: List<SyncHistoryItem> = emptyList(),
    val settings: SyncSettingsSnapshot? = null,
    val settingsUpdatedAt: Long = 0L,
    val tombstones: SyncTombstones = SyncTombstones(),
) {
    fun toJson(): JSONObject = JSONObject()
        .put("schemaVersion", schemaVersion)
        .put("updatedAt", updatedAt)
        .put("deviceId", deviceId)
        .put("deviceName", deviceName)
        .put("groups", JSONArray().apply {
            groups.forEach { g ->
                put(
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
        })
        .put("savedTabs", JSONArray().apply {
            savedTabs.forEach { t ->
                put(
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
        })
        .put("memberships", JSONArray().apply {
            memberships.forEach { m ->
                put(
                    JSONObject()
                        .put("groupId", m.groupId)
                        .put("normalizedUrl", m.normalizedUrl)
                        .put("position", m.position)
                        .put("addedToGroupAt", m.addedToGroupAt),
                )
            }
        })
        .put("speedDial", encodeLinks(speedDial))
        .put("bookmarks", encodeLinks(bookmarks))
        .put("history", JSONArray().apply {
            history.forEach { h ->
                put(
                    JSONObject()
                        .put("title", h.title)
                        .put("url", h.url)
                        .put("visitTime", h.visitTime),
                )
            }
        })
        .put("settingsUpdatedAt", settingsUpdatedAt)
        .apply {
            settings?.let { s ->
                put(
                    "settings",
                    JSONObject()
                        .put("themeMode", s.themeMode)
                        .put("accent", s.accent)
                        .put("toolbarPosition", s.toolbarPosition)
                        .put("tabStripPosition", s.tabStripPosition)
                        .put("switcherBarPosition", s.switcherBarPosition)
                        .put("bottomNavBar", s.bottomNavBar)
                        .put("hideToolbarOnScroll", s.hideToolbarOnScroll)
                        .put("adBlockEnabled", s.adBlockEnabled)
                        .put("hapticsEnabled", s.hapticsEnabled)
                        .put("soundEffectsEnabled", s.soundEffectsEnabled)
                        .put("previewDefaultDelayMs", s.previewDefaultDelayMs)
                        .put("previewDomainDelaysJson", s.previewDomainDelaysJson)
                        .put("maxWarmGroupTabs", s.maxWarmGroupTabs)
                        .put("mangaTargetLang", s.mangaTargetLang)
                        .put("mangaPronounStyle", s.mangaPronounStyle)
                        .put("mangaCustomPrompt", s.mangaCustomPrompt)
                        .put("globalDns1111Enabled", s.globalDns1111Enabled)
                        .put("siteNetworkRulesJson", s.siteNetworkRulesJson),
                )
            }
        }
        .put(
            "tombstones",
            JSONObject()
                .put("deletedGroups", encodeLongMap(tombstones.deletedGroups))
                .put("deletedMemberships", encodeLongMap(tombstones.deletedMemberships))
                .put("deletedSpeedDial", encodeLongMap(tombstones.deletedSpeedDial))
                .put("deletedBookmarks", encodeLongMap(tombstones.deletedBookmarks))
                .put("deletedChapters", encodeLongMap(tombstones.deletedChapters)),
        )

    companion object {
        const val CURRENT_SCHEMA_VERSION = 1

        fun fromJson(obj: JSONObject): SyncStateDocument {
            val groups = ArrayList<SyncGroup>()
            obj.optJSONArray("groups")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val g = arr.optJSONObject(i) ?: continue
                    val id = g.optString("id").trim()
                    val name = g.optString("name").trim()
                    if (id.isEmpty() || name.isEmpty()) continue
                    groups += SyncGroup(
                        id = id,
                        name = name,
                        colorArgb = g.optLong("colorArgb", 0xFF6E8BFFL),
                        iconKey = g.optString("iconKey", "folder"),
                        sortOrder = g.optInt("sortOrder", i),
                        sortMode = g.optString("sortMode", "ADDED_DESC"),
                        gridColumns = g.optInt("gridColumns", 0),
                        isPinned = g.optBoolean("isPinned", false),
                        createdAt = g.optLong("createdAt", 0L),
                        updatedAt = g.optLong("updatedAt", 0L),
                    )
                }
            }

            val savedTabs = ArrayList<SyncSavedTab>()
            obj.optJSONArray("savedTabs")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val t = arr.optJSONObject(i) ?: continue
                    val norm = t.optString("normalizedUrl").trim()
                    val url = t.optString("url").trim()
                    if (norm.isEmpty() || url.isEmpty()) continue
                    savedTabs += SyncSavedTab(
                        id = t.optString("id").trim(),
                        url = url,
                        normalizedUrl = norm,
                        title = t.optString("title"),
                        domain = t.optString("domain"),
                        previewKey = t.optString("previewKey"),
                        previewMode = t.optString("previewMode", "NONE"),
                        previewUpdatedAt = t.optLong("previewUpdatedAt", 0L),
                        previewScrollY = t.optDouble("previewScrollY", 0.0).toFloat(),
                        addedAt = t.optLong("addedAt", 0L),
                        lastVisitedAt = t.optLong("lastVisitedAt", 0L),
                        visitCount = t.optInt("visitCount", 1).coerceAtLeast(1),
                    )
                }
            }

            val memberships = ArrayList<SyncMembership>()
            obj.optJSONArray("memberships")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val m = arr.optJSONObject(i) ?: continue
                    val gid = m.optString("groupId").trim()
                    val norm = m.optString("normalizedUrl").trim()
                    if (gid.isEmpty() || norm.isEmpty()) continue
                    memberships += SyncMembership(
                        groupId = gid,
                        normalizedUrl = norm,
                        position = m.optInt("position", i),
                        addedToGroupAt = m.optLong("addedToGroupAt", 0L),
                    )
                }
            }

            val history = ArrayList<SyncHistoryItem>()
            obj.optJSONArray("history")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val h = arr.optJSONObject(i) ?: continue
                    val url = h.optString("url").trim()
                    if (url.isEmpty()) continue
                    history += SyncHistoryItem(
                        title = h.optString("title"),
                        url = url,
                        visitTime = h.optLong("visitTime", 0L),
                    )
                }
            }

            val settings = obj.optJSONObject("settings")?.let { s ->
                SyncSettingsSnapshot(
                    themeMode = s.optString("themeMode", "System"),
                    accent = s.optString("accent", "Indigo"),
                    toolbarPosition = s.optString("toolbarPosition", "Top"),
                    tabStripPosition = s.optString("tabStripPosition", "Top"),
                    switcherBarPosition = s.optString("switcherBarPosition", "Bottom"),
                    bottomNavBar = s.optBoolean("bottomNavBar", true),
                    hideToolbarOnScroll = s.optBoolean("hideToolbarOnScroll", true),
                    adBlockEnabled = s.optBoolean("adBlockEnabled", true),
                    hapticsEnabled = s.optBoolean("hapticsEnabled", true),
                    soundEffectsEnabled = s.optBoolean("soundEffectsEnabled", true),
                    previewDefaultDelayMs = s.optLong("previewDefaultDelayMs", 1_000L),
                    previewDomainDelaysJson = s.optString("previewDomainDelaysJson", "{}"),
                    maxWarmGroupTabs = s.optInt("maxWarmGroupTabs", 15),
                    mangaTargetLang = s.optString("mangaTargetLang", "Vietnamese"),
                    mangaPronounStyle = s.optString("mangaPronounStyle", "Auto"),
                    mangaCustomPrompt = s.optString("mangaCustomPrompt", ""),
                    globalDns1111Enabled = s.optBoolean("globalDns1111Enabled", false),
                    siteNetworkRulesJson = s.optString("siteNetworkRulesJson", "{}"),
                )
            }

            val tombstonesObj = obj.optJSONObject("tombstones")
            val tombstones = if (tombstonesObj != null) {
                SyncTombstones(
                    deletedGroups = decodeLongMap(tombstonesObj.optJSONObject("deletedGroups")),
                    deletedMemberships = decodeLongMap(tombstonesObj.optJSONObject("deletedMemberships")),
                    deletedSpeedDial = decodeLongMap(tombstonesObj.optJSONObject("deletedSpeedDial")),
                    deletedBookmarks = decodeLongMap(tombstonesObj.optJSONObject("deletedBookmarks")),
                    deletedChapters = decodeLongMap(tombstonesObj.optJSONObject("deletedChapters")),
                )
            } else {
                SyncTombstones()
            }

            return SyncStateDocument(
                schemaVersion = obj.optInt("schemaVersion", CURRENT_SCHEMA_VERSION),
                updatedAt = obj.optLong("updatedAt", 0L),
                deviceId = obj.optString("deviceId"),
                deviceName = obj.optString("deviceName"),
                groups = groups,
                savedTabs = savedTabs,
                memberships = memberships,
                speedDial = decodeLinks(obj.optJSONArray("speedDial")),
                bookmarks = decodeLinks(obj.optJSONArray("bookmarks")),
                history = history,
                settings = settings,
                settingsUpdatedAt = obj.optLong("settingsUpdatedAt", 0L),
                tombstones = tombstones,
            )
        }

        private fun encodeLinks(links: List<SyncLink>): JSONArray = JSONArray().apply {
            links.forEach { l ->
                put(JSONObject().put("title", l.title).put("url", l.url).put("position", l.position))
            }
        }

        private fun decodeLinks(arr: JSONArray?): List<SyncLink> {
            if (arr == null) return emptyList()
            val out = ArrayList<SyncLink>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val url = o.optString("url").trim()
                if (url.isEmpty()) continue
                out += SyncLink(
                    title = o.optString("title"),
                    url = url,
                    position = o.optInt("position", i),
                )
            }
            return out
        }

        private fun encodeLongMap(map: Map<String, Long>): JSONObject = JSONObject().apply {
            map.forEach { (k, v) -> put(k, v) }
        }

        private fun decodeLongMap(obj: JSONObject?): Map<String, Long> {
            if (obj == null) return emptyMap()
            val out = LinkedHashMap<String, Long>()
            val it = obj.keys()
            while (it.hasNext()) {
                val k = it.next()
                out[k] = obj.optLong(k, 0L)
            }
            return out
        }
    }
}

data class SyncMergeResult(
    val document: SyncStateDocument,
    val shouldUploadState: Boolean,
    val remappedGroupIds: Map<String, String>,
)
