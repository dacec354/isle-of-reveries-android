# isle-of-reveries-android

**Isle of Reveries running on Android from your own PC copy — no emulator, no browser.**

Pick your game files once and play: the Steam/PC export is unpacked on the device and served to a
WebView through a small local server, with a JavaScript compatibility layer that stands in for the
desktop wrapper, on-screen touch controls (plus a drag-and-drop layout editor), and PC save
import/export. Modelled after [BelmanteGu/CelesteAndroid](https://github.com/BelmanteGu/CelesteAndroid):
a launcher that imports your legitimately owned PC game, a native Android host, touch controls and
save transfer — no game files are included in this repository or in the APK.

> **Unofficial project.** Not affiliated with or endorsed by **desertcucco**, the developer and
> publisher of Isle of Reveries (Steam app 3100970). The game and all its assets remain theirs. You
> need your own copy of the game; the app only reads the `www/assets.dat` file from it.

**Download:** prebuilt APKs are published in
[Releases](https://github.com/dacec354/isle-of-reveries-android/releases). No game files are
included — import your own copy as described below.

---

## Features

| | |
|---|---|
| 🚀 **Native host, no emulation** | Kotlin Android app (zero third-party dependencies) with a `WebView` and a loopback HTTP server. The Construct 3 web export runs exactly as it was authored, in WebView. |
| 🧩 **Desktop-wrapper shim** | The Steam build talks to a CEF shell through a tiny wrapper-extension protocol. `web-shim/` implements that protocol in JavaScript: FileSystem saves, a Steam stub, and a virtual gamepad. The original game files are never modified. |
| 📦 **Simple launcher** | Select your game files once (game folder, `www/assets.dat`, or a `.zip`) and tap **PLAY**. Import progress is shown while the 801 files are unpacked to private storage. |
| 💾 **Your saves** | Saves are six JSON files in `IsleOfReveries/` on the PC. **Import PC saves** copies them from a folder you pick; **Export saves** writes them to a folder you can copy back to `Documents/IsleOfReveries` on your PC. Verified with a real PC save. |
| 🎮 **Touch controls** | Left stick + A / B / X / Y, FAIRY, JUMP, SELECT and START — the game's own gamepad actions. Controls fade when idle, can be mirrored for left-handed play, and are fully editable (drag to move, resize, reset). Physical controllers are merged in too. |
| ⌨️ **Keyboard** | The game's own keyboard mapping (movement keys, Space = Jump, E/J/K/L, Q, Enter, Tab) works if you connect a keyboard. |
| 🔒 **Your files stay yours** | The original PC files are never modified and no game data is redistributed; everything lives in the app's private storage. Backup excludes the ~74 MB of imported game files and keeps your saves. |
| ⚙️ **Settings** | Start directly (skip the launcher), on-screen controls, fade while idle, left-handed, layout editor, and game-file management (re-import / remove). |
| 🌏 **Chinese / English UI** | The launcher, dialogs, layout editor, game loading/exit prompts and long-press shortcut labels follow the device language: **Simplified Chinese when the system is Chinese, English otherwise**. (The game's own Chinese text comes from a patched game bundle — see [Chinese localization](#chinese-localization-how-it-works).) |
| 🖱️ **Launcher shortcut + game category** | Long-press the app icon for **Settings** (opens the launcher scrolled to the settings card), like CelesteAndroid; tapping the icon opens the launcher and its **PLAY** button starts the game. The manifest sets `android:isGame="true"` and `android:appCategory="game"`, so Android launchers classify the app as a game. |

## Screenshots

Screenshots of the user's own copy of the game running through this project's shim and Kotlin
loopback server (desktop Chromium harness; see [docs/TESTING.md](docs/TESTING.md)).

| Title | In game (imported PC save) |
|:---:|:---:|
| <img src="docs/media/title.png" width="420" alt="Title screen"> | <img src="docs/media/gameplay.png" width="420" alt="In-game dungeon"> |
| **Save slots** | **Pause / Equip menu** |
| <img src="docs/media/slots.png" width="420" alt="Save slots"> | <img src="docs/media/pause.png" width="420" alt="Pause menu"> |
| **Chinese patch — load choice** | **Chinese patch — EQUIP** |
| <img src="docs/media/zh-load.png" width="420" alt="Chinese load choice"> | <img src="docs/media/zh-equip.png" width="420" alt="Chinese equip panel"> |
| **Launcher on the Odin 3 Portal** | **Running on the Odin 3 Portal** |
| <img src="docs/media/device-launcher.png" width="420" alt="Launcher on device"> | <img src="docs/media/device-gameplay.png" width="420" alt="Game on device"> |
| **Launcher in Chinese (system language: zh-CN)** | **"Settings" shortcut (launcher scrolled to settings)** |
| <img src="docs/media/device-launcher-zh.png" width="420" alt="Chinese launcher on device"> | <img src="docs/media/device-settings-shortcut-zh.png" width="420" alt="Settings shortcut on device"> |
| **Stick knob follows the finger (device)** | **Idle fade at 60 % (device)** |
| <img src="docs/media/device-stick.png" width="420" alt="Stick dragged on device"> | <img src="docs/media/device-overlay-faded.png" width="420" alt="Faded touch controls on device"> |

## Requirements

| | |
|---|---|
| **Device** | Android 8.0+ (API 26), any ABI supported by the system WebView (ARM64 phone/handheld, emulator, x86_64). Tested build targets the AYN Odin 3 Portal (Android 15, 16:9 landscape). |
| **Game** | Your own **PC (Steam) copy of Isle of Reveries — the Windows or the Linux build**; the importer only needs `www/assets.dat` (~71 MB), which both platform depots ship. The **Linux** Steam build (26020230) is verified on device; the **Windows** build is a `windows-webview2` Construct export whose only difference is one string in `scripts/main.js`, which the server rewrites to `linux-cef` on the fly — verified in Chromium with a Windows-built bundle (the community Chinese patch, see below). |
| **Storage** | ~74 MB for the unpacked game + your saves. Importing peaks at roughly 220 MB (old + new copy + the copy of `assets.dat`), which is cleaned up afterwards. |
| **Input** | On-screen touch controls, a physical controller, or a keyboard. |

## Installing and importing the game

1. Build or download `app-debug.apk` (see [Building](#building)).
2. On your PC (Windows or Linux Steam), find the game folder: **Steam → Library → right-click Isle of
   Reveries → Manage → Browse local files**. The file you need is `www/assets.dat` (`Isle of
   Reveries/www/assets.dat` on both the Windows and the Linux build). You can copy just that file,
   or the whole `Isle of Reveries` folder, or a zip of it, to your phone (for example to
   `Download/IsleOfReveries/`).
   - The importer checks the bundle itself (magic `c3ab` + the required runtime files) instead of a
     fixed game build number, so it accepts both platform builds. If a future game update changes
     the bundle format it fails cleanly with "This file is not an Isle of Reveries assets.dat".
   - Tested copy: Steam Linux build **26020230**; the Windows depot is the same Construct 3
     desktop export (`Isle_of_Reveries.exe` + `www/assets.dat`) and the community translation
     patches replace the same `www/assets.dat` on Windows, so it is expected to work — see
     [Limitations](#limitations--notes).
3. Install the APK and open **Isle of Reveries**. Tap **Select game files**:
   - **folder picker** (recommended): pick the folder containing `www/assets.dat`
     (e.g. `Download/IsleOfReveries`); the app looks for `assets.dat` up to 3 folders deep;
   - **or pick www/assets.dat**: choose the file directly;
   - **or import a .zip**: choose a zip that contains `www/assets.dat`.
4. Wait a few seconds while the bundle is validated and unpacked to private storage, then tap
   **PLAY**. Turn on **Start directly** if you want the launcher skipped next time.

The app is just a launcher: you can remove the imported game files again from **Game files**, and
your saves are kept.

**Which language will the app speak?** The launcher and all its dialogs follow the device
language — Chinese when the system is set to Chinese, English otherwise (no switch to toggle).
**The game's own language is separate:** it comes from the game bundle you import. For Chinese in
the game itself you import a patched `www/assets.dat`; see the next section.

### Chinese localization: how it works

**Short answer: yes — Chinese in the game comes from importing a `www/assets.dat` that has already
been processed by the community Chinese patch.** The app contains no game translation of its own;
the game's text, Chinese font sheets and redrawn images all live inside that bundle. Import the
patched file exactly like the original game file (folder / `www/assets.dat` / `.zip`) and the
game runs in Simplified Chinese. Nothing else needs to be enabled or repacked, and you can switch
back to English at any time by importing your original Steam `www/assets.dat` again.

The fan-made patch is
[ZzySlhbcf/IsleOfReveriesHan](https://github.com/ZzySlhbcf/IsleOfReveriesHan) (also announced in
its Steam guide). Its PC installer simply replaces `www/assets.dat` with a patched bundle
(Chinese fonts/sheets + a display-layer translation hook). **That works here too**, because this
app imports exactly that file and never checks a hash:

1. Get the patched `www/assets.dat` from the patch's repository/release (it is built from the
   Windows Steam build, so its `scripts/main.js` says `windows-webview2`).
2. Copy it to the phone (e.g. `Download/IsleOfReveriesHan/www/assets.dat`).
3. In the app use **Game files → Re-import game files** or **Select game files** and pick the
   patched `www/assets.dat` (or the folder/zip that contains it). It replaces the imported game
   files; your saves are kept. You can also replace `www/assets.dat` in the game folder on your
   PC before importing.
4. Start the game — the app rewrites the export type at serve time, the patch's runtime hook runs
   in the game worker and translates dialogue, items, load-slot details and many images.

The bundle must match the game version the patch supports (currently Steam Build **26020230**).
The mod itself is third-party and not included in this repository or APK — see
[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

Two separate layers of Chinese are worth keeping apart:

| Layer | Where the Chinese comes from | How to get it |
|---|---|---|
| **App UI** (launcher, dialogs, layout editor, loading/exit prompts, shortcut labels) | Built into the APK: `res/values-zh/strings.xml` | Automatic when the device language is Chinese; English otherwise |
| **Game** (dialogue, items, menus, images) | The imported `www/assets.dat` | Import the community-patched bundle as described above |

Verified with the Windows-built patched bundle (827 files, 74 MB, md5 `ca53b9…`) in the
Chromium harness with a real PC save: the load screen shows “朝圣者圣殿”, the EQUIP panel shows
“装备 / 朝圣者之剑” ([zh-load.png](docs/media/zh-load.png), [zh-equip.png](docs/media/zh-equip.png)).
The same Chinese bundle was also imported on the Odin 3 Portal (Chinese title/slot/load/EQUIP
screens on device). A few baked-in title/slot labels (e.g. LOAD / NEW / BACK, the title's START
GAME) remain English in the patch itself — that is how the patch is made.

### Saves: PC ↔ Android

The game keeps its progress in `Documents/IsleOfReveries/` on the PC:

```
settings.json
SystemLoad.json
MultiplayerState.json
Slot1_..._Auto.json      / SlotN_..._Auto.json
Slot1_..._Manual.json    / SlotN_..._Manual.json
```

On Android the same files live in the app's private storage (`files/IsleOfReveries/`).

- **Import PC saves**: copy your PC's `IsleOfReveries` folder (or the individual `.json` files) to a
  folder on the phone, then tap **Import PC saves** and pick that folder. Existing files with the
  same name are overwritten.
- **Export saves**: tap **Export saves**, pick a folder (e.g. `Download/IsleOfReveries-export`).
  Copy the files into `Documents/IsleOfReveries` on the PC.

Uninstalling the app deletes its private storage (saves included), just like the other Android
ports — use **Export saves** to keep a copy.

### Settings and touch controls

The ready screen has:

- **Start directly** — skip the launcher and open the game straight away. It also applies when
  you reopen the app from the launcher icon while the launcher is still in memory. The game's
  Back → *Quit to launcher* and the long-press **Settings** shortcut still show the launcher
  (once), so you can reach the settings; after that, tapping the icon goes straight to the game
  again.
- **On-screen controls** — show/hide the touch gamepad. Hide it when using a controller/keyboard.
- **Fade controls while idle** — the gamepad dims to ~60 % after ~2.6 s without touch.
- **Left-handed controls** — mirrors the whole layout horizontally.
- **Edit control layout** — drag any control to move it; tap to select and use **− Smaller /
  + Bigger** to resize; **Left-handed**, **Reset**, **Done**. The layout is saved in preferences and
  shared with the game.
- **Game files** — re-import or remove the imported game files.

Default touch layout: left stick for movement, **A B X Y** diamond on the right, **FAIRY** and
**JUMP** in the top corners, **SELECT** and **START** near the top centre. The buttons map to the
game's own gamepad actions:

| Touch button | Game action | Gamepad button index |
|---|---|---|
| Stick | Move | axes 0 / 1 |
| A | Confirm / interact | 0 |
| B | Game action B | 1 |
| X | Game action X | 2 |
| Y | Game action Y | 3 |
| FAIRY | Fairy | 4 |
| JUMP | Jump | 5 |
| SELECT | Select | 8 |
| START | Start (opens the EQUIP inventory in game) | 9 |

Physical controllers are forwarded into the same virtual gamepad (buttons, d-pad, left stick), and
the game's keyboard defaults (movement: WASD — or the arrow keys depending on the in-game `Keyboard_WASD` option; Space = Jump, E/J/K/L, Q, Enter, Tab) keep working with a keyboard.

## How it works

1. **Import** — `C3ab.kt` parses the Construct 3 desktop bundle (`www/assets.dat`, magic `c3ab`)
   and unpacks 801 files (~74 MB) into `filesDir/game/www`. Everything is validated first and
   extracted to a staging folder; the old install is only replaced on success.
2. **Serve** — `GameHttpServer.kt` listens on `127.0.0.1` (preferring port 39361, otherwise a free
   port) with an unguessable per-session path token, and serves the unpacked export with the right
   MIME types and Range support. It injects `web-shim/*.js` into `index.html` before `</head>` (so
   nothing on disk is patched and app updates apply immediately) and rewrites the Windows export's
   `exportType:"windows-webview2"` to `"linux-cef"` in `scripts/main.js` on the fly.
3. **Shim** — the shim implements the `linux-cef` Construct 3 wrapper protocol (Linux builds use
   it natively; Windows builds are rewritten to it by the server). `web-shim/wrapper.js` implements the
   `c3_linux_cef_sendmessage` / message-callback protocol; `fs.js` emulates the FileSystem wrapper
   extension (saves), `steam.js` answers the Steamworks plugin with `isAvailable: false` (the game
   does not require Steam to play), and `input.js` provides a virtual gamepad read through
   `navigator.getGamepads()`. `android-bridge.js` polls `window.AndroidHost.inputState()` every
   animation frame and mirrors the native controls into that virtual pad.
4. **Play** — `GameActivity.kt` is a full-screen immersive WebView (keep screen on, audio allowed
   without a gesture, hardware acceleration). `TouchOverlayView` sits above it and writes the raw
   gamepad state (`InputState`); physical controller key/motion events are merged into the same
   state. `AndroidHost.kt` is the only bridge to Android and backs the save files
   (`fsRead/fsWrite/fsCreateFolder/fsDelete/fsList/fsMove/fsCopy`). The game's own
   **Quit / Exit** menu item ends in `window.close()` (Construct's Browser *Close* action);
   `android-bridge.js` remaps that to `AndroidHost.exitApp()`, which calls
   `AppTask.finishAndRemoveTask()` on the app's task, so the whole app closes exactly like the
   desktop window would — including when the game was started from the launcher's **PLAY** button
   (e.g. after the **Settings** shortcut, where the launcher sits below the game). The Android
   Back button keeps its own dialog (*Quit to launcher* / *Keep playing*).

More detail: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) ·
[runtime protocol notes](docs/runtime-notes.md) · [testing](docs/TESTING.md).

## Building

```bash
# one-time: install JDK 21, Android SDK platform 35, build-tools 35.0.0 (see docs/BUILDING.md)
cd isle-of-reveries-android
./scripts/build.sh                       # assembleDebug → app/build/outputs/apk/debug/app-debug.apk
./scripts/build.sh clean assembleDebug --offline
./scripts/build-release.sh               # non-debuggable release APK → app/build/outputs/apk/release/app-release.apk
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Release builds turn `android:debuggable` off (and with it WebView remote debugging).
`scripts/build-release.sh` signs the release APK with the same certificate as the debug build,
so it can replace an installed debug APK in place and keep the imported game files and saves.

The repository is a plain Gradle project (AGP 8.7.3, Kotlin 2.0.21, Gradle 8.9 wrapper, minSdk 26,
compile/target SDK 35, **no third-party dependencies** — just the Android framework and Kotlin
stdlib). `scripts/build.sh` pins `JAVA_HOME`, `ANDROID_HOME` and `GRADLE_USER_HOME` to a workspace
`.toolchain/` folder so builds work without touching the rest of the machine; override them with
`JAVA_HOME_OVERRIDE` / `ANDROID_HOME_OVERRIDE` if you use a regular Android Studio setup. Full
instructions and CI notes: [docs/BUILDING.md](docs/BUILDING.md).

## Limitations / notes

- **Platform coverage (Windows vs Linux PC builds):** the app only reads `www/assets.dat`, the
  Construct 3 web export shared by the Windows and Linux Steam builds, so there is no
  Windows-only requirement. `scripts/main.js` differs between the two platform exports by one
  string (`exportType:"linux-cef"` vs `exportType:"windows-webview2"`); `GameHttpServer`
  rewrites `windows-webview2` to `linux-cef` while serving, and our shim implements the
  `linux-cef` wrapper protocol. The **Linux** build (26020230) is verified on a real Odin; the
  **Windows** export path is verified in Chromium with the Windows-built bundle from the
  community Chinese patch. The official English Windows bundle was not tested separately, but it
  uses the same export type and file layout; if a future game update changes the bundle format the
  importer rejects it cleanly ("not an Isle of Reveries assets.dat").
- **Device verification (Odin 3 Portal, Android 15):** the launcher
  (`docs/media/device-launcher.png`, Chinese `docs/media/device-launcher-zh.png`), PLAY → WebView →
  title screen → save-slot screen (`docs/media/device-gameplay.png`) were verified on the device,
  and the game was played for tens of minutes at ~60 fps (user report). The launcher and shortcut
  labels follow the system language (zh-CN → Chinese, an en-US app locale → English, then restored);
  the dynamic shortcut **Settings** is published and its intent opens the launcher scrolled to
  settings (`docs/media/device-settings-shortcut-zh.png`; the user confirmed the Odin launcher's
  long-press menu shows 设置); the manifest marks the app as a game (`isGame=true`,
  `appCategory=game`); the stick knob follows the finger
  (`docs/media/device-stick.png`) and the 60 % idle fade is visible (`docs/media/device-overlay-faded.png`);
  **Start directly** was fixed to also apply when the app is reopened from the launcher icon while
  the launcher activity is still alive (verified cold start, Settings shortcut → Home → icon, and
  Quit to launcher → Home → icon).
  Bugs found on device were fixed: an immersive-mode NPE before `setContentView`, a missing
  `INTERNET` permission (needed for the loopback server), the wordmark being clipped to "ISLE",
  a stale joystick knob (missing `invalidate()` on `ACTION_MOVE`; the game input itself was fine),
  and the launcher originally had hard-coded English only.
- **Some flows were only partially exercised:** the browser harness verified loading a real 1.35 MB
  PC save, writing `settings.json`/`SystemLoad.json`, menus, movement, jump and attack; SAF
  import/export from the UI, the layout editor, hardware gamepad forwarding, triggering a big
  in-game save write (`<Slot>_Auto/_Manual.json`), output audio and multiplayer were not. See
  [docs/TESTING.md](docs/TESTING.md#not-tested--known-gaps).
- **Touch overlay idle fade** dims the controls to ~60 % after ~2.6 s without touch; the next
  touch brings them back to full opacity. Turn off *Fade controls while idle* in Settings if you
  prefer them always fully visible.
- **Steam features are stubbed.** Achievements, leaderboards, Steam overlay and Steam Cloud are not
  available on Android; the game's event code does not use the Steamworks plugin, so play is
  unaffected. Save transfer is done with Import/Export saves.
- **16:9 picture.** The game is authored at 16:9 and letterboxes on other aspect ratios; there is no
  cropping "widescreen" hack like CelesteAndroid's, because the Odin and most phones are already
  16:9 (or close). Fullscreen immersive mode is always on.
- **Physical gamepads** are translated from Android key/motion events. If a particular controller
  is not recognised, the touch controls and keyboard still work.
- **Game's own language / key rebinding** are stored in `settings.json` in the save folder and work
  as on the PC.

## Repository layout

```
isle-of-reveries-android/
├── app/                      Android app (Kotlin, no third-party deps)
│   ├── src/main/java/org/isleofreveries/android/
│   │   ├── MainActivity.kt           launcher: import, play, saves, settings, shortcuts
│   │   ├── GameActivity.kt           full-screen WebView host + hardware gamepad
│   │   ├── GameInstaller.kt          SAF import (folder / assets.dat / zip) → private storage
│   │   ├── C3ab.kt                   Construct 3 assets.dat parser + extractor
│   │   ├── GameHttpServer.kt         loopback HTTP server + shim injection
│   │   ├── AndroidHost.kt            JS bridge (save FS + input state)
│   │   ├── SaveManager.kt            PC save import/export
│   │   ├── Saf.kt                    Storage Access Framework helpers
│   │   ├── TouchOverlayView.kt       on-screen gamepad drawing + touch handling
│   │   ├── TouchLayout.kt            control layout model (defaults, JSON, mirroring)
│   │   ├── TouchLayoutEditorActivity.kt  drag/resize editor
│   │   ├── InputState.kt             merged touch + hardware virtual gamepad state
│   │   ├── Prefs.kt                  preferences
│   │   └── Ui.kt                     palette + view builders
│   └── src/main/res/                 strings (English values/, Chinese values-zh/), theme, icons, Pixelify Sans font
├── web-shim/                 JS compatibility layer (bundled into APK assets)
│   ├── wrapper.js            linux-cef wrapper protocol
│   ├── fs.js                 FileSystem plugin emulation → AndroidHost or IndexedDB
│   ├── steam.js              Steamworks stub
│   ├── input.js              virtual gamepad + synthetic keyboard
│   └── android-bridge.js     AndroidHost.inputState() → virtual gamepad
├── scripts/
│   ├── build.sh / env.sh     workspace toolchain wrapper
│   └── extract-assets.py     desktop reference unpacker (dev/test only)
├── docs/                     architecture, building, testing, runtime notes, screenshots
├── .github/workflows/        CI (manual): build debug APK
├── LICENSE                   MIT (our code)
└── THIRD_PARTY_NOTICES.md
```

## Credits

- Inspired by [BelmanteGu/CelesteAndroid](https://github.com/BelmanteGu/CelesteAndroid) — the model
  of "import your own PC copy, play natively on Android, touch controls with an editor, saves at
  hand".
- UI font: [Pixelify Sans](https://github.com/eifetx/Pixelify-Sans), SIL OFL 1.1
  ([licence](docs/licenses/OFL-PixelifySans.txt)).
- Isle of Reveries © desertcucco and contributors. This project ships **no game files**.
- Our code is MIT licensed — see [LICENSE](LICENSE) and [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
