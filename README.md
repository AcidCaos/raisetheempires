# FlashBrowser

A modern Android web browser that plays **Adobe Flash** content: real Flash Player 16
running inside a Chrome-style Material 3 browser.

FlashBrowser renders web pages with the phone's Android System WebView (Chromium). Every
`<embed>` / `<object>` SWF on a page runs in Adobe's own Flash Player 16.1.115 library, hosted
by a custom NPAPI plugin host written for this app. It was built to play Flash games (mainly
*Empires & Allies* through the RaiseTheEmpires server) on today's phones, and it plays other
Flash content too.

---

## APK specifications

| | |
|---|---|
| **Package** | `app.flashbrowser`, version 0.1.0 (code 1) |
| **Minimum OS** | API 24, Android 7.0 Nougat |
| **Target OS** | API 28, Android 9 Pie (compiled against API 37, Android 17) |
| **Compatible CPU** | `armeabi-v7a` (32-bit ARM); `arm64-v8a` (64-bit ARM / AArch64) devices whose OS still supports 32-bit `armeabi-v7a` apps |
| **APK native ABI** | `armeabi-v7a` (runs in 32-bit mode on `arm64-v8a` devices) |
| **Language** | Java (app, UI), C++17 (native plugin host, NDK) |
| **Web engine** | Android System WebView (Chromium) |
| **Flash engine** | Adobe Flash Player 16.1.115 for Android, bundled in the APK |
| **Plugin API** | NPAPI with Android ANP extensions (not PPAPI) |
| **UI toolkit** | Material Components 1.14 (Material 3), AppCompat 1.8, AndroidX Preference |
| **Build tools** | Android Gradle Plugin 9.5.3, Gradle 9.6.0, NDK 28.2, CMake 3.22.1, JDK 17+ |
| **Signing** | Release build is signed with the debug key (personal side-loaded build) |

### CPU compatibility (armeabi-v7a and arm64-v8a)
`libflashplayer.so` exists only as 32-bit ARM, and a process can only load libraries of its
own architecture, so the APK is built for `armeabi-v7a`. That doesn't limit it to 32-bit
phones: most `arm64-v8a` (AArch64) devices are backwards compatible with 32-bit apps. Their
CPU and Android support both ABIs (`ro.product.cpu.abilist` lists
`arm64-v8a,armeabi-v7a,armeabi`), and Android runs this APK in 32-bit mode automatically.

- **Works on:**
  - `armeabi-v7a` phones (32-bit ARM, e.g. Galaxy J7).
  - `arm64-v8a` phones that still support `armeabi-v7a` apps: most phones up to about 2023,
    e.g. Galaxy A52s, tested on Android 14.
- **Doesn't work on:** 64-bit-only `arm64-v8a` devices without 32-bit support (Pixel 7 and
  newer, and many 2024+ phones), x86 emulators, and Chromebooks without ARM translation.
- **Checking a device:** run `adb shell getprop ro.product.cpu.abilist`. If the list
  contains `armeabi-v7a`, FlashBrowser runs on it.
- **Android 14+:** shows a one-time *"This app isn't compatible with the latest version of
  Android"* notice on first launch because the app is 32-bit. Tap OK; the app works normally.

### Why target API 28?
Adobe's Flash Java classes run inside the app process and rely on old platform behaviour:
hidden APIs, cleartext HTTP and legacy storage paths. API 28 is the highest target that keeps
that working.

---

## Features

### Browser
- Chrome-style Material 3 design with rounded surfaces, light/dark theme, and Material You
  dynamic colours on Android 12+.
- Tabs and a tab switcher (grid with live thumbnails, swipe to close, drag to reorder, undo).
  On tablets there's a Chrome-like tab strip.
- New tab page with Favorites tiles.
- Bookmarks and Favorites, plus searchable History grouped by day.
- Address bar suggestions from history and bookmarks.
- Find in page, Share, page info, Desktop site toggle, and a long-press link menu.
- Settings: search engine, home page, theme, layout, text size, JavaScript, pop-ups, Flash,
  privacy and clear browsing data.
- Adapts to 16:9, 20:9 and 21:9 phones, phablets and tablets, with a short toolbar in
  landscape.
- Session restore. Tabs are saved a second after every change, so they survive crashes and
  low-memory kills.

### Flash
- Real Flash Player 16.1.115, bundled. No separate Flash Player install is needed.
- **Touch input** (Settings → Flash Player → Touch input):
  - *Desktop mouse* (default): a tap is a real mouse click and a drag is a drag, so
    PC-only games behave as on desktop.
  - *Mouse clicks only*: taps only, like Firefox for Android.
  - *Flash mobile touch*: Flash's own touch handling.
- **Keyboard for Flash text fields.** Flash never asks for the keyboard, so the browser opens
  it when you tap a focused text field. Long-press inside Flash, or use ⋮ → *Keyboard for
  Flash*, to open it manually. Device-font text fields render through Android's text engine.
- **Full screen** (in-game full screen buttons):
  - Portrait shows a 4:3 box by default (1:1, 16:9 or fill are also available).
  - Landscape shows 16:9 by default, so 20:9 and 21:9 phones get side bars (4:3 or fill are
    also available).
  - Covers the camera cutout. Exit with Back.
- Per-tab Flash: only the visible tab's movies run; background tabs are paused.
- ExternalInterface (Flash ↔ JavaScript), cookies, streaming downloads, audio, local `.swf`
  files (⋮ → *Open .swf file…*).
- Flash heap limits are raised so big games (about 200 MB of AS3 heap) load instead of
  stalling.
- Recovers automatically when the WebView page renderer crashes, and stops if the same page
  keeps crashing.

---

## Building

### Requirements
- **Android Studio**, or a JDK 17+ (Android Studio's bundled `jbr` works), plus the Android SDK
  with **NDK 28.2** and **CMake 3.22.1**.
- **The original Flash Player APK** `flash-player-16.1.115-armeabi-v7a.apk`, placed next to the
  project folder (`../flash-player-16.1.115-armeabi-v7a.apk`). The build copies its
  `lib/armeabi-v7a/libflashplayer.so` and `classes.dex` into the app byte-for-byte; the APK
  itself is not modified. To use another location:
  ```
  ./gradlew assembleRelease -PflashPlayerApk=/path/to/flash-player-16.1.115-armeabi-v7a.apk
  ```

### Build and install
```bash
# Windows (Git Bash) example: use Android Studio's JDK
export JAVA_HOME="/c/Program Files/Android/Android Studio/jbr"

./gradlew assembleRelease        # app/build/outputs/apk/release/app-release.apk
./gradlew assembleDebug          # app/build/outputs/apk/debug/app-debug.apk (extra logging)

adb install -r app/build/outputs/apk/release/app-release.apk
```

### Playing RaiseTheEmpires locally
Run the RaiseTheEmpires server on the PC (port 5005). Then forward the port to the phone:
```bash
adb reverse tcp:5005 tcp:5005
```
and open `http://127.0.0.1:5005/home.html`. On first run it's also on the new tab page as a
Favorite.

---

## Project layout

```
app/src/main/
├── java/app/flashbrowser/
│   ├── BrowserActivity.java    Tabs, toolbar, menu, Flash embed management, full screen
│   ├── Tab.java                One tab: WebView + Flash overlay + embeds
│   ├── FlashView.java          TextureView hosting one Flash instance (touch, keys, IME)
│   ├── TapFirstFrameLayout.java  Full-screen touch filter (tap = click, drag = drag)
│   ├── FlashRuntime.java       Plugin thread, Flash loading, JS evaluation
│   ├── FlashNative.java        JNI bridge (Java <-> libflashhost.so)
│   ├── JsBridge.java           Page JavaScript <-> app (embed registration, positions)
│   ├── AnpText.java            Device-text drawing/measuring for Flash text fields
│   ├── NetworkLoader.java      Flash stream downloads (NPN_GetURL / PostURL)
│   ├── BrowserDb.java          History, bookmarks, favicons (SQLite)
│   ├── LibraryActivity.java    History / Bookmarks screen
│   ├── SettingsActivity.java   Settings (Material 3 dialogs)
│   └── BrowserPrefs.java, UrlUtil.java, Ui.java, SiteIcons.java, BrowserDialogs.java
├── cpp/                        libflashhost.so (native NPAPI host)
│   ├── elf_loader.cpp          Custom ELF loader for libflashplayer.so
│   ├── symbol_resolver.cpp     Import resolution, stubs for private Android APIs
│   ├── host.cpp                NPN_* browser functions, instances, timers, input
│   ├── anp.cpp                 ANP interfaces (window, audio, surface, system, ...)
│   ├── anp_graphics.cpp        ANP typeface / paint / canvas (device text)
│   ├── npruntime.cpp           NPObject / scripting bridge
│   ├── plugin_thread.cpp       Flash plugin thread, timers, hang watchdog
│   ├── flash_patches.cpp       Byte-verified patches (autostart, heap limits)
│   ├── crash_handler.cpp       Crash reporting for Flash faults
│   └── third_party/            NPAPI and Android NPAPI (ANP) headers
└── assets/
    ├── flash_embed.js          Finds <embed>/<object> SWFs, tracks their position
    └── start.html
```

### How it works
1. The page loads in a WebView. `flash_embed.js` replaces each Flash `<embed>`/`<object>`
   with a placeholder and reports its size and position every frame.
2. For each embed, the app places a `FlashView` (a `TextureView`) exactly over the
   placeholder.
3. `libflashhost.so` loads Adobe's `libflashplayer.so` with its own ELF loader, then provides
   the NPAPI browser functions (`NPN_*`) and Android ANP interfaces that Flash expects, as the
   old Android Browser and Firefox for Android did.
4. Flash renders in software into the view's surface. Touches, keys and lifecycle events are
   forwarded as ANP events, and audio goes through `android.media.AudioTrack`.

---

## Debugging (debug builds)

- **Logcat tags:** `FlashHost` (native host), `FlashBrowserJS` (page console), and `Jian`
  (Flash Player's own log).
- **`/data/local/tmp/flashhost_env`:** `KEY=VALUE` lines read at startup, e.g.
  `FLASHHOST_NOPATCH=<patch>` or `FLASHHOST_TRACE=0`.
- **Crash and hang reporting:** the host logs a backtrace in `libflashplayer.so` offsets on a
  Flash crash, and reports when the plugin thread makes no progress for 4 s. After a Flash
  crash, the next launch shows a notice and reopens your tabs.

---

## Known limitations

- **Needs `armeabi-v7a` support:** runs on `armeabi-v7a` and backwards-compatible
  `arm64-v8a` devices, but doesn't install on 64-bit-only devices (see CPU compatibility).
- **No hardware video:** H.264 video inside SWFs doesn't play, because the phone's hardware
  decoder isn't reachable without private APIs. It no longer crashes the app.
- **Flash draws above the page:** HTML elements fixed on top of a Flash movie (e.g. cookie
  banners) appear underneath it.
- **Scrolling over Flash:** a swipe that starts on a Flash movie goes to Flash and doesn't
  scroll the page.
- **No keyboard in Flash full screen.** Exit full screen to type.
- **Keyboard in text-field dialogs:** any tap inside a dialog whose text field has focus opens
  the keyboard, not only taps on the field.
- **Slow first loads:** big game screens (inventory, battles) can take 5–11 s the first time.
  This is Flash's own work and the original game behaved the same.
- **Rare WebView renderer crash** while pinch-zooming a page. It's a Chromium bug; the page
  reloads automatically.

---

## Tested devices

| Device | Android | CPU | Result |
|---|---|---|---|
| Samsung Galaxy J7 (SM-J710F) | 8.1 | armeabi-v7a | Empires & Allies ~17–18 fps |
| Samsung Galaxy A52s 5G (SM-A528B) | 14 | arm64-v8a (runs the armeabi-v7a APK) | Empires & Allies ~30 fps; stress tests passed |

Stress tests on the A52s:
- Heavy JavaScript with canvas, CSS and DOM churn, plus Flash.
- 24 Flash embeds on one page.
- Embeds added and removed every 150 ms (400+ instances).
- A 1.4 GB JavaScript memory hog.
- WebGL plus Flash.
- Rotation spam in full screen.
- Background and foreground cycles and low-memory signals.
- Tab open/close with sound playing.

---

## Legal

Adobe Flash Player is proprietary software by Adobe and reached end of life on 31 December
2020. The project source contains no Adobe code. The build extracts Adobe's binary library
from Adobe old Flash Player APK (only supports ICS 4.0), so the **built APK contains Adobe's Flash Player
binary**. Keep built APKs for personal use, and use them only with content you're allowed to
run.
