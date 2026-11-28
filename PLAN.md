# Empires & Allies → Godot (Android) — Master Plan

Status: v4.2 · 2026-11-29 · roadmap M0–M9 (re-planned after the 24-minute reference video). M0–M4 done; M5 core and M6 tutorial steps 0–83 done on desktop; two fidelity passes after the user's phone tests (original-SWF screens everywhere, Weapon_FX combat effects, touch input verified by simulated taps); signed `0.6.2-alpha` APK built, awaiting the user's phone test. Build log, how-to and technical findings: [PROGRESS.md](PROGRESS.md).
Scope: rebuild Empires & Allies as a native, offline, single-player Android game in Godot 4, using this repository's server logic, game data (`gamesettings-converted.json`, `questsettings-converted.json`, `en_US.xml`) and the original SWF art.

---

## 0. TL;DR

- **Feasible: yes.** This is a client rewrite, not a conversion. The SWF client can't be run in Godot; it has to be rebuilt. The data, art and server rules carry over.
- **Engine: Godot 4.x, Standard edition (GDScript). Don't use Godot .NET.** C# export to Android is still marked *experimental* in the official docs. GDScript has no extra toolchain, and it's the language most Godot tutorials use.
- **Approach:** (1) a Python pipeline turns the SWFs and XML/JSON into Godot-ready PNG/WebP, spritesheets and data files. (2) The Flask server logic (~6k lines of Python) is ported 1:1 to GDScript as an in-process "local backend". (3) The client (isometric world, battles, UI) is rebuilt in Godot, using the decompiled AS3 as a reference spec.
- **M0 (Alpha APK) is done (2026-11-25).** `empires-alpha-v0.01.apk` has the home island terrain, island music and a static HUD, built and deployed automatically. It starts in 0.7 s and runs at 60 fps on a Galaxy A52s.
- **Roadmap (§10, re-planned 2026-11-28):**
  - M1 island objects · M2 headless game logic · M3 UI screens · M4 playable home island · M5 combat, campaign and allies (incl. Steele's island);
  - M6 full tutorial (first ~24 min) · M7 original feel + all content with art · M8 bug finding and playtesting · M9 Beta.
  - Scope comes from the reference video `Gameplay_from_0.mp4` (Appendix C).
  - **Progress (2026-11-29):** M1–M4 done in ~1 day of agent time; M5 core and M6 (tutorial steps 0–83, the whole video) done on desktop. Phone tests of `0.6` / `0.6.1` led to two fidelity passes (all UI from the original SWF symbols, combat FX, placement rules from BuildManager, touch-only test runs); `0.6.2-alpha` built. Next: the user's phone test, then M7.
  - **Working rules (user, 2026-11-28/29):** study the video densely and review every capture of a test run; every screen and animation comes from the original SWF + AS3 (never hand-built Godot widgets); follow the original game rules from the data (e.g. flags are LP: land or paving, not road); test input with simulated touch.
- **Estimated effort:** ~140–280 agent hours, ~12–20 weeks of calendar time to Beta, running milestones one at a time (~8–13 weeks with parallel agents).
  - Calibration: M0 was budgeted at 2–3 weeks for a solo developer and took ~1–2 hours with agents.
  - The limits now are the user's playtesting and the M7 content volume, not coding.
- **Distribution:** the art, names and design belong to Zynga. Build for personal/archival use and sideload the APK. Don't publish or monetize (see §3).

---

## 1. What I found in this repository

### 1.1 Overall shape

| Part | What it is | Size |
|---|---|---|
| `assets/ZGame.109338.swf` | The real game client (AS3). Decompiled with JPEXS: **2,178 classes, ~329k lines** | 2.4 MB |
| `assets/sol_assets_octdict/assets/` | Runtime art/sound SWFs and PNGs, laid out like the original CDN (`game/`, `displays/`, `ui/`, `sound/`, `images/`) | 527 files, 175 MB |
| `assets/sol_assets_unknown/` | Older/newer hashed variants of art SWFs | 364 files, 261 MB |
| `gamesettings-converted.json` | All game data: **3,990 items**, 85 levels, 71 state machines, 1,510 animations, 241 FX, 99 weapons, 876 speeches, 100 tutorial steps, 60 quest trees, 6 islands, 17 episodes, 139 sounds… | 13.6 MB |
| `questsettings-converted.json` | **1,663 quests** (requirements, tasks, rewards, sequels, intro speeches) | 4.0 MB |
| `assets/29oct2012/en_US.xml` | Localization strings (keys referenced by data and client) | 5.4 MB |
| `empires-server.py` + engines | Flask + AMF gateway: the authoritative game rules | ~6.2k lines Python |
| `test/` | pytest suites for battle, quests, state machine, server | ~1.2k lines |
| `allies/*.json` | Pre-made NPC neighbour islands | 7 files |
| `instance/save.db` | SQLite saves (`user_object` JSON blobs) | — |

### 1.2 Server side (what gets ported 1:1)

The client batches calls to `/flashservices/gateway.php` (AMF). `post_gateway()` dispatches **197 service methods**. About **52 have real logic** and 145 return `dummy_response()`, so they're stubs.

Real logic lives in:

| Python module | Lines | Responsibility | Godot target |
|---|---|---|---|
| `empires-server.py` | 2,892 | `initUser`, `performAction` (place/move/clear/sell/setState/speedUp/market/crew/randomRewards), buy items/expansions, energy refill, fleets, PvE challenges, invasions, survival mode, visiting/tending, tutorial progress | `sim/services/*.gd` |
| `battle_engine.py` | 1,427 | Damage formula, hit/crit/glance rolls, consumables (shield, accuracy, evasion, damage), AI best attack, rewards, upgrades | `sim/battle/battle_resolver.gd` |
| `state_machine.py` | 303 | Building/crop/factory lifecycles: `clickNext`, `autoNext`, durations, `checkState`, state rewards, tending | `sim/state_machine.gd` |
| `quest_engine.py` | 644 | Quest unlock/progress/complete, task actions, rewards, **seeded RNG** | `sim/quests/*.gd`, `sim/rng.gd` |
| `game_settings.py` | 285 | Lookups (item by name/code, state machine with `$define` substitution, reference items) | `autoload/GameData.gd` |
| `save_engine.py`, `save_migration.py` | 305 | Save load/store, backups, migrations | `autoload/SaveSystem.gd` |

Critical detail: combat and rewards use a deterministic **multiply-with-carry RNG** stored in the save:

```
z = 36969 * (z & 65535) + (z >> 16 & 65535) & 0xFFFFFFFF
w = 18000 * (w & 65535) + (w >> 16 & 65535) & 0xFFFFFFFF
r = (z << 16) + w & 0xFFFFFFFF
```

The port must reproduce this bit-for-bit, including the `floor(x*1000)/1000` truncation. GDScript `int` is 64-bit, so this is straightforward with explicit masks.

### 1.3 Client side (what gets rebuilt)

Decompiled AS3 by package (lines):

| Package | Lines | Contents | Rebuild notes |
|---|---|---|---|
| `core/managers` | 46.9k | TutorialManager, BuildManager, ZGameQuestManager, VisitorManager, CrewManager, PVPManager, PromoManager, MOTD, Virals… | Port the gameplay managers. Drop promo/viral/FB ones. |
| `displays/screens` + `displays/popups` | 107.9k | ~540 dialog/screen classes | Biggest chunk. Rebuild only the screens in scope, with a shared UI kit. |
| `core/ui` | 22.0k | HUD, bars, menus | Rebuild for touch. |
| `core/gamemode` | 20.2k | `battle/` (GMBattle, Battle, BattleAI, BattleUI, ConsumableSuggester), `strategic/`, `prebattle/`, `expansion/`, `island/`, `unitMove/` | Port behaviour closely. |
| `core/entities` | 19.5k | Component/behaviour system (BehaviorState, ProgressBar, Overlay, Pillageable, VisitHost…) | Map to Godot nodes/components. |
| `core/gameobjects`, `core/worlds`, `core/player` | 27.0k | GameItem, UnitItem, Fleet, IslandWorld, StrategicMap, BattleUnit… | Data models + world logic. |
| `rendering`, `as3isolib`, `Engine` | 14.3k | Isometric renderer, blitting, animation, roads tileset, quad tree | Replaced by Godot 2D (y-sort, TileMapLayer, AnimatedSprite2D). |
| `transactions` | 9.9k | 245 `T*` classes that wrap each service call | Become direct calls to the local backend. |
| `zlabs`, `zasp`, `com`, `fl`, `mx`, `by`, `br`… | ~40k | Zynga/Facebook infra, analytics, Flash UI components, tweening libs | **Not ported.** Use Godot equivalents (Tween, Control). |

### 1.4 Art: good news

Sample exports with `ffdec-cli` show:

- **Buildings, units, icons, HUD icons: embedded bitmaps (PNG)** named by symbol, e.g. `Buildings_MiniSeries046_Entry_Point.swf → MS46_Entry_Point_SW.png`. The data references them as `assets/game/.../File.swf/Symbol.png`, so a URL → file manifest is mechanical.
- **Animations: horizontal spritesheets.** Each `settings.animations.image[]` entry has `numFrames`, `frameWidth`, `frameHeight`, `fps`, `root.position` and the spritesheet URL. This maps directly to Godot `SpriteFrames` + `AtlasTexture`.
- **Units in combat** use `CombatRootCharacter` + per-direction animation (`_Anim_NE`, `_Anim_SW`) + weapon anchor points. All of this is in the item data.
- **Dialogs and screens: vector MovieClips with timelines** (e.g. `PU_battleSelect2.swf`: 47 shapes, 98 sprites, 34 text fields). These must be **rasterized** (JPEXS can export frames/shapes as PNG/SVG at 2×) and laid out again as Godot `Control` scenes. Expect the most manual work here.

### 1.5 Asset coverage audit

Across all `assets/...` references in both settings files:

- 713 distinct asset files referenced; **292 present** in `sol_assets_octdict`, 9 more findable in `sol_assets_unknown`, 412 missing.
- Weighted by symbol references, though: **18,298 of 19,392 (≈94%) resolve**. Most missing files are late-2012 content (`Seasons_October_2012.swf`, mini-series 051–058, feeds, alliance crests, MOTD banners, gift icons). The live community server has the same gaps.
- Plan: placeholder art + a "content availability" flag so items whose art is missing are hidden from the store by default (§6.5).

### 1.6 Things I did not do

- I did not launch the game in Chromium 82 myself. Instead, a reference screenshot (M0) and a 24-minute gameplay video from a fresh start (`Gameplay_from_0.mp4`, reviewed 2026-11-28) are used. The video is broken down in Appendix C, with key frames in `reference/flash/tutorial_video/`.
- The full AS3 decompile is in `reference/zgame_as3/` (git-ignored).

---

## 2. Engine choice: Godot 4 Standard (GDScript)

| | Godot Standard (GDScript) ✅ | Godot .NET (C#) |
|---|---|---|
| Android export | Stable, first-class | **Experimental** per official docs; needs .NET 9+ for Android |
| Extra install | None | .NET SDK + IDE |
| Learning material | Most tutorials, docs, examples | Fewer, and many assume desktop |
| APK size / startup | Smaller | Bundles .NET runtime |
| Porting from Python | Very close syntax (indentation, dicts, arrays) | Static typing, more ceremony |
| Performance for this game | Enough (2D, turn-based, data lookups) | Faster CPU, not needed here |

Decision: **Godot 4.x latest stable, Standard edition. Use static typing in GDScript** (`var x: int`) for speed and editor help.

Renderer: **Compatibility** (OpenGL ES 3 / WebGL2). It's best for 2D, has the widest Android device support, and the fastest startup. Pick it when creating the project.

### 2.1 What to install (Windows)

1. **Godot 4.x Standard, Windows 64-bit** from godotengine.org. It's a zip with no installer; unzip to e.g. `C:\Tools\Godot\`.
2. **Export templates**: in Godot, *Editor → Manage Export Templates → Download and Install*.
3. **JDK 17** (Eclipse Temurin 17). The installed `jdk1.8.0_361` is too old for Godot's Android export. JDK 8 can stay installed for other things; Godot only needs to point at 17.
4. **Android SDK**: easiest via Android Studio (SDK Manager), or the command-line tools. Install the platform-tools, build-tools and platform versions listed in Godot's *Exporting for Android* page for your Godot version.
5. In Godot: *Editor → Editor Settings → Export → Android*: set **Java SDK Path** (JDK 17) and **Android SDK Path** (usually `%LOCALAPPDATA%\Android\Sdk`).
6. Phone: enable Developer Options + USB debugging. Godot's one-click deploy (Android icon top right) installs a debug APK.
7. Release APK: create a keystore with `keytool -v -genkey -keystore empires.keystore -alias empires -keyalg RSA -validity 10000` and set it in the Android export preset. Back the keystore up; losing it means you can't update the installed app.
8. Tooling: keep using the `empires-env` conda env for the Python pipeline. JPEXS is at `C:\Program Files (x86)\FFDec\ffdec-cli.exe`. Optionally install the **GUT** addon from the Godot Asset Library for tests.

---

## 3. Legal and distribution constraints

- The community server code in this repo is GPLv3. **The game art, names, text and design are Zynga's** and are not covered by that licence.
- Target: personal/archival build, sideloaded APK, **no Play Store listing, no ads, no IAP, no online services**.
- Keep the Godot project source free of extracted assets (git-ignore `art/` and `data/`). Anyone with a copy of this repo regenerates them with the pipeline, the same way this repo already treats the SWFs.
- No Facebook/Zynga endpoints, IDs or tracking (zlabs/zasp/viral systems are dropped).

---

## 4. Target architecture

```
┌──────────────────────────────── Godot app (single process, offline) ───────────────────────────────┐
│                                                                                                    │
│  PRESENTATION (scenes)                                                                             │
│   world/  iso home island, placement, roads, camera      battle/  combat scene, units, FX, HUD      │
│   strategic/  campaign map, islands, episodes           ui/  HUD, dialogs, store, quests, speech   │
│        │  signals / calls                                                                          │
│        ▼                                                                                           │
│  BACKEND FACADE  (autoload `Backend`)                                                              │
│   Backend.call("WorldService.performAction", [step, obj, args]) -> Dictionary                      │
│   Same names and response shapes as the AMF services → 1:1 port of empires-server.py              │
│        │                                                                                           │
│        ▼                                                                                           │
│  SIMULATION (pure GDScript, no nodes, unit-tested headless)                                        │
│   state_machine · economy (costs/rewards/doobers) · quests · battle_resolver · ai · fleets ·       │
│   invasions · survival · visiting/tending · energy/ammo regen · expansion · market · crew         │
│        │                                                                                           │
│        ▼                                                                                           │
│  CORE SERVICES (autoloads)                                                                         │
│   GameData (settings/quests indexes) · SaveSystem (user:// JSON, migrations, backups) ·            │
│   Rng (MWC, bit-exact) · Clock (time source, anti-rollback) · Assets (url→res manifest, lazy load) │
│   L10n (TranslationServer) · Audio (sound events) · Events (global signal bus)                     │
└────────────────────────────────────────────────────────────────────────────────────────────────────┘
          ▲                                    ▲
          │ build-time                         │ build-time
  tools/build_data.py                  tools/export_assets.py (ffdec-cli)
  (settings/quests/l10n → data/)       (SWF → PNG/WebP + manifest + SpriteFrames)
```

### 4.1 Key design decisions

1. **Keep the server's data model and save format.** The Godot save is the same `user_object` JSON the Flask server stores. Benefits: Python logic ports line by line, existing tests and fixtures stay valid, and current `save.db` saves can be imported (§6.7).
2. **Keep raw settings keys (`-name`, `-code`, `_action`) at first.** Normalizing keys during the port adds bugs for no gain. Normalize later in one pass if needed.
3. **The Python server is the test oracle.** Every ported rule is checked against the Python implementation on the same inputs and seeds (§9).
4. **Backend facade with the original service names.** The UI calls `Backend.call("UserService.buyItem", ...)`, mirroring the `T*` transaction classes. That keeps the AS3 reference readable and leaves room for an optional remote backend later.
5. **Simulation has no scene dependencies.** It's plain `RefCounted` classes that only touch the save dictionary, GameData, Rng and Clock. That makes it headless-testable and safe to run on load (catch-up of timers).
6. **Data-driven presentation.** Item visuals, offsets, animations, FX, sounds, tooltips, speeches and tutorial steps all come from GameData. Don't hand-author per item.
7. **Mobile-first UI, not a pixel copy.** Same art and flow, re-laid out for touch and 16:9/20:9 landscape.

---

## 5. Godot project layout

Created at `empires-godot/` in this repo so the tools can read the settings and assets directly.

**Built so far (Phase A):** `scenes/main.tscn` (root only, everything built from data), `scripts/` `main.gd`, `game_config.gd`, `island_terrain.gd`, `camera_controller.gd`, `music_player.gd`, `hud.gd`, `shaders/terrain_tile.gdshader`; tools `tools/build.py` and `tools/hud_export.py`. The tree below is the target layout; files are moved into it as later phases need them (e.g. `camera_controller.gd` → `world/`, `hud.gd` → `ui/hud/`).

```
empires-godot/
  project.godot
  addons/gut/                      # test framework
  autoload/
    GameData.gd  SaveSystem.gd  Backend.gd  Rng.gd  Clock.gd
    Assets.gd    Audio.gd       Events.gd   L10n.gd  Settings.gd
  sim/
    util/       duration.gd  defines.gd  costs.gd  rewards.gd
    state_machine.gd
    quests/     quest_system.gd  task_progress.gd
    battle/     battle_resolver.gd  battle_ai.gd  consumables.gd  fleet.gd
    services/   user_service.gd  world_service.gd  pvp_service.gd  visitor_service.gd
                request_service.gd  survival_service.gd  data_services.gd
  world/
    iso.gd  island_world.tscn  world_object.tscn  placement_controller.gd
    road_layer.gd  camera_controller.gd  doober.tscn  progress_bar.tscn
  battle/
    battle_scene.tscn  battle_unit.tscn  weapon_fx.gd  battle_hud.tscn
  strategic/
    strategic_map.tscn  island_node.tscn
  ui/
    theme/  kit/ (panel, button, tab, list, tooltip, toast)
    hud/  store/  inventory/  quests/  speech/  levelup/  settings/  dialogs/
  data/        # GENERATED, git-ignored
  art/         # GENERATED, git-ignored
  audio/       # GENERATED, git-ignored
  tests/
    fixtures/  # oracle JSON from Python
    test_rng.gd  test_state_machine.gd  test_battle.gd  test_quests.gd  test_services.gd
tools/          # Python, run inside `conda activate empires-env`
  decompile_reference.py   export_assets.py   build_manifest.py
  build_data.py            build_l10n.py      convert_audio.py
  audit_assets.py          record_oracle.py   import_save.py
reference/      # git-ignored: decompiled AS3, reference screenshots/videos
```

---

## 6. Pipelines (build-time, Python)

All tools are idempotent, incremental (JPEXS exports are cached by SWF size/mtime and options in `reference/export_cache/`) and run from one command: `python tools/build.py` (flags in §10.0). M0 exported only what the Alpha uses (terrain tileset, island music, HUD); M1 adds the generic item manifest, and each later milestone adds the SWFs it needs. The script names below are the planned split; until then the steps live in `build.py` and `hud_export.py`.

### 6.1 Reference decompile — `decompile_reference.py`
- `ffdec-cli -export script reference/zgame_as3 assets/ZGame.109338.swf`
- Also export the `*_fla` timeline sprites of ZGame (HUD, store, combat bar, menus) as PNG frames for UI rebuild.

### 6.2 Art export — `export_assets.py`
- For each SWF under `sol_assets_octdict/assets` (plus `sol_assets_unknown` fallbacks):
  - `ffdec-cli -export image,symbolClass <out> <swf>`. Bitmaps come out named by symbol class.
  - For vector-only symbols (dialogs, some FX/props): `ffdec-cli -zoom 2 -format sprite:png -export sprite`, rasterized at 2× for phone DPI. Vector UI that contains text or runtime-toggled layers goes through the swf2xml pipeline in §6.9 instead.
- Output: `art/<swf path without .swf>/<Symbol>.png`, converted to **WebP (lossless for UI, lossy q≈90 for large building/terrain art)**.
- Trim transparent borders and record the trim offset so the original `-offset` values still line up.

### 6.3 Manifest — `build_manifest.py`
- Map every data URL `assets/game/buildings/Buildings_Start.swf/Bldg_Civ_Townhall_Flag_SW_Anim.png` → `res://art/game/buildings/Buildings_Start/Bldg_Civ_Townhall_Flag_SW_Anim.webp` (+ trim offset, size).
- Animations: from `settings.animations.image[]`, write a `SpriteFrames`-ready record (`frames`, `frameWidth`, `frameHeight`, `fps`, `root`). Build the `.tres` lazily at runtime or pre-bake for hot items.
- Unresolved URLs → `data/missing_assets.json` with a placeholder rule (by folder type).

### 6.4 Data — `build_data.py`
- Split `gamesettings-converted.json` into per-section files (`items.json`, `stateMachines.json`, `levels.json`, …) and `questsettings-converted.json` into `quests.json`.
- Precompute indexes: item by `-name`, item by `-code`, items by type/subtype, state machine by name, quest by `_name`, unit classes, weapons, FX, sounds.
- Write both JSON (debuggable) and a binary cache (`var_to_bytes`-compatible, or `.res`). Parsing 13 MB of JSON on a mid-range phone takes seconds; the binary cache loads much faster.
- Validate: every referenced item code / state machine / quest sequel exists; report dangling refs.
- Respect the existing mod system (`mods/mods.conf`, xmldiff patches) by applying active mods before export, so `gameRevision_*` variants stay selectable at build time.

### 6.5 Content availability
- Per item: `art_ok` = all its images resolve. Store/market hides items with `art_ok=false` by default (debug toggle shows them with placeholder art).
- `requiredDate` windows (2011–2012 limited editions): an option in Settings: "Limited editions: always available / follow calendar (replayed on 2012 dates) / hidden". Default **always available**, matching `mods/active-limited-edition`.

### 6.6 Localization and audio
- `build_l10n.py`: `en_US.xml` → Godot translation CSV (key,en) → imported as a `Translation`. Keep `{placeholders}` and convert Flash HTML text (`<b>`, `<font color>`) to BBCode for `RichTextLabel`. Other languages (`zh_CN.xml`) are optional later.
- Fonts: Phase A uses the four fonts embedded in `ZGame.swf` (`FuturaStdMediumEmbed`, `FuturaStdHeavyEmbed`, `FuturaStdCondExtraBdEmbed`, `CCSmashEmbed`); text fields reference device fonts that the client maps onto these. Fine for a personal build; swap for open fonts of similar weight if the build is ever shared. Add a CJK fallback if `zh_CN` is added.
- `convert_audio.py`: Godot imports MP3 directly (used for the island music in Phase A), so only SWF-embedded sounds need extracting (MP3/WAV). Map `sounds`/`soundEvents`/`buttonSounds` to Godot `AudioStream` resources and an `Audio.play_event(name)` API.

### 6.7 Save import — `import_save.py`
- Read `instance/save.db` (SQLite) → pick a session → run `save_migration.py` to the latest version → write `user_object.json`.
- Godot: "Import save" option in Settings reads it from shared storage or adb-pushed `user://`.

### 6.8 Oracle fixtures — `record_oracle.py`
- Import the Python engines directly (no HTTP) with a fake Flask `session`, feed scripted scenarios (place → click chain, harvest after N seconds, buy, battle turns with fixed seeds, quest progress), dump `{input_save, call, params, now, output_save, response}` to `tests/fixtures/*.json`.
- Also use `log.txt`-style world/battle logs from real play sessions as extra fixtures.

### 6.9 Vector UI export — `hud_export.py` (built in Phase A)
- Whole-symbol renders bake designer placeholder text, hidden alternate states and runtime image-loader boxes, so they can't be used directly. XFL export loses ids for inline shapes.
- `ffdec -swf2xml ZGame.swf` gives exact placements (depth, instance name, matrix), text-field formats and font names. The exporter strips all text placements plus configured hidden layers (by instance path), rebuilds two SWFs with `-xml2swf` (with and without the interactive buttons), renders panel backgrounds and buttons at 2× (PNG) plus SVG for origin offsets, and writes a layout JSON in which text becomes live Godot labels.
- Panel config supports: hidden layers (`name/child`, `#depth`), buttons → actions, label overrides (font, size, colour, outline), repeated runtime-created symbols (friend slots), and runtime-loaded icons from other asset SWFs.
- The same pipeline is the plan for every dialog/screen in M3. Details and symbol ids: PROGRESS.md.

---

## 7. Module-by-module port map

### 7.1 Simulation (from Python, 1:1)

| Python | GDScript | Notes |
|---|---|---|
| `game_settings.lookup_item_by_name/code`, `lookup_items_by_type_and_subtype`, `lookup_state_machine` (with `$define` substitution), `lookup_reference_item`, `lookup_visitor_reward` | `GameData` | Port `$Name:default` define resolution exactly. |
| `state_machine.click_next_state`, `check_state`, `lookup_state`, `parse_duration`, `do_state_rewards` | `sim/state_machine.gd` | Durations like `4h`, `2.0s`. `clientDuration` is presentation-only. |
| `quest_engine.*` (unlock, `handle_quest_progress`, `progress_*`, `do_rewards`, `activate_unlocked_quests`, RNG) | `sim/quests/`, `Rng` | Bit-exact MWC RNG with both `randSeed*` and `rewardRandSeed*` streams. |
| `battle_engine.*` (`battle_complete_response`, `init_battle`, `ai_best_attack`, `unit_roll`, `get_hit_value`, consumables, upgrades, rewards, `spawn_fleet`, `next_campaign_response`) | `sim/battle/` | Fixture-checked per turn. |
| `empires-server.perform_world_response` and handlers | `sim/services/world_service.gd` etc. | Keep the function names as dictionary keys in `Backend`. |
| `init_user`, `user_response` | `user_service.gd` → new game | Starting resources (`coins 5000`, `zcash 15`, `energy 25`…), initial island from `allies/initial-island.json`. |
| `save_engine`, `save_migration` | `SaveSystem` | Atomic write (tmp + rename), rolling backups (last 5), save on every mutating call (debounced) and on `NOTIFICATION_APPLICATION_PAUSED`. |
| AMF dummy handlers (145) | not ported | Fire-and-forget calls the new UI doesn't make. |

### 7.2 Client behaviours (from AS3 reference)

| AS3 reference | Godot implementation |
|---|---|
| `as3isolib`, `rendering/*`, `IslandWorld`, `QuadSpatialManager` | `world/iso.gd` (grid ↔ screen math matching the original tile size), `Node2D` with **y-sort** for objects, terrain as masked `Sprite2D` tiles (`island_terrain.gd`, built in Phase A), `TileMapLayer` (isometric) for roads, culling via `VisibleOnScreenNotifier2D` or a custom grid |
| `RoadTileSetManager`, `Road` | Road autotiling from neighbour mask using exported road tiles |
| `GameArtComponent`, `AnimationComponent`, `ImageModifierComponent` | `world_object.tscn`: base sprite by direction + state `imageType`, overlay `AnimatedSprite2D`s from `animations` |
| `BehaviorState`, `ProgressBarComponent`, `OverlayComponent`, cursors (`Cursor_Hammer`…) | Object components: progress bar, state icon, tap handling, client-side `clientDuration` animation before committing the backend call |
| `BuildManager`, placement, `canBuildOn`, `sizeX/sizeY` | `placement_controller.gd`: ghost preview, footprint validity, rotate, confirm/cancel buttons (touch) |
| Doobers (reward pickups) | `doober.tscn`: spawn, bounce, auto/tap-collect, fly to HUD counter |
| `core/gamemode/battle` (GMBattle, Battle, BattleUI, BattleAI, ConsumableSuggester) | `battle/`: turn flow, target selection, weapon anim + FX at anchor points, damage numbers (`DamageIndicator`), consumables bar, retreat/defeat/victory screens |
| `StrategicMap`, `Island`, `PlayerCampaign`, episodes | `strategic/`: scrollable map, island nodes, episode gating |
| `TutorialManager`, `TutorialStep` (100 steps) | Tutorial runner: arrows, highlights, forced actions, speeches |
| `ZGameQuestManager`, quest bar, `ZQuest` | Quest bar (left side), quest dialog, task progress, "buy task" |
| Speeches (876) / conversations (63) | Speech bubble + advisor portrait dialog, queued |
| `VisitorManager`, `CrewManager` | Visit NPC allies' islands (from `allies/*.json`), tend, crew auto-fill offline |
| Store `GS_Store_fla`, inventory `GS_InventoryDialog_fla`, `marketmenu`, `buildCategories` | Store and inventory screens, categories and filters from data |
| Level-up, energy/ammo regen, expansions | HUD + dialogs |

### 7.3 Dropped or stubbed features

Facebook/social (feeds, stream publish, gifting UI to real friends, invites), PvP (real players), clans/alliances, domination mode, death match, leaderboards, MOTD promos, cross-promos, FB credits, viral surfacing, Zlingshot presence, analytics. Where a quest or task depends on them, auto-complete it or replace it with an NPC-ally equivalent (decided per quest in M7's quest audit).

---

## 8. Mobile adaptation

- **Orientation/resolution:** landscape only. Base viewport 1280×720, stretch mode `canvas_items`, aspect `expand`. Safe-area margins for notches.
- **Input:** one-finger drag = pan; pinch = zoom (snaps to `-zoomValues` from settings); tap = primary action; **long-press = tooltip** (replaces mouse hover); placement uses on-screen confirm/rotate/cancel buttons instead of hover + click. Android back button closes the top dialog, then asks to quit.
- **UI scale:** touch targets ≥ 48 dp. Dialogs are rebuilt from rasterized 2× art as 9-slice panels; text is real `Label`/`RichTextLabel`, not baked bitmaps.
- **Performance budget (mid-range phone, 2 GB RAM):**
  - Load art per need (home island set, battle set) through `Assets` with an LRU cache. Don't preload all 3,990 items.
  - Pack frequently used small sprites (icons, HUD) into atlases at build time.
  - Target 60 fps on the home island with ~300 objects. Cap animations off-screen (original used `animationCullZoom`).
  - Cold start < 5 s with the binary data cache.
- **App size:** expect 150–300 MB of WebP art. Fine for a sideloaded APK. If it grows too big, split into the APK plus an external `.pck` loaded at startup.
- **Lifecycle:** save on pause/background; on resume, run timer catch-up through the simulation (crops matured, energy regenerated).
- **Clock:** offline game uses the device clock. `Clock` stores the last seen time and ignores backward jumps, so changing the date can't rewind state, and caps forward jumps for regen only if you want anti-cheat (optional, off by default).

---

## 9. Testing and verification strategy

1. **Port the existing pytest suites** (`test/battle_test.py`, `quest_test.py`, `state_machine_test.py`, `empires_test.py`) to GUT tests with the same inputs and expected values.
2. **Oracle parity tests:** for each fixture from `record_oracle.py`, run the GDScript backend on `input_save` + call + fixed `now` and seeds, then deep-compare `output_save` and `response` with the Python result. Any diff is a bug.
3. **RNG golden test:** 10k draws from known seeds must match Python exactly.
4. **Data validation in CI:** `build_data.py --check` fails on dangling references; `audit_assets.py` reports coverage and must not regress.
5. **Headless runs:** `godot --headless -s addons/gut/gut_cmdln.gd` in GitHub Actions next to the existing Python workflow.
6. **Visual checks:** an in-game **Asset Browser** debug scene to view any item by code, cycle directions/states/animations, and compare against reference screenshots from the Flash version.
7. **Device testing:** at least one low-end (2–3 GB RAM) and one current Android phone, every milestone.

---

## 10. Roadmap: milestones M0–M9 (re-planned 2026-11-28)

The roadmap was re-planned on 2026-11-28 into the user's nine milestones, after reviewing the 24-minute reference video `Gameplay_from_0.mp4`. It is a fresh start of the community server played in Chromium 82.

Appendix C is a timestamped walkthrough of that video. It maps every moment to the tutorial step, quest and milestone involved. Full-resolution key frames (`tNNNN.png`, NNNN = seconds) and contact sheets are in `reference/flash/tutorial_video/`. They are the visual acceptance source for M1, M3, M4 and M6.

**What the video teaches.** In its first 24 minutes the game shows nearly every system:
- island building and clearing;
- contracts, crops and rent;
- crew staffing and quests;
- about 20 dialog types;
- two scripted invasions;
- a dossier letter;
- a visit to Steele's island;
- the strategic map and two Captain Krunsch campaign battles, one with an ally strike.

The tutorial run in the video covers steps 0 to about 83 of 100 (`tut_step_krunsch1EndPauseTutorial`). Steps 84–99 are the power-up battle that follows.

The tutorial is the most tightly coupled part. Its 105 step functions place arrows and stencils on specific buttons in specific screens, lock input and rewind or advance on reload. That is why it comes after the world, UI and combat are stable.

**How estimates are given.**
- *Agent time:* active Claude work (code, exports, builds, checking frames and logs).
- *Calendar:* elapsed time, including the user's playtesting and decisions.
- Since 2026-11-28 the user runs milestones **one at a time, without parallel agents** (to save tokens).
- For M1–M4, everything is verified on the desktop. The first phone deploy is after M4.
- Builds stay automated (`tools/build.py`). The user doesn't need the Godot editor (§10.0).

### 10.0 Build automation

One command, run inside `conda activate empires-env`:

```
python tools/build.py [--skip-export] [--no-apk] [--release] [--install] [--run] [--desktop] [--test]
```

1. Export assets from the SWFs (JPEXS command line) and generate `data/*.json`.
2. `Godot_v4.7.2-stable_win64.exe --headless --path empires-godot --import`
3. `--test`: run the GUT tests and oracle fixtures headless (from M2).
4. Debug: `--export-debug "Android" build/empires-alpha.apk`. `--release`: `--export-release` to `build/empires-alpha-v<version>.apk`, signed with the release keystore passed through `GODOT_ANDROID_KEYSTORE_RELEASE_*` environment variables, then verified with `apksigner`.
5. `--install`: `adb install -r`. `--run`: launch the app, print game log lines (`adb logcat -s godot`), save a phone screenshot.

Checks that don't need the user:
- desktop frames (`--write-movie`), compared against the reference key frames with OpenCV/Pillow (`conda activate py310`);
- headless tests;
- on the phone, `adb exec-out screencap`, `adb logcat`, and scripted `adb shell input` smoke tests.

### Milestone overview

| M | Name | APK | Agent time | Calendar (one at a time) | Status |
|---|---|---|---|---|---|
| M0 | Alpha "Home Island": terrain, music, static HUD | `0.01-alpha` | ~1–2 h | done | ✅ 2026-11-25 |
| M1 | Player island with all trees and objects placed | `0.1-alpha` | 4–8 h | 1–2 days | ✅ 2026-11-28 (desktop) |
| M2 | Game logic, no graphics (headless sim) | `0.2-alpha` | 10–20 h | 3–5 days | ✅ 2026-11-28 (desktop) |
| M3 | Refine game UI (all screens from the video) | `0.3-alpha` | 12–24 h | 4–6 days | ✅ 2026-11-28 (desktop) |
| M4 | Playable home island (no tutorial) | `0.4-alpha` | 16–30 h | 1–1.5 weeks | 🟡 desktop done, APK built; phone run pending |
| M5 | Combat, campaign, allies (incl. Steele's island) | `0.5-alpha` | 24–45 h | 1.5–2.5 weeks | 🟡 core done 2026-11-28; original battle FX, pre-battle setup and campaign popup 2026-11-29 (`0.6.2-alpha`) |
| M6 | Full tutorial (first ~24 minutes of play) | `0.6-alpha` | 12–24 h | 4–7 days | 🟡 steps 0–83 done 2026-11-28 (desktop bot, simulated touch); fidelity passes → `0.6.2-alpha` 2026-11-29; phone run pending |
| M7 | Original look and feel + all content with art | `0.7-alpha` | 40–80 h | 3–5 weeks | |
| M8 | Bug finding and gameplay testing | `0.8-rc` | 20–40 h | 3–6 weeks (human-paced) | |
| M9 | Beta release | `0.9-beta` | 4–8 h | 2–4 days | |
| | **Total to Beta** | | **~140–280 h** | **~12–20 weeks** | |

That is ~8–13 weeks if parallel agents are used for M2, M3, M5 and M7. The total is higher than the v3 estimate because M7 now covers all content with art and M8 is an explicit testing phase. Re-check the numbers after M1 and after M4.

Each milestone ends with a desktop-verified build. From M4 on, each also ends with a signed APK on the phone. Bump `version/name` and `version/code` in `export_presets.cfg` and `config/version` in `project.godot`, and append to the PROGRESS.md log.

---

### M0: Alpha APK "Home Island" — ✅ delivered 2026-11-25 as `v0.01-alpha` (~1–2 h agent time)

The app installs and starts on the phone. It shows the home island terrain (all six `islands` entries, with the darker tint outside the starting expansions), plays `islandmusic` and shows the static HUD. Pan, pinch, zoom buttons, music toggle, back-button dialog and pause/resume work. The signed release build is `build/empires-alpha-v0.01.apk` (29.2 MB): 0.7 s cold start, 60 fps, 244 MB RAM on a Galaxy A52s.

Still open: the user's hand checks (music by ear, two-finger pinch, back button, a 10-minute session). Details and gotchas: PROGRESS.md.

---

### M1: Player island with all trees and objects (agent 4–8 h · 1–2 days) — ✅ done 2026-11-28 as `0.1-alpha` (desktop-verified)

**Goal:** the starting island looks like the Flash version's first frame (`t0008.png`, without the speech bubble). Every tree, rock, bush, brick pile, damaged building, hut, parked unit and road is in place, drawn in the correct order, and the outer islands carry their own props.

**In scope**

| Area | What | Source |
|---|---|---|
| Island data | `allies/initial-island.json`: 507 objects (31 item codes: 24 tree/plant/bush types, 4 rocks, 2 brick piles, `Small Island Hut` ×2, `Small Bungalow Damaged` ×5, `Barracks 01 Damaged`, `vehicle11`, `infantry01`) and 32 road cells. Positions span x 14–99, y 10–97, so they cover the outer islands too. Written to `data/island_initial.json` with each item's art resolved | `allies/`, `settings.items` |
| Asset manifest | Generic URL → file mapping for **all** items (`assets/game/props/Props.swf/Prop_Rock_02_SW.png` → `art/game/props/Props/Prop_Rock_02_SW.png`), plus `-offset` and size. Only the SWFs M1 needs are exported now, but the exporter and manifest are generic, so later milestones only add SWFs. Uses the cached `ffdec_export`/`symbol_files` in `build.py` | §6.2–6.3 |
| Iso math | `world/iso.gd`: cell ↔ screen conversion, consistent with the terrain math already in `island_terrain.gd` (tile = 4×4 cells of 64 px). Derived from AS3 `as3isolib`/`IsoMath` and `GameArtComponent` (how `-offset` and footprint `sizeX/sizeY` anchor the image) | AS3 reference |
| World objects | `world/world_object.gd`: base image by direction (`sw`/`se`/…) and state `imageType`; overlay animations from `settings.animations` (flags, idle units) as `AnimatedSprite2D`. Y-sorted object layer | `settings.animations` |
| Roads | Road layer with autotiling from a neighbour mask, using the exported road tiles | AS3 `RoadTileSetManager` |
| Debug | **Asset Browser** scene: show any item by code, cycle directions/states/animations, footprint grid overlay. Opened with a debug flag on desktop | — |
| Performance | Off-screen culling. Animations paused when the camera is far out (original `animationCullZoom`) | — |

**Out of scope:** tapping objects, any logic, placement, UI changes.

**Exit criteria**
- [x] Desktop frame at the default zoom matches the reference (`home_island_start_1920x1080.png`, `t0016`): object anchoring, road tiles and draw order line up pixel for pixel in a side-by-side crop (2026-11-28). Note: `t0008` is the "Episode 1: The Face of Evil" intro popup, not the island.
- [x] Zoomed-out frame matches the outer-island props (palms, grey and brown rock clusters, darkened) in `t0548` and `t1354`.
- [x] All 507 objects resolve to art (0 missing; 47 files from 5 SWFs plus 1 PNG).
- [x] Asset Browser shows every M1 item (31 visuals) with the footprint grid aligned.
- [x] Desktop runs at a steady 60 fps at default zoom and fully zoomed out. Import has no errors.

---

### M2: Game logic, no graphics (agent 10–20 h · 3–5 days) — ✅ done 2026-11-28 as `0.2-alpha` (desktop-verified)

**Goal:** the complete server rule set runs inside Godot, headless, and gives the same results as the Python server for the same inputs, clock and seeds.

**In scope**
- Autoloads: `GameData`, `Rng` (bit-exact MWC), `Clock`, `SaveSystem`, `Backend`. Also an `Events` signal bus.
- Simulation ported 1:1 from Python (§7.1):
  - state machine;
  - costs, rewards and doobers;
  - levels/XP;
  - energy and ammo regeneration;
  - buy/use/sell items, expansions, market and crew;
  - quests (unlock, progress, rewards, sequels);
  - `battle_engine` (damage, rolls, consumables, AI, rewards, campaign progression);
  - invasions;
  - visiting and tending;
  - tutorial progress bookkeeping.
- New game: `init_user` with the initial island.
- Save: same `user_object` JSON as the server, atomic writes, rolling backups.
- `tools/record_oracle.py` (inside `empires-env`) produces fixtures: the scenarios from the video (clear, place/build, contracts, harvest, rent, quest chain Q0516 → Q0531 → …, both invasions, the Krunsch battles with fixed seeds).
- Headless test runner `tests/run_tests.gd` (no addon). `build.py --test` records fixtures and runs everything.
- Debug sim panel on desktop (call any `Backend` service, inspect the save).

**Out of scope:** any visual change except the debug panel.

**Exit criteria**
- [x] RNG golden test: 4 seeds × 5,000 draws of both MWC streams match Python bit for bit.
- [x] All oracle fixtures pass, deep-equal on response and full session:
  - `home_island`, 35 steps: new game, place/build/train/clear/harvest/rent, services, inventory, move, visiting Steele, energy refill, reload.
  - `battles`, 18 steps: first invasion Q6016, Cape Pleasant I and II, Air Strike N04, Steele ally strike A0A.
  - The python pytest suite (53 tests) still passes. Its `init_battle` unit cases exercise paths the oracle replays cover end to end, so they were not duplicated in GDScript.
- [x] A new-game save matches Python `init_user`: oracle step 0. The template is generated from `init_user()` itself.
- [x] Save and load of a 1,401-object save (Steele-sized) takes ~30 ms on desktop.

---

### M3: Refine game UI (agent 12–24 h · 4–6 days) — ✅ done 2026-11-28 as `0.3-alpha` (desktop-verified)

**Goal:** every screen seen in the video exists as a real Godot screen, built from the original art, laid out for touch, with live text. Screens can run on fake data, but behave like the original: open/close, tabs, paging, scrolling, back button.

**Screens and widgets** (from the video; key frame in brackets)
- **HUD (fix known issues):** population label overlap, empire emblem, quest-bar icons, energy timer size, bonus meter, the "NEW TASK" and "Progress!" side toasts (`t0048`, `t0304`).
- **Speech bubbles with advisor portraits:** Scarlett, builder, general, officer (`t0008`, `t0600`). Queued, with a Continue button.
- **Build menu:** 9 category tabs (favourites, housing, military, industry, government, units, decorations, power-ups, expansion), item cards with cost, lock state and requirements, paging (`t0024`, `t0216`, `t0376`, `t1368`).
- **Quest dialog:** "My Quests" list, giver portrait, task rows with progress and icons, reward box. **Goal Completed** popup (`t0056`, `t0360`).
- **Contract screens:** Barracks units (timer, cost, class icons, locked cards) and Farm crops (`t0064`, `t0752`).
- **Level-up** (`t0072`), **Name your Empire** (`t0176`), **Work in Progress** with Finish for 1 cash (`t0808`), **Staff your Parliament** (crew slots) (`t0904`).
- **Inventory** with tabs (`t1048`, `t1088`), **Add Allies** (`t0720`), **Classified** dossier letter (`t0616`).
- **Enemy invaded** popup (Attack / Ask for Help) (`t0560`), **Victory** (`t1168`), **Mastery Token** (`t1272`), **campaign island popup** (`t1104`, `t1184`).
- **Floating feedback text:** −1 Energy, +XP, +coins and so on (`t0040`, `t0240`). Tooltips appear on long-press.
- **UI kit** (`ui/kit/`): 9-slice panels, tab bar, paged grid, toast, floating text, button sounds. **Dialog manager**: modal stack, back button closes the top dialog.

**How:** generalise `tools/hud_export.py` (swf2xml pipeline, §6.9) from HUD panels to one config entry per screen (dialog SWFs in `ui/` plus `ZGame` symbols), with buttons, hidden layers, label overrides and runtime icons. Look up texts in `en_US.xml` (l10n pipeline §6.6).

**Out of scope:** combat UI (battle bar, pre-battle and ally pickers), which belongs in M5. Real data wiring, which belongs in M4.

**Exit criteria**
- [x] 16 screens export through `tools/ui_export.py` (configs in `tools/ui_screens*.py`) and open with `-- --ui <id>`:
  - speech, level-up, store, inventory, units contract, farm contract;
  - quests, quest complete, name your empire, crew, dossier letter;
  - victory, first victory, episode, work in progress, mastery token.
  - Each was checked side by side against its key frame. Name your Empire, Victory, Mastery Token, Work in Progress, Staff your Parliament, speech and level-up match closely.
  - Runtime images (item icons, portraits, tab icons, episode art) are empty slots until M4.
- Moved to M5, since they only appear with combat and allies: "Enemy invaded" (Attack / Ask for Help), the campaign island popup, Add Allies.
- [x] Dialogs are centred and scaled to fit (≤ 1.25×) at any aspect. Remaining nit: the friend-bar title outline still touches the population label.
- [x] `Dialogs` modal stack: dim layer, a `close` action closes, and Android back closes the top dialog before the quit prompt.

---

### M4: Playable home island, tutorial off (agent 16–30 h · 1–1.5 weeks) — 🟡 desktop done 2026-11-28, signed `0.4-alpha` built; phone run pending

**Goal:** a new game starts on the M1 island, and the user can play the home-island loop seen in the video with real rules (M2) and real screens (M3). Quests progress through the normal quest system instead of the tutorial script.

**In scope**
- **Tap actions.** Objects use the M2 state machine:
  - clear tree, rock or debris for −1 energy, earning XP/wood, with clearing sounds;
  - construction: place → clear land → 3 clicks ("1/3 Pour Foundation");
  - collect rent;
  - plant/harvest crops;
  - contracts (train units, timer, "deploy");
  - Finish now for cash.
- **Placement controller.** Ghost preview with green/red footprint, rotate, confirm/cancel buttons (touch), `canBuildOn`, move/sell/store.
- **Doobers** fly to the HUD counters. Level-up popup. Energy regen with the HUD timer. Population capacity (Parliament).
- **Quests:** chains from the video (Q0516, Q0531, Q6011, Q0591, Q0671, Q0611, Q0571, Q0633, Q1011, Q0521, Q0691 …) unlock, progress and pay out. Quest bar icons. NEW TASK toasts.
- **Other systems:** inventory placement (Empire Flag), expansions, crew slots filled by buying (allies come in M5). Zoom/full-screen task (Recon Mission).
- **Save and sound:** save on every change and on pause; timers catch up on resume. Sound effects from `soundEvents`/`buttonSounds`.
- **Desktop smoke test:** a scripted run of build → clear → harvest → quests for N minutes, with no errors.
- **First phone deploy since M0:** `build.py --install --run`, the phone checks (including M0's open checks), then a signed release `0.4-alpha`.

**Out of scope:** invasions and combat (M5); the tutorial script (M6); social features.

**Exit criteria**
- [x] Desktop: the M4 rows of Appendix C work through the real tap path:
  - build: place → 3 clicks;
  - clear trees, rocks and damaged buildings;
  - barracks contract → harvest;
  - farm → plant → harvest; rent;
  - store, inventory placement, quests with icons, toasts, level-up and goal-completed popups;
  - work in progress (finish/stop);
  - zoom/full-screen quest actions.
  - The first invasion (Q6016) and other PVE fights resolve through a battle bridge: an enemy marker that runs the real `resolveBattle` turns in the sim. The battle scene comes in M5.
- [ ] A 30-minute play session on the phone: no errors in logcat; the save survives kill/restart; timers catch up. **(pending: phone not connected on 2026-11-28)**
- [x] Desktop smoke test (`-- --new-game --smoke 60`) passes: 25 steps, 4 quests completed, level 3, no script errors. Oracle tests still 58/58.
- [x] Signed `build/empires-alpha-v0.4.apk` built (173 MB, v2+v3, same certificate as v0.01). Install over v0.01 pending the phone.

---

### M5: Combat, campaign, allies incl. Steele's island (agent 24–45 h · 1.5–2.5 weeks) — 🟡 core done 2026-11-28 (desktop), shipped together with M6

**Goal:** everything in the video that involves fighting or other empires works: home-island invasions, battles, the strategic map with episode 1 (Captain Krunsch / Cape Pleasant), and offline NPC allies, Steele first.

**In scope**
- **Screens moved from M3:** "Enemy invaded" popup, campaign island popup, Add Allies. Same pipeline: a config entry in `tools/ui_screens_more.py`.
- **Invasions:** enemy marker on the home island (`t0080`, `t0560`) → Attack. "Ask for Help" falls back to an NPC ally.
- **Battle scene** (`t0104`, `t0576`, `t1128`):
  - land, sea and air lanes, with unit sprites and per-direction animations;
  - weapon FX at anchor points;
  - target selection with "Great/Fair Target" and class-matchup symbols;
  - Direct Hit / Glancing Blow, damage numbers, loot pickups;
  - battle bar with unit cards;
  - retreat, victory and defeat screens.
  - Results come from the M2 `battle_resolver` (deterministic seeds).
- **Pre-battle unit picker** ("Available Units", Add, Fight) and **ally picker**, with the ally strike consumable (Steele, `N04`) (`t1112`, `t1192`, `t1216`).
- **Strategic map:** episode map, villain portraits, island popups (battle 1 of 2, Army vs Air Force, Land vs Navy), locked islands, Return Home, Mastery Tokens, show/hide available battles (`t1088`, `t1104`, `t1264`).
- **NPC allies:**
  - friend bar filled from `allies/*.json` (Steele, Natalie, AcidCaos, TheDevs …);
  - **visit Steele's island:** 1,401 objects and 314 roads, rendered with the M1 renderer; visitor energy 5; tend for honor; "No more work can be done today"; Return Home (`t0632`–`t0712`);
  - crew staffing by allies (Steele joins the Parliament crew, `t0912`);
  - "Add Allies" replaced by choosing NPC allies.
- **Audio and episodes:** battle music (`battlemusic`). Episode 1 playable end to end; later episodes come in M7.

**As built (2026-11-28)**
- Battle scene (`scripts/battle/battle_scene.gd`):
  - per-terrain backgrounds clipped by CombatMaskA/B, the split line, letterboxed like the video;
  - units in `settings.formations` playing their ne/sw idle animations, BattleBar HP bars, the CombatBarMenu bottom bar;
  - tap a unit then an enemy (Great/Fair/Poor target labels); every turn is a real `resolveBattle` call;
  - weapon fire/hit/miss FX and sounds, Direct Hit / Glancing Blow / Critical Hit texts, death FX;
  - AI turns, ally strike (A0A), retreat, battle music, victory/defeat.
- Invasions: an enemy marker opens the "The Enemy has invaded!" Attack / Ask for Help popup, then the battle (the M4 instant-resolve bridge remains only for the smoke test).
- Strategic map (`strategic_map.gd`):
  - StrategicMap_v3 art with chapter regions (normal/done/locked) and the villain marker on the current chapter;
  - battle prompt (BattlePromptV2 menu): "Cape Pleasant I, battle 1 of 2, Army vs Air Force, Fight Now!";
  - pre-battle unit picker and ally picker (`pre_battle.gd`) → `beginNextCampaign` → battle.
- Allies (`visit.gd`): NPC allies with portraits in the friend bar; tap to visit; Steele's island renders all 1,401 objects; 5 visitor energy; tending pays the visitor rewards; Return Home.
- Crew: the Parliament `CrewDialog` state opens Staff your Parliament (Buy for 3 / Hire Friends → Steele joins → Finish Building).
- Sound effects throughout, matched to the video's audio (see PROGRESS.md "Sound design").
- Not yet: survival mode, power-up consumables picker, art-faithful pre-battle overlay (BattleSetupHudOverlay); these go to M7.

**Exit criteria**
- [ ] Both invasions and both Krunsch battles in Appendix C can be played without the tutorial and give the same results as the Python oracle for the same seeds.
- [ ] Visit to Steele's island at ≥ 45 fps on the phone; tending pays honor; returning home works.
- [ ] A battle runs on the phone at 60 fps with no errors; retreat and defeat paths work.

---

### M6: Full tutorial, first ~24 minutes (agent 12–24 h · 4–7 days) — 🟡 steps 0–83 done 2026-11-28 (desktop), signed `0.6-alpha` built

**Goal:** a brand-new game plays exactly like the video. It runs the scripted tutorial from Scarlett's first line to the end of the Krunsch battles, then continues with the power-up battle (steps 84–99), which comes just after the video ends.

**In scope**
- Port `TutorialManager` (1,621 lines) and `TutorialStep` (1,078 lines), plus the highlighter, stencil and arrow components:
  - all 100 steps and all 105 functions;
  - `showBar`, `arrowTarget`/`arrowAttach`, stencils, `pickLock`/`pickUnlock`;
  - the wait-for-X conditions (store, market buy, object placed/built, contract screen, quest completion, battle events, strategic-map clicks, neighbour visit);
  - `-rewindOnRefresh`/`-advanceOnRefresh`/`-validateClientStep` resume behaviour across app restarts.
- Scripted content:
  - first invasion (Q6016) and second invasion with the class-icon lesson;
  - Dark Alliance dossier (`Quest_Q1045_End` letter);
  - Steele visit;
  - invite-friends step, replaced by an "allies joined" beat;
  - Krunsch battles 1 and 2 with ally selection;
  - power-up battle (`C004`).
- UI element ids: every M3/M5 widget the tutorial points at gets a stable id (the AS3 `sendEvent`/`UI_*` names).

**As built (2026-11-28)**
- `scripts/tutorial/tutorial.gd` ports TutorialManager/TutorialStep over `settings.tutorial.step`:
  - 47 wait funcs mapped to game events; all funcs of a step start together; the first matching wait advances to its `-branch` or the next step;
  - one player action can satisfy consecutive steps (events are buffered for 1.5 s or 3 frames and replayed into the next step);
  - `pauseTutorial` hands control back to the quest chain until a quest with `_unlockTutorialOnStart` starts (Q6016 → 15, Q0633 → 44, Q6019 → 47, QV00A → 64);
  - resume via `-rewindOnRefresh`/`-advanceOnRefresh`/`-validateClientStep`;
  - narrator bar (Scarlett), bouncing arrow on the `arrowTarget`/`arrowAttach` object, speech bubbles, letters (dossier), episode cards, "allies joined" beat, store tab switching, camera moves.
- Desktop acceptance bot (`--new-game --tutorial-bot`, `scripts/debug/tutorial_bot.gd`) plays through the real UI paths:
  - steps 0 → 83 in ~2 min, 0 script errors, Q6016/Q6019 invasions and both Krunsch battles won (the second with Steele's ally strike);
  - `--load-save user://snap_63.json` resumes from snapshots it saves at the pause steps 43/63/83; `--tut-verbose` logs every event.
- Not yet (→ M7): locks and stencils are visual only (not enforced); steps 84–99 (power-up battle, after the video ends) need the special-power picker; art-faithful arrow/highlight components.

**Exit criteria**
- [ ] Every row of Appendix C plays in order in a new game, with the same speech, arrow target and dialog as its key frame.
- [ ] Killing the app at any step and restarting resumes correctly (rewind/advance rules).
- [ ] Tutorial completes; the save is then identical in shape to a non-tutorial M4/M5 game.

---

### M7: Original look and feel + all content with art (agent 40–80 h · 3–5 weeks)

**Goal:** the game feels like Empires & Allies, not just a game that follows its rules, and it contains all the content whose art exists (scope chosen by the user, 2026-11-28).

**Feel**
- Animation, FX and sound parity: idle animations, construction scaffolds, weapon FX, doober tweens, camera easing, `clientDuration` timings, button sounds.
- Animated water: a shader port of the original Pixel Bender `OceanFilter`.
- Loading screen (`t0000`). Long-press tooltips. Haptics.

**Content**
- All buildings, decorations, units, upgrades, research, mastery, mech lab, black market and mystery crates with art.
- All 17 episodes and survival mode.
- Levels up to 85.
- Mini/mega-series events with art.
- `requiredDate` limited editions, following the option in §6.5.
- **Quest audit:** every quest chain either completes or is auto-completed or rewritten when it depends on social features (§7.3).

**Exit criteria**
- [ ] Content-availability report: every item with `art_ok=true` is buyable and works; the store hides the rest.
- [ ] Quest audit shows no blocked chains.
- [ ] A side-by-side "feel" review against the video, signed off by the user.

---

### M8: Bug finding and gameplay testing (agent 20–40 h · 3–6 weeks, human-paced)

**Goal:** find and fix bugs systematically. This phase is long on purpose: much of its time is the user playing.

**Automated**
- Simulation fuzzing: random valid action sequences, compared with the Python oracle.
- Quest-completability audit.
- Save round-trip and upgrade-from-older-version tests.
- Tutorial resume at every step.
- Phone soak with `adb shell monkey`.
- Profiling on a low-end phone (2–3 GB RAM): memory caps, load times, battery.

**Manual**
- Scheduled play sessions by the user.
- In-game **Report bug** button that zips the save, the last log lines and a screenshot to shared storage for `adb pull`.

**Fix loop:** triage list in PROGRESS.md, a regression test for every fixed bug.

**Exit criteria**
- [ ] No open crash or save-corruption bugs.
- [ ] 2 weeks of the user's normal play without a blocker.
- [ ] Performance budgets in §8 met.

---

### M9: Beta release (agent 4–8 h · 2–4 days)

- Version `0.9-beta`, signed with the same key.
- Upgrade over every earlier alpha keeps saves.
- Release notes and an install guide (sideload).
- If the APK is too large, split it into the APK plus an external `.pck`.
- 1.0 comes later, after the Beta's feedback.

---

### What happened to the old phases

| v3 phase | Now in |
|---|---|
| A | M0 |
| B (asset pipeline, Asset Browser) | M1 (manifest and browser), rest as needed per milestone |
| C (static island) | M1 |
| D (data + sim core) | M2 |
| E (home gameplay) | M4 |
| F (UI kit, screens) | M3 |
| G (quests) | M2 (rules) + M4 (UI/flow) |
| H (combat), I (campaign), K (allies) | M5 |
| J (tutorial) | M6 |
| L (content breadth) | M7 |
| M (polish/release) | M7 (feel) + M8 (performance) + M9 (release) |

---

## 11. Risks and mitigations

| Risk | Impact | Mitigation |
|---|---|---|
| UI volume (~540 screen/popup classes, vector art) | Schedule | Rebuild only in-scope screens; generic data-driven dialog templates; rasterize via JPEXS rather than redraw. Phase A proved the swf2xml pipeline (§6.9) on the HUD; each new screen is mostly a panel config (hidden layers, buttons, labels). |
| Client-only rules hidden in AS3 (placement rules, battle visuals timing, quest UI conditions) | Behaviour drift | Read the matching AS3 class before building each feature; compare with reference videos. |
| Python logic has bugs/TODOs (e.g. `base_damage = 25 # TODO tier difference`, sell refunds, speed-up cost) | Fidelity | Port as-is first for parity, then fix in GDScript with a changelog; check against the wiki where unsure. |
| Missing art (~6% of references, mostly late 2012) | Content gaps | Placeholders + hide in store; scan `sol_assets_unknown` and the revision-history repo for more. |
| Data load time / memory on phones | UX | Binary cache, split sections, lazy art loading, LRU. |
| Iso math/offsets off by a few pixels | Visual polish | Terrain constants locked in M0; object anchoring checked against key frame `t0008` in M1; Asset Browser overlay grid. |
| Learning Godot from scratch | Speed | Optional: the official "Your first 2D game" tutorial (2–3 h); builds are automated, so editor skills are nice to have, not required; GDScript is close to Python. |
| Tutorial tightly coupled to UI (105 step functions point at specific widgets, lock input, rewind on reload) | M6 slips, or M3/M5 need rework | Tutorial comes after world, UI and combat (M6). M3/M5 give every widget a stable id named after the AS3 `UI_*` events. Appendix C rows are the M6 acceptance script. |
| Scripted battles must replay identically (first invasion, Krunsch) | Tutorial breaks or gets stuck | Battle results come only from the bit-exact `battle_resolver` (M2) with recorded seeds; oracle fixtures for each scripted battle. |
| Combat "feel" (timing, FX, camera) differs from the original | Feels like a clone, not the game | Frame-by-frame comparison with the video battles (key frames 1:44, 9:28, 18:48, 20:16); timings from AS3 `GMBattle`/`BattleUI`. |
| M7 content volume ("everything with art") | Schedule | Per-feature batches with the content-availability report; the quest audit decides auto-complete vs rewrite; M8 starts only when M7's report is green. |
| Scope creep (PvP, clans, multiplayer) | Never finishing | Out of scope until the Beta (M9) ships. The `Backend` facade keeps a remote backend possible later. |
| Licensing of assets | Legal | Personal/archival only, never published (§3). |

---

## 12. Alternatives considered

| Option | Verdict |
|---|---|
| **HARMAN AIR SDK**: package `ZGame.swf` into an Android APK | Fastest way to get the original client on a phone, but the backend still has to run somewhere (Python can't run inside AIR), the UI is built for a mouse on a ~760 px browser frame, and the client has Facebook/ExternalInterface dependencies. It doesn't produce a maintainable game. |
| **Ruffle** (Flash emulator) | AS3 support isn't complete enough for a 2.4 MB AS3 client of this size, and it's still a browser experience. Useful as a fallback viewer only. |
| **Termux port** (already linked in README) | Plays the existing game on Android through a browser. Fine for nostalgia today; not a native app. |
| **Godot .NET (C#)** | Rejected: Android export is experimental (§2). |
| **Unity / other engines** | Heavier, licence terms, no advantage for a 2D isometric game; Godot is free and open source. |

---

## 13. Immediate next steps

1. ✅ Godot 4.7.2 Standard, export templates, JDK 17, Android SDK (build-tools 35.0.1, platform 35, NDK r28b, CMake 3.10.2), Godot editor paths set.
2. ✅ Phone connected over USB debugging (Galaxy A52s).
3. ✅ Reference screenshot of the Flash starting island and HUD (`reference/flash/`).
4. ✅ Phase A: `empires-godot/`, `tools/build.py`, island terrain, music, static HUD → signed `empires-alpha-v0.01.apk`.
5. ✅ Reference video reviewed; roadmap re-planned as M0–M9 (§10, Appendix C).
6. ✅ M1 → M4, one at a time, verified on the desktop; v0.4 phone-tested by the user (feedback → progress bars, sound FX).
7. ✅ M5 core + M6 tutorial 0–83 (desktop bot), signed `empires-alpha-v0.6.apk` (325 MB), launcher icon = Empire Medal.
8. ✅ v0.6 and v0.6.1 phone-tested by the user → fidelity passes: original-SWF screens (narrator, arrow, invader pick, pre-battle, BattleSelect, quest dialog), Weapon_FX combat effects, touch battles, BuildManager placement rules, UI scaled to the fullscreen stage; `--touch-test` and touch-driven tutorial bot; signed `empires-alpha-v0.6.2.apk` (497 MB).
9. **User installs v0.6.2 by hand and plays** (checks in PROGRESS.md), then M7: remaining UI gaps (wood counter, quest card arrow frame, inventory), power-up battle steps 84–99, enforced tutorial locks/stencils, then content; APK size (`.pck` split) by M9.
10. Back up `C:\Users\Admin\.empires-signing\` (release key).
11. Commit the work on a branch when asked (nothing is committed yet).

---

## Appendix A: Key numbers

| Metric | Value |
|---|---|
| Items (`settings.items.item`) | 3,990 (1,516 buildable parts, 1,366 buildables, 343 baddies, 117 consumables, 115 buildings, 88 upgrades, 83 island groups…) |
| Quests | 1,663 |
| State machines | 71 |
| Animations | 1,510 |
| FX / weapons | 241 / 99 |
| Levels | 85 |
| Speeches / conversations | 876 / 63 |
| Tutorial steps / step functions | 100 / 105 |
| Sounds / sound events | 139 / 128 |
| Islands / episodes / quest trees | 6 / 17 / 60 |
| AMF service methods handled / with real logic | 197 / ~52 |
| Client AS3 classes / lines | 2,178 / ~329k |
| Server Python lines (+ tests) | ~6.2k (+1.2k) |
| Referenced asset files present / symbol refs resolvable | 301 of 713 / ≈94% |

## Appendix B: Implemented service calls to port first (priority order)

1. `UserService.initUser`, `UserService.tutorialProgress`, `UserService.setSeenFlag`, `UserService.saveOptions`
2. `WorldService.performAction` (place, setState, clear, move, sell, speedUp, add/list/remove market, staffPosition, decoCrewBuyOnce, randomRewards), `WorldService.updateRoads`, `WorldService.loadWorld`
3. `UserService.buyItem`, `buyItems`, `useItem`, `buyExpansion`, `purchaseEnergyRefill`, `buyQuestTask`, `purchaseContractUnlock`
4. `WorldService.addFleet`, `spawnFleet`, `resolveBattle`, `assignConsumable`, `exitBattle`, `beginNextCampaign`
5. `PVPService.getUsersInvaderChallenges`, `createRandomFleetChallenge`, `loadChallenge`, `occupationPlace`, `pillage`, `acceptFriendRepel`, `rejectFriendRepel`, `cancelUnstartedChallenge`, `retrieveNeighborRepelChallenge`
6. `SurvivalModeService.loadSurvivalMode`
7. `VisitorService.help`, `accept`, `decline`; `RequestService.partRequest`, `crewRequest`
8. `UserService.streakBonus`, `setWorldName`, `WorldService.genericString`, `viewZoom`, `stopMayhemEvent`

## Appendix C: First 24 minutes walkthrough (from `Gameplay_from_0.mp4`)

This is a fresh game on the community server (Chromium 82). The key frame for each row is `reference/flash/tutorial_video/tNNNN.png`, where NNNN is the time in seconds. "M" is the milestone that implements the row. A row with M6 alongside other milestones means its systems come in the other milestones and the tutorial script wires them together in M6.

| Time | What happens | Tutorial step / quest | M |
|---|---|---|---|
| 0:00 | Loading screen | — | M7 |
| 0:08 | "Episode 1: The Face of Evil" intro popup (`t0008`); then from 0:16 the damaged island and Scarlett: "Our beautiful island! Destroyed! Commander, you must lead us back to glory!" | `tut_step_start`, `tut_step_startSpeech` | M1 (island), M3 (speech), M6 |
| 0:24 | Build menu opens on the Military tab, arrow on Barracks | `tut_step_openStore`, `tut_step_buyBarracks` | M3, M4, M6 |
| 0:32 | "Place the Barracks foundation on the ground" (green footprint) | `tut_step_placeBarracksClient` | M4 |
| 0:40 | "Click on it three times to finish building", −1 Energy per click | `tut_step_buildBarracks` … `tut_step_buildBarracks3` | M4 |
| 0:48 | "The enemy never sleeps… look for new Tasks on the left", NEW TASK toast | `tut_step_barracksQuestComplete`, Q0516 | M4, M6 |
| 0:56 | Quest **Boot Camp**: train Cadet Soldiers | Q0531, `tut_step_setupTrainCadets` | M3, M4 |
| 1:04 | Barracks contract screen (Cadet Soldiers 3 min, 100 coins; other units locked) | `tut_step_waitForContractScreenCadet`, `tut_step_addArrowToCadet` | M3, M4 |
| 1:12 | "You've reached Level 2!" (Parliament now available) | levels | M3, M4 |
| 1:20 | "More enemy forces have landed along the coast!" Enemy marker on the beach | `tut_step_startFirstInvasion`, Q6016 | M5, M6 |
| 1:28 | Quest **Invasion!**: repel the attacking forces | Q6016 | M5 |
| 1:44 | First battle: Cadet Soldiers vs enemy cadets, "Fair Target", +XP/coins | `tut_step_firstInvasionCombatSequence` | M5 |
| 2:16 | Back home. Quest **Empire Spirit**: place the Empire Flag from the inventory | Q6011, `tut_step_placeFlagStart` | M4, M6 |
| 2:56 | "Congratulations! Name your Empire!" | `tut_step_newNationViral` | M3, M6 |
| 3:20 | Quest **Rebuilding Hope** (builder): Small Island Huts in the Housing tab | Q0591, `tut_step_openStoreHouses` | M4 |
| 3:36 | Build menu, Housing tab | `tut_step_buyHouse` | M3 |
| 4:00 | "Damaged Barracks: Click to Clear" → −1 Energy, +XP, +wood | — | M4 |
| 4:32 | "Tree: Click to Clear" | — | M4 |
| 4:40 | "Barracks: Click to deploy Cadet Soldiers" | — | M4 |
| 5:04 | "Small Island Hut: 1/3 (Click to Pour Foundation)", "Progress!" toast | `tut_step_placeHouseEnd` | M4 |
| 5:36 | Quest **Cannon Building** (general): build a second Barracks, train 2 Cannon Artillery | Q0671 | M4 |
| 6:00 | Rebuilding Hope: Goal Completed (200 coins, Share Rewards) | Q0591 | M3, M4 |
| 6:08 | Quest **Feed the Troops!** (officer): build a Farm, plant Corn | Q0571, `tut_step_buildFarm` | M4 |
| 6:16 | Build menu, Industry tab (Farm, Lumber Mill, Oil Well, Ore Mine …) | `tut_step_openStoreFarms` | M3 |
| 6:24 | "Farm: 0/3 (Click to Clear Land)" | `tut_step_placeFarmClient` | M4 |
| 6:56 | **At The Ready!**: Goal Completed (50 wood) | Q0611 | M4 |
| 7:12 | Barracks contract: Cannon Artillery | — | M3, M4 |
| 8:24 | Quest **Recon Mission**: full screen, zoom out, zoom back in | Q0633, `tut_step_zoomStart` | M4, M6 |
| 8:56 | Zoomed out: outer islands with trees and rocks | — | M1 |
| 9:20 | "The Enemy has invaded!" (Attack / Ask for Help) | `tut_step_invasion2RepelClick` | M5 |
| 9:28 | Battle 2: Cannon Artillery vs Vintage Tank. "Direct hit! Match up these class symbols…" | `tut_step_invasion2SelectUnit` … `tut_step_invasion2FlashClassIcons` | M5, M6 |
| 9:36 | "Direct Hit!" / "Glancing Blow!" | `tut_step_invasion2Wait2` | M5 |
| 10:00 | "Here's some information we've pulled together from the wreckage of that Tank" | `tut_step_darkAllianceStart` | M6 |
| 10:08 | **Classified** dossier: the Dark Alliance, "The Raven" | `tut_step_darkAllianceDossier` | M3, M6 |
| 10:16 | "I just heard Commander Steele survived the attack. He might make a powerful ally." | `tut_step_steeleVisitStart` | M5, M6 |
| 10:32 | Visiting Steele's empire (airfield, harbour, city) | `tut_step_steeleVisitClick`, `tut_step_steeleVisitWorldLoaded` | M5 |
| 11:20 | Tending Steele's island: +Honor, Visitor Energy | `tut_step_steeleVisitTendComplete` | M5 |
| 11:52 | "No more work can be done today", Return Home | `tut_step_steeleVisitReturHome` | M5 |
| 12:00 | "Add Allies" / invite friends | `tut_step_inviteFriendsViral` | M5 (NPC allies), M6 |
| 12:24 | Quest **Support of the People**: collect rent from 2 Small Island Huts | Q1011 | M4 |
| 12:32 | Farm contract screen (Corn 5 min; others locked) | `tut_step_arrowCorn` | M3, M4 |
| 12:56 | Quest **Harvest Time**: harvest the Corn | Q0521 | M4 |
| 13:04 | Quest **The Voice of the People**: build a Parliament (Government tab) | Q0691 | M4 |
| 13:28 | **Work in Progress**: Ask for Help / Finish for 1 cash | — | M3, M4 |
| 14:24 | Parliament placed: "Parliament: 0/3 (Click to Clear Land)" | — | M4 |
| 15:04 | **Staff your Parliament**: 3 crew slots, Buy or Hire Friends | — | M3, M4 |
| 15:12 | "Steele has joined the crew of your Parliament", Finish Building, population cap 300 | — | M5 |
| 15:52 | "The officers would like to reward the troops' hard work with a shipment of Watermelons" | — | M4 |
| 16:32 | Quest **On the Offensive**: complete the Cape Pleasant I campaign | QV00A, `tut_step_krunsch1Start` | M5, M6 |
| 17:28 | Inventory (decorations, parts) | — | M3, M4 |
| 18:08 | Strategic map: "Click on the Enemy Portrait and select Fight Now! to engage Captain Krunsch" | `tut_step_krunsch1StratMap`, `tut_step_krunsch1IslandClick` | M5, M6 |
| 18:24 | Cape Pleasant I popup: Battle 1 of 2, Army vs Air Force | `tut_step_krunsch1ClearAndProgress` | M5 |
| 18:32 | Pre-battle "Available Units": select Cannon Artillery, then Cadets, then Fight | `tut_step_krunsch1SetupBattle` … `tut_step_krunsch1FightButtonClick` | M5, M6 |
| 18:48 | Battle vs Zeppelin Airship, "Great Target!" | `tut_step_krunsch1BattleEndClient` | M5 |
| 19:28 | **Victory!** (+XP, coins, Liberty Bond) | `tut_step_krunshc1ExitBattle1` | M5 |
| 19:44 | Battle 2 popup: "Return Fire", Land vs Navy | `tut_step_krunsch1Battle2IslandClick` | M5 |
| 19:52 | "Before going into battle, you should pick allies": Available Allies (Steele) | `tut_step_krunsch1AlliesStart` … `tut_step_krunsch1AlliesAllyNext` | M5, M6 |
| 20:16 | "Steele is a level 6 ally": ally strike used | `tut_step_krunsch1AllyUsed` (`N04`) | M5 |
| 21:04 | Victory with ally reward | `tut_step_krunsch1AllyCombatExit` | M5 |
| 21:12 | "You got a Mastery Token!" | `tut_step_krunsch1EndPauseTutorial` | M5 |
| 21:20 | Builder: "We're gonna need a lot more wood… How about we set up a Lumber Mill?" | — | M4, M6 |
| 21:28 | Strategic map: Cape Pleasant battles completed, next island locked | — | M5 |
| 22:48 | Build menu, Power-ups tab (Air Strike, Field Repairs, Explosive Ammo, Tactical Nuke …) | (power-up tutorial follows: `tut_step_powerUpStart` …) | M3, M7 |
| 23:04 | Build menu, Expansion tab | — | M4 |
| 23:28 | Leaderboards button: "Coming Soon… Leaderboards!" | — | M3 (stub) |
