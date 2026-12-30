"use strict";

const NATIVE_APP = "prism_warp_router";

let rules = {};       // normalizedHost -> "Dns1111" | "Warp1111"
let warpPort = 18771;
let dohPort = 18772;
let warpReady = false;
let dohReady = false;
const tabModes = new Map(); // tabId -> "Dns1111" | "Warp1111"

let port = null;
try {
  port = browser.runtime.connectNative(NATIVE_APP);
  port.onMessage.addListener((msg) => {
    if (!msg || typeof msg !== "object") return;
    if (msg.type === "sync_rules") {
      rules = msg.rules && typeof msg.rules === "object" ? msg.rules : {};
      if (typeof msg.warpPort === "number") warpPort = msg.warpPort;
      if (typeof msg.dohPort === "number") dohPort = msg.dohPort;
      warpReady = !!msg.warpReady;
      dohReady = !!msg.dohReady;
      // Clear stale tab overrides when rules change
      tabModes.clear();
    }
  });
  port.onDisconnect.addListener(() => {
    port = null;
  });
} catch (e) {
  console.warn("[PrismWarpRouter] connectNative failed:", e);
}

function normalizeHost(raw) {
  if (!raw || typeof raw !== "string") return "";
  let h = raw.trim().toLowerCase().replace(/\.$/, "");
  if (h.startsWith("www.")) h = h.slice(4);
  return h;
}

function isLocalOrPrivate(host) {
  if (!host) return true;
  if (host === "localhost" || host === "127.0.0.1" || host === "::1" || host === "[::1]") return true;
  if (host.startsWith("127.") || host.startsWith("10.") || host.startsWith("192.168.")) return true;
  if (/^172\.(1[6-9]|2\d|3[0-1])\./.test(host)) return true;
  if (host.endsWith(".local") || host.endsWith(".lan")) return true;
  return false;
}

function hostFromUrl(urlStr) {
  if (!urlStr || typeof urlStr !== "string") return "";
  try {
    return normalizeHost(new URL(urlStr).hostname);
  } catch (_) {
    return "";
  }
}

function matchRule(host) {
  const clean = normalizeHost(host);
  if (!clean) return null;
  if (rules[clean]) return rules[clean];
  let candidate = clean;
  while (candidate.includes(".")) {
    candidate = candidate.slice(candidate.indexOf(".") + 1);
    if (rules[candidate]) return rules[candidate];
  }
  return null;
}

function resolveModeForRequest(details) {
  const reqHost = hostFromUrl(details.url);
  if (isLocalOrPrivate(reqHost)) return null;

  const directMode = matchRule(reqHost);
  if (details.type === "main_frame" && typeof details.tabId === "number" && details.tabId >= 0) {
    if (directMode) {
      tabModes.set(details.tabId, directMode);
    } else {
      tabModes.delete(details.tabId);
    }
    return directMode;
  }

  if (directMode) return directMode;

  // Route subresources (CDNs, images, scripts, APIs) of a WARP/DoH tab through the SAME tunnel!
  const docMode = matchRule(hostFromUrl(details.documentUrl)) || matchRule(hostFromUrl(details.originUrl));
  if (docMode) return docMode;

  if (typeof details.tabId === "number" && details.tabId >= 0) {
    return tabModes.get(details.tabId) || null;
  }
  return null;
}

if (browser.proxy && browser.proxy.onRequest) {
  browser.proxy.onRequest.addListener(
    (details) => {
      try {
        const mode = resolveModeForRequest(details);
        if (mode === "Warp1111" && warpReady) {
          return { type: "socks", host: "127.0.0.1", port: warpPort, proxyDNS: true };
        }
        if (mode === "Dns1111" && dohReady) {
          return { type: "socks", host: "127.0.0.1", port: dohPort, proxyDNS: true };
        }
      } catch (e) {
        if (port) {
          try { port.postMessage({ type: "proxy_error", error: String(e) }); } catch (_) {}
        }
      }
      return { type: "direct" };
    },
    { urls: ["<all_urls>"] },
  );

  if (browser.proxy.onError) {
    browser.proxy.onError.addListener((err) => {
      if (port) {
        try { port.postMessage({ type: "proxy_error", error: err && err.message ? err.message : String(err) }); } catch (_) {}
      }
    });
  }
}

if (browser.tabs && browser.tabs.onRemoved) {
  browser.tabs.onRemoved.addListener((tabId) => {
    tabModes.delete(tabId);
  });
}
