package app.simplifymy.browser.core.tabgroups

import app.simplifymy.browser.core.database.SavedTabInGroup
import app.simplifymy.browser.core.database.TabGroupSortMode

object TabGroupSorter {
    fun sort(items: List<SavedTabInGroup>, mode: TabGroupSortMode): List<SavedTabInGroup> = when (mode) {
        TabGroupSortMode.MANUAL -> items.sortedWith(compareBy<SavedTabInGroup> { it.position }.thenByDescending { it.addedToGroupAt })
        TabGroupSortMode.ADDED_DESC -> items.sortedByDescending { it.addedToGroupAt }
        TabGroupSortMode.ADDED_ASC -> items.sortedBy { it.addedToGroupAt }
        TabGroupSortMode.VISITED_DESC -> items.sortedWith(compareByDescending<SavedTabInGroup> { it.tab.lastVisitedAt }.thenByDescending { it.addedToGroupAt })
        TabGroupSortMode.TITLE_ASC -> items.sortedBy { displayTitle(it).lowercase() }
        TabGroupSortMode.TITLE_DESC -> items.sortedByDescending { displayTitle(it).lowercase() }
        TabGroupSortMode.DOMAIN_ASC -> items.sortedWith(compareBy<SavedTabInGroup> { it.tab.domain.lowercase() }.thenBy { displayTitle(it).lowercase() })
        TabGroupSortMode.CUSTOM_PREVIEW_FIRST -> items.sortedWith(
            compareByDescending<SavedTabInGroup> { it.tab.parsedPreviewMode.isCustomLocked }
                .thenByDescending { it.tab.parsedPreviewMode.hasPreview }
                .thenByDescending { it.addedToGroupAt },
        )
    }

    private fun displayTitle(item: SavedTabInGroup): String = item.tab.title.ifBlank { item.tab.domain.ifBlank { item.tab.url } }
}
