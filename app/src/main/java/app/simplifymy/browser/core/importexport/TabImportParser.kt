package app.simplifymy.browser.core.importexport

import app.simplifymy.browser.core.tabgroups.UrlNormalizer
import org.json.JSONArray
import org.json.JSONObject

data class ImportedTab(val title: String, val url: String)

data class ImportedTabGroup(val name: String, val tabs: List<ImportedTab>)

/**
 * Pure Kotlin multi-format tab group importer for Chrome & Edge migration:
 * 1. Netscape Bookmarks HTML (preserves EVERY `<H3>` folder as a separate Tab Group!)
 * 2. JSON formats:
 *    - PrismBrowser export JSON (`{"groups": [{"name": "...", "tabs": [{"title","url"}]}]}`)
 *    - Chrome/Edge desktop `Bookmarks` JSON (`{"roots": {...}}`)
 *    - Tab Session Manager / Edge Collections JSON arrays
 * 3. Plain text / multi-URL / Android Share Sheet dumps (`http(s)://...` extraction)
 */
object TabImportParser {
    private val URL_REGEX = Regex("""https?://[^\s<>"'\)\]]+""", RegexOption.IGNORE_CASE)
    private val H3_REGEX = Regex("""<h3[^>]*>(.*?)</h3>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val ANCHOR_REGEX = Regex("""<a\s+[^>]*href=["']([^"']+)["'][^>]*>(.*?)</a>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val CLOSE_DL_REGEX = Regex("""</dl>""", RegexOption.IGNORE_CASE)
    private val OPEN_DL_REGEX = Regex("""<dl[^>]*>""", RegexOption.IGNORE_CASE)
    private val HTML_TAG_REGEX = Regex("""<[^>]+>""")

    fun parse(raw: String, fallbackGroupName: String = "Imported Tabs"): List<ImportedTabGroup> {
        val text = raw.trim()
        if (text.isEmpty()) return emptyList()

        // Try JSON first
        if (text.startsWith("{") || text.startsWith("[")) {
            val jsonGroups = parseJson(text, fallbackGroupName)
            if (jsonGroups.isNotEmpty()) return jsonGroups
        }

        // Try Netscape Bookmarks HTML
        if (text.contains("<a ", ignoreCase = true) && text.contains("href=", ignoreCase = true)) {
            val htmlGroups = parseNetscapeHtml(text, fallbackGroupName)
            if (htmlGroups.isNotEmpty()) return htmlGroups
        }

        // Fallback: plain text / multi-URL share dump
        return parsePlainText(text, fallbackGroupName)
    }

    fun parseNetscapeHtml(html: String, fallbackGroupName: String = "Imported Tabs"): List<ImportedTabGroup> {
        val groups = linkedMapOf<String, MutableList<ImportedTab>>()
        val folderStack = ArrayDeque<String>()
        var pendingFolderName: String? = null

        val tokens = Regex(
            """<h3[^>]*>.*?</h3>|<a\s+[^>]*href=["'][^"']+["'][^>]*>.*?</a>|<dl[^>]*>|</dl>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        ).findAll(html)

        for (match in tokens) {
            val token = match.value
            when {
                H3_REGEX.matches(token) -> {
                    val name = cleanHtml(H3_REGEX.find(token)?.groupValues?.get(1).orEmpty())
                    if (name.isNotEmpty()) pendingFolderName = name
                }
                OPEN_DL_REGEX.matches(token) -> {
                    val next = pendingFolderName
                    if (next != null) {
                        folderStack.addLast(next)
                        pendingFolderName = null
                    }
                }
                CLOSE_DL_REGEX.matches(token) -> {
                    if (folderStack.isNotEmpty()) folderStack.removeLast()
                    pendingFolderName = null
                }
                ANCHOR_REGEX.matches(token) -> {
                    val m = ANCHOR_REGEX.find(token) ?: continue
                    val url = m.groupValues[1].trim()
                    if (!UrlNormalizer.isWebUrl(url)) continue
                    val title = cleanHtml(m.groupValues[2]).ifBlank { UrlNormalizer.domainOf(url) }
                    val groupName = folderStack.lastOrNull() ?: fallbackGroupName
                    val list = groups.getOrPut(groupName) { mutableListOf() }
                    val norm = UrlNormalizer.normalize(url)
                    if (list.none { UrlNormalizer.normalize(it.url) == norm }) {
                        list.add(ImportedTab(title, url))
                    }
                }
            }
        }
        return groups.entries
            .filter { it.value.isNotEmpty() }
            .map { ImportedTabGroup(it.key, it.value) }
    }

    fun parseJson(jsonText: String, fallbackGroupName: String = "Imported Tabs"): List<ImportedTabGroup> = runCatching {
        val trimmed = jsonText.trim()
        if (trimmed.startsWith("{")) {
            val root = JSONObject(trimmed)
            // 1. PrismBrowser export format: { "groups": [ { "name": "...", "tabs": [...] } ] }
            root.optJSONArray("groups")?.let { arr ->
                return@runCatching parseGroupArray(arr, fallbackGroupName)
            }
            // 2. Chrome/Edge Desktop Bookmarks JSON: { "roots": { ... } }
            root.optJSONObject("roots")?.let { roots ->
                val out = mutableListOf<ImportedTabGroup>()
                roots.keys().forEach { key ->
                    val node = roots.optJSONObject(key) ?: return@forEach
                    walkBookmarkNode(node, "", out)
                }
                return@runCatching out
            }
            // 3. Single group or Edge Collection object with items/tabs
            val items = root.optJSONArray("tabs") ?: root.optJSONArray("items") ?: root.optJSONArray("bookmarks")
            if (items != null) {
                val tabs = parseTabArray(items)
                if (tabs.isNotEmpty()) {
                    val name = root.optString("name").ifBlank { root.optString("title").ifBlank { fallbackGroupName } }
                    return@runCatching listOf(ImportedTabGroup(name, tabs))
                }
            }
            emptyList()
        } else {
            val arr = JSONArray(trimmed)
            if (arr.length() == 0) return@runCatching emptyList()
            val first = arr.optJSONObject(0) ?: return@runCatching emptyList()
            if (first.has("tabs") || first.has("items") || first.has("windows")) {
                parseGroupArray(arr, fallbackGroupName)
            } else {
                val tabs = parseTabArray(arr)
                if (tabs.isNotEmpty()) listOf(ImportedTabGroup(fallbackGroupName, tabs)) else emptyList()
            }
        }
    }.getOrDefault(emptyList())

    fun parsePlainText(text: String, fallbackGroupName: String = "Imported Tabs"): List<ImportedTabGroup> {
        val seen = mutableSetOf<String>()
        val tabs = mutableListOf<ImportedTab>()
        text.lines().forEach { line ->
            val matches = URL_REGEX.findAll(line).toList()
            matches.forEach { m ->
                val url = m.value.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '}', '"', '\'')
                if (!UrlNormalizer.isWebUrl(url)) return@forEach
                val norm = UrlNormalizer.normalize(url)
                if (!seen.add(norm)) return@forEach
                // If line has text before the URL (like OneTab "https://... | Title" or "Title - https://...")
                val title = when {
                    line.contains('|') -> line.substringAfter('|').trim()
                    m.range.first > 2 -> line.substring(0, m.range.first).trim(' ', '-', '—', '•', '*', '|', ':')
                    else -> ""
                }.ifBlank { UrlNormalizer.domainOf(url) }
                tabs.add(ImportedTab(title, url))
            }
        }
        return if (tabs.isNotEmpty()) listOf(ImportedTabGroup(fallbackGroupName, tabs)) else emptyList()
    }

    private fun parseGroupArray(arr: JSONArray, fallbackGroupName: String): List<ImportedTabGroup> {
        val out = mutableListOf<ImportedTabGroup>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val name = obj.optString("name").ifBlank { obj.optString("title").ifBlank { "$fallbackGroupName ${i + 1}" } }
            val tabsArr = obj.optJSONArray("tabs") ?: obj.optJSONArray("items")
            if (tabsArr != null) {
                val tabs = parseTabArray(tabsArr)
                if (tabs.isNotEmpty()) out.add(ImportedTabGroup(name, tabs))
            }
        }
        return out
    }

    private fun parseTabArray(arr: JSONArray): List<ImportedTab> {
        val seen = mutableSetOf<String>()
        val out = mutableListOf<ImportedTab>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val url = obj.optString("url").ifBlank { obj.optString("href") }.trim()
            if (!UrlNormalizer.isWebUrl(url)) continue
            val norm = UrlNormalizer.normalize(url)
            if (!seen.add(norm)) continue
            val title = obj.optString("title").ifBlank { obj.optString("name").ifBlank { UrlNormalizer.domainOf(url) } }.trim()
            out.add(ImportedTab(title, url))
        }
        return out
    }

    private fun walkBookmarkNode(node: JSONObject, prefix: String, out: MutableList<ImportedTabGroup>) {
        if (node.optString("type") != "folder") return
        val name = node.optString("name").trim()
        val fullName = if (prefix.isNotEmpty() && name.isNotEmpty()) "$prefix / $name" else name.ifEmpty { prefix }
        val children = node.optJSONArray("children") ?: return
        val direct = mutableListOf<ImportedTab>()
        val seen = mutableSetOf<String>()
        val subfolders = mutableListOf<JSONObject>()
        for (i in 0 until children.length()) {
            val child = children.optJSONObject(i) ?: continue
            when (child.optString("type")) {
                "url" -> {
                    val url = child.optString("url").trim()
                    if (!UrlNormalizer.isWebUrl(url)) continue
                    val norm = UrlNormalizer.normalize(url)
                    if (!seen.add(norm)) continue
                    val title = child.optString("name").trim().ifBlank { UrlNormalizer.domainOf(url) }
                    direct.add(ImportedTab(title, url))
                }
                "folder" -> subfolders.add(child)
            }
        }
        if (direct.isNotEmpty()) {
            out.add(ImportedTabGroup(fullName.ifBlank { "Imported" }, direct))
        }
        subfolders.forEach { walkBookmarkNode(it, fullName, out) }
    }

    private fun cleanHtml(input: String): String = input
        .replace(HTML_TAG_REGEX, "")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&nbsp;", " ")
        .trim()
}
