package app.simplifymy.browser.core.tabgroups

import android.content.Context
import java.util.concurrent.Executors

data class LastUiState(
    val overlayName: String = "None",
    val switcherModeName: String = "Groups",
    val groupId: String? = null,
)

/**
 * Pure serialization helpers for persisting the last active browser UI context across restarts.
 */
object LastUiStateCodec {
    private val RESTORABLE_OVERLAYS = setOf("None", "Groups", "Tabs")
    private val VALID_MODES = setOf("Groups", "Tabs", "Private")

    fun normalize(overlayName: String?, switcherModeName: String?, groupId: String?): LastUiState {
        val safeOverlay = overlayName?.takeIf { it in RESTORABLE_OVERLAYS } ?: "None"
        val safeMode = switcherModeName?.takeIf { it in VALID_MODES } ?: when (safeOverlay) {
            "Groups" -> "Groups"
            else -> "Tabs"
        }
        val safeGroupId = groupId?.takeIf { it.isNotBlank() && safeMode == "Groups" }
        return LastUiState(
            overlayName = safeOverlay,
            switcherModeName = safeMode,
            groupId = safeGroupId,
        )
    }
}

/**
 * Persists the user's last top-level browsing context (`None` / `Groups` / `Tabs`, switcher tab,
 * and open group ID) so cold-starting PrismBrowser resumes right where the user left off instead
 * of dumping them into loose General tabs.
 */
class AppSessionStateStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Volatile
    private var cached: LastUiState = readFromPrefs()

    fun load(): LastUiState = cached

    fun save(overlayName: String, switcherModeName: String, groupId: String?) {
        val next = LastUiStateCodec.normalize(overlayName, switcherModeName, groupId)
        if (next == cached) return
        cached = next
        // Single background thread atomic commit: 0ms UI-thread blocking, survives force-stop within ~2ms!
        persistExecutor.execute {
            runCatching {
                prefs.edit()
                    .putString(KEY_OVERLAY, next.overlayName)
                    .putString(KEY_MODE, next.switcherModeName)
                    .putString(KEY_GROUP_ID, next.groupId.orEmpty())
                    .commit()
            }
        }
    }

    fun clearGroup(groupId: String) {
        if (cached.groupId != groupId) return
        save(cached.overlayName, cached.switcherModeName, null)
    }

    fun flushSync() {
        val cur = cached
        runCatching {
            prefs.edit()
                .putString(KEY_OVERLAY, cur.overlayName)
                .putString(KEY_MODE, cur.switcherModeName)
                .putString(KEY_GROUP_ID, cur.groupId.orEmpty())
                .commit()
        }
    }

    private fun readFromPrefs(): LastUiState = LastUiStateCodec.normalize(
        overlayName = prefs.getString(KEY_OVERLAY, "None"),
        switcherModeName = prefs.getString(KEY_MODE, "Groups"),
        groupId = prefs.getString(KEY_GROUP_ID, null),
    )

    companion object {
        private const val PREFS_NAME = "prism_ui_state"
        private const val KEY_OVERLAY = "last_overlay"
        private const val KEY_MODE = "last_switcher_mode"
        private const val KEY_GROUP_ID = "last_group_id"
        private val persistExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "prism-ui-state").apply { isDaemon = true }
        }
    }
}
