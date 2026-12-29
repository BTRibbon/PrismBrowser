package app.simplifymy.browser.core.tabgroups

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupSessionTrackerTest {

    @Test
    fun roundTripsBindingsIncludingEmptySavedTabIdAndNormalizedUrl() {
        val original = mapOf(
            "live-1" to ActiveGroupContext(
                groupId = "g-1",
                savedTabId = "saved-1",
                groupName = "Dev",
                groupColorArgb = 0xFF6E8BFFL,
                lastUsedAt = 12345L,
                normalizedUrl = "example.com/article",
            ),
            "live-blank" to ActiveGroupContext(
                groupId = "g-1",
                savedTabId = "",
                groupName = "Dev",
                groupColorArgb = 0xFF6E8BFFL,
                lastUsedAt = 12346L,
                normalizedUrl = "",
            ),
        )
        val encoded = GroupBindingsCodec.encode(original)
        val decoded = GroupBindingsCodec.decode(encoded)
        assertEquals(2, decoded.size)
        assertEquals("saved-1", decoded["live-1"]?.savedTabId)
        assertEquals("example.com/article", decoded["live-1"]?.normalizedUrl)
        assertEquals("", decoded["live-blank"]?.savedTabId)
        assertEquals("g-1", decoded["live-blank"]?.groupId)
    }

    @Test
    fun handlesNullAndMalformedJsonGracefully() {
        assertTrue(GroupBindingsCodec.decode(null).isEmpty())
        assertTrue(GroupBindingsCodec.decode("").isEmpty())
        assertTrue(GroupBindingsCodec.decode("{bad json").isEmpty())
    }
}
