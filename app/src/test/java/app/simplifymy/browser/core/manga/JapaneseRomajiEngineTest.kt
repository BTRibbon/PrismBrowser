package app.simplifymy.browser.core.manga

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JapaneseRomajiEngineTest {

    @Test
    fun convertsHiraganaKatakanaAndDigraphsAccurately() {
        assertEquals("konnichiwa", JapaneseRomajiEngine.kanaToRomaji("こんにちわ"))
        assertEquals("sha", JapaneseRomajiEngine.kanaToRomaji("シャ"))
        assertEquals("chotto", JapaneseRomajiEngine.kanaToRomaji("ちょっと"))
        assertEquals("raamen", JapaneseRomajiEngine.kanaToRomaji("ラーメン"))
        assertEquals("pan'i", JapaneseRomajiEngine.kanaToRomaji("パンイ"))
    }

    @Test
    fun convertsFullKanjiSentenceQuicklyWithParticles() {
        val t0 = System.currentTimeMillis()
        val res = JapaneseRomajiEngine.toRomaji("先生、こんにちは！今日は一週間になるな")
        val dt = System.currentTimeMillis() - t0
        assertTrue("Expected sensei in '$res'", res.contains("sensei", ignoreCase = true))
        assertTrue("Expected wa particle in '$res'", res.contains("wa", ignoreCase = true))
        assertTrue("Expected konnichi in '$res'", res.contains("konnichi", ignoreCase = true))
        assertTrue("Expected isshuukan in '$res'", res.contains("shuu", ignoreCase = true))
        assertTrue("Warm romaji conversion should be very fast, got ${dt}ms", dt < 5_000L)
    }
}
