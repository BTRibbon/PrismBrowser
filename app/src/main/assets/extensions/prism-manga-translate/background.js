(function () {
  const NATIVE_APP = "prism_manga";
  let port = null;
  let reconnectTimer = null;
  let config = { enabled: false, pretranslateNext: true };

  function ensurePort() {
    if (port) return port;
    try {
      port = browser.runtime.connectNative(NATIVE_APP);
      port.onMessage.addListener(handleNativeMessage);
      port.onDisconnect.addListener(() => {
        port = null;
        if (!reconnectTimer) {
          reconnectTimer = setTimeout(() => {
            reconnectTimer = null;
            ensurePort();
          }, 1200);
        }
      });
      port.postMessage({ type: "hello" });
    } catch (e) {
      port = null;
      if (!reconnectTimer) {
        reconnectTimer = setTimeout(() => {
          reconnectTimer = null;
          ensurePort();
        }, 2000);
      }
    }
    return port;
  }

  function broadcastToTabs(payload) {
    browser.tabs.query({}).then((tabs) => {
      for (const tab of tabs) {
        if (tab.id != null) {
          browser.tabs.sendMessage(tab.id, payload).catch(() => {});
        }
      }
    }).catch(() => {});
  }

  function handleNativeMessage(msg) {
    if (!msg || typeof msg !== "object") return;
    if (msg.type === "config") {
      config = {
        enabled: !!msg.enabled,
        pretranslateNext: msg.pretranslateNext !== false,
      };
      broadcastToTabs({ type: "config", config });
      return;
    }
    if (msg.type === "retranslate_active") {
      browser.tabs.query({ active: true }).then((tabs) => {
        for (const tab of tabs) {
          if (tab.id != null) {
            browser.tabs.sendMessage(tab.id, { type: "retranslate_active" }).catch(() => {});
          }
        }
      }).catch(() => {});
      return;
    }
    if (msg.type === "inspect_chapter") {
      browser.tabs.query({ active: true }).then((tabs) => {
        const target = tabs[0];
        if (target && target.id != null) {
          browser.tabs.sendMessage(target.id, {
            type: "inspect_chapter",
            requestId: msg.requestId || "",
          }).catch(() => {});
        }
      }).catch(() => {});
      return;
    }
    if (
      msg.type === "translated_image" ||
      msg.type === "no_text" ||
      msg.type === "error"
    ) {
      const tabId = msg.tabId;
      if (typeof tabId === "number" && tabId >= 0) {
        browser.tabs.sendMessage(tabId, msg).catch(() => {});
      } else {
        broadcastToTabs(msg);
      }
    }
  }

  browser.runtime.onMessage.addListener((msg, sender, sendResponse) => {
    if (!msg || typeof msg !== "object") return false;
    if (msg.type === "get_config") {
      ensurePort();
      sendResponse({ config });
      return false;
    }
    if (msg.type === "chapter_info" || msg.type === "open_manga_quick_sheet") {
      const p = ensurePort();
      if (p) {
        try {
          p.postMessage(msg);
          sendResponse({ ok: true });
        } catch (e) {
          port = null;
          sendResponse({ ok: false, error: String(e) });
        }
      } else {
        sendResponse({ ok: false, error: "Native port unavailable" });
      }
      return false;
    }
    if (msg.type === "translate_image") {
      const p = ensurePort();
      if (!p) {
        sendResponse({ ok: false, error: "Native port unavailable" });
        return false;
      }
      const tabId = sender && sender.tab && typeof sender.tab.id === "number" ? sender.tab.id : -1;
      try {
        p.postMessage({
          type: "translate_image",
          requestId: msg.requestId,
          tabId,
          imageKey: msg.imageKey,
          dataUrl: msg.dataUrl || "",
          imageUrl: msg.imageUrl || "",
          referer: msg.referer || "",
          priority: msg.priority || "high",
          force: !!msg.force,
        });
        sendResponse({ ok: true });
      } catch (e) {
        port = null;
        sendResponse({ ok: false, error: String(e) });
      }
      return false;
    }
    return false;
  });

  ensurePort();
})();
