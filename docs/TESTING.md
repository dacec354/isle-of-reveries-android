# Testing and verification

This page records what was verified, how, and what was **not** verified.

## Summary

| Layer | How it was verified | Result |
|---|---|---|
| `assets.dat` format + extractor | Python reference and the Kotlin `C3ab.kt` run on a JVM against the real Steam file | 801 files, 74,089,733 bytes; Kotlin output byte-identical to Python (`diff -rq` clean) |
| Loopback server + shim injection + AndroidHost bridge contract | Real `GameHttpServer.kt` compiled on a JVM, serving the unpacked export, WebView shim files and a mocked `AndroidHost` in Chromium via Playwright | 5 shim scripts return 200; `C3ShimFS.backend = "AndroidHost"`; bridge polling; Start→A navigation enters the new-game intro; `SystemLoad.json` written through the mock bridge (screenshot `.ref/ior-jvm/shots/`) |
| Full runtime with the real game (desktop Chromium) | Unpacked export + `web-shim/` served locally; virtual gamepad and synthetic keyboard; real PC saves seeded | Title screen → save slots → LOAD → MANUAL → **loaded a 1,356,619-character PC save** → in-game world with HUD; left stick movement, Jump and Start (EQUIP) work; real `settings.json` write round-trip; new-game intro works without saves. Screenshots: `docs/media/`, logs/shots in `.ref/reveries-test/shots/` |
| APK build | `./scripts/build.sh assembleDebug` (online and offline) + `aapt2` / `zipinfo` checks | `app/build/outputs/apk/debug/app-debug.apk` (~920 KB); package `org.isleofreveries.android`, versionName 1.0.0, minSdk 26, target/compile 35, label "Isle of Reveries"; manifest has the three activities; APK assets contain `wrapper.js`, `fs.js`, `steam.js`, `input.js`, `android-bridge.js` |
| Windows-built bundle (community Chinese patch) | Downloaded `www/assets.dat` from [ZzySlhbcf/IsleOfReveriesHan](https://github.com/ZzySlhbcf/IsleOfReveriesHan) (md5 `ca53b9…`, 75,169,868 bytes); extracted with both parsers; served by `GameHttpServer` (with the `windows-webview2` → `linux-cef` rewrite) + `web-shim/` + mock `AndroidHost` in Chromium; real PC saves seeded | 827 files, 74 MB; Kotlin and Python output identical; runtime hook runs (`__isleCNPatched` true) and translates; load-choice screen shows “朝圣者圣殿”, EQUIP shows “装备 / 朝圣者之剑” (`docs/media/zh-load.png`, `zh-equip.png`); real save loads into the world. Some baked-in menu labels (LOAD / NEW / BACK) stay English, as in the patch itself |
| On-device (AYN Odin 3 Portal, Android 15) | `adb install`, APK launched, game files + saves seeded via `run-as`, synthetic touches/paths, screenshots + logcat | Launcher (English `docs/media/device-launcher.png`, Chinese `device-launcher-zh.png`) and PLAY → WebView → title → save-slot screen (`device-gameplay.png`); game played for tens of minutes at ~60 fps (user report). Chinese Windows-built bundle (827 files) seeded and played on device with Chinese load/EQUIP screens. Launcher + shortcut labels follow system language (zh-CN → Chinese, en-US app locale → English, then restored); the `settings` dynamic shortcut present with localized label and correct intent (the Play shortcut was removed at the user's request); **Start directly** verified on cold start and warm icon reopen; `aapt2` confirms `isGame=true`, `appCategory=game`; stick knob follows the finger (`device-stick.png`); 60 % idle fade visible (`device-overlay-faded.png`). Fixed on-device bugs: immersive NPE before `setContentView`, missing `INTERNET`, wordmark clipped to "ISLE", hard-coded English launcher, stale stick knob, Start directly ignored on warm launcher reopen, in-game Quit/Exit freezing on a dark frame (window.close is a no-op in WebView) and, once that was fixed, revealing the launcher/settings page when the game had been started from the launcher. Not exercised from the UI: SAF import/export, layout editor, hardware gamepad, big save write, multiplayer, launcher game-grouping (the long-press popup itself was confirmed by the user on the Odin launcher) |

## 1. Bundle parser

Reference (desktop):

```bash
python3 isle-of-reveries-android/scripts/extract-assets.py \
  "$HOME/.local/share/Steam/steamapps/common/Isle of Reveries/www/assets.dat" /tmp/check-www
# Extracted 801 files (70.7 MB) to /tmp/check-www
```

Kotlin `C3ab.kt` was compiled for the JVM with the Kotlin 2.0.21 compiler from the Gradle cache and
run against the same file:

```
extracted=801 bytes=74089733 lastPct=1000
diff -rq .ref/ior-jvm/extracted .ref/reveries-www   # no differences
```

## 2. Kotlin loopback server + shim + mock AndroidHost in Chromium

The pure-JVM classes `C3ab.kt` and `GameHttpServer.kt` were compiled outside Android and started
against `.ref/reveries-www` with the repository's `web-shim/` folder as the asset provider
(`Harness.kt` in `.ref/ior-jvm/`). `test_server.py` injects a JS mock of `AndroidHost` that
implements the same JSON contract as the Kotlin bridge (in-memory files, `inputState`) and drives
input by setting the mock state, which exercises `android-bridge.js` → `C3VirtualGamepad` → the
game's gamepad plugin exactly like the native overlay does.

Observed:

- injected script tags: `__ior/wrapper.js`, `__ior/fs.js`, `__ior/steam.js`, `__ior/input.js`,
  `__ior/android-bridge.js` — all served with 200 (then `scripts/modernjscheck.js`,
  `scripts/supportcheck.js`, `scripts/main.js`);
- `window.__C3_SHIM_PRESENT__ === true`, `window.C3ShimFS.backend === "AndroidHost"`,
  `window.C3AndroidBridge.running === true`;
- `navigator.getGamepads()` exposes the virtual pad (`Virtual Gamepad (Isle of Reveries)`);
- pressing Start (bit 9) then A (bit 0) via `AndroidHost.inputState()` moved the game from the
  loading/title flow into the new-game intro dialogue (screenshots in `.ref/ior-jvm/shots/`);
- the game wrote `IsleOfReveries/SystemLoad.json` through `AndroidHost.fsWrite`;
- only expected noise: 404 for `icons/icon-512.png` (not present in the bundle) and the game's
  JSON parse error while reading the empty `SystemLoad.json` (same on a fresh PC install).

## 3. Full game verification in Chromium (runtime research)

Done by the runtime subagent with the unpacked export served by a Python server, `web-shim/`
injected, and **real PC saves** copied from `~/Documents/IsleOfReveries` into the test seed
(never written back to the PC folder):

- Title screen after ~14–16 s under SwiftShader (software WebGL); ~3 s from LOAD to world.
- Virtual gamepad: Start opens the slot/file selection; A selects; left stick moves the character;
  Jump jumps; Start opens the EQUIP inventory.
- **Real save load**: reads `IsleOfReveries/Slot1_Demo18_Manual.json` (1,356,619 characters,
  `isOk:true`) and loads the world with the player's items/HUD; subsequent `settings.json`
  writes return `isOk:true`.
- Fresh run without saves: `read SystemLoad` → `isOk:false` → writes empty file; no settings
  read; reaches title and a new game can be started (long intro dialogue).
- Synthetic keyboard works too (Enter/E) but needs `which`/`keyCode` defined on the event.
- Menu timing: inputs are ignored during fade/loading; wait 1–2 s after the title appears and
  2–4 s between Start and A when scripting tests.

Screenshots used in the README are from this run (`docs/media/title.png`, `slots.png`,
`gameplay.png`, `pause.png`). The test scripts, 128 screenshots and logs are in
`.ref/reveries-test/` in the authoring workspace (not part of this repository). Protocol details:
[docs/runtime-notes.md](runtime-notes.md).

## 4. APK build

```bash
cd isle-of-reveries-android
./scripts/build.sh assembleDebug            # BUILD SUCCESSFUL, APK: app/build/outputs/apk/debug/app-debug.apk
./scripts/build.sh clean assembleDebug --offline  # BUILD SUCCESSFUL from cache (~21 s)
aapt2 dump badging app/build/outputs/apk/debug/app-debug.apk
# package: name='org.isleofreveries.android' versionCode='1' versionName='1.0.0'
# minSdkVersion:'26' targetSdkVersion:'35' application-label:'Isle of Reveries'
# launchable-activity: org.isleofreveries.android.MainActivity
```

APK contents checked with `unzip -l`: `assets/wrapper.js`, `assets/fs.js`, `assets/steam.js`,
`assets/input.js`, `assets/android-bridge.js`, `res/font/pixelify.ttf`,
`res/xml/backup_rules.xml`. No game files are included.

## 5. Windows-built bundle and the Simplified Chinese patch

The Windows Steam export differs from the Linux one only in `scripts/main.js`
(`exportType:"windows-webview2"` vs `"linux-cef"`). The optional community Chinese patch is built
from the Windows bundle. Tested on its `www/assets.dat`:

- our Python reference unpacker and the Kotlin `C3ab.kt` both extract **827 files / 74 MB** and
  produce identical trees (`diff -rq` clean), including 24 added `images/cnfont_*.webp` sheets;
- served through `GameHttpServer` with the export-type rewrite, the shim loads normally
  (`fsBackend = AndroidHost`, `__isleCNPatched = true` in the runtime worker); the hook translates
  strings (`Timelocked Villa` → `时锁别墅`, `Garden of Ambition` → `野心花园`, …) and the patched
  images/fonts are served (verified by md5 over HTTP);
- with the real PC save seeded, the flow title → Start → A → A → A loads the save: the load-choice
  screen shows “朝圣者圣殿” and the in-game EQUIP panel shows “装备” and “朝圣者之剑”
  (`docs/media/zh-load.png`, `docs/media/zh-equip.png`); movement and input still work;
- the patch's own title/slot labels (LOAD / NEW / BACK) remain English in patched images; that is
  how the patch ships.

The official English **Windows** bundle was not tested separately (same export type and layout).

## 6. On-device verification (AYN Odin 3 Portal, Android 15, serial 139e879a)

- APK installed with `adb install -r`; game files (801 files, 72 MB; later replaced by the
  827-file Chinese bundle) and the user's PC saves seeded into private storage via `run-as`
  (debug build).
- Launcher screenshot: `docs/media/device-launcher.png` (English, "4 saves · 2.9 MB"; Chinese
  version in `docs/media/device-launcher-zh.png`). Gameplay screenshot:
  `docs/media/device-gameplay.png` (title → save-slot screen, over the Odin's own performance
  overlay: 58 FPS in that frame).
- Bugs found and fixed on device:
  1. `GameActivity.applyImmersive()` called `window.insetsController` before `setContentView` →
     `NullPointerException` from `PhoneWindow.getInsetsController` on Android 15 (app crashed when
     PLAY was tapped). Fixed by calling it after `setContentView` via
     `window.decorView.windowInsetsController`.
  2. Missing `<uses-permission android:name="android.permission.INTERNET"/>` → loopback socket
     failed with `EPERM`. Added.
  3. Ready screen wordmark showed only "ISLE": a TextView added to a vertical LinearLayout gets
     MATCH_PARENT width by default, so it wrapped at the subtitle's width and clipped. Explicit
     WRAP LayoutParams fixed it.
  4. **Start directly** did not take effect when reopening the app from the launcher icon while
     `MainActivity` was still alive: Android only brought the task to the front (no new intent),
     and the check lived in `onCreate`. Moved to `maybeStartDirect()` in `onResume()`; the
     Settings/quit-to-launcher markers are consumed after showing the launcher once, and internal
     screens (editor, SAF pickers) set `skipDirectOnce`. Interactively verified with
     `start_direct=true`: force-stop + icon → `GameActivity`; Settings shortcut → `MainActivity`;
     Home + icon → `GameActivity`; `--ez skip_direct true` → `MainActivity`; Home + icon →
     `GameActivity`.
- Played for tens of minutes at roughly 60 fps (user report); audio and touch input are working in
  play.

### Launcher language (zh-CN system → English override → restored)

The Odin's system locale is `zh-Hans-CN`, so the launcher opened in Simplified Chinese: pick
screen / ready screen, save count “4 个存档 · 2.9 MB”, settings switches, buttons and dialogs all
from `values-zh`; the wordmark stays in Pixelify Sans while Chinese text uses the system font
(`docs/media/device-launcher-zh.png`). To exercise the other branch without changing the system
language:

```
adb shell cmd locale set-app-locales org.isleofreveries.android --user 0 --locales en-US
adb shell am force-stop org.isleofreveries.android
adb shell am start -n org.isleofreveries.android/.MainActivity
# screenshot: English launcher + English shortcut labels
adb shell cmd locale set-app-locales org.isleofreveries.android --user 0   # clear override
```

Result: English UI and `Play / Settings` shortcut labels under `en-US`, then Chinese again once the
override was cleared (`get-app-locales` → `[]`). No in-app language switch exists.

### Launcher shortcuts and game category

- `adb shell cmd shortcut get-shortcuts --user 0 org.isleofreveries.android` lists the dynamic
  shortcut `settings` (“设置” / “启动器设置”, action `org.isleofreveries.android.SETTINGS`, targeting
  `MainActivity`); after the en-US switch the labels became “Settings” / “Launcher settings”.
- `am start -n org.isleofreveries.android/.MainActivity -a org.isleofreveries.android.SETTINGS` →
  `topResumedActivity = MainActivity`, screenshot scrolled to the settings card
  (`docs/media/device-settings-shortcut-zh.png`).
- An earlier build also published a `play` shortcut. The user checked the long-press menu on the
  Odin launcher: it showed **设置** and **开始游戏**. Since tapping the icon already opens the
  launcher, they asked to drop **开始游戏**; it was removed from `publishShortcuts()` (and
  `ACTION_PLAY`/its strings). `setDynamicShortcuts` replaces the set, so the next launch drops it.
- `aapt2 dump xmltree ... --file AndroidManifest.xml` shows `isGame=true`, `appCategory=0`
  (`CATEGORY_GAME`), `launchMode=1`; `aapt2 dump badging` prints `application-isGame`.

### Joystick knob and idle fade

With the title screen showing, `adb shell input motionevent DOWN 288 756` (stick centre),
`MOVE 388 756` → the drawn knob is at the right edge of the stick; `MOVE 288 656` → the knob is
at the top (`docs/media/device-stick.png`). Before the fix, the knob stayed at the DOWN position
because `TouchOverlayView.updateStick()` never called `invalidate()`; the game still received the
axis values, which is why control worked while the knob did not. After releasing, tapping an empty
spot restores full opacity and 6 s later the overlay is at 60 % alpha
(`docs/media/device-overlay-faded.png`).

### In-game Quit/Exit (the game's own menu)

Construct's Browser *Close* action ends in `window.close()` (`scripts/main.js` `_OnClose`).
Android WebView ignores `window.close()` for a page that was not opened by script, which left the
game frozen on its darkened last frame. Fix: `android-bridge.js` overrides `window.close` with
`AndroidHost.exitApp()`; `AndroidHost.exitApp()` calls `AppTask.finishAndRemoveTask()` on the
app's task (from `ActivityManager.getAppTasks()`, matched by `activity.taskId`). Using
`Activity.finishAndRemoveTask()` only removed the task when called on its root: when the game was
started from the launcher (`MainActivity` below `GameActivity`), it finished the game and revealed
the launcher/settings page, leaving an empty task in recents; `AppTask.finishAndRemoveTask()`
closes every activity in the task and removes it from recents.

- Chromium: a stub `AndroidHost.exitApp` + `android-bridge.js` makes `window.close()` increment the
  stub once and keeps the page open; without `AndroidHost` the original `window.close` is left alone.
- Odin (debug WebView): forwarded the WebView devtools socket
  (`adb forward tcp:9222 localabstract:webview_devtools_remote_<pid>`) and sent
  `Runtime.evaluate("window.close()")` over CDP to the game page, for both launch paths:
  - **Start directly from the icon**: `GameActivity` is the task root; afterwards no
    `org.isleofreveries.android` activity/task appeared in `dumpsys activity activities`, the
    top resumed activity was the home launcher, and the app was not in visible recents.
  - **Launcher (Settings shortcut) → PLAY**: `MainActivity` sat below `GameActivity` in the same
    task; after `window.close()` both activities were gone, the top activity was the home
    launcher and `org.isleofreveries.android` was absent from the visible recents.
  This is the same `window.close()` the game's own Quit/Exit triggers; the menu item itself was
  not re-tapped after the fix.

### Release build installed over debug

`./scripts/build-release.sh` (assembleRelease + zipalign + apksigner with the workspace debug
keystore) produced `app-release.apk` (751,425 bytes, 734 KB). `adb install -r` over the installed
debug build succeeded because the signer is the same; `dumpsys package` then reported
`flags=[ HAS_CODE ALLOW_CLEAR_USER_DATA ALLOW_BACKUP ]` and `pkgFlags` likewise — no
`DEBUGGABLE` — and the manifest has no `android:debuggable` attribute. The launcher still showed
the 4 saves (2.9 MB) and the previous settings (Start directly on, on-screen controls off), so the
in-place upgrade kept the imported game files and saves. While the app was running, no
`webview_devtools_remote_<pid>` socket existed (`/proc/net/unix`), i.e. WebView remote debugging
is off in release.

### Chinese game bundle on device

The user's patched `www/assets.dat` (from `ZzySlhbcf/IsleOfReveriesHan`, 75,169,868 bytes) was
imported/seeded as 827 files and played on the Odin: title, save slots, load choice and EQUIP show
the Chinese patch (e.g. “朝圣者圣殿”, “装备”, “朝圣者之剑”); touch taps reach the game; saves are
kept. The launcher itself is Chinese because the system language is Chinese.

## Not tested / known gaps

- **Official English Windows bundle**: not tested separately; the Windows-built Chinese patch
  bundle was (see §5).
- **Launcher icon long-press popup**: the user confirmed on the Odin launcher that the popup shows
  the **设置** shortcut (and **开始游戏** before the Play shortcut was removed). The launcher's
  game-category grouping was not visually verified; `isGame`/`appCategory` were checked in the
  built manifest with `aapt2`.
- **On-device UI still not exercised from the UI**: SAF import/export pickers, the layout editor,
  the back dialog and hardware-controller forwarding have only been compiled and reviewed; the
  device runs during testing were seeded with `run-as`. `adb logcat -s IORLauncher IORGame IORHost
  IORWeb` shows app + WebView logs, and debug builds support `chrome://inspect`.
- **Big in-game save write**: the browser harness observed `settings.json` and
  `SystemLoad.json` writes and a 1.35 MB save **read**, but did not trigger the game's own
  `<Slot>_Manual.json` / `_Auto.json` **write** (it happens at a save point). The write path is
  the same `fsWrite` used for `settings.json`, and `AndroidHost` writes atomically via
  `File.writeText`; check the save folder after playing on device.
- **Audio / performance**: the game was played on the Odin for tens of minutes at roughly 60 fps
  (user report); audio was audible, but latency/quality were not measured, and thermals were not
  profiled. Desktop tests used SwiftShader.
- **Physical controller index**: the virtual pad is index 0 and overrides
  `navigator.getGamepads()`; hardware controllers are instead merged on the Android side into
  `InputState`, so the game's `GamepadIndex_1` setting should stay 0 (default).
- **Multiplayer** (`wss://multiplayer.construct.net`) was not tested; it may need network access.
- `list-content`, `create-folder`, `delete-file`, `copy-file`, `move-file`, binary files and
  picker wrapper messages were implemented in the shim/bridge but the game did not call them in the
  tested flows.
- `SELECT` and `Esc`/menu navigation were not fully mapped (Start = EQUIP inventory; Select's
  panel is unconfirmed).
