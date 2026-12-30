package app.simplifymy.browser.core.network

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
import java.io.DataInputStream
import java.io.File
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Manages the embedded native Cloudflare WARP MASQUE SOCKS5 binary (`libprism_warp.so`, usque v5.0.0)
 * running purely in userspace on 127.0.0.1:18771 with ZERO Android VpnService.
 * Other apps, other browser tabs, and device networking are 100% untouched.
 *
 * Automatically probes transports fastest-first (QUIC 4500 → QUIC 8443 → HTTP/2 443) and caches
 * the working transport in SharedPreferences for <1s warm startup.
 */
class LocalWarpProxyManager(private val context: Context) {

    enum class WarpTransport(val label: String) {
        Quic4500("QUIC 4500"),
        Quic8443("QUIC 8443"),
        Http2("HTTP/2 443"),
    }

    sealed interface WarpState {
        data object Stopped : WarpState
        data object Registering : WarpState
        data class Connecting(val transport: WarpTransport) : WarpState
        data class Running(val transport: WarpTransport) : WarpState
        data class Error(val message: String) : WarpState
    }

    companion object {
        private const val TAG = "PrismWarp"
        const val HOST = "127.0.0.1"
        const val PORT = 18771
        const val BINARY_NAME = "libprism_warp.so"
        private const val PREFS = "prism_warp_prefs"
        private const val KEY_LAST_TRANSPORT = "last_transport"
    }

    private val mutex = Mutex()
    private val prefs by lazy { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    private val configDir by lazy { File(context.filesDir, "prism_warp").apply { mkdirs() } }
    private val configFile by lazy { File(configDir, "config.json") }

    private val _state = MutableStateFlow<WarpState>(WarpState.Stopped)
    val state: StateFlow<WarpState> = _state.asStateFlow()

    @Volatile
    private var process: Process? = null

    @Volatile
    private var activeTransport: WarpTransport? = null

    @Volatile
    private var lastError: String = ""

    fun isBinaryPresent(): Boolean = File(context.applicationInfo.nativeLibraryDir, BINARY_NAME).exists()

    fun isReady(): Boolean = _state.value is WarpState.Running && process?.isAlive == true

    suspend fun ensureRunning(): Boolean = mutex.withLock {
        if (process?.isAlive == true && _state.value is WarpState.Running) {
            return@withLock true
        }
        stopLocked()

        val binary = File(context.applicationInfo.nativeLibraryDir, BINARY_NAME)
        if (!binary.exists()) {
            val msg = "Missing native WARP binary ($BINARY_NAME)"
            Log.e(TAG, msg)
            _state.value = WarpState.Error(msg)
            return@withLock false
        }

        // Ensure config.json exists (one-time free Cloudflare WARP MASQUE device registration)
        if (!configFile.exists() || configFile.length() < 32L) {
            _state.value = WarpState.Registering
            val registered = registerWarpDevice(binary)
            if (!registered) {
                _state.value = WarpState.Error(lastError.ifBlank { "WARP registration failed" })
                return@withLock false
            }
        }

        // Fastest-first transport order, preferring cached working transport
        val cached = prefs.getString(KEY_LAST_TRANSPORT, null)
            ?.let { name -> WarpTransport.entries.find { it.name == name } }
        val candidates = buildList {
            if (cached != null) add(cached)
            WarpTransport.entries.forEach { if (it != cached) add(it) }
        }

        for (transport in candidates) {
            _state.value = WarpState.Connecting(transport)
            Log.i(TAG, "Trying WARP transport: ${transport.label}")
            val ok = startAndVerifyTransport(binary, transport)
            if (ok) {
                activeTransport = transport
                prefs.edit().putString(KEY_LAST_TRANSPORT, transport.name).apply()
                _state.value = WarpState.Running(transport)
                Log.i(TAG, "WARP native SOCKS5 READY on $HOST:$PORT via ${transport.label}")
                return@withLock true
            }
            stopLocked()
        }

        _state.value = WarpState.Error(lastError.ifBlank { "All WARP transports failed" })
        false
    }

    fun stop() {
        runCatching {
            val p = process
            process = null
            activeTransport = null
            p?.destroy()
            p?.destroyForcibly()
        }
        _state.value = WarpState.Stopped
        Log.i(TAG, "WARP native SOCKS5 stopped")
    }

    private fun stopLocked() {
        runCatching {
            val p = process
            process = null
            activeTransport = null
            p?.destroy()
            if (p != null && !p.waitFor(800, TimeUnit.MILLISECONDS)) {
                p.destroyForcibly()
            }
        }
    }

    private suspend fun registerWarpDevice(binary: File): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val cmd = listOf(
                binary.absolutePath,
                "register",
                "-a",
                "-c", configFile.absolutePath,
                "-n", "PrismBrowser",
                "-m", "Android",
            )
            val pb = ProcessBuilder(cmd)
                .directory(configDir)
                .redirectErrorStream(true)
            pb.environment()["LD_LIBRARY_PATH"] = context.applicationInfo.nativeLibraryDir
            val proc = pb.start()
            val out = StringBuilder()
            val readerThread = Thread({
                runCatching {
                    BufferedReader(InputStreamReader(proc.inputStream)).use { br ->
                        while (true) {
                            val line = br.readLine() ?: break
                            Log.i(TAG, "[register] $line")
                            out.appendLine(line)
                        }
                    }
                }
            }, "prism-warp-reg").apply { isDaemon = true; start() }
            val finished = proc.waitFor(25, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                lastError = "WARP registration timed out"
                return@withContext false
            }
            readerThread.join(1000)
            val ok = proc.exitValue() == 0 && configFile.exists() && configFile.length() > 32L
            if (!ok) lastError = "WARP register exit=${proc.exitValue()}: ${out.toString().takeLast(200)}"
            ok
        }.onFailure { err ->
            lastError = "WARP register error: ${err.message}"
            Log.e(TAG, lastError)
        }.getOrDefault(false)
    }

    private suspend fun startAndVerifyTransport(binary: File, transport: WarpTransport): Boolean = withContext(Dispatchers.IO) {
        val cmd = when (transport) {
            WarpTransport.Quic4500 -> listOf(
                binary.absolutePath, "socks",
                "-c", configFile.absolutePath,
                "-b", HOST, "-p", PORT.toString(),
                "-P", "4500",
                "-d", "1.1.1.1", "-d", "1.0.0.1",
            )
            WarpTransport.Quic8443 -> listOf(
                binary.absolutePath, "socks",
                "-c", configFile.absolutePath,
                "-b", HOST, "-p", PORT.toString(),
                "-P", "8443",
                "-d", "1.1.1.1", "-d", "1.0.0.1",
            )
            WarpTransport.Http2 -> listOf(
                binary.absolutePath, "socks", "--http2", "--insecure",
                "-c", configFile.absolutePath,
                "-b", HOST, "-p", PORT.toString(),
                "-d", "1.1.1.1", "-d", "1.0.0.1",
            )
        }
        val proc = runCatching {
            val pb = ProcessBuilder(cmd)
                .directory(configDir)
                .redirectErrorStream(true)
            pb.environment()["LD_LIBRARY_PATH"] = context.applicationInfo.nativeLibraryDir
            pb.start()
        }.onFailure { err ->
            lastError = "Failed spawning ${transport.label}: ${err.message}"
            Log.e(TAG, lastError)
        }.getOrNull() ?: return@withContext false
        process = proc

        val tunnelConnected = java.util.concurrent.atomic.AtomicBoolean(false)
        val tunnelFailed = java.util.concurrent.atomic.AtomicBoolean(false)
        Thread({
            runCatching {
                BufferedReader(InputStreamReader(proc.inputStream)).use { br ->
                    while (true) {
                        val line = br.readLine() ?: break
                        Log.i(TAG, "[${transport.label}] $line")
                        if (line.contains("Connected to MASQUE server", ignoreCase = true)) {
                            tunnelConnected.set(true)
                        } else if (line.contains("Failed to connect tunnel", ignoreCase = true)) {
                            tunnelFailed.set(true)
                            lastError = line.takeLast(180)
                        }
                    }
                }
            }
        }, "prism-warp-log").apply { isDaemon = true; start() }

        // Wait up to 3s for local SOCKS5 port to bind
        var bound = false
        for (i in 0 until 25) {
            if (!proc.isAlive) return@withContext false
            if (isPortListening()) {
                bound = true
                break
            }
            delay(120)
        }
        if (!bound) return@withContext false

        // Trigger & verify end-to-end WARP tunnel via Cloudflare trace over SOCKS5
        val probeOk = probeWarpTrace(timeoutMs = 6_000)
        if (!probeOk && !tunnelConnected.get()) {
            Log.w(TAG, "Transport ${transport.label} probe failed (tunnelFailed=${tunnelFailed.get()})")
            return@withContext false
        }
        probeOk || tunnelConnected.get()
    }

    private fun isPortListening(): Boolean = runCatching {
        Socket().use { s ->
            s.connect(InetSocketAddress(HOST, PORT), 300)
            true
        }
    }.getOrDefault(false)

    private fun probeWarpTrace(timeoutMs: Int): Boolean = runCatching {
        val raw = Socket()
        try {
            raw.connect(InetSocketAddress(HOST, PORT), 2_000)
            raw.soTimeout = timeoutMs
            val out = raw.getOutputStream()
            val input = DataInputStream(raw.getInputStream())
            // SOCKS5 no-auth greeting
            out.write(byteArrayOf(0x05, 0x01, 0x00))
            out.flush()
            if (input.readUnsignedByte() != 0x05 || input.readUnsignedByte() != 0x00) return@runCatching false

            // SOCKS5 CONNECT to www.cloudflare.com:443
            val host = "www.cloudflare.com".toByteArray(Charsets.UTF_8)
            out.write(byteArrayOf(0x05, 0x01, 0x00, 0x03, host.size.toByte()))
            out.write(host)
            out.write(byteArrayOf(0x01, 0xBB.toByte())) // 443
            out.flush()

            val repVer = input.readUnsignedByte()
            val rep = input.readUnsignedByte()
            input.readUnsignedByte() // RSV
            val atyp = input.readUnsignedByte()
            val skipBytes = when (atyp) {
                0x01 -> 4
                0x04 -> 16
                0x03 -> input.readUnsignedByte()
                else -> return@runCatching false
            }
            val dump = ByteArray(skipBytes + 2)
            input.readFully(dump)
            if (repVer != 0x05 || rep != 0x00) return@runCatching false

            val sslFactory = SSLSocketFactory.getDefault() as SSLSocketFactory
            val ssl = sslFactory.createSocket(raw, "www.cloudflare.com", 443, true) as SSLSocket
            ssl.soTimeout = timeoutMs
            ssl.startHandshake()
            ssl.outputStream.write(
                "GET /cdn-cgi/trace HTTP/1.1\r\nHost: www.cloudflare.com\r\nConnection: close\r\n\r\n"
                    .toByteArray(Charsets.US_ASCII),
            )
            ssl.outputStream.flush()
            val resp = ssl.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val ok = resp.contains("warp=on") || resp.contains("warp=plus")
            Log.i(TAG, "WARP trace probe ok=$ok")
            ok
        } finally {
            runCatching { raw.close() }
        }
    }.onFailure { err ->
        Log.w(TAG, "WARP trace probe error: ${err.message}")
    }.getOrDefault(false)
}
