package app.simplifymy.browser.core.network

import app.simplifymy.browser.core.settings.SiteNetworkMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteDnsWarpManagerTest {

    @Test
    fun roundTripsRulesAndMatchesSubdomains() {
        var json = "{}"
        json = SiteDnsWarpManager.withRule(json, "https://www.hitomi.la/reader/123.html", SiteNetworkMode.Dns1111)
        json = SiteDnsWarpManager.withRule(json, "pixiv.net", SiteNetworkMode.Warp1111)

        val rules = SiteDnsWarpManager.parseRules(json)
        assertEquals(SiteNetworkMode.Dns1111, SiteDnsWarpManager.modeForUrl("https://a2.hitomi.la/img.avif", rules))
        assertEquals(SiteNetworkMode.Warp1111, SiteDnsWarpManager.modeForUrl("https://www.pixiv.net/en/", rules))
        assertEquals(SiteNetworkMode.Default, SiteDnsWarpManager.modeForUrl("https://example.com/", rules))

        val cleared = SiteDnsWarpManager.withRule(json, "hitomi.la", SiteNetworkMode.Default)
        assertTrue(!SiteDnsWarpManager.parseRules(cleared).containsKey("hitomi.la"))
    }
}
