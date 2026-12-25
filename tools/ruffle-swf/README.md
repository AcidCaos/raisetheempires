# Running the game in Ruffle

What `ruffle.html` needs so the game plays in Ruffle like it did in Flash Player 32: a patched game SWF (this folder),
a Ruffle build with 9-slice scaling (`templates/js/ruffle`) and a few page/server fixes. Each part has a section below.

## Patched game SWF

`ruffle.html` loads `assets/ZGame.109338_ruffle.swf` (route `/files/empire-s.assets.zgncdn.com/assets/109338/ZGame.109338_ruffle.swf`).
It is `assets/ZGame.109338_tracer2.swf` with a few ActionScript classes replaced so the game runs well in Ruffle.
`home.html` and real Flash Player keep using `ZGame.109338_tracer2.swf`.

The patches come from [empire-allies-mobile](https://github.com/Abinpramudya/empire-allies-mobile) (`tools/patch-src`),
which measured them on a Pixel 8a. Only the ones that don't change mouse gameplay are used here.

| Class | Why |
|---|---|
| `init/GameSettingsInit` | Item lookups by name/code scanned the 5 MB settings XML with E4X every time, which is very slow in Ruffle (the original SWF hit the 30 s script limit opening Build). Now one index pass, plus a cache for `getItemsByType`. Filters like `.(@id == id)` are written `.(attribute("id") == id)`, see below. |
| `rendering/rendering2d/MovieController` | Animations at <= 30 fps play on Ruffle's native timeline instead of `gotoAndStop` every frame; clips removed from the stage are stopped. |
| `core/ui/menuitem/MenuItem` | Hidden menu items are taken off the display list (Ruffle still steps invisible clips every frame). |
| `displays/popups/battleSelect/BattleSelectPopup` | No drop shadow on the mission panel (Ruffle re-rendered the whole animated panel off-screen every frame). |
| `core/gamemode/battle/Battle`, `core/worlds/battleWorld/BattleUnit`, `EnemyUnit` | Remove event listeners the original `dispose()` forgot, so finished battles can be freed. |
| `displays/screens/Store` (RTE, not from the mobile repo) | Build menu: the "New Items" tab sorted ~600 limited-edition items with a comparator that re-read the start date (E4X + date parsing) and unit strength in every comparison: ~11k calls, 10+ s. Keys are now computed once per item; same order. |
| `displays/screens/pickUnitsScreen/PremiumUnitsGrid` (RTE) | Battle unit picker: same problem (`isLimitedEdition` + strength per comparison). Unit picker went from ~6.8 s to ~0.5 s. Same order. Also uses the unit-code list from `StackedUnitsGrid` (below). |
| `displays/screens/pickUnitsScreen/StackedUnitsGrid` (RTE) | Pre-battle "Available Units" bar. (1) Add that empties a stack, or X that brings one back, disposed and rebuilt every card (~25-40 ms each in Ruffle): now only the changed card is created/removed and the rest are moved to the same slots. (2) Opening the panel ran `getItemByCode(code, UnitItem)` on all ~3900 storable items, building a UnitItem for each non-unit item: now only codes `getItemsByType(type, subtype)` lists (cached per session). (3) Only the first two pages of cards are built when the panel opens; the rest are appended two per frame. Same cards, order and positions. |
| `core/ui/CursorManager` (RTE) | Custom cursors (attack target, sell, build, ...) are switched off while the mouse is over the HUD/windows/popups and back on by their ROLL_OUT. Ruffle doesn't send ROLL_OUT when the UI object under the mouse is removed (a menu closing after a click, the Fight button disappearing), so the custom cursor stayed off. While it is off, each mouse move now checks whether the mouse is still over that UI. |
| `core/gameobjects/IslandItem` (RTE) | `getUnits()` (Victory dialog twice, battle prompt, battle select, island tooltips) swaps campaign units for "mastery" units. For every unit it built a new `UnitItem` for each army/navy/air item (300-400) to find the highest tier, then again for every tier it tried: thousands of throwaway objects, ~100-130 ms per call, and once a 34 s freeze on the Victory dialog. The two tier lookups only read the game settings, so they are now cached; same units. |

Left out on purpose: the mobile repo's touch changes (two-tap unit selection, tap-to-open tooltips), hiding the
friends bars in battle, lowering parallel asset downloads from 12 to 3, and the campaign-map sea patch
(`StrategicSWF2RendererComponent`: it hid the sea's blend-mode lighting layers and tinted the sea with
`ColorTransform(1, 0.8, 0.65)`, which turned the navy-blue sea greenish grey on desktop).

## Page and server (`templates/ruffle.html`, `empires-server.py`)

- Ruffle is served from `templates/js/ruffle` instead of unpkg (unpkg served 0.8.0 through a redirect and ~15 MB of
  wasm on every cache miss) and created with `window.RufflePlayer.local()` (see the next section).
- AMF remoting (`gateway.php`) goes through `rteFixAmf0` in the page: requests get strict arrays where Ruffle sends ECMA
  arrays (the server expects lists), responses get AMF0 references expanded (Ruffle can't read them).
- `allowScriptAccess: true` (the game needs ExternalInterface, else Error #2067); flashvars built without `\` line
  continuations (they put tabs into every name and value); `app_url` and the settings/localization/quest URLs are
  absolute (Ruffle's NetConnection only connects to http(s) URLs).
- `maxExecutionDuration: 60` (the patched SWF needs 5-17 s at worst; Ruffle kills longer scripts), `logLevel: "warn"`,
  repeated console messages printed once, no splash screen, `quality` "high" (phones "medium").
  URL overrides for testing: `ruffle.html?quality=low|medium|high&renderer=webgl|wgpu-webgl|webgpu|canvas&fonts=embedded|canvas`.
- `empires-server.py`: route for `ZGame.109338_ruffle.swf`.

PR AcidCaos/raisetheempires#49 ("Make the game playable with Ruffle", merged) fixes the same AMF array and absolute-URL
problems on the server side (`normalize_ruffle_amf`, `/127.0.0.1...` routes). Both are kept: arrays the page already
converted to lists pass through `normalize_ruffle_amf` unchanged, and the extra routes don't get in the way. Its
`templates/ruffle.html` changes are replaced by this version, which already has `allowScriptAccess: true` and an
absolute `app_url`.

## Ruffle build (`templates/js/ruffle`)

Released Ruffle (including the 0.9 nightlies) has no 9-slice scaling (`scale9Grid` / `DefineScalingGrid`): it scales
the corners of 9-sliced frames with the rest. The game uses it in ZGame (64 symbols) and in ~215 asset SWFs, so window
frames looked wrong (Inventory and Build cards over the frame border, stretched battle-map popup). `templates/js/ruffle`
is therefore built from the unmerged PR [ruffle-rs/ruffle#23681](https://github.com/ruffle-rs/ruffle/pull/23681)
(branch `1bugproof/ruffle` `master`, commit `2968d373d535`, "core: 9-slice shapes, drawings and buttons"), which matched
Flash Player 32 on those screens. Loading, Inventory and Build took the same time as with the 0.9 nightly. Replace it
with an official build once Ruffle ships 9-slice scaling.

`ruffle.html` creates the player with `window.RufflePlayer.local()`, not `newest()`: `newest()` picks the Ruffle browser
extension whenever its version number is higher, and the extension has no 9-slice. The page logs
"Ruffle in use: <version>" to the browser console (the bundled build reports `0.7.1+<build date>`).

Only the default WebAssembly module is built (no `ruffle_web-wasm_mvp` fallback), so browsers without WebAssembly
extensions (reference types, SIMD, bulk memory) aren't supported. Any current Chrome, Edge or Firefox is fine.

To rebuild (Windows, about 5 minutes after the tools are installed):
1. Rust via rustup with the `wasm32-unknown-unknown` target, `cargo install wasm-bindgen-cli --version 0.2.127`
   (must match `Cargo.lock`), binaryen's `wasm-opt` on `PATH`, Node.js 24 (22.11 can't run the build scripts),
   Visual Studio C++ build tools.
2. `git clone --depth 1 https://github.com/1bugproof/ruffle.git` (set `git config core.longpaths true` and
   `git reset --hard` if the checkout complains about long paths).
3. In `web/`: `npm ci`, then `npm run build --workspace=ruffle-core && npm run build --workspace=ruffle-selfhosted`.
4. Copy `web/packages/selfhosted/dist/{ruffle.js,ruffle_web_bg.*.wasm,LICENSE_*,README.md,package.json}` to
   `templates/js/ruffle/` (remove the old files first: the wasm file name contains a hash).

## Rebuilding

1. Download [JPEXS FFDec](https://github.com/jindrapetrik/jpexs-decompiler/releases) (26.6.0 was used) and unzip it to
   `tools/ruffle-swf/ffdec/` (git-ignored), or anywhere else.
2. To change a class: export it from the original SWF
   (`java -jar ffdec.jar -selectclass init.GameSettingsInit -export script out assets/ZGame.109338_tracer2.swf`),
   copy it to `patch-src/` at the same package path and edit it.
3. Build (Java 11+):
   `powershell -File tools\ruffle-swf\build-ruffle-swf.ps1 -FFDec <path to ffdec.jar>`
   or run the same command by hand:
   `java -jar ffdec.jar -replace assets/ZGame.109338_tracer2.swf assets/ZGame.109338_ruffle.swf <class> <file.as> [<class> <file.as> ...]`

**FFDec compiler pitfall.** When an E4X filter compares an attribute with a local variable of the same name,
e.g. `speeches.speech.(@id == id)`, FFDec 26.6.0 compiles `@id` as the local variable, so the filter is always true
and returns the first element. In `GameSettingsInit` this made every speech, episode, letter, conversation, incentive,
quest-tree and megaseries lookup return the first one in the XML (the intro speech "Our beautiful island!..." over and
over, Episode 1 instead of Episode 2). Write such filters as `.(attribute("id") == id)`, which is what the original
bytecode reads. To check a build, export the class as P-code (`-format script:pcode -export script ...`): every filter
should read its attribute with `getlex MultinameA(...)` or `attribute(...)`, not `getslot` on both sides.

## Measured: Flash Player 32 vs this Ruffle setup

Same laptop (Intel Iris Xe), same level-85 sample save from `savespack/`, same server (master with PR #49 merged plus
these files), 2026-12-20:
- **Flash Player 32:** `ZGame.109338_tracer2.swf` in `home.html`, Chromium 82 with Pepper Flash 32.0.0.371.
- **Ruffle:** `ZGame.109338_ruffle.swf` in `ruffle.html` with the 9-slice Ruffle build, headless Chrome 159.

The time is from the click until the result is on screen and stops changing: the window's close button for
Inventory/Build, the first unit card for the pre-battle steps. It includes the game's own open/slide animations.
Screens were captured every 0.1-0.3 s, so short times are accurate to about ±0.3 s. "Game load" is from opening the page
to the page's "Game is loaded" log. Two runs each; this laptop throttles, so Ruffle's long freezes vary about 2x between
runs (Flash's freezes run in the plugin process and varied less).

| | Flash Player 32 | Ruffle (this SWF) |
|---|---|---|
| Game load | 4.0-4.8 s | 11.7-21.5 s |
| Inventory, 1st open | 4.9-6.0 s | 7.7-15.2 s |
| Inventory, 2nd open | 0.3-0.5 s | 2.8-3.9 s |
| Build menu, 1st open | 1.2-1.4 s | 12.9-22.8 s |
| Build menu, 2nd open | 1.3-1.4 s | 8.5-15.2 s |
| Pre-battle units panel (Next), 1st battle* | 1.0 s | 0.6 s (other cards fill in over ~1 s) |
| Pre-battle units panel (Next), next battle | 0.7 s | 0.7-0.8 s |
| Pre-battle Add a unit | 0.95-1.0 s | 0.5 s |
| Pre-battle X on a placed unit | 0.55 s | 0.25 s |

\* Measured after Inventory and Build had been opened once (as in normal play). Without that, the first Next took
~1.1 s in Ruffle (the unit list is built and cached on first use).

Not measured in Flash; Ruffle only, earlier runs: Victory dialog after the pickups are collected 0.07-0.16 s; battle
unit picker (Buy Units) ~0.5 s (in this asset pack its dialog SWF `UnitsPurchaseDialog.swf` is missing, so it no longer
opens).

For reference, the unpatched game SWF in Ruffle (earlier runs): load ~22 s, Build menu killed by the script time limit
(menu broken), Inventory ~7 s, units panel 7.7 s first / ~2 s later, Add/X 1.3 s first then ~0.5 s, Victory dialog up to
34.7 s once.

What is left is the game's own per-item checks (`Player.checkGate`, `GameItem` getters that re-read the XML on every
access): ~1 ms each in Ruffle's ActionScript interpreter, a few per item, ~600 items per Build tab.

The Victory dialog waits (by design, same as Flash) until all coin/XP pickups are collected: hovering them collects
them, otherwise they fly to the HUD on their own after 8-10 s. The game checks once per second.
