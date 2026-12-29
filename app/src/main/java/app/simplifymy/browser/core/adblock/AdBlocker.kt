package app.simplifymy.browser.core.adblock

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.net.URI

/**
 * Lightweight zero-lag native domain & popunder blocker.
 * Works alongside GeckoView ETP Strict and the built-in `prism-adblock` WebExtension.
 */
object AdBlocker {
    private val _blockedCount = MutableStateFlow(0)
    val blockedCount: StateFlow<Int> = _blockedCount.asStateFlow()

    @Volatile
    var enabled: Boolean = true

    val BLOCKED_DOMAINS: Set<String> = hashSetOf(
        // Global ad & tracking networks
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "googletagservices.com",
        "googletagmanager.com", "google-analytics.com", "adservice.google.com", "pagead2.googlesyndication.com",
        "taboola.com", "outbrain.com", "mgid.com", "revcontent.com", "criteo.com", "criteo.net",
        "adnxs.com", "rubiconproject.com", "pubmatic.com", "openx.net", "casalemedia.com",
        "adsrvr.org", "advertising.com", "amazon-adsystem.com", "moatads.com", "scorecardresearch.com",
        "quantserve.com", "bluekai.com", "demdex.net", "krxd.net", "hotjar.com", "mixpanel.com",
        "segment.io", "amplitude.com", "branch.io", "adjust.com", "appsflyer.com", "kochava.com",
        "unityads.unity3d.com", "applovin.com", "vungle.com", "chartboost.com", "inmobi.com",
        "mopub.com", "adcolony.com", "tapjoy.com", "fyber.com", "ironsrc.com", "smaato.net",
        "yieldmo.com", "teads.tv", "smartadserver.com", "contextweb.com", "lijit.com", "sovrn.com",
        "indexww.com", "sharethrough.com", "triplelift.com", "33across.com", "media.net",
        "zedo.com", "exponential.com", "tribalfusion.com", "buysellads.com", "carbonads.net",
        "bidswitch.net", "bidvertiser.com", "adform.net", "adroll.com", "mathtag.com", "rlcdn.com",
        "agkn.com", "exelator.com", "eyeota.net", "turn.com", "spotxchange.com", "gumgum.com",
        "kargo.com", "flashtalking.com", "serving-sys.com", "sizmek.com", "conversantmedia.com",
        "dotomi.com", "nexac.com", "omtrdc.net", "2o7.net", "everesttech.net", "clicktale.net",
        "crazyegg.com", "mouseflow.com", "luckyorange.com", "fullstory.com", "sentry.io",
        // Popunder / adult / aggressive redirect ad networks
        "popads.net", "popcash.net", "exoclick.com", "exosrv.com", "syndication.exoclick.com",
        "realsrv.com", "magsrv.com", "pemsrv.com", "juicyads.com", "trafficjunky.net",
        "trafficjunky.com", "trafficfactory.biz", "ero-advertising.com", "plugrush.com",
        "adsterra.com", "highperformanceformat.com", "topcreativeformat.com", "effectivegatecpm.com",
        "profitabledisplaynetwork.com", "profitablecpmrate.com", "propellerads.com", "propush.me",
        "onclickads.net", "onclickmax.com", "onclickalgo.com", "onclkds.com", "deloton.com",
        "admaven.com", "dwin1.com", "hilltopads.com", "hilltopads.net", "clickadu.com",
        "clickaine.com", "adspyglass.com", "a-ads.com", "coinzilla.com", "cointraffic.io",
        "richads.com", "evadav.com", "pushground.com", "zeropark.com", "galaksion.com",
        "rollerads.com", "monetag.com", "alwingulla.com", "oagnit.com", "whourl.com",
        "syndication.realsrv.com", "tsyndicate.com", "tsnsrv.com", "bidgear.com", "traffichunt.com",
        "adxpansion.com", "avads.info", "etahub.com", "awempire.com", "stripchat.com",
        "chaturbate.com", "bongacams.com", "livejasmin.com", "camsoda.com", "myfreecams.com",
        "m.exoclick.com", "a.magsrv.com", "s.magsrv.com", "a.realsrv.com", "s.pemsrv.com",
        "adskeeper.com", "adskeeper.co.uk", "trafic.xyz", "go.onclasrv.com", "go.rcvlink.com",
        "acint.net", "adcash.com", "adf.ly", "ouo.io", "shorte.st", "linkvertise.com",
        "bc.vc", "adfly.com", "bitmedia.io", "pushame.com", "notifpush.com", "izooto.com",
        "onesignal.com", "webpushs.com", "gravitec.net", "sendpulse.com",
        // Vietnamese & SEA ad/tracking networks
        "admicro.vn", "vcmedia.vn", "adtima.vn", "ants.vn", "eclick.vn", "novanet.vn",
        "ambientdigital.vn", "polyad.net", "adnetwork.vn", "yomedia.vn", "ural.vn",
        "media.adnetwork.vn", "ad.vatgia.com", "ads.zalo.me", "zaloapp.com", "log.zingmp3.vn",
        "logging.admicro.vn", "lg1.logging.admicro.vn", "adx.admicro.vn", "media1.admicro.vn",
        "sspapi.admicro.vn", "cdn.adtima.vn", "api.adtima.vn", "za.zdn.vn", "stc-sp.zing.vn",
        "tracking.vnexpress.net", "ad.fpt.vn", "blueseed.tv", "adpia.vn", "accesstrade.vn",
        "masoffer.com", "mgid.vn", "dable.io", "innity.net", "innity.com",
        // Social tracking pixels & telemetry
        "connect.facebook.net", "pixel.facebook.com", "an.facebook.com", "graph.facebook.com",
        "analytics.tiktok.com", "ads.tiktok.com", "business-api.tiktok.com",
        "bat.bing.com", "ads.twitter.com", "analytics.twitter.com", "t.co",
        "ads.linkedin.com", "px.ads.linkedin.com", "snap.licdn.com",
        "ads.pinterest.com", "ct.pinterest.com", "sc-static.net", "tr.snapchat.com",
        "ads.reddit.com", "alb.reddit.com", "events.redditmedia.com",
        "analytics.yahoo.com", "ads.yahoo.com", "gemini.yahoo.com",
        "yandex.ru", "mc.yandex.ru", "an.yandex.ru", "statcounter.com", "histats.com",
        "amung.us", "whos.amung.us", "newrelic.com", "nr-data.net", "bugsnag.com",
        "crashlytics.com", "app-measurement.com", "firebaseinstallations.googleapis.com",
        // Cookie/consent/push annoyances
        "cdn.cookielaw.org", "consent.cookiebot.com", "quantcast.mgr.consensu.org",
        "cdn.onesignal.com", "js.pusher.com", "a.adtng.com", "b.adtng.com",
    )

    fun extractHost(url: String): String? {
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) return null
        return runCatching {
            URI(url).host?.lowercase()?.removePrefix("www.")
        }.getOrNull() ?: run {
            url.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
                .substringBefore(':').lowercase().removePrefix("www.").takeIf { it.isNotBlank() }
        }
    }

    /**
     * Checks whether `url` matches a blocked ad/tracker/popunder domain (exact or subdomain).
     * Never blocks when `isSameDomain` is true (prevents breaking first-party navigation).
     */
    fun shouldBlockNavigation(url: String, isSameDomain: Boolean): Boolean {
        if (!enabled || isSameDomain) return false
        val host = extractHost(url) ?: return false
        return matchesBlockedHost(host)
    }

    fun matchesBlockedHost(rawHost: String): Boolean {
        var host = rawHost.lowercase().trimEnd('.')
        if (host in BLOCKED_DOMAINS) return true
        var dot = host.indexOf('.')
        while (dot != -1 && dot + 1 < host.length) {
            host = host.substring(dot + 1)
            if (host in BLOCKED_DOMAINS) return true
            dot = host.indexOf('.')
        }
        return false
    }

    fun recordBlocked() {
        _blockedCount.update { it + 1 }
    }

    fun resetCount() {
        _blockedCount.value = 0
    }
}
