"use strict";

const ALLOWED = new Set([
  "hitomi.la",
  "gold-usergeneratedcontent.net",
  "nhentai.net",
  "challenges.cloudflare.com"
]);

const BLOCKED = new Set([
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
  "js.pusher.com"
]);

const POPUNDER_REDIRECT_DOMAINS = new Set([
  "stripchat.com", "chaturbate.com", "bongacams.com",
  "livejasmin.com", "camsoda.com", "myfreecams.com"
]);

const CAM_AD_PREFIXES = ["go.", "creative.", "track.", "aff.", "promo.", "m.stripchat."];

function normHost(raw) {
  return (raw || "").toLowerCase().replace(/\.+$/, "").replace(/^www\./, "");
}

function matchesSet(host, set) {
  let h = normHost(host);
  if (!h) return false;
  if (set.has(h)) return true;
  let dot = h.indexOf(".");
  while (dot !== -1 && dot + 1 < h.length) {
    h = h.slice(dot + 1);
    if (set.has(h)) return true;
    dot = h.indexOf(".");
  }
  return false;
}

function getOriginHost(details) {
  const src = details.originUrl || details.documentUrl || "";
  if (!src) return "";
  try {
    return normHost(new URL(src).hostname);
  } catch (_) {
    return "";
  }
}

function shouldBlockPath(host, pathname) {
  if (host === "yandex.ru" || host.endsWith(".yandex.ru")) {
    const p = (pathname || "").toLowerCase();
    return p.startsWith("/metrika") || p.startsWith("/watch/") || p.startsWith("/ads/");
  }
  return false;
}

browser.webRequest.onBeforeRequest.addListener(
  (details) => {
    try {
      const url = new URL(details.url);
      const host = normHost(url.hostname);
      if (!host || matchesSet(host, ALLOWED)) return {};

      if (matchesSet(host, BLOCKED) || shouldBlockPath(host, url.pathname)) {
        return { cancel: true };
      }

      if (matchesSet(host, POPUNDER_REDIRECT_DOMAINS)) {
        if (details.type !== "main_frame") {
          return { cancel: true };
        }
        if (CAM_AD_PREFIXES.some((p) => host.startsWith(p))) {
          return { cancel: true };
        }
        const originHost = getOriginHost(details);
        if (originHost && originHost !== host && !matchesSet(originHost, POPUNDER_REDIRECT_DOMAINS)) {
          return { cancel: true };
        }
      }
    } catch (_) {}
    return {};
  },
  { urls: ["http://*/*", "https://*/*"] },
  ["blocking"]
);
