(function () {
  if (window.__prismMangaLoaded) return;
  window.__prismMangaLoaded = true;

  let config = { enabled: false, pretranslateNext: true };
  let reqSeq = 0;
  let retranslateGen = 0;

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
  let showingOriginal = false;
  let origToggleBtn = null;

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
      #prism-manga-orig-btn {
        position: fixed;
        right: 14px;
        bottom: 84px;
        z-index: 2147483645;
        pointer-events: auto !important;
        padding: 8px 14px;
        border-radius: 999px;
        border: 1px solid rgba(255,255,255,0.28);
        background: rgba(15, 16, 22, 0.80);
        color: #fff;
        font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
        font-size: 13px;
        font-weight: 600;
        letter-spacing: 0.1px;
        box-shadow: 0 6px 20px rgba(0,0,0,0.35);
        backdrop-filter: blur(12px);
        -webkit-backdrop-filter: blur(12px);
        cursor: pointer;
        user-select: none;
        -webkit-user-select: none;
        touch-action: manipulation;
        transition: transform 120ms ease, background 150ms ease;
      }
      #prism-manga-orig-btn.orig-active {
        background: rgba(79, 70, 229, 0.92);
        border-color: rgba(165, 180, 252, 0.65);
      }
      #prism-manga-orig-btn:active,
      #prism-manga-tune-btn:active {
        transform: scale(0.92);
      }
      #prism-manga-tune-btn {
        position: fixed;
        right: 14px;
        bottom: 132px;
        z-index: 2147483645;
        pointer-events: auto !important;
        width: 38px;
        height: 38px;
        border-radius: 999px;
        border: 1px solid rgba(255,255,255,0.28);
        background: rgba(15, 16, 22, 0.78);
        color: #fff;
        font-size: 17px;
        line-height: 1;
        display: flex;
        align-items: center;
        justify-content: center;
        box-shadow: 0 6px 20px rgba(0,0,0,0.32);
        backdrop-filter: blur(12px);
        -webkit-backdrop-filter: blur(12px);
        cursor: pointer;
        user-select: none;
        -webkit-user-select: none;
        touch-action: manipulation;
        transition: transform 120ms ease;
      }
      @keyframes prismMangaShimmer {
        0% { background-position: 100% 0; }
        100% { background-position: -100% 0; }
      }
    `;
    (document.head || document.documentElement).appendChild(style);
  }

  function updateOrigToggleButton() {
    let hasMounted = false;
    for (const entry of tracked.values()) {
      if (entry.overlay) {
        hasMounted = true;
        break;
      }
    }
    if (!config.enabled || !hasMounted) {
      if (origToggleBtn) {
        origToggleBtn.remove();
        origToggleBtn = null;
      }
      const oldTune = document.getElementById("prism-manga-tune-btn");
      if (oldTune) oldTune.remove();
      return;
    }
    ensureStyles();
    if (!origToggleBtn) {
      const btn = document.createElement("button");
      btn.id = "prism-manga-orig-btn";
      btn.type = "button";
      const stop = (e) => {
        e.stopPropagation();
        e.preventDefault();
      };
      const toggle = (e) => {
        e.stopPropagation();
        e.preventDefault();
        showingOriginal = !showingOriginal;
        for (const entry of tracked.values()) {
          if (entry.overlay) {
            entry.overlay.classList.toggle("peeking", showingOriginal);
          }
        }
        updateOrigToggleButton();
      };
      btn.addEventListener("touchstart", stop, { passive: false });
      btn.addEventListener("touchmove", stop, { passive: false });
      btn.addEventListener("touchend", toggle, { passive: false });
      btn.addEventListener("pointerdown", stop, { passive: false });
      btn.addEventListener("pointerup", stop, { passive: false });
      btn.addEventListener("click", (e) => {
        e.stopPropagation();
        e.preventDefault();
      }, false);
      btn.addEventListener("mousedown", stop, false);
      btn.addEventListener("mouseup", (e) => {
        if (e.button === 0) toggle(e);
      }, false);
      document.documentElement.appendChild(btn);
      origToggleBtn = btn;
    }
    const isVi = (navigator.language || "").toLowerCase().startsWith("vi") || true;
    origToggleBtn.textContent = showingOriginal ? (isVi ? "Bản dịch" : "Translated") : (isVi ? "Ảnh gốc" : "Original");
    origToggleBtn.classList.toggle("orig-active", showingOriginal);

    if (!document.getElementById("prism-manga-tune-btn")) {
      const tbtn = document.createElement("button");
      tbtn.id = "prism-manga-tune-btn";
      tbtn.type = "button";
      tbtn.textContent = "⚙";
      tbtn.setAttribute("aria-label", "Manga Translate Options");
      const stopT = (e) => { e.stopPropagation(); e.preventDefault(); };
      const openQuick = (e) => {
        e.stopPropagation();
        e.preventDefault();
        browser.runtime.sendMessage({ type: "open_manga_quick_sheet" }).catch(() => {});
      };
      tbtn.addEventListener("touchstart", stopT, { passive: false });
      tbtn.addEventListener("touchmove", stopT, { passive: false });
      tbtn.addEventListener("touchend", openQuick, { passive: false });
      tbtn.addEventListener("pointerdown", stopT, { passive: false });
      tbtn.addEventListener("pointerup", stopT, { passive: false });
      tbtn.addEventListener("click", stopT, false);
      tbtn.addEventListener("mouseup", (e) => { if (e.button === 0) openQuick(e); }, false);
      document.documentElement.appendChild(tbtn);
    }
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

  function resolveImgEffectiveSrc(img) {
    if (!img) return "";
    let raw = "";
    if (img.currentSrc && !img.currentSrc.startsWith("data:")) {
      raw = img.currentSrc;
    } else {
      if (img.parentElement && img.parentElement.tagName === "PICTURE") {
        const avif = img.parentElement.querySelector('source[type="image/avif"]');
        const webp = img.parentElement.querySelector('source[type="image/webp"]');
        const srcset = (avif && avif.getAttribute("srcset")) || (webp && webp.getAttribute("srcset")) || "";
        if (srcset) {
          raw = srcset.split(",")[0].trim().split(/\s+/)[0] || "";
        }
      }
      if (!raw) {
        raw = img.getAttribute("src") || img.getAttribute("data-src") || img.getAttribute("data-original") || img.getAttribute("data-lazy-src") || "";
      }
    }
    if (!raw || raw.startsWith("data:")) return "";
    try {
      return new URL(raw, location.href).href;
    } catch (e) {
      return raw;
    }
  }

  function isInsideHiddenPreloadContainer(el) {
    if (!el) return true;
    try {
      if (el.closest && el.closest("#preload, #postload, .hidden, [hidden]")) return true;
      const st = window.getComputedStyle(el);
      if (st && st.display === "none") return true;
      if (el.parentElement && el.parentElement.tagName === "PICTURE") {
        const pst = window.getComputedStyle(el.parentElement);
        if (pst && pst.display === "none") return true;
      }
    } catch (e) {}
    return false;
  }

  function getHitomiGalleryContext() {
    try {
      const w = window.wrappedJSObject || window;
      const gi = w && w.galleryinfo;
      const files = (w && w.our_galleryinfo && w.our_galleryinfo.length)
        ? w.our_galleryinfo
        : (gi && gi.files && gi.files.length ? gi.files : null);
      const fn = w && w.url_from_url_from_hash;
      const pathMatch = location.pathname.match(/\/reader\/(\d+)\.html/);
      const gid = (gi && gi.id) || (pathMatch && pathMatch[1]) || "";
      if (!files || !files.length || typeof fn !== "function" || !gid) return null;

      let curPanel = parseInt(w.curPanel, 10);
      if (isNaN(curPanel) || curPanel < 1) {
        const hm = location.hash.match(/^#(\d+)/);
        curPanel = hm ? Math.max(1, parseInt(hm[1], 10)) : 1;
      }
      const showOriginal = !!(w && w.show_original);
      const title = (gi && (gi.japanese_title || gi.title)) || document.title || location.hostname;

      const resolveUrl = (file, preferWebp) => {
        if (!file) return "";
        try {
          const ext = preferWebp
            ? ((file.haswebp === 0 && file.hasavif) ? "avif" : "webp")
            : ((file.hasavif && !showOriginal) ? "avif" : "webp");
          const raw = fn(gid, file, ext);
          if (!raw) return "";
          return new URL(String(raw), location.href).href;
        } catch (e) {
          return "";
        }
      };

      return { gid, files, curPanel, title, resolveUrl };
    } catch (e) {
      return null;
    }
  }

  function isEligibleImage(el) {
    if (!el || el.classList.contains("prism-manga-overlay")) return false;
    if (isInsideHiddenPreloadContainer(el)) return false;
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
    showingOriginal = false;
    updateOrigToggleButton();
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
    entry.overlay.classList.toggle("peeking", showingOriginal);
    syncOverlayRect(el, entry);
    requestAnimationFrame(() => {
      if (entry.overlay) entry.overlay.classList.add("visible");
    });
    updateOrigToggleButton();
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
    pending.set(requestId, { target: el, key, isPrefetch: false, gen: retranslateGen });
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
    pending.set(requestId, { target: null, key: absUrl, isPrefetch: true, gen: retranslateGen });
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

  function findAdjacentPageUrls() {
    const nextUrls = [];
    const prevUrls = [];
    const seen = new Set([location.href]);
    const pushTo = (arr, u) => {
      if (!u) return;
      try {
        const abs = new URL(u, location.href).href;
        if (!seen.has(abs) && abs.startsWith(location.origin)) {
          seen.add(abs);
          arr.push(abs);
        }
      } catch (e) {}
    };

    document.querySelectorAll('a[rel="next"], link[rel="next"]').forEach((el) => pushTo(nextUrls, el.getAttribute("href")));
    document.querySelectorAll('a[rel="prev"], link[rel="prev"]').forEach((el) => pushTo(prevUrls, el.getAttribute("href")));

    if (nextUrls.length === 0 || prevUrls.length === 0) {
      const candidates = document.querySelectorAll("a[href]");
      for (const a of candidates) {
        const txt = (a.textContent || "").trim();
        const aria = (a.getAttribute("aria-label") || "").trim();
        const idCls = `${a.id} ${a.className}`.toLowerCase();
        const href = a.getAttribute("href");
        if (nextUrls.length === 0 && (
          /^(next|tiếp|trang sau|次|次へ|>|»|→)$/i.test(txt) ||
          /next|次|trang sau/i.test(aria) ||
          (/\bnext\b/.test(idCls) && !/prev|previous/.test(idCls))
        )) {
          pushTo(nextUrls, href);
        } else if (prevUrls.length === 0 && (
          /^(prev|previous|trước|trang trước|前|前へ|<|«|←)$/i.test(txt) ||
          /prev|previous|前|trang trước/i.test(aria) ||
          (/\bprev\b|\bprevious\b/.test(idCls) && !/\bnext\b/.test(idCls))
        )) {
          pushTo(prevUrls, href);
        }
        if (nextUrls.length >= 1 && prevUrls.length >= 1) break;
      }
    }

    // Fallback: numeric hash (#42 -> #43 & #41) or /page/N or pageN.html
    const hm = location.hash.match(/^#(\d+)$/);
    if (hm) {
      const cur = parseInt(hm[1], 10);
      if (nextUrls.length === 0) pushTo(nextUrls, `${location.pathname}${location.search}#${cur + 1}`);
      if (prevUrls.length === 0 && cur > 1) pushTo(prevUrls, `${location.pathname}${location.search}#${cur - 1}`);
    } else {
      const pm = location.pathname.match(/(.*?(?:\/page\/|\/p\/|page[-_]?|p))(\d+)(\.(?:html?|php|aspx)|\/)?$/i);
      if (pm) {
        const cur = parseInt(pm[2], 10);
        const suf = pm[3] || "";
        if (nextUrls.length === 0) pushTo(nextUrls, `${pm[1]}${cur + 1}${suf}${location.search}`);
        if (prevUrls.length === 0 && cur > 1) pushTo(prevUrls, `${pm[1]}${cur - 1}${suf}${location.search}`);
      }
    }

    return { nextUrls: nextUrls.slice(0, 1), prevUrls: prevUrls.slice(0, 1) };
  }

  function extractMainImageFromDoc(doc, baseUrl) {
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
    if (!bestSrc) return "";
    try {
      return new URL(bestSrc, baseUrl).href;
    } catch (e) {
      return "";
    }
  }

  function discoverPrefetchTargets() {
    if (!config.enabled || !config.pretranslateNext) return;

    // 1. Priority 1: DOM #preload (next FIRST) / #postload (prev) containers (e.g. hitomi.la)
    document.querySelectorAll("#preload img").forEach((img) => {
      if (img.classList.contains("prism-manga-overlay")) return;
      const u = resolveImgEffectiveSrc(img);
      if (u) prefetchImageUrl(u);
    });
    document.querySelectorAll("#postload img").forEach((img) => {
      if (img.classList.contains("prism-manga-overlay")) return;
      const u = resolveImgEffectiveSrc(img);
      if (u) prefetchImageUrl(u);
    });

    // 2. Priority 2: hitomi.la JS gallery fallback (matches GeckoView's .avif currentSrc 100%)
    const hitomi = getHitomiGalleryContext();
    if (hitomi && hitomi.files.length > 0) {
      const curIdx = Math.max(0, Math.min(hitomi.files.length - 1, (hitomi.curPanel || 1) - 1));
      if (curIdx + 1 < hitomi.files.length) {
        const nextImgUrl = hitomi.resolveUrl(hitomi.files[curIdx + 1], false);
        if (nextImgUrl) prefetchImageUrl(nextImgUrl);
      }
      if (curIdx - 1 >= 0) {
        const prevImgUrl = hitomi.resolveUrl(hitomi.files[curIdx - 1], false);
        if (prevImgUrl) prefetchImageUrl(prevImgUrl);
      }
    }

    // 3. Pre-translate upcoming lazy images in vertical strip readers
    const imgs = Array.from(document.querySelectorAll("img")).filter((img) => !img.classList.contains("prism-manga-overlay"));
    let prefetchedDom = 0;
    for (const img of imgs) {
      const lazySrc = img.getAttribute("data-src") || img.getAttribute("data-original") || img.getAttribute("data-lazy-src");
      if (lazySrc && !img.complete && prefetchedDom < 3) {
        prefetchImageUrl(lazySrc);
        prefetchedDom++;
      }
    }

    // 4. Discover BOTH next and previous HTML pages and prefetch main manga images (next first!)
    const { nextUrls, prevUrls } = findAdjacentPageUrls();
    const adjacent = [...nextUrls, ...prevUrls];
    for (const pageUrl of adjacent) {
      if (prefetchedPages.has(pageUrl)) continue;
      prefetchedPages.add(pageUrl);
      // Skip same-document hash URLs (handled by Priority 1 & 2 above)
      const noHashSelf = location.href.split("#")[0];
      const noHashTarget = pageUrl.split("#")[0];
      if (noHashTarget === noHashSelf && pageUrl.includes("#")) continue;

      fetch(pageUrl, { credentials: "include" })
        .then((r) => (r.ok ? r.text() : ""))
        .then((html) => {
          if (!html) return;
          const doc = new DOMParser().parseFromString(html, "text/html");
          const bestAbs = extractMainImageFromDoc(doc, pageUrl);
          if (bestAbs) prefetchImageUrl(bestAbs);
        })
        .catch(() => {});
    }
  }

  function getNhentaiGalleryPagesArray(gallery) {
    if (!gallery || !gallery.media_id) return null;
    const raw = (gallery.images && gallery.images.pages) || gallery.pages;
    if (!raw || typeof raw.length !== "number" || raw.length <= 0) return null;
    return raw;
  }

  function extractNhentaiCdnHost(doc, fallback) {
    const scope = doc || document;
    for (const img of scope.querySelectorAll("img")) {
      const s = img.currentSrc || img.getAttribute("src") || img.getAttribute("data-src") || "";
      const cm = s.match(/https?:\/\/([it]\d+\.nhentai\.net)\//i);
      if (cm && cm[1]) {
        return cm[1].replace(/^t(\d+\.)/i, "i$1");
      }
    }
    return fallback || "i3.nhentai.net";
  }

  function extractNhentaiFromDoc(doc, gid, fallbackCdnHost) {
    if (!doc) return null;
    const pathRe = new RegExp(`^/g/${gid}/(\\d+)/?$`);
    const pageMap = new Map();
    for (const a of doc.querySelectorAll("a[href]")) {
      const rawHref = a.getAttribute("href") || "";
      let pathname = "";
      try {
        pathname = new URL(rawHref, "https://nhentai.net").pathname;
      } catch (e) {
        continue;
      }
      const m = pathname.match(pathRe);
      if (!m) continue;
      const pageNum = parseInt(m[1], 10);
      if (!pageNum || pageNum < 1) continue;
      const img = a.querySelector("img");
      if (!img) continue;
      const s = img.getAttribute("data-src") || img.getAttribute("src") || img.currentSrc || "";
      const gm = s.match(/galleries\/(\d+)\/(\d+)t?\.(jpg|jpeg|png|webp|gif)/i);
      if (!gm) continue;
      const mediaId = gm[1];
      const ext = gm[3].toLowerCase() === "jpeg" ? "jpg" : gm[3].toLowerCase();
      const hm = s.match(/https?:\/\/([it]\d+\.nhentai\.net)\//i);
      const host = hm && hm[1]
        ? hm[1].replace(/^t(\d+\.)/i, "i$1")
        : (fallbackCdnHost || "i3.nhentai.net");
      if (!pageMap.has(pageNum)) {
        pageMap.set(pageNum, `https://${host}/galleries/${mediaId}/${pageNum}.${ext}`);
      }
    }
    if (pageMap.size === 0) return null;
    const sorted = Array.from(pageMap.entries())
      .sort((a, b) => a[0] - b[0])
      .map((entry) => entry[1]);
    return sorted;
  }

  function decodeJsStringLiteral(rawLiteral) {
    if (!rawLiteral || rawLiteral.length < 2) return null;
    if (rawLiteral[0] === '"') {
      try {
        return JSON.parse(rawLiteral);
      } catch (e) {}
    }
    const inner = rawLiteral.slice(1, -1);
    return inner.replace(/\\(u[0-9a-fA-F]{4}|x[0-9a-fA-F]{2}|["'\\\/bfnrt])/g, (_, esc) => {
      if (esc[0] === "u") return String.fromCharCode(parseInt(esc.slice(1), 16));
      if (esc[0] === "x") return String.fromCharCode(parseInt(esc.slice(1), 16));
      if (esc === "n") return "\n";
      if (esc === "r") return "\r";
      if (esc === "t") return "\t";
      if (esc === "b") return "\b";
      if (esc === "f") return "\f";
      return esc;
    });
  }

  function getNhentaiGalleryTitle(gallery, gid) {
    if (gallery && gallery.title) {
      if (typeof gallery.title === "string") return gallery.title;
      return gallery.title.japanese || gallery.title.pretty || gallery.title.english || document.title || `nhentai ${gid}`;
    }
    return document.title || `nhentai ${gid}`;
  }

  async function getNhentaiGalleryContext() {
    try {
      if (!/(^|\.)nhentai\.net$/i.test(location.hostname)) return null;
      const pm = location.pathname.match(/\/g\/(\d+)(?:\/(\d+))?\/?/);
      if (!pm) return null;
      const gid = pm[1];
      const isReaderPage = !!pm[2];
      const currentPage = pm[2] ? Math.max(1, parseInt(pm[2], 10)) : 1;

      const cdnHost = extractNhentaiCdnHost(document, "i3.nhentai.net");
      let gallery = null;
      let pagesArr = null;

      // 1. window._gallery (handle GeckoView Xray/cross-compartment arrays via length check)
      try {
        const w = window.wrappedJSObject || window;
        if (w && w._gallery) {
          const p = getNhentaiGalleryPagesArray(w._gallery);
          if (p) {
            gallery = w._gallery;
            pagesArr = p;
          }
        }
      } catch (e) {}

      // 2. Inline <script> JSON.parse("...") or direct object literal window._gallery = {...};
      if (!gallery) {
        try {
          for (const sc of document.querySelectorAll("script")) {
            const txt = sc.textContent || "";
            if (!txt.includes("_gallery") && !txt.includes("media_id")) continue;
            const jm = txt.match(/window\._gallery\s*=\s*JSON\.parse\(\s*("(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*')\s*\)/);
            if (jm && jm[1]) {
              const decoded = decodeJsStringLiteral(jm[1]);
              if (decoded) {
                const parsed = JSON.parse(decoded);
                const p = getNhentaiGalleryPagesArray(parsed);
                if (p) {
                  gallery = parsed;
                  pagesArr = p;
                  break;
                }
              }
            }
            const om = txt.match(/window\._gallery\s*=\s*(\{[\s\S]*?\})\s*;/);
            if (om && om[1]) {
              try {
                const parsed = JSON.parse(om[1]);
                const p = getNhentaiGalleryPagesArray(parsed);
                if (p) {
                  gallery = parsed;
                  pagesArr = p;
                  break;
                }
              } catch (e) {}
            }
          }
        } catch (e) {}
      }

      // 3. Same-origin API endpoints (v1 and v2)
      if (!gallery) {
        const apiUrls = [
          `https://nhentai.net/api/gallery/${gid}`,
          `https://nhentai.net/api/v2/galleries/${gid}`,
        ];
        for (const apiUrl of apiUrls) {
          try {
            const resp = await fetch(apiUrl, { credentials: "include" });
            if (resp.ok) {
              const parsed = await resp.json();
              const p = getNhentaiGalleryPagesArray(parsed);
              if (p) {
                gallery = parsed;
                pagesArr = p;
                break;
              }
            }
          } catch (e) {}
        }
      }

      if (gallery && pagesArr && pagesArr.length > 0) {
        const extMap = { j: "jpg", p: "png", w: "webp", g: "gif", jpg: "jpg", jpeg: "jpg", png: "png", webp: "webp", gif: "gif" };
        const images = [];
        for (let i = 0; i < pagesArr.length; i++) {
          const p = pagesArr[i];
          const tKey = p && typeof p.t === "string" ? p.t.toLowerCase() : (p && typeof p.type === "string" ? p.type.toLowerCase() : "");
          let ext = extMap[tKey] || "";
          if (!ext && p && typeof p.path === "string") {
            const em = p.path.match(/\.([a-z0-9]+)$/i);
            if (em) ext = extMap[em[1].toLowerCase()] || em[1].toLowerCase();
          }
          if (!ext) ext = "jpg";
          images.push(`https://${cdnHost}/galleries/${gallery.media_id}/${i + 1}.${ext}`);
        }
        return {
          gid,
          title: getNhentaiGalleryTitle(gallery, gid),
          currentPage: Math.max(1, Math.min(images.length, currentPage)),
          images,
        };
      }

      // 4. DOM fallback on gallery page (/g/<gid>/) or same-origin fetch of gallery HTML from reader page
      if (!isReaderPage) {
        const docImages = extractNhentaiFromDoc(document, gid, cdnHost);
        if (docImages && docImages.length > 0) {
          return {
            gid,
            title: document.title || `nhentai ${gid}`,
            currentPage: Math.max(1, Math.min(docImages.length, currentPage)),
            images: docImages,
          };
        }
      } else {
        try {
          const resp = await fetch(`https://nhentai.net/g/${gid}/`, { credentials: "include" });
          if (resp.ok) {
            const html = await resp.text();
            const doc = new DOMParser().parseFromString(html, "text/html");
            const fetchedCdn = extractNhentaiCdnHost(doc, cdnHost);
            const docImages = extractNhentaiFromDoc(doc, gid, fetchedCdn);
            if (docImages && docImages.length > 0) {
              return {
                gid,
                title: (doc.title || document.title || `nhentai ${gid}`),
                currentPage: Math.max(1, Math.min(docImages.length, currentPage)),
                images: docImages,
              };
            }
          }
        } catch (e) {}

        // 5. Final reader DOM fallback: .num-pages / "X of Y" + #image-container img
        let totalPages = 0;
        const numPagesEl = document.querySelector(".num-pages");
        if (numPagesEl) {
          const np = parseInt((numPagesEl.textContent || "").trim(), 10);
          if (!isNaN(np) && np >= 1 && np <= 2000) totalPages = np;
        }
        if (totalPages === 0) {
          const bodyText = (document.body && document.body.innerText) ? document.body.innerText.slice(0, 4000) : "";
          const cm = bodyText.match(/\b(\d{1,3})\s*(?:\/|of)\s*(\d{1,4})\b/i);
          if (cm) {
            const c1 = parseInt(cm[1], 10);
            const c2 = parseInt(cm[2], 10);
            if (c1 >= 1 && c2 >= c1 && c2 <= 2000) totalPages = c2;
          }
        }
        if (totalPages > 0) {
          const readerImgs = [];
          const containerImg = document.querySelector("#image-container img");
          if (containerImg) readerImgs.push(containerImg);
          document.querySelectorAll("img").forEach((el) => {
            if (el !== containerImg) readerImgs.push(el);
          });
          let mediaId = "";
          let ext = "jpg";
          let imgHost = cdnHost;
          for (const el of readerImgs) {
            const s = el.currentSrc || el.getAttribute("src") || el.getAttribute("data-src") || "";
            const gm = s.match(/https?:\/\/([it]\d+\.nhentai\.net)\/galleries\/(\d+)\/\d+\.(jpg|jpeg|png|webp|gif)/i);
            if (gm) {
              imgHost = gm[1].replace(/^t(\d+\.)/i, "i$1");
              mediaId = gm[2];
              ext = gm[3].toLowerCase() === "jpeg" ? "jpg" : gm[3].toLowerCase();
              break;
            }
          }
          if (mediaId) {
            const images = [];
            for (let i = 1; i <= totalPages; i++) {
              images.push(`https://${imgHost}/galleries/${mediaId}/${i}.${ext}`);
            }
            return {
              gid,
              title: document.title || `nhentai ${gid}`,
              currentPage: Math.max(1, Math.min(images.length, currentPage)),
              images,
            };
          }
        }
      }

      return null;
    } catch (e) {
      return null;
    }
  }

  async function inspectChapterInfo(requestId) {
    let currentPage = 1;
    let totalPages = 0;

    // Infer from hash (#42)
    const hm = location.hash.match(/^#(\d+)/);
    if (hm) currentPage = Math.max(1, parseInt(hm[1], 10));
    else {
      const nm = location.pathname.match(/\/g\/\d+\/(\d+)\/?$/i);
      const pm = location.pathname.match(/(?:\/page\/|\/p\/|page[-_]?)(\d+)(?:\.(?:html?|php|aspx)|\/)?$/i);
      if (nm) currentPage = Math.max(1, parseInt(nm[1], 10));
      else if (pm) currentPage = Math.max(1, parseInt(pm[1], 10));
    }

    // Infer total pages from numeric <select> dropdown (e.g. hitomi.la #single-page-select / #mobile-single-page-select)
    for (const sel of document.querySelectorAll("select")) {
      const opts = sel.querySelectorAll("option");
      if (opts.length >= 2) {
        const firstNum = parseInt((opts[0].textContent || opts[0].value || "").trim(), 10);
        const lastNum = parseInt((opts[opts.length - 1].textContent || opts[opts.length - 1].value || "").trim(), 10);
        if (!isNaN(firstNum) && !isNaN(lastNum) && lastNum >= firstNum && lastNum === opts.length + firstNum - 1) {
          totalPages = Math.max(totalPages, lastNum);
          if (sel.selectedIndex >= 0) {
            const curOpt = parseInt((opts[sel.selectedIndex].textContent || "").trim(), 10);
            if (!isNaN(curOpt)) currentPage = curOpt;
          }
        }
      }
    }

    // Priority 1: hitomi.la full JS gallery (resolves ALL 40+ pages via url_from_url_from_hash)
    const hitomi = getHitomiGalleryContext();
    if (hitomi && hitomi.files && hitomi.files.length > 0) {
      const resolved = [];
      for (let i = 0; i < hitomi.files.length; i++) {
        const u = hitomi.resolveUrl(hitomi.files[i], true);
        if (u) resolved.push(u);
      }
      if (resolved.length > 0) {
        const { nextUrls, prevUrls } = findAdjacentPageUrls();
        browser.runtime.sendMessage({
          type: "chapter_info",
          requestId,
          title: hitomi.title || document.title || location.hostname,
          pageUrl: location.href,
          mode: "multi_img",
          currentPage: Math.max(1, Math.min(resolved.length, hitomi.curPanel || currentPage)),
          totalPages: resolved.length,
          images: resolved,
          nextUrl: nextUrls[0] || "",
          prevUrl: prevUrls[0] || "",
        }).catch(() => {});
        return;
      }
      totalPages = Math.max(totalPages, hitomi.files.length);
    }

    // Priority 2: nhentai.net full gallery metadata (window._gallery or /api/gallery/<id>)
    const nh = await getNhentaiGalleryContext();
    if (nh && nh.images && nh.images.length > 0) {
      const { nextUrls, prevUrls } = findAdjacentPageUrls();
      browser.runtime.sendMessage({
        type: "chapter_info",
        requestId,
        title: nh.title || document.title || location.hostname,
        pageUrl: location.href,
        mode: "multi_img",
        currentPage: nh.currentPage,
        totalPages: nh.images.length,
        images: nh.images,
        nextUrl: nextUrls[0] || "",
        prevUrl: prevUrls[0] || "",
      }).catch(() => {});
      return;
    }

    // Non-hitomi pages: collect visible / lazy manga images (skip hidden #preload/#postload)
    const domImages = [];
    const seenImgs = new Set();
    for (const img of document.querySelectorAll("img")) {
      if (img.classList.contains("prism-manga-overlay")) continue;
      const hasLazy = !!(img.getAttribute("data-src") || img.getAttribute("data-original") || img.getAttribute("data-lazy-src"));
      if (!hasLazy && isInsideHiddenPreloadContainer(img)) continue;
      const abs = resolveImgEffectiveSrc(img);
      if (!abs) continue;
      const nw = img.naturalWidth || parseInt(img.getAttribute("width") || "0", 10);
      const nh = img.naturalHeight || parseInt(img.getAttribute("height") || "0", 10);
      if (!hasLazy && img.complete && (nw < 260 || nh < 260)) continue;
      if (!seenImgs.has(abs)) {
        seenImgs.add(abs);
        domImages.push(abs);
      }
    }

    // Infer from text counter like "3 / 24" or "1 of 20"
    if (totalPages === 0) {
      const bodyText = (document.body && document.body.innerText) ? document.body.innerText.slice(0, 4000) : "";
      const cm = bodyText.match(/\b(\d{1,3})\s*(?:\/|of)\s*(\d{1,4})\b/i);
      if (cm) {
        const c1 = parseInt(cm[1], 10);
        const c2 = parseInt(cm[2], 10);
        if (c1 >= 1 && c2 >= c1 && c2 <= 1000) {
          currentPage = c1;
          totalPages = c2;
        }
      }
    }

    const { nextUrls, prevUrls } = findAdjacentPageUrls();
    const isMultiImg = domImages.length >= 2 && (totalPages === 0 || domImages.length >= totalPages);
    const mode = isMultiImg ? "multi_img" : "single_page";
    if (isMultiImg) {
      totalPages = Math.max(totalPages, domImages.length);
      if (!(currentPage > 1 && currentPage <= domImages.length)) {
        currentPage = 1;
      }
    }

    browser.runtime.sendMessage({
      type: "chapter_info",
      requestId,
      title: document.title || location.hostname,
      pageUrl: location.href,
      mode,
      currentPage,
      totalPages,
      images: domImages,
      nextUrl: nextUrls[0] || "",
      prevUrl: prevUrls[0] || "",
    }).catch(() => {});
  }

  function scanPage(force) {
    if (!config.enabled) return;
    // Drop entries whose element was removed, moved into hidden #preload/#postload, or changed src
    let removedAny = false;
    for (const [el, entry] of Array.from(tracked.entries())) {
      if (!el.isConnected || !isEligibleImage(el) || force || makeImageKey(el) !== entry.key) {
        removeEntry(el);
        removedAny = true;
      }
    }
    if (removedAny) updateOrigToggleButton();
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
      retranslateGen++;
      localCache.clear();
      completed.clear();
      prefetchedImages.clear();
      prefetchedPages.clear();
      pending.clear();
      showingOriginal = false;
      scanPage(true);
      return;
    }
    if (msg.type === "inspect_chapter") {
      inspectChapterInfo(msg.requestId || "");
      return;
    }
    if (msg.type === "translated_image") {
      const p = pending.get(msg.requestId);
      if (p) pending.delete(msg.requestId);
      if (!p || p.gen !== retranslateGen) return;
      const key = msg.imageKey || p.key;
      if (key && msg.dataUrl) {
        localCache.set(key, msg.dataUrl);
        completed.add(key);
      }
      if (p.target && tracked.has(p.target)) {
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
      if (!p || p.gen !== retranslateGen) return;
      const key = msg.imageKey || p.key;
      if (key) completed.add(key);
      if (p.target && tracked.has(p.target)) {
        removeShimmer(tracked.get(p.target));
      }
      return;
    }
    if (msg.type === "error") {
      const p = pending.get(msg.requestId);
      if (p) pending.delete(msg.requestId);
      if (!p || p.gen !== retranslateGen) return;
      if (p.target && tracked.has(p.target)) {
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
