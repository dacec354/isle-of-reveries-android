# Third-party notices

## Pixelify Sans (bundled UI font)

`app/src/main/res/font/pixelify.ttf` is Pixelify Sans by The Pixelify Sans Project Authors
(https://github.com/eifetx/Pixelify-Sans), licensed under the SIL Open Font License 1.1.
The full licence text is in [docs/licenses/OFL-PixelifySans.txt](docs/licenses/OFL-PixelifySans.txt).

## Isle of Reveries (not included)

Isle of Reveries is developed and published by desertcucco (Steam app 3100970).
This repository contains **no game code, art, audio or data** from the game. The app only
reads a copy of the game that the user already owns (`www/assets.dat`) on the device.
Screenshots in `docs/media/` show the user's own copy of the game running and are included
for documentation only.

This project is unofficial and is not affiliated with or endorsed by the game's authors.

## Construct 3 runtime (not included)

The game data is an export made with [Construct 3](https://www.construct.net). Its web
runtime files (`scripts/*.js`, `data.json`, etc.) come from the user's own game copy and
are never redistributed here. `web-shim/` is an independent compatibility layer that
implements the small part of the desktop ("linux-cef") wrapper protocol the export talks to.

## Simplified Chinese patch (optional, third-party, not included)

The optional community Simplified Chinese patch by **ZzySlhbcf**
([IsleOfReveriesHan](https://github.com/ZzySlhbcf/IsleOfReveriesHan)) replaces the game's
`www/assets.dat`. It is not part of this repository and is not redistributed in the APK; users
install it themselves from its own source. This project only supports importing such a patched
bundle (the game's `scripts/main.js` export type is rewritten from `windows-webview2` to
`linux-cef` while served).

## CelesteAndroid (inspiration)

The launcher flow, touch-control editor, widescreen/save approach and documentation style
are modelled after [BelmanteGu/CelesteAndroid](https://github.com/BelmanteGu/CelesteAndroid)
(MIT). No code from that project is used here; this port shares only the general idea of
running a game from the user's own PC files with a native Android host.
