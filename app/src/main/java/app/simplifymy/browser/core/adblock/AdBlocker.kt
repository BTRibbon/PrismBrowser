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

    val ALLOWED_DOMAINS: Set<String> = hashSetOf(
        "hitomi.la",
        "gold-usergeneratedcontent.net",
        "nhentai.net",
        "challenges.cloudflare.com",
    )

    val STRICT_SITE_DOMAINS: Set<String> = hashSetOf(
        "hitomi.la",
        "nhentai.net",
    )

    val CDN_ALLOWLIST_DOMAINS: Set<String> = hashSetOf(
        "ajax.googleapis.com",
        "cdnjs.cloudflare.com",
        "cdn.jsdelivr.net",
        "code.jquery.com",
        "hcaptcha.com",
        "recaptcha.net",
        "gstatic.com",
    )

    private val HEX_AD_DOMAIN_REGEX = Regex("(^|\\.)[0-9a-f]{8,}\\.[0-9a-f]{8,}\\.", RegexOption.IGNORE_CASE)

    val BLOCKED_DOMAINS: Set<String> = hashSetOf(
        // Global ad & tracking networks
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "googletagservices.com",
        "googletagmanager.com", "google-analytics.com", "adservice.google.com",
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
        // Adult / manga / popunder / aggressive redirect ad networks (nhentai.net, hitomi.la, etc.)
        "displayendpointstarring.com", "viiayrmr.com",
        "popads.net", "popcash.net", "popunder.net",
        "exoclick.com", "exoclick.net", "exoclick-cdn.com", "exosrv.com", "exosrv.net",
        "exdynsrv.com", "realsrv.com", "realsrv.net", "magsrv.com", "magsrv.net",
        "pemsrv.com", "pemsrv.net", "twinrdsrv.com", "twinrdsyn.com",
        "juicyads.com", "juicyads.net", "jads.co",
        "trafficjunky.net", "trafficjunky.com", "tjstatic.com", "trafficfactory.biz",
        "trafficstars.com", "tsyndicate.com", "tsyndicate.net", "tsnsrv.com",
        "ero-advertising.com", "plugrush.com", "adspyglass.com",
        "adsterra.com", "highperformanceformat.com", "topcreativeformat.com", "effectivegatecpm.com",
        "profitabledisplaynetwork.com", "profitablecpmrate.com",
        "propellerads.com", "propush.me", "monetag.com", "alwingulla.com", "al5sm.com", "acscdn.com",
        "optnx.com", "dolohen.com", "bvtpk.com", "wpadmngr.com",
        "onclickads.net", "onclickmax.com", "onclickalgo.com", "onclkds.com", "onclasrv.com",
        "deloton.com", "admaven.com", "dwin1.com", "hilltopads.com", "hilltopads.net",
        "clickadu.com", "clickaine.com", "clickppv.com", "clevernt.com", "clksite.com",
        "clkrev.com", "clkmg.com", "a-ads.com", "coinzilla.com", "cointraffic.io",
        "richads.com", "evadav.com", "pushground.com", "pushwoosh.com", "pushwhy.com",
        "pushno.com", "pushtop.net", "inpagepush.com", "zeropark.com", "galaksion.com",
        "rollerads.com", "oagnit.com", "whourl.com", "bidgear.com", "traffichunt.com",
        "adxpansion.com", "avads.info", "etahub.com", "awempire.com", "adexchangeclear.com",
        "ad-delivery.net", "adsco.re", "xlirdr.com", "xlivrdr.com", "mnaspm.com",
        "hpyjmp.com", "rmhfrtnd.com", "bngpt.com", "blcdog.com", "sacdnssedge.com",
        "labadena.com", "adskeeper.com", "adskeeper.co.uk", "trafic.xyz", "rcvlink.com",
        "acint.net", "adcash.com", "adf.ly", "ouo.io", "shorte.st", "linkvertise.com",
        "bc.vc", "adfly.com", "bitmedia.io", "pushame.com", "notifpush.com", "izooto.com",
        "onesignal.com", "webpushs.com", "gravitec.net", "sendpulse.com", "adtng.com",
        // Vietnamese & SEA ad/tracking networks
        "admicro.vn", "vcmedia.vn", "adtima.vn", "ants.vn", "eclick.vn", "novanet.vn",
        "ambientdigital.vn", "polyad.net", "adnetwork.vn", "yomedia.vn", "ural.vn",
        "ad.vatgia.com", "ads.zalo.me", "zaloapp.com", "log.zingmp3.vn",
        "za.zdn.vn", "stc-sp.zing.vn", "tracking.vnexpress.net", "ad.fpt.vn",
        "blueseed.tv", "adpia.vn", "accesstrade.vn", "masoffer.com", "mgid.vn",
        "dable.io", "innity.net", "innity.com",
        // Social tracking pixels & telemetry
        "connect.facebook.net", "pixel.facebook.com", "an.facebook.com", "graph.facebook.com",
        "analytics.tiktok.com", "ads.tiktok.com", "business-api.tiktok.com",
        "bat.bing.com", "ads.twitter.com", "analytics.twitter.com", "t.co",
        "ads.linkedin.com", "px.ads.linkedin.com", "snap.licdn.com",
        "ads.pinterest.com", "ct.pinterest.com", "sc-static.net", "tr.snapchat.com",
        "ads.reddit.com", "alb.reddit.com", "events.redditmedia.com",
        "analytics.yahoo.com", "ads.yahoo.com", "gemini.yahoo.com",
        "mc.yandex.ru", "an.yandex.ru", "bs.yandex.ru", "yabs.yandex.ru", "awaps.yandex.ru",
        "ads.yandex.ru", "statcounter.com", "histats.com", "amung.us", "whos.amung.us",
        "newrelic.com", "nr-data.net", "bugsnag.com", "crashlytics.com",
        "app-measurement.com", "firebaseinstallations.googleapis.com",
        // Cookie/consent/push annoyances
        "cdn.cookielaw.org", "consent.cookiebot.com", "quantcast.mgr.consensu.org",
        "js.pusher.com",
    )

    /**
     * Cam / affiliate domains frequently opened as popunders from adult manga sites.
     * Blocked on subframes, redirects, and cross-domain popups from another site,
     * while still allowing deliberate direct navigation if the user types the URL.
     */
    val POPUNDER_REDIRECT_DOMAINS: Set<String> = hashSetOf(
        "stripchat.com", "chaturbate.com", "bongacams.com",
        "livejasmin.com", "camsoda.com", "myfreecams.com",
    )

    private val CAM_AD_SUBDOMAIN_PREFIXES = arrayOf(
        "go.", "creative.", "track.", "aff.", "promo.", "m.stripchat.",
    )

    fun extractHost(url: String): String? {
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) return null
        return runCatching {
            URI(url).host?.lowercase()?.trimEnd('.')?.removePrefix("www.")
        }.getOrNull() ?: run {
            url.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
                .substringBefore(':').lowercase().trimEnd('.').removePrefix("www.").takeIf { it.isNotBlank() }
        }
    }

    private fun extractPath(url: String): String {
        val afterScheme = url.substringAfter("://", "")
        val slashIdx = afterScheme.indexOf('/')
        if (slashIdx == -1) return "/"
        return afterScheme.substring(slashIdx).substringBefore('#').lowercase()
    }

    private fun matchesDomainSet(rawHost: String, domains: Set<String>): Boolean {
        var host = rawHost.lowercase().trimEnd('.')
        if (host in domains) return true
        var dot = host.indexOf('.')
        while (dot != -1 && dot + 1 < host.length) {
            host = host.substring(dot + 1)
            if (host in domains) return true
            dot = host.indexOf('.')
        }
        return false
    }

    fun isAllowedHost(rawHost: String): Boolean {
        return matchesDomainSet(rawHost, ALLOWED_DOMAINS)
    }

    fun isAllowedForStrictSite(rawHost: String): Boolean {
        return matchesDomainSet(rawHost, ALLOWED_DOMAINS) || matchesDomainSet(rawHost, CDN_ALLOWLIST_DOMAINS)
    }

    fun isStrictSiteHost(rawHost: String): Boolean {
        return matchesDomainSet(rawHost, STRICT_SITE_DOMAINS)
    }

    fun isHexRandomAdDomain(rawHost: String): Boolean {
        val host = rawHost.lowercase().trimEnd('.')
        if (host.isEmpty() || isAllowedForStrictSite(host)) return false
        return HEX_AD_DOMAIN_REGEX.containsMatchIn(host)
    }

    /**
     * Checks whether `url` matches a blocked ad/tracker/popunder domain, hex-random domain,
     * tracker path, or structural cross-domain popunder launched from hitomi.la/nhentai.net.
     * Never blocks allowlisted core/CDN hosts or same-domain first-party navigation.
     */
    fun shouldBlockNavigation(
        url: String,
        isSameDomain: Boolean,
        lastUri: String? = null,
        isSubframeRequest: Boolean = false,
        isRedirect: Boolean = false,
        isDirectNavigation: Boolean = false,
    ): Boolean {
        if (!enabled || isSameDomain) return false
        val host = extractHost(url) ?: return false
        if (isAllowedHost(host)) return false
        if (matchesBlockedHost(host)) return true
        if (shouldBlockPathRule(url, host)) return true

        val prevHost = lastUri?.let { extractHost(it) }
        if (prevHost != null && isStrictSiteHost(prevHost) && !isAllowedForStrictSite(host)) {
            if (isSubframeRequest || isRedirect || !isDirectNavigation) {
                return true
            }
        }

        if (matchesDomainSet(host, POPUNDER_REDIRECT_DOMAINS)) {
            if (isSubframeRequest || isRedirect) return true
            if (CAM_AD_SUBDOMAIN_PREFIXES.any { host.startsWith(it) || host == it.trimEnd('.') }) return true
            if (prevHost != null && prevHost != host && !isDirectNavigation) return true
        }
        return false
    }

    fun shouldBlockPathRule(url: String, rawHost: String = extractHost(url).orEmpty()): Boolean {
        val host = rawHost.lowercase().trimEnd('.')
        if (isAllowedHost(host)) return false
        if (host == "yandex.ru" || host.endsWith(".yandex.ru")) {
            val path = extractPath(url)
            if (path.startsWith("/metrika") || path.startsWith("/watch/") || path.startsWith("/ads/")) return true
        }
        return false
    }

    fun matchesBlockedHost(rawHost: String): Boolean {
        val host = rawHost.lowercase().trimEnd('.')
        if (isAllowedHost(host)) return false
        if (isHexRandomAdDomain(host)) return true
        return matchesDomainSet(host, BLOCKED_DOMAINS)
    }

    fun recordBlocked() {
        _blockedCount.update { it + 1 }
    }

    fun resetCount() {
        _blockedCount.value = 0
    }
}
