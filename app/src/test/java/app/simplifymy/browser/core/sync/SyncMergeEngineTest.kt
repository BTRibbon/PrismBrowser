package app.simplifymy.browser.core.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncMergeEngineTest {

    @Test
    fun merge_combinesIndependentGroupsAndTabsFromTwoDevices() {
        val local = SyncStateDocument(
            updatedAt = 1000L,
            deviceId = "s25u",
            deviceName = "S25 Ultra",
            groups = listOf(SyncGroup("g_s25", "Anime", 0xFF6E8BFFL, createdAt = 100L, updatedAt = 100L)),
            savedTabs = listOf(
                SyncSavedTab("t1", "https://example.com/a", "https://example.com/a", "Page A", "example.com", "p_a", "AUTO_VIEWPORT", previewUpdatedAt = 100L, addedAt = 100L),
            ),
            memberships = listOf(SyncMembership("g_s25", "https://example.com/a", position = 0, addedToGroupAt = 100L)),
        )
        val remote = SyncStateDocument(
            updatedAt = 1200L,
            deviceId = "tabs9",
            deviceName = "Tab S9",
            groups = listOf(SyncGroup("g_tab", "Docs", 0xFF5FBF8FL, createdAt = 200L, updatedAt = 200L)),
            savedTabs = listOf(
                SyncSavedTab("t2", "https://example.com/b", "https://example.com/b", "Page B", "example.com", "p_b", "OG_IMAGE", previewUpdatedAt = 200L, addedAt = 200L),
            ),
            memberships = listOf(SyncMembership("g_tab", "https://example.com/b", position = 0, addedToGroupAt = 200L)),
        )

        val res = SyncMergeEngine.merge(local, remote, nowMs = 2000L)
        assertEquals(setOf("g_s25", "g_tab"), res.document.groups.map { it.id }.toSet())
        assertEquals(setOf("https://example.com/a", "https://example.com/b"), res.document.savedTabs.map { it.normalizedUrl }.toSet())
        assertTrue(res.shouldUploadState)
    }

    @Test
    fun merge_unifiesSameNameGroupsCreatedIndependently() {
        val local = SyncStateDocument(
            updatedAt = 1000L,
            deviceId = "s25u",
            deviceName = "S25U",
            groups = listOf(SyncGroup("g_old", "Manga", 0xFF6E8BFFL, createdAt = 100L, updatedAt = 100L)),
            savedTabs = listOf(SyncSavedTab("t1", "https://hitomi.la/reader/1.html", "https://hitomi.la/reader/1.html", "One", "hitomi.la", "p_1", "NONE")),
            memberships = listOf(SyncMembership("g_old", "https://hitomi.la/reader/1.html", 0, 100L)),
        )
        val remote = SyncStateDocument(
            updatedAt = 1100L,
            deviceId = "tabs9",
            deviceName = "TabS9",
            groups = listOf(SyncGroup("g_new", "  manga  ", 0xFFE0A458L, createdAt = 300L, updatedAt = 300L)),
            savedTabs = listOf(SyncSavedTab("t2", "https://hitomi.la/reader/2.html", "https://hitomi.la/reader/2.html", "Two", "hitomi.la", "p_2", "NONE")),
            memberships = listOf(SyncMembership("g_new", "https://hitomi.la/reader/2.html", 0, 300L)),
        )

        val res = SyncMergeEngine.merge(local, remote, nowMs = 2000L)
        assertEquals(1, res.document.groups.size)
        assertEquals("g_old", res.document.groups.first().id)
        assertEquals("g_old", res.remappedGroupIds["g_new"])
        assertEquals(2, res.document.memberships.count { it.groupId == "g_old" })
    }

    @Test
    fun merge_propagatesDeletionTombstonesAndAllowsNewerResurrection() {
        val local = SyncStateDocument(
            updatedAt = 5000L,
            deviceId = "s25u",
            deviceName = "S25U",
            groups = listOf(SyncGroup("g1", "Reading", 0xFF6E8BFFL, createdAt = 100L, updatedAt = 200L)),
            savedTabs = listOf(
                SyncSavedTab("t_del", "https://a.com", "https://a.com", "Del", "a.com", "p_a", "NONE"),
                SyncSavedTab("t_readd", "https://b.com", "https://b.com", "Readd", "b.com", "p_b", "NONE"),
            ),
            memberships = listOf(
                SyncMembership("g1", "https://b.com", 0, 6000L), // Re-added AFTER tombstone 5000L
            ),
            tombstones = SyncTombstones(
                deletedMemberships = mapOf(
                    "g1|https://a.com" to 5000L,
                    "g1|https://b.com" to 4000L,
                ),
            ),
        )
        val remote = SyncStateDocument(
            updatedAt = 3000L,
            deviceId = "tabs9",
            deviceName = "TabS9",
            groups = listOf(SyncGroup("g1", "Reading", 0xFF6E8BFFL, createdAt = 100L, updatedAt = 200L)),
            savedTabs = listOf(
                SyncSavedTab("t_del", "https://a.com", "https://a.com", "Del", "a.com", "p_a", "NONE"),
                SyncSavedTab("t_readd", "https://b.com", "https://b.com", "Readd", "b.com", "p_b", "NONE"),
            ),
            memberships = listOf(
                SyncMembership("g1", "https://a.com", 0, 3000L), // Older than tombstone 5000L -> dropped
                SyncMembership("g1", "https://b.com", 1, 3000L),
            ),
        )

        val res = SyncMergeEngine.merge(local, remote, nowMs = 7000L)
        assertEquals(listOf("https://b.com"), res.document.memberships.map { it.normalizedUrl })
        assertEquals(listOf("https://b.com"), res.document.savedTabs.map { it.normalizedUrl })
    }

    @Test
    fun merge_customLockedPreviewBeatsNewerAutoViewport() {
        val local = SyncStateDocument(
            updatedAt = 1000L,
            deviceId = "s25u",
            deviceName = "S25U",
            groups = listOf(SyncGroup("g1", "Work", 0xFF6E8BFFL, createdAt = 100L, updatedAt = 100L)),
            savedTabs = listOf(
                SyncSavedTab("t1", "https://example.com", "https://example.com", "Ex", "example.com", "p_1", "PINNED_VIEWPORT", previewUpdatedAt = 500L),
            ),
            memberships = listOf(SyncMembership("g1", "https://example.com", 0, 100L)),
        )
        val remote = SyncStateDocument(
            updatedAt = 2000L,
            deviceId = "tabs9",
            deviceName = "TabS9",
            groups = listOf(SyncGroup("g1", "Work", 0xFF6E8BFFL, createdAt = 100L, updatedAt = 100L)),
            savedTabs = listOf(
                SyncSavedTab("t1", "https://example.com", "https://example.com", "Ex", "example.com", "p_1", "AUTO_VIEWPORT", previewUpdatedAt = 9000L),
            ),
            memberships = listOf(SyncMembership("g1", "https://example.com", 0, 100L)),
        )

        val res = SyncMergeEngine.merge(local, remote, nowMs = 3000L)
        val mergedTab = res.document.savedTabs.single()
        assertEquals("PINNED_VIEWPORT", mergedTab.previewMode)
        assertEquals(500L, mergedTab.previewUpdatedAt)
    }

    @Test
    fun merge_jsonRoundTripPreservesOrderAndPortableSettings() {
        val doc = SyncStateDocument(
            updatedAt = 5000L,
            deviceId = "s25u",
            deviceName = "S25U",
            groups = listOf(SyncGroup("g1", "Manga", 0xFF6E8BFFL, sortMode = "ADDED_ASC", createdAt = 100L, updatedAt = 200L)),
            savedTabs = listOf(
                SyncSavedTab("t1", "https://hitomi.la/reader/1.html", "https://hitomi.la/reader/1.html", "Src", "hitomi.la", "p_1", "PINNED_VIEWPORT", previewUpdatedAt = 111L),
                SyncSavedTab("t2", "https://prism-manga.local/chapter/ch_1", "https://prism-manga.local/chapter/ch_1", "[Dịch 1–42] Src", "prism-manga.local", "p_2", "PINNED_VIEWPORT", previewUpdatedAt = 222L),
            ),
            memberships = listOf(
                SyncMembership("g1", "https://hitomi.la/reader/1.html", position = 50, addedToGroupAt = 1_500L),
                SyncMembership("g1", "https://prism-manga.local/chapter/ch_1", position = 51, addedToGroupAt = 1_501L),
            ),
            settings = SyncSettingsSnapshot(
                mangaCustomPrompt = "Keep Sensei untranslated",
                globalDns1111Enabled = true,
                siteNetworkRulesJson = "{\"hitomi.la\":\"Warp1111\"}",
            ),
            settingsUpdatedAt = 4500L,
        )

        val decoded = SyncStateDocument.fromJson(doc.toJson())
        assertEquals(51, decoded.memberships[1].position)
        assertEquals(1_501L, decoded.memberships[1].addedToGroupAt)
        assertEquals("Keep Sensei untranslated", decoded.settings?.mangaCustomPrompt)
        assertTrue(decoded.settings?.globalDns1111Enabled == true)
        assertEquals("{\"hitomi.la\":\"Warp1111\"}", decoded.settings?.siteNetworkRulesJson)
    }

    @Test
    fun parseGoogleOAuthClientJson_supportsInstalledWebAndFlatFormats() {
        val installed = """{"installed":{"client_id":"123.apps.googleusercontent.com","client_secret":"GOCSPX-abc"}}"""
        val web = """{"web":{"client_id":"456.apps.googleusercontent.com","client_secret":"GOCSPX-def"}}"""
        val flat = """{"client_id":"789.apps.googleusercontent.com","client_secret":"GOCSPX-ghi"}"""

        assertEquals("123.apps.googleusercontent.com" to "GOCSPX-abc", GDriveTokenStore.parseGoogleOAuthClientJson(installed))
        assertEquals("456.apps.googleusercontent.com" to "GOCSPX-def", GDriveTokenStore.parseGoogleOAuthClientJson(web))
        assertEquals("789.apps.googleusercontent.com" to "GOCSPX-ghi", GDriveTokenStore.parseGoogleOAuthClientJson(flat))
        assertFalse(GDriveTokenStore.parseGoogleOAuthClientJson("not json") != null)
        assertNotNull(GDriveTokenStore.parseGoogleOAuthClientJson(GDriveTokenStore.buildShareConfigJson("111.apps.googleusercontent.com", "sec")))
    }

    @Test
    fun pkceCodeChallenge_matchesRfc7636Vector() {
        // RFC 7636 Appendix B official S256 test vector
        val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        val expected = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"
        assertEquals(expected, GoogleOAuthPkceClient.computeCodeChallenge(verifier))
    }
}
