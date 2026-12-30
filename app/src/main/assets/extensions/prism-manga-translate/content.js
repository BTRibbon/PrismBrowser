(function () {
  if (window.__prismMangaLoaded) return;
  window.__prismMangaLoaded = true;

  let config = { enabled: false, pretranslateNext: true };
  let reqSeq = 0;

  // Map target element -> { key, overlay, shimmer, resizeObs, src, holdBound }
  const tracked = new Map();
  // Map requestId -> { target, key, isPrefetch }
  const pending = new Map();
  // Set of imageKeys already completed (translated or no_text)
  const completed = new Set();
  // Map imageKey -> translated dataUrl (tab-local instant cache for #N back/forward)
  const localCache = new Map();
  // Set of prefetched page URLs / imageKeys
  const prefetchedPages = new Set();
  const prefetchedImages = new Set();

  let mutationTimer = null;
  let syncRaf = 0;
  let holdingTarget = null;
  let holdTimer = null;
  let holdStartX = 0;
  let holdStartY = 0;

  function ensureStyles() {
    if (document.getElementById("prism-manga-style")) return;
    const style = document.createElement("style");
    style.id = "prism-manga-style";
    style.textContent = `
      .prism-manga-overlay {
        position: fixed;
        pointer-events: none !important;
        z-index: 2147483640;
        opacity: 0;
        transition: opacity 150ms ease;
        object-fit: fill;
        user-select: none;
        -webkit-user-select: none;
        margin: 0;
        padding: 0;
        border: 0;
        box-shadow: none;
        background: transparent;
      }
      .prism-manga-overlay.visible {
        opacity: 1;
      }
      .prism-manga-overlay.peeking {
        opacity: 0 !important;
      }
      .prism-manga-shimmer {
        position: fixed;
        height: 3px;
        pointer-events: none !important;
        z-index: 2147483641;
        border-radius: 999px;
        overflow: hidden;
        background: linear-gradient(90deg, rgba(99,102,241,0.18), rgba(129,140,248,0.95), rgba(56,189,248,0.9), rgba(99,102,241,0.18));
        background-size: 200% 100%;
        animation: prismMangaShimmer 1.05s linear infinite;
      }
      @keyframes prismMangaShimmer {
        0% { background-position: 100% 0; }
        100% { background-position: -100% 0; }
      }
    `;
    (document.head || document.documentElement).appendChild(style);
  }

  function makeImageKey(el) {
    if (el.tagName === "CANVAS") {
      return `canvas:${location.href}:${el.width}x${el.height}`;
    }
    const src = el.currentSrc || el.getAttribute("src") || "";
    try {
      return new URL(src, location.href).href;
    } catch (e) {
      return src;
    }
  }

  function isEligibleImage(el) {
    if (!el || el.classList.contains("prism-manga-overlay")) return false;
    const rect = el.getBoundingClientRect();
    if (rect.width < 180 || rect.height < 180) return false;
    if (el.tagName === "IMG") {
      if (!el.complete) return false;
      if (el.naturalWidth < 260 || el.naturalHeight < 260) return false;
      return true;
    }
    if (el.tagName === "CANVAS") {
      return el.width >= 260 && el.height >= 260;
    }
    return false;
  }

  function syncOverlayRect(el, entry) {
    if (!el.isConnected) {
      removeEntry(el);
      return;
    }
    const rect = el.getBoundingClientRect();
    const visible = rect.width > 10 && rect.height > 10 &&
      rect.bottom > -200 && rect.top < window.innerHeight + 200 &&
      rect.right > -200 && rect.left < window.innerWidth + 200;

    if (entry.overlay) {
      if (!visible) {
        entry.overlay.style.display = "none";
      } else {
        entry.overlay.style.display = "block";
        entry.overlay.style.left = `${rect.left}px`;
        entry.overlay.style.top = `${rect.top}px`;
        entry.overlay.style.width = `${rect.width}px`;
        entry.overlay.style.height = `${rect.height}px`;
      }
    }
    if (entry.shimmer) {
      if (!visible) {
        entry.shimmer.style.display = "none";
      } else {
        entry.shimmer.style.display = "block";
        entry.shimmer.style.left = `${Math.max(0, rect.left + 8)}px`;
        entry.shimmer.style.top = `${Math.max(0, rect.top + 6)}px`;
        entry.shimmer.style.width = `${Math.max(40, rect.width - 16)}px`;
      }
    }
  }

  function scheduleSyncAll() {
    if (syncRaf) return;
    syncRaf = requestAnimationFrame(() => {
      syncRaf = 0;
      for (const [el, entry] of tracked.entries()) {
        syncOverlayRect(el, entry);
      }
    });
  }

  function removeShimmer(entry) {
    if (entry && entry.shimmer) {
      entry.shimmer.remove();
      entry.shimmer = null;
    }
  }

  function removeEntry(el) {
    const entry = tracked.get(el);
    if (!entry) return;
    if (entry.overlay) entry.overlay.remove();
    if (entry.shimmer) entry.shimmer.remove();
    if (entry.resizeObs) entry.resizeObs.disconnect();
    tracked.delete(el);
  }

  function clearAllOverlays() {
    for (const el of Array.from(tracked.keys())) {
      removeEntry(el);
    }
    pending.clear();
    completed.clear();
    holdingTarget = null;
    if (holdTimer) {
      clearTimeout(holdTimer);
      holdTimer = null;
    }
  }

  function mountOverlay(el, entry, dataUrl) {
    ensureStyles();
    removeShimmer(entry);
    if (!entry.overlay) {
      const ov = document.createElement("img");
      ov.className = "prism-manga-overlay";
      ov.setAttribute("aria-hidden", "true");
      ov.alt = "";
      document.documentElement.appendChild(ov);
      entry.overlay = ov;
    }
    entry.overlay.src = dataUrl;
    syncOverlayRect(el, entry);
    requestAnimationFrame(() => {
      if (entry.overlay) entry.overlay.classList.add("visible");
    });
  }

  function bindHoldToPeek(el) {
    if (el.__prismHoldBound) return;
    el.__prismHoldBound = true;

    const cancelHold = () => {
      if (holdTimer) {
        clearTimeout(holdTimer);
        holdTimer = null;
      }
      if (holdingTarget) {
        const entry = tracked.get(holdingTarget);
        if (entry && entry.overlay) entry.overlay.classList.remove("peeking");
        holdingTarget = null;
      }
    };

    const startHold = (x, y) => {
      if (!config.enabled) return;
      const entry = tracked.get(el);
      if (!entry || !entry.overlay) return;
      holdStartX = x;
      holdStartY = y;
      if (holdTimer) clearTimeout(holdTimer);
      holdTimer = setTimeout(() => {
        holdingTarget = el;
        const cur = tracked.get(el);
        if (cur && cur.overlay) cur.overlay.classList.add("peeking");
      }, 260);
    };

    const moveHold = (x, y) => {
      if (Math.hypot(x - holdStartX, y - holdStartY) > 12) {
        cancelHold();
      }
    };

    el.addEventListener("touchstart", (e) => {
      if (e.touches && e.touches.length === 1) {
        startHold(e.touches[0].clientX, e.touches[0].clientY);
      } else {
        cancelHold();
      }
    }, { passive: true });
    el.addEventListener("touchmove", (e) => {
      if (e.touches && e.touches.length === 1) {
        moveHold(e.touches[0].clientX, e.touches[0].clientY);
      } else {
        cancelHold();
      }
    }, { passive: true });
    el.addEventListener("touchend", cancelHold, { passive: true });
    el.addEventListener("touchcancel", cancelHold, { passive: true });

    el.addEventListener("pointerdown", (e) => {
      if (e.pointerType === "mouse" && e.button === 0) {
        startHold(e.clientX, e.clientY);
      }
    }, { passive: true });
    el.addEventListener("pointerup", cancelHold, { passive: true });
    el.addEventListener("pointercancel", cancelHold, { passive: true });
  }

  function extractDataUrl(el) {
    try {
      if (el.tagName === "CANVAS") {
        return el.toDataURL("image/jpeg", 0.90);
      }
      const w = el.naturalWidth;
      const h = el.naturalHeight;
      if (!w || !h) return "";
      const maxDim = 2048;
      const scale = Math.min(1, maxDim / Math.max(w, h));
      const c = document.createElement("canvas");
      c.width = Math.max(1, Math.round(w * scale));
      c.height = Math.max(1, Math.round(h * scale));
      const ctx = c.getContext("2d");
      if (!ctx) return "";
      ctx.drawImage(el, 0, 0, c.width, c.height);
      return c.toDataURL("image/jpeg", 0.90);
    } catch (e) {
      // CORS-tainted image -> let native GeckoView client fetch it with Referer header
      return "";
    }
  }

  function requestTranslateElement(el, force) {
    if (!config.enabled) return;
    if (!isEligibleImage(el)) return;

    const key = makeImageKey(el);
    if (!key) return;

    const existing = tracked.get(el);
    if (existing && existing.key !== key) {
      removeEntry(el);
    }

    if (!force && localCache.has(key)) {
      let entry = tracked.get(el);
      if (!entry) {
        entry = { key, overlay: null, shimmer: null, resizeObs: null };
        if (typeof ResizeObserver !== "undefined") {
          entry.resizeObs = new ResizeObserver(() => scheduleSyncAll());
          entry.resizeObs.observe(el);
        }
        tracked.set(el, entry);
        bindHoldToPeek(el);
      }
      mountOverlay(el, entry, localCache.get(key));
      return;
    }

    if (!force && completed.has(key)) return;
    if (tracked.has(el) && !force) return;

    ensureStyles();
    let entry = tracked.get(el);
    if (!entry) {
      entry = { key, overlay: null, shimmer: null, resizeObs: null };
      if (typeof ResizeObserver !== "undefined") {
        entry.resizeObs = new ResizeObserver(() => scheduleSyncAll());
        entry.resizeObs.observe(el);
      }
      tracked.set(el, entry);
      bindHoldToPeek(el);
    }

    const shimmer = document.createElement("div");
    shimmer.className = "prism-manga-shimmer";
    document.documentElement.appendChild(shimmer);
    removeShimmer(entry);
    entry.shimmer = shimmer;
    syncOverlayRect(el, entry);

    const dataUrl = extractDataUrl(el);
    const imageUrl = dataUrl ? "" : (el.tagName === "IMG" ? key : "");
    if (!dataUrl && !imageUrl) {
      removeShimmer(entry);
      return;
    }

    const requestId = `m_${++reqSeq}_${Date.now()}`;
    pending.set(requestId, { target: el, key, isPrefetch: false });
    browser.runtime.sendMessage({
      type: "translate_image",
      requestId,
      imageKey: key,
      dataUrl,
      imageUrl,
      referer: location.href,
      priority: "high",
      force: !!force,
    }).catch(() => {
      removeShimmer(entry);
      pending.delete(requestId);
    });
  }

  function prefetchImageUrl(url) {
    if (!url || !config.enabled || !config.pretranslateNext) return;
    let absUrl = url;
    try {
      absUrl = new URL(url, location.href).href;
    } catch (e) {
      return;
    }
    if (!/^https?:/i.test(absUrl)) return;
    if (prefetchedImages.has(absUrl) || localCache.has(absUrl) || completed.has(absUrl)) return;
    prefetchedImages.add(absUrl);

    const requestId = `p_${++reqSeq}_${Date.now()}`;
    pending.set(requestId, { target: null, key: absUrl, isPrefetch: true });
    browser.runtime.sendMessage({
      type: "translate_image",
      requestId,
      imageKey: absUrl,
      dataUrl: "",
      imageUrl: absUrl,
      referer: location.href,
      priority: "prefetch",
      force: false,
    }).catch(() => {
      pending.delete(requestId);
    });
  }

  function findNextPageUrls() {
    const urls = [];
    const seen = new Set([location.href]);
    const pushUrl = (u) => {
      if (!u) return;
      try {
        const abs = new URL(u, location.href).href;
        if (!seen.has(abs) && abs.startsWith(location.origin)) {
          seen.add(abs);
          urls.push(abs);
        }
      } catch (e) {}
    };

    document.querySelectorAll('a[rel="next"], link[rel="next"]').forEach((el) => pushUrl(el.getAttribute("href")));
    if (urls.length === 0) {
      const candidates = document.querySelectorAll("a[href]");
      for (const a of candidates) {
        const txt = (a.textContent || "").trim();
        const aria = (a.getAttribute("aria-label") || "").trim();
        const idCls = `${a.id} ${a.className}`.toLowerCase();
        if (
          /^(next|tiếp|trang sau|次|次へ|>|»|→)$/i.test(txt) ||
          /next|次|trang sau/i.test(aria) ||
          (/\bnext\b/.test(idCls) && !/prev|previous/.test(idCls))
        ) {
          pushUrl(a.getAttribute("href"));
          if (urls.length >= 2) break;
        }
      }
    }
    return urls.slice(0, 2);
  }

  function discoverPrefetchTargets() {
    if (!config.enabled || !config.pretranslateNext) return;

    // 1. Pre-translate next <img> / data-src images in vertical strip readers
    const imgs = Array.from(document.querySelectorAll("img"));
    let prefetchedDom = 0;
    for (const img of imgs) {
      if (img.classList.contains("prism-manga-overlay")) continue;
      const lazySrc = img.getAttribute("data-src") || img.getAttribute("data-original") || img.getAttribute("data-lazy-src");
      if (lazySrc && !img.complete && prefetchedDom < 2) {
        prefetchImageUrl(lazySrc);
        prefetchedDom++;
      }
    }

    // 2. Discover next HTML page (<a rel="next"> / Next buttons) and fetch main manga image lightly
    const nextPages = findNextPageUrls();
    for (const pageUrl of nextPages) {
      if (prefetchedPages.has(pageUrl)) continue;
      prefetchedPages.add(pageUrl);
      fetch(pageUrl, { credentials: "include" })
        .then((r) => (r.ok ? r.text() : ""))
        .then((html) => {
          if (!html) return;
          const doc = new DOMParser().parseFromString(html, "text/html");
          const candidates = Array.from(doc.querySelectorAll("img"));
          let bestSrc = "";
          let bestScore = -1;
          for (const img of candidates) {
            const rawSrc = img.getAttribute("src") || img.getAttribute("data-src") || img.getAttribute("data-original") || "";
            if (!rawSrc || rawSrc.startsWith("data:")) continue;
            const w = parseInt(img.getAttribute("width") || "0", 10);
            const h = parseInt(img.getAttribute("height") || "0", 10);
            const cls = `${img.id} ${img.className}`.toLowerCase();
            let score = (w * h) > 0 ? w * h : 100000;
            if (/manga|page|comic|reader|chapter/.test(cls)) score += 500000;
            if (/logo|avatar|icon|thumb|banner/.test(`${rawSrc} ${cls}`.toLowerCase())) score -= 400000;
            if (score > bestScore) {
              bestScore = score;
              bestSrc = rawSrc;
            }
          }
          if (bestSrc) {
            try {
              prefetchImageUrl(new URL(bestSrc, pageUrl).href);
            } catch (e) {}
          }
        })
        .catch(() => {});
    }
  }

  function scanPage(force) {
    if (!config.enabled) return;
    // Drop entries whose element was removed or changed src
    for (const [el, entry] of Array.from(tracked.entries())) {
      if (!el.isConnected || (force && el) || makeImageKey(el) !== entry.key) {
        removeEntry(el);
      }
    }
    const elements = document.querySelectorAll("img, canvas");
    let found = 0;
    for (const el of elements) {
      if (isEligibleImage(el)) {
        requestTranslateElement(el, force);
        found++;
      }
    }
    if (found > 0) {
      setTimeout(discoverPrefetchTargets, 350);
    }
  }

  function scheduleScan() {
    if (!config.enabled) return;
    if (mutationTimer) clearTimeout(mutationTimer);
    mutationTimer = setTimeout(() => {
      mutationTimer = null;
      scanPage(false);
    }, 180);
  }

  browser.runtime.onMessage.addListener((msg) => {
    if (!msg || typeof msg !== "object") return;
    if (msg.type === "config" && msg.config) {
      const wasEnabled = config.enabled;
      config = {
        enabled: !!msg.config.enabled,
        pretranslateNext: msg.config.pretranslateNext !== false,
      };
      if (!config.enabled) {
        clearAllOverlays();
      } else if (!wasEnabled) {
        scanPage(false);
      }
      return;
    }
    if (msg.type === "retranslate_active") {
      localCache.clear();
      completed.clear();
      scanPage(true);
      return;
    }
    if (msg.type === "translated_image") {
      const p = pending.get(msg.requestId);
      if (p) pending.delete(msg.requestId);
      const key = msg.imageKey || (p && p.key);
      if (key && msg.dataUrl) {
        localCache.set(key, msg.dataUrl);
        completed.add(key);
      }
      if (p && p.target && tracked.has(p.target)) {
        const entry = tracked.get(p.target);
        if (entry && entry.key === key && msg.dataUrl) {
          mountOverlay(p.target, entry, msg.dataUrl);
        }
      } else if (key && msg.dataUrl) {
        // Also apply to any currently visible matching element
        for (const [el, entry] of tracked.entries()) {
          if (entry.key === key) mountOverlay(el, entry, msg.dataUrl);
        }
      }
      return;
    }
    if (msg.type === "no_text") {
      const p = pending.get(msg.requestId);
      if (p) pending.delete(msg.requestId);
      const key = msg.imageKey || (p && p.key);
      if (key) completed.add(key);
      if (p && p.target && tracked.has(p.target)) {
        removeShimmer(tracked.get(p.target));
      }
      return;
    }
    if (msg.type === "error") {
      const p = pending.get(msg.requestId);
      if (p) pending.delete(msg.requestId);
      if (p && p.target && tracked.has(p.target)) {
        removeShimmer(tracked.get(p.target));
      }
    }
  });

  // Keep overlays 1:1 synced with scroll, resize, and pinch-zoom
  window.addEventListener("scroll", scheduleSyncAll, { passive: true, capture: true });
  window.addEventListener("resize", scheduleSyncAll, { passive: true });
  if (window.visualViewport) {
    window.visualViewport.addEventListener("resize", scheduleSyncAll, { passive: true });
    window.visualViewport.addEventListener("scroll", scheduleSyncAll, { passive: true });
  }

  // React immediately to single-page hash manga readers (e.g. hitomi.la#42 -> #43) and image swaps
  window.addEventListener("hashchange", () => {
    if (!config.enabled) return;
    setTimeout(() => scanPage(false), 120);
  });
  document.addEventListener("load", (e) => {
    if (!config.enabled) return;
    if (e.target && e.target.tagName === "IMG") {
      scheduleScan();
    }
  }, true);

  const observer = new MutationObserver((mutations) => {
    if (!config.enabled) return;
    for (const m of mutations) {
      if (m.type === "attributes" && m.target && m.target.tagName === "IMG" && !m.target.classList.contains("prism-manga-overlay")) {
        scheduleScan();
        return;
      }
      if (m.type === "childList" && (m.addedNodes.length > 0 || m.removedNodes.length > 0)) {
        scheduleScan();
        return;
      }
    }
  });
  observer.observe(document.documentElement, {
    childList: true,
    subtree: true,
    attributes: true,
    attributeFilter: ["src", "srcset", "data-src"],
  });

  browser.runtime.sendMessage({ type: "get_config" }).then((resp) => {
    if (resp && resp.config) {
      config = {
        enabled: !!resp.config.enabled,
        pretranslateNext: resp.config.pretranslateNext !== false,
      };
      if (config.enabled) scanPage(false);
    }
  }).catch(() => {});
})();
