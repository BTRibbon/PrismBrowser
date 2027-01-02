package app.simplifymy.browser.core.adblock

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AdBlockerTest {

    @Before
    fun setUp() {
        AdBlocker.enabled = true
        AdBlocker.resetCount()
    }

    @After
    fun tearDown() {
        AdBlocker.enabled = true
    }

    @Test
    fun blocksAdultAndMangaAdNetworks() {
        val blockedUrls = listOf(
            "https://a.magsrv.com/ad-provider.js",
            "https://s.magsrv.com/v1/vast.xml",
            "https://a.realsrv.com/ad-provider.js",
            "https://syndication.realsrv.com/splash.php",
            "https://a.exdynsrv.com/nativeads.php",
            "https://syndication.exdynsrv.com/splash.php",
            "https://syndication.exoclick.com/ads.php",
            "https://a.pemsrv.com/popunder.js",
            "https://s.pemsrv.com/v1/api.php",
            "https://poweredby.jads.co/js/jads.js",
            "https://adserver.juicyads.com/adshow.php",
            "https://cdn.tsyndicate.com/sdk/v1/bi.js",
            "https://ads.trafficjunky.net/ads?zone_id=1",
            "https://static.tjstatic.com/js/tj.js",
            "https://api.trafficstars.com/v1/spot",
            "https://a.twinrdsrv.com/pop",
            "https://a.twinrdsyn.com/pop",
            "https://acscdn.com/script/aclib.js",
            "https://al5sm.com/tag.min.js",
            "https://c.dolohen.com/tag.js",
            "https://a.bvtpk.com/tag.js",
            "https://s.wpadmngr.com/tag.js",
            "https://s.optnx.com/pop.js",
            "https://c1.popads.net/pop.js",
            "https://cdn.popcash.net/pop.js",
            "https://highperformanceformat.com/1234/invoke.js",
            "https://effectivegatecpm.com/xyz",
            "https://profitabledisplaynetwork.com/abc",
            "https://hilltopads.net/pop.js",
            "https://clickadu.com/r/123",
            "https://galaksion.com/pop.js",
            "https://evadav.com/push.js",
            "https://cp.pushwoosh.com/json",
            "https://onclkds.com/apu.php",
            "https://a.adtng.com/get/123",
            "https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js",
            "https://securepubads.g.doubleclick.net/tag/js/gpt.js",
            "https://s10.histats.com/js15_as.js",
            "https://mc.yandex.ru/metrika/tag.js",
            "https://yandex.ru/metrika/watch.js",
            "https://jsc.adskeeper.com/a/b.js",
            "https://servicer.mgid.com/123.js",
            "https://ib.adnxs.com/ttj",
        )
        for (url in blockedUrls) {
            assertTrue("Expected blocked: $url", AdBlocker.shouldBlockNavigation(url, isSameDomain = false))
        }
    }

    @Test
    fun blocksCamPopunderRedirectsFromMangaSitesOnly() {
        val popunderUrl = "https://m.stripchat.com/some-model?userId=123"
        assertTrue(
            AdBlocker.shouldBlockNavigation(
                url = popunderUrl,
                isSameDomain = false,
                lastUri = "https://nhentai.net/g/123456/",
                isDirectNavigation = false,
            ),
        )
        assertTrue(
            AdBlocker.shouldBlockNavigation(
                url = "https://chaturbate.com/in/?tour=abc",
                isSameDomain = false,
                lastUri = "https://hitomi.la/reader/123456.html",
                isDirectNavigation = false,
            ),
        )
        assertTrue(
            AdBlocker.shouldBlockNavigation(
                url = "https://bongacams.com/promo",
                isSameDomain = false,
                lastUri = "https://hitomi.la/",
                isSubframeRequest = true,
            ),
        )
        // Deliberate direct navigation to cam homepage should not be blocked
        assertFalse(
            AdBlocker.shouldBlockNavigation(
                url = "https://chaturbate.com/",
                isSameDomain = false,
                lastUri = null,
                isDirectNavigation = true,
            ),
        )
    }

    @Test
    fun neverBlocksHitomiNhentaiCoreCdnOrCloudflare() {
        val allowedUrls = listOf(
            "https://hitomi.la/",
            "https://hitomi.la/reader/123456.html",
            "https://ltn.hitomi.la/galleries/123456.js",
            "https://a.hitomi.la/webp/123/456.webp",
            "https://aa.hitomi.la/webp/123/456.webp",
            "https://ab.hitomi.la/webp/123/456.webp",
            "https://b.hitomi.la/avif/123/456.avif",
            "https://ba.hitomi.la/avif/123/456.avif",
            "https://bb.hitomi.la/avif/123/456.avif",
            "https://ltn.gold-usergeneratedcontent.net/galleries/123456.js",
            "https://aa.gold-usergeneratedcontent.net/123456789/1/abc.webp",
            "https://gold-usergeneratedcontent.net/common.js",
            "https://nhentai.net/",
            "https://nhentai.net/g/123456/1/",
            "https://i.nhentai.net/galleries/123456/1.jpg",
            "https://i3.nhentai.net/galleries/123456/1.webp",
            "https://t.nhentai.net/galleries/123456/cover.jpg",
            "https://t5.nhentai.net/galleries/123456/thumb.jpg",
            "https://static.nhentai.net/js/bundle.js",
            "https://cdn.nhentai.net/css/style.css",
            "https://challenges.cloudflare.com/turnstile/v0/api.js",
        )
        for (url in allowedUrls) {
            assertFalse("Expected allowed (navigation): $url", AdBlocker.shouldBlockNavigation(url, isSameDomain = false))
            val host = AdBlocker.extractHost(url)!!
            assertFalse("Expected allowed (host): $host", AdBlocker.matchesBlockedHost(host))
        }
    }

    @Test
    fun respectsDisabledFlagAndSameDomainAndNonMetrikaYandex() {
        assertFalse(AdBlocker.shouldBlockNavigation("https://yandex.ru/search/?text=test", isSameDomain = false))
        assertFalse(AdBlocker.shouldBlockNavigation("https://a.magsrv.com/ad.js", isSameDomain = true))
        AdBlocker.enabled = false
        assertFalse(AdBlocker.shouldBlockNavigation("https://a.magsrv.com/ad.js", isSameDomain = false))
    }
}
