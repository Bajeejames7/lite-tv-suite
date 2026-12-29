package com.bajee.stagelauncher.data;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.SearchManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.TrafficStats;
import android.net.Uri;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.Xml;
import android.view.KeyEvent;
import android.widget.Toast;

import com.bajee.stagelauncher.model.StageModels;
import com.bajee.stagelauncher.model.StageModels.BentoCard;
import com.bajee.stagelauncher.model.StageModels.BentoFeed;
import com.bajee.stagelauncher.model.StageModels.CinemaItem;
import com.bajee.stagelauncher.model.StageModels.DockItem;
import com.bajee.stagelauncher.model.StageModels.InstalledApp;
import com.bajee.stagelauncher.model.StageModels.StageMode;
import com.bajee.stagelauncher.model.StageModels.SystemSnapshot;

import org.json.JSONArray;
import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPInputStream;

/**
 * Central live data, telemetry, MediaSession, RAM boost & deep-link engine for Lite Stage.
 *
 * Designed for 963 MB RAM itel 43" Android 14 TV (Hi3751V352E + Mali-400):
 * - Instant zero-blank cold boot via disk caches + curated real seed catalogs.
 * - Live Vidbox Next.js RSC stream + Cinemeta Top Movies/Series JSON enrichment.
 * - Live YouTube public Atom XML feeds (6 channels) parsed with zero-dependency XmlPullParser.
 * - Live Spotify MediaSession cover art/controls + Deezer Global Chart JSON.
 * - Live Kutus (-0.5690, 37.3260) MET Norway weather + Open-Meteo trace-drizzle-filtered fallback.
 * - Zero background CPU: all tickers, listeners & MediaController callbacks detach cleanly in {@link #stop()}.
 */
public final class StageDataHub {

    public interface Listener {
        void onDataUpdated();
        void onSystemUpdated(StageModels.SystemSnapshot snap);
    }

    private static final String SELF_PKG = "com.bajee.stagelauncher";
    private static final String CLASSIC_HOME_PKG = "com.bajee.tvlauncher";
    private static final String CLASSIC_HOME_ACT = "com.bajee.tvlauncher.LauncherActivity";
    private static final String HOME_ALIAS_CLASS = "com.bajee.stagelauncher.HomeAlias";

    private static final String PREFS_STAGE = "lite_stage_prefs";
    private static final String PREFS_BRIGHTNESS = "lite_brightness_prefs";
    private static final String KEY_BRIGHTNESS_PCT = "brightness_pct";
    private static final String KEY_LAST_MEDIA_PKG = "last_media_pkg";

    private static final String CACHE_CINEMA = "cinema_catalog_v1.json";
    private static final String CACHE_YOUTUBE = "youtube_feed_v1.json";
    private static final String CACHE_SPOTIFY = "spotify_chart_v1.json";
    private static final String CACHE_WEATHER = "kutus_weather_v1.json";

    private static final double KUTUS_LAT = -0.5690;
    private static final double KUTUS_LON = 37.3260;

    private static final long SYSTEM_TICK_MS = 15_000L;
    private static final long WEATHER_TTL_MS = 15L * 60L * 1000L;
    private static final long FEEDS_TTL_MS = 20L * 60L * 1000L;

    private static final String[] VIDBOX_MIRRORS = new String[]{
            "https://vidbox.cc/home",
            "https://vidbox.wtf/home",
            "https://vidbox.watch/home",
            "https://vidbox.ac/home"
    };

    private static final String[][] VIDBOX_ROW_MARKERS = new String[][]{
            {"Featured Today", "\"trendingDay\":["},
            {"Now Playing", "\"home-now-playing-prev\",\"navNextId\":\"home-now-playing-next\",\"shows\":["},
            {"Trending Movies", "\"home-movies-prev\",\"navNextId\":\"home-movies-next\",\"shows\":["},
            {"Trending TV Shows", "\"home-tv-prev\",\"navNextId\":\"home-tv-next\",\"shows\":["},
            {"Netflix", "\"home-netflix-prev\",\"navNextId\":\"home-netflix-next\",\"shows\":["},
            {"Prime Video", "\"home-prime-prev\",\"navNextId\":\"home-prime-next\",\"shows\":["},
            {"Apple TV+", "\"home-apple-prev\",\"navNextId\":\"home-apple-next\",\"shows\":["},
            {"Disney+", "\"home-disney-prev\",\"navNextId\":\"home-disney-next\",\"shows\":["}
    };

    private static final String[][] YOUTUBE_CHANNELS = new String[][]{
            {"SCIENCE", "UCsXVk37bltHxD1rDPwtNM8Q", "Kurzgesagt"},
            {"TECH", "UCBJycsmduvYEL83R_U4JriQ", "Marques Brownlee"},
            {"CULTURE", "UCJjSDX-jUChzOEyok9XYRJQ", "Jubilee"},
            {"SCIENCE", "UCHnyfMqiRRG1u-2MsSQLbXA", "Veritasium"},
            {"KENYA NEWS", "UChBQgieUidXV1CmDxSdRm3g", "Citizen TV Kenya"},
            {"ENTERTAINMENT", "UCX6OQ3DkcsbYNE6H8uQQuVA", "MrBeast"}
    };

    private static final Set<String> PROMOTE_TV_PKGS = new HashSet<String>(Arrays.asList(
            "com.vidbox.tv",
            "com.netflix.mediaclient",
            "io.gh.reisxd.tizentube.cobalt",
            "org.smarttube.stable",
            "com.google.android.youtube.tv",
            "com.spotify.tv.android",
            "com.community.mbox.tv",
            "com.amazon.amazonvideo.livingroom",
            "com.disney.disneyplus",
            "com.apple.atve.androidtv.appletv",
            "com.stremio.one",
            "com.plexapp.android",
            "com.eshare.receiver.tv"
    ));

    private static final Set<String> SYSTEM_TOOL_PKGS = new HashSet<String>(Arrays.asList(
            CLASSIC_HOME_PKG,
            "com.android.settings",
            "com.cultraview.setting",
            "com.android.vending",
            "zeasn.open.technical.tv.store",
            "com.android.documentsui",
            "com.cultraview.filemanager",
            "com.hisilicon.explorer"
    ));

    private static final Set<String> EXCLUDED_APP_PKGS = new HashSet<String>(Arrays.asList(
            SELF_PKG,
            "com.zeasn.launcher.ru",
            "com.gelab.devenab",
            "com.android.traceur"
    ));

    /** Lite Home v3.24 default app order (pinned apps always come first). */
    public static final List<String> DEFAULT_ORDER = Arrays.asList(
            "com.apple.atve.androidtv.appletv",
            "com.vidbox.tv",
            "com.community.mbox.tv",
            "io.gh.reisxd.tizentube.cobalt",
            "org.smarttube.stable",
            "com.google.android.youtube.tv",
            "com.netflix.mediaclient",
            "com.amazon.amazonvideo.livingroom",
            "zeasn.open.technical.tv.store",
            "com.android.vending",
            "com.plexapp.android",
            "com.stremio.one",
            "com.spotify.tv.android"
    );

    /** Kept out of the dock (still in All Apps, and Settings is reachable from the Settings stage). */
    private static final Set<String> DOCK_EXCLUDED_PKGS = new HashSet<String>(Arrays.asList(
            "com.cultraview.setting",
            "com.android.settings",
            "com.android.tv.settings",
            "com.gelab.devenab",
            "com.zeasn.launcher.ru",
            "com.android.traceur"
    ));

    /** Music / audio apps that must keep playing (never killed by Boost RAM while audio is on). Same list as Lite Home. */
    public static final Set<String> MUSIC_PKGS = new HashSet<String>(Arrays.asList(
            "com.spotify.tv.android",
            "com.spotify.music",
            "com.google.android.apps.youtube.music",
            "com.google.android.youtube.tvmusic",
            "com.apple.android.music",
            "com.afmobi.boomplayer",
            "com.audiomack",
            "deezer.android.tv",
            "deezer.android.app",
            "com.aspiro.tidal",
            "com.soundcloud.android",
            "com.amazon.mp3",
            "io.gh.reisxd.tizentube.cobalt",
            "org.smarttube.stable",
            "com.google.android.youtube.tv",
            "com.plexapp.android"
    ));

    private static final String KEY_PINNED = "pinned_pkgs";
    private static final String KEY_HIDDEN = "hidden_pkgs";
    private static final String PREFS_TINTS = "lite_stage_tints";

    private final Context appCtx;
    private final Listener listener;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final SharedPreferences stagePrefs;
    private final ExecutorService netExecutor;
    /** Own lane for Now Playing art + snapshots so slow feed downloads never delay them. */
    private final ExecutorService mediaExecutor = Executors.newSingleThreadExecutor(new ThreadFactory() {
        @Override
        public Thread newThread(final Runnable r) {
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
                    } catch (Throwable ignored) { }
                    r.run();
                }
            }, "stage-media");
            t.setDaemon(true);
            return t;
        }
    });

    private final Object lock = new Object();
    private List<InstalledApp> installedApps = new ArrayList<InstalledApp>();
    private Set<String> installedPkgSet = new HashSet<String>();
    private List<DockItem> dockItems = new ArrayList<DockItem>();
    private Map<String, List<CinemaItem>> cinemaByDock = new HashMap<String, List<CinemaItem>>();
    private List<BentoCard> youtubeCards = new ArrayList<BentoCard>();
    private List<BentoCard> deezerTracks = new ArrayList<BentoCard>();
    private List<BentoCard> deezerPlaylists = new ArrayList<BentoCard>();

    private volatile SystemSnapshot currentSnapshot;
    private volatile int weatherTempC = 23;
    private volatile String weatherCond = "Clear sky";
    private volatile boolean weatherKnown = false;
    private final AtomicBoolean tintJobRunning = new AtomicBoolean(false);
    private volatile String resolvedVidboxOrigin = "https://vidbox.cc";

    // Live MediaSession tracking (Spotify AAudio + SmartTube + Plex)
    private MediaSessionManager mediaSessionManager;
    private MediaController activeController;
    private volatile boolean mediaPlaying = false;
    private volatile boolean mediaPausedRecent = false;
    private volatile String mediaTitle = "";
    private volatile String mediaArtist = "";
    private volatile String mediaPkg = "";
    private volatile Bitmap mediaArtBitmap = null;
    /** True when mediaArtBitmap is the playing app's icon art (the session gave no cover). */
    private volatile boolean mediaArtIsFallback = false;
    /** pkg|title the current mediaArtBitmap belongs to, so art never leaks between apps/tracks. */
    private volatile String mediaArtTrackKey = "";
    private int lastRawArtId = 0;
    private String pendingArtKey = "";
    private long lastMediaPlayingUptime = 0L;
    private boolean sessionListenerRegistered = false;
    private boolean receiversRegistered = false;
    private boolean started = false;

    // Network throughput delta state
    private long lastRxBytes = -1L;
    private long lastTxBytes = -1L;
    private long lastTrafficSampleMs = 0L;
    private String lastSpeedLine = "\u2193 0.0 Mbps \u00B7 \u2191 0.0 Mbps";

    // Refresh timestamps & concurrency guards
    private long lastWeatherFetchMs = 0L;
    private long lastCinemaFetchMs = 0L;
    private long lastYoutubeFetchMs = 0L;
    private long lastSpotifyFetchMs = 0L;
    private final AtomicBoolean weatherFetching = new AtomicBoolean(false);
    private final AtomicBoolean cinemaFetching = new AtomicBoolean(false);
    private final AtomicBoolean youtubeFetching = new AtomicBoolean(false);
    private final AtomicBoolean spotifyFetching = new AtomicBoolean(false);

    private final Runnable coalescedDataNotify = new Runnable() {
        @Override
        public void run() {
            if (listener != null) {
                listener.onDataUpdated();
            }
        }
    };

    private final Runnable systemTicker = new Runnable() {
        @Override
        public void run() {
            if (!started) return;
            refreshMediaAndSystemAsync();
            maybeRefreshNetworkFeeds(false);
            mainHandler.postDelayed(this, SYSTEM_TICK_MS);
        }
    };

    private final MediaSessionManager.OnActiveSessionsChangedListener sessionsChangedListener =
            new MediaSessionManager.OnActiveSessionsChangedListener() {
                @Override
                public void onActiveSessionsChanged(List<MediaController> controllers) {
                    bindBestMediaController(controllers);
                    snapshotAsyncThenNotify();
                }
            };

    private final MediaController.Callback controllerCallback = new MediaController.Callback() {
        @Override
        public void onPlaybackStateChanged(PlaybackState state) {
            readControllerState(activeController, false);
            snapshotAsyncThenNotify();
        }

        @Override
        public void onMetadataChanged(MediaMetadata metadata) {
            readControllerState(activeController, true);
            snapshotAsyncThenNotify();
        }

        @Override
        public void onSessionDestroyed() {
            detachActiveController();
            clearMediaState();
            syncMediaSessions();
            snapshotAsyncThenNotify();
        }
    };

    private final BroadcastReceiver pkgReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            netExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    scanInstalledAppsAndBuildDock();
                    notifyDataUpdatedDebounced();
                }
            });
        }
    };

    private final BroadcastReceiver usbReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            mainHandler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    refreshMediaAndSystemAsync();
                }
            }, 400L);
        }
    };

    public StageDataHub(Context ctx, Listener listener) {
        this.appCtx = ctx.getApplicationContext();
        this.listener = listener;
        this.stagePrefs = appCtx.getSharedPreferences(PREFS_STAGE, Context.MODE_PRIVATE);
        this.mediaSessionManager = (MediaSessionManager) appCtx.getSystemService(Context.MEDIA_SESSION_SERVICE);

        this.netExecutor = Executors.newFixedThreadPool(2, new ThreadFactory() {
            private int seq = 1;

            @Override
            public synchronized Thread newThread(final Runnable r) {
                Thread t = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
                        } catch (Throwable ignored) { }
                        r.run();
                    }
                }, "stage-hub-" + (seq++));
                t.setDaemon(true);
                return t;
            }
        });

        // 1. Scan installed apps & build ScubChris dock synchronously so frame 1 is complete
        scanInstalledAppsAndBuildDock();

        // 2. Seed rich real catalogs first, then overlay persisted disk caches immediately
        seedCuratedDefaults();
        loadAllDiskCaches();

        // 3. Build initial system snapshot immediately
        updateSystemSnapshotInternal(false);
    }

    // =========================================================================================
    // Lifecycle & Refresh Control
    // =========================================================================================

    public void start() {
        if (started) return;
        started = true;

        ensureMediaListenerPermission();
        registerReceiversIfNeeded();
        registerMediaSessionWatcher();

        syncMediaSessions();
        refreshMediaAndSystemAsync();
        maybeRefreshNetworkFeeds(false);

        mainHandler.removeCallbacks(systemTicker);
        mainHandler.postDelayed(systemTicker, SYSTEM_TICK_MS);
    }

    public void stop() {
        started = false;
        mainHandler.removeCallbacks(systemTicker);
        mainHandler.removeCallbacks(coalescedDataNotify);
        unregisterMediaSessionWatcher();
        detachActiveController();
        unregisterReceivers();
    }

    public void refreshAll() {
        lastWeatherFetchMs = 0L;
        lastCinemaFetchMs = 0L;
        lastYoutubeFetchMs = 0L;
        lastSpotifyFetchMs = 0L;

        netExecutor.execute(new Runnable() {
            @Override
            public void run() {
                scanInstalledAppsAndBuildDock();
                notifyDataUpdatedDebounced();
            }
        });
        syncMediaSessions();
        refreshMediaAndSystemAsync();
        maybeRefreshNetworkFeeds(true);
    }

    // =========================================================================================
    // Public Getters (UI Contract)
    // =========================================================================================

    public List<StageModels.DockItem> getDockItems() {
        synchronized (lock) {
            return new ArrayList<DockItem>(dockItems);
        }
    }

    public List<StageModels.CinemaItem> getCinemaItems(String dockItemId) {
        String key = (dockItemId == null || dockItemId.isEmpty()) ? "vidbox" : dockItemId.toLowerCase(Locale.US);
        synchronized (lock) {
            List<CinemaItem> items = cinemaByDock.get(key);
            if (items != null && !items.isEmpty()) {
                return new ArrayList<CinemaItem>(items);
            }
            List<CinemaItem> fallback = cinemaByDock.get("vidbox");
            if (fallback == null || fallback.isEmpty()) return new ArrayList<CinemaItem>();
            // Borrowed titles are re-labelled and re-targeted to this app, so a Netflix stage
            // never says "Vidbox TV" or opens Vidbox when OK is pressed.
            String[] app = cinemaAppFor(key);
            if (app == null || "vidbox".equals(key)) return new ArrayList<CinemaItem>(fallback);
            List<CinemaItem> out = new ArrayList<CinemaItem>(fallback.size());
            for (int i = 0; i < fallback.size(); i++) {
                out.add(retargetItem(fallback.get(i), app[1] + " \u00B7 Popular \u00B7 #" + (i + 1), app[0]));
            }
            return out;
        }
    }

    /** {package, label} of a cinema dock id, or null. */
    private static String[] cinemaAppFor(String id) {
        switch (id) {
            case "netflix": return new String[] { "com.netflix.mediaclient", "Netflix" };
            case "moviebox": return new String[] { "com.community.mbox.tv", "MovieBox" };
            case "prime": return new String[] { "com.amazon.amazonvideo.livingroom", "Prime Video" };
            case "disney": return new String[] { "com.disney.disneyplus", "Disney+" };
            case "appletv": return new String[] { "com.apple.atve.androidtv.appletv", "Apple TV" };
            case "stremio": return new String[] { "com.stremio.one", "Stremio" };
            case "plex": return new String[] { "com.plexapp.android", "Plex" };
            case "vidbox": return new String[] { "com.vidbox.tv", "Vidbox TV" };
            default: return null;
        }
    }

    public StageModels.BentoFeed getBentoFeed(String dockItemId) {
        String id = dockItemId != null ? dockItemId.toLowerCase(Locale.US) : "";
        if ("youtube".equals(id)) {
            String pkg = isPackageInstalled("com.google.android.youtube.tv")
                    ? "com.google.android.youtube.tv" : preferredYoutubePkg();
            return buildYoutubeBentoFeed(pkg);
        }
        if ("tizentube".equals(id)) {
            return buildYoutubeBentoFeed("io.gh.reisxd.tizentube.cobalt");
        }
        if ("smarttube".equals(id)) {
            return buildYoutubeBentoFeed("org.smarttube.stable");
        }
        if ("spotify".equals(id)) {
            return buildSpotifyBentoFeed();
        }
        return buildCastOrUtilityBentoFeed(id);
    }

    public StageModels.SystemSnapshot getSystemSnapshot() {
        SystemSnapshot snap = currentSnapshot;
        if (snap == null) {
            snap = updateSystemSnapshotInternal(false);
        }
        return snap;
    }

    public List<StageModels.InstalledApp> getAllInstalledApps() {
        synchronized (lock) {
            return new ArrayList<InstalledApp>(installedApps);
        }
    }

    /**
     * Frees background RAM while strictly protecting Lite Home, Lite Stage, active audio/Spotify,
     * SmartTube when playing, and HiSilicon/Cultraview TV hardware services.
     */
    public interface BoostCallback {
        void onBoosted(int freedMb, int freeNowMb);
    }

    /** Runs {@link #boostRam()} on a background thread and reports on the main thread. */
    public void boostRamAsync(final BoostCallback cb) {
        try {
            netExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    final int freed = boostRam();
                    SystemSnapshot s = currentSnapshot;
                    final int freeNow = s != null ? s.ramFreeMb : (int) readAvailableRamMb();
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (cb != null) {
                                try { cb.onBoosted(freed, freeNow); } catch (Throwable ignored) { }
                            }
                        }
                    });
                }
            });
        } catch (Throwable ignored) { }
    }

    public int boostRam() {
        long beforeAvailMb = readAvailableRamMb();
        try {
            ActivityManager am = (ActivityManager) appCtx.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                Set<String> protectedPkgs = new HashSet<String>();
                protectedPkgs.add(SELF_PKG);
                protectedPkgs.add(CLASSIC_HOME_PKG);
                protectedPkgs.add("android");
                protectedPkgs.add("com.android.systemui");
                protectedPkgs.add("com.android.bluetooth");
                protectedPkgs.add("com.android.inputmethod.latin");
                protectedPkgs.add("com.google.android.inputmethod.latin");
                protectedPkgs.add("com.google.android.leanback.ime");
                // Never cut off the playing (or just paused) app.
                if (mediaPkg != null && !mediaPkg.isEmpty() && (mediaPlaying || mediaPausedRecent)) {
                    protectedPkgs.add(mediaPkg);
                }
                // While any audio is on, every music app stays alive (Spotify uses AAudio, so check both).
                boolean audioOn = mediaPlaying;
                try {
                    AudioManager au = (AudioManager) appCtx.getSystemService(Context.AUDIO_SERVICE);
                    if (au != null && au.isMusicActive()) audioOn = true;
                } catch (Throwable ignored) { }
                if (audioOn) {
                    protectedPkgs.addAll(MUSIC_PKGS);
                }

                List<InstalledApp> appsCopy = getAllInstalledApps();
                for (int i = 0; i < appsCopy.size(); i++) {
                    String pkg = appsCopy.get(i).packageName;
                    if (isProtectedFromBoost(pkg, protectedPkgs)) continue;
                    try {
                        am.killBackgroundProcesses(pkg);
                    } catch (Throwable ignored) { }
                }

                String[] backgroundBloat = new String[]{
                        "com.android.vending",
                        "com.android.settings",
                        "com.cultraview.setting",
                        "com.google.android.gms",
                        "com.eshare.receiver.tv",
                        "com.kiwibrowser.browser",
                        "com.android.providers.tv"
                };
                for (String pkg : backgroundBloat) {
                    if (!isProtectedFromBoost(pkg, protectedPkgs)) {
                        try {
                            am.killBackgroundProcesses(pkg);
                        } catch (Throwable ignored) { }
                    }
                }
            }
        } catch (Throwable ignored) { }

        long afterAvailMb = readAvailableRamMb();
        int freed = (int) Math.max(0L, afterAvailMb - beforeAvailMb);
        updateSystemSnapshotInternal(true);
        return freed;
    }

    private static boolean isProtectedFromBoost(String pkg, Set<String> protectedPkgs) {
        if (pkg == null || pkg.isEmpty()) return true;
        if (protectedPkgs.contains(pkg)) return true;
        if (pkg.startsWith("com.hisilicon.")
                || pkg.startsWith("android.cultraview.")
                || pkg.startsWith("com.cultraview.")
                || pkg.startsWith("com.android.providers.")
                || pkg.startsWith("com.android.tv.")) {
            return true;
        }
        return false;
    }

    // =========================================================================================
    // Default HOME status (read only: Lite Stage never toggles the Home role by itself)
    // =========================================================================================

    /** True when Lite Stage is the system's current default HOME app. */
    public static boolean isDefaultHomeEnabled(Context ctx) {
        if (ctx == null) return false;
        try {
            Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
            ResolveInfo ri = ctx.getPackageManager().resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
            return ri != null && ri.activityInfo != null
                    && ctx.getPackageName().equals(ri.activityInfo.packageName);
        } catch (Throwable t) {
            return false;
        }
    }

    // =========================================================================================
    // Pinned ("Move to front") & hidden ("Hide from Home") apps
    // =========================================================================================

    public List<String> getPinnedPackages() {
        List<String> out = new ArrayList<String>();
        try {
            String raw = stagePrefs.getString(KEY_PINNED, "");
            if (raw != null) {
                for (String s : raw.split(",")) {
                    if (!s.trim().isEmpty()) out.add(s.trim());
                }
            }
        } catch (Throwable ignored) { }
        return out;
    }

    public Set<String> getHiddenPackages() {
        try {
            Set<String> s = stagePrefs.getStringSet(KEY_HIDDEN, null);
            return s != null ? new HashSet<String>(s) : new HashSet<String>();
        } catch (Throwable t) {
            return new HashSet<String>();
        }
    }

    public void moveAppToFront(String pkg) {
        if (pkg == null || pkg.isEmpty()) return;
        List<String> pinned = getPinnedPackages();
        pinned.remove(pkg);
        pinned.add(0, pkg);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < pinned.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(pinned.get(i));
        }
        stagePrefs.edit().putString(KEY_PINNED, sb.toString()).apply();
        rescanAppsAsync();
    }

    public void hideApp(String pkg) {
        if (pkg == null || pkg.isEmpty()) return;
        Set<String> hidden = getHiddenPackages();
        hidden.add(pkg);
        stagePrefs.edit().putStringSet(KEY_HIDDEN, hidden).apply();
        rescanAppsAsync();
    }

    public int unhideAllApps() {
        int n = getHiddenPackages().size();
        stagePrefs.edit().remove(KEY_HIDDEN).apply();
        rescanAppsAsync();
        return n;
    }

    public void rescanAppsAsync() {
        try {
            netExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    scanInstalledAppsAndBuildDock();
                    notifyDataUpdatedDebounced();
                }
            });
        } catch (Throwable ignored) { }
    }

    // =========================================================================================
    // Now Playing extras for the header widget
    // =========================================================================================

    /** Art of the current session: its cover, or the playing app's icon art when it has none. */
    public Bitmap getNowPlayingArt() {
        return mediaArtBitmap;
    }

    /** Only a real cover from the session (null when the art would just be the app icon). */
    public Bitmap getNowPlayingSessionArt() {
        return mediaArtIsFallback ? null : mediaArtBitmap;
    }

    /** Package of the current media session ("" if none). */
    public String getNowPlayingPkg() {
        return mediaPkg != null ? mediaPkg : "";
    }

    /** Spotify TV / mobile are one player; SmartTube variants are one player; official YouTube TV is separate. */
    public static boolean samePlayerFamily(String a, String b) {
        if (a == null || b == null || a.isEmpty() || b.isEmpty()) return false;
        if (a.equals(b)) return true;
        if (a.startsWith("com.spotify.") && b.startsWith("com.spotify.")) return true;
        return isSmartTubeFamily(a) && isSmartTubeFamily(b);
    }

    private static boolean isSmartTubeFamily(String p) {
        return "org.smarttube.stable".equals(p)
                || "com.liskovsoft.smarttubetv.beta".equals(p) || "com.teamsmart.videomanager.tv".equals(p);
    }

    /** True when pkg (or its player family) owns the live or recently paused session. */
    public boolean isPlayingFrom(String pkg) {
        return (mediaPlaying || mediaPausedRecent)
                && mediaTitle != null && !mediaTitle.isEmpty()
                && samePlayerFamily(mediaPkg, pkg);
    }

    /** Now Playing card built only from the live session (title, artist or channel, real art), or null. */
    public BentoCard buildNowPlayingCard(String forPkg, int accent) {
        if (!isPlayingFrom(forPkg)) return null;
        String sub = (mediaArtist != null && !mediaArtist.isEmpty()) ? mediaArtist : resolveLabelQuick(mediaPkg);
        return new BentoCard(
                "np_live_" + mediaPkg,
                mediaPlaying ? "NOW PLAYING" : "PAUSED",
                mediaTitle,
                sub,
                mediaPlaying ? "Press OK to pause" : "Press OK to resume",
                null,
                mediaArtBitmap,
                "media:play_pause",
                mediaPkg,
                accent);
    }

    public boolean isMediaPausedRecent() {
        return mediaPausedRecent;
    }

    public boolean hasMediaSession() {
        return activeController != null;
    }

    /** Last app that played media (persisted), or null. */
    public String getLastMediaPkg() {
        try {
            String p = stagePrefs.getString(KEY_LAST_MEDIA_PKG, null);
            if (p == null || p.isEmpty()) return null;
            return checkPkgInstalledDirect(appCtx.getPackageManager(), p) ? p : null;
        } catch (Throwable t) {
            return null;
        }
    }

    public boolean isWeatherKnown() {
        return weatherKnown;
    }

    /** Forces a fresh MET Norway / Open-Meteo fetch now. */
    public void refreshWeather() {
        lastWeatherFetchMs = 0L;
        maybeRefreshNetworkFeeds(false);
    }

    public boolean isPackageAvailable(String pkg) {
        return pkg != null && !pkg.isEmpty() && isPackageInstalled(pkg);
    }

    // =========================================================================================
    // Universal Deep-Link & System Action Executor (100% Crash-Safe)
    // =========================================================================================

    public boolean executeAction(Activity activity, String actionUri, String targetPackage) {
        final Context ctx = activity != null ? activity : appCtx;
        final String uri = actionUri != null ? actionUri.trim() : "";
        final String pkg = targetPackage != null ? targetPackage.trim() : "";

        try {
            // 1. Classic Lite Home instant switch & disable HomeAlias
            if ("system:classic_home".equalsIgnoreCase(uri)
                    || "classic_home".equalsIgnoreCase(uri)
                    || (uri.isEmpty() && CLASSIC_HOME_PKG.equals(pkg))) {
                // Manual "Open classic Lite Home" only: never finish Stage, never touch the Home role.
                return launchClassicLiteHome(ctx);
            }
            if ("system:inputs".equalsIgnoreCase(uri)) {
                try {
                    ctx.startActivity(new Intent("com.android.tv.action.VIEW_INPUTS")
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    return true;
                } catch (Throwable ignored) {
                    return openSettingsSafe(ctx, Settings.ACTION_SETTINGS);
                }
            }

            // 2. System Bento Quick Actions
            if ("system:boost_ram".equalsIgnoreCase(uri) || "boost_ram".equalsIgnoreCase(uri)) {
                int freed = boostRam();
                SystemSnapshot snap = getSystemSnapshot();
                String msg = freed > 0
                        ? ("RAM Boosted \u00B7 +" + freed + " MB (" + snap.ramFreeMb + " MB free)")
                        : ("Memory Optimized \u00B7 " + snap.ramFreeMb + " MB free");
                safeToast(ctx, msg);
                return true;
            }
            if ("system:wifi".equalsIgnoreCase(uri) || "settings:wifi".equalsIgnoreCase(uri)) {
                return openSettingsSafe(ctx, Settings.ACTION_WIFI_SETTINGS);
            }
            if ("system:bluetooth".equalsIgnoreCase(uri) || "settings:bluetooth".equalsIgnoreCase(uri)) {
                try {
                    Intent tvBt = new Intent("android.settings.Bluetooth_SETTINGS")
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(tvBt);
                    return true;
                } catch (Throwable ignored) {
                    return openSettingsSafe(ctx, Settings.ACTION_BLUETOOTH_SETTINGS);
                }
            }
            if ("system:settings".equalsIgnoreCase(uri) || "settings:all".equalsIgnoreCase(uri)) {
                return openSettingsSafe(ctx, Settings.ACTION_SETTINGS);
            }
            if ("system:home_settings".equalsIgnoreCase(uri) || "system:default_home".equalsIgnoreCase(uri)) {
                return openSettingsSafe(ctx, Settings.ACTION_HOME_SETTINGS);
            }
            if ("system:usb".equalsIgnoreCase(uri) || "system:files".equalsIgnoreCase(uri)) {
                return openUsbOrFileManager(ctx);
            }
            if ("system:refresh".equalsIgnoreCase(uri)) {
                refreshAll();
                safeToast(ctx, "Refreshing live feeds\u2026");
                return true;
            }

            // 3. MediaSession transport commands (Spotify / SmartTube / active player)
            if (uri.startsWith("media:")) {
                return handleMediaAction(ctx, uri, pkg);
            }

            // 4. Explicit package launch scheme ("app:com.foo" or "package:com.foo")
            if (uri.startsWith("app:") || uri.startsWith("package:")) {
                String p = uri.substring(uri.indexOf(':') + 1).trim();
                return launchPackageSafe(ctx, p.isEmpty() ? pkg : p);
            }

            // 5. Spotify deep links & search queries
            if (uri.startsWith("spotify:")) {
                return launchSpotifyDeepLink(ctx, uri, pkg);
            }

            // 6. YouTube / SmartTube video watch links
            if (uri.contains("youtube.com/") || uri.contains("youtu.be/") || uri.startsWith("vnd.youtube:")) {
                return launchYoutubeDeepLink(ctx, uri, pkg);
            }

            // 7. Stremio deep links
            if (uri.startsWith("stremio://")) {
                if (tryViewIntent(ctx, uri, "com.stremio.one")) return true;
                if (tryViewIntent(ctx, uri, null)) return true;
                return launchPackageSafe(ctx, !pkg.isEmpty() ? pkg : "com.stremio.one");
            }

            // 8. Netflix deep links
            if (uri.startsWith("nflx://") || uri.contains("netflix.com/")) {
                try {
                    Intent nflx = new Intent(Intent.ACTION_VIEW, Uri.parse(uri));
                    nflx.setPackage("com.netflix.mediaclient");
                    nflx.putExtra("source", "30");
                    nflx.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(nflx);
                    return true;
                } catch (Throwable ignored) {
                    return launchPackageSafe(ctx, "com.netflix.mediaclient");
                }
            }

            // 9. Vidbox & generic HTTP/HTTPS cinema links
            if (uri.startsWith("http://") || uri.startsWith("https://")) {
                if (!pkg.isEmpty()) {
                    // Try targeted ACTION_VIEW first (in case target app supports URI intent-filter),
                    // then fall back cleanly to launching the target TV app (e.g. com.vidbox.tv).
                    if (tryViewIntent(ctx, uri, pkg)) return true;
                    if (launchPackageSafe(ctx, pkg)) return true;
                }
                if (uri.contains("vidbox.") && launchPackageSafe(ctx, "com.vidbox.tv")) {
                    return true;
                }
                if (tryViewIntent(ctx, uri, null)) return true;
            }

            // 10. Fallback: launch targetPackage directly
            if (!pkg.isEmpty()) {
                return launchPackageSafe(ctx, pkg);
            }
        } catch (Throwable ignored) { }

        return false;
    }

    private boolean launchClassicLiteHome(Context ctx) {
        try {
            Intent direct = new Intent(Intent.ACTION_MAIN);
            direct.addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
            direct.setComponent(new ComponentName(CLASSIC_HOME_PKG, CLASSIC_HOME_ACT));
            direct.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            ctx.startActivity(direct);
            return true;
        } catch (Throwable ignored) { }
        return launchPackageSafe(ctx, CLASSIC_HOME_PKG);
    }

    private boolean launchYoutubeDeepLink(Context ctx, String uri, String preferredPkg) {
        String[] candidates = new String[]{
                !preferredPkg.isEmpty() ? preferredPkg : preferredYoutubePkg(),
                "io.gh.reisxd.tizentube.cobalt",
                "com.google.android.youtube.tv",
                "org.smarttube.stable",
                "com.google.android.youtube"
        };
        for (String c : candidates) {
            if (c != null && !c.isEmpty() && tryViewIntent(ctx, uri, c)) {
                return true;
            }
        }
        if (tryViewIntent(ctx, uri, null)) return true;
        for (String c : candidates) {
            if (c != null && !c.isEmpty() && launchPackageSafe(ctx, c)) {
                return true;
            }
        }
        return false;
    }

    private boolean launchSpotifyDeepLink(Context ctx, String uri, String preferredPkg) {
        String spPkg = isPackageInstalled("com.spotify.tv.android")
                ? "com.spotify.tv.android"
                : (!preferredPkg.isEmpty() ? preferredPkg : "com.spotify.music");

        if (tryViewIntent(ctx, uri, spPkg)) return true;
        if (tryViewIntent(ctx, uri, "com.spotify.music")) return true;

        if (uri.startsWith("spotify:search:")) {
            String query = Uri.decode(uri.substring("spotify:search:".length()));
            try {
                Intent searchIntent = new Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH);
                searchIntent.setPackage(spPkg);
                searchIntent.putExtra(SearchManager.QUERY, query);
                searchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(searchIntent);
                return true;
            } catch (Throwable ignored) { }
        }

        return launchPackageSafe(ctx, spPkg);
    }

    /** The session of pkg's player family (active one first), or null. */
    private MediaController findControllerFor(String pkg) {
        MediaController act = activeController;
        if (act != null && samePlayerFamily(act.getPackageName(), pkg)) return act;
        if (mediaSessionManager == null) return null;
        try {
            List<MediaController> list = mediaSessionManager.getActiveSessions(
                    new ComponentName(appCtx, StageMediaListener.class));
            MediaController best = null;
            int bestRank = -1;
            if (list != null) {
                for (MediaController mc : list) {
                    if (mc == null || !samePlayerFamily(mc.getPackageName(), pkg)) continue;
                    int r = playbackRank(mc.getPlaybackState());
                    if (r > bestRank) {
                        bestRank = r;
                        best = mc;
                    }
                }
            }
            return best;
        } catch (Throwable t) {
            return null;
        }
    }

    private boolean handleMediaAction(Context ctx, String actionUri, String fallbackPkg) {
        int keyCode = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
        if ("media:next".equalsIgnoreCase(actionUri)) {
            keyCode = KeyEvent.KEYCODE_MEDIA_NEXT;
        } else if ("media:prev".equalsIgnoreCase(actionUri) || "media:previous".equalsIgnoreCase(actionUri)) {
            keyCode = KeyEvent.KEYCODE_MEDIA_PREVIOUS;
        }

        MediaController ctl;
        if (fallbackPkg != null && !fallbackPkg.isEmpty()) {
            // A card on Spotify's stage controls Spotify, never whatever else happens to be playing
            ctl = findControllerFor(fallbackPkg);
            if (ctl == null) {
                if (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) return launchPackageSafe(ctx, fallbackPkg);
                safeToast(ctx, "Nothing is playing in " + resolveLabelQuick(fallbackPkg));
                return true;
            }
        } else {
            ctl = activeController;
            if (ctl == null) {
                syncMediaSessions();
                ctl = activeController;
            }
        }

        if (ctl != null) {
            try {
                MediaController.TransportControls tc = ctl.getTransportControls();
                if (keyCode == KeyEvent.KEYCODE_MEDIA_NEXT) {
                    tc.skipToNext();
                } else if (keyCode == KeyEvent.KEYCODE_MEDIA_PREVIOUS) {
                    tc.skipToPrevious();
                } else {
                    PlaybackState ps = ctl.getPlaybackState();
                    int st = ps != null ? ps.getState() : PlaybackState.STATE_NONE;
                    if (st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING) {
                        tc.pause();
                    } else {
                        tc.play();
                    }
                }
                mainHandler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        syncMediaSessions();
                        snapshotAsyncThenNotify();
                    }
                }, 320L);
                return true;
            } catch (Throwable ignored) { }
        }

        // If nothing has an active session and user pressed Play, launch the last media app
        if (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE && !mediaPlaying) {
            String target = !fallbackPkg.isEmpty()
                    ? fallbackPkg
                    : stagePrefs.getString(KEY_LAST_MEDIA_PKG, "com.spotify.tv.android");
            if (launchPackageSafe(ctx, target)) {
                return true;
            }
        }

        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, keyCode));
                am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, keyCode));
                return true;
            }
        } catch (Throwable ignored) { }
        return false;
    }

    private static boolean tryViewIntent(Context ctx, String uriStr, String pkg) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(uriStr));
            if (pkg != null && !pkg.isEmpty()) {
                intent.setPackage(pkg);
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(intent);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private boolean launchPackageSafe(Context ctx, String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        PackageManager pm = ctx.getPackageManager();
        try {
            Intent lb = pm.getLeanbackLaunchIntentForPackage(pkg);
            if (lb != null) {
                lb.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(lb);
                return true;
            }
        } catch (Throwable ignored) { }

        try {
            Intent std = pm.getLaunchIntentForPackage(pkg);
            if (std != null) {
                std.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(std);
                return true;
            }
        } catch (Throwable ignored) { }

        try {
            Intent q = new Intent(Intent.ACTION_MAIN).setPackage(pkg);
            List<ResolveInfo> list = pm.queryIntentActivities(q, 0);
            if (list != null && !list.isEmpty()) {
                ResolveInfo ri = list.get(0);
                if (ri.activityInfo != null) {
                    Intent explicit = new Intent(Intent.ACTION_MAIN);
                    explicit.setComponent(new ComponentName(ri.activityInfo.packageName, ri.activityInfo.name));
                    explicit.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(explicit);
                    return true;
                }
            }
        } catch (Throwable ignored) { }
        return false;
    }

    private boolean openSettingsSafe(Context ctx, String action) {
        try {
            ctx.startActivity(new Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return true;
        } catch (Throwable e) {
            try {
                ctx.startActivity(new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                return true;
            } catch (Throwable ignored) {
                return false;
            }
        }
    }

    private boolean openUsbOrFileManager(Context ctx) {
        String[] fmPackages = new String[]{
                "com.cultraview.filemanager",
                "com.hisilicon.explorer",
                "com.xiaobaifile.tv",
                "com.ghisler.android.TotalCommander",
                "com.lonelycatgames.Xplore",
                "com.android.documentsui"
        };
        for (String fm : fmPackages) {
            if (isPackageInstalled(fm) && launchPackageSafe(ctx, fm)) {
                return true;
            }
        }
        return openSettingsSafe(ctx, Settings.ACTION_INTERNAL_STORAGE_SETTINGS);
    }

    private void safeToast(final Context ctx, final String msg) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                try {
                    Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show();
                } catch (Throwable ignored) { }
            }
        });
    }

    // =========================================================================================
    // Installed Apps Scanner & ScubChris Dock Builder
    // =========================================================================================

    private void scanInstalledAppsAndBuildDock() {
        PackageManager pm = appCtx.getPackageManager();
        Map<String, InstalledApp> found = new LinkedHashMap<String, InstalledApp>();
        Set<String> allPkgs = new HashSet<String>();

        // 1. Query Android TV Leanback banner apps first
        try {
            Intent lbIntent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
            List<ResolveInfo> lbList = pm.queryIntentActivities(lbIntent, 0);
            if (lbList != null) {
                for (ResolveInfo ri : lbList) {
                    if (ri == null || ri.activityInfo == null) continue;
                    String pkg = ri.activityInfo.packageName;
                    if (pkg == null) continue;
                    allPkgs.add(pkg);
                    if (EXCLUDED_APP_PKGS.contains(pkg)) continue;
                    String label = resolveAppLabel(pm, ri, pkg);
                    boolean sysTool = SYSTEM_TOOL_PKGS.contains(pkg);
                    found.put(pkg, new InstalledApp(label, pkg, true, sysTool));
                }
            }
        } catch (Throwable ignored) { }

        // 2. Query standard mobile/tablet LAUNCHER apps & deduplicate
        try {
            Intent stdIntent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> stdList = pm.queryIntentActivities(stdIntent, 0);
            if (stdList != null) {
                for (ResolveInfo ri : stdList) {
                    if (ri == null || ri.activityInfo == null) continue;
                    String pkg = ri.activityInfo.packageName;
                    if (pkg == null) continue;
                    allPkgs.add(pkg);
                    if (EXCLUDED_APP_PKGS.contains(pkg) || found.containsKey(pkg)) continue;
                    String label = resolveAppLabel(pm, ri, pkg);
                    boolean promotedTv = PROMOTE_TV_PKGS.contains(pkg);
                    boolean sysTool = SYSTEM_TOOL_PKGS.contains(pkg);
                    found.put(pkg, new InstalledApp(label, pkg, promotedTv, sysTool));
                }
            }
        } catch (Throwable ignored) { }

        // 3. Lite Stage is the only launcher now: never list the retired Lite Home.
        found.remove(CLASSIC_HOME_PKG);
        allPkgs.remove(CLASSIC_HOME_PKG);

        List<InstalledApp> sortedApps = new ArrayList<InstalledApp>(found.values());
        Collections.sort(sortedApps, new Comparator<InstalledApp>() {
            @Override
            public int compare(InstalledApp a, InstalledApp b) {
                if (CLASSIC_HOME_PKG.equals(a.packageName)) return -1;
                if (CLASSIC_HOME_PKG.equals(b.packageName)) return 1;
                if (a.isTvBannerApp != b.isTvBannerApp) {
                    return a.isTvBannerApp ? -1 : 1;
                }
                return a.label.compareToIgnoreCase(b.label);
            }
        });

        // 4. Build the carousel dock: EVERY launchable app (minus hidden), pinned first,
        //    then Lite Home's DEFAULT_ORDER, then TV apps A-Z, then mobile apps A-Z.
        List<DockItem> dock = buildFullDock(pm, sortedApps, allPkgs);

        synchronized (lock) {
            this.installedApps = sortedApps;
            this.installedPkgSet = allPkgs;
            this.dockItems = dock;
        }
        scheduleTintJob(sortedApps);
    }

    private List<DockItem> buildFullDock(PackageManager pm, List<InstalledApp> apps, Set<String> allPkgs) {
        final List<String> pinned = getPinnedPackages();
        Set<String> hidden = getHiddenPackages();
        boolean hasTizenTube = allPkgs != null && allPkgs.contains("io.gh.reisxd.tizentube.cobalt");

        List<InstalledApp> candidates = new ArrayList<InstalledApp>();
        for (InstalledApp a : apps) {
            if (a == null || a.packageName == null) continue;
            if (hidden.contains(a.packageName) || DOCK_EXCLUDED_PKGS.contains(a.packageName)) continue;
            // TizenTube is branded as "YouTube" in the dock; keep stock YouTube in All Apps only so there are not two "YouTube" icons
            if (hasTizenTube && "com.google.android.youtube.tv".equals(a.packageName) && !pinned.contains(a.packageName)) continue;
            candidates.add(a);
        }
        Collections.sort(candidates, new Comparator<InstalledApp>() {
            @Override
            public int compare(InstalledApp a, InstalledApp b) {
                int pa = pinned.indexOf(a.packageName), pb = pinned.indexOf(b.packageName);
                if (pa >= 0 && pb >= 0) return pa < pb ? -1 : (pa == pb ? 0 : 1);
                if (pa >= 0) return -1;
                if (pb >= 0) return 1;
                int da = DEFAULT_ORDER.indexOf(a.packageName), db = DEFAULT_ORDER.indexOf(b.packageName);
                if (da >= 0 && db >= 0) return da < db ? -1 : (da == db ? 0 : 1);
                if (da >= 0) return -1;
                if (db >= 0) return 1;
                boolean ta = a.isTvBannerApp && !a.isSystemTool, tb = b.isTvBannerApp && !b.isSystemTool;
                if (ta != tb) return ta ? -1 : 1;
                String la = a.label != null ? a.label : a.packageName;
                String lb = b.label != null ? b.label : b.packageName;
                return la.compareToIgnoreCase(lb);
            }
        });

        boolean hasSmartTube = allPkgs.contains("org.smarttube.stable");
        boolean hasSpotifyTv = allPkgs.contains("com.spotify.tv.android");
        SharedPreferences tints = appCtx.getSharedPreferences(PREFS_TINTS, Context.MODE_PRIVATE);

        List<DockItem> dock = new ArrayList<DockItem>();
        Set<String> usedIds = new HashSet<String>();
        for (InstalledApp a : candidates) {
            DockItem di = knownDockItem(a.packageName, hasSmartTube, hasSpotifyTv);
            if (di == null || usedIds.contains(di.id)) {
                di = genericDockItem(a, tints);
            }
            if (usedIds.add(di.id)) dock.add(di);
        }

        // Fallback for bare environments: never an empty dock.
        if (dock.isEmpty()) {
            dock.add(new DockItem("vidbox", "Vidbox TV", "com.vidbox.tv", StageMode.CINEMA_HERO,
                    0xFF1A3A6E, 0xFF3E1C54, "Open Vidbox TV", "Trending Cinema"));
        }

        // Special stages: TV Health (system rings), Settings tiles, All Apps.
        dock.add(new DockItem("system_hub", "TV Health", null, StageMode.SYSTEM_BENTO,
                0xFF153844, 0xFF3A1C3E, "Boost RAM Now", "Live Telemetry"));
        dock.add(new DockItem(SETTINGS_ID, "Settings", findSettingsPkg(pm), StageMode.MEDIA_BENTO,
                0xFF26324A, 0xFF141A26, "Open TV Settings", "Home Options"));
        dock.add(new DockItem("all_apps", "All Your Apps", null, StageMode.ALL_APPS_BENTO,
                0xFF1A202C, 0xFF111520, "All Your Apps", apps.size() + " apps installed"));
        return dock;
    }

    public static final String SETTINGS_ID = "settings";
    public static final String GENERIC_PREFIX = "app:";

    private static String findSettingsPkg(PackageManager pm) {
        String[] c = {"com.android.tv.settings", "com.android.settings", "com.cultraview.setting"};
        for (String p : c) {
            if (checkPkgInstalledDirect(pm, p)) return p;
        }
        return null;
    }

    private static DockItem knownDockItem(String pkg, boolean hasSmartTube, boolean hasSpotifyTv) {
        if (pkg == null) return null;
        switch (pkg) {
            case "com.vidbox.tv":
                return new DockItem("vidbox", "Vidbox TV", pkg, StageMode.CINEMA_HERO,
                        0xFF1A3A6E, 0xFF3E1C54, "Open Vidbox TV", "Trending Cinema");
            case "com.netflix.mediaclient":
                return new DockItem("netflix", "Netflix", pkg, StageMode.CINEMA_HERO,
                        0xFF6E1118, 0xFF280910, "Open Netflix", "Top 10 Today");
            case "io.gh.reisxd.tizentube.cobalt":
                return new DockItem("tizentube", "YouTube", pkg, StageMode.MEDIA_BENTO,
                        0xFF6B1620, 0xFF3A1228, "Open YouTube", "Live Channels");
            case "org.smarttube.stable":
                return new DockItem("smarttube", "SmartTube", pkg, StageMode.MEDIA_BENTO,
                        0xFF4A481E, 0xFF6B1B29, "Open SmartTube", "Live Channels");
            case "com.google.android.youtube.tv":
                return new DockItem("youtube", "YouTube", pkg, StageMode.MEDIA_BENTO,
                        0xFF6B1620, 0xFF3A1228, "Open YouTube", "Live Channels");
            case "com.spotify.tv.android":
                return new DockItem("spotify", "Spotify", pkg, StageMode.MEDIA_BENTO,
                        0xFF144D2F, 0xFF2C1E5C, "Open Spotify", "Live Music & Charts");
            case "com.spotify.music":
                if (hasSpotifyTv) return null;
                return new DockItem("spotify", "Spotify", pkg, StageMode.MEDIA_BENTO,
                        0xFF144D2F, 0xFF2C1E5C, "Open Spotify", "Live Music & Charts");
            case "com.community.mbox.tv":
                return new DockItem("moviebox", "MovieBox", pkg, StageMode.CINEMA_HERO,
                        0xFF16425B, 0xFF3D1A4D, "Open MovieBox", "Popular Movies");
            case "com.amazon.amazonvideo.livingroom":
                return new DockItem("prime", "Prime Video", pkg, StageMode.CINEMA_HERO,
                        0xFF0F4C75, 0xFF102542, "Open Prime Video", "Amazon Originals");
            case "com.disney.disneyplus":
                return new DockItem("disney", "Disney+", pkg, StageMode.CINEMA_HERO,
                        0xFF113264, 0xFF1B1F4B, "Open Disney+", "Featured Originals");
            case "com.apple.atve.androidtv.appletv":
                return new DockItem("appletv", "Apple TV", pkg, StageMode.CINEMA_HERO,
                        0xFF262D3D, 0xFF141821, "Open Apple TV", "Apple Originals");
            case "com.stremio.one":
                return new DockItem("stremio", "Stremio", pkg, StageMode.CINEMA_HERO,
                        0xFF3B1F5E, 0xFF1B2A4A, "Open Stremio", "Cinemeta Top");
            case "com.plexapp.android":
                return new DockItem("plex", "Plex", pkg, StageMode.CINEMA_HERO,
                        0xFF5A3E12, 0xFF241B12, "Open Plex", "Free Movies & Media");
            case "com.eshare.receiver.tv":
                return new DockItem("eshare", "EShare", pkg, StageMode.MEDIA_BENTO,
                        0xFF143D59, 0xFF1E4D3B, "Open EShare", "Screen Cast & Mirror");
            case CLASSIC_HOME_PKG:
                return new DockItem("classic_home", "Classic Lite Home", pkg, StageMode.MEDIA_BENTO,
                        0xFF3A2E12, 0xFF1A1610, "Open Classic Lite Home", "App options");
            default:
                return null;
        }
    }

    private static DockItem genericDockItem(InstalledApp a, SharedPreferences tints) {
        int primary = 0;
        try {
            primary = tints.getInt(a.packageName, 0);
        } catch (Throwable ignored) { }
        if (primary == 0) primary = hashTint(a.packageName);
        int secondary = secondaryTint(primary);
        String label = a.label != null ? a.label : a.packageName;
        return new DockItem(GENERIC_PREFIX + a.packageName, label, a.packageName, StageMode.MEDIA_BENTO,
                primary, secondary, "Open " + label, "App options");
    }

    /** Calm deterministic fallback tint until the icon colour has been sampled. */
    private static int hashTint(String pkg) {
        int h = pkg != null ? pkg.hashCode() : 0;
        float hue = ((h & 0x7FFFFFFF) % 360);
        return android.graphics.Color.HSVToColor(new float[]{hue, 0.55f, 0.36f});
    }

    private static int secondaryTint(int primary) {
        float[] hsv = new float[3];
        android.graphics.Color.colorToHSV(primary, hsv);
        hsv[0] = (hsv[0] + 38f) % 360f;
        hsv[1] = Math.min(0.85f, hsv[1]);
        hsv[2] = Math.max(0.12f, hsv[2] * 0.62f);
        return android.graphics.Color.HSVToColor(hsv);
    }

    /** Samples each app icon's vibrant colour once (background thread) so the wash follows the app's art. */
    private void scheduleTintJob(final List<InstalledApp> apps) {
        if (apps == null || apps.isEmpty()) return;
        final SharedPreferences tints = appCtx.getSharedPreferences(PREFS_TINTS, Context.MODE_PRIVATE);
        boolean missing = false;
        for (InstalledApp a : apps) {
            if (a != null && a.packageName != null && !tints.contains(a.packageName)) {
                missing = true;
                break;
            }
        }
        if (!missing || !tintJobRunning.compareAndSet(false, true)) return;
        try {
            netExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    boolean changed = false;
                    try {
                        PackageManager pm = appCtx.getPackageManager();
                        SharedPreferences.Editor ed = tints.edit();
                        for (InstalledApp a : apps) {
                            if (a == null || a.packageName == null || tints.contains(a.packageName)) continue;
                            int c = sampleIconTint(pm, a.packageName);
                            ed.putInt(a.packageName, c != 0 ? c : hashTint(a.packageName));
                            changed = true;
                        }
                        ed.apply();
                    } catch (Throwable ignored) {
                    } finally {
                        tintJobRunning.set(false);
                    }
                    if (changed) {
                        scanInstalledAppsAndBuildDock();
                        notifyDataUpdatedDebounced();
                    }
                }
            });
        } catch (Throwable t) {
            tintJobRunning.set(false);
        }
    }

    private static int sampleIconTint(PackageManager pm, String pkg) {
        Bitmap small = null;
        try {
            android.graphics.drawable.Drawable d = null;
            try {
                d = pm.getApplicationBanner(pkg);
            } catch (Throwable ignored) { }
            if (d == null) d = pm.getApplicationIcon(pkg);
            if (d == null) return 0;
            small = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888);
            android.graphics.Canvas c = new android.graphics.Canvas(small);
            d.setBounds(0, 0, 24, 24);
            d.draw(c);
            float[] hsv = new float[3];
            float bestScore = -1f;
            int best = 0;
            for (int y = 0; y < 24; y += 2) {
                for (int x = 0; x < 24; x += 2) {
                    int px = small.getPixel(x, y);
                    if ((px >>> 24) < 0x80) continue;
                    android.graphics.Color.colorToHSV(px, hsv);
                    if (hsv[2] < 0.18f) continue;
                    float score = hsv[1] * (0.4f + hsv[2]);
                    if (score > bestScore) {
                        bestScore = score;
                        best = px;
                    }
                }
            }
            if (best == 0) return 0;
            android.graphics.Color.colorToHSV(best, hsv);
            if (hsv[1] < 0.15f) return android.graphics.Color.HSVToColor(new float[]{218f, 0.35f, 0.32f});
            return android.graphics.Color.HSVToColor(new float[]{hsv[0], Math.max(0.5f, Math.min(0.88f, hsv[1])), 0.40f});
        } catch (Throwable t) {
            return 0;
        } finally {
            if (small != null) small.recycle();
        }
    }

    private static String resolveAppLabel(PackageManager pm, ResolveInfo ri, String pkg) {
        if (CLASSIC_HOME_PKG.equals(pkg)) return "Classic Lite Home";
        if ("io.gh.reisxd.tizentube.cobalt".equals(pkg)) return "YouTube";
        if ("com.google.android.youtube.tv".equals(pkg) && checkPkgInstalledDirect(pm, "io.gh.reisxd.tizentube.cobalt")) {
            return "YouTube (Original)";
        }
        if ("org.smarttube.stable".equals(pkg)) return "SmartTube";
        try {
            CharSequence cs = ri.loadLabel(pm);
            if (cs != null && cs.length() > 0) return cs.toString().trim();
        } catch (Throwable ignored) { }
        try {
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            CharSequence cs = pm.getApplicationLabel(ai);
            if (cs != null && cs.length() > 0) return cs.toString().trim();
        } catch (Throwable ignored) { }
        return pkg;
    }

    private static boolean checkPkgInstalledDirect(PackageManager pm, String pkg) {
        try {
            pm.getPackageInfo(pkg, 0);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private boolean isPackageInstalled(String pkg) {
        synchronized (lock) {
            if (installedPkgSet.contains(pkg)) return true;
        }
        return checkPkgInstalledDirect(appCtx.getPackageManager(), pkg);
    }

    private String preferredYoutubePkg() {
        if (isPackageInstalled("io.gh.reisxd.tizentube.cobalt")) return "io.gh.reisxd.tizentube.cobalt";
        if (isPackageInstalled("com.google.android.youtube.tv")) return "com.google.android.youtube.tv";
        if (isPackageInstalled("org.smarttube.stable")) return "org.smarttube.stable";
        return "com.google.android.youtube.tv";
    }

    private String preferredSpotifyPkg() {
        if (isPackageInstalled("com.spotify.tv.android")) return "com.spotify.tv.android";
        if (isPackageInstalled("com.spotify.music")) return "com.spotify.music";
        return "com.spotify.tv.android";
    }

    // =========================================================================================
    // Bento Feed Builders (YouTube, Spotify + Live MediaSession, EShare/Cast)
    // =========================================================================================

    private BentoFeed buildYoutubeBentoFeed(String targetPkg) {
        List<BentoCard> pool;
        synchronized (lock) {
            pool = new ArrayList<BentoCard>(youtubeCards);
        }
        String ytPkg = (targetPkg != null && !targetPkg.isEmpty()) ? targetPkg : preferredYoutubePkg();
        List<BentoCard> top = new ArrayList<BentoCard>(3);
        List<BentoCard> mini = new ArrayList<BentoCard>(4);

        // What SmartTube / YouTube is playing right now leads, with the session's own thumbnail
        BentoCard live = buildNowPlayingCard(ytPkg, 0xFFC4302B);
        if (live != null) top.add(live);

        for (int i = 0; i < pool.size(); i++) {
            BentoCard src = pool.get(i);
            if (live != null && src.title != null && src.title.equalsIgnoreCase(mediaTitle)) continue;
            BentoCard bound = new BentoCard(
                    src.id, src.badge, src.title, src.subtitle, src.caption,
                    src.imageUrl, null, src.actionUri, ytPkg, src.accentColor);
            if (top.size() < 3) {
                top.add(bound);
            } else if (mini.size() < 4) {
                mini.add(bound);
            } else {
                break;
            }
        }
        String ytStatus = live != null
                ? (mediaPlaying ? "Playing on TV" : "Paused")
                : (pool.size() + " live videos");
        return new BentoFeed("More from channels", ytStatus, top, mini);
    }

    private BentoFeed buildSpotifyBentoFeed() {
        String spPkg = preferredSpotifyPkg();
        List<BentoCard> tracksCopy;
        List<BentoCard> playlistsCopy;
        synchronized (lock) {
            tracksCopy = new ArrayList<BentoCard>(deezerTracks);
            playlistsCopy = new ArrayList<BentoCard>(deezerPlaylists);
        }

        List<BentoCard> top = new ArrayList<BentoCard>(3);
        // Only Spotify's own session becomes a Now Playing card here. Another app playing
        // (SmartTube, Plex...) shows on that app's stage; Spotify keeps its charts.
        BentoCard live = buildNowPlayingCard(spPkg, 0xFF1DB954);
        boolean hasLiveSession = live != null;
        boolean spotifyPlaying = hasLiveSession && mediaPlaying;
        if (live != null) top.add(live);

        for (int i = 0; i < tracksCopy.size() && top.size() < 3; i++) {
            BentoCard t = tracksCopy.get(i);
            if (hasLiveSession && t.title.equalsIgnoreCase(mediaTitle)) continue;
            top.add(new BentoCard(
                    t.id, t.badge, t.title, t.subtitle, t.caption,
                    t.imageUrl, null, t.actionUri, spPkg, t.accentColor));
        }

        List<BentoCard> mini = new ArrayList<BentoCard>(5);
        mini.add(new BentoCard(
                "sp_ctl_prev", "CONTROL", "\u23EE Previous Track", "Media Transport",
                "Skip back", null, null, "media:prev", spPkg, 0xFF144D2F));
        mini.add(new BentoCard(
                "sp_ctl_play", spotifyPlaying ? "PLAYING" : "CONTROL",
                spotifyPlaying ? "\u23F8 Pause Music" : (hasLiveSession ? "\u25B6 Resume Music" : "\u25B6 Play on Spotify"),
                hasLiveSession ? mediaTitle : "Spotify",
                "Toggle audio", null, null, "media:play_pause", spPkg, 0xFF1DB954));
        mini.add(new BentoCard(
                "sp_ctl_next", "CONTROL", "\u23ED Next Track", "Media Transport",
                "Skip forward", null, null, "media:next", spPkg, 0xFF144D2F));

        if (!playlistsCopy.isEmpty()) {
            BentoCard pl0 = playlistsCopy.get(0);
            mini.add(new BentoCard(pl0.id, "PLAYLIST", pl0.title, pl0.subtitle, pl0.caption,
                    pl0.imageUrl, null, pl0.actionUri, spPkg, 0xFF2C1E5C));
        } else {
            mini.add(new BentoCard("sp_pl_top", "PLAYLIST", "Today's Top Hits", "Spotify Charts",
                    "50 tracks", null, null, "spotify:search:Todays%20Top%20Hits", spPkg, 0xFF2C1E5C));
        }

        if (playlistsCopy.size() > 1) {
            BentoCard pl1 = playlistsCopy.get(1);
            mini.add(new BentoCard(pl1.id, "PLAYLIST", pl1.title, pl1.subtitle, pl1.caption,
                    pl1.imageUrl, null, pl1.actionUri, spPkg, 0xFF2C1E5C));
        } else {
            mini.add(new BentoCard("sp_pl_afro", "PLAYLIST", "Afrobeats & East Africa", "Curated Mix",
                    "Updated today", null, null, "spotify:search:Afrobeats%20Hits", spPkg, 0xFF2C1E5C));
        }

        String status = spotifyPlaying ? "Playing on TV" : (hasLiveSession ? "Paused session" : "Live Global Charts");
        return new BentoFeed("Controls & Popular Playlists", status, top, mini);
    }

    private BentoFeed buildCastOrUtilityBentoFeed(String dockId) {
        SystemSnapshot snap = getSystemSnapshot();
        String ip = detectLocalIpv4();
        String targetPkg = "eshare".equals(dockId) ? "com.eshare.receiver.tv" : "";

        List<BentoCard> top = new ArrayList<BentoCard>(3);
        top.add(new BentoCard("cast_1", "WIRELESS CAST", "Wireless Screen Cast",
                snap.networkName, "TV IP \u00B7 " + ip,
                null, null, "app:" + targetPkg, targetPkg, 0xFF143D59));
        top.add(new BentoCard("cast_2", "MIRRORING", "AirPlay & i-Cast Receiver",
                "1080p60 Low-Latency", "iPhone, iPad & Windows",
                null, null, "app:" + targetPkg, targetPkg, 0xFF1E4D3B));
        top.add(new BentoCard("cast_3", "NETWORK", "Network & Wi-Fi Settings",
                snap.speedLine, "Manage router connection",
                null, null, "system:wifi", null, 0xFF1D3557));

        List<BentoCard> mini = new ArrayList<BentoCard>(3);
        mini.add(new BentoCard("cast_m1", "LAUNCH", "Open Receiver", "Ready to pair",
                ip, null, null, "app:" + targetPkg, targetPkg, 0xFF143D59));
        mini.add(new BentoCard("cast_m2", "WIFI", "Wi-Fi Settings", snap.networkName,
                "Configure", null, null, "system:wifi", null, 0xFF1E4D3B));
        mini.add(new BentoCard("cast_m3", "AUDIO", "Bluetooth Audio", "AirPods & Speakers",
                "Pair device", null, null, "system:bluetooth", null, 0xFF2C1E5C));

        return new BentoFeed("Cast & Network Controls", "Ready on " + ip, top, mini);
    }

    // =========================================================================================
    // Network Refresh Orchestration (Vidbox RSC + Cinemeta + YouTube XML + Deezer + Kutus Weather)
    // =========================================================================================

    private void maybeRefreshNetworkFeeds(boolean force) {
        long now = System.currentTimeMillis();

        if ((force || now - lastWeatherFetchMs >= WEATHER_TTL_MS) && weatherFetching.compareAndSet(false, true)) {
            netExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        if (fetchKutusWeather()) {
                            lastWeatherFetchMs = System.currentTimeMillis();
                            updateSystemSnapshotInternal(true);
                        }
                    } finally {
                        weatherFetching.set(false);
                    }
                }
            });
        }

        if ((force || now - lastCinemaFetchMs >= FEEDS_TTL_MS) && cinemaFetching.compareAndSet(false, true)) {
            netExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        if (fetchLiveCinemaCatalogs()) {
                            lastCinemaFetchMs = System.currentTimeMillis();
                            notifyDataUpdatedDebounced();
                        }
                    } finally {
                        cinemaFetching.set(false);
                    }
                }
            });
        }

        if ((force || now - lastYoutubeFetchMs >= FEEDS_TTL_MS) && youtubeFetching.compareAndSet(false, true)) {
            netExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        if (fetchLiveYoutubeFeeds()) {
                            lastYoutubeFetchMs = System.currentTimeMillis();
                            notifyDataUpdatedDebounced();
                        }
                    } finally {
                        youtubeFetching.set(false);
                    }
                }
            });
        }

        if ((force || now - lastSpotifyFetchMs >= FEEDS_TTL_MS) && spotifyFetching.compareAndSet(false, true)) {
            netExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        if (fetchLiveDeezerCharts()) {
                            lastSpotifyFetchMs = System.currentTimeMillis();
                            notifyDataUpdatedDebounced();
                        }
                    } finally {
                        spotifyFetching.set(false);
                    }
                }
            });
        }
    }

    /**
     * Fetches Vidbox Next.js RSC rows + Cinemeta Top Movies & Series JSON, cross-enriching
     * transparent PNG title logos & runtime minutes, and persists compact JSON cache.
     */
    private boolean fetchLiveCinemaCatalogs() {
        List<CinemaItem> cinemetaMovies = fetchCinemetaCatalog(
                "https://v3-cinemeta.strem.io/catalog/movie/top.json", "movie", "com.stremio.one");
        List<CinemaItem> cinemetaSeries = fetchCinemetaCatalog(
                "https://v3-cinemeta.strem.io/catalog/series/top.json", "tv", "com.stremio.one");

        Map<String, CinemaItem> cinemetaByTitle = new HashMap<String, CinemaItem>();
        for (CinemaItem m : cinemetaMovies) cinemetaByTitle.put(normTitle(m.title), m);
        for (CinemaItem s : cinemetaSeries) cinemetaByTitle.put(normTitle(s.title), s);

        Map<String, List<CinemaItem>> vidboxRows = fetchVidboxRscRows(cinemetaByTitle);

        if (vidboxRows.isEmpty() && cinemetaMovies.isEmpty() && cinemetaSeries.isEmpty()) {
            return false;
        }

        Map<String, List<CinemaItem>> nextMap = new HashMap<String, List<CinemaItem>>();

        // 1. Vidbox TV: Featured Today -> fallback Cinemeta Top Movies
        List<CinemaItem> vbFeatured = pickOrFallback(vidboxRows.get("Featured Today"), cinemetaMovies, 0, 8,
                "Vidbox TV \u00B7 Featured", "com.vidbox.tv");
        nextMap.put("vidbox", vbFeatured);

        // 2. Netflix: Vidbox Netflix Top 10 -> fallback Cinemeta Top Series
        List<CinemaItem> nfList = pickOrFallback(vidboxRows.get("Netflix"), cinemetaSeries, 0, 8,
                "Netflix \u00B7 Top 10 Today", "com.netflix.mediaclient");
        nextMap.put("netflix", nfList);

        // 3. MovieBox: Vidbox Trending Movies -> fallback Cinemeta Movies slice [4..12]
        List<CinemaItem> mbList = pickOrFallback(vidboxRows.get("Trending Movies"), cinemetaMovies, 4, 8,
                "MovieBox \u00B7 Popular Movies", "com.community.mbox.tv");
        nextMap.put("moviebox", mbList);

        // 4. Prime Video
        List<CinemaItem> primeList = pickOrFallback(vidboxRows.get("Prime Video"), cinemetaSeries, 4, 8,
                "Prime Video \u00B7 Originals", "com.amazon.amazonvideo.livingroom");
        nextMap.put("prime", primeList);

        // 5. Disney+
        List<CinemaItem> disneyList = pickOrFallback(vidboxRows.get("Disney+"), cinemetaMovies, 8, 8,
                "Disney+ \u00B7 Featured", "com.disney.disneyplus");
        nextMap.put("disney", disneyList);

        // 6. Apple TV+
        List<CinemaItem> appleList = pickOrFallback(vidboxRows.get("Apple TV+"), cinemetaSeries, 7, 8,
                "Apple TV+ \u00B7 Originals", "com.apple.atve.androidtv.appletv");
        nextMap.put("appletv", appleList);

        // 7. Stremio: interleaved Cinemeta Top Movies + Top Series with native stremio:/// deep links
        List<CinemaItem> stremioList = new ArrayList<CinemaItem>(8);
        int maxSt = Math.max(cinemetaMovies.size(), cinemetaSeries.size());
        for (int i = 0; i < maxSt && stremioList.size() < 8; i++) {
            if (i < cinemetaMovies.size()) {
                stremioList.add(retargetItem(cinemetaMovies.get(i),
                        "Stremio \u00B7 #" + (stremioList.size() + 1) + " Cinemeta", "com.stremio.one"));
            }
            if (stremioList.size() < 8 && i < cinemetaSeries.size()) {
                stremioList.add(retargetItem(cinemetaSeries.get(i),
                        "Stremio \u00B7 Top Series", "com.stremio.one"));
            }
        }
        if (!stremioList.isEmpty()) nextMap.put("stremio", stremioList);

        // 8. Plex
        List<CinemaItem> plexList = pickOrFallback(vidboxRows.get("Now Playing"), cinemetaMovies, 10, 8,
                "Plex \u00B7 Watch Now", "com.plexapp.android");
        nextMap.put("plex", plexList);

        synchronized (lock) {
            for (Map.Entry<String, List<CinemaItem>> e : nextMap.entrySet()) {
                if (e.getValue() != null && !e.getValue().isEmpty()) {
                    cinemaByDock.put(e.getKey(), e.getValue());
                }
            }
        }

        saveCinemaCache(nextMap);
        return true;
    }

    private Map<String, List<CinemaItem>> fetchVidboxRscRows(Map<String, CinemaItem> cinemetaLookup) {
        Map<String, List<CinemaItem>> out = new HashMap<String, List<CinemaItem>>();
        int[] runtimeBudget = { 14 };
        String rscBody = null;
        String origin = resolvedVidboxOrigin;

        for (String mirror : VIDBOX_MIRRORS) {
            try {
                HttpResult res = httpGetFollowRedirects(mirror, true, 7500);
                if (res != null && res.body != null && res.body.contains("\"trendingDay\":[")) {
                    rscBody = res.body;
                    Uri u = Uri.parse(res.finalUrl);
                    if (u.getScheme() != null && u.getHost() != null) {
                        origin = u.getScheme() + "://" + u.getHost();
                        resolvedVidboxOrigin = origin;
                    }
                    break;
                }
            } catch (Throwable ignored) { }
        }

        if (rscBody == null) return out;

        for (String[] spec : VIDBOX_ROW_MARKERS) {
            String rowName = spec[0];
            String marker = spec[1];
            String arrJson = extractBalancedJsonArray(rscBody, marker);
            if (arrJson == null) continue;

            try {
                JSONArray arr = new JSONArray(arrJson);
                List<CinemaItem> rowItems = new ArrayList<CinemaItem>();
                int limit = Math.min(arr.length(), 12);
                for (int i = 0; i < limit && rowItems.size() < 8; i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    int id = o.optInt("id", 0);
                    if (id <= 0) continue;

                    String title = cleanRscString(o.optString("title", ""));
                    if (title.isEmpty()) title = cleanRscString(o.optString("name", ""));
                    if (title.isEmpty()) continue;

                    String backdropPath = cleanRscString(o.optString("backdrop_path", ""));
                    if (backdropPath.isEmpty()) continue;

                    String logoPath = cleanRscString(o.optString("logo_path", ""));
                    String mediaType = cleanRscString(o.optString("media_type", ""));
                    if (!"movie".equals(mediaType) && !"tv".equals(mediaType)) {
                        String fad = cleanRscString(o.optString("first_air_date", ""));
                        mediaType = !fad.isEmpty() ? "tv" : "movie";
                    }

                    String date = cleanRscString(o.optString("release_date", ""));
                    if (date.isEmpty()) date = cleanRscString(o.optString("first_air_date", ""));
                    String year = date.length() >= 4 ? date.substring(0, 4) : "2026";

                    String overview = cleanRscString(o.optString("overview", ""));
                    if (overview.length() > 210) overview = overview.substring(0, 207).trim() + "\u2026";

                    double rating = Math.round(o.optDouble("vote_average", 0.0) * 10.0) / 10.0;

                    String backdropUrl = "https://image.tmdb.org/t/p/w1280" + backdropPath;
                    String thumbUrl = "https://image.tmdb.org/t/p/w500" + backdropPath;
                    String logoUrl = !logoPath.isEmpty() ? ("https://image.tmdb.org/t/p/w500" + logoPath) : null;

                    int runtimeMin = parseRuntimeMinutes(o.optString("runtime", ""), 0);
                    CinemaItem match = cinemetaLookup.get(normTitle(title));
                    if (match != null) {
                        if (runtimeMin <= 0 && match.runtimeMinutes > 15) runtimeMin = match.runtimeMinutes;
                        if (logoUrl == null && match.logoUrl != null) logoUrl = match.logoUrl;
                        if (rating <= 0.1 && match.rating > 0) rating = match.rating;
                        if (overview.isEmpty() && !match.overview.isEmpty()) overview = match.overview;
                    }

                    if (runtimeMin <= 0) runtimeMin = lookupRuntimeMinutes(title, year, mediaType, runtimeBudget);

                    String eyebrow = rowName + " \u00B7 #" + (rowItems.size() + 1) + " Today";
                    String deepLink = origin + "/" + ("tv".equals(mediaType) ? "tv/" : "movie/") + id;

                    rowItems.add(new CinemaItem(
                            "vb_" + mediaType + "_" + id,
                            title,
                            eyebrow,
                            overview,
                            backdropUrl,
                            thumbUrl,
                            logoUrl,
                            rating,
                            year,
                            runtimeMin,
                            mediaType,
                            deepLink,
                            "com.vidbox.tv"));
                }
                if (!rowItems.isEmpty()) {
                    out.put(rowName, rowItems);
                }
            } catch (Throwable ignored) { }
        }
        return out;
    }

    private List<CinemaItem> fetchCinemetaCatalog(String url, String mediaType, String defaultPkg) {
        List<CinemaItem> list = new ArrayList<CinemaItem>();
        try {
            HttpResult res = httpGetFollowRedirects(url, false, 7500);
            if (res == null || res.body == null) return list;
            JSONArray metas = new JSONObject(res.body).optJSONArray("metas");
            if (metas == null) return list;

            int limit = Math.min(metas.length(), 28);
            for (int i = 0; i < limit && list.size() < 18; i++) {
                JSONObject m = metas.optJSONObject(i);
                if (m == null) continue;
                String imdbId = m.optString("imdb_id", m.optString("id", "")).trim();
                String title = m.optString("name", "").trim();
                String bg = m.optString("background", "").trim();
                if (imdbId.isEmpty() || title.isEmpty() || bg.isEmpty()) continue;

                String desc = m.optString("description", "").trim();
                if (desc.isEmpty()) continue;
                if (desc.length() > 210) desc = desc.substring(0, 207).trim() + "\u2026";

                String thumb = bg.contains("/background/medium/")
                        ? bg.replace("/background/medium/", "/background/small/")
                        : (bg + "#thumb");
                String logo = m.optString("logo", "").trim();
                if (logo.isEmpty()) logo = null;

                double rating = 0.0;
                try {
                    String rStr = m.optString("imdbRating", "");
                    if (!rStr.isEmpty()) rating = Double.parseDouble(rStr);
                } catch (Throwable ignored) { }

                String yearRaw = m.optString("releaseInfo", m.optString("year", "2026")).trim();
                String year = yearRaw.length() >= 4 ? yearRaw.substring(0, 4) : "2026";

                // 0 = unknown (never a shared made-up default)
                int runtimeMin = parseRuntimeMinutes(m.optString("runtime", ""), 0);

                String stremioType = "tv".equals(mediaType) ? "series" : "movie";
                String deepLink = "stremio:///detail/" + stremioType + "/" + imdbId;
                String eyebrow = ("tv".equals(mediaType) ? "Top Series" : "Top Movies")
                        + " \u00B7 #" + (list.size() + 1) + " Worldwide";

                list.add(new CinemaItem(
                        "cm_" + imdbId,
                        title,
                        eyebrow,
                        desc,
                        bg,
                        thumb,
                        logo,
                        rating,
                        year,
                        runtimeMin,
                        mediaType,
                        deepLink,
                        defaultPkg));
            }
        } catch (Throwable ignored) { }
        return list;
    }

    private List<CinemaItem> pickOrFallback(List<CinemaItem> primary, List<CinemaItem> fallbackPool,
                                            int offset, int maxCount,
                                            String eyebrowPrefix, String targetPkg) {
        List<CinemaItem> result = new ArrayList<CinemaItem>(maxCount);
        if (primary != null && !primary.isEmpty()) {
            for (int i = 0; i < primary.size() && result.size() < maxCount; i++) {
                result.add(retargetItem(primary.get(i),
                        eyebrowPrefix + " \u00B7 #" + (i + 1), targetPkg));
            }
            return result;
        }
        if (fallbackPool != null && !fallbackPool.isEmpty()) {
            int n = fallbackPool.size();
            for (int i = 0; i < n && result.size() < maxCount; i++) {
                CinemaItem src = fallbackPool.get((offset + i) % n);
                result.add(retargetItem(src,
                        eyebrowPrefix + " \u00B7 #" + (i + 1), targetPkg));
            }
        }
        return result;
    }

    private CinemaItem retargetItem(CinemaItem src, String eyebrow, String targetPkg) {
        String deepLink = src.deepLinkUrl;
        if ("com.netflix.mediaclient".equals(targetPkg)) {
            deepLink = "https://www.netflix.com/search?q=" + Uri.encode(src.title);
        } else if (!"com.stremio.one".equals(targetPkg) && deepLink != null && deepLink.startsWith("stremio://")) {
            deepLink = resolvedVidboxOrigin + "/home";
        }
        return new CinemaItem(
                src.id, src.title, eyebrow, src.overview,
                src.backdropUrl, src.thumbUrl, src.logoUrl,
                src.rating, src.year, src.runtimeMinutes,
                src.mediaType, deepLink, targetPkg);
    }

    /**
     * Fetches real live YouTube public Atom XML feeds across 6 channels using Android's
     * built-in zero-dependency {@link XmlPullParser}.
     */
    private boolean fetchLiveYoutubeFeeds() {
        List<List<BentoCard>> perChannel = new ArrayList<List<BentoCard>>();
        String ytPkg = preferredYoutubePkg();

        for (String[] ch : YOUTUBE_CHANNELS) {
            String badge = ch[0];
            String channelId = ch[1];
            String fallbackAuthor = ch[2];
            String url = "https://www.youtube.com/feeds/videos.xml?channel_id=" + channelId;
            try {
                HttpResult res = httpGetFollowRedirects(url, false, 7000);
                if (res != null && res.body != null && !res.body.isEmpty()) {
                    List<BentoCard> parsed = parseYoutubeAtomXml(res.body, badge, fallbackAuthor, ytPkg);
                    if (!parsed.isEmpty()) {
                        perChannel.add(parsed);
                    }
                }
            } catch (Throwable ignored) { }
        }

        if (perChannel.isEmpty()) return false;

        // Interleave round-robin across channels so top 3 hero cards & bottom 4 strip cards show diverse topics
        List<BentoCard> interleaved = new ArrayList<BentoCard>(12);
        for (int round = 0; round < 2 && interleaved.size() < 10; round++) {
            for (int c = 0; c < perChannel.size() && interleaved.size() < 10; c++) {
                List<BentoCard> chCards = perChannel.get(c);
                if (round < chCards.size()) {
                    interleaved.add(chCards.get(round));
                }
            }
        }

        if (interleaved.isEmpty()) return false;

        synchronized (lock) {
            this.youtubeCards = interleaved;
        }
        saveYoutubeCache(interleaved);
        return true;
    }

    private static List<BentoCard> parseYoutubeAtomXml(String xmlText, String badge,
                                                       String defaultChannel, String ytPkg) {
        List<BentoCard> cards = new ArrayList<BentoCard>(3);
        try {
            XmlPullParser parser = Xml.newPullParser();
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
            parser.setInput(new ByteArrayInputStream(xmlText.getBytes(StandardCharsets.UTF_8)), "UTF-8");

            String feedAuthor = defaultChannel;
            boolean inEntry = false;
            boolean inAuthor = false;
            String videoId = "";
            String title = "";
            String entryAuthor = "";
            String published = "";

            int event = parser.getEventType();
            while (event != XmlPullParser.END_DOCUMENT && cards.size() < 2) {
                if (event == XmlPullParser.START_TAG) {
                    String tag = parser.getName();
                    if ("entry".equals(tag)) {
                        inEntry = true;
                        videoId = "";
                        title = "";
                        entryAuthor = "";
                        published = "";
                    } else if ("author".equals(tag)) {
                        inAuthor = true;
                    } else if ("yt:videoId".equals(tag) || "videoId".equals(tag)) {
                        if (inEntry) videoId = safeNextText(parser);
                    } else if ("title".equals(tag)) {
                        if (inEntry && title.isEmpty()) title = safeNextText(parser);
                    } else if ("name".equals(tag)) {
                        String nm = safeNextText(parser);
                        if (inEntry && inAuthor) entryAuthor = nm;
                        else if (!inEntry && inAuthor && !nm.isEmpty()) feedAuthor = nm;
                    } else if ("published".equals(tag)) {
                        if (inEntry) published = safeNextText(parser);
                    }
                } else if (event == XmlPullParser.END_TAG) {
                    String tag = parser.getName();
                    if ("author".equals(tag)) {
                        inAuthor = false;
                    } else if ("entry".equals(tag)) {
                        inEntry = false;
                        if (!videoId.isEmpty() && !title.isEmpty()) {
                            String cleanTitle = cleanYoutubeTitle(title);
                            String author = !entryAuthor.isEmpty() ? entryAuthor : feedAuthor;
                            String dateCap = formatIsoDateShort(published);
                            String thumb = "https://i.ytimg.com/vi/" + videoId + "/hqdefault.jpg";
                            String watchUri = "https://www.youtube.com/watch?v=" + videoId;
                            cards.add(new BentoCard(
                                    "yt_" + videoId,
                                    badge,
                                    cleanTitle,
                                    author,
                                    dateCap,
                                    thumb,
                                    null,
                                    watchUri,
                                    ytPkg,
                                    0xFF6B1B29));
                        }
                    }
                }
                event = parser.next();
            }
        } catch (Throwable ignored) { }
        return cards;
    }

    /**
     * Fetches real live music charts & popular playlists from Deezer's free zero-auth API
     * ({@code https://api.deezer.com/chart/0}).
     */
    private boolean fetchLiveDeezerCharts() {
        try {
            HttpResult res = httpGetFollowRedirects("https://api.deezer.com/chart/0", false, 7000);
            if (res == null || res.body == null) return false;

            JSONObject root = new JSONObject(res.body);
            String spPkg = preferredSpotifyPkg();

            List<BentoCard> newTracks = new ArrayList<BentoCard>();
            JSONObject tracksWrapper = root.optJSONObject("tracks");
            JSONArray tracksArr = tracksWrapper != null ? tracksWrapper.optJSONArray("data") : null;
            if (tracksArr != null) {
                int limit = Math.min(tracksArr.length(), 6);
                for (int i = 0; i < limit; i++) {
                    JSONObject t = tracksArr.optJSONObject(i);
                    if (t == null) continue;
                    String title = t.optString("title", "").trim();
                    if (title.isEmpty()) continue;
                    JSONObject artistObj = t.optJSONObject("artist");
                    String artist = artistObj != null ? artistObj.optString("name", "Spotify Artist") : "Spotify Artist";
                    JSONObject albumObj = t.optJSONObject("album");
                    String cover = albumObj != null
                            ? albumObj.optString("cover_big", albumObj.optString("cover_medium", ""))
                            : "";
                    int durSec = t.optInt("duration", 195);
                    String durStr = (durSec / 60) + ":" + String.format(Locale.US, "%02d", durSec % 60);
                    String badge = (i == 0) ? "TOP TRACK" : (i == 1 ? "TRENDING STUDIO" : "GLOBAL CHART");
                    String action = "spotify:search:" + Uri.encode(title + " " + artist);

                    newTracks.add(new BentoCard(
                            "dz_trk_" + t.optLong("id", i),
                            badge,
                            title,
                            artist,
                            "#" + (i + 1) + " Today \u00B7 " + durStr,
                            cover.isEmpty() ? null : cover,
                            null,
                            action,
                            spPkg,
                            0xFF144D2F));
                }
            }

            List<BentoCard> newPlaylists = new ArrayList<BentoCard>();
            JSONObject plWrapper = root.optJSONObject("playlists");
            JSONArray plArr = plWrapper != null ? plWrapper.optJSONArray("data") : null;
            if (plArr != null) {
                int limit = Math.min(plArr.length(), 4);
                for (int i = 0; i < limit; i++) {
                    JSONObject p = plArr.optJSONObject(i);
                    if (p == null) continue;
                    String title = p.optString("title", "").trim();
                    if (title.isEmpty()) continue;
                    String pic = p.optString("picture_big", p.optString("picture_medium", ""));
                    int nbTracks = p.optInt("nb_tracks", 50);
                    String action = "spotify:search:" + Uri.encode(title);
                    newPlaylists.add(new BentoCard(
                            "dz_pl_" + p.optLong("id", i),
                            "PLAYLIST",
                            title,
                            "Curated Playlist",
                            nbTracks > 0 ? (nbTracks + " tracks") : "Top Mix",
                            pic.isEmpty() ? null : pic,
                            null,
                            action,
                            spPkg,
                            0xFF2C1E5C));
                }
            }

            if (newTracks.isEmpty()) return false;

            synchronized (lock) {
                this.deezerTracks = newTracks;
                if (!newPlaylists.isEmpty()) {
                    this.deezerPlaylists = newPlaylists;
                }
            }
            saveSpotifyCache(newTracks, newPlaylists);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Fetches Kutus, Kirinyaga (-0.5690, 37.3260) live weather:
     * 1) Primary: MET Norway locationforecast/2.0/compact
     * 2) Fallback: Open-Meteo with <0.25mm trace-drizzle noise filter
     */
    private boolean fetchKutusWeather() {
        if (fetchWeatherMetNorway()) return true;
        return fetchWeatherOpenMeteo();
    }

    private boolean fetchWeatherMetNorway() {
        try {
            String url = String.format(Locale.US,
                    "https://api.met.no/weatherapi/locationforecast/2.0/compact?lat=%.4f&lon=%.4f",
                    KUTUS_LAT, KUTUS_LON);
            HttpResult res = httpGetFollowRedirects(url, false, 7000);
            if (res == null || res.body == null) return false;

            JSONArray ts = new JSONObject(res.body)
                    .getJSONObject("properties")
                    .getJSONArray("timeseries");
            if (ts.length() == 0) return false;

            long nowMs = System.currentTimeMillis();
            SimpleDateFormat iso = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
            iso.setTimeZone(TimeZone.getTimeZone("UTC"));

            JSONObject best = ts.getJSONObject(0);
            long bestDiff = Long.MAX_VALUE;
            int limit = Math.min(ts.length(), 6);
            for (int i = 0; i < limit; i++) {
                JSONObject slot = ts.getJSONObject(i);
                try {
                    Date dt = iso.parse(slot.optString("time", ""));
                    if (dt != null) {
                        long diff = Math.abs(dt.getTime() - nowMs);
                        if (diff < bestDiff) {
                            bestDiff = diff;
                            best = slot;
                        }
                    }
                } catch (Throwable ignored) { }
            }

            JSONObject data = best.getJSONObject("data");
            JSONObject details = data.getJSONObject("instant").getJSONObject("details");
            double tempVal = details.optDouble("air_temperature", Double.NaN);
            if (Double.isNaN(tempVal)) return false;
            double cloudPct = details.optDouble("cloud_area_fraction", 40.0);

            String sym = "";
            double precip = 0.0;
            JSONObject next = data.optJSONObject("next_1_hours");
            if (next == null) next = data.optJSONObject("next_6_hours");
            if (next != null) {
                JSONObject sum = next.optJSONObject("summary");
                if (sum != null) sym = sum.optString("symbol_code", "");
                JSONObject nd = next.optJSONObject("details");
                if (nd != null) precip = nd.optDouble("precipitation_amount", 0.0);
            }

            int tempC = (int) Math.round(tempVal);
            String cond = metSymbolToText(sym, precip, cloudPct);
            applyAndCacheWeather(tempC, cond);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private boolean fetchWeatherOpenMeteo() {
        try {
            String url = String.format(Locale.US,
                    "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f"
                            + "&current=temperature_2m,weather_code,precipitation,cloud_cover&timezone=auto",
                    KUTUS_LAT, KUTUS_LON);
            HttpResult res = httpGetFollowRedirects(url, false, 6500);
            if (res == null || res.body == null) return false;

            JSONObject root = new JSONObject(res.body);
            JSONObject cur = root.optJSONObject("current");
            if (cur == null || !cur.has("temperature_2m")) return false;

            int tempC = (int) Math.round(cur.optDouble("temperature_2m", 23.0));
            int code = cur.optInt("weather_code", 2);
            double precip = cur.optDouble("precipitation", 0.0);
            double cloudPct = cur.optDouble("cloud_cover", 50.0);
            // Ignore bogus < 0.25 mm model drizzle / rain noise; fall back to the real cloud cover.
            if (((code >= 51 && code <= 67) || (code >= 80 && code <= 82)) && precip < 0.25) {
                code = cloudPct >= 78.0 ? 3 : (cloudPct >= 28.0 ? 2 : 0);
            }
            String cond = wmoCodeToText(code);
            applyAndCacheWeather(tempC, cond);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private void applyAndCacheWeather(int tempC, String cond) {
        this.weatherTempC = tempC;
        this.weatherCond = cond;
        this.weatherKnown = true;
        try {
            JSONObject o = new JSONObject();
            o.put("tempC", tempC);
            o.put("condition", cond);
            o.put("savedAt", System.currentTimeMillis());
            writeCacheFile(CACHE_WEATHER, o.toString());
        } catch (Throwable ignored) { }
    }

    private static String metSymbolToText(String sym, double precip, double cloudPct) {
        String s = sym != null ? sym.toLowerCase(Locale.US) : "";
        if (s.contains("thunder")) return "Thunderstorms";
        if (s.contains("heavyrain") || s.contains("rain")) {
            if (precip < 0.25) {
                return cloudPct >= 75.0 ? "Cloudy" : (cloudPct >= 28.0 ? "Partly cloudy" : "Clear sky");
            }
            return s.contains("shower") ? "Rain showers" : "Light rain";
        }
        if (s.contains("fog")) return "Misty";
        if (s.contains("partlycloudy") || s.contains("fair")) return "Partly cloudy";
        if (s.contains("cloudy")) return "Cloudy";
        if (s.contains("clearsky")) return "Clear sky";
        return cloudPct >= 75.0 ? "Cloudy" : (cloudPct >= 28.0 ? "Partly cloudy" : "Clear sky");
    }

    private static String wmoCodeToText(int code) {
        if (code == 0) return "Clear sky";
        if (code <= 2) return "Partly cloudy";
        if (code == 3) return "Cloudy";
        if (code <= 48) return "Misty";
        if (code <= 57) return "Light drizzle";
        if (code <= 67) return "Light rain";
        if (code <= 82) return "Rain showers";
        return "Thunderstorms";
    }

    // =========================================================================================
    // Live MediaSession & System Telemetry Snapshot
    // =========================================================================================

    private void ensureMediaListenerPermission() {
        try {
            String target = new ComponentName(appCtx, StageMediaListener.class).flattenToString();
            String cur = Settings.Secure.getString(appCtx.getContentResolver(), "enabled_notification_listeners");
            if (cur != null && cur.contains(target)) return;
            String next = (cur == null || cur.trim().isEmpty()) ? target : (cur.trim() + ":" + target);
            Settings.Secure.putString(appCtx.getContentResolver(), "enabled_notification_listeners", next);
        } catch (Throwable ignored) { }
    }

    private void registerMediaSessionWatcher() {
        if (sessionListenerRegistered || mediaSessionManager == null) return;
        try {
            ComponentName cn = new ComponentName(appCtx, StageMediaListener.class);
            mediaSessionManager.addOnActiveSessionsChangedListener(sessionsChangedListener, cn, mainHandler);
            sessionListenerRegistered = true;
        } catch (Throwable ignored) { }
    }

    private void unregisterMediaSessionWatcher() {
        if (!sessionListenerRegistered || mediaSessionManager == null) return;
        try {
            mediaSessionManager.removeOnActiveSessionsChangedListener(sessionsChangedListener);
        } catch (Throwable ignored) { }
        sessionListenerRegistered = false;
    }

    private void syncMediaSessions() {
        if (mediaSessionManager == null) return;
        try {
            ComponentName cn = new ComponentName(appCtx, StageMediaListener.class);
            List<MediaController> list = mediaSessionManager.getActiveSessions(cn);
            bindBestMediaController(list);
        } catch (Throwable ignored) {
            // Fallback when NotificationListener permission isn't granted yet: AudioManager check
            checkAudioManagerFallback();
        }
    }

    private void bindBestMediaController(List<MediaController> list) {
        MediaController best = null;
        int bestScore = 0;
        if (list != null) {
            for (MediaController mc : list) {
                if (mc == null || "com.android.bluetooth".equals(mc.getPackageName())) continue;
                int score = playbackRank(mc.getPlaybackState());
                if ("com.spotify.tv.android".equals(mc.getPackageName()) && score > 0) {
                    score += 1; // Prefer Spotify session when active
                }
                if (score > bestScore) {
                    bestScore = score;
                    best = mc;
                }
            }
        }

        if (best == null) {
            if (activeController != null || !mediaPkg.isEmpty()) {
                detachActiveController();
                clearMediaState();
            }
            checkAudioManagerFallback();
            return;
        }

        boolean changedSession = (activeController == null)
                || !best.getSessionToken().equals(activeController.getSessionToken());
        if (changedSession) {
            detachActiveController();
            activeController = best;
            try {
                activeController.registerCallback(controllerCallback, mainHandler);
            } catch (Throwable ignored) { }
        }
        readControllerState(activeController, changedSession || mediaTitle.isEmpty());
    }

    private void detachActiveController() {
        if (activeController != null) {
            try {
                activeController.unregisterCallback(controllerCallback);
            } catch (Throwable ignored) { }
        }
        activeController = null;
    }

    private void readControllerState(MediaController ctl, boolean reloadArt) {
        if (ctl == null) return;
        try {
            String pkg = ctl.getPackageName() != null ? ctl.getPackageName() : "";
            PlaybackState ps = ctl.getPlaybackState();
            int st = ps != null ? ps.getState() : PlaybackState.STATE_NONE;
            boolean playing = (st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING);
            long now = SystemClock.uptimeMillis();
            if (playing) {
                lastMediaPlayingUptime = now;
                if (!pkg.isEmpty()) {
                    stagePrefs.edit().putString(KEY_LAST_MEDIA_PKG, pkg).apply();
                }
            }

            MediaMetadata md = ctl.getMetadata();
            String title = "";
            String artist = "";
            if (md != null) {
                CharSequence t = md.getText(MediaMetadata.METADATA_KEY_TITLE);
                if (t == null || t.length() == 0) t = md.getText(MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
                if (t != null) title = t.toString().trim();

                CharSequence a = md.getText(MediaMetadata.METADATA_KEY_ARTIST);
                if (a == null || a.length() == 0) a = md.getText(MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
                if (a == null || a.length() == 0) a = md.getText(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE);
                if (a != null) artist = a.toString().trim();

                readSessionArt(md, pkg, title, reloadArt);
            } else if (!(pkg + "|").equals(mediaArtTrackKey)) {
                resetArt(pkg + "|");
                requestArtAsync(pkg + "|", pkg, null);
            }
            this.mediaPkg = pkg;
            this.mediaPlaying = playing;
            this.mediaPausedRecent = (st == PlaybackState.STATE_PAUSED)
                    && (lastMediaPlayingUptime == 0L || (now - lastMediaPlayingUptime) < 15L * 60L * 1000L);
            this.mediaTitle = title;
            this.mediaArtist = artist;
        } catch (Throwable ignored) { }
    }

    // ---- Now Playing art: always the real session's art, never another app's ----

    /** Reads cover art from the session's metadata; falls back to its art URI, then to the app icon. */
    private void readSessionArt(MediaMetadata md, String pkg, String title, boolean reloadArt) {
        String trackKey = pkg + "|" + title;
        boolean trackChanged = !trackKey.equals(mediaArtTrackKey);
        Bitmap rawArt = null;
        try {
            rawArt = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
            if (rawArt == null) rawArt = md.getBitmap(MediaMetadata.METADATA_KEY_ART);
            if (rawArt == null) rawArt = md.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
        } catch (Throwable ignored) { }
        if (rawArt != null && !rawArt.isRecycled() && rawArt.getWidth() > 1 && rawArt.getHeight() > 1) {
            int rawId = System.identityHashCode(rawArt);
            if (!trackChanged && !reloadArt && rawId == lastRawArtId && mediaArtBitmap != null && !mediaArtIsFallback) {
                return;
            }
            Bitmap copy = scaleArt(rawArt);
            if (copy != null) {
                mediaArtBitmap = copy;
                mediaArtIsFallback = false;
                mediaArtTrackKey = trackKey;
                lastRawArtId = rawId;
                return;
            }
        }
        if (trackChanged) resetArt(trackKey);
        if (mediaArtBitmap == null) {
            String uri = null;
            try {
                uri = md.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI);
                if (uri == null || uri.isEmpty()) uri = md.getString(MediaMetadata.METADATA_KEY_ART_URI);
                if (uri == null || uri.isEmpty()) uri = md.getString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI);
            } catch (Throwable ignored) { }
            requestArtAsync(trackKey, pkg, uri);
        }
    }

    private void resetArt(String trackKey) {
        mediaArtBitmap = null;
        mediaArtIsFallback = false;
        mediaArtTrackKey = trackKey;
        lastRawArtId = 0;
    }

    private static Bitmap scaleArt(Bitmap raw) {
        try {
            int maxSide = 320;
            float scale = Math.min(1f, maxSide / (float) Math.max(raw.getWidth(), raw.getHeight()));
            int tw = Math.max(1, Math.round(raw.getWidth() * scale));
            int th = Math.max(1, Math.round(raw.getHeight() * scale));
            Bitmap copy = Bitmap.createScaledBitmap(raw, tw, th, true);
            if (copy == raw) copy = raw.copy(Bitmap.Config.RGB_565, false);
            return copy;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Background: load the art URI (http / content / file), else bake the playing app's own icon art. */
    private void requestArtAsync(final String trackKey, final String pkg, final String uri) {
        if (pkg == null || pkg.isEmpty() || trackKey.equals(pendingArtKey)) return;
        pendingArtKey = trackKey;
        try {
            mediaExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    Bitmap b = null;
                    boolean fallback = false;
                    try {
                        if (uri != null && !uri.isEmpty()) b = decodeArtUri(uri);
                    } catch (Throwable ignored) { }
                    if (b == null) {
                        try {
                            String label = resolveLabelQuick(pkg);
                            int accent = com.bajee.stagelauncher.ui.DockIconFactory.getAppAccentColor(appCtx, pkg, 0xFF3A5AC8);
                            b = StageArt.renderAppCard(appCtx, pkg, label, accent, 320, 320);
                            fallback = b != null;
                        } catch (Throwable ignored) { }
                    }
                    final Bitmap out = b;
                    final boolean isFallback = fallback;
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (trackKey.equals(pendingArtKey)) pendingArtKey = "";
                            String cur = mediaPkg + "|" + mediaTitle;
                            if (out == null || !trackKey.equals(cur) || !trackKey.equals(mediaArtTrackKey)) return;
                            if (mediaArtBitmap != null && !mediaArtIsFallback) return; // real art won meanwhile
                            mediaArtBitmap = out;
                            mediaArtIsFallback = isFallback;
                            snapshotAsyncThenNotify();
                        }
                    });
                }
            });
        } catch (Throwable t) {
            pendingArtKey = "";
        }
    }

    private Bitmap decodeArtUri(String uriStr) {
        byte[] data = null;
        if (uriStr.startsWith("http://") || uriStr.startsWith("https://")) {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(uriStr).openConnection();
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(6000);
                conn.setInstanceFollowRedirects(true);
                conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) LiteStage");
                if (conn.getResponseCode() / 100 != 2) return null;
                data = readCapped(conn.getInputStream(), 3 * 1024 * 1024);
            } catch (Throwable t) {
                return null;
            } finally {
                if (conn != null) {
                    try { conn.disconnect(); } catch (Throwable ignored) { }
                }
            }
        } else {
            InputStream in = null;
            try {
                in = appCtx.getContentResolver().openInputStream(Uri.parse(uriStr));
                if (in != null) data = readCapped(in, 3 * 1024 * 1024);
            } catch (Throwable t) {
                return null;
            } finally {
                if (in != null) {
                    try { in.close(); } catch (Throwable ignored) { }
                }
            }
        }
        if (data == null || data.length == 0) return null;
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, o);
        if (o.outWidth <= 0 || o.outHeight <= 0) return null;
        int sample = 1;
        while (Math.max(o.outWidth, o.outHeight) / (sample * 2) >= 320) sample *= 2;
        BitmapFactory.Options d = new BitmapFactory.Options();
        d.inSampleSize = sample;
        d.inPreferredConfig = Bitmap.Config.RGB_565;
        Bitmap raw = BitmapFactory.decodeByteArray(data, 0, data.length, d);
        if (raw == null) return null;
        Bitmap scaled = scaleArt(raw);
        if (scaled != null && scaled != raw) raw.recycle();
        return scaled != null ? scaled : raw;
    }

    private static byte[] readCapped(InputStream in, int cap) throws java.io.IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream(64 * 1024);
        byte[] buf = new byte[16 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) {
            bos.write(buf, 0, n);
            if (bos.size() > cap) return null;
        }
        return bos.toByteArray();
    }

    private String resolveLabelQuick(String pkg) {
        if (pkg == null || pkg.isEmpty()) return "";
        if ("io.gh.reisxd.tizentube.cobalt".equals(pkg)) return "YouTube";
        if ("org.smarttube.stable".equals(pkg)) return "SmartTube";
        try {
            PackageManager pm = appCtx.getPackageManager();
            CharSequence cs = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0));
            if (cs != null && cs.length() > 0) return cs.toString();
        } catch (Throwable ignored) { }
        return pkg;
    }

    /** No session any more: forget title, app and art so nothing stale shows on another app's stage. */
    private void clearMediaState() {
        mediaTitle = "";
        mediaArtist = "";
        mediaPkg = "";
        mediaPlaying = false;
        mediaPausedRecent = false;
        resetArt("");
        pendingArtKey = "";
    }

    /** Snapshot reads /proc and storage: never on the UI thread. Notifies the UI when it is fresh. */
    private void snapshotAsyncThenNotify() {
        try {
            mediaExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        updateSystemSnapshotInternal(true);
                    } catch (Throwable ignored) { }
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            notifyDataUpdatedDebounced();
                        }
                    });
                }
            });
        } catch (Throwable t) {
            notifyDataUpdatedDebounced();
        }
    }

    private void checkAudioManagerFallback() {
        try {
            AudioManager am = (AudioManager) appCtx.getSystemService(Context.AUDIO_SERVICE);
            boolean active = am != null && am.isMusicActive();
            this.mediaPlaying = active;
            if (!active) {
                this.mediaPausedRecent = false;
            } else if (this.mediaTitle.isEmpty()) {
                this.mediaTitle = "Background Audio";
                this.mediaArtist = "Playing on TV";
            }
        } catch (Throwable ignored) { }
    }

    private static int playbackRank(PlaybackState ps) {
        if (ps == null) return 0;
        int st = ps.getState();
        if (st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING) return 4;
        if (st == PlaybackState.STATE_PAUSED) return 2;
        return 0;
    }

    private void refreshMediaAndSystemAsync() {
        syncMediaSessions();
        mediaExecutor.execute(new Runnable() {
            @Override
            public void run() {
                updateSystemSnapshotInternal(true);
            }
        });
    }

    private SystemSnapshot updateSystemSnapshotInternal(boolean notifyListener) {
        // 1. RAM telemetry
        int ramTotalMb = 963;
        int ramFreeMb = 320;
        try {
            ActivityManager am = (ActivityManager) appCtx.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                if (mi.totalMem > 0) {
                    ramTotalMb = (int) (mi.totalMem / (1024L * 1024L));
                    ramFreeMb = (int) (mi.availMem / (1024L * 1024L));
                }
            }
        } catch (Throwable ignored) { }
        int ramUsedMb = Math.max(0, ramTotalMb - ramFreeMb);

        // 2. Brightness level (15..100%)
        int brightnessPct = readBrightnessPercent();

        // 3. Network connectivity & TrafficStats Mbps delta
        String networkName = detectNetworkName();
        long nowMs = SystemClock.uptimeMillis();
        long rx = TrafficStats.getTotalRxBytes();
        long tx = TrafficStats.getTotalTxBytes();
        if (rx >= 0 && tx >= 0 && lastRxBytes >= 0 && lastTrafficSampleMs > 0 && nowMs > lastTrafficSampleMs) {
            double dtSec = (nowMs - lastTrafficSampleMs) / 1000.0;
            if (dtSec >= 0.4) {
                double downMbps = Math.max(0.0, ((rx - lastRxBytes) * 8.0) / (dtSec * 1_000_000.0));
                double upMbps = Math.max(0.0, ((tx - lastTxBytes) * 8.0) / (dtSec * 1_000_000.0));
                lastSpeedLine = String.format(Locale.US, "\u2193 %.1f Mbps \u00B7 \u2191 %.1f Mbps", downMbps, upMbps);
            }
        }
        lastRxBytes = rx;
        lastTxBytes = tx;
        lastTrafficSampleMs = nowMs;

        // 4. USB removable drive check (e.g. OPENCORE)
        String usbName = detectMountedUsbLabel();
        boolean usbAttached = (usbName != null && !usbName.isEmpty());

        // 5. Formatted Kutus weather line
        String wxLine = "Kutus \u00B7 " + weatherTempC + "\u00B0 \u00B7 " + weatherCond;

        final SystemSnapshot snap = new SystemSnapshot(
                "Kutus",
                wxLine,
                weatherTempC,
                weatherCond,
                ramUsedMb,
                ramTotalMb,
                ramFreeMb,
                brightnessPct,
                networkName,
                lastSpeedLine,
                usbAttached,
                usbAttached ? usbName : "No USB",
                mediaPlaying,
                mediaTitle != null ? mediaTitle : "",
                mediaArtist != null ? mediaArtist : "",
                mediaPkg != null ? mediaPkg : "");

        this.currentSnapshot = snap;

        if (notifyListener && listener != null) {
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    listener.onSystemUpdated(snap);
                }
            });
        }
        return snap;
    }

    private long readAvailableRamMb() {
        try {
            ActivityManager am = (ActivityManager) appCtx.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                if (mi.availMem > 0) return mi.availMem / (1024L * 1024L);
            }
        } catch (Throwable ignored) { }
        try (BufferedReader br = new BufferedReader(new FileReader("/proc/meminfo"))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (line.startsWith("MemAvailable:")) {
                    String[] parts = line.trim().split("\\s+");
                    if (parts.length >= 2) return Long.parseLong(parts[1]) / 1024L;
                }
            }
        } catch (Throwable ignored) { }
        return 300L;
    }

    private int readBrightnessPercent() {
        try {
            SharedPreferences bp = appCtx.getSharedPreferences(PREFS_BRIGHTNESS, Context.MODE_MULTI_PROCESS);
            if (bp.contains(KEY_BRIGHTNESS_PCT)) {
                return Math.max(15, Math.min(100, bp.getInt(KEY_BRIGHTNESS_PCT, 100)));
            }
        } catch (Throwable ignored) { }
        try {
            Context classicCtx = appCtx.createPackageContext(CLASSIC_HOME_PKG, 0);
            SharedPreferences classicBp = classicCtx.getSharedPreferences(PREFS_BRIGHTNESS, Context.MODE_MULTI_PROCESS);
            if (classicBp.contains(KEY_BRIGHTNESS_PCT)) {
                return Math.max(15, Math.min(100, classicBp.getInt(KEY_BRIGHTNESS_PCT, 100)));
            }
        } catch (Throwable ignored) { }
        try {
            int sysBr = Settings.System.getInt(appCtx.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 255);
            int pct = Math.round((sysBr / 255f) * 100f);
            return Math.max(15, Math.min(100, pct));
        } catch (Throwable ignored) { }
        return 100;
    }

    @SuppressWarnings("deprecation")
    private String detectNetworkName() {
        try {
            ConnectivityManager cm = (ConnectivityManager) appCtx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return "Wi-Fi";
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                Network active = cm.getActiveNetwork();
                NetworkCapabilities nc = active != null ? cm.getNetworkCapabilities(active) : null;
                if (nc == null || !nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                    return "Offline";
                }
                if (nc.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
                    return "Ethernet LAN";
                }
                if (nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                    try {
                        WifiManager wm = (WifiManager) appCtx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                        WifiInfo wi = wm != null ? wm.getConnectionInfo() : null;
                        String ssid = wi != null ? wi.getSSID() : null;
                        if (ssid != null && !ssid.isEmpty() && !"<unknown ssid>".equalsIgnoreCase(ssid)) {
                            return ssid.replace("\"", "").trim();
                        }
                    } catch (Throwable ignored) { }
                    return "Wi-Fi Connected";
                }
            }
        } catch (Throwable ignored) { }
        return "Wi-Fi Connected";
    }

    private String detectMountedUsbLabel() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                StorageManager sm = (StorageManager) appCtx.getSystemService(Context.STORAGE_SERVICE);
                if (sm != null) {
                    for (StorageVolume vol : sm.getStorageVolumes()) {
                        if (vol != null && vol.isRemovable()
                                && Environment.MEDIA_MOUNTED.equals(vol.getState())) {
                            String desc = vol.getDescription(appCtx);
                            return (desc != null && !desc.trim().isEmpty()) ? desc.trim() : "USB Drive";
                        }
                    }
                }
            }
        } catch (Throwable ignored) { }
        try {
            File[] dirs = new File("/storage").listFiles();
            if (dirs != null) {
                for (File f : dirs) {
                    String name = f.getName();
                    if (!f.isDirectory() || name.startsWith(".")
                            || "emulated".equalsIgnoreCase(name)
                            || "self".equalsIgnoreCase(name)) {
                        continue;
                    }
                    return name;
                }
            }
        } catch (Throwable ignored) { }
        return null;
    }

    private static String detectLocalIpv4() {
        try {
            Enumeration<NetworkInterface> ifs = NetworkInterface.getNetworkInterfaces();
            while (ifs != null && ifs.hasMoreElements()) {
                NetworkInterface nif = ifs.nextElement();
                if (nif == null || nif.isLoopback() || !nif.isUp()) continue;
                Enumeration<InetAddress> addrs = nif.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) {
                        return addr.getHostAddress();
                    }
                }
            }
        } catch (Throwable ignored) { }
        return "192.168.88.244";
    }

    private void registerReceiversIfNeeded() {
        if (receiversRegistered) return;
        try {
            IntentFilter pf = new IntentFilter();
            pf.addAction(Intent.ACTION_PACKAGE_ADDED);
            pf.addAction(Intent.ACTION_PACKAGE_REMOVED);
            pf.addAction(Intent.ACTION_PACKAGE_REPLACED);
            pf.addDataScheme("package");
            appCtx.registerReceiver(pkgReceiver, pf);

            IntentFilter uf = new IntentFilter();
            uf.addAction(Intent.ACTION_MEDIA_MOUNTED);
            uf.addAction(Intent.ACTION_MEDIA_UNMOUNTED);
            uf.addAction(Intent.ACTION_MEDIA_EJECT);
            uf.addAction(Intent.ACTION_MEDIA_REMOVED);
            uf.addDataScheme("file");
            appCtx.registerReceiver(usbReceiver, uf);

            receiversRegistered = true;
        } catch (Throwable ignored) { }
    }

    private void unregisterReceivers() {
        if (!receiversRegistered) return;
        try { appCtx.unregisterReceiver(pkgReceiver); } catch (Throwable ignored) { }
        try { appCtx.unregisterReceiver(usbReceiver); } catch (Throwable ignored) { }
        receiversRegistered = false;
    }

    private void notifyDataUpdatedDebounced() {
        mainHandler.removeCallbacks(coalescedDataNotify);
        mainHandler.postDelayed(coalescedDataNotify, 110L);
    }

    // =========================================================================================
    // Instant Cold-Boot Disk Cache + Real Verified Seed Fallbacks (NEVER Blank!)
    // =========================================================================================

    private void seedCuratedDefaults() {
        List<CinemaItem> seedVidbox = Arrays.asList(
                new CinemaItem("seed_dune2", "Dune: Part Two", "Vidbox TV \u00B7 #1 Trending Today",
                        "Paul Atreides unites with Chani and the Fremen while on a warpath of revenge against the conspirators who destroyed his family.",
                        "https://images.metahub.space/background/medium/tt15239678/img",
                        "https://images.metahub.space/background/small/tt15239678/img",
                        "https://images.metahub.space/logo/medium/tt15239678/img",
                        8.4, "2024", 167, "movie", "https://vidbox.cc/home", "com.vidbox.tv"),
                new CinemaItem("seed_avengers", "Avengers: Doomsday", "Vidbox TV \u00B7 #2 Trending Today",
                        "Beloved heroes from three distinct universes are set on a collision course facing an existential threat unlike anything encountered before.",
                        "https://image.tmdb.org/t/p/w1280/tXNt66khUBZcusc22INKCeGRr4l.jpg",
                        "https://image.tmdb.org/t/p/w500/tXNt66khUBZcusc22INKCeGRr4l.jpg",
                        "https://image.tmdb.org/t/p/w500/ggTGX5lMwzoSbm2WmlAFBK0EQdO.png",
                        7.9, "2026", 148, "movie", "https://vidbox.cc/movie/1003596", "com.vidbox.tv"),
                new CinemaItem("seed_dune3", "Dune: Part Three", "Vidbox TV \u00B7 #3 Trending Today",
                        "Nearly two decades after seizing control of the Imperium, Paul Atreides faces political conspiracy across the known universe.",
                        "https://image.tmdb.org/t/p/w1280/Ab0xvjvnZIbqKUItfX08jf1qH17.jpg",
                        "https://image.tmdb.org/t/p/w500/Ab0xvjvnZIbqKUItfX08jf1qH17.jpg",
                        "https://image.tmdb.org/t/p/w500/6G6GVMeSG9vZWAMHW5c3hdZi5Z4.png",
                        7.8, "2026", 156, "movie", "https://vidbox.cc/movie/1170608", "com.vidbox.tv"),
                new CinemaItem("seed_raygunn", "Ray Gunn", "Vidbox TV \u00B7 #4 Sci-Fi Noir",
                        "In Metropia, a gigantic city in an alternate future, private eye Raymond Gunn is drawn into a high-stakes mystery.",
                        "https://images.metahub.space/background/medium/tt18270542/img",
                        "https://images.metahub.space/background/small/tt18270542/img",
                        "https://images.metahub.space/logo/medium/tt18270542/img",
                        7.5, "2026", 120, "movie", "https://vidbox.cc/home", "com.vidbox.tv"),
                new CinemaItem("seed_hp", "Harry Potter", "Vidbox TV \u00B7 #5 Fantasy Series",
                        "A letter of admittance to Hogwarts School of Witchcraft and Wizardry opens up a hidden world of friendship, magic, and destiny.",
                        "https://image.tmdb.org/t/p/w1280/wqN3ZqCQfVYuLFowJ0vBFijcpQH.jpg",
                        "https://image.tmdb.org/t/p/w500/wqN3ZqCQfVYuLFowJ0vBFijcpQH.jpg",
                        "https://image.tmdb.org/t/p/w500/yt48YkQPnutGCyCXSXkHnpRjPFM.png",
                        7.9, "2026", 58, "tv", "https://vidbox.cc/tv/224377", "com.vidbox.tv"),
                new CinemaItem("seed_dune1", "Dune", "Vidbox TV \u00B7 #6 Epic Sci-Fi",
                        "Paul Atreides arrives on Arrakis after his father accepts the stewardship of the dangerous desert planet.",
                        "https://images.metahub.space/background/medium/tt1160419/img",
                        "https://images.metahub.space/background/small/tt1160419/img",
                        "https://images.metahub.space/logo/medium/tt1160419/img",
                        8.0, "2021", 155, "movie", "https://vidbox.cc/home", "com.vidbox.tv")
        );

        List<CinemaItem> seedNetflix = Arrays.asList(
                new CinemaItem("seed_dexter", "Dexter: Resurrection", "Netflix \u00B7 #1 Top 10 Today",
                        "Dexter Morgan awakens from a coma and sets out for New York City, determined to find Harrison while Miami Metro closes in.",
                        "https://images.metahub.space/background/medium/tt33043892/img",
                        "https://images.metahub.space/background/small/tt33043892/img",
                        "https://images.metahub.space/logo/medium/tt33043892/img",
                        9.0, "2026", 54, "tv", "https://www.netflix.com/search?q=Dexter", "com.netflix.mediaclient"),
                new CinemaItem("seed_bclover", "Black Clover", "Netflix \u00B7 #2 Anime Series",
                        "Asta and Yuno compete against rival knights across the Clover Kingdom to become the next Emperor Magus.",
                        "https://images.metahub.space/background/medium/tt7441658/img",
                        "https://images.metahub.space/background/small/tt7441658/img",
                        "https://images.metahub.space/logo/medium/tt7441658/img",
                        8.2, "2026", 25, "tv", "https://www.netflix.com/search?q=Black%20Clover", "com.netflix.mediaclient"),
                new CinemaItem("seed_nocturne", "Nocturne", "Netflix \u00B7 #3 Crime Thriller",
                        "Ex-soldier Jonah Lynn leaves Philadelphia for a quiet life until a relentless killer threatens his new home and family.",
                        "https://images.metahub.space/background/medium/tt26598805/img",
                        "https://images.metahub.space/background/small/tt26598805/img",
                        "https://images.metahub.space/logo/medium/tt26598805/img",
                        8.1, "2026", 47, "tv", "https://www.netflix.com/search?q=Nocturne", "com.netflix.mediaclient"),
                new CinemaItem("seed_omitb", "Only Murders in the Building", "Netflix \u00B7 #4 Mystery Comedy",
                        "Three eccentric New York neighbors solve murders that hit close to home through their hit true-crime podcast.",
                        "https://images.metahub.space/background/medium/tt11691774/img",
                        "https://images.metahub.space/background/small/tt11691774/img",
                        "https://images.metahub.space/logo/medium/tt11691774/img",
                        8.0, "2025", 35, "tv", "https://www.netflix.com/search?q=Only%20Murders", "com.netflix.mediaclient"),
                new CinemaItem("seed_theranos", "You Can See Everything", "Netflix \u00B7 #5 Documentary",
                        "Thirty-four days before prison, a film crew documents an intimate portrait that evolves into a mind-bending three-year journey.",
                        "https://images.metahub.space/background/medium/tt45368240/img",
                        "https://images.metahub.space/background/small/tt45368240/img",
                        "https://images.metahub.space/logo/medium/tt45368240/img",
                        7.9, "2026", 175, "movie", "https://www.netflix.com/search?q=Documentary", "com.netflix.mediaclient"),
                new CinemaItem("seed_rocky", "I Play Rocky", "Netflix \u00B7 #6 Biography Drama",
                        "A struggling young actor writes the ultimate underdog screenplay and refuses to sell it unless he plays the lead role himself.",
                        "https://images.metahub.space/background/medium/tt11995650/img",
                        "https://images.metahub.space/background/small/tt11995650/img",
                        "https://images.metahub.space/logo/medium/tt11995650/img",
                        7.8, "2026", 128, "movie", "https://www.netflix.com/search?q=Rocky", "com.netflix.mediaclient")
        );

        List<CinemaItem> seedMovieBox = Arrays.asList(
                retargetItem(seedVidbox.get(1), "MovieBox \u00B7 #1 Popular Movie", "com.community.mbox.tv"),
                retargetItem(seedVidbox.get(2), "MovieBox \u00B7 #2 Sci-Fi Blockbuster", "com.community.mbox.tv"),
                retargetItem(seedVidbox.get(3), "MovieBox \u00B7 #3 Action Mystery", "com.community.mbox.tv"),
                retargetItem(seedNetflix.get(5), "MovieBox \u00B7 #4 Feature Drama", "com.community.mbox.tv"),
                retargetItem(seedVidbox.get(0), "MovieBox \u00B7 #5 IMAX Epic", "com.community.mbox.tv"),
                retargetItem(seedVidbox.get(4), "MovieBox \u00B7 #6 Adventure", "com.community.mbox.tv")
        );

        String ytPkg = preferredYoutubePkg();
        List<BentoCard> seedYt = Arrays.asList(
                new BentoCard("yt_h_eoe--f5Jk", "SCIENCE", "The Most Terrifying Virus on Earth",
                        "Kurzgesagt \u2013 In a Nutshell", "Dec 15",
                        "https://i.ytimg.com/vi/h_eoe--f5Jk/hqdefault.jpg", null,
                        "https://www.youtube.com/watch?v=h_eoe--f5Jk", ytPkg, 0xFF6B1B29),
                new BentoCard("yt_UuPoIBXOttw", "TECH", "OnePlus 16 Review But I Respect Your Time",
                        "Marques Brownlee", "Dec 23",
                        "https://i.ytimg.com/vi/UuPoIBXOttw/hqdefault.jpg", null,
                        "https://www.youtube.com/watch?v=UuPoIBXOttw", ytPkg, 0xFF4A481E),
                new BentoCard("yt_QazQbr7aFWo", "SCIENCE", "Why does everything important run on Linux?",
                        "Veritasium", "Dec 15",
                        "https://i.ytimg.com/vi/QazQbr7aFWo/hqdefault.jpg", null,
                        "https://www.youtube.com/watch?v=QazQbr7aFWo", ytPkg, 0xFF6B1B29),
                new BentoCard("yt_GwPjjKjOf1E", "KENYA NEWS", "Citizen TV Live: National Development Priorities",
                        "Citizen TV Kenya", "Today",
                        "https://i.ytimg.com/vi/GwPjjKjOf1E/hqdefault.jpg", null,
                        "https://www.youtube.com/watch?v=GwPjjKjOf1E", ytPkg, 0xFF6B1B29),
                new BentoCard("yt_Cpu37OcZkDs", "ENTERTAINMENT", "Rock Paper Scissors Trapdoors",
                        "MrBeast", "Dec 26",
                        "https://i.ytimg.com/vi/Cpu37OcZkDs/hqdefault.jpg", null,
                        "https://www.youtube.com/watch?v=Cpu37OcZkDs", ytPkg, 0xFF4A481E),
                new BentoCard("yt_chQMv06eC_M", "CULTURE", "Surrounded: Modern Culture Debate",
                        "Jubilee", "Dec 27",
                        "https://i.ytimg.com/vi/chQMv06eC_M/hqdefault.jpg", null,
                        "https://www.youtube.com/watch?v=chQMv06eC_M", ytPkg, 0xFF6B1B29)
        );

        String spPkg = preferredSpotifyPkg();
        List<BentoCard> seedSpTracks = Arrays.asList(
                new BentoCard("sp_s1", "TOP TRACK", "Timeless", "The Weeknd & Playboi Carti",
                        "#1 Global \u00B7 4:16",
                        "https://cdn-images.dzcdn.net/images/cover/d106a74134c05d19cc5940f078b2b22d/500x500-000000-80-0-0.jpg",
                        null, "spotify:search:Timeless%20The%20Weeknd", spPkg, 0xFF144D2F),
                new BentoCard("sp_s2", "TRENDING STUDIO", "Luther", "Kendrick Lamar & SZA",
                        "#2 Global \u00B7 2:57", null, null,
                        "spotify:search:Luther%20Kendrick%20Lamar", spPkg, 0xFF144D2F),
                new BentoCard("sp_s3", "AFROBEATS HIT", "Calm Down", "Rema",
                        "East Africa Top \u00B7 3:39", null, null,
                        "spotify:search:Calm%20Down%20Rema", spPkg, 0xFF2C1E5C)
        );

        List<BentoCard> seedSpPlaylists = Arrays.asList(
                new BentoCard("sp_pl1", "PLAYLIST", "Today's Top Hits", "Spotify Charts",
                        "50 tracks", null, null, "spotify:search:Todays%20Top%20Hits", spPkg, 0xFF2C1E5C),
                new BentoCard("sp_pl2", "PLAYLIST", "Afrobeats & Nairobi Vibes", "East Africa Mix",
                        "60 tracks", null, null, "spotify:search:Afrobeats%20Hits", spPkg, 0xFF2C1E5C)
        );

        synchronized (lock) {
            cinemaByDock.put("vidbox", seedVidbox);
            cinemaByDock.put("netflix", seedNetflix);
            cinemaByDock.put("moviebox", seedMovieBox);
            cinemaByDock.put("stremio", seedVidbox);
            cinemaByDock.put("plex", seedMovieBox);
            cinemaByDock.put("prime", seedNetflix);
            cinemaByDock.put("disney", seedVidbox);
            cinemaByDock.put("appletv", seedNetflix);
            youtubeCards = new ArrayList<BentoCard>(seedYt);
            deezerTracks = new ArrayList<BentoCard>(seedSpTracks);
            deezerPlaylists = new ArrayList<BentoCard>(seedSpPlaylists);
        }
    }

    private void loadAllDiskCaches() {
        // 1. Weather disk cache
        try {
            String wxRaw = readCacheFile(CACHE_WEATHER);
            if (wxRaw != null) {
                JSONObject o = new JSONObject(wxRaw);
                this.weatherTempC = o.optInt("tempC", 23);
                this.weatherCond = o.optString("condition", "Clear sky");
                this.weatherKnown = true;
                long savedAt = o.optLong("savedAt", 0L);
                if (System.currentTimeMillis() - savedAt < WEATHER_TTL_MS) {
                    this.lastWeatherFetchMs = savedAt;
                }
            }
        } catch (Throwable ignored) { }

        // 2. Cinema disk cache
        try {
            String cinRaw = readCacheFile(CACHE_CINEMA);
            if (cinRaw != null) {
                JSONObject root = new JSONObject(cinRaw);
                JSONObject buckets = root.optJSONObject("buckets");
                if (buckets != null) {
                    Map<String, List<CinemaItem>> loaded = new HashMap<String, List<CinemaItem>>();
                    JSONArray names = buckets.names();
                    if (names != null) {
                        for (int i = 0; i < names.length(); i++) {
                            String key = names.optString(i, "");
                            JSONArray arr = buckets.optJSONArray(key);
                            if (arr == null) continue;
                            List<CinemaItem> list = new ArrayList<CinemaItem>(arr.length());
                            for (int j = 0; j < arr.length(); j++) {
                                JSONObject c = arr.optJSONObject(j);
                                if (c == null) continue;
                                String logo = c.optString("logoUrl", "");
                                list.add(new CinemaItem(
                                        c.optString("id", "c_" + j),
                                        c.optString("title", ""),
                                        c.optString("eyebrow", ""),
                                        c.optString("overview", ""),
                                        c.optString("backdropUrl", ""),
                                        c.optString("thumbUrl", ""),
                                        logo.isEmpty() ? null : logo,
                                        c.optDouble("rating", 0.0),
                                        c.optString("year", "2026"),
                                        c.optInt("runtimeMinutes", 0),
                                        c.optString("mediaType", "movie"),
                                        c.optString("deepLinkUrl", ""),
                                        c.optString("targetPackage", "com.vidbox.tv")));
                            }
                            if (!list.isEmpty()) loaded.put(key, list);
                        }
                    }
                    synchronized (lock) {
                        cinemaByDock.putAll(loaded);
                    }
                }
            }
        } catch (Throwable ignored) { }

        // 3. YouTube disk cache
        try {
            String ytRaw = readCacheFile(CACHE_YOUTUBE);
            if (ytRaw != null) {
                JSONArray arr = new JSONObject(ytRaw).optJSONArray("cards");
                if (arr != null && arr.length() > 0) {
                    List<BentoCard> list = deserializeBentoArray(arr, preferredYoutubePkg());
                    if (!list.isEmpty()) {
                        synchronized (lock) {
                            youtubeCards = list;
                        }
                    }
                }
            }
        } catch (Throwable ignored) { }

        // 4. Spotify / Deezer disk cache
        try {
            String spRaw = readCacheFile(CACHE_SPOTIFY);
            if (spRaw != null) {
                JSONObject root = new JSONObject(spRaw);
                String spPkg = preferredSpotifyPkg();
                List<BentoCard> trks = deserializeBentoArray(root.optJSONArray("tracks"), spPkg);
                List<BentoCard> pls = deserializeBentoArray(root.optJSONArray("playlists"), spPkg);
                synchronized (lock) {
                    if (!trks.isEmpty()) deezerTracks = trks;
                    if (!pls.isEmpty()) deezerPlaylists = pls;
                }
            }
        } catch (Throwable ignored) { }
    }

    private void saveCinemaCache(Map<String, List<CinemaItem>> map) {
        try {
            JSONObject buckets = new JSONObject();
            for (Map.Entry<String, List<CinemaItem>> e : map.entrySet()) {
                JSONArray arr = new JSONArray();
                for (CinemaItem c : e.getValue()) {
                    JSONObject o = new JSONObject();
                    o.put("id", c.id);
                    o.put("title", c.title);
                    o.put("eyebrow", c.eyebrow);
                    o.put("overview", c.overview);
                    o.put("backdropUrl", c.backdropUrl);
                    o.put("thumbUrl", c.thumbUrl);
                    o.put("logoUrl", c.logoUrl != null ? c.logoUrl : "");
                    o.put("rating", c.rating);
                    o.put("year", c.year);
                    o.put("runtimeMinutes", c.runtimeMinutes);
                    o.put("mediaType", c.mediaType);
                    o.put("deepLinkUrl", c.deepLinkUrl);
                    o.put("targetPackage", c.targetPackage);
                    arr.put(o);
                }
                buckets.put(e.getKey(), arr);
            }
            JSONObject root = new JSONObject();
            root.put("savedAt", System.currentTimeMillis());
            root.put("buckets", buckets);
            writeCacheFile(CACHE_CINEMA, root.toString());
        } catch (Throwable ignored) { }
    }

    private void saveYoutubeCache(List<BentoCard> cards) {
        try {
            JSONObject root = new JSONObject();
            root.put("savedAt", System.currentTimeMillis());
            root.put("cards", serializeBentoArray(cards));
            writeCacheFile(CACHE_YOUTUBE, root.toString());
        } catch (Throwable ignored) { }
    }

    private void saveSpotifyCache(List<BentoCard> tracks, List<BentoCard> playlists) {
        try {
            JSONObject root = new JSONObject();
            root.put("savedAt", System.currentTimeMillis());
            root.put("tracks", serializeBentoArray(tracks));
            root.put("playlists", serializeBentoArray(playlists));
            writeCacheFile(CACHE_SPOTIFY, root.toString());
        } catch (Throwable ignored) { }
    }

    private static JSONArray serializeBentoArray(List<BentoCard> list) throws Exception {
        JSONArray arr = new JSONArray();
        if (list == null) return arr;
        for (BentoCard c : list) {
            JSONObject o = new JSONObject();
            o.put("id", c.id);
            o.put("badge", c.badge);
            o.put("title", c.title);
            o.put("subtitle", c.subtitle);
            o.put("caption", c.caption);
            o.put("imageUrl", c.imageUrl != null ? c.imageUrl : "");
            o.put("actionUri", c.actionUri);
            o.put("accentColor", c.accentColor);
            arr.put(o);
        }
        return arr;
    }

    private static List<BentoCard> deserializeBentoArray(JSONArray arr, String pkg) {
        List<BentoCard> out = new ArrayList<BentoCard>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String img = o.optString("imageUrl", "");
            out.add(new BentoCard(
                    o.optString("id", "b_" + i),
                    o.optString("badge", ""),
                    o.optString("title", ""),
                    o.optString("subtitle", ""),
                    o.optString("caption", ""),
                    img.isEmpty() ? null : img,
                    null,
                    o.optString("actionUri", ""),
                    pkg,
                    o.optInt("accentColor", 0xFF144D2F)));
        }
        return out;
    }

    // =========================================================================================
    // HTTP, File & Parsing Helpers
    // =========================================================================================

    private static final class HttpResult {
        final String body;
        final String finalUrl;

        HttpResult(String body, String finalUrl) {
            this.body = body;
            this.finalUrl = finalUrl;
        }
    }

    private static HttpResult httpGetFollowRedirects(String urlStr, boolean rscHeader, int timeoutMs) {
        String current = urlStr;
        for (int hop = 0; hop < 4; hop++) {
            HttpURLConnection conn = null;
            try {
                URL u = new URL(current);
                conn = (HttpURLConnection) u.openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(timeoutMs);
                conn.setReadTimeout(timeoutMs + 2500);
                conn.setRequestMethod("GET");
                conn.setRequestProperty("Accept-Encoding", "gzip");
                if (rscHeader) {
                    conn.setRequestProperty("User-Agent",
                            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36");
                    conn.setRequestProperty("RSC", "1");
                    conn.setRequestProperty("Accept", "*/*");
                } else {
                    conn.setRequestProperty("User-Agent", "LiteStageTV/1.0 (AndroidTV; Kutus)");
                    conn.setRequestProperty("Accept", "application/json, application/xml, text/xml, */*");
                }

                int code = conn.getResponseCode();
                if (code >= 300 && code < 400) {
                    String loc = conn.getHeaderField("Location");
                    if (loc == null || loc.isEmpty()) return null;
                    current = new URL(u, loc).toString();
                    continue;
                }
                if (code != 200) return null;

                InputStream in = conn.getInputStream();
                String enc = conn.getContentEncoding();
                if (enc != null && enc.toLowerCase(Locale.US).contains("gzip")) {
                    in = new GZIPInputStream(in);
                }

                ByteArrayOutputStream baos = new ByteArrayOutputStream(32768);
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) != -1) {
                    baos.write(buf, 0, n);
                    if (baos.size() > 2_200_000) break;
                }
                in.close();
                return new HttpResult(new String(baos.toByteArray(), StandardCharsets.UTF_8), current);
            } catch (Throwable t) {
                return null;
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        return null;
    }

    private String readCacheFile(String fileName) {
        File f = new File(appCtx.getFilesDir(), fileName);
        if (!f.exists() || f.length() == 0) return null;
        StringBuilder sb = new StringBuilder((int) Math.min(f.length(), 65536));
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            char[] buf = new char[4096];
            int n;
            while ((n = br.read(buf)) != -1) sb.append(buf, 0, n);
            return sb.toString();
        } catch (Throwable t) {
            return null;
        }
    }

    private void writeCacheFile(String fileName, String content) {
        if (content == null || content.isEmpty()) return;
        File target = new File(appCtx.getFilesDir(), fileName);
        File tmp = new File(appCtx.getFilesDir(), fileName + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
            out.flush();
        } catch (Throwable t) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            return;
        }
        if (!tmp.renameTo(target)) {
            //noinspection ResultOfMethodCallIgnored
            target.delete();
            //noinspection ResultOfMethodCallIgnored
            tmp.renameTo(target);
        }
    }

    private static String extractBalancedJsonArray(String text, String marker) {
        int idx = text.indexOf(marker);
        if (idx < 0) return null;
        int start = text.indexOf('[', idx + marker.length() - 1);
        if (start < 0) return null;

        int depth = 0;
        boolean inStr = false;
        boolean esc = false;
        int len = text.length();
        for (int i = start; i < len; i++) {
            char ch = text.charAt(i);
            if (inStr) {
                if (esc) esc = false;
                else if (ch == '\\') esc = true;
                else if (ch == '"') inStr = false;
            } else {
                if (ch == '"') inStr = true;
                else if (ch == '[') depth++;
                else if (ch == ']') {
                    depth--;
                    if (depth == 0) return text.substring(start, i + 1);
                }
            }
        }
        return null;
    }

    private static String cleanRscString(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.isEmpty() || "$undefined".equals(s) || "null".equalsIgnoreCase(s)) {
            return "";
        }
        return s;
    }

    /** "120 min", "2h 46min", "1 h 5 m", "PT2H10M" -> minutes (fallback when unknown or implausible). */
    private static int parseRuntimeMinutes(String runtimeStr, int fallback) {
        if (runtimeStr == null || runtimeStr.isEmpty()) return fallback;
        try {
            String r = runtimeStr.toLowerCase(Locale.US);
            int total = 0;
            int num = -1;
            boolean any = false;
            for (int i = 0; i < r.length(); i++) {
                char ch = r.charAt(i);
                if (ch >= '0' && ch <= '9') {
                    num = (num < 0 ? 0 : num * 10) + (ch - '0');
                    if (num > 10000) return fallback;
                } else if (num >= 0) {
                    if (ch == 'h') {
                        total += num * 60;
                        any = true;
                        num = -1;
                    } else if (ch == 'm') {
                        total += num;
                        any = true;
                        num = -1;
                    } else if (ch != ' ') {
                        // "120 min" style separator: treat as minutes when nothing else follows
                        total += num;
                        any = true;
                        num = -1;
                    }
                }
            }
            if (num >= 0) {
                total += num;
                any = true;
            }
            if (any && total >= 15 && total <= 360) return total;
        } catch (Throwable ignored) { }
        return fallback;
    }

    // ---- Real runtimes for "Ends at" (Cinemeta search + meta, cached on disk) ----

    private static final String PREFS_RUNTIME = "lite_stage_runtimes";

    /**
     * Real runtime in minutes for a title, or 0 when unknown. Never invents a number: two different
     * shows must not show the same made-up "Ends at". Uses at most budget[0] network lookups.
     */
    private int lookupRuntimeMinutes(String title, String year, String mediaType, int[] budget) {
        if (title == null || title.isEmpty()) return 0;
        boolean tv = "tv".equals(mediaType);
        String key = (tv ? "tv|" : "mv|") + normTitle(title) + "|" + (year != null ? year : "");
        SharedPreferences rp;
        try {
            rp = appCtx.getSharedPreferences(PREFS_RUNTIME, Context.MODE_PRIVATE);
            int cached = rp.getInt(key, Integer.MIN_VALUE);
            if (cached != Integer.MIN_VALUE) return Math.max(0, cached);
        } catch (Throwable t) {
            return 0;
        }
        if (budget == null || budget[0] <= 0) return 0;
        budget[0]--;
        int minutes = -1;
        try {
            String type = tv ? "series" : "movie";
            HttpResult res = httpGetFollowRedirects("https://v3-cinemeta.strem.io/catalog/" + type
                    + "/top/search=" + Uri.encode(title) + ".json", false, 6000);
            String imdb = null;
            if (res != null && res.body != null) {
                JSONArray metas = new JSONObject(res.body).optJSONArray("metas");
                String want = normTitle(title);
                for (int i = 0; metas != null && i < Math.min(metas.length(), 8); i++) {
                    JSONObject m = metas.optJSONObject(i);
                    if (m == null || !want.equals(normTitle(m.optString("name", "")))) continue;
                    String rel = m.optString("releaseInfo", "");
                    if (imdb == null) imdb = m.optString("imdb_id", m.optString("id", ""));
                    if (year != null && !year.isEmpty() && rel.startsWith(year)) {
                        imdb = m.optString("imdb_id", m.optString("id", ""));
                        break;
                    }
                }
            }
            if (imdb != null && imdb.startsWith("tt")) {
                HttpResult meta = httpGetFollowRedirects("https://v3-cinemeta.strem.io/meta/" + type + "/" + imdb + ".json", false, 6000);
                if (meta != null && meta.body != null) {
                    JSONObject mo = new JSONObject(meta.body).optJSONObject("meta");
                    if (mo != null) minutes = parseRuntimeMinutes(mo.optString("runtime", ""), -1);
                }
            }
            if (res == null) return 0; // offline: try again next refresh
        } catch (Throwable t) {
            return 0;
        }
        try {
            rp.edit().putInt(key, minutes).apply();
        } catch (Throwable ignored) { }
        return Math.max(0, minutes);
    }

    private static String normTitle(String t) {
        if (t == null) return "";
        return t.toLowerCase(Locale.US).replaceAll("[^a-z0-9]", "");
    }

    private static String safeNextText(XmlPullParser parser) {
        try {
            String t = parser.nextText();
            return t != null ? t.trim() : "";
        } catch (Throwable e) {
            return "";
        }
    }

    private static String cleanYoutubeTitle(String raw) {
        String s = raw.trim();
        int hashIdx = s.indexOf(" #");
        if (hashIdx > 18) {
            s = s.substring(0, hashIdx).trim();
        }
        if (s.length() > 84) {
            s = s.substring(0, 81).trim() + "\u2026";
        }
        return s;
    }

    private static String formatIsoDateShort(String iso) {
        if (iso == null || iso.length() < 10) return "Recent";
        try {
            String ymd = iso.substring(0, 10); // yyyy-MM-dd
            String[] parts = ymd.split("-");
            if (parts.length == 3) {
                int month = Integer.parseInt(parts[1]);
                int day = Integer.parseInt(parts[2]);
                String[] months = {"Jan", "Feb", "Mar", "Apr", "May", "Jun",
                        "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"};
                if (month >= 1 && month <= 12) {
                    return months[month - 1] + " " + day;
                }
            }
        } catch (Throwable ignored) { }
        return "Recent";
    }
}
