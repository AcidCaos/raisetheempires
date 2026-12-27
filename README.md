# Empires & Allies on Android (Raise The Empires port)

This project runs **Empires & Allies** (Zynga's 2011 Flash game) on Android phones as one offline app:

- the **Raise The Empires** server by [AcidCaos](https://github.com/AcidCaos/raisetheempires), ported from Python to Java and run inside the app,
- the **Ruffle** Flash emulator (web build, 0.9 nightly) in a fullscreen WebView,
- a touch layer, a settings panel, and a set of small patches to the game's own ActionScript so it is playable and fast enough on a phone.

> **About this port:** it was built largely with an AI coding assistant ("vibe-coded"), then tested by playing it on a real phone (Pixel 8a). Each fix below was measured on the device. Expect rough edges.

All the server logic and the game files come from Raise The Empires. This repository adds the Android packaging, the Java port of the server, and the phone-specific fixes.

---

## Repository layout

```
EmpiresAndAllies/            Android Studio project (build this)
  app/                       Android app: MainActivity (WebView + in-app server), asset packing
  rte-java/                  The Raise The Empires server, ported to Java (see rte-java/DESIGN.md)
  rte-patch/                 Files that replace / extend the upstream game files in the APK
    assets/ZGame.109338_tracer2.swf   the PATCHED game SWF (built by tools/build-swf.ps1)
    templates/mobile.html    the phone page: Ruffle config, touch layer, settings, medal menu, perf readout
    mods/bahasa-indonesia/   Indonesian translation (en_US.xml override)
  docs/                      design notes (e.g. phone-ui-option-d.md, a planned UI redesign)
  README.md                  build / install guide for players
tools/                       everything needed to change the game's ActionScript
  patch-src/                 patched ActionScript classes (one file per class, same package paths as the game)
  build-swf.ps1              compiles patch-src into the original SWF -> rte-patch/assets
  eval-webview.mjs           run JS in the game page on a USB-connected phone
  profile-webview.mjs        CPU-profile the game page on the phone
  gl-count.js                count WebGL work per frame (finds GPU-heavy screens)
  cdp.mjs                    drive a headless Edge/Chrome on the PC (tap, drag, eval, screenshot, profile)
```

Not in the repository (download or regenerate them, see below): `tools/ffdec/` (JPEXS FFDec),
`tools/decomp/` (decompiled game code), `tools/swf-orig/` (the original SWF), `EmpiresAndAllies/rte-cache/`.

---

## Building

See [EmpiresAndAllies/README.md](EmpiresAndAllies/README.md) for the full guide. Short version:

1. Open `EmpiresAndAllies/` in Android Studio, or use the command line. Use JDK 17 or 21; Gradle 8.9 does not run on newer Java.
2. `.\gradlew installDebug` (phone connected, USB debugging on) or `.\gradlew assembleRelease`.
3. The first build downloads Raise The Empires at a pinned commit (~600 MB, cached in `rte-cache/`), applies `rte-patch/`, and packs it all. The APK is about 260 MB.

Debug builds enable WebView debugging and open the page with `?perf=1`, which shows an FPS / server-time readout. Release builds do not.

---

## How it fits together

1. **`MainActivity`** unpacks the server files once, starts the Java server (`com.rte.server.Main`) on `127.0.0.1`, and loads `http://127.0.0.1:<port>/mobile` in a WebView. Game assets are served straight from the APK.
2. **`rte-java`** answers the game's AMF gateway calls exactly like the Python server: it was checked call-by-call against recorded sessions. Saves live in the app's private storage. Uninstalling deletes them; installing over keeps them.
3. **`mobile.html`** configures Ruffle, sizes the stage to the screen, and turns touch into mouse input.
4. **Ruffle** runs the patched `ZGame.109338_tracer2.swf`.

### mobile.html (the phone page)
- **Touch layer.** Tap = click, drag = pan, pinch = zoom. *Advanced* mode adds hold-then-slide to hover. It converts pointer events and sends them to Ruffle's canvas. Pointer `offsetX/offsetY` are corrected for the scaled stage; don't break that.
- **Cursor park.** 5 s after the last touch, the page sends Ruffle a `pointerleave`. Otherwise Ruffle hit-tests the whole display tree under the "mouse" every frame, which cost about 16% of CPU on a big island. The next touch sends `pointerenter` first, because Ruffle ignores input until the pointer re-enters.
- **Settings (gear button).** Language (Bahasa Indonesia / English), UI size (stage height 750 / 660 / 590), graphics quality (Ruffle `low` / `medium` / `high`), touch mode, and renderer (Auto / WGPU-WebGL / WebGL). Settings are stored in `localStorage` (`rte_mobile_settings`).
- **Language.** The page sets an `rte_lang` cookie. The server serves the game's original `en_US.xml` when it is `en`, and the Indonesian mod's override otherwise (`HttpServer` static-file branch).
- **Medal menu.** The game's "+" next to the medals calls `ZYFrameManager.switchToTab("money")`, which used to open Facebook payments. The page overrides that to open an "Add medals" menu. A click POSTs `/rte/add_cash?n=` (server adds to the save), then calls the SWF callback `rteAddCash(n)` (client updates the HUD).

### ActionScript patches (`tools/patch-src`)
The game is AS3, decompiled with JPEXS FFDec. To change a class, copy it from `tools/decomp/scripts/<package path>.as` into `tools/patch-src/` at the same path, edit it, and run `tools/build-swf.ps1`. The script recompiles every class in `patch-src` into the original SWF with `ffdec -replace` and writes `EmpiresAndAllies/rte-patch/assets/ZGame.109338_tracer2.swf`. Keep each change as small as possible, so the diff against the decompiled original stays readable.

| Class | Why |
|---|---|
| `init/GameSettingsInit` | The game looks items up in a 5 MB XML file with E4X. That is very slow in Ruffle, and the barracks screen hit Ruffle's 15 s script timeout and opened empty. Fix: build a name/code index once and cache `getItemsByType`. This class also registers the debug callbacks and `rteAddCash` (see below). |
| `rendering/rendering2d/MovieController` | Animations at ≤ 30 fps play on Ruffle's native timeline instead of `gotoAndStop` every frame, which is expensive in Ruffle. Slower clips are paced. A clip removed from the stage is stopped; otherwise it keeps animating off-screen forever, and the island slowed down after every battle. |
| `core/ui/menuitem/MenuItem` | Hidden menu items are removed from the display list. Ruffle still steps invisible clips. |
| `core/worlds/battleWorld/BattleRendererComponent` | Hides the friends / strangers / recent-players bars during battle. |
| `core/worlds/battleWorld/BattleUnit`, `EnemyUnit`, `core/gamemode/battle/Battle` | Remove event listeners the original `dispose()` forgot (one was removed under the wrong event), so battle objects can be freed. Also a two-tap gate for unit selection on touch. |
| `displays/popups/battleSelect/BattleSelectPopup` | Removes the drop shadow on the mission popup panel. With animated content inside, Ruffle re-rendered the whole 1817×1339 panel off-screen every frame (setup screen ~20 → ~40 fps). |
| `core/worlds/strategicWorld/swf/version2/StrategicSWF2RendererComponent` | Hides the 4 blend-mode lighting layers on the campaign map's sea, which Ruffle renders off-screen every frame. A cheap `ColorTransform(1, 0.8, 0.65)` keeps the darker teal look. |
| `core/ui/Tooltip`, `core/ui/components/PortraitSlidePick/PortraitSlidePick`, `core/gamemode/prebattle/PreBattleEnemyTooltipCard`, `displays/screens/neighborScreen/UserGrid` | Touch has no hover. Rollover-only tooltips, pop-outs and context menus get tap-to-open, tap-outside-to-close and auto-hide. This also fixes the enemy-portrait "Attack" pop-out. |
| `zlabs/resource/provider/FallbackResourceProvider` | 3 parallel asset loads instead of 12, which is gentler on the in-app server and the WebView. |

#### Setting up `tools/` (first time)
The decompiled code, the original SWF and FFDec are not in the repository. To recreate them:
1. Download [JPEXS FFDec](https://github.com/jindrapetrik/jpexs-decompiler/releases) (26.6.0 was used) and unzip it to `tools/ffdec/` (so `tools/ffdec/ffdec.jar` exists).
2. Build the app once, so `EmpiresAndAllies/rte-cache/raisetheempires-<commit>.zip` exists. Copy `assets/ZGame.109338_tracer2.swf` from that zip to `tools/swf-orig/`.
3. Decompile it: `java -jar tools/ffdec/ffdec.jar -export script tools/decomp tools/swf-orig/ZGame.109338_tracer2.swf`. This gives `tools/decomp/scripts/...`.
4. Change classes in `tools/patch-src/`, run `powershell -ExecutionPolicy Bypass -File tools/build-swf.ps1`, then rebuild the app. `build-swf.ps1 -Only core.ui.Tooltip` rebuilds a subset, which helps when bisecting a broken patch. FFDec reports compile errors as `SEVERE: ... on line N`.

### Debug callbacks (in the SWF, call them from the page)
The Ruffle player element exposes these (`document.querySelector("ruffle-player").rteCount()` etc.). They cost nothing unless called:

- `rteCount()`: census of the display tree (all objects, MovieClips, hidden clips, filtered objects), natively started clips that are off stage, and per-view clip counts.
- `rteFx()`: on-stage objects with filters, blend modes or `cacheAsBitmap`, largest first, with class and parent path. **This is how GPU-heavy screens were found.**
- `rteSea(bool)`, `rteStopHidden()`: experiments used while profiling; safe to remove.
- `rteAddCash(n)`: used by the medal menu.

---

## Performance: what we learned about Ruffle on phones

Measure on the phone, not the PC. On a PC, headless Chrome/Edge emulates the GPU in software (SwiftShader), so GPU costs look completely different.

**How to measure:** use a debug build with the game open and the screen on.
- `node tools/eval-webview.mjs "<js>"` runs JavaScript in the page.
- `node tools/profile-webview.mjs 10` takes a CPU profile.
- `node tools/eval-webview.mjs "$(cat tools/gl-count.js)"` counts WebGL work per frame.

To find out whether a screen is CPU- or GPU-bound, look at the profile's idle share. If the main thread is ~90% busy, Ruffle's frame logic is the problem. If it is ~45% idle and the FPS is still low, the GPU is.

Findings so far:

1. **Every MovieClip in the tree is stepped every frame, visible or not.** In the profile this shows up as `enter_frame` / `construct_frame`. Remove what is hidden, and stop clips that are no longer on stage.
2. **Filters, non-normal blend modes and `cacheAsBitmap` on anything that animates are expensive.** Ruffle re-renders the object into an off-screen buffer every frame: with MSAA, with new texture allocations, at full object size. `gl-count.js` shows it as many `bindFramebuffer` / `renderbufferStorageMultisample` / `createTexture` calls per frame; `rteFx()` names the object.
3. **E4X over big XML is slow, and Ruffle kills scripts after ~15 s.** Index lookups once.
4. **`gotoAndStop` every frame is expensive in Ruffle; native timeline playback is cheap.**
5. **Mouse picking runs every frame while the pointer is over the stage.** Park the cursor.

Measured on a Pixel 8a. Island (fresh start vs. after a battle): about 50 fps both. Battle setup: ~20 → ~40 fps. Battles: smooth.

---

## Known issues / ideas
- Sound: some sound effects misbehave (not investigated yet).
- Some UI gets cropped at the screen edges on some screens and UI sizes.
- Some fonts fall back to a default font.
- `docs/phone-ui-option-d.md` describes a planned phone-style UI (bottom HUD, larger touch targets). Not built yet.

## Credits
- **[AcidCaos / Raise The Empires](https://github.com/AcidCaos/raisetheempires)**: the server, the game preservation work and the assets this is built on.
- **[Ruffle](https://ruffle.rs)**: the Flash emulator.
- **[JPEXS FFDec](https://github.com/jindrapetrik/jpexs-decompiler)**: decompiling and recompiling the game's ActionScript.
- Empires & Allies is © Zynga. This is a non-commercial fan preservation project.
