package app.simplifymy.browser.core.previews

import org.json.JSONObject
import java.net.URI

/**
 * Global and per-domain cooldown rules to prevent rate-limiting when loading web previews.
 * Host matching strips leading `www.` and supports parent domain suffix matching
 * (e.g., `m.youtube.com` matches `youtube.com`).
 */
data class PreviewRateLimitConfig(
    val defaultDelayMs: Long = DEFAULT_DELAY_MS,
    val domainDelaysMs: Map<String, Long> = emptyMap(),
) {
    fun delayForUrl(url: String): Long {
        val host = extractNormalizedHost(url) ?: return defaultDelayMs.coerceAtLeast(0L)
        domainDelaysMs[host]?.let { return it.coerceAtLeast(0L) }
        // Match parent domain suffix (e.g., m.youtube.com -> youtube.com)
        val matched = domainDelaysMs.entries
            .filter { (ruleHost, _) -> host.endsWith(".$ruleHost") }
            .maxByOrNull { it.key.length }
        return (matched?.value ?: defaultDelayMs).coerceAtLeast(0L)
    }

    fun matchedRuleHost(url: String): String? {
        val host = extractNormalizedHost(url) ?: return null
        if (host in domainDelaysMs) return host
        return domainDelaysMs.keys
            .filter { ruleHost -> host.endsWith(".$ruleHost") }
            .maxByOrNull { it.length }
    }

    fun toJson(): String {
        val obj = JSONObject()
        domainDelaysMs.toSortedMap().forEach { (host, ms) ->
            obj.put(host, ms.coerceAtLeast(0L))
        }
        return obj.toString()
    }

    companion object {
        const val DEFAULT_DELAY_MS = 1_000L

        fun normalizeHost(raw: String): String {
            val trimmed = raw.trim().lowercase()
            if (trimmed.isEmpty()) return ""
            val withScheme = if (trimmed.contains("://")) trimmed else "https://$trimmed"
            val parsed = runCatching { URI(withScheme).host }.getOrNull()
            val candidate = (parsed ?: trimmed.substringBefore('/').substringBefore(':')).trim('.')
            return candidate.removePrefix("www.")
        }

        fun extractNormalizedHost(url: String): String? {
            val host = runCatching { URI(url.trim()).host }.getOrNull()
                ?.lowercase()
                ?.removePrefix("www.")
                ?.trim('.')
            return host?.takeIf { it.isNotEmpty() }
        }

        fun fromJson(defaultDelayMs: Long, json: String): PreviewRateLimitConfig {
            val map = LinkedHashMap<String, Long>()
            runCatching {
                val obj = JSONObject(json.ifBlank { "{}" })
                obj.keys().forEach { key ->
                    val normalized = normalizeHost(key)
                    val ms = obj.optLong(key, -1L)
                    if (normalized.isNotEmpty() && ms >= 0L) {
                        map[normalized] = ms
                    }
                }
            }
            return PreviewRateLimitConfig(
                defaultDelayMs = defaultDelayMs.coerceAtLeast(0L),
                domainDelaysMs = map,
            )
        }
    }
}
