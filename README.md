# Empires & Allies Flash

Android app that plays **Empires & Allies** (Zynga's 2011-2013 Flash game) as a preservation build:

- the [Raise The Empires](https://github.com/AcidCaos/raisetheempires) game server, ported from Python to Java, running inside the app.
- the original, unpatched game SWF (Raise The Empires' `ZGame.109338_tracer2.swf`).
- Adobe Flash Player 16.1.115 for Android (`libflashplayer.so`, 32-bit ARM) run by [FlashBrowser](https://github.com/AcidCaos/raisetheempires/tree/flash-browser)'s NPAPI plugin host.
- the same game-styled loading screen, menu, save editor, save.db import and local multiplayer as
  [Empires & Allies Ruffle](https://github.com/AcidCaos/raisetheempires/tree/ruffle-android).

## APK

| | |
|---|---|
| Package | `com.rte.empiresallies.flash` |
| Android | 8.0 (API 26) and newer, target API 28, compiled against API 35 |
| CPU | `armeabi-v7a` (32-bit ARM), and `arm64-v8a` phones that still run 32-bit apps. Not 64-bit-only phones (Pixel 7 and newer): use the Ruffle app there. |
| Screen | landscape, the game locked to 16:9; on 20:9 / 21:9 phones the sides are black bars |
| Server port | 127.0.0.1:5006 (all network interfaces only while hosting a multiplayer game) |

Android 14+ shows a one-time "isn't compatible with the latest version of Android" notice because the app is 32-bit.

## Repository layout

```
app/
  src/main/cpp/                     FlashBrowser's NPAPI/ANP plugin host (libflashhost.so), unchanged
  src/main/java/app/flashbrowser/   Flash host classes (package kept: the native code finds them by name)
    MainActivity.java               the game screen: page WebView + FlashView overlays, full screen, video
    FlashHost.java                  what the Flash runtime needs from the screen (was FlashBrowser's BrowserActivity)
    FlashSettingsPanel.java         touch controls, UI size, language
    NetworkLoader.java              Flash's own HTTP requests; game files come straight from the APK
  src/main/assets/flash_embed.js    finds <embed> SWFs in the page and reports their position
game-shell/, rte-server/            shared with the Ruffle app (copied from there, see below)
rte-patch/
  templates/flash.html              the game page: one <embed>, 16:9 stage scaled to the screen
  mods/lang-id/                     Indonesian translation (Settings -> Language; English is the default)
```

## Building

Needs JDK 17+ (Android Studio's `jbr` works), Android SDK platform 37, NDK 28.2, CMake 3.22.1, and:

1. Adobe Flash Player 16.1.115 for Android (armeabi-v7a) APK at `../sources/flash-player-16.1.115-armeabi-v7a.apk`,
   or `flashPlayerApk=<path>` in gradle.properties. `libflashplayer.so` and `classes.dex` are copied from it
   byte-for-byte (never stripped: the host's patches check its exact instruction bytes).
2. Game files: a Raise The Empires checkout at `../raisetheempires` (default) or `rte.dir=<path>`; otherwise the build
   downloads Raise The Empires at the pinned commit (~600 MB, cached in `rte-cache/`).
3. `gradlew assembleDebug` / `gradlew assembleRelease` (release is signed with the debug key).

## Features

1. `GameActivity` (game-shell) unpacks the game, starts the Java server on 127.0.0.1:5006 and keeps the loading screen
   up until the page calls `RteApp.gameLoaded()`.
2. The WebView loads `/flash` (templates/flash.html). `flash_embed.js` reports the `<embed>`; `MainActivity` creates a
   `FlashView` (TextureView) over it; Flash renders at the embed's CSS size (1333x750 by default, the stage height is
   the UI-size setting) and the view scales it to the 16:9 box.
3. Flash's own requests (SWFs, XML, assets, AMF gateway) go through `NetworkLoader`: static game files are read from
   the APK, gateway calls go to the server with the WebView's session cookie.
4. Touch: tap-first (a tap is a mouse click, a drag moves the map); long-press opens the keyboard for text fields.

The menu, save editor, save.db import and multiplayer work exactly as in the Ruffle app (see its README). Players join
a host with the same app (Flash with Flash).

## Shared code

`game-shell/` and `rte-server/` are copies from `../EmpiresAlliesRuffle`. Don't edit them here: change them in the
Ruffle repo and run its `tools\sync-to-flash.ps1`.

## Legal and acknowledgements

**Non-commercial use only.** This is a fan-made preservation project for personal and educational use. Don't sell it, put
ads in it or use it commercially in any other way. It is provided as is, without any warranty.

### Zynga

*Empires & Allies* was made by **Zynga Inc.** and ran on Facebook from 2011 to 2013. The game, its name, logos, artwork,
music, sounds and texts belong to Zynga Inc. and their respective owners. Thank you to everyone at Zynga who made it.

### Adobe Flash Player

**Adobe Flash Player** is proprietary software, Copyright Adobe Systems Incorporated and its licensors. All rights
reserved. Adobe and Flash are trademarks or registered trademarks of Adobe in the United States and/or other countries.

- **`libflashplayer.so` belongs to Adobe**, and so do the Flash Player Java classes (`classes.dex`) used with it. This
  project claims no rights to them.
- It is not open source and not covered by this project's licenses. Adobe's own license agreement for Flash Player applies
  to it, including its limits on copying and redistribution.
- This repository doesn't contain it. The build copies `libflashplayer.so` and `classes.dex` unchanged from an official
  Flash Player APK that you provide yourself, so **a built APK contains Adobe's software**: keep it for your own use, and
  don't publish it without Adobe's permission.
- Adobe [ended support](https://www.adobe.com/products/flashplayer/end-of-life.html) on December 31, 2020 and advises
  uninstalling it. It gets no security updates: only use it here, for this game.

This project is not affiliated with, endorsed by or sponsored by Zynga Inc. or Adobe. All trademarks belong to
their owners and are only used to say what the app plays. Rights holders who want something removed can open an issue
in this repository.
