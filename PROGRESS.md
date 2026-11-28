# Progress Log: Empires & Allies → Godot (Android)

Companion to [PLAN.md](PLAN.md). The plan says *what* and *why*; this file records what has actually been built, how to build it, and what was learned on the way. Newest entries first.

---

## Current status (2026-11-29)

| | |
|---|---|
| Milestone | M6 tutorial steps 0–83 done; two fidelity passes after the user's phone tests (v0.6, v0.6.1): every screen now comes from the original SWF symbols the AS3 uses, Weapon_FX combat effects, touch-driven battles and placement. M5 core done, M1–M4 done. Roadmap M0–M9 in PLAN.md §10 |
| Latest build | `build/empires-alpha-v0.6.2.apk`, signed release (same key, cert SHA-256 b72d53…c192), 497.3 MB, versionCode 9, versionName `0.6.2-alpha`. Previous: v0.6.1 (346 MB, phone-tested), v0.6 (325 MB, phone-tested) |
| Test device | Samsung Galaxy A52s 5G (SM-A528B), Android 14, Adreno 642L, 1080×2400 |
| Desktop acceptance | `-- --new-game --tutorial-bot 1100 --capture <dir>`: step 83, 4 battles won, 0 script errors, all input by simulated touch (run14); `-- --new-game --no-tutorial --touch-test`: 8/8; `build.py --skip-export --no-apk --test`: 58/58 |
| Next | User installs v0.6.2 by hand and plays; then M7 (power-up battle 84–99, remaining UI gaps, all content) |

### Pending checks (user installs v0.6.2 by hand; phone is not on adb)
- [ ] Flag and Cadet Soldiers place from the inventory (tap spot, tap the green ghost); units on roads and the brick plaza; Flag on the plaza but not the road; buildings never on roads/water.
- [ ] Battles: tap own unit / enemy unit, ally portrait strike; grenade, cannon, hit and miss effects visible.
- [ ] Pre-battle bars (Available Allies / Units), campaign popup (Cape Pleasant), invader portrait card.
- [ ] UI proportions on 1080×2400 (store/inventory icons not oversized, action bar readable, bottom bar not clipped).
- [ ] Sound effects, music, two-finger pinch zoom, back button "Quit?".
- [ ] 10-minute session without errors.

### Still different from the video / not done
- HUD has no wood counter (video shows one once wood exists).
- Selected quest card uses the plain frame, not the arrow frame.
- Inventory screen not compared against the video's 17:28 frame.
- APK grew to 497 MB (Weapon_FX frames, state renders); a `.pck` split is planned for M9.

---

## How to build

Everything runs from the repo root inside `conda activate empires-env` (the tools use only the Python standard library).

| Command | Does |
|---|---|
| `python tools/build.py` | export assets/data from the SWFs + settings JSON, headless Godot import, debug APK `build/empires-alpha.apk` |
| `python tools/build.py --install --run` | …then install on the USB phone, launch, print game logs, save `build/phone.png` |
| `python tools/build.py --skip-export ...` | reuse already exported art/data (much faster) |
| `python tools/build.py --desktop` | run the game on the PC instead |
| `python tools/build.py --release` | signed release APK `build/empires-alpha-v<version>.apk` + `apksigner` verification |
| `python tools/build.py --no-apk` | stop after import (quick check that scripts/data load) |
| `python tools/build.py --skip-export --no-apk --test` | record oracle fixtures from the python server and run the headless sim tests |

Every build also regenerates the launcher icons from `templates/img/epoints.png` (`empires-godot/tools/make_icons.gd`).

Desktop debug runs (`Godot --headless --path empires-godot -- <args>`; drop `--headless` to watch):

| Args | Does |
|---|---|
| `--new-game --tutorial-bot 300 [--tut-verbose]` | M6 acceptance: plays the tutorial through the real UI, prints `[tutbot] <ms> <step> <id>`, exit 0 if step 83 reached (~2 min). Saves `user://snap_{43,63,83}.json` at the pause steps |
| `--load-save user://snap_63.json --tutorial-bot 300` | resume from a snapshot (any save path works) |
| `--new-game --no-tutorial --smoke 120` | M4 smoke playthrough |
| `--battle Q6016 [--auto]`, `--campaign C000 [--ally] [--auto]`, `--map`, `--visit -1` | jump to a battle / strategic map / Steele's island |
| `--ui <id>`, `--sim-panel`, `--asset-browser [key]` | screen gallery, service console, item viewer |

Desktop frame capture without the phone (used for visual checks):
```
Godot_v4.7.2-stable_win64.exe --path empires-godot --write-movie build/desk/frame.png --fixed-fps 10 --quit-after 15
```

### Release signing
- Keystore: `C:\Users\Admin\.empires-signing\empires-release.keystore`, alias `empires`, password in `signing.json` next to it (outside the repo). Override location with `EMPIRES_SIGNING=<path to json>`.
- `build.py --release` passes it to Godot through `GODOT_ANDROID_KEYSTORE_RELEASE_PATH/USER/PASSWORD`; nothing secret is written to `export_presets.cfg`.
- Certificate: `CN=Raise the Empires Alpha, O=Raise the Empires`, SHA-256 `B7:2D:53:76:EF:59:E7:76:AD:C9:EB:B1:DA:82:14:83:BD:77:7B:58:1A:C5:05:F7:3B:0F:E4:1D:91:AC:C1:92`.
- **Back up `C:\Users\Admin\.empires-signing\`.** Every future version must be signed with the same key to install over the previous one.
- New version: bump `version/name` and `version/code` in `empires-godot/export_presets.cfg` (also `config/version` in `project.godot`).

---

## What exists

```
empires-godot/                 Godot 4.7.2 project (Compatibility renderer, landscape, 1280x720 base, stretch expand)
  project.godot                mipmaps on for all textures; print_fps only in debug builds; quit_on_go_back=false
  export_presets.cfg           Android preset: arm64-v8a only, package org.raisetheempires.alpha, no INTERNET permission
  scenes/main.tscn             root node only; everything is built in code from data/alpha.json
  scripts/main.gd              wires terrain, camera, music, HUD, back-button quit dialog
  scripts/game_config.gd       loads data/alpha.json; REFERENCE_HEIGHT (zoom calibration)
  scripts/island_terrain.gd    port of TilesetTerrain/TileImage/IslandMapComponent (all 6 islands, expansion tint)
  scripts/camera_controller.gd one-finger pan, pinch zoom, wheel zoom, flash zoom levels, bounds clamp
  scripts/music_player.gd      looping islandmusic, pause on background, toggle saved in user://settings.cfg
  scripts/hud.gd               data-driven HUD: anchored panels of images / buttons / labels, safe-area aware
  scripts/world/iso.gd         cell <-> screen math, image anchoring (as3isolib / IsoSpriteRenderer)
  scripts/world/island_objects.gd  y-sorted item sprites + idle animations, expansion darkening
  scripts/world/road_layer.gd  road autotiling (RoadTileSetManager)
  scripts/debug/asset_browser.gd  item viewer with footprint grid (-- --asset-browser [key])
  scripts/debug/sim_panel.gd   call any backend service, inspect/save the session (-- --sim-panel)
  scripts/ui/ui_screen.gd      screen from data/ui/<id>.json; labels/parts/slots/templates addressed by flash path
  scripts/ui/dialogs.gd        modal stack, dim, fit-to-screen, back closes top
  scripts/ui/feedback.gd       floating world text (-1 Energy, +1 XP) and side toasts (Progress!, NEW TASK)
  scripts/debug/ui_gallery.gd  sample content for -- --ui <id>  (and -- --ui feedback)
  scripts/game/game.gd         M4 controller: sim + save, world from save, tap dispatch by state className,
                               energy checks, reward float texts, HUD, autosave, pve battle bridge
  scripts/game/game_ui.gd      fills the M3 screens with live data (store, contracts, quests, level-up, ...)
  scripts/game/placement.gd    build mode: ghost, green/red footprint, Place/Cancel
  scripts/game/quest_bar.gd    left quest-icon column, NEW TASK / Progress! toasts
  scripts/game/catalog.gd      item art per state (+ crop stages), l10n names, contract options
  scripts/world/world_view.gd  objects from the save keyed by id, tap picking, occupancy
  scripts/debug/smoke_test.gd  scripted playthrough (-- --new-game --smoke 60)
  scripts/debug/tutorial_bot.gd  M6 acceptance bot (-- --new-game --tutorial-bot [sec])
  scripts/tutorial/tutorial.gd TutorialManager/TutorialStep port: waits -> events, branches, pause/resume, narrator bar, arrow
  scripts/battle/battle_scene.gd  battle scene (backgrounds, formations, FX, AI turns, ally strike, auto mode)
  scripts/battle/strategic_map.gd, pre_battle.gd  campaign map, battle prompt, unit/ally pickers
  scripts/game/visit.gd        ally island visits + tending (VisitorService.help)
  scripts/audio/sfx.gd         sound effects by event/sound name (data/sounds.json), toggle saved
  scripts/ui/progress_bar_fx.gd  client-duration progress bar ("Clearing...")
  tools/make_icons.gd          launcher icons (192 legacy + 432 adaptive) from templates/img/epoints.png
  scripts/sim/                 offline server port (M2):
    game_data.gd               settings/quests/allies indexes, state machines with $define substitution
    sim.gd                     session owner, clock, MWC rng streams, energy, expansions, backups
    state_machine.gd           click/auto states, rewards, costs, level-ups
    quest_engine.gd            quest progress predicates, sequels, unlocks, rewards
    services.gd                user/world/store/visit/crew handlers (AMF service names)
    battle_engine.gd           resolveBattle, consumables, AI, campaign/mastery, pve fleets
    backend.gd                 call_service(name, params) dispatcher (replaces the AMF gateway)
    save_system.gd             user://save.json atomic write + rolling backups
  tests/run_tests.gd           headless runner: rng golden, oracle replays, save round trip
  shaders/terrain_tile.gdshader  terrain_mask alpha + expansion darkening
  art/ audio/ data/ icon*.png  GENERATED by tools/build.py, git-ignored (Zynga assets are never committed)
tools/build.py                 the whole pipeline (export → import → APK → sign/verify → install/run)
tools/hud_export.py            HUD art + layout from ZGame.swf (see "HUD pipeline")
tools/world_export.py          item-URL art manifest, state images, animations, roads -> data/island_initial.json
tools/record_oracle.py         runs the python server engines (frozen clock) -> new-user template + test fixtures
tools/ui_export.py             generic dialog/screen export (swf2xml): parts, buttons, slots, templates, live labels
tools/ui_screens.py, ui_screens_more.py   per-screen configs (paths from reference/ui_tree.txt)
tools/ui_probe.py              dumps SWF display trees (instance paths, text fields) for writing configs
tools/battle_export.py         battle backgrounds/masks, strategic map art + regions, formations
tools/sound_export.py          sound effects + soundEvents -> audio/sfx, data/sounds.json
reference/                     git-ignored: zgame_as3/ (decompiled client), zgame_xfl/, zgame_swf_dump.txt,
                               flash/home_island_start_1920x1080.png (reference screenshot),
                               flash/tutorial_video/ (key frames tNNNN.png + contact sheets from Gameplay_from_0.mp4), export_cache/
build/                         git-ignored: APKs, phone/desktop screenshots
```

---

## Technical findings (keep these; they cost time to discover)

### Objects / roads (M1, from AS3)
- Object origin = `isoToScreen(x·64, y·64)` = `(64(x−y), 32(x+y))`, the top vertex of its footprint (`BuildingEntity`, as3isolib `DefaultIsometricTransformation`).
- Image top-left = origin + `(−w/2 + offset.x, −h + sizeY·64 + offset.y)` (`IsoSpriteRenderer.updateDisplayObjectTransform`; `volume.y` is `sizeY·cellSize`).
- Overlay animation top-left = image top-left + `anchorPoint − root.position` (`AnimationComponent`). Spritesheets are row-major grids, `cols = floor(sheetW / frameW)` (`FixedSizeDivider`).
- Roads: mask over N(y−1), E(x+1), S(y+1), W(x−1) → 16 tiles (`RoadTileSetManager.junctionCheck`); bitmap at the cell's iso point minus 64 px in x.
- Objects outside purchased expansions get `ExpansionTransform` (×170/255), the same as terrain (`UIControllerComponent` `SPRITE_EFFECT_ENABLED_ON`).
- A building's image comes from its state's `-imageType` (e.g. `ConFence`/`DirtLot`/`Foundation`); with no imageType it falls back to `sw`. The initial huts are in state 8, which has no imageType, so they show `sw`.

### Terrain / world geometry
- Map = `farmSize` 112 cells × 64 px (`ZGlobal.cellSize`), drawn as 28×28 terrain tiles of 4×4 cells. Tiles are 512×256 JPEG/PNG diamonds.
- All 6 entries of `settings.islands` are drawn (I01–I05 + `Island3_Water` I17); together they cover all 784 tiles. The "neighbour islands" in the original are those other islands.
- Tile screen position (top-left), from `TileImage.onTileAnimationLoaded` + as3isolib `screenToSpace`: `x = 256·(tx − ty − 1)`, `y = 128·(tx + ty)`.
- Every tile is multiplied by `terrain_mask.png` alpha (`Tileset.createTileAnimation`).
- Expansions: 8×8 cells (`MathUtils.EXPANSION_CELL_NUMTILES`), 14 per row; tile → index `(ty div 2)·14 + (tx div 2)`. Tiles outside purchased expansions get colour multiplier 0xAAAAAA (`ZGameUtils.ExpansionTransform`), water included. Starting set: `-startingExpansionIndexes` 90,91,104,105,118,119.
- Clear colour = SWF background `#2d5c87`.
- Animated water (`OceanFilter.pbj` Pixel Bender shader) not ported; static tiles look right.

### Zoom / scale calibration
- The reference capture (1920×1080 fullscreen) has the Flash stage scaled **1.2×**. Godot zoom = flash zoom × viewport height / 900 (`GameConfig.REFERENCE_HEIGHT`). Default flash zoom `zoomValues[zoomDefaultIndex]` = 0.5; range 0.25–1.0.
- HUD: 1 flash px = 1 base viewport px (= 1.5 physical px on a 1080-tall phone), slightly larger than the reference for touch.

### HUD pipeline (`tools/hud_export.py`)
- Whole-symbol renders are unusable: they bake designer placeholder text ("8888", "title_tf"), hidden alternate states and runtime loader boxes.
- XFL export loses ids for inline shapes. **`ffdec -swf2xml` is the reliable source**: exact PlaceObject depth/name/matrix (twips), EditText bounds/font/size/colour/alignment, font names.
- Flow: swf2xml → strip all EditText placements + per-panel hidden layers (by instance path, `#depth` for unnamed) → two variants via `-xml2swf` (`parts.swf`, `bg.swf` = parts minus buttons) → ffdec renders panel backgrounds and buttons at `-zoom 2` (PNG) and as SVG (outer `<g transform>` gives the origin offset) → layout JSON with labels as live Godot text.
- Removing by character id (`-removeCharacter`) is wrong: the same id is reused (e.g. friend-bar arrows placed twice, one hidden).
- Runtime-loaded art must be added explicitly ("icons" in the panel config): battle buttons use `GeneralAssetGroup_UI.swf` `DominanceGlobe_62.png` (gamesettings `DominationBattleButtonIcon`), `SurvivorMode_62.png` (`SurvivalModeButtonIcon`), `Campaign01_BattleMap_79.png` (campaign `-buttonIcon`). UILoader content is fitted to a 100×100 box.
- Friend slots are created at runtime: `FriendSlot` (1298) repeated 8×, with its cross-promo card variants hidden.
- Fonts: text fields reference device fonts without glyphs; the client maps faces to 4 embedded fonts (`resources.FontMapperLatin_*`): `FuturaStdMediumEmbed`, `FuturaStdHeavyEmbed`, `FuturaStdCondExtraBdEmbed`, `CCSmashEmbed`. Only those have outlines, so `ffdec -export font` writes only those four (exporting with `-selectid` of the device-font ids writes nothing).
- HUD symbol ids (ZGame.109338.swf): PlayerStats 206 (coin_mc 153, cash_mc 134, energy_mc 62, experience_mc 40), SettingPanel 785 / menu 784, quest_bar 267, new_task_arrow 1111, FriendBarMenu 739, OptionMenu2 455.
- Panel positions were measured from the reference screenshot; bottom cluster (friends + tools) is bottom-centre anchored like the original.

### Sound design (from the video's audio, `py310` + librosa)
- Method: log-mel template matching of every exported effect against the soundtrack. The music's sustain is removed with a 2 s running median and near-silent windows are skipped. Scripts are in the session scratchpad (`match_sfx2.py`).
- Matches:
  - damaged structures → **rockclear** (4:02, 4:08, 4:15, 4:24); trees → **treefall** (4:30, 4:38, 11:33 tending);
  - collected rewards → **xpPickup01-03** about 0.5 s after the action, one per reward icon;
  - construction clicks → **building1** / **pouring1**; finished house and rent → **houseidle1**;
  - placing → **buildingdrop**; build-menu cards/tabs → **panelover**;
  - buttons → **click1**; dialogs → dialogSpawn/dialogClose; neighbour bar → **neighbor**;
  - battles → weapon FX sounds (cannon, rocket, glancing blow).
- Hits every ~47 s (questcomplete, plsel, energyGain) are false matches against the music loop.

### Placement / input (2026-11-29)
- BuildManager cell flags and canBuildOn letters: see the 2026-11-29 log. Tileset `-data` is 4×4 letters per terrain tile; populateBuildData maps cell (px*w+j, py*w+i) = data[j*w + w-1-i].
- Touch: a finger hits the art, not the ground diamond; test placement and buttons with simulated InputEventScreenTouch (`--touch-test`, tutorial bot `touch()`), never only with direct calls.
- New `class_name` scripts need a headless `--import` before a windowed run, otherwise main.gd fails to parse (blue empty window).
- Flash state clips (gotoAndStop) are exported with `"states"` in tools/ui_screens.py and switched by UiScreen.goto_frame; clipDepth masks become `"clip"` rects; ColorMatrixFilter becomes `"color_matrix"`.

### Toolchain gotchas
- Android SDK: the new `cmdline-tools` (v23) `sdkmanager.bat` is a wrapper around `android.exe`; cmd splits arguments on `;`, so use `android.exe --sdk=<sdk> sdk install build-tools/35.0.1` (slash syntax).
- Use the SDK's adb (`%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe`, 37.0.3); an older standalone adb 1.0.41 is also on PATH.
- Debug and release APKs are signed with different keys: installing one over the other fails with `INSTALL_FAILED_UPDATE_INCOMPATIBLE`; uninstall first (erases local settings).
- Godot `--write-movie` captures at the project's window size (1280×720) regardless of `--resolution`; use the phone for 20:9 checks.
- Godot imports MP3 directly (`AudioStreamMP3.loop`), so no OGG conversion step was needed.
- The power cut on 2026-11-24 interrupted only the XFL export; outputs are now kept in `reference/` instead of the temp scratch folder.

---

## Known issues / polish backlog
- "Population: 40/200" label slightly overlapped; empire emblem is a blank circle (runtime-loaded image).
- HQ quest icon next to NEW TASK not shown (runtime-loaded quest icon).
- Energy timer text ("More in 04:43") is small on the phone.
- Water is static (original used a Pixel Bender shader).
- Tutorial locks/stencils are visual only; the original blocked taps outside the highlighted target.
- Power-up battle (steps 84–99) needs the special-power picker (M7).
- APK is 325 MB (art 220 MB + sounds); split into a `.pck` or compress textures before Beta (M9).

---

## Log

### 2026-11-29: touch placement fixes (`0.6.2-alpha` rebuilt)
- Phone bug: the Flag and Cadet Soldiers could not be placed. A tap only counted on the footprint diamond, but a finger lands on the art above it. Now a tap on a green ghost's art (above-ground part) or footprint places it; a red ghost or any other tap moves the ghost there. The footprint is centred on the finger with round() (floor() slipped a cell for even footprints).
- Placement now ports BuildManager.isCellValidForBuild: cell flags LAND 1 / WATER 2 / NOBUILD 4 / LOCKED 8 / ROAD 16 / BUILDING 32 / PAVING 64 / warehouses 128-512 against the item's canBuildOn letters (L W N K R B P A V M). Terrain from the tileset build data, ROAD from roadData, PAVING from objects with terrainType "P" (bricks_red / bricks_pink plaza), BUILDING from other objects. Units (LPRM) go on roads and the plaza; flags/decorations (LP) on the plaza but not roads (user confirmed: follow the original data); buildings (L) only on free land.
- Store tab buttons are blank 165 px boxes 64 px apart: hit area is now a 64 px column around each icon. UI buttons use an alpha click mask from their art (no mask when the art is blank).
- Tutorial: waitForObjectPlaced (tut_step_placeBarracksServer) means the building finished; `placed` now also fires on reaching builtState (the bot used to build a second Barracks to satisfy it).
- New `--touch-test` (scripts/debug/touch_test.gd): inventory Flag, inventory Cadets, store Barracks (Military tab), Cadets on road, Cadets on bricks, Flag on bricks, Barracks on road (refused), Flag on road (refused) — taps only, screenshots with `--shots-dir`. Tutorial bot places by touch too (tap spot, tap ghost art, Select in the inventory) and closes popups first like a player.

### 2026-11-29: second fidelity pass after the v0.6.1 phone test (`0.6.2-alpha`)
- Battles work on touch: a full-screen STOP ColorRect ate every tap. The tutorial bot now drives battles, the invader portrait, the pre-battle bars and the campaign popup with real InputEventScreenTouch taps.
- Combat FX from Weapon_FX.swf (119 movieclips: grenade throws, muzzle flashes, hits, land/water/air misses, deaths) via tools/fx_export.py, played per weapon/delay like BattleUnit.onUnitFire/onUnitHit/onUnitMiss.
- Unit placement = formation point + image offset, bitmap centred (matches the video's land and sea units). Class icon only while highlighted, cyan/red GlowFilter selection, first unit pre-selected, ally portrait on the field, "Steele Uses Air Strike!".
- Sea: darken-pair wave shader (min of the two baked wave layers, screened over the blue base).
- Original screens ported: TutorialPopup narrator bar (slides in), TutorialArrow movieclip, invaderPick_menu_mc (portrait + sliding Attack / Ask For Help card, red invasion area), BattleSetupHudOverlay pre-battle (Available Allies / 0/1 Ally lineup, Available Units, Add Unit Below diamonds), PU_battleSelect2 campaign popup (chevrons, tokens, Krunsch victory movie, theatre cards), QuestManager QuestCard list + masked advisor + hint bubble.
- UI exporter: state frames (gotoAndStop) via "states" + UiScreen.goto_frame, flash mask layers (clipDepth) as clip rects, ColorMatrixFilter, depth-ordered parts, mirrored parts; swf_timeline skips mask layers.
- Scale: all flash UI 1:1 on a 766 px fullscreen stage (GameConfig.ui_scale), dialogs centred on visible art, no dim, icons never upscaled; HUD scaled the same; friend bar stretched to 9 slots with the dtab title tab sized like UsersBarUIItem.
- Placement: per-cell green/red footprint, half-transparent built ghost, tap-to-move / tap-ghost-to-place (no Godot buttons); land buildings only on "L" build cells from the tileset build data.
- Progress bar sized to its label (progressBarMinWidth 80 / Margin 18) at constant screen size.
- Quest popups wait while on the strategic map / battle; Victory shows over the battle; episode popup after Victory.
- Review tooling: tools/video_sheets.py (dense video sheets), tools/capture_sheets.py (every capture of a run tiled).

### 2026-11-28: fidelity pass after v0.6 phone test (`0.6.1-alpha` built)
- User verdict on v0.6: "looks like a PowerPoint slideshow". New rule: every change is verified by a windowed capture run compared with the video (`--tutorial-bot 500 --capture <dir>` + `--write-movie run.avi --fixed-fps 30`, `tools/compare_captures.py`, `--shots <dir> <n>` for any mode).
- Dialogs: one visible at a time (stack hides lower ones), pop-in tween, lighter dim; tutorial arrow hidden behind modals. Camera reference height 900 → 480 (default zoom matches t0032).
- Tutorial hint bubble rebuilt from PU_Speech art (portrait ring + bubble, mirrored for UPPER_RIGHT). Episode popup: correct title/body + episode artwork (catalog `episodes`). Placement buttons use game art. Contracts list regular units only. Victory shows reward cards. Missing stamp keys hidden.
- Battle: backgrounds are live SWF timelines (`tools/swf_timeline.py` → `bg_clips`, player `scripts/world/flash_clip.gd`; morph-shape seas baked to 24 cross-faded frames). Units drift (BattleUnit.setupDrift), ships face NW/SE (broadside) with wake clips, health bars placed per initBar/repositionBar on the real art bounds, unit bar class icons (`unit_classes`) + villain portrait.
- Tap actions: original DynamicProgressBarClip (ZGame symbol 1824, `data/ui/action_bar.json`) with the next state's `-actionMessage` over `-clientDuration`. Loot pickups (`scripts/ui/doobers.gd`, RewardPickup.as motion, catalog `loot`) for every gain incl. battle hits, auto-collected to the HUD.
- Locked (unexpanded) land objects can't be tapped. Run 4: steps 0–83, 0 script errors; video `build/captures/run4.mp4`.

### 2026-11-28: M6 tutorial runner, steps 0–83 (`0.6-alpha` built)
- `scripts/tutorial/tutorial.gd`: port of TutorialManager/TutorialStep (47 wait funcs → game events, branches, pause/resume on `_unlockTutorialOnStart`, rewind/advance/validate on load, event replay buffer of 1.5 s or 3 frames, so a long scene-load frame doesn't drop events).
- Tutorial UI: narrator bar, bouncing arrow, speech bubbles, dossier letter, episode cards, "allies joined", store tabs, camera moves.
- Desktop bot `-- --new-game --tutorial-bot [sec] [--tut-verbose]` plays the video's whole script through the real UI paths: 0 → 83 in ~2 min, 0 script errors, invasions Q6016/Q6019 and Krunsch C000 battles 1 and 2 (ally strike) won. It saves `user://snap_{43,63,83}.json`; `-- --load-save user://snap_63.json --tutorial-bot 600` resumes there.
- Fixes found by the bot: quest progress compared String vs int (`py_ne`), hidden quest-complete dialogs now still emit `quest_complete_popup`, the auto battle uses the tutorial's arrow unit and the ally strike, and the ally strike works before the first attack.
- Tests: oracle 58/58, smoke OK.
- Launcher icon is now the Empire Medal (`templates/img/epoints.png`), generated by `empires-godot/tools/make_icons.gd` on every build: 192 px legacy icon plus 432 px adaptive foreground/background (blue #1F4A8C).

### 2026-11-28: M5 core (desktop): battles, campaign map, allies, crew
- Battle scene with per-terrain backgrounds and masks, formations, HP bars, combat bar, weapon FX and sounds, AI turns, ally strike, victory/defeat. Desktop runs: Q6016 won (cadets vs cadets, Direct Hit / Glancing Blow), C000 island 1 played (cannon + cadets vs Zeppelin, land vs air).
- Strategic map:
  - 52 chapters; chapter order follows `-unlocks` from campaign camp001 (C000 → C003 → C004 …);
  - progress comes from `campaign.active[map].status >> 20`;
  - battle prompt, then the pre-battle unit/ally picker.
- Enemy fleet naming follows `battle_engine`: next odd `fleetN`, with the player fleet one before it. This lets A0A find its target fleet.
- Allies: friend-bar portraits, visiting via `loadWorld`, tending via `VisitorService.help` (tend types clear/tax/harvest/build → visitor rewards), crew via `RequestService.crewRequest` / `staffPosition`.
- Catalog grew to 919 items (ally islands, enemy fleets), 59 weapons and 154 FX. Art is 220 MB.
- Debug flags: `-- --battle Q6016 [--auto]`, `-- --campaign C000 [--ally] [--auto]`, `-- --map`, `-- --visit -1`.

### 2026-11-28: M5 in progress (feedback from the v0.4 phone test)
- The user's phone test of v0.4: objects vanished instantly on tap, the UI is not tidy yet, there were no sound effects.
- Fixed:
  - client-duration progress bar ("Clearing...", 2 s from the next state's `-clientDuration`) before the action commits, then a 1 s fade-out (`ProgressBarFx`, `WorldView.fade_remove`);
  - sound effects: `tools/sound_export.py` → 132 effects from GameSounds_0, BattleSounds, Sounds_UI and Sounds_UI_GPVP, plus 128 sound events in `data/sounds.json`;
  - `scripts/audio/sfx.gd` plays them on: state click/enter (TreeFall, RockClear, clearing, pouring, building, money), buttons (click1), dialog open/close, coins, XP, level-up, quest complete and placement. The HUD sfx toggle is saved.
- `tools/battle_export.py`:
  - battle backgrounds {Land,Sea,Air}{Top,Bottom}{Background,Foreground}, CombatMaskA/B, SplitScreenLine (stage 760x640);
  - StrategicMap_v3: background, 52 chapter regions (normal/done states + anchor), 30 path lines;
  - formations → `data/battle.json`.

### 2026-11-28: M4 playable home island (`0.4-alpha` built; phone run pending)
- `tools/world_export.export_catalog`:
  - 355 items (store items up to level 20 in Houses/Military/Industry/Government/Units/Decorations, their contract options, the starting props);
  - all state images and crop growth stages, 231 animations, 886 quest icons, resource icons;
  - `data/l10n.json` (32k en_US strings).
  - Art is 107 MB; the APK is 173 MB.
- The tap behaviour comes straight from the state-machine `className`:
  - SimpleClick → `setState`;
  - Dialog → contract screen (units or crops via `referenceValues/-referenceName`);
  - timed states → Work in Progress, or harvest when the timer has elapsed;
  - (Prop)FadeOut → `clear`.
  - Energy is checked against the click chain.
- Findings:
  - the save's expansion bitmask uses a 25-wide grid (`sizeX` 200 / 8); the terrain uses 14 per row (156 → 90);
  - after Q6016 the quest chain needs a battle, hence the M4 battle bridge (enemy marker → sim `resolveBattle` loop → victory/defeat).
- Desktop smoke run: 25 steps, 4 quests completed (Q0516, Q0531, Q6016 …), level 3, no script errors. Oracle tests still 58/58. Signed release built and verified. The phone was not connected for the run.

### 2026-11-28: M3 UI screens (`0.3-alpha`, desktop only)
- `tools/ui_export.py` generalises the HUD swf2xml pipeline to any SWF timeline symbol. Per screen it handles:
  - a root clip, hidden layers, buttons (actions) and parts (state layers toggled at runtime);
  - slots (runtime images);
  - templates: list items such as cards and rows, from placed instances or exported symbols like `UnitCard` and `crewCard`;
  - label rotation;
  - every text field as a live label addressed by instance path.
- 16 screens from the video:
  - from `displays/dialogs`: PU_Speech, PU_LevelUp, PU_QuestManager, PU_Quests (questCompleted_mc), PU_NameNation, PU_Crew, PU_Letter, PU_Victory (victory_solo), PU_FirstVictory, PU_Episode;
  - from `displays/screens`: PU_UnitsContract, PU_ResourceContract, ResearchUpgradeInProgressScreen ("Work In Progress"), PU_MasteryToken;
  - from ZGame: StoreWindow (984) and InventoryWindow (1085).
- Findings:
  - dialog art sits on each SWF's root timeline (one root clip);
  - store and contract cards are runtime-built from exported symbols;
  - tab icons, item icons and portraits are runtime-loaded (slots);
  - `ui/SpeedUpNotice.swf` is only a tooltip bubble; the real "Work In Progress" dialog is `ResearchUpgradeInProgressScreen`.
- Godot: `UiScreen`, `Dialogs` (modal stack, back button), `Feedback` (floating text, toasts). HUD: energy timer 10 pt, friend-bar title 15 pt.

### 2026-11-28: M2 headless game logic (`0.2-alpha`, desktop only)
- About 2,000 lines of GDScript in `scripts/sim/` port `game_settings`, `state_machine`, `quest_engine`, the user/world/store/visit/crew handlers of `empires-server.py`, and `battle_engine`. The session dictionary has the same shape as the flask session.
- `tools/record_oracle.py` imports the real server inside a flask test request context. It freezes `datetime`, sets a fixed uid (100001) and stubs other players' saves and socket logging. It records:
  - the `init_user()` template;
  - an RNG golden (4 seeds × 5,000 draws);
  - fixtures `home_island` (35 steps) and `battles` (18 steps).
- `tests/run_tests.gd` replays every step and deep-compares the response and the full session: **58/58 pass**. Game data loads in ~0.47 s and a Steele-sized save+load takes ~30 ms on desktop.
- Python semantics that had to be reproduced:
  - banker's `round()`;
  - float `/`;
  - `any([...])` evaluating every predicate;
  - stable sort in quest unlocking;
  - `int` vs `float` after JSON (normalised on load);
  - `str()` of states;
  - `cancel=None` behaving as falsy.
- Not ported (no offline meaning): PvP against other players' saves (occupation, pillage, neighbour repel, `attackHostId` challenges). Survival mode waits for M7.
- Debug panel: `-- --sim-panel`.

### 2026-11-28: M1 island objects (`0.1-alpha`, desktop only)
- `tools/world_export.py`:
  - generic item-URL manifest (`assets/game/…/X.swf/Sym.png` → `art/game/…/X/Sym.png`, SWFs exported on demand and cached);
  - state → image resolution (state machine `-imageType`, default `sw`);
  - animations (spritesheet grid, fps, root);
  - roads (straight segments → cells, 16 autotile symbols);
  - writes `data/island_initial.json`.
- Result: 507 objects, 31 visuals, 2 animations, 32 road cells. 47 files from Props, roads, Buildings_Start, Bldg_Buildup and Units_Land_Start, plus `CombatRootCharacter_SW.png`. 0 missing.
- Godot:
  - `scripts/world/iso.gd`: cell ↔ screen, image anchor;
  - `island_objects.gd`: y-sorted at the footprint front corner; `AnimatedSprite2D` idle animations; 170/255 darkening outside purchased expansions, as for terrain;
  - `road_layer.gd`;
  - `scripts/debug/asset_browser.gd`.
  - Debug user args: `-- --asset-browser [key]`, `-- --flash-zoom 0.25`.
- Verified against the M0 reference screenshot and video frames `t0016`, `t0548`, `t1354`: pixel-level match of anchoring, roads and draw order. 60 fps on desktop, also fully zoomed out.

### 2026-11-28: Reference video reviewed, roadmap re-planned as M0–M9
- Watched `Gameplay_from_0.mp4` (23:56, fresh start, Chromium 82) through 15 contact sheets (one frame every 8 s). It covers tutorial steps 0 to about 83 of 100. Mapped to data in PLAN.md Appendix C (65 rows, every step and quest id validated).
- Key frames `reference/flash/tutorial_video/tNNNN.png` (NNNN = seconds) are the visual reference for M1, M3, M4 and M6. Extracted with ffmpeg; image comparison uses `conda activate py310` (cv2, Pillow).
- Findings:
  - `allies/initial-island.json` has 507 objects (31 codes) and 32 roads covering the outer islands.
  - `allies/Steele-island.json` has 1,401 objects and 314 roads.
  - The tutorial has 100 steps using 105 distinct functions; AS3 `TutorialManager` is 1,621 lines and `TutorialStep` 1,078.
- New roadmap: M1 island objects · M2 headless logic · M3 UI · M4 playable island · M5 combat/campaign/allies + Steele · M6 tutorial · M7 feel + all content with art · M8 testing · M9 Beta. About 140–280 agent hours to Beta.
- Working mode: milestones one at a time with no parallel agents; desktop verification for M1–M4; phone deploy after M4.

### 2026-11-25: Alpha v0.01 signed release
- Release keystore created outside the repo; `build.py --release` signs via env vars and verifies with `apksigner` (v2 + v3 schemes).
- Version set to `0.01-alpha` (code 1). FPS logging limited to debug builds.

### 2026-11-25: Alpha running on phone
- Godot project, terrain renderer, camera, music, Android back/pause handling.
- HUD pipeline via swf2xml (8 panels, 44 generated files, embedded fonts).
- First debug APK (31 MB) installed and launched through `build.py --install --run`; 60 fps, 0.7 s start, no errors. Opening view matches the reference screenshot after the 1.2× stage-scale calibration.

### 2026-11-24: Toolchain + plan
- Analysis of repo, server logic and decompiled client (2,178 AS3 classes); PLAN.md written and revised to Alpha-first.
- Installed: Godot 4.7.2 Standard + export templates, JDK 17 (Temurin), Android SDK (platform-tools 37.0.3, build-tools 35.0.1, platform 35, NDK r28b, CMake 3.10.2). Godot editor settings point at JDK/SDK; `ANDROID_HOME` set.
- Reference screenshot of the Flash starting island saved to `reference/flash/`.
