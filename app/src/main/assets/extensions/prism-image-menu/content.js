(function () {
  if (window.__prismImageMenuLoaded) return;
  window.__prismImageMenuLoaded = true;

  let holdTimer = null;
  let preLiftTimer = null;
  let activeImg = null;
  let origTransform = "";
  let origTransition = "";
  let origOpacity = "";
  let startX = 0;
  let startY = 0;
  let menuOpen = false;
  let suppressUntilMs = 0;

  function resolveImgUrl(img) {
    if (!img) return "";
    let raw = "";
    if (img.currentSrc && !img.currentSrc.startsWith("data:")) {
      raw = img.currentSrc;
    } else {
      if (img.parentElement && img.parentElement.tagName === "PICTURE") {
        const avif = img.parentElement.querySelector('source[type="image/avif"]');
        const webp = img.parentElement.querySelector('source[type="image/webp"]');
        const srcset = (avif && avif.getAttribute("srcset")) || (webp && webp.getAttribute("srcset")) || "";
        if (srcset) raw = srcset.split(",")[0].trim().split(/\s+/)[0] || "";
      }
      if (!raw) {
        raw = img.getAttribute("src") || img.getAttribute("data-src") || img.getAttribute("data-original") || "";
      }
    }
    if (!raw) return "";
    try {
      return new URL(raw, location.href).href;
    } catch (e) {
      return raw;
    }
  }

  function findUnderlyingImage(x, y) {
    const stack = document.elementsFromPoint ? document.elementsFromPoint(x, y) : [];
    for (const el of stack) {
      if (!el || !el.tagName) continue;
      if (el.id === "prism-manga-orig-btn" || el.id === "prism-manga-tune-btn") return null;
      if (el.classList && el.classList.contains("prism-manga-overlay")) continue;
      if (el.tagName === "IMG") {
        const r = el.getBoundingClientRect();
        if (r.width >= 64 && r.height >= 64) return el;
      }
    }
    return null;
  }

  function tryExtractPreviewDataUrl(img) {
    try {
      const w = img.naturalWidth || 0;
      const h = img.naturalHeight || 0;
      if (w < 16 || h < 16) return "";
      const maxDim = 960;
      const scale = Math.min(1, maxDim / Math.max(w, h));
      const c = document.createElement("canvas");
      c.width = Math.max(1, Math.round(w * scale));
      c.height = Math.max(1, Math.round(h * scale));
      const ctx = c.getContext("2d");
      if (!ctx) return "";
      ctx.drawImage(img, 0, 0, c.width, c.height);
      return c.toDataURL("image/jpeg", 0.92);
    } catch (e) {
      return "";
    }
  }

  function clearTimers() {
    if (holdTimer) { clearTimeout(holdTimer); holdTimer = null; }
    if (preLiftTimer) { clearTimeout(preLiftTimer); preLiftTimer = null; }
  }

  function restoreImgTransform() {
    if (!activeImg) return;
    const el = activeImg;
    el.style.transition = origTransition || "transform 220ms cubic-bezier(0.2, 0.8, 0.2, 1), opacity 160ms ease";
    el.style.transform = origTransform || "";
    el.style.opacity = origOpacity || "";
    const oldT = origTransition;
    setTimeout(() => {
      try { el.style.transition = oldT; } catch (e) {}
    }, 240);
    activeImg = null;
  }

  function triggerSafariMenu(img) {
    const url = resolveImgUrl(img);
    if (!url) {
      restoreImgTransform();
      return;
    }
    const r = img.getBoundingClientRect();
    const vv = window.visualViewport;
    const vw = (vv && vv.width) || window.innerWidth || 1;
    const vh = (vv && vv.height) || window.innerHeight || 1;
    menuOpen = true;
    suppressUntilMs = Date.now() + 700;

    // Extract preview before lifting; momentarily hide underlying img for true UITargetedPreview lift!
    const dataUrl = tryExtractPreviewDataUrl(img);
    if (dataUrl) {
      img.style.opacity = "0";
    }
    browser.runtime.sendMessage({
      type: "image_long_press",
      imageUrl: url,
      referer: location.href,
      dataUrl,
      alt: img.alt || "",
      left: r.left / vw,
      top: r.top / vh,
      width: r.width / vw,
      height: r.height / vh,
      naturalWidth: img.naturalWidth || 0,
      naturalHeight: img.naturalHeight || 0,
    }).catch(() => {
      menuOpen = false;
      restoreImgTransform();
    });
  }

  document.addEventListener("touchstart", (e) => {
    clearTimers();
    if (menuOpen) return;
    if (!e.touches || e.touches.length !== 1) return;
    const t = e.touches[0];
    const img = findUnderlyingImage(t.clientX, t.clientY);
    if (!img) return;
    // Ignore touch starts on buttons/links that aren't primarily image viewers unless image is big
    const r = img.getBoundingClientRect();
    startX = t.clientX;
    startY = t.clientY;
    activeImg = img;
    origTransform = img.style.transform || "";
    origTransition = img.style.transition || "";
    origOpacity = img.style.opacity || "";

    preLiftTimer = setTimeout(() => {
      preLiftTimer = null;
      if (!activeImg) return;
      activeImg.style.transition = "transform 150ms cubic-bezier(0.2, 0.8, 0.2, 1)";
      activeImg.style.transform = `${origTransform ? origTransform + " " : ""}scale(0.972)`;
    }, 125);

    holdTimer = setTimeout(() => {
      holdTimer = null;
      if (!activeImg) return;
      // Avoid intercepting tiny UI icons
      if (r.width >= 64 && r.height >= 64) {
        triggerSafariMenu(activeImg);
      }
    }, 285);
  }, { passive: true, capture: true });

  document.addEventListener("touchmove", (e) => {
    if (!activeImg || menuOpen) return;
    if (!e.touches || e.touches.length !== 1) {
      clearTimers();
      restoreImgTransform();
      return;
    }
    const t = e.touches[0];
    if (Math.hypot(t.clientX - startX, t.clientY - startY) > 10) {
      clearTimers();
      restoreImgTransform();
    }
  }, { passive: true, capture: true });

  const cancelTouch = () => {
    clearTimers();
    if (!menuOpen) restoreImgTransform();
  };
  document.addEventListener("touchend", (e) => {
    if (Date.now() < suppressUntilMs) {
      e.preventDefault();
      e.stopImmediatePropagation();
    }
    cancelTouch();
  }, { passive: false, capture: true });
  document.addEventListener("touchcancel", cancelTouch, { passive: true, capture: true });

  document.addEventListener("contextmenu", (e) => {
    if (menuOpen || Date.now() < suppressUntilMs) {
      e.preventDefault();
      e.stopImmediatePropagation();
      return;
    }
    const img = findUnderlyingImage(e.clientX, e.clientY);
    if (img) {
      // Beat hitomi.la's img.oncontextmenu adapose handler cleanly!
      e.preventDefault();
      e.stopImmediatePropagation();
      clearTimers();
      activeImg = img;
      origTransform = img.style.transform || "";
      origTransition = img.style.transition || "";
      origOpacity = img.style.opacity || "";
      triggerSafariMenu(img);
    }
  }, { passive: false, capture: true });

  document.addEventListener("click", (e) => {
    if (Date.now() < suppressUntilMs) {
      e.preventDefault();
      e.stopImmediatePropagation();
    }
  }, { passive: false, capture: true });

  browser.runtime.onMessage.addListener((msg) => {
    if (msg && msg.type === "dismiss_image_menu") {
      menuOpen = false;
      suppressUntilMs = Date.now() + 180;
      restoreImgTransform();
    }
  });
})();
