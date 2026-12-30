(function () {
  if (window.__prismImageMenuLoaded) return;
  window.__prismImageMenuLoaded = true;

  let holdTimer = null;
  let preLiftTimer = null;
  let safetyRestoreTimer = null;
  let activeEl = null;
  let origTransform = "";
  let origTransition = "";
  let origOpacity = "";
  let origDisplay = "";
  let origHadInlineOpacity = false;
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

  function resolveLinkHref(anchor) {
    if (!anchor) return "";
    const raw = (anchor.getAttribute("href") || "").trim();
    if (!raw || raw.startsWith("#")) return "";
    const low = raw.toLowerCase();
    if (low.startsWith("javascript:") || low.startsWith("vbscript:") || low.startsWith("data:")) return "";
    if (low.startsWith("mailto:") || low.startsWith("tel:")) return raw;
    try {
      const abs = new URL(raw, location.href).href;
      const absLow = abs.toLowerCase();
      if (absLow.startsWith("http://") || absLow.startsWith("https://")) return abs;
      return "";
    } catch (e) {
      return "";
    }
  }

  function findContextTarget(x, y) {
    const stack = document.elementsFromPoint ? document.elementsFromPoint(x, y) : [];
    let foundImg = null;
    let foundAnchor = null;
    for (const el of stack) {
      if (!el || !el.tagName) continue;
      if (el.id === "prism-manga-orig-btn" || el.id === "prism-manga-tune-btn") return null;
      if (el.classList && el.classList.contains("prism-manga-overlay")) continue;
      const tag = el.tagName.toUpperCase();
      if (!foundImg && tag === "IMG") {
        const r = el.getBoundingClientRect();
        if (r.width >= 64 && r.height >= 64) {
          foundImg = el;
        }
      }
      if (!foundAnchor && tag === "A") {
        const href = resolveLinkHref(el);
        if (href) {
          foundAnchor = el;
        }
      }
    }

    if (foundImg) {
      // Check if image is wrapped in a link (prefer parent anchor for linked_image)
      const parentAnchor = foundAnchor || (foundImg.closest ? foundImg.closest("a[href]") : null);
      const href = parentAnchor ? resolveLinkHref(parentAnchor) : "";
      if (href && (href.startsWith("http://") || href.startsWith("https://"))) {
        return { kind: "linked_image", el: foundImg, img: foundImg, anchor: parentAnchor, linkUrl: href };
      }
      return { kind: "image", el: foundImg, img: foundImg, anchor: null, linkUrl: "" };
    }

    if (foundAnchor) {
      const href = resolveLinkHref(foundAnchor);
      if (href) {
        const low = href.toLowerCase();
        const kind = low.startsWith("mailto:") ? "email" : low.startsWith("tel:") ? "phone" : "link";
        return { kind, el: foundAnchor, img: null, anchor: foundAnchor, linkUrl: href };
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

  function clearSafetyTimer() {
    if (safetyRestoreTimer) { clearTimeout(safetyRestoreTimer); safetyRestoreTimer = null; }
  }

  function captureElementStyles(el) {
    origTransform = el.style.transform || "";
    origTransition = el.style.transition || "";
    origHadInlineOpacity = el.style.opacity !== "";
    origOpacity = el.style.opacity || "";
    origDisplay = el.style.display || "";
  }

  function restoreElement() {
    clearSafetyTimer();
    if (!activeEl) return;
    const el = activeEl;
    const oldT = origTransition;
    const oldOp = origHadInlineOpacity ? origOpacity : "";
    const oldTr = origTransform || "";
    el.style.transition = oldT || "transform 220ms cubic-bezier(0.2, 0.8, 0.2, 1), opacity 160ms ease";
    el.style.transform = oldTr;
    el.style.opacity = oldOp;
    setTimeout(() => {
      try { el.style.transition = oldT; } catch (e) {}
    }, 240);
    activeEl = null;
  }

  function triggerSafariMenu(target) {
    if (!target || !target.el) {
      restoreElement();
      return;
    }
    const el = target.el;
    const imgUrl = target.img ? resolveImgUrl(target.img) : "";
    const linkUrl = target.linkUrl || "";
    if (!imgUrl && !linkUrl) {
      restoreElement();
      return;
    }

    const r = el.getBoundingClientRect();
    const vv = window.visualViewport;
    const vw = (vv && vv.width) || window.innerWidth || 1;
    const vh = (vv && vv.height) || window.innerHeight || 1;
    menuOpen = true;
    suppressUntilMs = Date.now() + 750;

    let dataUrl = "";
    if (target.img) {
      dataUrl = tryExtractPreviewDataUrl(target.img);
      if (dataUrl && target.kind === "image") {
        // Momentarily hide underlying image for true UITargetedPreview lift!
        target.img.style.opacity = "0";
      }
    }

    // Safety fallback: if native never responds (e.g. tab navigated away/extension restarted), restore opacity
    clearSafetyTimer();
    safetyRestoreTimer = setTimeout(() => {
      if (menuOpen) {
        menuOpen = false;
        restoreElement();
      }
    }, 60000);

    const linkText = target.anchor
      ? (target.anchor.innerText || target.anchor.textContent || target.anchor.getAttribute("title") || target.anchor.getAttribute("aria-label") || "").trim().replace(/\s+/g, " ").slice(0, 140)
      : "";

    const payload = {
      type: "web_context_press",
      kind: target.kind,
      linkUrl,
      linkText,
      imageUrl: imgUrl,
      referer: location.href,
      dataUrl,
      alt: (target.img && target.img.alt) || "",
      left: r.left / vw,
      top: r.top / vh,
      width: Math.max(0.06, r.width / vw),
      height: Math.max(0.04, r.height / vh),
      naturalWidth: (target.img && target.img.naturalWidth) || 0,
      naturalHeight: (target.img && target.img.naturalHeight) || 0,
    };

    browser.runtime.sendMessage(payload).catch(() => {
      menuOpen = false;
      restoreElement();
    });
  }

  let activeTarget = null;

  document.addEventListener("touchstart", (e) => {
    clearTimers();
    if (menuOpen) return;
    if (!e.touches || e.touches.length !== 1) return;
    const t = e.touches[0];
    const target = findContextTarget(t.clientX, t.clientY);
    if (!target) return;

    startX = t.clientX;
    startY = t.clientY;
    activeTarget = target;
    activeEl = target.el;
    captureElementStyles(target.el);

    preLiftTimer = setTimeout(() => {
      preLiftTimer = null;
      if (!activeEl || !activeTarget) return;
      const computed = window.getComputedStyle(activeEl);
      if (computed.display === "inline") {
        // Inline links ignore transform on some engines unless we skip forcing layout shift
        return;
      }
      activeEl.style.transition = "transform 150ms cubic-bezier(0.2, 0.8, 0.2, 1)";
      activeEl.style.transform = `${origTransform ? origTransform + " " : ""}scale(0.974)`;
    }, 125);

    holdTimer = setTimeout(() => {
      holdTimer = null;
      if (!activeTarget) return;
      const captured = activeTarget;
      activeTarget = null;
      triggerSafariMenu(captured);
    }, 290);
  }, { passive: true, capture: true });

  document.addEventListener("touchmove", (e) => {
    if (!activeEl || menuOpen) return;
    if (!e.touches || e.touches.length !== 1) {
      clearTimers();
      activeTarget = null;
      restoreElement();
      return;
    }
    const t = e.touches[0];
    if (Math.hypot(t.clientX - startX, t.clientY - startY) > 10) {
      clearTimers();
      activeTarget = null;
      restoreElement();
    }
  }, { passive: true, capture: true });

  const cancelTouch = () => {
    clearTimers();
    activeTarget = null;
    if (!menuOpen) restoreElement();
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
    const target = findContextTarget(e.clientX, e.clientY);
    if (target) {
      // Beat site oncontextmenu handlers & GeckoView's legacy XML context menu!
      e.preventDefault();
      e.stopImmediatePropagation();
      clearTimers();
      activeTarget = null;
      activeEl = target.el;
      captureElementStyles(target.el);
      triggerSafariMenu(target);
    }
  }, { passive: false, capture: true });

  document.addEventListener("click", (e) => {
    if (Date.now() < suppressUntilMs) {
      e.preventDefault();
      e.stopImmediatePropagation();
    }
  }, { passive: false, capture: true });

  document.addEventListener("visibilitychange", () => {
    if (document.visibilityState === "hidden" && menuOpen) {
      // Never leave an element permanently invisible if the tab is backgrounded
      clearSafetyTimer();
      restoreElement();
    }
  });

  browser.runtime.onMessage.addListener((msg) => {
    if (msg && (msg.type === "dismiss_image_menu" || msg.type === "dismiss_context_menu")) {
      menuOpen = false;
      suppressUntilMs = Date.now() + 200;
      restoreElement();
    }
  });
})();
