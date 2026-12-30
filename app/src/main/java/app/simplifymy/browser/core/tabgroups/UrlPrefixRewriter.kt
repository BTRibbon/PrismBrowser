package app.simplifymy.browser.core.tabgroups

import java.net.URI

/**
 * Rewrites the host or host+path prefix of saved URLs (e.g. `youtube.com` -> `somethingelse.net`,
 * `https://old.site/a` -> `https://new.site/b`), preserving scheme, port, path, query, and `#fragment`.
 */
object UrlPrefixRewriter {

    fun rewriteUrlPrefix(url: String, rawOldPrefix: String, rawNewPrefix: String): String? {
        val trimmedUrl = url.trim()
        val oldIn = rawOldPrefix.trim().trimEnd('/')
        val newIn = rawNewPrefix.trim().trimEnd('/')
        if (trimmedUrl.isEmpty() || oldIn.isEmpty() || newIn.isEmpty()) return null

        val uri = runCatching { URI(trimmedUrl) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.lowercase() ?: return null

        val hasExplicitOldScheme = oldIn.startsWith("http://", ignoreCase = true) || oldIn.startsWith("https://", ignoreCase = true)
        val hasExplicitNewScheme = newIn.startsWith("http://", ignoreCase = true) || newIn.startsWith("https://", ignoreCase = true)

        val oldClean = oldIn
            .removePrefix("https://").removePrefix("http://")
            .removePrefix("HTTPS://").removePrefix("HTTP://")
        val newClean = newIn
            .removePrefix("https://").removePrefix("http://")
            .removePrefix("HTTPS://").removePrefix("HTTP://")

        val oldSlash = oldClean.indexOf('/')
        val oldHost = (if (oldSlash >= 0) oldClean.substring(0, oldSlash) else oldClean).lowercase()
        val oldPathPrefix = if (oldSlash >= 0) oldClean.substring(oldSlash).trimEnd('/') else ""
        if (oldHost.isEmpty()) return null

        val newScheme = if (hasExplicitNewScheme) {
            newIn.substringBefore("://").lowercase()
        } else {
            scheme
        }
        if (newScheme != "http" && newScheme != "https") return null
        val newSlash = newClean.indexOf('/')
        val newHostRaw = if (newSlash >= 0) newClean.substring(0, newSlash) else newClean
        val newPathPrefix = if (newSlash >= 0) newClean.substring(newSlash).trimEnd('/') else ""
        if (newHostRaw.isEmpty() || newHostRaw.contains('@') || newHostRaw.any { it.isWhitespace() || it.isISOControl() }) {
            return null
        }
        if (newPathPrefix.any { it.isWhitespace() || it.isISOControl() }) return null

        if (hasExplicitOldScheme) {
            val oldScheme = oldIn.substringBefore("://").lowercase()
            if (oldScheme != scheme) return null
        }

        // Case-insensitive host match, supporting optional `www.` prefix and subdomains when matching bare host
        val oldHostNoWww = oldHost.removePrefix("www.")
        val hostNoWww = host.removePrefix("www.")
        val matchedHost: String?
        val newHostFinal: String
        when {
            host == oldHost -> {
                matchedHost = host
                newHostFinal = newHostRaw
            }
            hostNoWww == oldHostNoWww -> {
                matchedHost = host
                val keepWww = host.startsWith("www.") && !newHostRaw.startsWith("www.", ignoreCase = true)
                newHostFinal = if (keepWww && oldHost.startsWith("www.")) "www.$newHostRaw" else newHostRaw
            }
            host.endsWith(".$oldHostNoWww") -> {
                val sub = host.removeSuffix(".$oldHostNoWww")
                matchedHost = host
                newHostFinal = "$sub.${newHostRaw.removePrefix("www.")}"
            }
            else -> {
                matchedHost = null
                newHostFinal = newHostRaw
            }
        }
        if (matchedHost == null) return null

        val rawPath = uri.rawPath.orEmpty()
        val updatedPath = if (oldPathPrefix.isEmpty()) {
            if (newPathPrefix.isEmpty()) rawPath else "$newPathPrefix$rawPath"
        } else {
            if (rawPath == oldPathPrefix || rawPath.startsWith("$oldPathPrefix/")) {
                newPathPrefix + rawPath.removePrefix(oldPathPrefix)
            } else {
                return null
            }
        }

        val portPart = if (uri.port > 0 && !newHostFinal.contains(':')) ":${uri.port}" else ""
        val queryPart = uri.rawQuery?.let { "?$it" }.orEmpty()
        val fragPart = uri.rawFragment?.let { "#$it" }.orEmpty()
        val rewritten = "$newScheme://$newHostFinal$portPart$updatedPath$queryPart$fragPart"
        val validated = runCatching { URI(rewritten) }.getOrNull() ?: return null
        if (validated.scheme?.lowercase() !in setOf("http", "https") || validated.host.isNullOrBlank()) return null
        return rewritten.takeIf { it != trimmedUrl }
    }

    fun mostCommonHost(urls: List<String>): String {
        val counts = LinkedHashMap<String, Int>()
        for (u in urls) {
            val host = runCatching { URI(u).host?.lowercase()?.removePrefix("www.") }.getOrNull() ?: continue
            if (host.isBlank() || host == "prism-manga.local") continue
            counts[host] = (counts[host] ?: 0) + 1
        }
        return counts.maxByOrNull { it.value }?.key.orEmpty()
    }
}
