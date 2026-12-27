# Empires & Allies — Android app (Raise The Empires)

A standalone Android app. The Raise The Empires server runs **inside the app** as a Java
port of the original Python server (`rte-java/`), and the game plays in a fullscreen WebView
with the Ruffle Flash emulator. You don't need Termux or internet to play.

The Java server was checked call-by-call against the Python server: recorded game sessions
(tutorial, building, a battle, a level-85 save) replay with identical results, and it answers
game calls ~10x faster. Saves from the earlier Python-based build are imported on first start
(the old database is kept as `save.db.imported`).

## Build (Android Studio)
1. Unzip this folder somewhere with a short path, e.g. `C:\dev\EmpiresAndAllies`.
2. Android Studio → **File › Open** → choose the `EmpiresAndAllies` folder → wait for *Gradle sync*.
   - If Studio offers to upgrade the Android Gradle Plugin, you can accept or ignore it.
3. Plug in your phone (USB debugging on) and press **Run ▶**,
   or use **Build › Build App Bundle(s) / APK(s) › Build APK(s)**.
   The APK ends up in `app/build/outputs/apk/debug/app-debug.apk`.

The **first build downloads the game files from GitHub (~600 MB)** into `rte-cache/`,
Later builds reuse them. Unused files are left out, so the APK is
about 300 MB.

**Shareable APK:** `.\gradlew assembleRelease` →
`app/build/outputs/apk/release/app-release.apk`. It is signed with the debug key, so it
installs anywhere with "install unknown apps" allowed. Debug builds show an FPS/server
readout; release builds don't.

## First launch on the phone
- It unpacks ~45 MB of server files once (a few seconds). Graphics, sounds and the game itself
  are read straight from the APK.
- Your save lives inside the app. Uninstalling the app deletes it.
  Installing a newer build over it keeps it.

## Options (`gradle.properties`)
- `rte.indonesian=true|false` turns the Bahasa Indonesia mod on or off.
- `rte.dir=C:/path/to/raisetheempires` uses a local git clone instead of downloading the zip.
  Use it if the automatic download fails:
  `git clone https://github.com/AcidCaos/raisetheempires` then
  `git checkout 46d53b261aff2e206443b81ce706cdf2aba7e752`.

## What's inside
| Path | What |
|---|---|
| `app/src/main/java/.../MainActivity.java` | Unpacks the game, starts the Java server, shows the WebView |
| `rte-java/src` | The game server, ported from Python (see `rte-java/DESIGN.md`) |
| `app/src/main/java/.../LegacySaves.java` | Imports saves from the old Python build |
| `rte-patch/` | Patched game SWF (built from `../tools/patch-src`), `/mobile` touch page, Ruffle 0.9 nightly, Indonesian mod |
| `app/build.gradle.kts` | Downloads the game, applies the patches and packs it all into the APK |


## Debugging
- Connect the phone, open `chrome://inspect` in Chrome on the PC, and inspect the game page.
- Server output shows in **Logcat** (filter `EmpiresApp`).
- If the app shows "Could not start the game", the error text is selectable; copy it and send it.

## In-game extras
- **Main menu:** continue, start a new game, keep several saves, export, import or erase them (erased saves stay in the trash for 7 days).
- **Touch:** drag the map with one finger, zoom with two, hold a building to see its info. Drag a new building into place and tap it to put it down. With the move tool, hold a building, drag it and let go.
- **Menu button** in the game: pause, settings (language, UI size, graphics, touch controls, sound), back to the main menu.
- **Home screen widget** with the game's logo, which starts the game.
- **"+" next to the medals** opens an "Add medals" menu.

## Known issues
- Some sound effects misbehave.
- A few buildings only show "Coming soon", because their files are missing from the archived game.
- Some fonts are replaced by a default font.

For how the port works and how to change the game's code, see the developer README one folder up.
