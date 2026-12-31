# Architecture and porting notes

This document explains how isle-of-reveries-android runs a Windows/Linux PC game on Android and
how each non-obvious problem was solved, so the next person porting a Construct 3 desktop export
does not have to rediscover it. Inspired by
[CelesteAndroid](https://github.com/BelmanteGu/CelesteAndroid)'s
`docs/ARCHITECTURE.md`, from which the flow, save and touch-control ideas are borrowed.

## Why this is possible at all

Isle of Reveries (Steam app 3100970) is **not** compiled to machine code. The Steam builds
(Windows and Linux depots alike) are **Construct 3 desktop exports**: the whole game is HTML5 +
JavaScript (WebGL canvas, module worker, WebAudio/WebM media) packed into `www/assets.dat` and
executed by a CEF (Chromium Embedded Framework) shell. The native part of the PC build is only a
thin wrapper:

> Both PC builds ship a Construct 3 web export at `www/assets.dat` (Windows launcher
> `Isle_of_Reveries.exe`, Linux launcher `Isle_of_Reveries`); the importer reads only that bundle,
> so it is not tied to Windows. The two exports differ in exactly one string: `scripts/main.js`
> declares `exportType:"linux-cef"` on Linux and `exportType:"windows-webview2"` on Windows (the
> rest of `main.js` is byte-identical, and `c3runtime.js` contains both platform paths).
> `GameHttpServer` rewrites `exportType:"windows-webview2"` to `"linux-cef"` while serving, so
> Windows bundles (including the community Chinese patch, built from the Windows depot) run
> through the same `linux-cef` wrapper shim. The Linux build (Build 26020230) is verified on a
> real Odin; the Windows-built Chinese bundle is verified in the Chromium harness. See
> [Limitations](TESTING.md#not-tested--known-gaps).

| PC file | What it is | Android replacement |
|---|---|---|
| `Isle_of_Reveries` (ELF) + `libcef.so` | CEF browser shell | Android system `WebView` |
| `www/assets.dat` | Construct 3 asset bundle (`c3ab`) | Read on-device from the user's copy (`C3ab.kt`) |
| `scirra-filesystem-x64.ext.so` | `scirra-file-system` wrapper extension: saves in `Documents/IsleOfReveries` | `web-shim/fs.js` → `AndroidHost` → app-private `files/IsleOfReveries/` |
| `steamworks-x64.ext.so` + `libsteam_api.so` | `scirra-steam` wrapper extension | `web-shim/steam.js` stub (`isAvailable:false`; not used by the game's events) |
| CEF wrapper protocol (`c3_linux_cef_*`) | page ↔ native message pump | `web-shim/wrapper.js` in JavaScript |
| keyboard / gamepad / mouse | input | `web-shim/input.js` virtual gamepad + native touch overlay / hardware controller |

Android's system WebView is Chromium, so the original web export runs as authored. The game files
are **never modified and never redistributed**; they are unpacked from the copy the user owns.

## Components

```
app/src/main/java/org/isleofreveries/android/
  MainActivity.kt            launcher: welcome / ready screens, import, saves, settings
  GameActivity.kt            full-screen WebView host, WebView config, hardware gamepad, back dialog
  GameInstaller.kt           SAF import (folder, assets.dat, .zip) → validated extract into private storage
  C3ab.kt                    Construct 3 "c3ab" bundle reader and extractor (pure JVM)
  GameHttpServer.kt          loopback HTTP server + shim script injection (pure JVM)
  AndroidHost.kt             @JavascriptInterface bridge: save FS + input state
  SaveManager.kt             import/export PC saves through SAF
  Saf.kt                     DocumentsContract helpers (no AndroidX)
  TouchOverlayView.kt        on-screen gamepad: drawing, multi-touch, fade, editor drag/resize
  TouchLayout.kt             control layout model (defaults, JSON persistence, mirroring)
  TouchLayoutEditorActivity.kt  layout editor UI
  InputState.kt              merged touch + physical-controller virtual gamepad state
  Prefs.kt                   SharedPreferences
  Ui.kt                      palette and view builders (Pixelify Sans, rounded cards/chips)
web-shim/                    bundled into the APK as assets by app/build.gradle.kts
  wrapper.js                 linux-cef wrapper protocol
  fs.js                      FileSystem plugin emulation (AndroidHost / IndexedDB / localStorage)
  steam.js                   Steamworks stub
  input.js                   virtual gamepad + synthetic keyboard
  android-bridge.js          AndroidHost.inputState() polling → virtual gamepad; window.close() → AndroidHost.exitApp()
scripts/                     build.sh / env.sh, extract-assets.py (desktop reference unpacker)
```

No third-party libraries are used: framework APIs + Kotlin stdlib only. That keeps the APK ~0.9 MB
and the build offline-friendly.

## Boot sequence on Android

1. **MainActivity** (launcher). If the game is not imported, the user picks their game folder,
   `www/assets.dat` or a `.zip`. `GameInstaller` finds `assets.dat`, copies it to a temporary
   file, validates the bundle (`C3abBundle.open`), checks free space, extracts to
   `files/game/www.new`, then replaces `files/game/www` and deletes the temporary files. The old
   install is only replaced after a complete, validated extraction. Progress is reported 0–100 %.
   If **Start directly** is enabled and the game is installed, the launcher starts the game and
   finishes immediately. This is evaluated in `MainActivity.onResume()` (`maybeStartDirect()`), not
   `onCreate()`, because reopening the app from the launcher icon while the launcher activity is
   still alive only brings the task to the front (no new intent, so no `onCreate`/`onNewIntent`).
   The **Settings** shortcut and `EXTRA_SKIP_DIRECT` (Quit to launcher) show the launcher once and
   their markers are consumed; returning from the layout editor or a SAF picker sets
   `skipDirectOnce` so it does not jump into the game. The launcher also publishes the long-press
   dynamic shortcut **Settings**; see
   [Launcher shortcuts, game category and language](#launcher-shortcuts-game-category-and-language).
2. **PLAY** starts **GameActivity** (landscape, immersive, keep screen on).
3. `GameActivity` starts **`GameHttpServer`** on `127.0.0.1` (prefers port 39361 so
   localStorage/IndexedDB keep the same origin; falls back to an ephemeral port). The URL is
   `http://127.0.0.1:<port>/<token>/index.html`; `<token>` is a random per-session path segment so
   other apps cannot read the game files. Loopback `http://127.0.0.1` counts as a secure context in
   Chromium, so ES modules, module workers, WebAudio and `crypto.subtle` behave like on a normal
   HTTPS web server.
4. The server serves `index.html` with five `__ior/*.js` script tags injected before `</head>`
   (no file on disk is patched), plus all unpacked files with correct MIME types, CORS headers,
   `Cache-Control: no-store` and HTTP Range support for media. Missing `icons/icon-512.png`
   (referenced as a favicon by the export but absent from the bundle) simply returns 404.
   `scripts/main.js` is served with `exportType:"windows-webview2"` rewritten to
   `exportType:"linux-cef"` when present, so a Windows-built bundle (for example the community
   Simplified Chinese patch) runs through the same `linux-cef` wrapper shim as the Linux build.
   The only difference between the Linux and Windows `main.js` files is that one string; the
   rewrite avoids needing a second `chrome.webview` transport and the Windows browser-only File
   System Access API path (Android WebView does not have it).
5. The WebView loads that URL with `AndroidHost` exposed as `window.AndroidHost` and the
   `TouchOverlayView` laid out above it.
6. `scripts/main.js` constructs `RuntimeInterface({useWorker:true, exportType:"linux-cef", ...})`.
   Because the export type is `linux-cef`, it calls
   `self.c3_linux_cef_set_message_callback(cb)` and sends wrapper messages with
   `self.c3_linux_cef_sendmessage(json)`. `wrapper.js` has installed both *before* `main.js`
   runs (classic scripts in `<head>` execute before the deferred module script).
7. `wrapper-init` → `wrapper-init-response` with `registeredComponentIds:
   ["scirra-file-system","scirra-steam"]`. The runtime now reports both wrapper extensions as
   available.
8. The Construct runtime starts in a module worker (`workermain.js` + `scripts/c3main.js`); if
   OffscreenCanvas WebGL is not available in the WebView's worker, `main.js`'s own feature
   detection falls back to running the runtime on the main thread.
9. The **FileSystem** plugin sends `init` → `{pickerTags:""}`; the game only uses the built-in
   `<documents>` picker tag, which `fs.js` maps to the shim's save root.
10. The **Steamworks_Ext** plugin sends `init` → `isAvailable:false` (plus harmless one-way
    `run-callbacks` every tick). The game's event code never references the Steamworks plugin, so
    play is unaffected.
11. The game reads/writes its saves through FileSystem wrapper messages → `fs.js` →
    `AndroidHost` → `files/saves/IsleOfReveries/*.json`.
12. Input: Construct's gamepad DOM handler polls `navigator.getGamepads()` every 4 ms. `input.js`
    overrides `navigator.getGamepads()` to return a virtual "standard" pad; `android-bridge.js`
    polls `AndroidHost.inputState()` each animation frame and updates that pad. The native
    `TouchOverlayView` and physical-controller key/motion events write the same `InputState`.
13. **Back** opens an "Leave Isle of Reveries?" dialog; *Quit to launcher* starts `MainActivity`
    with `EXTRA_SKIP_DIRECT=true` (so Start directly does not immediately relaunch the game) and
    finishes the game activity. **The game's own Quit/Exit menu item** is different: Construct's
    Browser *Close* action calls `window.close()` in `scripts/main.js` (`_OnClose`), which a
    WebView ignores; `android-bridge.js` overrides `window.close` with
    `AndroidHost.exitApp()` → `AppTask.finishAndRemoveTask()` on the app's task, closing the whole
    app (including a `MainActivity` sitting below the game when it was started from the launcher).

## Construct 3 `assets.dat` ("c3ab") format

The Steam build's entire web export is in `www/assets.dat` (74,143,385 bytes for this game).
The Android parser is `C3ab.kt`; `scripts/extract-assets.py` is the identical reference
implementation used for desktop testing.

```
Header (64 bytes, 0x00–0x3F):
  0x00  "c3ab"
  0x04  u64  16              (format/header version)
  0x0c  u32  0
  0x10  "fdir"
  0x14  u64  directory size  (0xD16C here)
  0x1C  u32  record count    (801 here: 800 files + 1 "blob" record)
  0x20  …    reserved zeros
Records (big-endian) starting at 0x40, count times:
  u32  type (0)
  u8   nameLength
  name name (UTF-8)
  u32  tag
  if tag == "blob" (0x626C6F62):
      u64 totalBlobSize
      (this record is last; it names the final file, stored at the end of the blob)
  else:
      u32  hash (0)
      u64  end                – end offset of THIS file in the data blob
      u64  nextSize           – size of the FOLLOWING file
      u64  nextSizeUncompressed
Data blob: starts immediately after the last record.
  file i offset = previous file's end (first file starts at 0)
  file i size   = end_i − end_{i−1}
  blob file     = [end of last regular record, totalBlobSize)
  dataOffset + totalBlobSize == file length   (0xD194 + 74,089,733 = 74,143,385 here)
```

It helps to know that the `off`/`size` fields look shifted by one record at first glance: the
`end` field of a record is the end of that file, while the two size fields describe the *next*
file. Using `end` differences reproduces every file exactly. Extracting all 801 files yields
74,089,733 bytes; the Kotlin parser's output is byte-identical to the Python reference (verified
in this workspace). Required files are validated before replacing an installation:
`index.html`, `data.json`, `scripts/main.js`, `scripts/c3runtime.js`.

Note `data.json` is 28.7 MB (the whole Construct project: layouts, event sheets, media table) and
`scripts/c3runtime.js` is 1.9 MB; that is why the first load takes several seconds in the loading
screen.

## web-shim: the desktop wrapper protocol in JavaScript

### `wrapper.js` — transport and component registry

Verified against `scripts/main.js` of the export:

| Direction | Message |
|---|---|
| page → host | `{"type":"wrapper-init"}` |
| host → page | `{"type":"wrapper-init-response","registeredComponentIds":[...]}` |
| page → host | `{"type":"extension-message","componentId":ID,"messageId":MID,"params":[...],"asyncId":N}` |
| host → page | `{"type":"extension-message","componentId":ID,"messageId":MID,"params":{...result...},"asyncId":N}` |

`asyncId === -1` (or missing) is fire-and-forget: no response. The runtime resolves its pending
`SendWrapperExtensionMessageAsync` promise with `msg.params`. The shim also answers
`set-window-size`, `maximize-window`, `set-fullscreen` and `set-pointer-lock-enabled`, which the
CEF wrapper handles; they are no-ops on Android. Responses are delivered asynchronously
(`setTimeout(0)`) to match the native message pump.

### `fs.js` — FileSystem plugin (`scirra-file-system`)

The game uses the built-in `<documents>` picker tag with these paths (found in
`scripts/c3runtime.js`):

```
IsleOfReveries/settings.json
IsleOfReveries/SystemLoad.json
IsleOfReveries/MultiplayerState.json
IsleOfReveries/<Slot>_Manual.json
IsleOfReveries/<Slot>_Auto.json
```

`fs.js` implements the plugin's wrapper messages:
`init`, `read-file`, `write-file`, `create-folder`, `delete-file`, `list-content`,
`copy-file`, `move-file`, `show-folder-picker`, `show-open-file-picker`,
`show-save-file-picker`, `shell-open`, `run-file`. Pickers never open a system dialog on Android;
the game only uses the built-in `<documents>` tag, so it resolves to the save root, and PC
import/export is done from the launcher instead.

Storage backends, first match wins:

1. `window.AndroidHost` with `fsRead`, `fsWrite`, `fsCreateFolder`, `fsDelete`, `fsList`,
   optionally `fsMove`/`fsCopy` (what the real app uses);
2. IndexedDB (desktop browser / WebView without the bridge);
3. localStorage; then an in-memory store.

Binary data is base64; `list-content` returns newline-separated `fileNames`/`folderNames`
(relative paths, folders included when recursive). Test seeding is supported through
`window.__C3FS_SEED__` (used to load a real PC save in the browser harness).

On Android the tag root is `filesDir/saves`, so the game's `IsleOfReveries/…` files end up in
`files/saves/IsleOfReveries/` — the folder `SaveManager` imports to / exports from.

### `steam.js` — Steamworks stub (`scirra-steam`)

`init` returns `{isAvailable:false, ...}` and empty/minimal results for leaderboards. One-way
messages (`run-callbacks` every tick, overlay polling while loading) are ignored. The game's
event sheets never reference the Steamworks plugin, so nothing is lost by stubbing it. Steam
achievements/Cloud are not available on Android.

### `input.js` — virtual gamepad and keyboard

Construct's gamepad DOM handler polls `navigator.getGamepads()` every 4 ms and forwards
`input-update` messages; the runtime accepts a pad without a prior `gamepadconnected`. The shim
overrides `navigator.getGamepads()` to return one virtual standard pad (17 buttons, 4 axes,
`connected:true`). The game's saved control mapping (defaults; the player can rebind in-game,
stored in `settings.json`):

| Action | Gamepad button | Keyboard default |
|---|---|---|
| Move | left stick axes 0/1 (dead zone 25 %) | WASD by default; configurable in-game (`Keyboard_WASD` / arrows) |
| A | 0 | E |
| B | 1 | J |
| X | 2 | K |
| Y | 3 | L |
| Fairy | 4 | Q |
| Jump | 5 | Space |
| Select | 8 | Tab |
| Start (EQUIP menu) | 9 | Enter |

`C3VirtualGamepad` exposes `setButton(index, pressed)`, `setAxis(i, v)`, `pressButton`,
`reset()`, etc.; `C3VirtualKeyboard` can dispatch synthetic keydown/keyup events with
`keyCode`/`which` defined. The touch overlay uses the gamepad path.

### `android-bridge.js` — native → virtual gamepad

The Android side cannot push events into the page cheaply, so the direction is reversed: the
bridge polls `window.AndroidHost.inputState()` every `requestAnimationFrame` and mirrors it into
`C3VirtualGamepad`. State format (JSON string):

```json
{"b": 512, "ax": 0.000, "ay": 0.000}
```

`b` is a bitmask of gamepad buttons: 0 A, 1 B, 2 X, 3 Y, 4 Fairy, 5 Jump, 6 L2, 7 R2,
8 Select, 9 Start, 10 L3, 11 R3, 12 D-pad up, 13 down, 14 left, 15 right, 16 Home. Only changes
are pushed to the virtual pad. The polling stops on `visibilitychange`/`blur` (pausing the app
clears the native state too). The bridge stays idle when `AndroidHost` is absent, so desktop
tests drive `C3VirtualGamepad` directly.

It also maps the game's own exit path: `scripts/main.js` handles Construct's Browser *Close*
action (`_OnClose`) with `window.close()`. Android WebView ignores `window.close()` for a page
that was not opened by script (the game froze on its darkened last frame), so `android-bridge.js`
replaces `window.close` with `AndroidHost.exitApp()`, and `AndroidHost` calls
`AppTask.finishAndRemoveTask()` for the activity's task. (`Activity.finishAndRemoveTask()` only
removes the task when called on its root; when the game was opened from the launcher via PLAY,
`MainActivity` is below `GameActivity`, and `Activity.finishAndRemoveTask()` merely revealed the
launcher/settings page and left an empty task in recents.) Without `AndroidHost` the original
`window.close` is left untouched.

## `AndroidHost` bridge contract

`GameActivity` calls `webView.addJavascriptInterface(AndroidHost(this, inputState), "AndroidHost")`.
All methods are synchronous and return JSON strings (except `inputState`, `version`, `toast`, `log`,
`exitApp`):

| Method | Returns |
|---|---|
| `fsRead(tag, path, binary)` | `{ok:true, content}` (base64 if binary) or `{ok:false, error}` |
| `fsWrite(tag, path, data, binary, append)` | `{ok:true}` |
| `fsCreateFolder(tag, path)` | `{ok:true}` |
| `fsDelete(tag, path, recursive)` | `{ok:true}` |
| `fsList(tag, path, recursive)` | `{ok:true, files:[...], folders:[...]}` |
| `fsMove(tag, src, dest)`, `fsCopy(tag, src, dest)` | `{ok:true}` |
| `inputState()` | `{"b":bitmask,"ax":x,"ay":y}` |
| `exitApp()` | none — the game's own Quit/Exit (via `window.close`); finishes and removes the app's task, including `MainActivity` below the game |
| `version()`, `log(msg)`, `toast(msg)` | app version / logcat / toast |

`tag` is accepted but all tags map to the same private save root. Paths are canonicalised and
rejected if they escape `filesDir/saves` or contain `..`. The bridge never exposes the game folder
or arbitrary device files.

## Input pipeline on Android

```
TouchOverlayView (touch) ─┐
                          ├─→ InputState ─→ snapshotJson ─→ AndroidHost.inputState()
GameActivity key/motion ──┘       (touch + hardware merged)          │
  (hardware controller)                                              ▼
                                                android-bridge.js polls every rAF
                                                                     │
                                                                     ▼
                                                C3VirtualGamepad (navigator.getGamepads)
                                                                     │
                                                                     ▼
                                                Construct gamepad plugin → game actions
```

- **Touch layout** (`TouchLayout.kt`): positions are normalised `x,y ∈ [0,1]` of the screen centre
  and `size` is the control diameter as a fraction of `min(width,height)`. Defaults: stick
  `(0.15, 0.70, 0.30)`; A `(0.88, 0.80, 0.10)`, B `(0.945, 0.66, 0.10)`,
  X `(0.80, 0.66, 0.10)`, Y `(0.875, 0.52, 0.10)`; FAIRY `(0.085, 0.16, 0.10)`,
  JUMP `(0.915, 0.16, 0.10)`; SELECT `(0.41, 0.08, 0.08)`, START `(0.50, 0.08, 0.085)`.
  Left-handed mode mirrors `x → 1−x` at display time; stored values stay right-handed.
  Layout JSON: `{"v":1,"controls":[{"id","x","y","size"}]}`; saved layouts are merged with the
  defaults by id so app updates can add new controls.
- **Touch handling** (`TouchOverlayView.kt`): multi-touch; each pointer is bound to one control
  (hit radius for buttons is `max(1.4·r, 30 dp)`, stick uses its base radius). Stick travel is
  `0.62·r`, dead zone 0.16; axes are written as `[-1,1]`, y positive down. Buttons set/clear the
  matching bit. All touches are consumed while the overlay is visible, so taps cannot reach the
  game canvas by accident. `updateStick()` calls `invalidate()` so the drawn knob follows every
  `ACTION_MOVE` (it used to stay at the `ACTION_DOWN` position even though the game received the
  axis values correctly). Idle fade: after 2.6 s without touch the overlay draws at 60 % alpha;
  the next touch snaps it back. Fade can be disabled in settings.
- **Editor** (`TouchLayoutEditorActivity.kt`): same view in `editMode`; drag a control to move
  (clamped to the screen), tap to select, `− Smaller / + Bigger` change size by 0.01 (0.05–0.6),
  `Reset`, `Left-handed`, `Done`. The layout is saved in `onPause` as well.
- **Physical controller** (`GameActivity.dispatchKeyEvent` / `dispatchGenericMotionEvent`):
  `KEYCODE_BUTTON_A/B/X/Y` → 0–3, `L1/R1` → 4/5 (Fairy/Jump), `L2/R2` → 6/7,
  `SELECT/START` → 8/9, `THUMBL/THUMBR` → 10/11, d-pad → 12–15 and it also drives the stick,
  `MODE` → 16; analog `AXIS_X/AXIS_Y` (plus `AXIS_HAT_X/Y`) drive the stick. D-pad key events are
  only intercepted when they come from a gamepad/joystick source, so a physical keyboard's arrow
  keys still reach the WebView. The hardware state is kept separate in `InputState` and merged
  with touch (buttons OR; touch stick wins while non-zero).
- **Keyboard**: not intercepted; WebView's keyboard plugin handles the game's defaults (WASD,
  Space, E, J, K, L, Q, Enter, Tab). Works with a Bluetooth keyboard.

## Launcher and saves

- `MainActivity` builds its UI in code (no XML layouts): a night-brown gradient, Pixelify Sans
  headings, amber primary buttons, cards for saves and settings — the same shape as
  CelesteAndroid's launcher. Welcome screen: guidance chips, **Select game files** (folder),
  links for a single `assets.dat` or a `.zip`. Ready screen: icon from the imported game
  (`www/icons/icon-256.png`, which ships in the user's copy) or the app icon, **PLAY**, **Your
  saves** card, **Settings** card.
- **Save import** (`SaveManager.importFromTree`): picks a folder tree (e.g. the PC's
  `IsleOfReveries` copied to `Download/PC-saves`), finds `.json` files up to two folders deep, and
  copies them to `files/saves/IsleOfReveries/` (overwriting same names, unsafe characters
  replaced). **Save export** writes every file in the save folder to the picked tree root
  (reusing an existing document with `"wt"` so names don't get `(1)` suffixes).
- **Game files** dialog: re-import or remove the imported game files (saves are kept).
- **Backup**: `res/xml/backup_rules.xml` excludes `game/` and `import/` from Android cloud backup
  but keeps `saves/` and preferences — the same trade-off as CelesteAndroid.
- **Uninstall** removes private storage (saves included); export first.

## Launcher shortcuts, game category and language

- **Game classification:** `AndroidManifest.xml` declares `android:isGame="true"` and
  `android:appCategory="game"` on `<application>` (matching CelesteAndroid), so Android launchers
  list the app as a game. `MainActivity` uses `launchMode="singleTop"` so shortcut intents reach
  `onNewIntent` instead of stacking launchers.
- **Long-press shortcut:** `MainActivity.publishShortcuts()` registers one dynamic shortcut via
  `ShortcutManager.setDynamicShortcuts`: `settings` (short “Settings”, long “Launcher settings”);
  its label comes from string resources, so it follows the system language. (There is no separate
  “Play” shortcut: tapping the icon opens the launcher, whose **PLAY** button starts the game; an
  earlier build had one and it was removed at the user's request.) The intent targets
  `MainActivity` with `FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_CLEAR_TOP` and the action
  `org.isleofreveries.android.SETTINGS`; it opens the launcher even when **Start directly** is on
  and scrolls to the settings card (`pendingSettings` in `onCreate` plus the `ACTION_SETTINGS`
  marker consumed by `maybeStartDirect()`; `onNewIntent` handles the shortcut when the launcher is
  already open, and the marker is cleared so the next icon tap starts the game directly again).
- **Language:** all app UI strings live in `res/values/strings.xml` (English default) and
  `res/values-zh/strings.xml` (Simplified Chinese). Android picks `values-zh` for a Chinese system
  locale (or per-app language) and falls back to English otherwise; there is no in-app language
  picker. Covered: `MainActivity` (pick screen, ready screen, settings, dialogs, toasts, progress,
  import errors), `GameActivity` (loading, exit dialog, fatal errors),
  `TouchLayoutEditorActivity`, `GameInstaller` / `SaveManager` progress and error text, and the
  shortcut labels. `C3ab` is a plain parser without a `Context`, so its few English exceptions are
  translated in `MainActivity.localizeError()` when the locale is Chinese. `Ui.label()` falls back
  from Pixelify Sans (Latin glyphs only) to the system `sans-serif` font when the text contains CJK
  characters, so the English wordmark keeps the pixel font while Chinese controls render cleanly.

## Community Simplified Chinese patch (optional)

The patch [ZzySlhbcf/IsleOfReveriesHan](https://github.com/ZzySlhbcf/IsleOfReveriesHan) replaces
only `www/assets.dat` on the PC install. Its bundle is built from the **Windows** export
(`windows-webview2`) and adds: 24 `cnfont_*.webp` glyph sheets and matching `data.json` edits,
28 redrawn images with baked-in Chinese text, and a display-layer translation hook appended to
`scripts/c3runtime.js` (dictionary lookup in `SpriteFontText.SetText`, charset/cell extension in
`C3.Plugins.Spritefont2.Type.UpdateSettings`). Because the app imports whatever `assets.dat` the
user picks and the server rewrites the export type, importing the patched bundle works unchanged:

- the Kotlin and Python unpackers both read the patched bundle (827 files, 74 MB);
- the hook runs in the runtime worker (`self.__isleCNPatched === true`) and translates strings;
- verified in Chromium with real PC saves: the load-choice screen shows “朝圣者圣殿”, the EQUIP
  panel shows “装备 / 朝圣者之剑” (`docs/media/zh-load.png`, `docs/media/zh-equip.png`);
- the patch's own bundled title/slot labels (LOAD / NEW / BACK) stay English — that is how the
  patch is.

The patched bundle is third-party and not redistributed here. The app never validates hashes, so
any repacked `c3ab` bundle containing the required runtime files is accepted.

## Security / legal

- No game data is in the repo or APK. The importer only accepts a bundle that parses as `c3ab`
  and contains the expected entry files; extraction rejects path traversal.
- The game is served only to `127.0.0.1` behind a random per-session path token; the WebView has
  file/content access disabled and mixed content blocked. Cleartext traffic is enabled only for
  that loopback server (Android blocks cleartext by default).
- The original game files are never modified; the shim lives in the app's assets and is injected
  into `index.html` in memory.

## Known limitations

- **Device verification:** installed and run on an AYN Odin 3 Portal (Android 15): launcher,
  PLAY, WebView loading the loopback server, title screen, save-slot screen, and tens of minutes of
  play at ~60 fps (user report). On-device fixes: apply immersive mode only after `setContentView`
  (calling `window.insetsController` earlier threw an NPE on Android 15), declare the `INTERNET`
  permission (needed even for a 127.0.0.1 socket), and give the wordmark explicit WRAP
  `LayoutParams` (the default MATCH_PARENT in a vertical LinearLayout clipped it to "ISLE").
  Still not exercised from the UI: SAF import/export, layout editor, hardware gamepad, big
  in-game save write, multiplayer, audio measurements.
- **Windows vs Linux bundles:** identical except `exportType` in `scripts/main.js`, rewritten on
  the fly. The Windows-built Chinese patch bundle is verified in Chromium; the official English
  Windows bundle was not tested separately.
- Steam features are stubbed (achievements, overlay, Cloud, leaderboards). The game does not
  require them. Multiplayer state is still saved to `MultiplayerState.json` (local file).
- The game is 16:9; non-16:9 screens get letterbox bars. There is no crop/widescreen patch.
- The touch overlay's idle fade dims the controls to ~60 % after ~2.6 s; they come back on touch
  (can be disabled in settings).
- Some Android WebViews may not expose `Gamepad` or `OffscreenCanvas` WebGL in workers; the
  runtime falls back to main-thread mode automatically, and the virtual gamepad injection does not
  depend on native Gamepad support.
- A physical controller that only emits unusual key codes may need remapping; touch and keyboard
  remain available.
- `MainActivity` is the only launcher screen; the app UI has no language picker — it follows the
  device language (Chinese → `values-zh`, everything else → English). The game's own language
  setting is in `settings.json` and works as on the PC; for Chinese game text import the patched
  bundle described above.
