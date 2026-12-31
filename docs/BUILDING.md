# Building isle-of-reveries-android

This is a plain Gradle Android project with no third-party dependencies. You can build it with
Android Studio or from the command line with a JDK and the Android SDK.

## Toolchain used

| Tool | Version | Notes |
|---|---|---|
| JDK | 17+ (built with **Temurin 21.0.13**) | AGP 8.7.3 supports JDK 17–21; **JDK 27 fails** (Gradle 8.9 native-platform error) — point `JAVA_HOME` at a 17/21 JDK. |
| Android Gradle Plugin | 8.7.3 | `com.android.application` |
| Kotlin | 2.0.21 | `org.jetbrains.kotlin.android`, stdlib only |
| Gradle | 8.9 | via the committed wrapper (`./gradlew`), no separate install |
| Android SDK platform | `platforms;android-35` | compileSdk = targetSdk = 35 |
| Build tools | `build-tools;35.0.0` | |
| Platform tools | `platform-tools` | for `adb install` |
| minSdk | 26 (Android 8.0) | 26+ only, no desugaring needed |
| NDK | none | the app is 100% Kotlin framework APIs |

`gradle.properties` sets `org.gradle.jvmargs=-Xmx2g`; `android.useAndroidX=false`.

## Quick build (command line)

```bash
# 1. Point Gradle at the SDK: either export ANDROID_HOME, or create local.properties:
#    sdk.dir=/path/to/android-sdk
# 2. Make sure JAVA_HOME is JDK 17 or 21.
cd isle-of-reveries-android
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Output: `app/build/outputs/apk/debug/app-debug.apk` (~0.9 MB, debug-signed, installable on any
device for personal use).

### Using `scripts/build.sh` (toolchain in a sibling `.toolchain/`)

The checked-in helper scripts were created for a workspace where the Java/Android toolchain is
downloaded into `../.toolchain/` next to the project:

```
workspace/
├── .toolchain/
│   ├── jdk/              Temurin 21
│   ├── android-sdk/      cmdline-tools, platforms;android-35, build-tools;35.0.0, platform-tools
│   ├── gradle-home/      GRADLE_USER_HOME (dependency + wrapper cache)
│   └── android-user/     ANDROID_USER_HOME (debug keystore)
└── isle-of-reveries-android/
```

```bash
./scripts/build.sh                          # = ./gradlew assembleDebug, prints the APK path
./scripts/build.sh assembleDebug --offline  # uses only the warm cache
./scripts/build.sh clean assembleDebug
```

`scripts/env.sh` (`source scripts/env.sh`) exports `JAVA_HOME`, `ANDROID_HOME`,
`GRADLE_USER_HOME` and `ANDROID_USER_HOME` for one shell, so `./gradlew`, `adb`, `aapt2` or
`apkanalyzer` use the workspace toolchain. Override any of them with
`JAVA_HOME_OVERRIDE`, `ANDROID_HOME_OVERRIDE`, `GRADLE_USER_HOME_OVERRIDE`,
`ANDROID_USER_HOME_OVERRIDE` if you use a normal system setup.

> Direct `./gradlew` without `scripts/env.sh` fails in a sandbox where `~/.gradle` or
> `~/.android` are read-only, or where the system JDK is too new. `scripts/env.sh` avoids that;
> on a normal developer machine plain `./gradlew` works.

### Installing/running

```bash
adb devices
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n org.isleofreveries.android/.MainActivity
adb logcat -s IORLauncher IORGame IORHost IORWeb     # app + injected WebView console
```

The debug APK has WebView remote debugging enabled
(`WebView.setWebContentsDebuggingEnabled(true)` when the app is debuggable): open
`chrome://inspect` on your PC with the device connected to see the game page, console and
network requests. Release builds keep it off.

## Android Studio

Open the `isle-of-reveries-android` folder as an existing Gradle project, let Studio pick the
wrapped Gradle 8.9 distribution, use a JDK 17/21 for Gradle, and select the `app` run
configuration. No extra SDK components or dependencies need installing beyond platform 35 and
build-tools 35.0.0. (The Kotlin plugin, AGP and wrapper are downloaded through the normal Gradle
repositories on the first sync.)

## Release builds (non-debuggable)

A release build has `android:debuggable` off, so WebView remote debugging is disabled as well. The
project has no release signing config in Gradle: plain `assembleRelease` produces an unsigned APK,
so `scripts/build-release.sh` builds, zipaligns and signs it:

```bash
./scripts/build-release.sh
# → app/build/outputs/apk/release/app-release.apk  (non-debuggable, signed)
```

For personal sideloading the script signs with the workspace debug keystore
(`$ANDROID_USER_HOME/debug.keystore`, alias `androiddebugkey`, password `android`) — the same
certificate as the debug APK, so `adb install -r` can replace an installed debug APK **in place**
and keep the imported game files and saves. (Android checks the signer on update; a release APK
signed with a different key would be rejected unless the old app were uninstalled, which deletes
its private storage.)

For distribution with your own key, override the keystore settings:

```bash
RELEASE_KEYSTORE=my-release.keystore RELEASE_KEY_ALIAS=mykey RELEASE_KEYSTORE_PASS=... \
  ./scripts/build-release.sh
```

Or sign manually:

```bash
# inside a shell with scripts/env.sh sourced (or ANDROID_HOME/JAVA_HOME set)
./gradlew assembleRelease
zipalign -f -p 4 app/build/outputs/apk/release/app-release-unsigned.apk aligned.apk
apksigner sign --ks my-release.keystore --out isle-of-reveries-android.apk aligned.apk
```

R8/minify is off; the APK is already under 1 MB and contains only app code, resources and the
`web-shim` JS files. **Never bundle the game's files** (`assets.dat` / unpacked `www`) in a
release — the app imports them from the user's own copy at runtime by design.

## Continuous integration

`.github/workflows/build-apk.yml` builds the debug APK on GitHub Actions: JDK 17
(`actions/setup-java@v4`), `android-actions/setup-android@v3` with
`platforms;android-35 build-tools;35.0.0 platform-tools`, then `./gradlew assembleDebug` and
uploads the APK artifact. No secrets are needed. It is **manual only** (`workflow_dispatch`):
run it from **Actions → build-apk → Run workflow**; pushes and pull requests do not trigger it.

## Desktop development and testing

To iterate on `web-shim/` or check that your own game copy works, unpack the bundle on the
desktop with the reference Python implementation:

```bash
python3 scripts/extract-assets.py "/path/to/Isle of Reveries/www/assets.dat" /tmp/reveries-www
```

This produces the same 801 files as the Android importer. In this workspace the browser harness
lives outside the repository in `.ref/reveries-test/` (see [TESTING.md](TESTING.md) for commands
and results); any static HTTPS/HTTP server with Range support can serve `www/` for a quick look,
with `web-shim/*.js` injected before `scripts/main.js` (that is exactly what
`GameHttpServer.kt` does in the APK).

## Project layout

```
settings.gradle.kts / build.gradle.kts / gradle.properties / gradlew / gradle/wrapper/
app/build.gradle.kts          namespace org.isleofreveries.android, assets.srcDirs += ../web-shim
app/src/main/AndroidManifest.xml
app/src/main/java/org/isleofreveries/android/  (see docs/ARCHITECTURE.md)
app/src/main/res/             values, xml/backup_rules.xml, font/pixelify.ttf, launcher icon
web-shim/                     JS compatibility layer (bundled into APK assets at the root)
scripts/                      build.sh, env.sh, extract-assets.py
docs/                         ARCHITECTURE, BUILDING, TESTING, runtime-notes, licenses, media
```

## Troubleshooting

| Symptom | Cause / fix |
|---|---|
| `Error: Could not create the Java Virtual Machine` / native-platform error | Gradle 8.9 running on JDK 27. Use JDK 17 or 21 (the workspace's `.toolchain/jdk`). |
| `SDK location not found` | Create `local.properties` with `sdk.dir=/path/to/Android/sdk` or export `ANDROID_HOME`. |
| `Warning: SDK processing. This version only understands SDK XML versions up to 3` | Harmless: AGP 8.7 with newer cmdline-tools. Build succeeds. |
| `Unable to initialize metrics, ensure ~/.android is writable` | Harmless AGP analytics warning (sandbox with read-only home). |
| First build is slow / offline build fails | The first build downloads Gradle 8.9, AGP, Kotlin plugin and their dependencies into `GRADLE_USER_HOME`. Run one online build, then `--offline` works. |
| Play Store install complains about unknown sources | Debug APK is signed with the debug key; allow installation from the file manager/browser. |
| Game page is blank on device | Check `adb logcat -s IORGame IORWeb`; make sure the imported game files are intact (Game files → re-import) and WebView is up to date (Android System WebView / Chrome). |
| Port 39361 already in use | `GameHttpServer` silently falls back to an ephemeral port; saves are unaffected. |