package app.simplifymy.browser.core.tabgroups

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

data class ActiveGroupContext(
    val groupId: String,
    val savedTabId: String,
    val groupName: String,
    val groupColorArgb: Long,
    val lastUsedAt: Long = System.currentTimeMillis(),
)

/**
 * Tracks which live GeckoView tabs were opened inside a Tab Group using an LRU warm pool.
 * - Group-scoped tabs stay inside their group and NEVER leak into loose "Thẻ" (Tabs).
 * - Keeping up to MAX_WARM_GROUP_TABS alive makes switching back instant with zero flash or reload.
 */
class GroupSessionTracker(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _bindings = MutableStateFlow(load())
    val bindings: StateFlow<Map<String, ActiveGroupContext>> = _bindings.asStateFlow()

    fun get(liveTabId: String?): ActiveGroupContext? =
        if (liveTabId == null) null else _bindings.value[liveTabId]

    fun bind(liveTabId: String, context: ActiveGroupContext) {
        val next = _bindings.value.toMutableMap().apply {
            put(liveTabId, context.copy(lastUsedAt = System.currentTimeMillis()))
        }
        _bindings.value = next
        save(next)
    }

    fun touch(liveTabId: String) {
        val existing = _bindings.value[liveTabId] ?: return
        val next = _bindings.value.toMutableMap().apply {
            put(liveTabId, existing.copy(lastUsedAt = System.currentTimeMillis()))
        }
        _bindings.value = next
        save(next)
    }

    fun unbind(liveTabId: String) {
        if (liveTabId !in _bindings.value) return
        val next = _bindings.value.toMutableMap().apply { remove(liveTabId) }
        _bindings.value = next
        save(next)
    }

    fun pruneDeadTabs(aliveTabIds: Set<String>) {
        val current = _bindings.value
        val next = current.filterKeys { it in aliveTabIds }
        if (next.size != current.size) {
            _bindings.value = next
            save(next)
        }
    }

    fun evictLruBeyond(maxWarmTabs: Int, aliveTabIds: Set<String>, protectedTabId: String?): List<String> {
        val aliveBindings = _bindings.value.filterKeys { it in aliveTabIds }
        if (aliveBindings.size <= maxWarmTabs) return emptyList()
        val toEvict = aliveBindings.entries
            .filter { it.key != protectedTabId }
            .sortedBy { it.value.lastUsedAt }
            .take(aliveBindings.size - maxWarmTabs)
            .map { it.key }
        if (toEvict.isNotEmpty()) {
            val next = _bindings.value.toMutableMap().apply { toEvict.forEach { remove(it) } }
            _bindings.value = next
            save(next)
        }
        return toEvict
    }

    fun findLiveTabForSavedTab(savedTabId: String, aliveTabIds: Set<String>): String? =
        _bindings.value.entries.firstOrNull { (liveId, ctx) ->
            liveId in aliveTabIds && ctx.savedTabId == savedTabId
        }?.key

    fun findLiveTabForGroup(groupId: String, aliveTabIds: Set<String>): String? =
        _bindings.value.entries
            .filter { (liveId, ctx) -> liveId in aliveTabIds && ctx.groupId == groupId }
            .maxByOrNull { it.value.lastUsedAt }
            ?.key

    private fun load(): Map<String, ActiveGroupContext> = runCatching {
        val raw = prefs.getString(KEY_BINDINGS, null) ?: return emptyMap()
        val obj = JSONObject(raw)
        val out = LinkedHashMap<String, ActiveGroupContext>()
        obj.keys().forEach { liveId ->
            val entry = obj.optJSONObject(liveId) ?: return@forEach
            val gid = entry.optString("groupId")
            val sid = entry.optString("savedTabId")
            if (gid.isNotEmpty() && sid.isNotEmpty()) {
                out[liveId] = ActiveGroupContext(
                    groupId = gid,
                    savedTabId = sid,
                    groupName = entry.optString("groupName"),
                    groupColorArgb = entry.optLong("groupColorArgb", 0xFF6E8BFFL),
                    lastUsedAt = entry.optLong("lastUsedAt", 0L),
                )
            }
        }
        out
    }.getOrDefault(emptyMap())

    private fun save(map: Map<String, ActiveGroupContext>) {
        runCatching {
            val obj = JSONObject()
            map.forEach { (liveId, ctx) ->
                obj.put(
                    liveId,
                    JSONObject()
                        .put("groupId", ctx.groupId)
                        .put("savedTabId", ctx.savedTabId)
                        .put("groupName", ctx.groupName)
                        .put("groupColorArgb", ctx.groupColorArgb)
                        .put("lastUsedAt", ctx.lastUsedAt),
                )
            }
            prefs.edit().putString(KEY_BINDINGS, obj.toString()).apply()
        }
    }

    companion object {
        const val MAX_WARM_GROUP_TABS = 15
        private const val PREFS_NAME = "prism_group_sessions"
        private const val KEY_BINDINGS = "bindings_v1"
    }
}
