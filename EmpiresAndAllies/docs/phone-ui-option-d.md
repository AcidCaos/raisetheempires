# Phone UI, Option D: original layout, phone-fitted

Status: planned. Start this **after the performance work is done**. It touches some of the same classes (`MenuItem.as` is already patched for performance).

Design (chosen option): https://claude.ai/artifact/KtWczVtt5WCTmTTZG6mEAk#artboard-OptionD

## Goal

Keep every HUD piece where the original game puts it:
- stats at the top
- quests on the left
- friends bar at the bottom
- toolbar at the bottom-right
- settings column on the right
- wooden popups

Three things change:

1. Nothing sits under the camera cutout or the rounded corners. Safe inset: 32 px left and right, 8 px top, 12 px bottom (in landscape, at the 740×360 CSS viewport).
2. The HUD is about 1.3× bigger, so tap targets are about 40 CSS px or larger.
3. Popups always fit the screen. Today the campaign popup's "Main Ulang" button is cut off at the bottom.

## How the screen works today (read first)

- `rte-patch/templates/mobile.html`, `fitStage()` (about line 470):
  - The Flash stage height comes from the "UI size" setting: `UI_STAGE_HEIGHT = { normal: 750, large: 660, xlarge: 590 }`.
  - The stage width follows the screen aspect, and is never narrower than 4:3.
  - `#ruffle` is then CSS-scaled to fill the screen. Ruffle runs with `scale: "noScale"`, so the game's `stage.stageWidth/stageHeight` equal the box size.
- The HUD anchors itself to `stageWidth/stageHeight` in each `MenuItem` subclass's reposition handler.
- Popups center through `zlabs/displays/popups/PopUpBase.centerWithinStage()`.
- To patch a class:
  1. Copy it from `tools/decomp/scripts/<path>.as` into `tools/patch-src/<same path>.as` and edit it there.
  2. Build with `tools/build-swf.ps1`. Use `-Only core.ui.menuitem.SettingsUIItem,...` to rebuild only some classes while bisecting.

## Steps (in order; test after each)

### 1. Safe area: HTML only, no ActionScript

In `mobile.html`:

- Read the insets once in JS with a probe element:
  `<div id="safe-probe" style="position:fixed;visibility:hidden;padding:env(safe-area-inset-top) env(safe-area-inset-right) env(safe-area-inset-bottom) env(safe-area-inset-left)">`
  Then read them with `getComputedStyle(probe).paddingLeft`, and so on.
  - In landscape, use `max(env, 32)` for left and right, 8 for top and 12 for bottom.
  - Make this a setting (`safe: on/off`) in the existing settings panel, because some phones have no cutout.
- In `fitStage()`, size the stage against the safe rectangle instead of the window:
  ```js
  const availW = innerWidth - L - R, availH = innerHeight - T - B;
  const w = Math.max(Math.round(h * 4 / 3), Math.round(h * availW / availH));
  const s = Math.min(availW / w, availH / h);
  ```
  - Give `#stage` `padding: T R B L; box-sizing: border-box`. Its flex centering then keeps the box inside the safe rectangle.
- Check that the touch layer still maps correctly. `pressZoom()` and `getCanvas()` use `getBoundingClientRect()`, so a moved box is fine. Recheck anything that assumes `left = 0`.

Result: the right-hand settings column and the popup edges are no longer cut off. Black bars appear only in the cutout strips.

Optional later: draw the map under the cutout and keep only the HUD inside. Pass the insets to ActionScript through a new `ExternalInterface.addCallback("rte_setSafeInsets", …)` and add them in each reposition handler from step 3. Skip this unless the black bars bother you.

### 2. Popups always fit (fixes the cropped "Main Ulang")

Patch `zlabs/displays/popups/PopUpBase.as`, `centerWithinStage(stage)`:

- Measure the popup's natural size once (its `width`/`height` at scale 1, saved on first show).
- Set `scaleX = scaleY = Math.min(1, (stage.stageHeight - 20) / natH, (stage.stageWidth - 20) / natW)`, then center as it does now.
- Check how the `centerX`/`centerY` setters use the registration point. If they offset by width/2, use the scaled size.

The campaign screen in the screenshot may not be a `PopUpBase`. The candidates are `core/ui/menuitem/campaignMapMenu/CampaignMapMenuInfo.as` and `CampaignMapMenuGrid.as`. Find the class that owns the "Main Ulang" (replay) button by grepping its localization key or button name in `tools/decomp/scripts`. Then apply the same fit-and-center there.

Test the campaign popup, battle results, shop, inventory and quest popups at a stage height of 590.

### 3. Bigger HUD

**3a. Try the cheap way first.** The existing "UI size" setting already enlarges everything uniformly: `xlarge` = 590 px stage = 1.27×. With steps 1 and 2 done, popups no longer crop at that size, which was the main reason not to use it.

- Add a `phone` value of about 560 to `UI_STAGE_HEIGHT` and make it the default on phones.
- Look at it on a 740×360 device. If the map view is big enough, **Option D is done here**.

**3b. Only if 3a shows too little of the map:** scale the HUD instead of the whole stage.

1. Keep the stage at 750. Add `public static var hudScale:Number = 1.3;` to the already patched `core/ui/menuitem/MenuItem.as`.
2. In each item below, set `scaleX = scaleY = MenuItem.hudScale` on the root display object. Then fix the anchor math to use scaled sizes:

| Class (`core/ui/menuitem/`) | Code to change | Change |
|---|---|---|
| `SettingsUIItem.as` | `onReposition()`: `x = stageWidth - width + X_OFFSET(-11) + m_UIWidthOffset; y = Y_OFFSET(68) + …` | `width` is already scaled once `scaleX` is set. Scale `Y_OFFSET` too, and clamp `x <= stageWidth - width`. |
| `PlayerStatsUIItem.as` | `reposition(stage)`: `m_displayObject.x/y`, `stats_r.x = stageWidth + 2*offset` | Scale `m_displayObject`. `stats_r.x` is in local coordinates, so divide it by `hudScale`. Also fix `m_streakBonus` x/y. |
| `QuestsUIItem.as` | `onReposition()`: `y = stageHeight - YPOS(245)`; `m_maxWindowedIcons = (y - 140/280) / iconSpacing` | Multiply `YPOS` and `iconSpacing` by `hudScale`. |
| `ContextualBarUIItem.as` | `show()` / hide: bar `y = stageHeight - bar.uiHeight + NUDGE`; `FRIENDBAR_HEIGHT = 168` | Scale the friends, strangers and combat bars; use `uiHeight * hudScale`. Keep the `RepositionEvent`s in step, because other items listen to them. |
| `CombatBarUIItem.as` | `m_fullHeal.y = stageHeight - height - m_fullHeal.height` (about lines 303 and 311) | Use the scaled heights. |
| `OptionUIItem.as` | `m_UIOffset.x = stageWidth` (about line 358) | Check whether this owns the bottom-right toolbar; if so, scale and anchor it the same way. |
| `FriendsBarUIItem.as`, `UsersBarUIItem.as`, `StrangersBarUIItem.as` | listen to `REPOSITION_FRIENDBAR_RESIZE` | Check the scroll and page math after scaling. |

Hit areas scale with the display object, so tap targets grow without extra work.

**Performance:** do not undo the `MenuItem.visible` override. It takes hidden items off the display list, and that was the battle FPS fix. Scaling does not touch it.

### 4. Check on a device

- Build: `tools/build-swf.ps1`, then build and install the app.
- Use a 740×360 landscape phone with the perf overlay on (`?perf=1`). FPS and worst-frame time must not get worse than before.
- Checklist for each screen (island, battle, campaign popup, shop):
  - Nothing is cut off at any edge.
  - No button is smaller than about 40 CSS px.
  - Pinch-zoom, drag-to-pan and tap still hit the right spot.
  - Rotate and toggle fullscreen: everything re-fits (the `resize` and `fullscreenchange` events call `fitStage()`).

## Not covered

- An English/Indonesian language switch inside the game. That is a separate task; the mockup's ID/EN toggle is only for the design.
- New art. Option D keeps the game's own art and only resizes and moves it.
