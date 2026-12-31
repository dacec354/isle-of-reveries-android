/*
 * Construct 3 "linux-cef" wrapper compatibility shim.
 *
 * The Steam build of Isle of Reveries is a Construct 3 export using the
 * "linux-cef" export type. scripts/main.js talks to the native CEF shell via:
 *
 *   window.c3_linux_cef_sendmessage(jsonString)          // page -> host
 *   window.c3_linux_cef_set_message_callback(callback)   // host -> page, JSON string
 *
 * This file implements that host side in JavaScript so the exact same www/
 * build can run inside an Android WebView (or a desktop browser during tests).
 * FileSystem / Steamworks requests are routed to registered component handlers
 * (see fs.js and steam.js).
 *
 * Protocol summary (verified against scripts/main.js + scripts/c3runtime.js):
 *   page -> host : {"type":"wrapper-init"}
 *   host -> page : {"type":"wrapper-init-response","registeredComponentIds":[...]}
 *   page -> host : {"type":"extension-message","componentId":ID,"messageId":MID,
 *                   "params":[...],"asyncId":N}
 *   host -> page : {"type":"extension-message","componentId":ID,"messageId":MID,
 *                   "params":{...result...},"asyncId":N}
 *   asyncId === -1 means "fire and forget": the host must NOT reply.
 *   The runtime resolves its pending promise with message.params.
 */
(function () {
  "use strict";

  // A real native shell already installed its binding - never shadow it.
  if (typeof window.c3_linux_cef_sendmessage === "function") {
    window.__C3_SHIM_PRESENT__ = false;
    return;
  }

  var LOG_LIMIT = 3000;
  var logEntries = [];
  var components = new Map(); // componentId -> { handle(messageId, params, msg) }
  var messageCallback = null;
  var queued = [];
  var inFlight = 0;

  function preview(value, depth) {
    depth = depth || 0;
    try {
      if (typeof value === "string") {
        return value.length > 160 ? value.slice(0, 160) + "…(" + value.length + " chars)" : value;
      }
      if (value === null || value === undefined || typeof value !== "object") return value;
      if (depth > 2) return "[…]";
      if (Array.isArray(value)) {
        return value.slice(0, 8).map(function (v) { return preview(v, depth + 1); });
      }
      var out = {};
      var keys = Object.keys(value).slice(0, 12);
      for (var i = 0; i < keys.length; i++) out[keys[i]] = preview(value[keys[i]], depth + 1);
      return out;
    } catch (e) { return "[unserialisable]"; }
  }

  function logMessage(dir, msg, extra) {
    var entry = {
      t: Math.round(performance.now()),
      dir: dir,
      type: msg && msg.type,
      componentId: msg && msg.componentId,
      messageId: msg && msg.messageId,
      asyncId: msg && msg.asyncId,
      params: msg && msg.params !== undefined ? preview(msg.params) : undefined
    };
    if (extra) {
      if (extra.result !== undefined) entry.result = preview(extra.result);
      if (extra.error !== undefined) entry.error = String(extra.error);
    }
    logEntries.push(entry);
    if (logEntries.length > LOG_LIMIT) logEntries.splice(0, logEntries.length - LOG_LIMIT);
    if (window.__C3_SHIM_VERBOSE__) console.log("[c3-shim]", dir, entry);
  }

  function deliver(msg) {
    if (typeof messageCallback !== "function") { queued.push(msg); return; }
    var text = JSON.stringify(msg);
    try {
      messageCallback(text);
    } catch (e) {
      console.error("[c3-shim] message callback threw", e);
    }
  }

  // Host -> page. Always asynchronous so the page can finish its current call
  // stack first (matches the asynchronous native message pump).
  function postToPage(msg) {
    setTimeout(function () {
      logMessage("host->page", msg);
      deliver(msg);
    }, 0);
  }

  function respond(componentId, messageId, params, asyncId) {
    postToPage({
      type: "extension-message",
      componentId: componentId,
      messageId: messageId,
      params: params,
      asyncId: asyncId
    });
  }

  function handleExtension(msg) {
    var componentId = msg.componentId;
    var messageId = msg.messageId;
    var params = Array.isArray(msg.params) ? msg.params : [];
    var asyncId = msg.asyncId;
    var oneWay = asyncId === -1 || asyncId === undefined || asyncId === null;
    var component = components.get(componentId);

    if (!component) {
      if (!oneWay) {
        logMessage("page->host", msg, { error: "unknown component " + componentId });
        respond(componentId, messageId, { isOk: false, error: "unknown component " + componentId }, asyncId);
      }
      return;
    }

    var result;
    try {
      result = component.handle(messageId, params, msg);
    } catch (err) {
      console.error("[c3-shim] handler threw for " + componentId + "/" + messageId, err);
      logMessage("page->host", msg, { error: err && err.message || String(err) });
      if (!oneWay) respond(componentId, messageId, { isOk: false, error: String(err && err.message || err) }, asyncId);
      return;
    }

    if (oneWay) return;

    inFlight++;
    Promise.resolve(result).then(function (res) {
      inFlight--;
      if (res === undefined) res = {};
      logMessage("page->host", msg, { result: res });
      respond(componentId, messageId, res, asyncId);
    }, function (err) {
      inFlight--;
      console.error("[c3-shim] handler rejected for " + componentId + "/" + messageId, err);
      logMessage("page->host", msg, { error: err && err.message || String(err) });
      respond(componentId, messageId, { isOk: false, error: String(err && err.message || err) }, asyncId);
    });
  }

  function handleIncoming(msg) {
    if (!msg || typeof msg !== "object") return;
    switch (msg.type) {
      case "wrapper-init": {
        // Reply with the components we emulate. The runtime exposes
        // HasWrapperComponentId(id) for exactly these ids.
        postToPage({
          type: "wrapper-init-response",
          registeredComponentIds: Array.from(components.keys())
        });
        break;
      }
      case "extension-message":
        handleExtension(msg);
        break;
      case "set-pointer-lock-enabled": {
        // Mouse plugin pointer-lock "wrapper polyfill" path. We grant it and
        // simply never send pointer-lock-movement (touch input uses gamepad).
        postToPage({
          type: "set-pointer-lock-enabled-response",
          isOk: true,
          isEnabled: !!msg.isEnabled
        });
        break;
      }
      case "set-fullscreen": {
        window.dispatchEvent(new CustomEvent("c3wrapper-fullscreen", { detail: { fullscreen: !!msg.fullscreen } }));
        if (window.AndroidHost && typeof window.AndroidHost.setFullscreen === "function") {
          try { window.AndroidHost.setFullscreen(!!msg.fullscreen); } catch (e) { /* ignore */ }
        }
        break;
      }
      case "set-window-position":
      case "set-window-size":
      case "focus-window":
      case "maximize-window":
      case "minimize-window":
      case "set-pointer-lock-enabled-response":
      case "pointer-lock-movement":
      case "set-cursor":
        // Window management is a no-op on Android; fullscreen is always on.
        break;
      case "log-to-console":
        console.log("[c3-host]", msg.message);
        break;
      default:
        window.dispatchEvent(new CustomEvent("c3wrapper-message", { detail: msg }));
        break;
    }
  }

  window.c3_linux_cef_set_message_callback = function (callback) {
    messageCallback = callback;
    if (queued.length) {
      var pending = queued.slice();
      queued.length = 0;
      setTimeout(function () {
        for (var i = 0; i < pending.length; i++) deliver(pending[i]);
      }, 0);
    }
  };

  window.c3_linux_cef_sendmessage = function (jsonString) {
    var msg;
    try {
      msg = JSON.parse(jsonString);
    } catch (e) {
      console.error("[c3-shim] host received invalid JSON", e);
      return;
    }
    // High-frequency one-way chatter from the Steam stub and D3D11 overlay
    // extension: handled silently so it does not flood the debug log.
    if (msg.type === "extension-message" && msg.asyncId === -1 &&
        (msg.componentId === "d3d11-overlay" ||
         (msg.componentId === "scirra-steam" && msg.messageId === "run-callbacks"))) {
      return;
    }
    logMessage("page->host", msg);
    handleIncoming(msg);
  };

  window.__C3_SHIM_LOG__ = logEntries;
  window.C3WrapperShim = {
    version: 1,
    hasNativeWrapper: false,
    registerComponent: function (componentId, handle) {
      if (typeof handle !== "function") throw new TypeError("handle must be a function");
      components.set(componentId, { handle: handle });
    },
    unregisterComponent: function (componentId) { components.delete(componentId); },
    get components() { return Array.from(components.keys()); },
    get inFlight() { return inFlight; },
    log: logEntries,
    clearLog: function () { logEntries.length = 0; },
    // Used by tests / debugging: inject a wrapper -> page message.
    inject: function (msg) { postToPage(msg); },
    // Convenience for the launcher: dispatch a "wrapper-extension-message" event.
    sendEvent: function (componentId, messageId, params) {
      postToPage({ type: "extension-message", componentId: componentId, messageId: messageId, params: params || [], asyncId: -1 });
    }
  };

  window.__C3_SHIM_PRESENT__ = true;
})();
