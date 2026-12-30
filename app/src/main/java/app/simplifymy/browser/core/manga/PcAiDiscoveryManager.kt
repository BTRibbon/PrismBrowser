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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
        val activeProfile: String = "",
        val availableProfiles: Map<String, String> = emptyMap(),
        val switching: Boolean = false,
        val targetProfile: String = "",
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
    private val desiredTaskProvider: () -> Pair<app.simplifymy.browser.core.settings.MangaTargetLang, Boolean> = {
        app.simplifymy.browser.core.settings.MangaTargetLang.Vietnamese to true
    },
    private val preferPcProvider: () -> Boolean = { true },
) {
    private val _state = MutableStateFlow<PcAiConnectionState>(PcAiConnectionState.Offline)
    val state: StateFlow<PcAiConnectionState> = _state.asStateFlow()

    private val syncMutex = Mutex()

    @Volatile
    private var isSyncingProfile = false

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

    private fun baseUrlFromEndpoint(endpointUrl: String): String =
        endpointUrl.substringBefore("/v1/").trimEnd('/')

    private fun parseProfilesMap(obj: JSONObject): Map<String, String> {
        val profObj = obj.optJSONObject("availableProfiles") ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        val keys = profObj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = profObj.optString(k, "").trim()
            if (k.isNotBlank() && v.isNotBlank()) out[k] = v
        }
        return out
    }

    /**
     * Dynamically asks PrismMangaPC to hot-swap its loaded uncensored VLM to match the current
     * translation task (VI -> Gemma 4 E4B Heretic, EN -> Qwen3.5 4B Uncensored Q6_K).
     */
    suspend fun syncProfileForTask(
        targetLang: app.simplifymy.browser.core.settings.MangaTargetLang,
        wantVision: Boolean,
    ): PcAiConnectionState.Ready? = withContext(Dispatchers.IO) {
        if (targetLang == app.simplifymy.browser.core.settings.MangaTargetLang.Romaji) {
            return@withContext activeReady()
        }
        syncMutex.withLock {
            val current = activeReady() ?: return@withLock null
            val baseUrl = baseUrlFromEndpoint(current.endpointUrl)
            val langCode = if (targetLang == app.simplifymy.browser.core.settings.MangaTargetLang.English) "en" else "vi"
            // Fast path: already on matching profile & not switching
            if (!current.switching && current.activeProfile == langCode && current.modelName.isNotBlank() && (!wantVision || current.supportsVision)) {
                return@withLock current
            }
            val expectedModel = current.availableProfiles[langCode]
            if (!expectedModel.isNullOrBlank() && current.activeProfile == langCode && current.modelName.equals(expectedModel, ignoreCase = true)) {
                return@withLock current
            }

            isSyncingProfile = true
            try {
                // Optimistically mark UI as switching while PC hot-swaps models
                _state.value = current.copy(switching = true, targetProfile = langCode)
                val payload = JSONObject()
                    .put("lang", langCode)
                    .put("vision", wantVision)
                    .toString()
                val res = httpPostJson("$baseUrl/select-profile", payload, connectTimeoutMs = 3_000, readTimeoutMs = 35_000)
                if (res != null && res.first in 200..299) {
                    val obj = runCatching { JSONObject(res.second) }.getOrNull()
                    if (obj != null && obj.optString("service") == "prism-manga-pc") {
                        val updated = PcAiConnectionState.Ready(
                            endpointUrl = "$baseUrl/v1/chat/completions",
                            modelName = obj.optString("model", current.modelName).ifBlank { current.modelName },
                            gpuName = obj.optString("gpu", current.gpuName),
                            supportsVision = obj.optBoolean("vision", current.supportsVision),
                            latencyMs = res.third,
                            source = current.source,
                            activeProfile = obj.optString("activeProfile", langCode),
                            availableProfiles = parseProfilesMap(obj).ifEmpty { current.availableProfiles },
                            switching = obj.optBoolean("switching", false),
                            targetProfile = obj.optString("targetProfile", ""),
                        )
                        Log.i(TAG, "PC AI synced profile=$langCode model=${updated.modelName} vision=${updated.supportsVision} switched=${obj.optBoolean("switched", false)} (${obj.optLong("switchMs", 0L)}ms)")
                        _state.value = updated
                        return@withLock updated
                    }
                } else if (res != null && res.first == 404) {
                    // Older PrismMangaPC or direct LM Studio endpoint without /select-profile
                    _state.value = current.copy(switching = false, targetProfile = "")
                    return@withLock current
                }
                Log.w(TAG, "PC AI syncProfileForTask($langCode) failed: http=${res?.first}")
                _state.value = current.copy(switching = false, targetProfile = "")
                current
            } finally {
                isSyncingProfile = false
            }
        }
    }

    suspend fun probeNow(silent: Boolean = false): PcAiConnectionState = withContext(Dispatchers.IO) {
        if (silent && isSyncingProfile) {
            return@withContext _state.value
        }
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
                if (isSyncingProfile) {
                    return@withContext _state.value
                }
                val prev = _state.value
                if (prev !is PcAiConnectionState.Ready || prev.endpointUrl != found.endpointUrl || prev.modelName != found.modelName) {
                    Log.i(TAG, "PC AI READY [$source]: ${found.endpointUrl} model=${found.modelName} profile=${found.activeProfile} (${found.latencyMs}ms)")
                }
                _state.value = found
                // Auto-sync PC model if user's current language differs from PC's active profile
                if (preferPcProvider() && !found.switching && found.availableProfiles.isNotEmpty()) {
                    val (desiredLang, wantVision) = desiredTaskProvider()
                    if (desiredLang != app.simplifymy.browser.core.settings.MangaTargetLang.Romaji) {
                        val desiredCode = if (desiredLang == app.simplifymy.browser.core.settings.MangaTargetLang.English) "en" else "vi"
                        if (found.activeProfile.isNotBlank() && found.activeProfile != desiredCode) {
                            scope.launch { syncProfileForTask(desiredLang, wantVision) }
                        }
                    }
                }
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
                val isReady = statusRes.first in 200..299 && obj.optBoolean("ready", false)
                val isSwitching = obj.optBoolean("switching", false)
                if (isReady || isSwitching) {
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
                        activeProfile = obj.optString("activeProfile", ""),
                        availableProfiles = parseProfilesMap(obj),
                        switching = isSwitching,
                        targetProfile = obj.optString("targetProfile", ""),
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

    private fun httpPostJson(url: String, jsonBody: String, connectTimeoutMs: Int, readTimeoutMs: Int): Triple<Int, String, Long>? = runCatching {
        val t0 = System.currentTimeMillis()
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        }
        try {
            conn.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.let { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use(BufferedReader::readText) }
                .orEmpty()
            Triple(code, body, (System.currentTimeMillis() - t0).coerceAtLeast(1L))
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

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

        fun formatShortModelLabel(modelKey: String): String {
            val base = modelKey.substringAfterLast('/').trim()
            return when {
                base.startsWith("gemma-4-e4b", ignoreCase = true) -> "Gemma 4 E4B"
                base.startsWith("qwen3.5-4b", ignoreCase = true) -> "Qwen3.5 4B"
                base.startsWith("qwen3.5-9b", ignoreCase = true) -> "Qwen3.5 9B"
                base.startsWith("qwen3-8b", ignoreCase = true) -> "Qwen3 8B"
                base.length > 18 -> base.take(18)
                base.isNotEmpty() -> base
                else -> "PC AI"
            }
        }
    }
}
