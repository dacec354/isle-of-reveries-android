/*
 * Virtual gamepad + synthetic keyboard injection for the Android touch layer.
 *
 * How Construct reads gamepads (verified in scripts/main.js, gamepad/dom):
 *   - The DOM-side gamepad handler polls navigator.getGamepads() every 4 ms
 *     (setInterval) and posts "input-update" with {index, id, buttons, axes}.
 *   - It starts after the "ready" message and enumerates existing gamepads.
 *   - The runtime Gamepad plugin accepts "input-update" even without a prior
 *     "gamepad-connected": it creates the gamepad on first sight, so simply
 *     overriding navigator.getGamepads() is enough. No native gamepad needed.
 *
 * The game's saved control mapping (data.json defaults / settings.json):
 *   Gamepad: A=0, B=1, X=2, Y=3, Fairy=4, Jump=5, Select=8, Start=9
 *            (index 0; movement uses axes 0/1 via CompareAxis, dead zone 25%)
 *   Keyboard: WASD move, Space=Jump, E=A, J=B, K=X, L=Y, Q=Fairy,
 *             Enter=Start, Tab=Select (defaults; user may remap in-game).
 *
 * Usage (from a touch overlay / Android bridge):
 *   C3VirtualGamepad.setButton(0, true)       // press A
 *   C3VirtualGamepad.setAxis(0, -1);          // left stick X = left
 *   C3VirtualGamepad.setStick(0, 1);          // x=0,y=1 (down)
 *   C3VirtualGamepad.pressButton(9, 120);     // tap Start
 *   C3VirtualGamepad.hold("A", true);         // logical names
 *   C3VirtualGamepad.reset();
 *   C3VirtualKeyboard.tap(13);                // synthetic Enter (keyboard path)
 *
 * The virtual pad has 17 buttons and 4 axes and reports "connected": true.
 * Disable it with C3VirtualGamepad.disable() (e.g. if a real gamepad is used).
 */
(function () {
  "use strict";

  var BUTTON_COUNT = 17;
  var AXIS_COUNT = 4;
  var INDEX = 0;

  function makePad() {
    var buttons = [];
    for (var i = 0; i < BUTTON_COUNT; i++) buttons.push({ pressed: false, touched: false, value: 0 });
    return {
      id: "Virtual Gamepad (Isle of Reveries)",
      index: INDEX,
      connected: true,
      mapping: "standard",
      timestamp: 0,
      axes: [0, 0, 0, 0],
      buttons: buttons,
      vibrationActuator: null
    };
  }

  var pad = makePad();
  pad.vibrationActuator = {
    effects: ["dual-rumble", "trigger-rumble"],
    playEffect: function () { return Promise.resolve("complete"); },
    reset: function () { return Promise.resolve(); }
  };
  var enabled = true;
  var nativeGetGamepads = (navigator.getGamepads && navigator.getGamepads.bind(navigator)) || null;

  function virtualGetGamepads() {
    if (!enabled) return nativeGetGamepads ? nativeGetGamepads() : [null, null, null, null];
    pad.timestamp = performance.now();
    return [pad, null, null, null];
  }

  try {
    Object.defineProperty(navigator, "getGamepads", {
      value: virtualGetGamepads,
      configurable: true,
      writable: true
    });
  } catch (e) {
    try { navigator.getGamepads = virtualGetGamepads; } catch (e2) { console.warn("[c3-shim] cannot override navigator.getGamepads", e2); }
  }

  // "standard" mapping button names -> indices (matches the game defaults).
  var BUTTON_NAMES = {
    A: 0, B: 1, X: 2, Y: 3, Fairy: 4, Jump: 5, LB: 4, RB: 5,
    Select: 8, Back: 8, Start: 9, L3: 10, R3: 11, DPadUp: 12, DPadDown: 13,
    DPadLeft: 14, DPadRight: 15, Home: 16
  };

  function buttonIndex(nameOrIndex) {
    if (typeof nameOrIndex === "number") return nameOrIndex | 0;
    var idx = BUTTON_NAMES[nameOrIndex];
    if (idx === undefined) throw new Error("unknown button " + nameOrIndex);
    return idx;
  }

  function setButton(index, value) {
    index = buttonIndex(index);
    if (index < 0 || index >= pad.buttons.length) return;
    var pressed;
    if (typeof value === "boolean") { pressed = value; value = value ? 1 : 0; }
    else { value = +value || 0; pressed = value >= 0.5; }
    pad.buttons[index].pressed = pressed;
    pad.buttons[index].value = value;
    pad.buttons[index].touched = pressed;
    pad.timestamp = performance.now();
  }

  function setAxis(index, value) {
    index = index | 0;
    if (index < 0 || index >= pad.axes.length) return;
    pad.axes[index] = Math.max(-1, Math.min(1, +value || 0));
    pad.timestamp = performance.now();
  }

  var heldTimers = new Map();

  function pressButton(index, durationMs) {
    index = buttonIndex(index);
    var prev = heldTimers.get(index);
    if (prev) clearTimeout(prev);
    setButton(index, true);
    var timer = setTimeout(function () {
      setButton(index, false);
      heldTimers.delete(index);
    }, Math.max(16, durationMs || 80));
    heldTimers.set(index, timer);
  }

  function dispatchGamepadEvent(type) {
    try {
      var evt = new Event(type);
      Object.defineProperty(evt, "gamepad", { value: pad, configurable: true });
      window.dispatchEvent(evt);
    } catch (e) { /* older WebViews: the poller in Construct still picks the pad up */ }
  }

  window.C3VirtualGamepad = {
    pad: pad,
    index: INDEX,
    BUTTONS: BUTTON_NAMES,
    buttonIndex: buttonIndex,
    setButton: setButton,
    pressButton: pressButton,
    releaseButton: function (index) { setButton(index, false); },
    setAxis: setAxis,
    setStick: function (x, y) { setAxis(0, x); setAxis(1, y); },
    hold: function (name, pressed) { setButton(name, !!pressed); },
    reset: function () {
      for (var i = 0; i < pad.buttons.length; i++) { pad.buttons[i].pressed = false; pad.buttons[i].value = 0; pad.buttons[i].touched = false; }
      for (var j = 0; j < pad.axes.length; j++) pad.axes[j] = 0;
      heldTimers.forEach(function (t) { clearTimeout(t); });
      heldTimers.clear();
      pad.timestamp = performance.now();
    },
    // Simulate unplug/replug so Construct re-enumerates the device.
    disconnect: function () {
      pad.connected = false;
      dispatchGamepadEvent("gamepaddisconnected");
    },
    connect: function () {
      pad.connected = true;
      pad.timestamp = performance.now();
      dispatchGamepadEvent("gamepadconnected");
    },
    disable: function () { enabled = false; },
    enable: function () { enabled = true; },
    get enabled() { return enabled; }
  };

  // ---------------- synthetic keyboard events (fallback / menu input) ----------------

  var KEY_INFO = {
    8: ["Backspace", "Backspace", 8], 9: ["Tab", "Tab", 9], 13: ["Enter", "Enter", 13],
    16: ["Shift", "ShiftLeft", 16], 17: ["Control", "ControlLeft", 17], 18: ["Alt", "AltLeft", 18],
    27: ["Escape", "Escape", 27], 32: [" ", "Space", 32],
    37: ["ArrowLeft", "ArrowLeft", 37], 38: ["ArrowUp", "ArrowUp", 38],
    39: ["ArrowRight", "ArrowRight", 39], 40: ["ArrowDown", "ArrowDown", 40],
    65: ["a", "KeyA", 65], 66: ["b", "KeyB", 66], 67: ["c", "KeyC", 67], 68: ["d", "KeyD", 68],
    69: ["e", "KeyE", 69], 70: ["f", "KeyF", 70], 71: ["g", "KeyG", 71], 72: ["h", "KeyH", 72],
    73: ["i", "KeyI", 73], 74: ["j", "KeyJ", 74], 75: ["k", "KeyK", 75], 76: ["l", "KeyL", 76],
    77: ["m", "KeyM", 77], 78: ["n", "KeyN", 78], 79: ["o", "KeyO", 79], 80: ["p", "KeyP", 80],
    81: ["q", "KeyQ", 81], 82: ["r", "KeyR", 82], 83: ["s", "KeyS", 83], 84: ["t", "KeyT", 84],
    85: ["u", "KeyU", 85], 86: ["v", "KeyV", 86], 87: ["w", "KeyW", 87], 88: ["x", "KeyX", 88],
    89: ["y", "KeyY", 89], 90: ["z", "KeyZ", 90]
  };

  function keyInfo(keyCode) {
    if (KEY_INFO[keyCode]) return KEY_INFO[keyCode];
    var ch = String.fromCharCode(keyCode);
    return [ch, "Key" + ch.toUpperCase(), keyCode];
  }

  function dispatchKey(type, keyCode) {
    var info = keyInfo(keyCode);
    var evt;
    try {
      evt = new KeyboardEvent(type, { key: info[0], code: info[1], bubbles: true, cancelable: true });
    } catch (e) {
      evt = document.createEvent("KeyboardEvent");
      evt.initKeyboardEvent(type, true, true, window, info[0], 0, "", false, "");
    }
    // Construct's keyboard plugin keys off event.which (keyCode), and
    // main.js forwards "which" to the runtime. Chromium ignores these in the
    // init dictionary, so define them explicitly.
    try {
      Object.defineProperty(evt, "keyCode", { get: function () { return keyCode; }, configurable: true });
      Object.defineProperty(evt, "which", { get: function () { return keyCode; } });
    } catch (e) {
      try { evt.keyCode = keyCode; evt.which = keyCode; } catch (e2) { /* ignore */ }
    }
    window.dispatchEvent(evt);
  }

  window.C3VirtualKeyboard = {
    keyDown: function (keyCode) { dispatchKey("keydown", keyCode); },
    keyUp: function (keyCode) { dispatchKey("keyup", keyCode); },
    tap: function (keyCode, durationMs) {
      dispatchKey("keydown", keyCode);
      setTimeout(function () { dispatchKey("keyup", keyCode); }, Math.max(16, durationMs || 80));
    }
  };
})();
