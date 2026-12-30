(function () {
  const NATIVE_APP = "prism_image_menu";
  let port = null;
  let reconnectTimer = null;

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

  function handleNativeMessage(msg) {
    if (!msg || typeof msg !== "object") return;
    if (msg.type === "dismiss_image_menu") {
      browser.tabs.query({ active: true }).then((tabs) => {
        for (const tab of tabs) {
          if (tab.id != null) {
            browser.tabs.sendMessage(tab.id, { type: "dismiss_image_menu" }).catch(() => {});
          }
        }
      }).catch(() => {});
    }
  }

  browser.runtime.onMessage.addListener((msg, sender, sendResponse) => {
    if (!msg || typeof msg !== "object") return false;
    if (msg.type === "image_long_press") {
      const p = ensurePort();
      if (!p) {
        sendResponse({ ok: false });
        return false;
      }
      const tabId = sender && sender.tab && typeof sender.tab.id === "number" ? sender.tab.id : -1;
      try {
        p.postMessage(Object.assign({}, msg, { tabId }));
        sendResponse({ ok: true });
      } catch (e) {
        port = null;
        sendResponse({ ok: false });
      }
      return false;
    }
    return false;
  });

  ensurePort();
})();
