package app.simplifymy.browser.core.manga

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URI
import java.net.URL

sealed class PcAiConnectionState {
    data object Offline : PcAiConnectionState()
    data object Checking : PcAiConnectionState()
    data class Ready(
        val endpointUrl: String,
        val modelName: String,
        val gpuName: String,
        val supportsVision: Boolean,
        val latencyMs: Long,
        val source: String, // "udp", "usb", "emulator", "lan"
    ) : PcAiConnectionState()
}

/**
 * Zero-config discovery for the user's PC RTX 5060 Manga AI server (`Start-PrismMangaPC.bat`).
 * Listens for UDP beacons on port `18766` AND actively probes `127.0.0.1:18767` (USB adb reverse),
 * `10.0.2.2:18767` (Android Emulator), and the saved LAN host (`:18767` & LM Studio `:1234`).
 */
class PcAiDiscoveryManager(
    private val scope: CoroutineScope,
    private val customEndpointProvider: () -> String,
) {
    private val _state = MutableStateFlow<PcAiConnectionState>(PcAiConnectionState.Offline)
    val state: StateFlow<PcAiConnectionState> = _state.asStateFlow()

    @Volatile
    private var lastBeaconHost: String? = null

    @Volatile
    private var lastBeaconPort: Int = PROXY_PORT

    private var udpJob: Job? = null
    private var pollJob: Job? = null

    fun start() {
        if (udpJob == null) {
            udpJob = scope.launch(Dispatchers.IO) { runUdpListener() }
        }
        if (pollJob == null) {
            pollJob = scope.launch(Dispatchers.IO) {
                while (isActive) {
                    probeNow(silent = true)
                    delay(POLL_INTERVAL_MS)
                }
            }
        }
    }

    fun stop() {
        udpJob?.cancel()
        pollJob?.cancel()
        udpJob = null
        pollJob = null
    }

    fun activeReady(): PcAiConnectionState.Ready? = _state.value as? PcAiConnectionState.Ready

    suspend fun probeNow(silent: Boolean = false): PcAiConnectionState = withContext(Dispatchers.IO) {
        if (!silent && _state.value !is PcAiConnectionState.Ready) {
            _state.value = PcAiConnectionState.Checking
        }

        val candidates = LinkedHashMap<String, String>() // baseUrl -> source
        candidates["http://127.0.0.1:$PROXY_PORT"] = "usb"
        lastBeaconHost?.let { h ->
            candidates["http://$h:$lastBeaconPort"] = "udp"
        }
        candidates["http://10.0.2.2:$PROXY_PORT"] = "emulator"

        val saved = customEndpointProvider().replace(" ", "").trim()
        if (saved.isNotEmpty()) {
            runCatching {
                val uri = URI(if (saved.contains("://")) saved else "http://$saved")
                val host = uri.host
                if (!host.isNullOrBlank()) {
                    candidates["http://$host:$PROXY_PORT"] = "lan"
                    val port = if (uri.port > 0) uri.port else 1234
                    candidates["http://$host:$port"] = "lan"
                }
            }
        }

        for ((base, source) in candidates) {
            val found = probeBase(base, source)
            if (found != null) {
                val prev = _state.value
                if (prev !is PcAiConnectionState.Ready || prev.endpointUrl != found.endpointUrl || prev.modelName != found.modelName) {
                    Log.i(TAG, "PC AI READY [$source]: ${found.endpointUrl} model=${found.modelName} (${found.latencyMs}ms)")
                }
                _state.value = found
                return@withContext found
            }
        }

        if (_state.value !is PcAiConnectionState.Offline) {
            Log.i(TAG, "PC AI Offline")
        }
        _state.value = PcAiConnectionState.Offline
        PcAiConnectionState.Offline
    }

    private fun probeBase(baseUrl: String, source: String): PcAiConnectionState.Ready? {
        // 1. Prefer PrismMangaPC `/status` endpoint; never fall through to `/v1/models` if it reports not-ready
        val statusRes = httpGet("$baseUrl/status", 1_200)
        if (statusRes != null && statusRes.second.isNotBlank()) {
            val obj = runCatching { JSONObject(statusRes.second) }.getOrNull()
            if (obj != null && obj.optString("service") == "prism-manga-pc") {
                if (statusRes.first in 200..299 && obj.optBoolean("ready", false)) {
                    val model = obj.optString("model", "local-model").ifBlank { "local-model" }
                    val gpu = obj.optString("gpu", "PC GPU")
                    val vision = obj.optBoolean("vision", false)
                    // Always use the reachable probe host (e.g. 127.0.0.1 for USB adb reverse, 10.0.2.2 for emulator, LAN IP for Wi-Fi)
                    val ep = "$baseUrl/v1/chat/completions"
                    return PcAiConnectionState.Ready(
                        endpointUrl = ep,
                        modelName = model,
                        gpuName = gpu,
                        supportsVision = vision,
                        latencyMs = statusRes.third,
                        source = source,
                    )
                }
                return null
            }
        }
        // 2. Fallback: direct LM Studio `/api/v0/models` (only reports models with state=="loaded")
        val v0Res = httpGet("$baseUrl/api/v0/models", 1_000)
        if (v0Res != null && v0Res.first in 200..299) {
            val obj = runCatching { JSONObject(v0Res.second) }.getOrNull()
            val arr = obj?.optJSONArray("data")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val m = arr.optJSONObject(i) ?: continue
                    val state = m.optString("state")
                    val type = m.optString("type")
                    if (state == "loaded" && (type == "llm" || type == "vlm")) {
                        val id = m.optString("id", "").ifBlank { "local-model" }
                        return PcAiConnectionState.Ready(
                            endpointUrl = "$baseUrl/v1/chat/completions",
                            modelName = id,
                            gpuName = "LM Studio",
                            supportsVision = type == "vlm" || id.contains("vl", true) || id.contains("qwen3.5", true) || id.contains("gemma-4", true),
                            latencyMs = v0Res.third,
                            source = source,
                        )
                    }
                }
                return null
            }
        }
        // 3. Final fallback for non-LM-Studio OpenAI servers (only if /api/v0/models is 404)
        if (v0Res != null && v0Res.first == 404) {
            val modelsRes = httpGet("$baseUrl/v1/models", 1_000)
            if (modelsRes != null && modelsRes.first in 200..299) {
                val obj = runCatching { JSONObject(modelsRes.second) }.getOrNull()
                val arr = obj?.optJSONArray("data")
                if (arr != null && arr.length() > 0) {
                    val firstId = arr.optJSONObject(0)?.optString("id", "").orEmpty().ifBlank { "local-model" }
                    return PcAiConnectionState.Ready(
                        endpointUrl = "$baseUrl/v1/chat/completions",
                        modelName = firstId,
                        gpuName = "OpenAI Server",
                        supportsVision = firstId.contains("vl", true) || firstId.contains("qwen3.5", true) || firstId.contains("gemma-4", true),
                        latencyMs = modelsRes.third,
                        source = source,
                    )
                }
            }
        }
        return null
    }

    private suspend fun runUdpListener() {
        var socket: DatagramSocket? = null
        try {
            socket = DatagramSocket(null).apply {
                reuseAddress = true
                bind(InetSocketAddress(UDP_PORT))
                soTimeout = 3_000
            }
            val buf = ByteArray(1024)
            while (scope.isActive) {
                try {
                    val pkt = DatagramPacket(buf, buf.size)
                    socket.receive(pkt)
                    val msg = String(pkt.data, 0, pkt.length, Charsets.UTF_8)
                    val obj = runCatching { JSONObject(msg) }.getOrNull() ?: continue
                    if (obj.optString("service") != "prism-manga-pc") continue
                    val advertisedHost = obj.optString("host").takeIf { it.isNotBlank() } ?: pkt.address?.hostAddress
                    val port = obj.optInt("port", PROXY_PORT)
                    if (!advertisedHost.isNullOrBlank()) {
                        lastBeaconHost = advertisedHost
                        lastBeaconPort = port
                        if (obj.optBoolean("ready", false) && _state.value !is PcAiConnectionState.Ready) {
                            probeNow(silent = true)
                        }
                    }
                } catch (_: java.net.SocketTimeoutException) {
                    // Normal periodic timeout so coroutine checks cancellation
                }
            }
        } catch (e: Throwable) {
            Log.w(TAG, "UDP beacon listener unavailable: ${e.message}")
        } finally {
            runCatching { socket?.close() }
        }
    }

    private fun httpGet(url: String, timeoutMs: Int): Triple<Int, String, Long>? = runCatching {
        val t0 = System.currentTimeMillis()
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
        }
        try {
            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.let { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use(BufferedReader::readText) }
                .orEmpty()
            Triple(code, body, (System.currentTimeMillis() - t0).coerceAtLeast(1L))
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    companion object {
        private const val TAG = "PrismPcAI"
        const val PROXY_PORT = 18767
        const val UDP_PORT = 18766
        private const val POLL_INTERVAL_MS = 4_000L
    }
}
