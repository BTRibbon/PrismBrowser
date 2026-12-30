package app.simplifymy.browser.core

import app.simplifymy.browser.core.adblock.AdBlocker
import app.simplifymy.browser.core.database.PreviewMode
import app.simplifymy.browser.core.database.SavedTabEntity
import app.simplifymy.browser.core.database.SavedTabInGroup
import app.simplifymy.browser.core.database.TabGroupSortMode
import app.simplifymy.browser.core.importexport.TabImportParser
import app.simplifymy.browser.core.previews.PreviewOverwritePolicy
import app.simplifymy.browser.core.tabgroups.PinchGridMath
import app.simplifymy.browser.core.tabgroups.TabGroupSorter
import app.simplifymy.browser.core.tabgroups.UrlNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TabGroupsCoreTest {

    // ── UrlNormalizer ──

    @Test
    fun normalizeStripsTrackingWwwAndTrailingSlash() {
        val raw = "HTTPS://www.Example.com:443/article/123/?utm_source=x&id=42&fbclid=abc#section"
        assertEquals("https://example.com/article/123?id=42", UrlNormalizer.normalize(raw))
    }

    @Test
    fun normalizePreservesDistinctRoutesAndQueries() {
        val a = UrlNormalizer.normalize("https://example.com/search?q=one")
        val b = UrlNormalizer.normalize("https://example.com/search?q=two")
        assertTrue(a != b)
    }

    @Test
    fun domainOfAndIsWebUrl() {
        assertEquals("en.wikipedia.org", UrlNormalizer.domainOf("https://www.en.wikipedia.org/wiki/Samsung"))
        assertTrue(UrlNormalizer.isWebUrl("https://example.com"))
        assertTrue(UrlNormalizer.isWebUrl("http://localhost:8080"))
        assertFalse(UrlNormalizer.isWebUrl("about:blank"))
        assertFalse(UrlNormalizer.isWebUrl("javascript:alert(1)"))
    }

    // ── PreviewOverwritePolicy ──

    @Test
    fun autoCaptureNeverOverwritesCustomLockedPreviews() {
        assertTrue(PreviewOverwritePolicy.canAutoOverwrite(PreviewMode.NONE))
        assertTrue(PreviewOverwritePolicy.canAutoOverwrite(PreviewMode.OG_IMAGE))
        assertTrue(PreviewOverwritePolicy.canAutoOverwrite(PreviewMode.AUTO_VIEWPORT))

        assertFalse(PreviewOverwritePolicy.canAutoOverwrite(PreviewMode.PINNED_VIEWPORT))
        assertFalse(PreviewOverwritePolicy.canAutoOverwrite(PreviewMode.CUSTOM_CROP))
        assertFalse(PreviewOverwritePolicy.canAutoOverwrite(PreviewMode.CUSTOM_IMAGE))
    }

    @Test
    fun metadataOnlyFillsEmptyPreviews() {
        assertTrue(PreviewOverwritePolicy.canMetadataOverwrite(PreviewMode.NONE))
        assertFalse(PreviewOverwritePolicy.canMetadataOverwrite(PreviewMode.OG_IMAGE))
        assertFalse(PreviewOverwritePolicy.canMetadataOverwrite(PreviewMode.AUTO_VIEWPORT))
        assertFalse(PreviewOverwritePolicy.canMetadataOverwrite(PreviewMode.PINNED_VIEWPORT))
        assertFalse(PreviewOverwritePolicy.canMetadataOverwrite(PreviewMode.CUSTOM_CROP))
        assertFalse(PreviewOverwritePolicy.canMetadataOverwrite(PreviewMode.CUSTOM_IMAGE))
    }

    // ── PinchGridMath ──

    @Test
    fun pinchGridMathStepsAndClamps1To8() {
        assertEquals(3 to 1f, PinchGridMath.stepColumns(2, 0.75f))
        assertEquals(2 to 1f, PinchGridMath.stepColumns(3, 1.30f))
        assertEquals(1 to 1f, PinchGridMath.stepColumns(2, 1.5f))
        assertEquals(8 to 0.5f, PinchGridMath.stepColumns(8, 0.5f))
        assertEquals(1 to 1.5f, PinchGridMath.stepColumns(1, 1.5f))
        assertEquals(4 to 1.05f, PinchGridMath.stepColumns(4, 1.05f))
    }

    @Test
    fun defaultColumnsAdaptToPhoneAndTablet() {
        assertEquals(2, PinchGridMath.defaultColumnsForWidthDp(412))
        assertEquals(3, PinchGridMath.defaultColumnsForWidthDp(700))
        assertEquals(4, PinchGridMath.defaultColumnsForWidthDp(900))
        assertEquals(5, PinchGridMath.defaultColumnsForWidthDp(1280))
    }

    @Test
    fun previewWidthBucketsScaleCleanly() {
        assertEquals(180, PinchGridMath.targetPreviewWidthPx(8, 1080))
        assertEquals(320, PinchGridMath.targetPreviewWidthPx(4, 1080))
        assertEquals(720, PinchGridMath.targetPreviewWidthPx(2, 1080))
    }

    // ── TabGroupSorter ──

    private fun entry(
        id: String,
        title: String,
        domain: String,
        pos: Int,
        added: Long,
        visited: Long,
        mode: PreviewMode,
    ) = SavedTabInGroup(
        tab = SavedTabEntity(
            id = id,
            url = "https://$domain/$id",
            normalizedUrl = "https://$domain/$id",
            title = title,
            domain = domain,
            previewKey = "p_$id",
            previewMode = mode.name,
            addedAt = added,
            lastVisitedAt = visited,
        ),
        position = pos,
        addedToGroupAt = added,
    )

    @Test
    fun sorterRespectsAllModes() {
        val items = listOf(
            entry("1", "Zebra", "z.com", pos = 2, added = 100L, visited = 300L, mode = PreviewMode.NONE),
            entry("2", "Alpha", "b.com", pos = 0, added = 300L, visited = 100L, mode = PreviewMode.PINNED_VIEWPORT),
            entry("3", "Middle", "a.com", pos = 1, added = 200L, visited = 200L, mode = PreviewMode.AUTO_VIEWPORT),
        )
        assertEquals(listOf("2", "3", "1"), TabGroupSorter.sort(items, TabGroupSortMode.MANUAL).map { it.tab.id })
        assertEquals(listOf("2", "3", "1"), TabGroupSorter.sort(items, TabGroupSortMode.ADDED_DESC).map { it.tab.id })
        assertEquals(listOf("1", "3", "2"), TabGroupSorter.sort(items, TabGroupSortMode.ADDED_ASC).map { it.tab.id })
        assertEquals(listOf("1", "3", "2"), TabGroupSorter.sort(items, TabGroupSortMode.VISITED_DESC).map { it.tab.id })
        assertEquals(listOf("2", "3", "1"), TabGroupSorter.sort(items, TabGroupSortMode.TITLE_ASC).map { it.tab.id })
        assertEquals(listOf("1", "3", "2"), TabGroupSorter.sort(items, TabGroupSortMode.TITLE_DESC).map { it.tab.id })
        assertEquals(listOf("3", "2", "1"), TabGroupSorter.sort(items, TabGroupSortMode.DOMAIN_ASC).map { it.tab.id })
        assertEquals(listOf("2", "3", "1"), TabGroupSorter.sort(items, TabGroupSortMode.CUSTOM_PREVIEW_FIRST).map { it.tab.id })
    }

    // ── TabImportParser ──

    @Test
    fun parsesChromeNetscapeHtmlFoldersIntoGroups() {
        val html = """
            <!DOCTYPE NETSCAPE-Bookmark-file-1>
            <DL><p>
                <DT><H3>Design Inspiration</H3>
                <DL><p>
                    <DT><A HREF="https://apple.com/design/">Apple Design &amp; HIG</A>
                    <DT><A HREF="https://www.apple.com/design/?utm_source=x">Duplicate</A>
                    <DT><A HREF="https://figma.com">Figma</A>
                </DL><p>
                <DT><H3>Edge Work</H3>
                <DL><p>
                    <DT><A HREF="https://github.com/BTRibbon/MyApps">MyApps Repo</A>
                </DL><p>
            </DL><p>
        """.trimIndent()

        val groups = TabImportParser.parse(html)
        assertEquals(2, groups.size)
        assertEquals("Design Inspiration", groups[0].name)
        assertEquals(2, groups[0].tabs.size) // deduplicated!
        assertEquals("Apple Design & HIG", groups[0].tabs[0].title)
        assertEquals("Edge Work", groups[1].name)
        assertEquals(1, groups[1].tabs.size)
    }

    @Test
    fun parsesPrismJsonExportFormat() {
        val json = """
            {
              "format": "prismbrowser-tab-groups",
              "version": 1,
              "groups": [
                {
                  "name": "Saved Reading",
                  "tabs": [
                    {"title": "Wikipedia", "url": "https://en.wikipedia.org/wiki/Samsung_Galaxy"},
                    {"title": "HN", "url": "https://news.ycombinator.com"}
                  ]
                }
              ]
            }
        """.trimIndent()

        val groups = TabImportParser.parse(json)
        assertEquals(1, groups.size)
        assertEquals("Saved Reading", groups[0].name)
        assertEquals(2, groups[0].tabs.size)
    }

    @Test
    fun parsesChromeDesktopBookmarksJson() {
        val json = """
            {
              "roots": {
                "bookmark_bar": {
                  "type": "folder",
                  "name": "Bookmarks Bar",
                  "children": [
                    {
                      "type": "folder",
                      "name": "Tech Tab Group",
                      "children": [
                        {"type": "url", "name": "Kotlin", "url": "https://kotlinlang.org"}
                      ]
                    }
                  ]
                }
              }
            }
        """.trimIndent()

        val groups = TabImportParser.parse(json)
        assertEquals(1, groups.size)
        assertEquals("Bookmarks Bar / Tech Tab Group", groups[0].name)
        assertEquals("https://kotlinlang.org", groups[0].tabs[0].url)
    }

    @Test
    fun parsesPlainTextAndOneTabMultiUrlDump() {
        val text = """
            Samsung S25U - https://example.com/s25
            https://news.ycombinator.com | Hacker News
            not a url here
            https://example.com/s25?utm_medium=share
        """.trimIndent()

        val groups = TabImportParser.parse(text, fallbackGroupName = "Shared from Edge")
        assertEquals(1, groups.size)
        assertEquals("Shared from Edge", groups[0].name)
        assertEquals(2, groups[0].tabs.size)
        assertEquals("Samsung S25U", groups[0].tabs[0].title)
        assertEquals("Hacker News", groups[0].tabs[1].title)
    }

    @Test
    fun malformedInputReturnsEmptySafely() {
        assertTrue(TabImportParser.parse("").isEmpty())
        assertTrue(TabImportParser.parse("{bad json!!!").isEmpty())
        assertTrue(TabImportParser.parse("just random text without links").isEmpty())
    }

    // ── AdBlocker ──

    @Test
    fun adBlockerMatchesExactAndSubdomainsOnlyForThirdParty() {
        AdBlocker.enabled = true
        assertTrue(AdBlocker.matchesBlockedHost("pagead2.googlesyndication.com"))
        assertTrue(AdBlocker.matchesBlockedHost("lg1.logging.admicro.vn"))
        assertTrue(AdBlocker.matchesBlockedHost("syndication.exoclick.com"))
        assertFalse(AdBlocker.matchesBlockedHost("wikipedia.org"))
        assertFalse(AdBlocker.shouldBlockNavigation("https://doubleclick.net/ad", isSameDomain = true))
        assertTrue(AdBlocker.shouldBlockNavigation("https://popads.net/pop.js", isSameDomain = false))
    }

    // ── FullMigrationData ──

    @Test
    fun parsesFullMigrationJsonWithColorsAndExtras() {
        val json = """
            {
              "format": "prismbrowser-full-migration",
              "version": 2,
              "tabGroups": [
                {"name": "[Chrome] Research", "colorArgb": 4285434879, "keepEmpty": true, "tabs": [{"title": "Example", "url": "https://example.com"}]},
                {"name": "[Chrome] Empty", "colorArgb": 4284465039, "keepEmpty": true, "tabs": []}
              ],
              "bookmarks": [{"title": "GitHub", "url": "https://github.com"}],
              "topSites": [{"title": "YouTube", "url": "https://youtube.com"}],
              "history": [{"title": "Wiki", "url": "https://wikipedia.org", "visitTime": 1700000000000}]
            }
        """.trimIndent()
        val data = TabImportParser.parseFullMigration(json)
        assertEquals(2, data.tabGroups.size)
        assertEquals(4285434879L, data.tabGroups[0].colorArgb)
        assertEquals(1, data.bookmarks.size)
        assertEquals(1, data.topSites.size)
        assertEquals(1, data.history.size)
    }
}
