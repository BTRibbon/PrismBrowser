package app.simplifymy.browser.core.tabgroups

import app.simplifymy.browser.core.settings.BrowserSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TabStateDiskVaultTest {

    @Test
    fun `scroll feedback defaults to off`() {
        assertFalse(BrowserSettings().scrollFeedbackEnabled)
    }

    @Test
    fun `sanitizes safe file names and hashes long keys`() {
        assertEquals("abc_123-xyz", TabStateDiskVault.safeFileName("abc/123-xyz"))
        val longKey = "https://example.com/" + "a".repeat(120)
        val hashed = TabStateDiskVault.safeFileName(longKey)
        assertTrue(hashed.startsWith("s_"))
        assertTrue(hashed.length < 32)
    }
}
