package app.simplifymy.browser.core.sync

import android.content.Context
import org.json.JSONObject

/**
 * Persistent deletion tombstone registry so deletes made on one device propagate cleanly
 * to other devices during 2-way Google Drive sync instead of being resurrected.
 * Entries older than 90 days are pruned automatically.
 */
class SyncTombstoneStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lock = Any()

    fun snapshot(): SyncTombstones = synchronized(lock) {
        SyncTombstones(
            deletedGroups = readMapLocked(KEY_GROUPS),
            deletedMemberships = readMapLocked(KEY_MEMBERSHIPS),
            deletedSpeedDial = readMapLocked(KEY_SPEED_DIAL),
            deletedBookmarks = readMapLocked(KEY_BOOKMARKS),
            deletedChapters = readMapLocked(KEY_CHAPTERS),
        )
    }

    fun replaceAndPrune(merged: SyncTombstones, nowMs: Long = System.currentTimeMillis()) = synchronized(lock) {
        val cutoff = nowMs - RETENTION_MS
        prefs.edit()
            .putString(KEY_GROUPS, writeMap(merged.deletedGroups.filterValues { it >= cutoff }))
            .putString(KEY_MEMBERSHIPS, writeMap(merged.deletedMemberships.filterValues { it >= cutoff }))
            .putString(KEY_SPEED_DIAL, writeMap(merged.deletedSpeedDial.filterValues { it >= cutoff }))
            .putString(KEY_BOOKMARKS, writeMap(merged.deletedBookmarks.filterValues { it >= cutoff }))
            .putString(KEY_CHAPTERS, writeMap(merged.deletedChapters.filterValues { it >= cutoff }))
            .apply()
    }

    fun recordGroupDeleted(groupId: String, atMs: Long = System.currentTimeMillis()) = synchronized(lock) {
        if (groupId.isBlank()) return
        val map = readMapLocked(KEY_GROUPS).toMutableMap()
        map[groupId] = atMs
        prefs.edit().putString(KEY_GROUPS, writeMap(map)).apply()
    }

    fun recordMembershipsRemoved(
        groupId: String,
        normalizedUrls: Collection<String>,
        atMs: Long = System.currentTimeMillis(),
    ) = synchronized(lock) {
        if (groupId.isBlank() || normalizedUrls.isEmpty()) return
        val map = readMapLocked(KEY_MEMBERSHIPS).toMutableMap()
        for (norm in normalizedUrls) {
            if (norm.isNotBlank()) map["$groupId|$norm"] = atMs
        }
        prefs.edit().putString(KEY_MEMBERSHIPS, writeMap(map)).apply()
    }

    fun recordSpeedDialDeleted(url: String, atMs: Long = System.currentTimeMillis()) = synchronized(lock) {
        if (url.isBlank()) return
        val map = readMapLocked(KEY_SPEED_DIAL).toMutableMap()
        map[url] = atMs
        prefs.edit().putString(KEY_SPEED_DIAL, writeMap(map)).apply()
    }

    fun recordBookmarkDeleted(url: String, atMs: Long = System.currentTimeMillis()) = synchronized(lock) {
        if (url.isBlank()) return
        val map = readMapLocked(KEY_BOOKMARKS).toMutableMap()
        map[url] = atMs
        prefs.edit().putString(KEY_BOOKMARKS, writeMap(map)).apply()
    }

    fun recordChaptersDeleted(chapterIds: Collection<String>, atMs: Long = System.currentTimeMillis()) = synchronized(lock) {
        if (chapterIds.isEmpty()) return
        val map = readMapLocked(KEY_CHAPTERS).toMutableMap()
        for (id in chapterIds) {
            if (id.isNotBlank()) map[id] = atMs
        }
        prefs.edit().putString(KEY_CHAPTERS, writeMap(map)).apply()
    }

    fun clearAll() = synchronized(lock) {
        prefs.edit().clear().apply()
    }

    private fun readMapLocked(key: String): Map<String, Long> {
        val raw = prefs.getString(key, null) ?: return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            val out = LinkedHashMap<String, Long>()
            val iter = obj.keys()
            while (iter.hasNext()) {
                val k = iter.next()
                out[k] = obj.optLong(k, 0L)
            }
            out
        }.getOrDefault(emptyMap())
    }

    private fun writeMap(map: Map<String, Long>): String {
        val obj = JSONObject()
        for ((k, v) in map) obj.put(k, v)
        return obj.toString()
    }

    companion object {
        private const val PREFS_NAME = "prism_sync_tombstones_v1"
        private const val KEY_GROUPS = "deleted_groups"
        private const val KEY_MEMBERSHIPS = "deleted_memberships"
        private const val KEY_SPEED_DIAL = "deleted_speed_dial"
        private const val KEY_BOOKMARKS = "deleted_bookmarks"
        private const val KEY_CHAPTERS = "deleted_chapters"
        const val RETENTION_MS = 90L * 24L * 60L * 60L * 1000L
    }
}
