package app.simplifymy.browser.core.tabgroups

import app.simplifymy.browser.core.database.SavedTabEntity
import app.simplifymy.browser.core.database.SavedTabInGroup
import app.simplifymy.browser.core.database.TabGroupSortMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TabGroupAdjacentInsertTest {

    private fun entry(
        id: String,
        pos: Int,
        addedAt: Long,
        url: String = "https://example.com/$id",
        title: String = id,
    ): SavedTabInGroup {
        val norm = UrlNormalizer.normalize(url)
        return SavedTabInGroup(
            tab = SavedTabEntity(
                id = id,
                url = url,
                normalizedUrl = norm,
                title = title,
                domain = UrlNormalizer.domainOf(url),
                previewKey = "k_$id",
                addedAt = addedAt,
            ),
            position = pos,
            addedToGroupAt = addedAt,
        )
    }

    private fun applyUpdates(
        members: List<SavedTabInGroup>,
        newId: String,
        newUrl: String,
        updates: List<MembershipOrderUpdate>,
    ): List<SavedTabInGroup> {
        val byId = members.associateBy { it.tab.id }.toMutableMap()
        for (u in updates) {
            if (u.isNew) {
                assertEquals(newId, u.savedTabId)
                byId[u.savedTabId] = entry(u.savedTabId, u.position, u.addedToGroupAt, url = newUrl)
            } else {
                val cur = byId[u.savedTabId]!!
                byId[u.savedTabId] = cur.copy(position = u.position, addedToGroupAt = u.addedToGroupAt)
            }
        }
        // Emulate SQLite `ORDER BY m.position ASC, m.addedToGroupAt DESC`
        return byId.values.sortedWith(
            compareBy<SavedTabInGroup> { it.position }.thenByDescending { it.addedToGroupAt },
        )
    }

    private fun buildImportedGroupWithNewerTabs(importedCount: Int = 400, newerCount: Int = 10, baseTs: Long = 1_000L): List<SavedTabInGroup> {
        val list = ArrayList<SavedTabInGroup>(importedCount + newerCount)
        for (i in 0 until importedCount) {
            list += entry("tab_$i", pos = i, addedAt = baseTs)
        }
        for (i in 0 until newerCount) {
            val idx = importedCount + i
            list += entry("tab_$idx", pos = idx, addedAt = 9_000_000L + i * 100L)
        }
        return list
    }

    @Test
    fun equalTimestampBatch_oldestSort_landsExactlyAtAnchorPlusOne() {
        val members = buildImportedGroupWithNewerTabs(importedCount = 400, newerCount = 10, baseTs = 1_000L)
        val updates = TabGroupAdjacentPlanner.plan(
            members = members,
            newSavedTabId = "translated",
            anchorSavedTabId = "tab_50",
            sortMode = TabGroupSortMode.ADDED_ASC,
        )

        val updated = applyUpdates(members, "translated", "https://prism-manga.local/chapter/ch_1", updates)
        val sorted = TabGroupSorter.sort(updated, TabGroupSortMode.ADDED_ASC)

        // Exact index 51 (right after tab_50, right before tab_51) — NOT index 400!
        assertEquals(51, sorted.indexOfFirst { it.tab.id == "translated" })
        assertEquals("tab_50", sorted[50].tab.id)
        assertEquals("translated", sorted[51].tab.id)
        assertEquals("tab_51", sorted[52].tab.id)

        // All 410 original tabs preserve their exact relative order.
        val originalOrder = sorted.map { it.tab.id }.filter { it != "translated" }
        assertEquals((0 until 410).map { "tab_$it" }, originalOrder)

        // Newer manual tabs keep their original timestamps untouched.
        assertEquals(9_000_000L, sorted.first { it.tab.id == "tab_400" }.addedToGroupAt)
    }

    @Test
    fun realignMisplacedTab_oldestSort_snapsFromIndex400BackToIndex51() {
        val base = buildImportedGroupWithNewerTabs(importedCount = 400, newerCount = 10, baseTs = 1_000L)
        // Exact v3.1.0 bug state: translated sits at pos 400 with addedToGroupAt = 1_001L
        val buggy = (base + entry("translated", pos = 51, addedAt = 1_001L, url = "https://prism-manga.local/chapter/ch_1"))
            .sortedWith(compareBy<SavedTabInGroup> { it.position }.thenByDescending { it.addedToGroupAt })
        val buggySorted = TabGroupSorter.sort(buggy, TabGroupSortMode.ADDED_ASC)
        assertEquals(400, buggySorted.indexOfFirst { it.tab.id == "translated" })
        assertFalse(TabGroupAdjacentPlanner.isAlreadyImmediatelyAdjacent(buggy, "translated", "tab_50", TabGroupSortMode.ADDED_ASC))

        val updates = TabGroupAdjacentPlanner.plan(
            members = buggy,
            newSavedTabId = "translated",
            anchorSavedTabId = "tab_50",
            sortMode = TabGroupSortMode.ADDED_ASC,
        )
        val fixed = applyUpdates(buggy, "translated", "https://prism-manga.local/chapter/ch_1", updates)
        val fixedSorted = TabGroupSorter.sort(fixed, TabGroupSortMode.ADDED_ASC)

        assertEquals(51, fixedSorted.indexOfFirst { it.tab.id == "translated" })
        assertEquals("tab_50", fixedSorted[50].tab.id)
        assertEquals("translated", fixedSorted[51].tab.id)
        assertEquals("tab_51", fixedSorted[52].tab.id)
        assertTrue(TabGroupAdjacentPlanner.isAlreadyImmediatelyAdjacent(fixed, "translated", "tab_50", TabGroupSortMode.ADDED_ASC))
    }

    @Test
    fun equalTimestampBatch_newestSort_landsExactlyAtAnchorPlusOne() {
        val baseTs = 1_700_000_000_000L
        val members = ArrayList<SavedTabInGroup>(410)
        for (i in 0 until 400) {
            members += entry("tab_$i", pos = i, addedAt = baseTs)
        }
        for (i in 0 until 10) {
            members += entry("new_$i", pos = 400 + i, addedAt = baseTs + 5_000_000L + i * 100L)
        }

        val initialVisual = TabGroupSorter.sort(members, TabGroupSortMode.ADDED_DESC)
        val anchorIdxBefore = initialVisual.indexOfFirst { it.tab.id == "tab_50" }
        val afterAnchorBefore = initialVisual[anchorIdxBefore + 1].tab.id

        val updates = TabGroupAdjacentPlanner.plan(
            members = members,
            newSavedTabId = "translated",
            anchorSavedTabId = "tab_50",
            sortMode = TabGroupSortMode.ADDED_DESC,
        )
        val updated = applyUpdates(members, "translated", "https://prism-manga.local/chapter/ch_2", updates)
        val sorted = TabGroupSorter.sort(updated, TabGroupSortMode.ADDED_DESC)

        val newAnchorIdx = sorted.indexOfFirst { it.tab.id == "tab_50" }
        assertEquals(anchorIdxBefore, newAnchorIdx)
        assertEquals("translated", sorted[newAnchorIdx + 1].tab.id)
        assertEquals(afterAnchorBefore, sorted[newAnchorIdx + 2].tab.id)
    }

    @Test
    fun equalTimestampBatch_manualSort_landsExactlyAtAnchorPlusOne() {
        val members = buildImportedGroupWithNewerTabs(importedCount = 400, newerCount = 0, baseTs = 1_000L)
        val updates = TabGroupAdjacentPlanner.plan(
            members = members,
            newSavedTabId = "translated",
            anchorSavedTabId = "tab_50",
            sortMode = TabGroupSortMode.MANUAL,
        )
        val updated = applyUpdates(members, "translated", "https://prism-manga.local/chapter/ch_3", updates)
        val sorted = TabGroupSorter.sort(updated, TabGroupSortMode.MANUAL)

        assertEquals(51, sorted.indexOfFirst { it.tab.id == "translated" })
        assertEquals("tab_50", sorted[50].tab.id)
        assertEquals("translated", sorted[51].tab.id)
        assertEquals("tab_51", sorted[52].tab.id)
    }

    @Test
    fun sequentialInsertions_onSameAnchor_keepBothAdjacentWithoutCollision() {
        val members = buildImportedGroupWithNewerTabs(importedCount = 400, newerCount = 5, baseTs = 1_000L)
        // Insert part2 first, then part1 right after anchor -> [tab_50, part1, part2, tab_51]
        val u1 = TabGroupAdjacentPlanner.plan(members, "part2", "tab_50", TabGroupSortMode.ADDED_ASC)
        val after1 = applyUpdates(members, "part2", "https://prism-manga.local/chapter/p2", u1)

        val u2 = TabGroupAdjacentPlanner.plan(after1, "part1", "tab_50", TabGroupSortMode.ADDED_ASC)
        val after2 = applyUpdates(after1, "part1", "https://prism-manga.local/chapter/p1", u2)

        val sorted = TabGroupSorter.sort(after2, TabGroupSortMode.ADDED_ASC)
        assertEquals("tab_50", sorted[50].tab.id)
        assertEquals("part1", sorted[51].tab.id)
        assertEquals("part2", sorted[52].tab.id)
        assertEquals("tab_51", sorted[53].tab.id)
    }

    @Test
    fun findAnchorTabId_matchesGalleryAndReaderUrlsAndTitleFallback() {
        val groupTabs = listOf(
            entry("tr_other", pos = 0, addedAt = 100L, url = "https://prism-manga.local/chapter/other", title = "Cool Manga Title"),
            entry("hitomi_gal", pos = 1, addedAt = 200L, url = "https://hitomi.la/doujinshi/cool-title-4441238.html", title = "Cool Title"),
            entry("nh_gal", pos = 2, addedAt = 300L, url = "https://nhentai.net/g/555123/", title = "NH Work"),
            entry("px_gal", pos = 3, addedAt = 400L, url = "https://www.pixiv.net/artworks/14916031", title = "Pixiv Art"),
            entry("title_only", pos = 4, addedAt = 500L, url = "https://some-site.org/read/abc", title = "Cool Manga Title"),
        )

        assertEquals(
            "hitomi_gal",
            TabGroupAdjacentPlanner.findAnchorTabId(
                groupTabs,
                excludeSavedTabId = "tr_new",
                sourceSavedTabId = null,
                sourceUrl = "https://hitomi.la/reader/4441238.html#15",
            ),
        )
        assertEquals(
            "nh_gal",
            TabGroupAdjacentPlanner.findAnchorTabId(
                groupTabs,
                excludeSavedTabId = "tr_new",
                sourceSavedTabId = null,
                sourceUrl = "https://nhentai.net/g/555123/4/",
            ),
        )
        assertEquals(
            "px_gal",
            TabGroupAdjacentPlanner.findAnchorTabId(
                groupTabs,
                excludeSavedTabId = "tr_new",
                sourceSavedTabId = null,
                sourceUrl = "https://pixiv.net/en/artworks/14916031",
            ),
        )
        // Title fallback must skip tr_other (which is itself a translated chapter) and pick title_only.
        assertEquals(
            "title_only",
            TabGroupAdjacentPlanner.findAnchorTabId(
                groupTabs,
                excludeSavedTabId = "tr_new",
                sourceSavedTabId = null,
                sourceUrl = "https://different-mirror.org/xyz",
                translatedTitle = "[Dịch 1–42] Cool Manga Title",
            ),
        )
    }
}
