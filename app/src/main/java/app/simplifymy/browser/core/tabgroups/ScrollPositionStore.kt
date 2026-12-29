package app.simplifymy.browser.core.tabgroups

import android.content.Context
import java.util.concurrent.ConcurrentHashMap

/**
 * Persists LazyGrid scroll positions across overlay switches, tab opens, and app restarts.
 */
class ScrollPositionStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val memory = ConcurrentHashMap<String, Pair<Int, Int>>()

    init {
        prefs.all.forEach { (key, value) ->
            val raw = value as? String ?: return@forEach
            val sep = raw.indexOf(':')
            if (sep <= 0) return@forEach
            val idx = raw.substring(0, sep).toIntOrNull() ?: return@forEach
            val offset = raw.substring(sep + 1).toIntOrNull() ?: return@forEach
            if (idx >= 0 && offset >= 0) {
                memory[key] = idx to offset
            }
        }
    }

    fun get(key: String): Pair<Int, Int>? = memory[key]

    fun save(key: String, index: Int, offset: Int) {
        val safeIndex = index.coerceAtLeast(0)
        val safeOffset = offset.coerceAtLeast(0)
        val prev = memory[key]
        if (prev != null && prev.first == safeIndex && prev.second == safeOffset) return
        memory[key] = safeIndex to safeOffset
        prefs.edit().putString(key, "$safeIndex:$safeOffset").apply()
    }

    fun clear(key: String) {
        memory.remove(key)
        prefs.edit().remove(key).apply()
    }

    companion object {
        private const val PREFS_NAME = "prism_scroll_positions"
    }
}
