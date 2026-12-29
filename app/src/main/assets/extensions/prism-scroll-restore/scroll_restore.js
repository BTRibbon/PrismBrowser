(function () {
  "use strict";
  try {
    if (typeof browser !== "undefined" && browser.extension && browser.extension.inIncognitoContext) return;
    if (!/^https?:$/i.test(location.protocol)) return;
  } catch (_) {
    return;
  }

  const MAX_KEYS = 1500;
  const PREFIX = "ps:";
  const CHECKPOINTS_MS = [80, 220, 500, 1000, 1800, 2800];
  const SCROLL_KEYS = new Set(["ArrowUp", "ArrowDown", "PageUp", "PageDown", "Home", "End", " "]);

  let currentKey = buildKey();
  let saveTimer = null;
  let restoring = false;
  let userCancelled = false;
  let restoreStartTs = 0;
  let restoreTargetY = 0;
  let restoreTargetX = 0;
  let restoreTimers = [];
  let mutationObserver = null;
  let lastSavedY = -1;
  let lastSavedX = -1;

  function buildKey() {
    return PREFIX + location.origin + location.pathname + location.search;
  }

  function getScrollPos() {
    const se = document.scrollingElement || document.documentElement;
    const y = Math.round(window.scrollY || window.pageYOffset || (se ? se.scrollTop : 0) || 0);
    const x = Math.round(window.scrollX || window.pageXOffset || (se ? se.scrollLeft : 0) || 0);
    return { x, y };
  }

  function canScrollToY(targetY) {
    const se = document.scrollingElement || document.documentElement;
    if (!se) return false;
    return se.scrollHeight - window.innerHeight >= targetY - 30;
  }

  function clearRestore() {
    restoring = false;
    restoreTargetY = 0;
    restoreTargetX = 0;
    for (let i = 0; i < restoreTimers.length; i++) {
      clearTimeout(restoreTimers[i]);
    }
    restoreTimers = [];
    if (mutationObserver) {
      try { mutationObserver.disconnect(); } catch (_) {}
      mutationObserver = null;
    }
  }

  function cancelByUser() {
    if (!restoring) return;
    userCancelled = true;
    clearRestore();
  }

  function tryApplyRestore() {
    if (!restoring || userCancelled || restoreTargetY <= 16) return;
    if (!document.documentElement) return;
    try {
      window.scrollTo({ left: restoreTargetX, top: restoreTargetY, behavior: "instant" });
    } catch (_) {
      window.scrollTo(restoreTargetX, restoreTargetY);
    }
    const pos = getScrollPos();
    if (canScrollToY(restoreTargetY) && Math.abs(pos.y - restoreTargetY) <= 24) {
      lastSavedY = pos.y;
      lastSavedX = pos.x;
      clearRestore();
    }
  }

  function startRestore(key) {
    clearRestore();
    userCancelled = false;
    restoreStartTs = Date.now();
    try {
      browser.storage.local.get(key).then((res) => {
        if (key !== currentKey || userCancelled) return;
        const rec = res && res[key];
        if (!rec || typeof rec.y !== "number" || rec.y <= 16) return;

        restoreTargetY = Math.round(rec.y);
        restoreTargetX = Math.round(rec.x || 0);
        restoring = true;
        try {
          if ("scrollRestoration" in history) history.scrollRestoration = "manual";
        } catch (_) {}

        tryApplyRestore();
        for (let i = 0; i < CHECKPOINTS_MS.length; i++) {
          const t = setTimeout(tryApplyRestore, CHECKPOINTS_MS[i]);
          restoreTimers.push(t);
        }
        if (typeof MutationObserver !== "undefined") {
          let throttle = null;
          mutationObserver = new MutationObserver(() => {
            if (!restoring || userCancelled || throttle) return;
            throttle = setTimeout(() => {
              throttle = null;
              tryApplyRestore();
            }, 120);
          });
          mutationObserver.observe(document.documentElement, { childList: true, subtree: true });
        }
        const stopT = setTimeout(clearRestore, 3500);
        restoreTimers.push(stopT);
      }).catch(() => {});
    } catch (_) {}
  }

  function writePos(key, x, y, force) {
    // Guard: never let an initial cold-load y=0 clobber a saved non-zero position while restoring.
    if (!force && y <= 8 && (restoring || Date.now() - restoreStartTs < 1200) && restoreTargetY > 16) {
      return;
    }
    if (!force && y === lastSavedY && x === lastSavedX) return;
    lastSavedY = y;
    lastSavedX = x;
    try {
      const payload = {};
      payload[key] = { x, y, ts: Date.now() };
      browser.storage.local.set(payload).catch(() => {});
      if (Math.random() < 0.03) pruneIfNeeded();
    } catch (_) {}
  }

  function pruneIfNeeded() {
    try {
      browser.storage.local.get(null).then((all) => {
        const entries = Object.keys(all).filter((k) => k.startsWith(PREFIX));
        if (entries.length <= MAX_KEYS) return;
        entries.sort((a, b) => ((all[a] && all[a].ts) || 0) - ((all[b] && all[b].ts) || 0));
        const removeCount = entries.length - Math.floor(MAX_KEYS * 0.85);
        browser.storage.local.remove(entries.slice(0, removeCount)).catch(() => {});
      }).catch(() => {});
    } catch (_) {}
  }

  function scheduleSave(delayMs) {
    if (saveTimer) clearTimeout(saveTimer);
    saveTimer = setTimeout(() => {
      saveTimer = null;
      const pos = getScrollPos();
      writePos(currentKey, pos.x, pos.y, false);
    }, delayMs);
  }

  function flushNow() {
    if (saveTimer) {
      clearTimeout(saveTimer);
      saveTimer = null;
    }
    if (restoring && !userCancelled && Date.now() - restoreStartTs < 1200 && restoreTargetY > 16) {
      const pos = getScrollPos();
      if (pos.y <= 8) return;
    }
    const pos = getScrollPos();
    writePos(currentKey, pos.x, pos.y, true);
  }

  function handleUrlChange() {
    const nextKey = buildKey();
    if (nextKey === currentKey) return;
    flushNow();
    currentKey = nextKey;
    lastSavedY = -1;
    lastSavedX = -1;
    startRestore(currentKey);
  }

  // Cancel restore immediately on any user scroll/tap input
  window.addEventListener("touchstart", cancelByUser, { passive: true, capture: true });
  window.addEventListener("pointerdown", cancelByUser, { passive: true, capture: true });
  window.addEventListener("wheel", cancelByUser, { passive: true, capture: true });
  window.addEventListener("keydown", (e) => {
    if (SCROLL_KEYS.has(e.key)) cancelByUser();
  }, { passive: true, capture: true });

  // Save listeners (zero-lag, passive)
  window.addEventListener("scroll", () => scheduleSave(220), { passive: true });
  window.addEventListener("touchend", () => scheduleSave(120), { passive: true });
  document.addEventListener("visibilitychange", () => {
    if (document.visibilityState === "hidden") flushNow();
  }, { passive: true });
  window.addEventListener("pagehide", flushNow, { passive: true });

  // Restore triggers across cold load & bfcache
  document.addEventListener("DOMContentLoaded", tryApplyRestore, { passive: true });
  window.addEventListener("load", tryApplyRestore, { passive: true });
  window.addEventListener("pageshow", () => {
    handleUrlChange();
    if (restoring) tryApplyRestore();
    else startRestore(currentKey);
  }, { passive: true });

  // SPA navigation support
  const origPush = history.pushState;
  history.pushState = function () {
    const ret = origPush.apply(this, arguments);
    setTimeout(handleUrlChange, 0);
    return ret;
  };
  const origReplace = history.replaceState;
  history.replaceState = function () {
    const ret = origReplace.apply(this, arguments);
    setTimeout(handleUrlChange, 0);
    return ret;
  };
  window.addEventListener("popstate", () => setTimeout(handleUrlChange, 0), { passive: true });

  // Kick off restore immediately on script injection
  startRestore(currentKey);
})();
