# Lite Stage: feature parity with Lite Home (com.bajee.tvlauncher v3.24)

Goal: Lite Stage (com.bajee.stagelauncher) becomes the TV's HOME app. It must keep the
@scubchris video look and navigation AND have every feature Lite Home's screen had.
Reference video frames: C:\Users\James\.gemini\antigravity-cli\brain\d3aa56da-f0ad-44c5-8b48-1904b0843d5b\scratch\ref_frames\*.jpg
Lite Home source (read only, reference): C:\Users\James\Downloads\lite_tv_launcher\app\src\main\java\com\bajee\tvlauncher\LauncherActivity.java

## Stays in Lite Home (do NOT copy into Stage)
Background services keep running from com.bajee.tvlauncher, which already holds the permissions:
BrightnessKeyService (CH+/CH- dim OSD, hold-Back 550 ms keeps music + goes Home, cold-boot Home guard),
AirPodsMonitor pop-up, A11yWatchdog, MediaListener, NetService. Lite Stage must NOT declare an
accessibility service. Claude (coordinator) patches Lite Home so hold-Back and the boot guard go to
whatever app is the default HOME.

## Navigation (from the video)
- Bottom dock: centred carousel, selected app big in the centre, neighbours smaller/fading. Left/Right moves.
- The panel above changes to the selected app's content (bento or full-bleed cinema hero).
- Up from dock goes into the panel; Down/Back returns to the dock. OK on dock opens the app.
- Clock + date top right always. Idle ~90 s: ambient aerial clock (any key wakes).
- As HOME: Back on the dock must NOT exit to Lite Home and must not show an exit prompt
  (it just returns focus/does nothing). Leaving to Lite Home stays possible from Home Options.
- MENU key on a dock app = app options; MENU elsewhere = Home Options.

## Lite Home screen features that must exist in Stage
1. Header: greeting "Good morning/afternoon/evening/night, <name>" with time-of-day icon (ic_time_*), name editable (default "Bajee").
2. Clock + date.
3. Weather pill: icon + temp + condition, MET Norway for Kutus (-0.5690, 37.3260), Open-Meteo fallback, ignore <0.25 mm drizzle, 15-min refresh.
4. Quick actions: Boost RAM, Next Wallpaper, Wi-Fi, Bluetooth, USB drive button (shows when USB present, label e.g. OPENCORE, opens file manager; toast on plug-in).
5. System monitor: RAM %, Swap %, Disk % gauges + RAM used/total text.
6. Internet monitor: live downlink / uplink Mbps.
7. Now Playing widget: cover art, app name, title, artist from MediaSession; Prev / Play-Pause / Next buttons;
   idle state "NOT PLAYING · LAST USED" and Play opens the last media app. Spotify uses AAudio, so detect
   playback via MediaSession state (isMusicActive only fallback).
8. Wallpaper: Bing Daily HD wallpapers, Next wallpaper, Auto-change (15 min / 30 min / 1 h / Daily / Off),
   Restore built-in wallpaper. Used as the background for bento stages / ambient clock alternative.
9. Apps: EVERY launchable app appears (TV apps + mobile apps), not a hard-coded list. Default order:
   Apple TV, Vidbox, MovieBox, SmartTube, YouTube, Netflix, Prime, store, Play Store, Plex, Stremio, Spotify.
   Pinned order saved ("Move to front"), hidden apps saved ("Hide from Home"), "Unhide all".
10. App options dialog: Open, Move to front, App info / Force stop, Hide from Home.
11. All Apps list.
12. Settings tiles: All Apps, Inputs (com.android.tv.action.VIEW_INPUTS), Wi-Fi, Bluetooth (TV BT settings with fallback), TV Settings, Home Options.
13. Home Options: Next HD wallpaper, Auto-change wallpaper, Restore built-in wallpaper, Boost RAM, Change greeting name,
    Refresh weather, Unhide all hidden apps, Default home app settings, + "Open classic Lite Home".
14. Boost RAM: never kill the playing package, music apps (MUSIC_PKGS list in Lite Home) while audio is active,
    com.bajee.tvlauncher, com.bajee.stagelauncher, system/hisilicon/cultraview.
15. Focus colour wash tinted by the focused item's art.
16. Apple TV app pinned among TV apps.
17. Performance on Mali-400 / 963 MB RAM: NO canvas.clipPath(), NO RenderEffect, NO multi-layer gradient LayerDrawables
    on per-frame paths; pre-bake bitmaps off the UI thread; RGB_565 for big opaque images; release bitmaps in onStop/onTrimMemory.

## Looks
High-quality icons everywhere: use the real app's banner (ApplicationInfo banner / leanback banner) or its
icon loaded at the highest density (getDrawableForDensity 640/480) drawn crisp into the squircle, never a
blurry upscaled 48 px icon and never blank coloured squares. Vector drawables for system actions.
