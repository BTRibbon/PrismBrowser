"use strict";

const BLOCKED = new Set([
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
  "dotomi.com", "omtrdc.net", "2o7.net", "everesttech.net", "clicktale.net", "crazyegg.com",
  "mouseflow.com", "luckyorange.com", "fullstory.com", "popads.net", "popcash.net",
  "exoclick.com", "exosrv.com", "realsrv.com", "magsrv.com", "pemsrv.com", "juicyads.com",
  "trafficjunky.net", "trafficjunky.com", "trafficfactory.biz", "ero-advertising.com",
  "plugrush.com", "adsterra.com", "highperformanceformat.com", "topcreativeformat.com",
  "effectivegatecpm.com", "profitabledisplaynetwork.com", "profitablecpmrate.com",
  "propellerads.com", "propush.me", "onclickads.net", "onclickmax.com", "onclickalgo.com",
  "onclkds.com", "deloton.com", "admaven.com", "hilltopads.com", "hilltopads.net",
  "clickadu.com", "clickaine.com", "adspyglass.com", "a-ads.com", "coinzilla.com",
  "cointraffic.io", "richads.com", "evadav.com", "pushground.com", "zeropark.com",
  "galaksion.com", "rollerads.com", "monetag.com", "alwingulla.com", "tsyndicate.com",
  "tsnsrv.com", "bidgear.com", "traffichunt.com", "adxpansion.com", "adskeeper.com",
  "adskeeper.co.uk", "acint.net", "adcash.com", "bitmedia.io", "izooto.com", "onesignal.com",
  "webpushs.com", "gravitec.net", "admicro.vn", "vcmedia.vn", "adtima.vn", "ants.vn",
  "eclick.vn", "novanet.vn", "ambientdigital.vn", "polyad.net", "adnetwork.vn", "yomedia.vn",
  "ural.vn", "blueseed.tv", "adpia.vn", "accesstrade.vn", "masoffer.com", "dable.io",
  "innity.net", "innity.com", "connect.facebook.net", "pixel.facebook.com", "an.facebook.com",
  "analytics.tiktok.com", "ads.tiktok.com", "bat.bing.com", "ads.twitter.com",
  "analytics.twitter.com", "ads.linkedin.com", "px.ads.linkedin.com", "ads.pinterest.com",
  "tr.snapchat.com", "ads.reddit.com", "alb.reddit.com", "mc.yandex.ru", "an.yandex.ru",
  "statcounter.com", "histats.com", "whos.amung.us", "adtng.com"
]);

function isBlockedHost(host) {
  let h = host.toLowerCase();
  if (BLOCKED.has(h)) return true;
  let dot = h.indexOf(".");
  while (dot !== -1 && dot + 1 < h.length) {
    h = h.slice(dot + 1);
    if (BLOCKED.has(h)) return true;
    dot = h.indexOf(".");
  }
  return false;
}

browser.webRequest.onBeforeRequest.addListener(
  (details) => {
    try {
      if (details.type === "main_frame") return {};
      const url = new URL(details.url);
      if (isBlockedHost(url.hostname)) {
        return { cancel: true };
      }
    } catch (_) {}
    return {};
  },
  { urls: ["http://*/*", "https://*/*"] },
  ["blocking"]
);
