# Lite TV Suite

A zero-dependency Android TV suite built specifically for low-RAM (1 GB) Android TVs — featuring an Apple TV-inspired home launcher and a tuned streaming client.

## Apps Included

### 1. `lite-home-launcher/` — **Lite Home (v3.23)**
Ultra-lightweight custom Android TV Home Launcher (`~321 KB` APK, zero external libraries):
- **Apple TV / tvOS-inspired UI & Navigation:** RenderThread translation tracks (no `ScrollView` jitter), ease-out curves, row focus memory, smooth carousel centering, edge rubber-band bumps, press-in click feedback, and wallpaper depth parallax.
- **High-Contrast Frosted Obsidian Widgets:** Executive greeting pill, live clock, dynamic Open-Meteo weather pill with 6 custom SF-Symbols-style weather icons, live System Stats widget (RAM / Swap / Disk gauges + network rates), and top-right quick bar (**Boost RAM**, **Next Wallpaper**, **Wi-Fi**, **Bluetooth**).
- **HD Scenic Auto-Wallpapers:** Bundled Isle of Skye HD wallpaper + Bing Daily HD auto-rotation (configurable: 15 min / 30 min / 1 hr / daily / manual) handled in a short-lived `:net` process (`NetService`) that exits when idle so TLS libraries never stay resident in the home process.
- **Crisp App Cards:** Loads all app banners/icons at `DENSITY_XXXHIGH` (640 dpi) into compact dithered `RGB_565` tiles; renders mobile apps as native 16:9 horizontal Apple TV banner cards; listens live for Play Store app installs/uninstalls.
- **Now Playing widget:** always on in the header. Shows cover art, app, song and artist from any app's media session (Spotify, YouTube Music, SmartTube and more), with Prev / Play-Pause / Next buttons on the D-pad. When nothing plays, Play reopens the last music app.
- **Keep music on:** hold Back for half a second while something plays to jump to Lite Home without stopping it (the TV firmware force-stops audio apps on the Home key).
- **Focus colour wash:** a soft glow tinted from the focused app's banner, crossfaded with plain views (no blur or RenderEffect).
- **Native TV Settings Integration:** Opens native Cultraview/Android TV modals for Wi-Fi, Bluetooth (`android.settings.Bluetooth_SETTINGS`), Inputs, and TV Settings.

### 2. `vidbox-tv/` — **Vidbox TV (v1.4)**
Zero-dependency WebView TV client (`~130 KB` APK) tuned for 1 GB Android TVs:
- **Instant Preloaded Home UI (`tvui.html`):** Boots in milliseconds from a compact cached catalog (`CatalogFetcher.java`) with viewport-aware eager poster hydration and Apple TV focus glow.
- **VidBoost Buffer + ES2024 Polyfills (`vidboost.js`):** Injected at `document_start` into main frames and cross-origin video iframes — polyfills `Object.groupBy`, `Map.groupBy`, `Promise.withResolvers`, and ES2023 immutable array methods for older TV WebViews (Chromium 113), tunes `hls.js` / Video.js / Shaka buffers for 1 GB RAM, auto-unmutes playback, and auto-dismisses embed splash overlays.
- **Spatial D-pad Engine (`spatialnav.js`):** Auto-focuses `Play` on detail pages, tracks Next.js SPA route transitions, hides server-nag banners and floating chatbot overlays, and adds fullscreen D-pad shortcuts (`Left = -10s`, `Right = +10s`, `OK = Play/Pause`).
- **Low-RAM Optimizations:** Blocks ad/tracker domains, Workbox service worker cache-quota spam, and heavy background YouTube trailer embeds on detail pages.

## Build & Deploy (ADB)

```bash
# Build Lite Home Launcher
cd lite-home-launcher && ./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell cmd package set-home-activity com.bajee.tvlauncher/.LauncherActivity

# Build Vidbox TV
cd ../vidbox-tv && ./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Prebuilt debug APKs are also included at `lite-home-launcher/LiteLauncher.apk` and `vidbox-tv/VidboxTV.apk`.
