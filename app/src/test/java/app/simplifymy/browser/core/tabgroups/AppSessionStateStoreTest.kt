package app.simplifymy.browser.core.tabgroups

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppSessionStateStoreTest {

    @Test
    fun normalizesTransientOverlaysToNone() {
        val fromSettings = LastUiStateCodec.normalize("Settings", "Groups", "g1")
        assertEquals("None", fromSettings.overlayName)
        assertEquals("Groups", fromSettings.switcherModeName)
        assertEquals("g1", fromSettings.groupId)

        val fromImport = LastUiStateCodec.normalize("Import", "Tabs", "g1")
        assertEquals("None", fromImport.overlayName)
        assertEquals("Tabs", fromImport.switcherModeName)
        assertNull(fromImport.groupId)
    }

    @Test
    fun preservesGroupsAndTabsOverlays() {
        val groups = LastUiStateCodec.normalize("Groups", "Groups", "group-42")
        assertEquals("Groups", groups.overlayName)
        assertEquals("Groups", groups.switcherModeName)
        assertEquals("group-42", groups.groupId)

        val tabs = LastUiStateCodec.normalize("Tabs", "Private", "ignored")
        assertEquals("Tabs", tabs.overlayName)
        assertEquals("Private", tabs.switcherModeName)
        assertNull(tabs.groupId)
    }

    @Test
    fun fallsBackOnNullOrInvalidValues() {
        val invalid = LastUiStateCodec.normalize("Unknown", "Bogus", "")
        assertEquals("None", invalid.overlayName)
        assertEquals("Tabs", invalid.switcherModeName)
        assertNull(invalid.groupId)
    }
}
