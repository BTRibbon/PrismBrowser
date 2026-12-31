package app.simplifymy.browser.core.previews

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewHydratorProgressTest {

    @Test
    fun etaAlwaysAtLeastActiveCooldownWait() {
        val (eta, _) = PreviewHydrator.computeHydrationEtaMs(
            completed = 65,
            total = 69,
            activeWaitMs = 29_000L,
            nowMs = 65_000L,
            stageStartedMs = 0L,
            lastStepMs = 64_000L,
            ewmaMsPerItem = 1_000.0,
            rateDelayFloorMs = 1_000.0,
            advanceStep = false,
        )
        assertNotNull(eta)
        assertTrue("ETA ($eta) must be >= activeWaitMs (29000)", eta!! >= 29_000L)
    }

    @Test
    fun etaForLastItemIncludesWait() {
        val (eta, _) = PreviewHydrator.computeHydrationEtaMs(
            completed = 68,
            total = 69,
            activeWaitMs = 15_000L,
            nowMs = 100_000L,
            stageStartedMs = 0L,
            lastStepMs = 99_000L,
            ewmaMsPerItem = 1_200.0,
            rateDelayFloorMs = 1_000.0,
            advanceStep = false,
        )
        assertNotNull(eta)
        assertTrue("Last item ETA ($eta) must be >= 15000", eta!! >= 15_000L)
    }

    @Test
    fun etaIsZeroWhenCompletedEqualsTotal() {
        val (eta, _) = PreviewHydrator.computeHydrationEtaMs(
            completed = 10,
            total = 10,
            activeWaitMs = 0L,
            nowMs = 10_000L,
            stageStartedMs = 0L,
            lastStepMs = 9_000L,
            ewmaMsPerItem = 1_000.0,
            rateDelayFloorMs = 1_000.0,
            advanceStep = false,
        )
        assertEquals(0L, eta)
    }

    @Test
    fun cooldownStatePicksLongestActiveHostAndNoTrailingEllipsis() {
        val map = mutableMapOf(
            "expired.com" to (500L to false),
            "hitomi.la" to (5_000L to false),
            "nhentai.net" to (30_000L to true),
        )
        val (note, rem) = PreviewHydrator.formatActiveCooldownState(map, now = 1_000L)
        assertEquals(29_000L, rem)
        assertTrue(note.contains("nhentai.net"))
        assertTrue(note.contains("29s"))
        assertFalse(note.endsWith("…"))
        assertFalse(note.contains(".."))
        assertFalse(map.containsKey("expired.com"))
    }
}
