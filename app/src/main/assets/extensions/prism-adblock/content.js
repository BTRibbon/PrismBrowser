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

  const CORE_CDN_ALLOWLIST = [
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
  ];

  const BLOCKED_POPUP_HOSTS = [
    "displayendpointstarring.com", "viiayrmr.com",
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

  const HEX_AD_DOMAIN_RE = /(^|\.)[0-9a-f]{8,}\.[0-9a-f]{8,}\./i;

  const AD_TEXT_RE = /amazing\s+sex\s+content|click\s+to\s+watch\s+for\s+free|vegas79|đăng\s*ký\s+vegas|thưởng\s+chào\s+mừng/i;
  const AD_HEADER_RE = /^\s*advertisement\s*$/i;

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
  const isHitomi = hostMatches(pageHost, ["hitomi.la"]);
  const isNhentai = hostMatches(pageHost, ["nhentai.net"]);
  const isStrictMangaHost = isHitomi || isNhentai;

  // Tag <html> immediately at document_start so site-scoped CSS rules apply before first paint
  if (isStrictMangaHost && document.documentElement) {
    try {
      document.documentElement.setAttribute("data-prism-site", isHitomi ? "hitomi" : "nhentai");
    } catch (_) {}
  }

  function isHexAdHost(host) {
    const h = normHost(host);
    if (!h || hostMatches(h, CORE_CDN_ALLOWLIST)) return false;
    return HEX_AD_DOMAIN_RE.test(h);
  }

  function isBlockedUrl(rawUrl, strictCrossOrigin) {
    if (rawUrl === undefined || rawUrl === null || rawUrl === "" || rawUrl === "about:blank") {
      return isStrictMangaHost;
    }
    try {
      const resolved = new URL(String(rawUrl), location.href);
      if (!/^https?:$/i.test(resolved.protocol)) return false;
      const targetHost = normHost(resolved.hostname);
      if (!targetHost) return false;
      if (targetHost === pageHost || hostMatches(targetHost, ALLOWED)) return false;
      if (hostMatches(targetHost, BLOCKED_POPUP_HOSTS) || isHexAdHost(targetHost)) return true;
      if (strictCrossOrigin && isStrictMangaHost && !hostMatches(targetHost, CORE_CDN_ALLOWLIST)) {
        return true;
      }
      return false;
    } catch (_) {
      return false;
    }
  }

  function isAllowedCoreOrCdnUrl(rawUrl) {
    if (!rawUrl || rawUrl === "about:blank") return false;
    try {
      const resolved = new URL(String(rawUrl), location.href);
      if (!/^https?:$/i.test(resolved.protocol)) return true;
      const th = normHost(resolved.hostname);
      return th === pageHost || hostMatches(th, CORE_CDN_ALLOWLIST);
    } catch (_) {
      return false;
    }
  }

  function makeStubWindow() {
    return {
      closed: false,
      focus: function () {},
      blur: function () {},
      close: function () {},
      postMessage: function () {},
      location: { href: "", replace: function () {}, assign: function () {} },
      document: { write: function () {}, writeln: function () {}, open: function () {}, close: function () {} }
    };
  }

  // Hook window.open & synthetic HTMLAnchorElement.prototype.click in the PAGE world
  function installPageWorldHook() {
    try {
      if (typeof exportFunction === "function" && window.wrappedJSObject) {
        const w = window.wrappedJSObject;
        if (w.__prismAdBlockHooked) return;
        w.__prismAdBlockHooked = true;

        const origOpen = w.open;
        const wrappedOpen = function (url, target, features) {
          if (isBlockedUrl(url, true)) {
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

        if (isStrictMangaHost && w.HTMLAnchorElement && w.HTMLAnchorElement.prototype && w.HTMLAnchorElement.prototype.click) {
          const origAnchorClick = w.HTMLAnchorElement.prototype.click;
          const wrappedAnchorClick = function () {
            try {
              const href = this.getAttribute ? (this.getAttribute("href") || this.href || "") : "";
              const target = (this.getAttribute ? (this.getAttribute("target") || "") : "").toLowerCase();
              if (href && isBlockedUrl(href, target === "_blank" || !this.isConnected)) {
                return;
              }
            } catch (_) {}
            return origAnchorClick.apply(this, arguments);
          };
          w.HTMLAnchorElement.prototype.click = exportFunction(wrappedAnchorClick, w);
        }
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
        "const allowed=" + JSON.stringify(CORE_CDN_ALLOWLIST) + ";" +
        "const blocked=" + JSON.stringify(BLOCKED_POPUP_HOSTS) + ";" +
        "const hexRe=/(^|\\.)[0-9a-f]{8,}\\.[0-9a-f]{8,}\\./i;" +
        "const nh=function(h){return (h||'').toLowerCase().replace(/\\.+$/,'').replace(/^www\\./,'');};" +
        "const hm=function(h,l){h=nh(h);for(let i=0;i<l.length;i++){if(h===l[i]||h.endsWith('.'+l[i]))return true;}return false;};" +
        "const ph=nh(location.hostname);" +
        "const isBad=function(u,sc){if(u===undefined||u===null||u===''||u==='about:blank')return strict;try{const r=new URL(String(u),location.href);if(!/^https?:$/i.test(r.protocol))return false;const th=nh(r.hostname);if(th===ph||hm(th,allowed))return false;if(hm(th,blocked)||hexRe.test(th))return true;return !!(strict&&sc);}catch(_){return false;}};" +
        "const orig=window.open;" +
        "window.open=function(u){if(isBad(u,true)){return {closed:false,focus:function(){},blur:function(){},close:function(){},postMessage:function(){},location:{href:'',replace:function(){},assign:function(){}},document:{write:function(){},writeln:function(){},open:function(){},close:function(){}}};}return orig.apply(this,arguments);};" +
        "if(strict&&HTMLAnchorElement&&HTMLAnchorElement.prototype&&HTMLAnchorElement.prototype.click){" +
        "const oc=HTMLAnchorElement.prototype.click;" +
        "HTMLAnchorElement.prototype.click=function(){try{const h=this.getAttribute('href')||this.href||'';const t=(this.getAttribute('target')||'').toLowerCase();if(h&&isBad(h,t==='_blank'||!this.isConnected))return;}catch(_){}return oc.apply(this,arguments);};" +
        "}" +
        "})();";
      const root = document.head || document.documentElement;
      if (root) {
        root.appendChild(script);
        script.remove();
      }
    } catch (_) {}
  }

  installPageWorldHook();

  if (!isStrictMangaHost) return;

  function isProtectedElement(el) {
    if (!el || el.nodeType !== 1) return true;
    const id = (el.id || "").toLowerCase();
    const cls = typeof el.className === "string" ? el.className.toLowerCase() : "";
    if (id.startsWith("prism-") || cls.includes("prism-")) return true;
    if (el.hasAttribute && (el.hasAttribute("data-prism-translate") || (el.closest && el.closest("[id^='prism-'],[data-prism-translate]")))) return true;
    if (id.startsWith("cf-") || cls.includes("cf-")) return true;
    const tag = el.tagName;
    if (tag === "NAV" || tag === "HEADER" || tag === "FOOTER" || tag === "FORM" || tag === "INPUT" || tag === "TEXTAREA" || tag === "SELECT" || tag === "OPTION") return true;
    if (id === "content" || id === "image-container" || id === "gallery-container" || id === "related-container" || id === "comicimages" || cls.includes("pagination") || cls.includes("list-title") || cls.includes("gallery-content") || cls.includes("page-container")) return true;
    return false;
  }

  function containsProtectedContent(el) {
    if (!el || el.nodeType !== 1) return true;
    if (isProtectedElement(el)) return true;
    try {
      if (el.querySelector("nav, header, h1, form, #gallery-brand, .list-title, .gallery-content, .page-container, .pagination, #image-container, #comicImages, [id^='prism-'], [data-prism-translate], .cf-turnstile")) {
        return true;
      }
      // Protect any container holding multiple real gallery/reader links
      const galleryLinks = el.querySelectorAll("a[href*='/galleries/'], a[href*='/reader/'], a[href*='/doujinshi/'], a[href*='/manga/'], a[href*='/cg/'], a[href*='/gamecg/'], a[href*='/anime/'], a[href*='/imageset/'], a[href*='/g/']");
      if (galleryLinks.length >= 2) return true;
    } catch (_) {}
    return false;
  }

  function isAdHref(href, strictBlank) {
    if (!href) return false;
    try {
      const r = new URL(href, location.href);
      if (!/^https?:$/i.test(r.protocol)) return false;
      const th = normHost(r.hostname);
      if (!th || th === pageHost || hostMatches(th, ALLOWED)) return false;
      if (hostMatches(th, BLOCKED_POPUP_HOSTS) || isHexAdHost(th)) return true;
      if (strictBlank && !hostMatches(th, CORE_CDN_ALLOWLIST)) return true;
      return false;
    } catch (_) {
      return false;
    }
  }

  function isAdContainerAncestor(el) {
    if (!el || !el.closest) return false;
    return !!el.closest(".top-ad, .bottom-ad, .side-ad, .sidebar-ad, .banner-ad, .native-ad, .ad-banner, .ad-container, .ad-wrapper, .ad-slot, .ad-box, .ad-unit, .ad-zone, [data-zoneid], ins");
  }

  function notifyTrustedLink(href) {
    try {
      const resolved = new URL(href, location.href).href;
      if (typeof browser !== "undefined" && browser.runtime && browser.runtime.sendMessage) {
        const p = browser.runtime.sendMessage({ type: "prism_user_link", url: resolved, ts: Date.now() });
        if (p && typeof p.catch === "function") p.catch(function () {});
      }
    } catch (_) {}
  }

  function blockPointerTrap(ev) {
    try {
      const target = ev.target;
      if (!target || target.nodeType !== 1) return;
      if (target.closest && target.closest("[id^='prism-'], [data-prism-translate], [id^='cf-'], .cf-turnstile")) return;

      const anchor = target.closest ? target.closest("a[href]") : null;
      if (anchor) {
        const href = anchor.getAttribute("href") || "";
        const tgt = (anchor.getAttribute("target") || "").toLowerCase();
        const isBlank = tgt === "_blank";
        if (isAdHref(href, isBlank || isAdContainerAncestor(anchor))) {
          ev.preventDefault();
          ev.stopPropagation();
          ev.stopImmediatePropagation();
          return;
        }
        // Genuine trusted click on a visible, non-ad link → allow & notify background
        if (ev.type === "click" && ev.isTrusted && href && !isAllowedCoreOrCdnUrl(href)) {
          notifyTrustedLink(href);
        }
        return;
      }

      // Clicking empty full-viewport invisible overlay trap
      const vw = window.innerWidth || document.documentElement.clientWidth || 0;
      const vh = window.innerHeight || document.documentElement.clientHeight || 0;
      if (vw >= 100 && vh >= 100 && isInvisibleFullOverlay(target, vw, vh)) {
        neutralizeElement(target);
        ev.preventDefault();
        ev.stopPropagation();
        ev.stopImmediatePropagation();
      }
    } catch (_) {}
  }

  document.addEventListener("click", blockPointerTrap, true);
  document.addEventListener("auxclick", blockPointerTrap, true);
  document.addEventListener("pointerdown", blockPointerTrap, true);
  document.addEventListener("mousedown", blockPointerTrap, true);

  function getVisibleText(el) {
    if (!el) return "";
    let out = "";
    const children = el.childNodes;
    for (let i = 0; i < children.length; i++) {
      const node = children[i];
      if (node.nodeType === 3) {
        out += node.nodeValue || "";
      } else if (node.nodeType === 1) {
        const tag = node.tagName;
        if (tag === "SCRIPT" || tag === "STYLE" || tag === "NOSCRIPT" || tag === "TEMPLATE") continue;
        try {
          const cs = window.getComputedStyle(node);
          if (cs && (cs.display === "none" || cs.visibility === "hidden")) continue;
        } catch (_) {}
        out += getVisibleText(node);
      }
    }
    return out.trim();
  }

  function hasVisibleRealMediaOrControl(el) {
    if (!el || el.nodeType !== 1) return true;
    try {
      if (el.querySelector("nav, header, h1, form, input, select, textarea, button, [id*='search' i], [class*='search' i], #gallery-brand, .list-title, .gallery-content, .page-container, .pagination, #image-container, #comicImages, [id^='prism-'], [data-prism-translate], .cf-turnstile")) {
        return true;
      }
      if (el.querySelector("a[href*='/galleries/'], a[href*='/reader/'], a[href*='/doujinshi/'], a[href*='/manga/'], a[href*='/cg/'], a[href*='/gamecg/'], a[href*='/anime/'], a[href*='/imageset/'], a[href*='/g/']")) {
        return true;
      }
      const imgs = el.querySelectorAll("img");
      for (let i = 0; i < imgs.length; i++) {
        const img = imgs[i];
        const cs = window.getComputedStyle(img);
        if (!cs || cs.display === "none" || cs.visibility === "hidden" || parseFloat(cs.opacity) <= 0.02) continue;
        const r = img.getBoundingClientRect();
        if (r.width <= 2 || r.height <= 2) continue;
        const a = img.closest ? img.closest("a[href]") : null;
        if (a && isAdHref(a.getAttribute("href"), (a.getAttribute("target") || "").toLowerCase() === "_blank")) continue;
        const src = img.getAttribute("src") || img.currentSrc || "";
        if (src && /^https?:/i.test(src) && !isAllowedCoreOrCdnUrl(src)) continue;
        return true;
      }
      const medias = el.querySelectorAll("video, canvas, picture");
      for (let i = 0; i < medias.length; i++) {
        const m = medias[i];
        const cs = window.getComputedStyle(m);
        if (!cs || cs.display === "none" || cs.visibility === "hidden" || parseFloat(cs.opacity) <= 0.02) continue;
        const r = m.getBoundingClientRect();
        if (r.width > 2 && r.height > 2) return true;
      }
    } catch (_) {}
    return false;
  }

  function isEmptyOrAdOnlyHitomiSlot(el, minHeight) {
    if (!el || el.nodeType !== 1) return false;
    if (el === document.body || el === document.documentElement) return false;
    const tag = el.tagName;
    if (tag === "SCRIPT" || tag === "STYLE" || tag === "LINK" || tag === "META" || tag === "NOSCRIPT") return false;
    if (containsProtectedContent(el)) return false;
    if (hasVisibleRealMediaOrControl(el)) return false;
    const rect = el.getBoundingClientRect();
    const h = Math.max(rect.height || 0, el.offsetHeight || 0);
    const visText = getVisibleText(el);
    if (AD_TEXT_RE.test(visText) || AD_HEADER_RE.test(visText)) return true;
    const hasAdOnlyChild = !!el.querySelector("iframe, ins, script, a[target='_blank']");
    if (visText.length === 0) {
      if (h >= minHeight) return true;
      if (hasAdOnlyChild && h >= 16) return true;
    }
    return false;
  }

  function neutralizeElement(el) {
    if (!el || el.nodeType !== 1 || containsProtectedContent(el)) return;
    try {
      el.style.setProperty("pointer-events", "none", "important");
      el.style.setProperty("display", "none", "important");
      el.style.setProperty("visibility", "hidden", "important");
      el.style.setProperty("height", "0", "important");
      el.style.setProperty("min-height", "0", "important");
      el.style.setProperty("margin", "0", "important");
      el.style.setProperty("padding", "0", "important");
      el.style.setProperty("border", "0", "important");
      el.style.setProperty("overflow", "hidden", "important");
    } catch (_) {}
  }

  function collapseEmptyAdWrappers(startEl) {
    let cur = startEl.parentElement;
    for (let depth = 0; depth < 3 && cur; depth++) {
      if (cur === document.body || cur === document.documentElement) break;
      if (containsProtectedContent(cur)) break;
      const cls = typeof cur.className === "string" ? cur.className.toLowerCase() : "";
      const id = (cur.id || "").toLowerCase();
      const text = getVisibleText(cur);
      const hasVisibleImg = hasVisibleRealMediaOrControl(cur);
      const isLikelyWrapper =
        cls.includes("top-content") ||
        cls.includes("mobile-top") ||
        cls.includes("ad-") ||
        cls.includes("adbox") ||
        cls.includes("banner") ||
        id.includes("ad-") ||
        id.includes("top-content") ||
        text.length === 0 ||
        AD_TEXT_RE.test(text);
      if (isLikelyWrapper && (!hasVisibleImg || AD_TEXT_RE.test(text) || cls.includes("ad"))) {
        neutralizeElement(cur);
        cur = cur.parentElement;
      } else {
        break;
      }
    }
  }

  function isInvisibleFullOverlay(el, vw, vh) {
    if (isProtectedElement(el)) return false;
    const tag = el.tagName;
    if (tag === "HTML" || tag === "BODY" || tag === "SCRIPT" || tag === "STYLE") return false;
    if (tag === "IFRAME") {
      const src = el.getAttribute("src") || el.getAttribute("data-src") || "";
      if (!src || src === "about:blank" || !isAllowedCoreOrCdnUrl(src)) return true;
      return false;
    }
    if (tag === "A" && isAdHref(el.getAttribute("href"), (el.getAttribute("target") || "").toLowerCase() === "_blank")) return true;
    const cs = window.getComputedStyle(el);
    if (!cs || cs.display === "none" || cs.visibility === "hidden") return false;
    const pos = cs.position;
    if (pos !== "fixed" && pos !== "absolute") return false;
    const z = parseInt(cs.zIndex, 10);
    if (isNaN(z) || z < 100) return false;
    const rect = el.getBoundingClientRect();
    if (rect.width < vw * 0.45 && rect.height < vh * 0.45) return false;
    if (containsProtectedContent(el)) return false;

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

  function isFloatingAdWidget(el) {
    if (containsProtectedContent(el)) return false;
    const cs = window.getComputedStyle(el);
    if (!cs || cs.display === "none" || cs.visibility === "hidden") return false;
    if (cs.position !== "fixed") return false;
    const text = (el.textContent || "").trim();
    if (AD_TEXT_RE.test(text)) return true;
    if (/\badvertisement\b/i.test(text)) return true;
    const iframe = el.querySelector("iframe");
    if (iframe) {
      const src = iframe.getAttribute("src") || iframe.getAttribute("data-src") || "";
      if (!src || src === "about:blank" || !isAllowedCoreOrCdnUrl(src)) return true;
    }
    return false;
  }

  function removeThirdPartyScripts() {
    try {
      const scripts = document.querySelectorAll("script[src]");
      for (let i = 0; i < scripts.length; i++) {
        const s = scripts[i];
        const src = s.getAttribute("src") || "";
        if (src && !isAllowedCoreOrCdnUrl(src)) {
          s.remove();
        }
      }
    } catch (_) {}
  }

  function hideAdBannersAndGaps(body, vw, vh) {
    // 1. Third-party or blank iframes (never touch Cloudflare/hCaptcha/reCAPTCHA)
    const iframes = body.querySelectorAll("iframe");
    for (let i = 0; i < iframes.length; i++) {
      const f = iframes[i];
      if (isProtectedElement(f)) continue;
      const src = f.getAttribute("src") || f.getAttribute("data-src") || "";
      if (!src || src === "about:blank" || !isAllowedCoreOrCdnUrl(src)) {
        neutralizeElement(f);
        collapseEmptyAdWrappers(f);
      }
    }

    // 2. Invisible full-page overlays & floating Vegas79/Advertisement boxes
    const candidates = body.querySelectorAll("div, a, section, aside, ins");
    for (let i = 0; i < candidates.length; i++) {
      const el = candidates[i];
      if (el.style && el.style.display === "none") continue;
      if (isInvisibleFullOverlay(el, vw, vh) || isFloatingAdWidget(el)) {
        neutralizeElement(el);
        collapseEmptyAdWrappers(el);
        continue;
      }
      // 3. Text-matched inline/fallback banners like "Amazing sex content / Click to watch for free" & Vegas79
      if (el.children.length <= 6 && !containsProtectedContent(el)) {
        const text = (el.textContent || "").trim();
        if (text.length > 0 && text.length <= 320) {
          if (AD_TEXT_RE.test(text) || AD_HEADER_RE.test(text)) {
            neutralizeElement(el);
            collapseEmptyAdWrappers(el);
            continue;
          }
        }
      }
    }

    // 4. Hitomi.la specific: collapse empty/ad-only reserved containers & blank gaps above Recently Added
    if (isHitomi) {
      const explicitTopSlots = body.querySelectorAll(
        "#top-content, .top-content, .container > .top-content, .mobile-top-content, .top-content > div, #top-content > div, .bottom-content > .bottom-ad, .top-ad, .bottom-ad, .hitomi-ad"
      );
      for (let i = 0; i < explicitTopSlots.length; i++) {
        const slot = explicitTopSlots[i];
        if (isEmptyOrAdOnlyHitomiSlot(slot, 20)) {
          neutralizeElement(slot);
        }
      }
      const genericContainers = body.querySelectorAll(".content > div, .container > div");
      for (let i = 0; i < genericContainers.length; i++) {
        const slot = genericContainers[i];
        if (isEmptyOrAdOnlyHitomiSlot(slot, 80)) {
          neutralizeElement(slot);
        }
      }
      // Walk siblings & ancestors directly above .list-title / #top-content / .content > div / .mobile-top-content
      const anchors = body.querySelectorAll(".list-title, #top-content, .content > div, .mobile-top-content");
      for (let i = 0; i < anchors.length; i++) {
        let cur = anchors[i];
        for (let depth = 0; depth < 4 && cur && cur !== body && cur !== document.documentElement; depth++) {
          let prev = cur.previousElementSibling;
          let guard = 0;
          while (prev && guard < 6) {
            guard++;
            const nextPrev = prev.previousElementSibling;
            const minH = depth === 0 ? 40 : 80;
            if (isEmptyOrAdOnlyHitomiSlot(prev, minH)) {
              neutralizeElement(prev);
            }
            prev = nextPrev;
          }
          cur = cur.parentElement;
        }
      }
    }
  }

  let scanScheduled = false;
  function scanOverlays() {
    scanScheduled = false;
    removeThirdPartyScripts();
    const body = document.body;
    if (!body) return;
    const vw = window.innerWidth || document.documentElement.clientWidth || 0;
    const vh = window.innerHeight || document.documentElement.clientHeight || 0;
    if (vw < 100 || vh < 100) return;
    hideAdBannersAndGaps(body, vw, vh);
  }

  function scheduleScan() {
    if (scanScheduled) return;
    scanScheduled = true;
    setTimeout(scanOverlays, 80);
  }

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", scanOverlays, { once: true });
  } else {
    scanOverlays();
  }
  window.addEventListener("load", scanOverlays, { once: true });
  setTimeout(scanOverlays, 0);
  setTimeout(scanOverlays, 250);
  setTimeout(scanOverlays, 750);

  try {
    const observer = new MutationObserver(scheduleScan);
    observer.observe(document.documentElement, { childList: true, subtree: true });
  } catch (_) {}
})();
