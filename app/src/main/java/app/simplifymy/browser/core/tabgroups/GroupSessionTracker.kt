package app.simplifymy.browser.core.tabgroups

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.util.concurrent.Executors

data class ActiveGroupContext(
    val groupId: String,
    val savedTabId: String,
    val groupName: String,
    val groupColorArgb: Long,
    val lastUsedAt: Long = System.currentTimeMillis(),
    val normalizedUrl: String = "",
)

/**
 * Pure JSON codec for `GroupSessionTracker` bindings (easily unit-testable without Android deps).
 */
internal object GroupBindingsCodec {
    fun decode(raw: String?): Map<String, ActiveGroupContext> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            val out = LinkedHashMap<String, ActiveGroupContext>()
            obj.keys().forEach { liveId ->
                val entry = obj.optJSONObject(liveId) ?: return@forEach
                val gid = entry.optString("groupId")
                if (gid.isNotEmpty()) {
                    out[liveId] = ActiveGroupContext(
                        groupId = gid,
                        savedTabId = entry.optString("savedTabId"),
                        groupName = entry.optString("groupName"),
                        groupColorArgb = entry.optLong("groupColorArgb", 0xFF6E8BFFL),
                        lastUsedAt = entry.optLong("lastUsedAt", 0L),
                        normalizedUrl = entry.optString("normalizedUrl"),
                    )
                }
            }
            out
        }.getOrDefault(emptyMap())
    }

    fun encode(map: Map<String, ActiveGroupContext>): String {
        val obj = JSONObject()
        map.forEach { (liveId, ctx) ->
            obj.put(
                liveId,
                JSONObject()
                    .put("groupId", ctx.groupId)
                    .put("savedTabId", ctx.savedTabId)
                    .put("groupName", ctx.groupName)
                    .put("groupColorArgb", ctx.groupColorArgb)
                    .put("lastUsedAt", ctx.lastUsedAt)
                    .put("normalizedUrl", ctx.normalizedUrl),
            )
        }
        return obj.toString()
    }
}

/**
 * Tracks which live GeckoView tabs were opened inside a Tab Group using an LRU warm pool.
 * - Group-scoped tabs stay inside their group and NEVER leak into loose "Thẻ" (Tabs).
 * - Persists empty `savedTabId` bindings (blank `+` tabs inside a group) and optional `normalizedUrl`.
 * - Call `flushSync()` on backgrounding so bindings survive instant swipe-away / force-stop.
 */
class GroupSessionTracker(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _bindings = MutableStateFlow(GroupBindingsCodec.decode(prefs.getString(KEY_BINDINGS, null)))
    val bindings: StateFlow<Map<String, ActiveGroupContext>> = _bindings.asStateFlow()

    fun get(liveTabId: String?): ActiveGroupContext? =
        if (liveTabId == null) null else _bindings.value[liveTabId]

    fun hasAnyBindings(): Boolean = _bindings.value.isNotEmpty()

    fun bind(liveTabId: String, context: ActiveGroupContext) {
        val next = _bindings.value.toMutableMap().apply {
            put(liveTabId, context.copy(lastUsedAt = System.currentTimeMillis()))
        }
        _bindings.value = next
        saveAsync(next)
    }

    fun touch(liveTabId: String) {
        val existing = _bindings.value[liveTabId] ?: return
        val next = _bindings.value.toMutableMap().apply {
            put(liveTabId, existing.copy(lastUsedAt = System.currentTimeMillis()))
        }
        _bindings.value = next
        saveAsync(next)
    }

    fun unbind(liveTabId: String) {
        if (liveTabId !in _bindings.value) return
        val next = _bindings.value.toMutableMap().apply { remove(liveTabId) }
        _bindings.value = next
        saveAsync(next)
    }

    fun unbindGroup(groupId: String) {
        val current = _bindings.value
        val next = current.filterValues { it.groupId != groupId }
        if (next.size != current.size) {
            _bindings.value = next
            saveAsync(next)
        }
    }

    fun updateGroupMeta(groupId: String, name: String, colorArgb: Long) {
        val current = _bindings.value
        var changed = false
        val next = current.mapValues { (_, ctx) ->
            if (ctx.groupId == groupId && (ctx.groupName != name || ctx.groupColorArgb != colorArgb)) {
                changed = true
                ctx.copy(groupName = name, groupColorArgb = colorArgb)
            } else {
                ctx
            }
        }
        if (changed) {
            _bindings.value = next
            saveAsync(next)
        }
    }

    fun pruneDeadTabs(aliveTabIds: Set<String>, graceMs: Long = 15_000L) {
        val now = System.currentTimeMillis()
        val current = _bindings.value
        val next = current.filter { (liveId, ctx) ->
            liveId in aliveTabIds || (graceMs > 0L && (now - ctx.lastUsedAt) < graceMs)
        }
        if (next.size != current.size) {
            _bindings.value = next
            saveAsync(next)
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
            saveAsync(next)
        }
        return toEvict
    }

    fun findLiveTabForSavedTab(savedTabId: String, aliveTabIds: Set<String>): String? =
        if (savedTabId.isEmpty()) null else _bindings.value.entries.firstOrNull { (liveId, ctx) ->
            liveId in aliveTabIds && ctx.savedTabId == savedTabId
        }?.key

    fun findLiveTabForGroup(groupId: String, aliveTabIds: Set<String>): String? =
        _bindings.value.entries
            .filter { (liveId, ctx) -> liveId in aliveTabIds && ctx.groupId == groupId }
            .maxByOrNull { it.value.lastUsedAt }
            ?.key

    fun flushSync() {
        runCatching {
            prefs.edit().putString(KEY_BINDINGS, GroupBindingsCodec.encode(_bindings.value)).commit()
        }
    }

    private fun saveAsync(map: Map<String, ActiveGroupContext>) {
        // Offload atomic commit() to single background thread: 0ms UI-thread fsync stall, durable within ~2ms!
        persistExecutor.execute {
            runCatching {
                prefs.edit().putString(KEY_BINDINGS, GroupBindingsCodec.encode(map)).commit()
            }
        }
    }

    companion object {
        const val MAX_WARM_GROUP_TABS = 15
        private const val PREFS_NAME = "prism_group_sessions"
        private const val KEY_BINDINGS = "bindings_v1"
        private val persistExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "prism-group-state").apply { isDaemon = true }
        }
    }
}
