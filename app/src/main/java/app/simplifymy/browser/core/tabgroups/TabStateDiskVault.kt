package app.simplifymy.browser.core.tabgroups

import android.content.Context
import android.util.JsonReader
import android.util.JsonWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import mozilla.components.concept.engine.Engine
import mozilla.components.concept.engine.EngineSessionState
import java.io.File
import java.io.FileReader
import java.io.FileWriter
import java.security.MessageDigest

/**
 * Permanent disk-backed EngineSessionState vault (`filesDir/tab_engine_states/`).
 * Stores GeckoView's serialized navigation history, scroll positions, zoom level, and form data
 * permanently on disk so even after RAM eviction, app exit, or device reboot, re-opening a tab
 * restores its exact state instead of resetting from scratch.
 */
class TabStateDiskVault(
    context: Context,
    private val engine: Engine,
) {
    private val stateDir: File by lazy {
        File(context.applicationContext.filesDir, "tab_engine_states").apply { mkdirs() }
    }

    fun stateFile(key: String): File = File(stateDir, "${safeFileName(key)}.json")

    fun hasSavedState(key: String): Boolean {
        val f = stateFile(key)
        return f.exists() && f.length() > 2L
    }

    suspend fun saveState(key: String, state: EngineSessionState): Boolean = withContext(Dispatchers.IO) {
        if (key.isBlank()) return@withContext false
        val target = stateFile(key)
        val tmp = File(stateDir, "${target.name}.tmp")
        runCatching {
            JsonWriter(FileWriter(tmp, Charsets.UTF_8)).use { writer ->
                state.writeTo(writer)
            }
            if (tmp.length() <= 2L) {
                tmp.delete()
                return@runCatching false
            }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            true
        }.getOrElse {
            tmp.delete()
            false
        }
    }

    suspend fun loadState(key: String): EngineSessionState? = withContext(Dispatchers.IO) {
        if (key.isBlank()) return@withContext null
        val file = stateFile(key)
        if (!file.exists() || file.length() <= 2L) return@withContext null
        runCatching {
            JsonReader(FileReader(file, Charsets.UTF_8)).use { reader ->
                engine.createSessionStateFrom(reader)
            }
        }.getOrNull()
    }

    suspend fun deleteState(key: String) = withContext(Dispatchers.IO) {
        stateFile(key).delete()
    }

    fun savedCount(): Int = stateDir.listFiles { f -> f.isFile && f.name.endsWith(".json") }?.size ?: 0

    companion object {
        internal fun safeFileName(raw: String): String {
            val cleaned = raw.replace(Regex("[^a-zA-Z0-9_-]"), "_")
            return if (cleaned.length <= 64) {
                cleaned
            } else {
                val bytes = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
                "s_" + bytes.take(12).joinToString("") { "%02x".format(it) }
            }
        }
    }
}
