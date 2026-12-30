package app.simplifymy.browser.core.manga

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/**
 * Manages the embedded native arm64-v8a llama-server binary (`libprism_llama_server.so`)
 * packaged in `applicationInfo.nativeLibraryDir`. Runs 100% locally on 127.0.0.1:18765
 * with zero external PC or Termux required, and auto-stops after idle timeout to save RAM/battery.
 */
class LocalLlamaServerManager(private val context: Context) {

    enum class ServerRunState { Stopped, Starting, Running }

    private val mutex = Mutex()

    private val _runState = MutableStateFlow(ServerRunState.Stopped)
    val runState: StateFlow<ServerRunState> = _runState.asStateFlow()

    @Volatile
    private var process: Process? = null

    @Volatile
    private var loadedKey: String = ""

    @Volatile
    private var lastUsedMs: Long = 0L

    @Volatile
    private var lastError: String = ""

    fun endpointUrl(): String = "http://$HOST:$PORT/v1/chat/completions"

    fun isBinaryPresent(): Boolean {
        val bin = File(context.applicationInfo.nativeLibraryDir, BINARY_NAME)
        return bin.exists()
    }

    suspend fun ensureRunning(
        modelFile: File,
        mmprojFile: File? = null,
        contextLength: Int = 2048,
    ): String = mutex.withLock {
        val useMmproj = mmprojFile != null && mmprojFile.exists()
        val key = "${modelFile.absolutePath}|${if (useMmproj) mmprojFile!!.absolutePath else ""}|$contextLength"
        if (process?.isAlive == true && loadedKey == key && isHealthy()) {
            lastUsedMs = System.currentTimeMillis()
            return@withLock endpointUrl()
        }

        stopLocked()

        val binary = File(context.applicationInfo.nativeLibraryDir, BINARY_NAME)
        if (!binary.exists()) {
            throw IllegalStateException("Thiếu engine AI native ($BINARY_NAME) trên thiết bị này")
        }
        if (!modelFile.exists()) {
            throw IllegalStateException("Chưa tải mô hình AI trên máy: ${modelFile.name}")
        }

        val cores = Runtime.getRuntime().availableProcessors().coerceIn(4, 8)
        // Use 6 threads on 8-core Snapdragon 8 Elite / Tab S9 to keep UI silky 120Hz while saturating big cores
        val threads = when {
            cores >= 8 -> 6
            else -> cores
        }

        val cmd = mutableListOf(
            binary.absolutePath,
            "--host", HOST,
            "--port", PORT.toString(),
            "-m", modelFile.absolutePath,
            "-c", contextLength.toString(),
            "-t", threads.toString(),
            "-tb", threads.toString(),
            "--parallel", "1",
            "--no-ui",
            "--reasoning-budget", "0",
            "--flash-attn", "on",
            "-b", "512",
            "-ub", "256",
            "-ctk", "q8_0",
            "-ctv", "q8_0",
        )
        if (useMmproj) {
            cmd += listOf("--mmproj", mmprojFile!!.absolutePath)
        }

        Log.i(TAG, "Starting on-device llama-server: ${cmd.joinToString(" ")}")
        lastError = ""
        lastUsedMs = System.currentTimeMillis()
        _runState.value = ServerRunState.Starting

        val pb = ProcessBuilder(cmd)
            .directory(context.filesDir)
            .redirectErrorStream(true)
        pb.environment()["LD_LIBRARY_PATH"] = context.applicationInfo.nativeLibraryDir

        val proc = withContext(Dispatchers.IO) { pb.start() }
        process = proc
        loadedKey = key

        // Drain stdout/stderr on daemon thread so pipe buffer never stalls
        Thread({
            try {
                runCatching {
                    BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
                        var line: String?
                        while (reader.readLine().also { line = it } != null) {
                            val l = line ?: continue
                            if (l.contains("error", ignoreCase = true) ||
                                l.contains("failed", ignoreCase = true) ||
                                l.contains("listening", ignoreCase = true) ||
                                l.contains("loaded", ignoreCase = true)
                            ) {
                                Log.i(TAG, l.take(300))
                                if (l.contains("error", ignoreCase = true) || l.contains("failed", ignoreCase = true)) {
                                    lastError = l.take(240)
                                }
                            }
                        }
                    }
                }
            } finally {
                if (process === proc) {
                    process = null
                    loadedKey = ""
                    _runState.value = ServerRunState.Stopped
                }
            }
        }, "prism-llama-log").apply {
            isDaemon = true
            start()
        }

        // Wait up to 90s for initial GGUF load into RAM on mobile storage
        val deadline = System.currentTimeMillis() + START_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            if (!proc.isAlive) {
                val exit = runCatching { proc.exitValue() }.getOrDefault(-1)
                stopLocked()
                throw IllegalStateException("llama-server thoát sớm (code=$exit): $lastError")
            }
            if (isHealthy()) {
                lastUsedMs = System.currentTimeMillis()
                _runState.value = ServerRunState.Running
                Log.i(TAG, "On-device llama-server READY on $HOST:$PORT")
                return@withLock endpointUrl()
            }
            delay(350)
        }

        stopLocked()
        throw IllegalStateException("Hết thời gian chờ khởi động llama-server: $lastError")
    }

    fun markUsed() {
        lastUsedMs = System.currentTimeMillis()
    }

    suspend fun stopIfIdle(idleMs: Long = IDLE_STOP_MS) {
        if (process == null || _runState.value == ServerRunState.Starting) return
        val elapsed = System.currentTimeMillis() - lastUsedMs
        if (elapsed >= idleMs) {
            mutex.withLock {
                if (process != null && _runState.value != ServerRunState.Starting && System.currentTimeMillis() - lastUsedMs >= idleMs) {
                    Log.i(TAG, "Auto-stopping idle on-device llama-server (${elapsed / 1000}s idle)")
                    stopLocked()
                }
            }
        }
    }

    suspend fun stop() {
        mutex.withLock { stopLocked() }
    }

    fun stopAsync() {
        val p = process
        process = null
        loadedKey = ""
        _runState.value = ServerRunState.Stopped
        if (p != null) {
            runCatching { p.destroy() }
        }
    }

    private fun stopLocked() {
        val p = process
        process = null
        loadedKey = ""
        _runState.value = ServerRunState.Stopped
        if (p != null) {
            runCatching {
                p.destroy()
                if (!p.waitFor(1500L, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                    p.destroyForcibly()
                }
            }
        }
    }

    private suspend fun isHealthy(): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL("http://$HOST:$PORT/health").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 800
                readTimeout = 800
            }
            try {
                conn.responseCode in 200..299
            } finally {
                conn.disconnect()
            }
        }.getOrDefault(false)
    }

    companion object {
        private const val TAG = "PrismMangaLLM"
        const val BINARY_NAME = "libprism_llama_server.so"
        const val HOST = "127.0.0.1"
        const val PORT = 18765
        private const val START_TIMEOUT_MS = 90_000L
        private const val IDLE_STOP_MS = 2 * 60_000L
    }
}
