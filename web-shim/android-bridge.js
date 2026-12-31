/*
 * Connects the Android touch overlay to the Construct 3 game.
 *
 * The native overlay writes a raw virtual-gamepad snapshot into InputState; this bridge
 * polls window.AndroidHost.inputState() every animation frame and mirrors it into the
 * virtual gamepad created by input.js (which Construct's gamepad plugin reads through
 * navigator.getGamepads()).
 *
 *   {"b": bitmask, "ax": -1..1, "ay": -1..1}
 *   bit 0 A, 1 B, 2 X, 3 Y, 4 Fairy, 5 Jump, 6 LT, 7 RT,
 *       8 Select, 9 Start, 10 L3, 11 R3, 12..15 d-pad, 16 Home
 *
 * In a desktop browser test (no AndroidHost) it stays idle so scripts can drive
 * C3VirtualGamepad directly.
 */
(function () {
  "use strict";

  // The game's own Quit/Exit item (Construct Browser plugin "Close" action) ends in
  // window.close() in scripts/main.js. An Android WebView ignores window.close() for a page
  // that was not opened by script, which left the game frozen on its darkened last frame.
  // Route it to the host activity so the whole app exits, like the native PC window would.
  if (window.AndroidHost && typeof window.AndroidHost.exitApp === "function") {
    var exitApp = function () { window.AndroidHost.exitApp(); };
    try {
      Object.defineProperty(window, "close", { value: exitApp, configurable: true, writable: true });
    } catch (e) {
      try { window.close = exitApp; } catch (e2) { /* ignore */ }
    }
  }

  var host = window.AndroidHost;
  if (!host || typeof host.inputState !== "function") return;
  var pad = window.C3VirtualGamepad;
  if (!pad) { console.error("[c3-shim] android-bridge.js requires input.js"); return; }

  var lastMask = -1;
  var lastX = 99;
  var lastY = 99;
  var running = false;

  function log(msg) {
    try { if (typeof host.log === "function") host.log(msg); } catch (e) { /* ignore */ }
  }

  function sync() {
    if (!running) return;
    try {
      var raw = host.inputState();
      var s = typeof raw === "string" ? JSON.parse(raw) : raw;
      if (!s) return;
      if (typeof s.b === "number" && s.b !== lastMask) {
        for (var i = 0; i < 17; i++) {
          var pressed = ((s.b >>> i) & 1) === 1;
          var was = ((lastMask >>> i) & 1) === 1;
          if (pressed !== was) pad.setButton(i, pressed);
        }
        lastMask = s.b;
      }
      if (typeof s.ax === "number" && typeof s.ay === "number" && (s.ax !== lastX || s.ay !== lastY)) {
        pad.setAxis(0, s.ax);
        pad.setAxis(1, s.ay);
        lastX = s.ax;
        lastY = s.ay;
      }
    } catch (e) {
      // Keep polling; a single bad frame must never stop input.
    }
    if (window.requestAnimationFrame) window.requestAnimationFrame(sync);
    else setTimeout(sync, 16);
  }

  function resetAll() {
    lastMask = -1;
    lastX = 99;
    lastY = 99;
    pad.reset();
  }

  function start() {
    if (running) return;
    running = true;
    resetAll();
    log("android-bridge: polling input");
    if (window.requestAnimationFrame) window.requestAnimationFrame(sync);
    else setTimeout(sync, 16);
  }

  function stop() {
    running = false;
    resetAll();
  }

  document.addEventListener("visibilitychange", function () {
    if (document.hidden) stop(); else start();
  });
  window.addEventListener("pagehide", stop);
  window.addEventListener("blur", stop);
  window.addEventListener("focus", start);

  // Expose a tiny test hook (used by the desktop harness and useful for debugging).
  window.C3AndroidBridge = {
    start: start,
    stop: stop,
    reset: resetAll,
    get running() { return running; },
    get lastMask() { return lastMask; }
  };

  if (!document.hidden) start();
})();
