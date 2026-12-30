package app.simplifymy.browser.core.network

import app.simplifymy.browser.core.settings.SiteNetworkMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PerSiteNetworkRouterTest {

    @Test
    fun normalizeHost_stripsSchemePathAndWww() {
        assertEquals("hitomi.la", SiteDnsWarpManager.normalizeHost("https://www.hitomi.la/reader/4441238.html#3"))
        assertEquals("nhentai.net", SiteDnsWarpManager.normalizeHost("WWW.NHENTAI.NET/g/12345/"))
        assertEquals("a2.hitomi.la", SiteDnsWarpManager.normalizeHost("http://a2.hitomi.la/foo"))
    }

    @Test
    fun modeForUrl_matchesExactAndParentDomains() {
        val json = SiteDnsWarpManager.withRule("{}", "https://hitomi.la/", SiteNetworkMode.Warp1111)
        val json2 = SiteDnsWarpManager.withRule(json, "nhentai.net", SiteNetworkMode.AutoFastest)
        val rules = SiteDnsWarpManager.parseRules(json2)

        assertEquals(SiteNetworkMode.Warp1111, SiteDnsWarpManager.modeForUrl("https://hitomi.la/reader/1.html", rules))
        assertEquals(SiteNetworkMode.Warp1111, SiteDnsWarpManager.modeForUrl("https://a2.hitomi.la/galleries/1.js", rules))
        assertEquals(SiteNetworkMode.AutoFastest, SiteDnsWarpManager.modeForUrl("https://www.nhentai.net/g/1/", rules))
        assertEquals(SiteNetworkMode.Default, SiteDnsWarpManager.modeForUrl("https://example.com/", rules))
    }

    @Test
    fun isLocalOrPrivate_protectsLanAndLocalhost() {
        assertTrue(SiteDnsWarpManager.isLocalOrPrivate("127.0.0.1"))
        assertTrue(SiteDnsWarpManager.isLocalOrPrivate("localhost"))
        assertTrue(SiteDnsWarpManager.isLocalOrPrivate("192.168.1.50"))
        assertTrue(SiteDnsWarpManager.isLocalOrPrivate("10.0.2.2"))
        assertTrue(SiteDnsWarpManager.isLocalOrPrivate("172.16.0.1"))
        assertTrue(SiteDnsWarpManager.isLocalOrPrivate("172.31.255.254"))
        assertFalse(SiteDnsWarpManager.isLocalOrPrivate("172.32.0.1"))
        assertFalse(SiteDnsWarpManager.isLocalOrPrivate("hitomi.la"))
        assertFalse(SiteDnsWarpManager.isLocalOrPrivate("nhentai.net"))
    }
}
