"use strict";

const ALLOWED = new Set([
  "hitomi.la",
  "gold-usergeneratedcontent.net",
  "nhentai.net",
  "challenges.cloudflare.com"
]);

const STRICT_SITE_DOMAINS = new Set([
  "hitomi.la",
  "nhentai.net"
]);

const CORE_CDN_ALLOWLIST = new Set([
  "hitomi.la",
  "gold-usergeneratedcontent.net",
  "nhentai.net",
  "challenges.cloudflare.com",
  "ajax.googleapis.com",
  "cdnjs.cloudflare.com",
  "cdn.jsdelivr.net",
  "code.jquery.com",
  "hcaptcha.com",
  "recaptcha.net",
  "gstatic.com"
]);

const STRICT_BLOCKED_TYPES = new Set([
  "script",
  "sub_frame",
  "beacon",
  "ping",
  "xmlhttprequest",
  "object",
  "websocket"
]);

const HEX_AD_DOMAIN_RE = /(^|\.)[0-9a-f]{8,}\.[0-9a-f]{8,}\./i;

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
  "js.pusher.com"
]);

const POPUNDER_REDIRECT_DOMAINS = new Set([
  "stripchat.com", "chaturbate.com", "bongacams.com",
  "livejasmin.com", "camsoda.com", "myfreecams.com"
]);

const CAM_AD_PREFIXES = ["go.", "creative.", "track.", "aff.", "promo.", "m.stripchat."];

// Lightweight per-tab state for structural filtering & popunder tab auto-closing
const tabHosts = new Map();
const suspiciousPopupTabs = new Map();
const recentTrustedLinks = new Map(); // normalized URL -> timestamp

const POPUP_TTL_MS = 8000;
const TRUSTED_LINK_TTL_MS = 3000;

function normHost(raw) {
  return (raw || "").toLowerCase().replace(/\.+$/, "").replace(/^www\./, "");
}

function hostFromUrl(rawUrl) {
  if (!rawUrl || !/^https?:\/\//i.test(rawUrl)) return "";
  try {
    return normHost(new URL(rawUrl).hostname);
  } catch (_) {
    return "";
  }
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

function isStrictSiteHost(host) {
  return matchesSet(host, STRICT_SITE_DOMAINS);
}

function isAllowedCoreOrCdn(host) {
  return matchesSet(host, CORE_CDN_ALLOWLIST);
}

function isHexRandomAdDomain(host) {
  const h = normHost(host);
  if (!h || matchesSet(h, CORE_CDN_ALLOWLIST)) return false;
  return HEX_AD_DOMAIN_RE.test(h);
}

function isKnownBadHost(host) {
  const h = normHost(host);
  if (!h || matchesSet(h, ALLOWED)) return false;
  return matchesSet(h, BLOCKED) || isHexRandomAdDomain(h);
}

function getOriginHost(details) {
  const src = details.originUrl || details.documentUrl || details.initiator || "";
  const direct = hostFromUrl(src);
  if (direct) return direct;
  if (typeof details.tabId === "number" && details.tabId >= 0) {
    return tabHosts.get(details.tabId) || "";
  }
  return "";
}

function getStrictContextHost(details) {
  const candidates = [
    hostFromUrl(details.originUrl),
    hostFromUrl(details.documentUrl),
    hostFromUrl(details.initiator),
    (typeof details.tabId === "number" && details.tabId >= 0) ? (tabHosts.get(details.tabId) || "") : ""
  ];
  for (let i = 0; i < candidates.length; i++) {
    if (candidates[i] && isStrictSiteHost(candidates[i])) return candidates[i];
  }
  return "";
}

function shouldBlockPath(host, pathname) {
  if (host === "yandex.ru" || host.endsWith(".yandex.ru")) {
    const p = (pathname || "").toLowerCase();
    return p.startsWith("/metrika") || p.startsWith("/watch/") || p.startsWith("/ads/");
  }
  return false;
}

function pruneMap(map, ttlMs) {
  const now = Date.now();
  for (const [k, ts] of map.entries()) {
    if (now - ts > ttlMs) map.delete(k);
  }
}

function isRecentlyTrustedUrl(rawUrl) {
  if (!rawUrl) return false;
  pruneMap(recentTrustedLinks, TRUSTED_LINK_TTL_MS);
  if (recentTrustedLinks.has(rawUrl)) return true;
  const host = hostFromUrl(rawUrl);
  if (!host) return false;
  for (const [trustedUrl] of recentTrustedLinks.entries()) {
    if (hostFromUrl(trustedUrl) === host) return true;
  }
  return false;
}

function safeCloseTab(tabId) {
  try {
    if (browser.tabs && typeof browser.tabs.remove === "function" && typeof tabId === "number" && tabId >= 0) {
      browser.tabs.remove(tabId).catch(() => {});
    }
  } catch (_) {}
  suspiciousPopupTabs.delete(tabId);
}

function shouldCloseCrossDomainPopup(url) {
  if (!url || url === "about:blank") return false;
  if (!/^https?:\/\//i.test(url)) return false;
  const host = hostFromUrl(url);
  if (!host) return false;
  if (isAllowedCoreOrCdn(host)) return false;
  if (isKnownBadHost(host) || matchesSet(host, POPUNDER_REDIRECT_DOMAINS)) return true;
  if (isRecentlyTrustedUrl(url)) return false;
  return true;
}

// Track genuine visible link clicks reported by content.js on hitomi.la / nhentai.net
try {
  if (browser.runtime && browser.runtime.onMessage) {
    browser.runtime.onMessage.addListener((msg) => {
      if (msg && msg.type === "prism_user_link" && typeof msg.url === "string" && /^https?:\/\//i.test(msg.url)) {
        const host = hostFromUrl(msg.url);
        if (host && !isKnownBadHost(host) && !matchesSet(host, POPUNDER_REDIRECT_DOMAINS)) {
          pruneMap(recentTrustedLinks, TRUSTED_LINK_TTL_MS);
          recentTrustedLinks.set(msg.url, Date.now());
        }
      }
    });
  }
} catch (_) {}

// Primary request filter (blocking)
browser.webRequest.onBeforeRequest.addListener(
  (details) => {
    try {
      const url = new URL(details.url);
      const host = normHost(url.hostname);
      if (!host) return {};

      const prevTabHost = (typeof details.tabId === "number" && details.tabId >= 0)
        ? (tabHosts.get(details.tabId) || "")
        : "";

      if (details.type === "main_frame" && typeof details.tabId === "number" && details.tabId >= 0) {
        if (isAllowedCoreOrCdn(host)) {
          tabHosts.set(details.tabId, host);
          return {};
        }
        // Check if this main_frame tab is a flagged popunder spawned from hitomi.la/nhentai.net
        const popupTs = suspiciousPopupTabs.get(details.tabId);
        if (popupTs && Date.now() - popupTs <= POPUP_TTL_MS && shouldCloseCrossDomainPopup(details.url)) {
          safeCloseTab(details.tabId);
          return { cancel: true };
        }
      }

      if (matchesSet(host, ALLOWED)) return {};

      if (isKnownBadHost(host) || shouldBlockPath(host, url.pathname)) {
        if (details.type === "main_frame" && suspiciousPopupTabs.has(details.tabId)) {
          safeCloseTab(details.tabId);
        }
        return { cancel: true };
      }

      // Structural strict allowlist for hitomi.la / nhentai.net subresources
      const strictHost = getStrictContextHost(details);
      if (strictHost && STRICT_BLOCKED_TYPES.has(details.type)) {
        if (!isAllowedCoreOrCdn(host)) {
          return { cancel: true };
        }
      }

      if (matchesSet(host, POPUNDER_REDIRECT_DOMAINS)) {
        if (details.type !== "main_frame") {
          return { cancel: true };
        }
        if (CAM_AD_PREFIXES.some((p) => host.startsWith(p))) {
          return { cancel: true };
        }
        const originHost = getOriginHost(details) || prevTabHost;
        if (originHost && originHost !== host && !matchesSet(originHost, POPUNDER_REDIRECT_DOMAINS)) {
          return { cancel: true };
        }
      }

      if (details.type === "main_frame" && typeof details.tabId === "number" && details.tabId >= 0) {
        tabHosts.set(details.tabId, host);
      }
    } catch (_) {}
    return {};
  },
  { urls: ["http://*/*", "https://*/*"] },
  ["blocking"]
);

// Auto-close cross-domain popunder tabs spawned from hitomi.la / nhentai.net
try {
  if (browser.webNavigation && browser.webNavigation.onCreatedNavigationTarget) {
    browser.webNavigation.onCreatedNavigationTarget.addListener((details) => {
      try {
        const srcHost = tabHosts.get(details.sourceTabId) || hostFromUrl(details.sourceUrl);
        if (!isStrictSiteHost(srcHost)) return;
        const targetId = details.tabId;
        const targetUrl = details.url || "";
        if (typeof targetId !== "number" || targetId < 0) return;

        if (!targetUrl || targetUrl === "about:blank") {
          pruneMap(suspiciousPopupTabs, POPUP_TTL_MS);
          suspiciousPopupTabs.set(targetId, Date.now());
          return;
        }
        if (shouldCloseCrossDomainPopup(targetUrl)) {
          safeCloseTab(targetId);
        }
      } catch (_) {}
    });
  }
} catch (_) {}

try {
  if (browser.tabs && browser.tabs.onCreated) {
    browser.tabs.onCreated.addListener((tab) => {
      try {
        if (!tab || typeof tab.id !== "number") return;
        const openerHost = (typeof tab.openerTabId === "number") ? (tabHosts.get(tab.openerTabId) || "") : "";
        if (!isStrictSiteHost(openerHost)) return;
        const targetUrl = tab.pendingUrl || tab.url || "";
        if (!targetUrl || targetUrl === "about:blank") {
          pruneMap(suspiciousPopupTabs, POPUP_TTL_MS);
          suspiciousPopupTabs.set(tab.id, Date.now());
          return;
        }
        if (shouldCloseCrossDomainPopup(targetUrl)) {
          safeCloseTab(tab.id);
        }
      } catch (_) {}
    });
  }

  if (browser.tabs && browser.tabs.onUpdated) {
    browser.tabs.onUpdated.addListener((tabId, changeInfo, tab) => {
      try {
        const url = changeInfo.url || (tab && tab.url) || "";
        if (!url) return;
        const host = hostFromUrl(url);
        const popupTs = suspiciousPopupTabs.get(tabId);
        if (popupTs && Date.now() - popupTs <= POPUP_TTL_MS) {
          if (shouldCloseCrossDomainPopup(url)) {
            safeCloseTab(tabId);
            return;
          }
          if (host && isAllowedCoreOrCdn(host)) {
            suspiciousPopupTabs.delete(tabId);
          }
        }
        if (host) {
          tabHosts.set(tabId, host);
        }
      } catch (_) {}
    });
  }

  if (browser.tabs && browser.tabs.onRemoved) {
    browser.tabs.onRemoved.addListener((tabId) => {
      tabHosts.delete(tabId);
      suspiciousPopupTabs.delete(tabId);
    });
  }
} catch (_) {}
