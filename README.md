# Empires & Allies Ruffle

Android app that plays **Empires & Allies** (Zynga's 2011-2013 Flash game) as a preservation build:

- the [Raise The Empires](https://github.com/AcidCaos/raisetheempires) game server, ported from Python to Java, running inside the app;
- **Ruffle** (Flash emulator, WebAssembly) in a fullscreen WebView, built with 9-slice scaling (ruffle-rs/ruffle#23681);
- the game SWF with performance and touch patches;
- the same game-styled loading screen, menu, save editor, save.db import and local multiplayer as
  [Empires & Allies Flash](https://github.com/AcidCaos/raisetheempires/tree/empires-android).

Based on [empire-allies-mobile](https://github.com/AcidCaos/raisetheempires/tree/ruffle-android-abin) (Ruffle port, Java server) and
[Raise The Empires](https://github.com/AcidCaos/raisetheempires).

## APK

| | |
|---|---|
| Package | `com.rte.empiresallies.ruffle` |
| Android | 8.0 (API 26) and newer, target API 35 |
| CPU | any: arm64-v8a only phones (Pixel 7 and newer), arm64 with 32-bit support, armeabi-v7a. The APK has no native code (Ruffle is WebAssembly, the server is Java). |
| WebView | Android System WebView (or Chrome) 96 or newer: the Ruffle build (0.7.1 + 9-slice) needs the WebAssembly extensions (SIMD, reference types, bulk memory) and has no fallback module. Android 8 phones (Galaxy J7) need the Play Store update; the app says so if it is too old. |
| Screen | landscape, the whole screen at any aspect ratio (20:9, 21:9 too) |
| Server port | 127.0.0.1:5005 (all network interfaces only while hosting a multiplayer game) |

## Repository layout

```
app/                Android app: MainActivity (Ruffle WebView), game-file packing (build.gradle.kts)
game-shell/         Android library shared with the Flash app: loading screen, menu, save editor,
                    save.db import, multiplayer (host/join), game-style UI kit, static files from the APK
rte-server/         the Raise The Empires server in Java 17 (no Android APIs) + JUnit tests (see rte-server/DESIGN.md)
rte-patch/          files that replace / extend the game files in the APK
  assets/ZGame.109338_tracer2.swf   the patched game SWF (built by tools/build-swf.ps1)
  templates/mobile.html             the game page: Ruffle config, touch layer, settings, medal menu
  templates/js/ruffle/              the 9-slice Ruffle build
  mods/lang-id/                     Indonesian translation
tools/
  patch-src/        patched ActionScript classes (see below)
  build-swf.ps1     compiles patch-src into the original SWF -> rte-patch/assets
  sync-to-flash.ps1 copies rte-server/ and game-shell/ to ../EmpiresAlliesFlash
  MakeIcon.java     launcher icon (Empire Points medal, icon/EmpirePoints_90.png) for both apps:
                    java tools/MakeIcon.java tools/icon/EmpirePoints_90.png app/src/main/res ../EmpiresAlliesFlash/app/src/main/res
```

## Building

Needs JDK 17+ (Android Studio's `jbr` works), Android SDK platform 37, and the game files.

1. Game files: a Raise The Empires checkout next to this folder (`../raisetheempires`, the default) or `rte.dir=<path>`
   in gradle.properties. Without one the build downloads Raise The Empires at the pinned commit (~600 MB, cached in
   `rte-cache/`).
2. `gradlew assembleDebug` (or `installDebug` with a phone on USB) / `gradlew assembleRelease`.
3. Server tests (PC, real game data): `gradlew :rte-server:test`.

Debug builds open the game page with `?perf=1` (FPS and server-time readout) and enable WebView debugging
(`chrome://inspect`).

## Features

1. **game-shell `GameActivity`** unpacks the files the server reads from disk (first launch, 28 MB; the rest is read
   straight from the APK), starts the Java server, and shows the loading screen until the page reports that the game
   has loaded (`RteApp.gameLoaded()`).
2. **rte-server** answers the game's AMF calls like the Python server (Raise The Empires master ef985d0: depots, World Embassy immunity, tier damage,
   pause/resume of every battle, killed units leaving the save, ally power-up roll order, `js_round`).
3. **mobile.html** configures Ruffle, sizes the stage to the screen and turns touch into mouse input.
4. **Ruffle** runs the patched SWF. Static game files are served from the APK by `LocalAssets`.

### Menu (button bottom-left, or Back)
- **Save editor**: resources, level and ore, quests (unlock / complete / remove), backups (restore), raw save JSON.
  Every change makes a backup first; the game reloads after the editor closes.
- **Import save.db**: *Browse files*, pick the PC server's `save.db` (Documents\My Games\RaiseTheEmpires), pick a
  save in it. The current save is backed up to `files/data/backups/` first.
- **Multiplayer**: host or join (below).
- **Settings**: the page's settings (language, UI size, graphics quality, touch controls, renderer).

### Multiplayer
- Offline is the default: the server listens on 127.0.0.1 only.
- **Start hosting**: the server is rebound to 0.0.0.0 (same port), announced on the Wi-Fi with Android NSD
  (`_rte._tcp`), and a foreground service ("Hosting on 192.168.x.x:5005", with Stop) keeps it running with the screen
  off. **Stop hosting** rebinds to 127.0.0.1 and closes the other devices' connections.
- **Join**: games found on the Wi-Fi, or an address typed by hand. Each joining phone plays its own save on the host;
  players see each other as neighbors. *Bring my save* copies this phone's save to the host first.
- Join with the same app as the host (Ruffle with Ruffle). With the same build, static files load from the joining
  phone's own APK. PC browsers can join at `http://<host-ip>:5005/mobile`.
- Host-only: the save editor, save import, medal menu and session wipe answer requests from the host phone only.

## ActionScript patches (`tools/patch-src`)

The RTE Ruffle set (raisetheempires branch `ruffle-3`, `tools/ruffle-swf`) plus the touch patches of
empire-allies-mobile:

| Class | Why |
|---|---|
| `init/GameSettingsInit` | Item lookups index (E4X was very slow in Ruffle); E4X filters written `.(attribute("id") == id)` because FFDec 26.6.0 miscompiles `.(@id == id)`; `rteAddCash` callback for the medal menu. |
| `rendering/rendering2d/MovieController` | Animations on Ruffle's native timeline; off-stage clips stopped. |
| `core/ui/menuitem/MenuItem` | Hidden menu items off the display list. |
| `displays/popups/battleSelect/BattleSelectPopup` | No drop shadow on the animated mission panel. |
| `core/gamemode/battle/Battle`, `core/worlds/battleWorld/EnemyUnit` | Remove leaked event listeners. |
| `core/worlds/battleWorld/BattleUnit` | Same, plus the two-tap gate for unit selection on touch. |
| `displays/screens/Store`, `pickUnitsScreen/PremiumUnitsGrid`, `pickUnitsScreen/StackedUnitsGrid` | Sort keys computed once; unit picker cards rebuilt only where needed. |
| `core/ui/CursorManager` | Custom cursors come back when Ruffle misses ROLL_OUT. |
| `core/gameobjects/IslandItem` | Mastery unit lookups cached (Victory dialog freezes). |
| `core/ui/Tooltip`, `PortraitSlidePick`, `PreBattleEnemyTooltipCard`, `neighborScreen/UserGrid` | Tap-to-open tooltips / pop-outs on touch. |
| `core/worlds/battleWorld/BattleRendererComponent` | Friends bars hidden in battle. |
| `zlabs/resource/provider/FallbackResourceProvider` | 3 parallel asset loads instead of 12. |

Left out: [empire-allies-mobile](https://github.com/AcidCaos/raisetheempires/tree/ruffle-android-abin)'s campaign-map sea patch (`StrategicSWF2RendererComponent`), which turns the sea
greenish grey. Rebuild with `powershell -File tools\build-swf.ps1 -FFDec <ffdec.jar>` (JPEXS FFDec 26.6.0) and check
classes with E4X filters as P-code (`-format script:pcode`): filters must read attributes with `getlex MultinameA` or
`attribute(...)`.

## Shared code

`rte-server/` and `game-shell/` are the same in both apps. Change them here, run
`powershell -File tools\sync-to-flash.ps1`, build both apps, commit in both repos.

## Legal and acknowledgements

**Non-commercial use only.** This is a fan-made preservation project for personal and educational use. Don't sell it, put
ads in it or use it commercially in any other way. It is provided as is, without any warranty.

### Zynga

*Empires & Allies* was made by **Zynga Inc.** and ran on Facebook from 2011 to 2013. The game, its name, logos, artwork,
music, sounds and texts belong to Zynga Inc. and their respective owners. Thank you to everyone at Zynga who made it.

### Ruffle

The game runs in [Ruffle](https://ruffle.rs), the open-source Flash Player emulator by the Ruffle contributors, licensed
under either the **Apache License 2.0** or the **MIT License**. Both texts are in `rte-patch/templates/js/ruffle/`
(`LICENSE_APACHE`, `LICENSE_MIT`). The build in this app is not an official release: it includes the unmerged 9-slice
change [ruffle-rs/ruffle#23681](https://github.com/ruffle-rs/ruffle/pull/23681). Please don't report this app's problems
to the Ruffle project. Thank you to everyone who works on Ruffle.

This project is not affiliated with, endorsed by or sponsored by Zynga Inc. or the Ruffle project. All trademarks belong to
their owners and are only used to say what the app plays. Rights holders who want something removed can open an issue
in this repository.
