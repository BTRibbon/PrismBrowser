(function () {
  "use strict";
  try {
    if (!/^https?:$/i.test(location.protocol)) return;
  } catch (_) {
    return;
  }

  const ALLOWED = [
    "hitomi.la",
    "gold-usergeneratedcontent.net",
    "nhentai.net",
    "challenges.cloudflare.com"
  ];

  const BLOCKED_POPUP_HOSTS = [
    "popads.net", "popcash.net", "popunder.net",
    "exoclick.com", "exoclick.net", "exosrv.com", "exdynsrv.com",
    "realsrv.com", "magsrv.com", "pemsrv.com", "twinrdsrv.com", "twinrdsyn.com",
    "juicyads.com", "juicyads.net", "jads.co",
    "trafficjunky.com", "trafficjunky.net", "tjstatic.com", "trafficstars.com",
    "tsyndicate.com", "tsnsrv.com", "adspyglass.com",
    "adsterra.com", "highperformanceformat.com", "topcreativeformat.com",
    "effectivegatecpm.com", "profitabledisplaynetwork.com", "profitablecpmrate.com",
    "propellerads.com", "propush.me", "monetag.com", "alwingulla.com", "al5sm.com", "acscdn.com",
    "optnx.com", "dolohen.com", "bvtpk.com", "wpadmngr.com",
    "onclickads.net", "onclickmax.com", "onclickalgo.com", "onclkds.com", "onclasrv.com",
    "hilltopads.com", "hilltopads.net", "clickadu.com", "clickaine.com", "clickppv.com",
    "galaksion.com", "evadav.com", "pushwoosh.com", "adskeeper.com", "adskeeper.co.uk",
    "mgid.com", "doubleclick.net", "googlesyndication.com", "adnxs.com", "adtng.com",
    "xlirdr.com", "xlivrdr.com", "mnaspm.com", "hpyjmp.com", "rmhfrtnd.com",
    "bngpt.com", "blcdog.com", "sacdnssedge.com", "labadena.com", "rcvlink.com",
    "stripchat.com", "bongacams.com", "livejasmin.com", "chaturbate.com",
    "camsoda.com", "myfreecams.com", "awempire.com", "etahub.com", "admaven.com", "adcash.com"
  ];

  function normHost(raw) {
    return (raw || "").toLowerCase().replace(/\.+$/, "").replace(/^www\./, "");
  }

  function hostMatches(host, list) {
    const h = normHost(host);
    if (!h) return false;
    for (let i = 0; i < list.length; i++) {
      const d = list[i];
      if (h === d || h.endsWith("." + d)) return true;
    }
    return false;
  }

  const pageHost = normHost(location.hostname);
  const isStrictMangaHost = hostMatches(pageHost, ["nhentai.net", "hitomi.la"]);

  function isBlockedPopupUrl(rawUrl) {
    if (rawUrl === undefined || rawUrl === null || rawUrl === "" || rawUrl === "about:blank") {
      return isStrictMangaHost;
    }
    try {
      const resolved = new URL(String(rawUrl), location.href);
      if (!/^https?:$/i.test(resolved.protocol)) return false;
      const targetHost = normHost(resolved.hostname);
      if (targetHost === pageHost || hostMatches(targetHost, ALLOWED)) return false;
      if (hostMatches(targetHost, BLOCKED_POPUP_HOSTS)) return true;
      return false;
    } catch (_) {
      return false;
    }
  }

  function makeStubWindow() {
    return {
      closed: true,
      focus: function () {},
      blur: function () {},
      close: function () {},
      postMessage: function () {},
      location: { href: "", replace: function () {}, assign: function () {} },
      document: { write: function () {}, writeln: function () {}, open: function () {}, close: function () {} }
    };
  }

  // Hook window.open in the PAGE world (handles GeckoView Xray vision & strict CSP)
  function installPageWorldHook() {
    try {
      if (typeof exportFunction === "function" && window.wrappedJSObject) {
        const w = window.wrappedJSObject;
        if (w.__prismAdBlockHooked) return;
        w.__prismAdBlockHooked = true;
        const origOpen = w.open;
        const wrappedOpen = function (url, target, features) {
          if (isBlockedPopupUrl(url)) {
            const stub = makeStubWindow();
            return typeof cloneInto === "function" ? cloneInto(stub, w, { cloneFunctions: true }) : stub;
          }
          try {
            return origOpen.call(w, url, target, features);
          } catch (_) {
            return null;
          }
        };
        w.open = exportFunction(wrappedOpen, w);
        return;
      }
    } catch (_) {}

    // Fallback: inline script injection
    try {
      const script = document.createElement("script");
      script.textContent =
        "(function(){" +
        "if(window.__prismAdBlockHooked)return;window.__prismAdBlockHooked=true;" +
        "const strict=" + (isStrictMangaHost ? "true" : "false") + ";" +
        "const allowed=" + JSON.stringify(ALLOWED) + ";" +
        "const blocked=" + JSON.stringify(BLOCKED_POPUP_HOSTS) + ";" +
        "const nh=function(h){return (h||'').toLowerCase().replace(/\\.+$/,'').replace(/^www\\./,'');};" +
        "const hm=function(h,l){h=nh(h);for(let i=0;i<l.length;i++){if(h===l[i]||h.endsWith('.'+l[i]))return true;}return false;};" +
        "const ph=nh(location.hostname);" +
        "const isBad=function(u){if(u===undefined||u===null||u===''||u==='about:blank')return strict;try{const r=new URL(String(u),location.href);if(!/^https?:$/i.test(r.protocol))return false;const th=nh(r.hostname);if(th===ph||hm(th,allowed))return false;return hm(th,blocked);}catch(_){return false;}};" +
        "const orig=window.open;" +
        "window.open=function(u){if(isBad(u)){return {closed:true,focus:function(){},blur:function(){},close:function(){},location:{href:'',replace:function(){},assign:function(){}}};}return orig.apply(this,arguments);};" +
        "})();";
      const root = document.head || document.documentElement;
      if (root) {
        root.appendChild(script);
        script.remove();
      }
    } catch (_) {}
  }

  installPageWorldHook();

  // Block synthetic/capture clicks on ad/popunder links & popunder overlay traps on nhentai.net / hitomi.la
  if (!isStrictMangaHost) return;

  function isProtectedElement(el) {
    if (!el || el.nodeType !== 1) return true;
    const id = (el.id || "").toLowerCase();
    const cls = typeof el.className === "string" ? el.className.toLowerCase() : "";
    if (id.startsWith("prism-") || cls.includes("prism-")) return true;
    if (el.hasAttribute && (el.hasAttribute("data-prism-translate") || (el.closest && el.closest("[id^='prism-'],[data-prism-translate]")))) return true;
    if (id.startsWith("cf-") || cls.includes("cf-")) return true;
    const tag = el.tagName;
    if (tag === "NAV" || tag === "HEADER" || tag === "FOOTER" || tag === "FORM" || tag === "INPUT" || tag === "TEXTAREA" || tag === "SELECT") return true;
    if (id === "content" || id === "image-container" || id === "gallery-container" || cls.includes("pagination")) return true;
    return false;
  }

  function isBlockedHref(href) {
    if (!href) return false;
    try {
      const r = new URL(href, location.href);
      const th = normHost(r.hostname);
      if (!th || th === pageHost || hostMatches(th, ALLOWED)) return false;
      return hostMatches(th, BLOCKED_POPUP_HOSTS);
    } catch (_) {
      return false;
    }
  }

  document.addEventListener("click", function (ev) {
    try {
      const target = ev.target;
      if (!target || !target.closest) return;
      const anchor = target.closest("a[href]");
      if (!anchor || isProtectedElement(anchor)) return;
      if (isBlockedHref(anchor.getAttribute("href"))) {
        ev.preventDefault();
        ev.stopPropagation();
        ev.stopImmediatePropagation();
      }
    } catch (_) {}
  }, true);

  function neutralizeElement(el) {
    try {
      el.style.setProperty("pointer-events", "none", "important");
      el.style.setProperty("display", "none", "important");
      el.style.setProperty("visibility", "hidden", "important");
    } catch (_) {}
  }

  function isInvisibleFullOverlay(el, vw, vh) {
    if (isProtectedElement(el)) return false;
    const tag = el.tagName;
    if (tag === "HTML" || tag === "BODY" || tag === "SCRIPT" || tag === "STYLE") return false;
    if (tag === "IFRAME") {
      const src = el.getAttribute("src") || el.getAttribute("data-src") || "";
      if (isBlockedHref(src)) return true;
      return false;
    }
    if (tag === "A" && isBlockedHref(el.getAttribute("href"))) return true;
    const cs = window.getComputedStyle(el);
    if (!cs || cs.display === "none" || cs.visibility === "hidden" || cs.pointerEvents === "none") return false;
    const pos = cs.position;
    if (pos !== "fixed" && pos !== "absolute") return false;
    const z = parseInt(cs.zIndex, 10);
    if (isNaN(z) || z < 999) return false;
    const rect = el.getBoundingClientRect();
    if (rect.width < vw * 0.6 || rect.height < vh * 0.6) return false;

    // Never touch visible dialogs/modals with text, images, buttons, or inputs
    const opacity = parseFloat(cs.opacity);
    const bg = cs.backgroundColor || "";
    const isTransparent = opacity <= 0.05 || bg === "transparent" || /^rgba\(\s*\d+,\s*\d+,\s*\d+,\s*0(\.0+)?\s*\)$/.test(bg);
    const hasMeaningfulContent =
      (el.textContent && el.textContent.trim().length > 0) ||
      !!el.querySelector("img, picture, video, canvas, input, button, textarea, select, form");

    if (isTransparent && !hasMeaningfulContent) return true;
    if (tag === "A" && !hasMeaningfulContent) return true;
    if (z >= 2147483000 && !hasMeaningfulContent) return true;
    return false;
  }

  let scanScheduled = false;
  function scanOverlays() {
    scanScheduled = false;
    const body = document.body;
    if (!body) return;
    const vw = window.innerWidth || document.documentElement.clientWidth || 0;
    const vh = window.innerHeight || document.documentElement.clientHeight || 0;
    if (vw < 100 || vh < 100) return;

    const candidates = body.querySelectorAll("div, a, iframe, section, aside, ins");
    for (let i = 0; i < candidates.length; i++) {
      const el = candidates[i];
      if (isInvisibleFullOverlay(el, vw, vh)) {
        neutralizeElement(el);
      }
    }
  }

  function scheduleScan() {
    if (scanScheduled) return;
    scanScheduled = true;
    setTimeout(scanOverlays, 120);
  }

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", scanOverlays, { once: true });
  } else {
    scanOverlays();
  }
  window.addEventListener("load", scanOverlays, { once: true });

  try {
    const observer = new MutationObserver(scheduleScan);
    observer.observe(document.documentElement, { childList: true, subtree: true });
  } catch (_) {}
})();
