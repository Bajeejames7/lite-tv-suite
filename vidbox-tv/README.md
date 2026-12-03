# Vidbox TV — Lightweight Android TV Wrapper for Vidbox

A minimal, zero-dependency Android TV WebView app built for 10-foot TV use—including low-RAM 1 GB TV boxes (~400 MB free).
Loads `https://vidbox.cc/home` fullscreen with D-pad spatial navigation, a toggleable virtual mouse cursor for embedded video players, **VidBoost TV** low-RAM video buffering, popup/ad-redirect blocking, in-app mirror switching, media-key control, and crash recovery.

## Install (from this folder)

1. Enable Developer options → USB debugging (or "Network debugging") on the TV
   (`Settings → Device Preferences → About → click "Build" 7 times`, then
   `Developer options → USB debugging`).
2. Install over USB or ADB-over-network:

```
adb connect <TV_IP>:5555
adb install -r VidboxTV.apk
```

adb is at: `%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe`

The app shows up on the Android TV home row as **Vidbox TV**.

## Remote Controls

- **D-pad arrows**: move the cyan focus ring between items (or move pointer in Mouse Cursor mode)
- **Center / OK**: click the focused item or card (or click under the pointer in Mouse Cursor mode)
- **BACK (short press)**: exit fullscreen video → go back one page → double-press Back to exit app
- **Hold BACK (0.5s)** or **MENU / INFO / `M`**: open the **Vidbox TV Menu**:
  - Toggle **Mouse Cursor Mode** (great for cross-origin video players, subtitles, and quality controls)
  - **VidBoost Buffer & Quality**:
    - Buffer presets tuned for 1 GB RAM TVs:
      - *Ultra Light*: 30s ahead / 30 MB max
      - *TV Balanced (default)*: 60s ahead / 50 MB max, 20s back-buffer
      - *Extended*: 90s ahead / 65 MB max
      - *Max Safe*: 120s ahead / 80 MB max
    - **Max Video Quality (live)**: Auto / 1080p / **720p (default on ≤1.5 GB TVs)** / 480p / 360p
    - **On-Video Buffer HUD**: ON / OFF (live)
    - **Fast Start**: start at lowest quality then climb up
  - Reload / Go Home
  - **Switch Mirror Domain** (`vidbox.cc`, `vidbox.watch`, `vidbox.pics`, `vidbox.best`, `vidbox.im`, or any custom URL — saved on device)
  - Toggle **Ad & Redirect Blocker** (ON by default)
- **Blue key / Captions key**: quick-toggle Mouse Cursor Mode
- **PLAY / PAUSE / FF / REW / STOP**: controls HTML5 video playback (+10s / -10s seek), including inside cross-origin embedded players
- **`R` key** (keyboard or via adb): reload

## Low-RAM (1 GB TV) Buffering Notes

Desktop VidBoost defaults to 3 minutes / 300 MB of buffer + 2 minutes back-buffer, which would OOM-crash a 1 GB Android TV with ~400 MB free. **VidBoost TV** automatically detects low-RAM TVs and uses a **50 MB hard MSE cap, 60s buffer ahead, 20s back-buffer, and 720p cap** (~20–25 MB typical RAM), injects at `document_start` into both main pages and cross-origin video iframes, auto-heals stalled streams, and tightens buffers automatically if Android signals low memory (`onTrimMemory`).

## Rebuild

Requires JDK 17+ (Android Studio's bundled JBR works) and the included Gradle wrapper:

```powershell
cd vidbox-tv
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew assembleDebug
```

APK lands in `app\build\outputs\apk\debug\app-debug.apk`.

## Structure

- `app/src/main/java/com/vidbox/tv/MainActivity.java` — WebView, `document_start` VidBoost iframe injection, popup/ad-redirect blocker, virtual cursor, TV menu, mirror switcher, fullscreen video, media keys, `onTrimMemory` & crash-loop guard
- `app/src/main/assets/vidboost.js` — Low-RAM tuned `hls.js` / `video.js` / `shaka` / `<video>` buffer, quality cap, self-healing retries, HUD, and cross-origin media bridge
- `app/src/main/assets/spatialnav.js` — D-pad focus navigation (including React/SPA cards, text-input caret safety, Enter/OK clicks) and fixed consent-banner dismissal
- `app/src/main/AndroidManifest.xml` — LEANBACK launcher, landscape, dark fullscreen theme, `configChanges`
- `app/src/main/res/values/styles.xml` — dark NoActionBar fullscreen TV theme (no title bar or white startup flash)
