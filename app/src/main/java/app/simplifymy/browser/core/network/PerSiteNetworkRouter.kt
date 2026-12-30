package app.simplifymy.browser.core.network

import android.content.Context
import android.util.Log
import app.simplifymy.browser.core.settings.SiteNetworkMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mozilla.components.concept.engine.webextension.MessageHandler
import mozilla.components.concept.engine.webextension.Port
import mozilla.components.concept.engine.webextension.WebExtension
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.HttpsURLConnection

/**
 * Coordinates 100% isolated per-site / per-tab routing inside PrismBrowser via the built-in
 * `prism-warp-router@btr.com` WebExtension (`browser.proxy.onRequest`):
 *  - `Dns1111` -> Local DoH 1.1.1.1 SOCKS5 (`127.0.0.1:18772`, 0 VPN hop, fastest)
 *  - `Warp1111` -> Embedded Cloudflare WARP MASQUE SOCKS5 (`127.0.0.1:18771`, bypasses DNS + SNI/DPI)
 *  - `AutoFastest` -> Probes `Dns1111` FIRST; automatically promotes to `Warp1111` if ISP resets TLS
 *  - All other tabs/sites & Android OS/apps -> `{ type: "direct" }` (zero VpnService!)
 */
class PerSiteNetworkRouter(
    private val context: Context,
    private val scope: CoroutineScope,
) {
    companion object {
        private const val TAG = "PrismPerSiteNet"
        private const val NATIVE_APP = "prism_warp_router"
    }

    val warpManager = LocalWarpProxyManager(context)
    val dohProxy = LocalDohSocksProxy()

    val warpState: StateFlow<LocalWarpProxyManager.WarpState> = warpManager.state

    private val _probeResults = MutableStateFlow<Map<String, String>>(emptyMap())
    val probeResults: StateFlow<Map<String, String>> = _probeResults.asStateFlow()

    @Volatile
    private var connectedPort: Port? = null

    @Volatile
    private var rawRulesJson: String = "{}"

    // Resolved mode for domains configured as AutoFastest
    private val autoResolvedModes = ConcurrentHashMap<String, SiteNetworkMode>()

    fun attachExtension(extension: WebExtension) {
        extension.registerBackgroundMessageHandler(
            NATIVE_APP,
            object : MessageHandler {
                override fun onPortConnected(port: Port) {
                    connectedPort = port
                    Log.i(TAG, "Connected native port to prism-warp-router")
                    pushRulesToExtension()
                }

                override fun onPortDisconnected(port: Port) {
                    if (connectedPort === port) connectedPort = null
                }

                override fun onPortMessage(message: Any, port: Port) {
                    if (message is JSONObject && message.optString("type") == "proxy_error") {
                        Log.w(TAG, "Extension proxy error: ${message.optString("error")}")
                    }
                }
            },
        )
    }

    fun syncRules(rulesJson: String) {
        rawRulesJson = rulesJson
        val rules = SiteDnsWarpManager.parseRules(rulesJson)
        val needsDoh = rules.values.any { it == SiteNetworkMode.Dns1111 || it == SiteNetworkMode.AutoFastest }
        val needsWarp = rules.values.any { it == SiteNetworkMode.Warp1111 || it == SiteNetworkMode.AutoFastest }

        // Prune auto-resolved overrides for domains removed or changed from AutoFastest
        autoResolvedModes.keys.retainAll(rules.filterValues { it == SiteNetworkMode.AutoFastest }.keys)

        if (needsDoh) {
            dohProxy.ensureRunning()
        } else {
            dohProxy.stop()
        }

        pushRulesToExtension()

        if (needsWarp) {
            scope.launch(Dispatchers.IO) {
                val ok = warpManager.ensureRunning()
                Log.i(TAG, "WARP ensureRunning=$ok state=${warpManager.state.value}")
                pushRulesToExtension()
                // Probe any AutoFastest hosts that haven't been resolved yet
                rules.filterValues { it == SiteNetworkMode.AutoFastest }.keys.forEach { host ->
                    if (!autoResolvedModes.containsKey(host)) {
                        probeAndSelectFastest(host)
                    }
                }
            }
        } else {
            warpManager.stop()
        }
    }

    /**
     * Tests `Dns1111` (fastest, 0 VPN hop) FIRST for [urlOrHost], then falls back to `Warp1111`
     * if ISP SNI/DPI blocks or resets the direct connection. Returns `(winningMode, elapsedMs)`.
     */
    suspend fun probeAndSelectFastest(urlOrHost: String): Pair<SiteNetworkMode, Long> = withContext(Dispatchers.IO) {
        val host = SiteDnsWarpManager.normalizeHost(urlOrHost)
        if (host.isEmpty()) return@withContext SiteNetworkMode.Default to 0L

        // 1. Try FASTEST path first: DoH 1.1.1.1 + Direct HTTPS
        dohProxy.ensureRunning()
        val dohStart = System.currentTimeMillis()
        val dohOk = probeHostViaSocks(host, LocalDohSocksProxy.HOST, LocalDohSocksProxy.PORT, timeoutMs = 3_800)
        val dohMs = System.currentTimeMillis() - dohStart
        if (dohOk) {
            autoResolvedModes[host] = SiteNetworkMode.Dns1111
            updateProbeLabel(host, "DNS 1.1.1.1 · ${dohMs}ms")
            pushRulesToExtension()
            Log.i(TAG, "PROBE $host -> FASTEST DNS 1.1.1.1 (${dohMs}ms)")
            return@withContext SiteNetworkMode.Dns1111 to dohMs
        }

        // 2. DNS 1.1.1.1 reset/blocked by ISP -> promote to Native WARP 1.1.1.1 MASQUE
        Log.i(TAG, "PROBE $host -> DNS 1.1.1.1 failed (${dohMs}ms), testing WARP 1.1.1.1...")
        val warpReady = warpManager.ensureRunning()
        if (warpReady) {
            val wStart = System.currentTimeMillis()
            val wOk = probeHostViaSocks(host, LocalWarpProxyManager.HOST, LocalWarpProxyManager.PORT, timeoutMs = 7_500)
            val wMs = System.currentTimeMillis() - wStart
            val tLabel = (warpManager.state.value as? LocalWarpProxyManager.WarpState.Running)?.transport?.label ?: "WARP"
            if (wOk) {
                autoResolvedModes[host] = SiteNetworkMode.Warp1111
                updateProbeLabel(host, "WARP ($tLabel) · ${wMs}ms")
                pushRulesToExtension()
                Log.i(TAG, "PROBE $host -> WARP 1.1.1.1 ($tLabel, ${wMs}ms)")
                return@withContext SiteNetworkMode.Warp1111 to wMs
            }
        }

        autoResolvedModes[host] = SiteNetworkMode.Warp1111
        updateProbeLabel(host, "WARP (fallback)")
        pushRulesToExtension()
        SiteNetworkMode.Warp1111 to 0L
    }

    suspend fun ensureModeReady(hostOrUrl: String, mode: SiteNetworkMode): Pair<SiteNetworkMode, Long> {
        val host = SiteDnsWarpManager.normalizeHost(hostOrUrl)
        return when (mode) {
            SiteNetworkMode.Default -> SiteNetworkMode.Default to 0L
            SiteNetworkMode.Dns1111 -> {
                dohProxy.ensureRunning()
                pushRulesToExtension()
                SiteNetworkMode.Dns1111 to 0L
            }
            SiteNetworkMode.Warp1111 -> {
                val t0 = System.currentTimeMillis()
                val ok = warpManager.ensureRunning()
                pushRulesToExtension()
                Log.i(TAG, "ensureModeReady(Warp1111) ok=$ok elapsed=${System.currentTimeMillis() - t0}ms")
                SiteNetworkMode.Warp1111 to (System.currentTimeMillis() - t0)
            }
            SiteNetworkMode.AutoFastest -> {
                autoResolvedModes.remove(host)
                probeAndSelectFastest(host)
            }
        }
    }

    fun effectiveModeForUrl(url: String, referer: String? = null): SiteNetworkMode {
        val rules = effectiveRulesMap()
        val m1 = SiteDnsWarpManager.modeForUrl(url, rules)
        if (m1 != SiteNetworkMode.Default) return m1
        if (!referer.isNullOrBlank()) {
            return SiteDnsWarpManager.modeForUrl(referer, rules)
        }
        return SiteNetworkMode.Default
    }

    fun javaProxyForUrl(url: String, referer: String? = null): Proxy {
        if (SiteDnsWarpManager.isLocalOrPrivate(SiteDnsWarpManager.normalizeHost(url))) return Proxy.NO_PROXY
        return when (effectiveModeForUrl(url, referer)) {
            SiteNetworkMode.Warp1111 -> if (warpManager.isReady()) {
                Proxy(Proxy.Type.SOCKS, InetSocketAddress(LocalWarpProxyManager.HOST, LocalWarpProxyManager.PORT))
            } else Proxy.NO_PROXY
            SiteNetworkMode.Dns1111 -> if (dohProxy.isRunning()) {
                Proxy(Proxy.Type.SOCKS, InetSocketAddress(LocalDohSocksProxy.HOST, LocalDohSocksProxy.PORT))
            } else Proxy.NO_PROXY
            else -> Proxy.NO_PROXY
        }
    }

    private fun effectiveRulesMap(): Map<String, SiteNetworkMode> {
        val raw = SiteDnsWarpManager.parseRules(rawRulesJson)
        if (raw.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, SiteNetworkMode>(raw.size)
        for ((host, mode) in raw) {
            out[host] = when (mode) {
                SiteNetworkMode.AutoFastest -> autoResolvedModes[host] ?: SiteNetworkMode.Warp1111
                else -> mode
            }
        }
        return out
    }

    private fun pushRulesToExtension() {
        val port = connectedPort ?: return
        val rulesObj = JSONObject()
        effectiveRulesMap().forEach { (host, mode) ->
            if (mode == SiteNetworkMode.Dns1111 || mode == SiteNetworkMode.Warp1111) {
                rulesObj.put(host, mode.name)
            }
        }
        val warpOk = warpManager.isReady()
        val dohOk = dohProxy.isRunning()
        val payload = JSONObject()
            .put("type", "sync_rules")
            .put("rules", rulesObj)
            .put("warpPort", LocalWarpProxyManager.PORT)
            .put("dohPort", LocalDohSocksProxy.PORT)
            .put("warpReady", warpOk)
            .put("dohReady", dohOk)
        runCatching {
            port.postMessage(payload)
            Log.i(TAG, "Synced rules to prism-warp-router: warpReady=$warpOk dohReady=$dohOk rules=$rulesObj")
        }.onFailure { err ->
            Log.w(TAG, "Failed posting rules to prism-warp-router: ${err.message}")
        }
    }

    private fun updateProbeLabel(host: String, label: String) {
        val next = LinkedHashMap(_probeResults.value)
        next[host] = label
        _probeResults.value = next
    }

    private fun probeHostViaSocks(host: String, proxyHost: String, proxyPort: Int, timeoutMs: Int): Boolean = runCatching {
        val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress(proxyHost, proxyPort))
        val conn = (URL("https://$host/").openConnection(proxy) as HttpsURLConnection).apply {
            requestMethod = "HEAD"
            instanceFollowRedirects = false
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            setRequestProperty("User-Agent", "Mozilla/5.0 (Android 15; Mobile; rv:145.0) Gecko/145.0 Firefox/145.0")
        }
        try {
            val code = conn.responseCode
            code in 100..599
        } finally {
            conn.disconnect()
        }
    }.onFailure { err ->
        Log.d(TAG, "Probe $host via $proxyHost:$proxyPort failed: ${err.message}")
    }.getOrDefault(false)
}
