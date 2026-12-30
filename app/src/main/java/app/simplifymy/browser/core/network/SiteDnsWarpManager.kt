package app.simplifymy.browser.core.network

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.util.Log
import app.simplifymy.browser.core.settings.SiteNetworkMode
import org.json.JSONObject
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import java.net.URI

/**
 * Manages built-in Cloudflare 1.1.1.1 DNS-over-HTTPS (GeckoView TRR) globally and per-domain,
 * plus per-domain Cloudflare WARP 1.1.1.1 VPN status detection and 1-tap handoff.
 */
object SiteDnsWarpManager {
    private const val TAG = "PrismDnsWarp"
    const val CLOUDFLARE_DOH_URI = "https://1.1.1.1/dns-query"
    const val WARP_PACKAGE = "com.cloudflare.onedotonedotonedotone"

    fun normalizeHost(urlOrHost: String): String {
        val raw = urlOrHost.trim()
        if (raw.isEmpty()) return ""
        val parsed = runCatching {
            if (raw.contains("://")) URI(raw).host else URI("https://$raw").host
        }.getOrNull()
        return (parsed ?: raw.substringBefore('/').substringBefore('?'))
            .lowercase()
            .removePrefix("www.")
            .trim()
    }

    fun parseRules(json: String): Map<String, SiteNetworkMode> {
        if (json.isBlank() || json == "{}") return emptyMap()
        return runCatching {
            val obj = JSONObject(json)
            val out = LinkedHashMap<String, SiteNetworkMode>(obj.length())
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = normalizeHost(keys.next())
                val modeName = obj.optString(k, "")
                val mode = SiteNetworkMode.entries.find { it.name == modeName }
                if (k.isNotEmpty() && mode != null && mode != SiteNetworkMode.Default) {
                    out[k] = mode
                }
            }
            out
        }.getOrDefault(emptyMap())
    }

    fun serializeRules(rules: Map<String, SiteNetworkMode>): String {
        val obj = JSONObject()
        for ((host, mode) in rules) {
            val clean = normalizeHost(host)
            if (clean.isNotEmpty() && mode != SiteNetworkMode.Default) {
                obj.put(clean, mode.name)
            }
        }
        return obj.toString()
    }

    fun modeForUrl(url: String, rules: Map<String, SiteNetworkMode>): SiteNetworkMode {
        val host = normalizeHost(url)
        if (host.isEmpty() || rules.isEmpty()) return SiteNetworkMode.Default
        rules[host]?.let { return it }
        // Parent domain fallback (e.g. `a2.hitomi.la` matches rule `hitomi.la`)
        var candidate = host
        while (candidate.contains('.')) {
            candidate = candidate.substringAfter('.')
            rules[candidate]?.let { return it }
        }
        return SiteNetworkMode.Default
    }

    fun withRule(rulesJson: String, urlOrHost: String, mode: SiteNetworkMode): String {
        val map = LinkedHashMap(parseRules(rulesJson))
        val host = normalizeHost(urlOrHost)
        if (host.isEmpty()) return rulesJson
        if (mode == SiteNetworkMode.Default) {
            map.remove(host)
        } else {
            map[host] = mode
        }
        return serializeRules(map)
    }

    fun isLocalOrPrivate(host: String): Boolean {
        val h = host.trim().lowercase()
        if (h.isEmpty() || h == "localhost" || h == "127.0.0.1" || h == "::1" || h == "[::1]") return true
        if (h.startsWith("127.") || h.startsWith("10.") || h.startsWith("192.168.")) return true
        if (h.startsWith("172.")) {
            val second = h.removePrefix("172.").substringBefore('.').toIntOrNull()
            if (second != null && second in 16..31) return true
        }
        return h.endsWith(".local") || h.endsWith(".lan")
    }

    @Volatile
    private var lastAppliedTrrMode: Int = -1

    /**
     * Applies global GeckoView DoH 1.1.1.1 ONLY from [globalDns1111].
     * Per-site `Dns1111`, `Warp1111`, and `AutoFastest` rules are enforced strictly per-tab
     * by `PerSiteNetworkRouter` + `prism-warp-router@btr.com` without affecting other tabs!
     */
    fun applyRuntimeDns(runtime: GeckoRuntime, activeUrl: String, globalDns1111: Boolean, rulesJson: String): SiteNetworkMode {
        val rules = parseRules(rulesJson)
        val siteMode = modeForUrl(activeUrl, rules)
        val targetMode = if (globalDns1111) {
            GeckoRuntimeSettings.TRR_MODE_FIRST
        } else {
            GeckoRuntimeSettings.TRR_MODE_OFF
        }
        if (lastAppliedTrrMode != targetMode) {
            lastAppliedTrrMode = targetMode
            runCatching {
                runtime.settings.setDohAutoselectEnabled(false)
                runtime.settings.setTrustedRecursiveResolverUri(CLOUDFLARE_DOH_URI)
                runtime.settings.setTrustedRecursiveResolverMode(targetMode)
                Log.i(TAG, "Applied global GeckoView DoH 1.1.1.1 mode=$targetMode (global=$globalDns1111)")
            }.onFailure { err ->
                Log.w(TAG, "Failed applying TRR settings: ${err.message}")
            }
        }
        return siteMode
    }

    fun isSystemVpnActive(context: Context): Boolean = runCatching {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return@runCatching false
        val active = cm.activeNetwork ?: return@runCatching false
        val caps = cm.getNetworkCapabilities(active) ?: return@runCatching false
        caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    }.getOrDefault(false)

    fun isWarpAppInstalled(context: Context): Boolean = runCatching {
        context.packageManager.getLaunchIntentForPackage(WARP_PACKAGE) != null
    }.getOrDefault(false)

    fun launchCloudflareWarp(context: Context): Boolean {
        val pm = context.packageManager
        val launchIntent = pm.getLaunchIntentForPackage(WARP_PACKAGE)
        return if (launchIntent != null) {
            runCatching {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launchIntent)
                true
            }.getOrDefault(false)
        } else {
            runCatching {
                val storeIntent = Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("market://details?id=$WARP_PACKAGE"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(storeIntent)
                false
            }.getOrElse {
                runCatching {
                    val webIntent = Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://one.one.one.one/"),
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(webIntent)
                }
                false
            }
        }
    }
}
