package app.simplifymy.browser.core.tabgroups

import app.simplifymy.browser.core.database.SavedTabEntity
import app.simplifymy.browser.core.database.SavedTabInGroup
import app.simplifymy.browser.core.database.TabGroupSortMode
import org.junit.Assert.assertEquals
import org.junit.Test

class TabGroupAdjacentInsertTest {

    private fun entry(id: String, pos: Int, addedAt: Long) = SavedTabInGroup(
        tab = SavedTabEntity(
            id = id,
            url = "https://example.com/$id",
            normalizedUrl = "https://example.com/$id",
            title = id,
            domain = "example.com",
            previewKey = "k_$id",
            addedAt = addedAt,
        ),
        position = pos,
        addedToGroupAt = addedAt,
    )

    @Test
    fun oldestSort_adjacentAddedAtPlacesNewRightAfterAnchor() {
        val anchor = entry("source", pos = 1, addedAt = 1_000L)
        val earlier = entry("old", pos = 0, addedAt = 500L)
        val later = entry("later", pos = 2, addedAt = 2_000L)
        val translated = entry("translated", pos = 2, addedAt = anchor.addedToGroupAt + 1L)

        val sorted = TabGroupSorter.sort(listOf(earlier, later, anchor, translated), TabGroupSortMode.ADDED_ASC)
        assertEquals(listOf("old", "source", "translated", "later"), sorted.map { it.tab.id })
    }

    @Test
    fun newestSort_adjacentAddedAtPlacesNewRightAfterAnchor() {
        val newest = entry("newest", pos = 0, addedAt = 3_000L)
        val anchor = entry("source", pos = 1, addedAt = 2_000L)
        val older = entry("older", pos = 2, addedAt = 1_000L)
        val translated = entry("translated", pos = 2, addedAt = anchor.addedToGroupAt - 1L)

        val sorted = TabGroupSorter.sort(listOf(older, newest, anchor, translated), TabGroupSortMode.ADDED_DESC)
        assertEquals(listOf("newest", "source", "translated", "older"), sorted.map { it.tab.id })
    }

    @Test
    fun manualSort_shiftedPositionPlacesNewRightAfterAnchor() {
        val a = entry("a", pos = 0, addedAt = 100L)
        val anchor = entry("source", pos = 1, addedAt = 200L)
        val translated = entry("translated", pos = 2, addedAt = 201L)
        val shiftedB = entry("b", pos = 3, addedAt = 300L)

        val sorted = TabGroupSorter.sort(listOf(shiftedB, a, translated, anchor), TabGroupSortMode.MANUAL)
        assertEquals(listOf("a", "source", "translated", "b"), sorted.map { it.tab.id })
    }
}
