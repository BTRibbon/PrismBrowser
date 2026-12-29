package app.simplifymy.browser.core.tabgroups

import java.net.URI

object UrlNormalizer {
    private val TRACKING_PARAMS = setOf(
        "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content",
        "fbclid", "gclid", "mc_cid", "mc_eid",
    )

    fun normalize(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return runCatching {
            val uri = URI(trimmed)
            val scheme = (uri.scheme ?: "https").lowercase()
            val host = (uri.host ?: return trimmed.lowercase().trimEnd('/')).lowercase().removePrefix("www.")
            val port = if (uri.port == -1 || (scheme == "https" && uri.port == 443) || (scheme == "http" && uri.port == 80)) "" else ":${uri.port}"
            val path = (uri.rawPath ?: "").trimEnd('/').ifEmpty { "" }
            val query = uri.rawQuery
                ?.split('&')
                ?.filter { it.isNotBlank() && it.substringBefore('=').lowercase() !in TRACKING_PARAMS }
                ?.takeIf { it.isNotEmpty() }
                ?.joinToString("&")
            buildString {
                append(scheme).append("://").append(host).append(port).append(path)
                if (query != null) append('?').append(query)
            }
        }.getOrElse {
            trimmed.substringBefore('#').trimEnd('/').lowercase()
        }
    }

    fun domainOf(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return runCatching {
            val uri = URI(trimmed)
            (uri.host ?: trimmed).lowercase().removePrefix("www.")
        }.getOrElse {
            trimmed.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#').lowercase().removePrefix("www.")
        }
    }

    fun isWebUrl(raw: String): Boolean {
        val t = raw.trim().lowercase()
        return t.startsWith("http://") || t.startsWith("https://")
    }
}
