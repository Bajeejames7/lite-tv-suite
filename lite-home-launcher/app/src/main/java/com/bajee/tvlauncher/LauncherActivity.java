package com.bajee.tvlauncher;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.ComponentCallbacks2;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.database.ContentObserver;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Lite Home v3 - tvOS-inspired, zero-dependency launcher.
 *
 * Smoothness: no ScrollViews at all. Rows and the page are moved with RenderThread-friendly
 * translation animations, D-pad navigation is handled explicitly (row memory, edge bump,
 * key-repeat throttling) so focus never "jumps" between sections.
 *
 * RAM: opaque RGB_565 tiles clipped by outlines, wallpaper at 1280x720 RGB_565, and all
 * network/TLS work pushed into a short-lived ":net" process that exits when done.
 */
public class LauncherActivity extends Activity {

    private static final String PREFS = "lite_launcher_prefs";
    private static final String KEY_USER_NAME = "user_name";
    private static final String KEY_CITY = "city_name";
    private static final String KEY_PINNED = "pinned_pkgs";
    private static final String KEY_HIDDEN = "hidden_pkgs";
    private static final String KEY_WP_INDEX = "wp_index";
    private static final String KEY_WP_AUTO_MIN = "wp_auto_min";
    private static final String KEY_WP_LAST_SWAP = "wp_last_swap";

    private static final long WEATHER_TTL_MS = 15L * 60L * 1000L;
    private static final long BING_TTL_MS = 12L * 60L * 60L * 1000L;
    private static final long NET_RETRY_MS = 3L * 60L * 1000L;

    /** System/utility packages kept out of TV & Mobile rows (always reachable via Settings / All Apps). */
    private static final Set<String> AUTO_EXCLUDED_ROWS = new HashSet<>(Arrays.asList(
            "com.cultraview.setting",
            "com.android.settings",
            "com.gelab.devenab",
            "com.zeasn.launcher.ru",
            "com.android.traceur"
    ));

    /** TV streaming apps that may only declare CATEGORY_LAUNCHER on some TV builds; keep them in TV Apps. */
    private static final Set<String> PROMOTE_TO_TV_ROW = new HashSet<>(Arrays.asList(
            "com.apple.atve.androidtv.appletv",
            "com.netflix.mediaclient",
            "com.amazon.amazonvideo.livingroom",
            "com.google.android.youtube.tv",
            "org.smarttube.stable",
            "com.vidbox.tv",
            "com.community.mbox.tv"
    ));

    private static final List<String> DEFAULT_ORDER = Arrays.asList(
            "com.apple.atve.androidtv.appletv",
            "com.vidbox.tv",
            "com.community.mbox.tv",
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

    /** Music / audio apps that must keep playing in the background (never killed by Boost RAM while audio is on). */
    static final Set<String> MUSIC_PKGS = new HashSet<>(Arrays.asList(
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
            "org.smarttube.stable",
            "com.google.android.youtube.tv",
            "com.plexapp.android"
    ));

    /** Hide a paused Now Playing card after this long without playback. */
    private static final long NOW_PAUSED_KEEP_MS = 10L * 60L * 1000L;

    /** Apple TV / tvOS-style crisp ease-out curve: instant response, silk settle. */
    private static final Interpolator EMPH = new PathInterpolator(0.16f, 1f, 0.3f, 1f);
    private static final Interpolator SOFT = new PathInterpolator(0.25f, 0.1f, 0.25f, 1f);

    private static final int ROW_QUICK = 0, ROW_TV = 1, ROW_MOBILE = 2, ROW_SETTINGS = 3;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private float density = 1f;

    private ImageView wallpaperView, weatherIconView, greetingIconView;
    private Bitmap activeWallpaperBmp;
    private TextView greetingView, clockView, dateView, weatherView, quickHintView;
    private View weatherPill;
    private ImageView usbBtn;
    private boolean usbConnected = false;
    private String usbLabel = "USB Drive";
    private SystemStatsView statsView;
    private String weatherText = "";
    private int weatherCode = -1;

    private LinearLayout content;
    private View header;
    private final LinearLayout[] rows = new LinearLayout[4];
    private final View[] sections = new View[4];
    private final TextView[] titles = new TextView[4];
    private final int[] lastIndex = new int[4];
    private final int[] rowFirstIdx = new int[4];
    private final float[] rowTargetX = new float[4];
    private int currentRow = ROW_TV;
    private long lastNavAt = 0L;

    private final List<AppMeta> allAppsMeta = new ArrayList<>();
    private final List<Bitmap> cardBitmaps = new ArrayList<>();
    private boolean cardsReleased = false;
    private boolean initialFocusDone = false;
    private boolean receiversRegistered = false;
    private boolean advanceWallpaperAfterList = false;
    private long lastWeatherReq = 0L, lastBingReq = 0L;
    private String pendingWallpaperTitle = null;

    private boolean manualWeatherReq = false;

    // Focus-tinted colour wash (two static gradient layers crossfaded, no blur / no clipPath).
    private View washA, washB;
    private boolean washAFront = true;
    private int washColor = 0, pendingWash = 0;
    private final Runnable washApply = () -> applyWash(pendingWash);

    // Now Playing card + quick-row media controls.
    private View nowCard;
    private ImageView nowArt;
    private TextView nowSrc, nowTitle, nowSub;
    private ImageView nowPlayBtn, nowNextBtn, nowPrevBtn;
    private LinearLayout nowControls;
    private Bitmap nowArtBmp;
    private MediaController nowController;
    private boolean nowMetaDirty = true;
    private String nowTitleStr, nowSubStr;
    private String nowPkg = null, nowKey = "";
    private boolean nowShown = false, nowIdle = true;
    private String nowLastPkg = null;
    private static final String KEY_NOW_LAST_PKG = "now_last_pkg";
    private long lastPlayingAt = 0L, listenerRetryAt = 0L;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            updateClockAndGreeting();
            refreshNowPlaying();
            if (!BrightnessKeyService.isConnected()) ensureBrightnessServiceEnabled();
            if (statsView != null) statsView.refreshStats();
            refreshUsbState(true);
            maybeAutoRotateWallpaper();
            maybeRefreshNet();
            handler.postDelayed(this, 2000L);
        }
    };

    private final BroadcastReceiver mediaReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            handler.postDelayed(() -> refreshUsbState(true), 350L);
        }
    };

    private ContentObserver a11yObserver;
    private long lastA11yRebindAt = 0L;
    private final long createdAt = SystemClock.elapsedRealtime();

    /** Self-heals CH+/CH- BrightnessKeyService if the TV firmware resets enabled_accessibility_services on wake/boot. */
    private void ensureBrightnessServiceEnabled() {
        try {
            String target = getPackageName() + "/.BrightnessKeyService";
            String cur = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            String full = getPackageName() + "/" + getPackageName() + ".BrightnessKeyService";
            if (cur != null && (cur.contains(target) || cur.contains(full))) {
                // Listed but not bound (Android doesn't rebind after an app update):
                // drop our entry, then ALWAYS put it back 700 ms later.
                long now = SystemClock.elapsedRealtime();
                if (!BrightnessKeyService.isConnected() && now - createdAt > 8000L
                        && now - lastA11yRebindAt > 60000L) {
                    lastA11yRebindAt = now;
                    final String original = cur;
                    StringBuilder sb = new StringBuilder();
                    for (String part : cur.split(":")) {
                        if (part.isEmpty() || part.equals(target) || part.equals(full)) continue;
                        if (sb.length() > 0) sb.append(':');
                        sb.append(part);
                    }
                    try {
                        Settings.Secure.putString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, sb.toString());
                    } finally {
                        handler.postDelayed(() -> {
                            try {
                                Settings.Secure.putString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, original);
                                Settings.Secure.putInt(getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, 1);
                            } catch (Throwable ignored) { }
                        }, 700L);
                    }
                }
                return;
            }
            String next = (cur == null || cur.trim().isEmpty()) ? target : (cur.trim() + ":" + target);
            Settings.Secure.putString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, next);
            Settings.Secure.putInt(getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, 1);
        } catch (Throwable ignored) { }
    }

    private final BroadcastReceiver pkgReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            loadAppsAsync();
        }
    };

    private final BroadcastReceiver netReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String what = intent.getStringExtra(NetService.EXTRA_WHAT);
            boolean ok = intent.getBooleanExtra(NetService.EXTRA_OK, false);
            if (NetService.WHAT_WEATHER.equals(what)) {
                if (ok) {
                    readWeatherFile();
                    lastClockText = "";
                    updateClockAndGreeting();
                    if (manualWeatherReq && !weatherText.isEmpty()) toast("Weather: " + weatherText);
                } else if (manualWeatherReq) {
                    toast("Couldn't update weather");
                }
                manualWeatherReq = false;
            } else if (NetService.WHAT_BING.equals(what)) {
                if (advanceWallpaperAfterList) {
                    advanceWallpaperAfterList = false;
                    if (ok) nextWallpaper();
                    else toast("Couldn't reach wallpaper server");
                }
            } else if (NetService.WHAT_WALLPAPER.equals(what)) {
                if (ok) {
                    loadWallpaperAsync(true);
                    if (pendingWallpaperTitle != null) toast(pendingWallpaperTitle);
                } else {
                    toast("Couldn't download wallpaper (offline?)");
                }
                pendingWallpaperTitle = null;
            }
        }
    };

    private static final class AppMeta {
        final String pkg, activity, label;
        final boolean isLeanback;

        AppMeta(String pkg, String activity, String label, boolean isLeanback) {
            this.pkg = pkg;
            this.activity = activity;
            this.label = label;
            this.isLeanback = isLeanback;
        }
    }

    private static final class LoadedCard {
        final AppMeta meta;
        final Bitmap bmp;
        final int tint;

        LoadedCard(AppMeta meta, Bitmap bmp) {
            this.meta = meta;
            this.bmp = bmp;
            this.tint = washTint(bmp);
        }
    }

    /** Lays its single child out at its natural (unbounded) size; we move it with translation. */
    private static final class Track extends FrameLayout {
        final boolean vertical;

        Track(Context c, boolean vertical) {
            super(c);
            this.vertical = vertical;
            setClipChildren(false);
            setClipToPadding(false);
        }

        @Override
        protected void onMeasure(int wSpec, int hSpec) {
            View c = getChildAt(0);
            int w = MeasureSpec.getSize(wSpec);
            if (c == null) {
                setMeasuredDimension(w, vertical ? MeasureSpec.getSize(hSpec) : 0);
                return;
            }
            if (vertical) {
                c.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                setMeasuredDimension(w, MeasureSpec.getSize(hSpec));
            } else {
                c.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
                        MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                setMeasuredDimension(w, c.getMeasuredHeight());
            }
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            View c = getChildAt(0);
            if (c != null) c.layout(0, 0, c.getMeasuredWidth(), c.getMeasuredHeight());
        }
    }

    // =====================================================================================
    // Lifecycle
    // =====================================================================================

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        density = getResources().getDisplayMetrics().density;
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);

        buildUi();
        hideSystemBars();
        readWeatherFile();
        updateClockAndGreeting();
        loadWallpaperAsync(false);
        loadAppsAsync();

        IntentFilter pf = new IntentFilter();
        pf.addAction(Intent.ACTION_PACKAGE_ADDED);
        pf.addAction(Intent.ACTION_PACKAGE_REMOVED);
        pf.addAction(Intent.ACTION_PACKAGE_REPLACED);
        pf.addDataScheme("package");
        registerReceiver(pkgReceiver, pf);

        IntentFilter nf = new IntentFilter(NetService.ACTION_DONE);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(netReceiver, nf, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(netReceiver, nf);

        IntentFilter mf = new IntentFilter();
        mf.addAction(Intent.ACTION_MEDIA_MOUNTED);
        mf.addAction(Intent.ACTION_MEDIA_UNMOUNTED);
        mf.addAction(Intent.ACTION_MEDIA_EJECT);
        mf.addAction(Intent.ACTION_MEDIA_REMOVED);
        mf.addAction(Intent.ACTION_MEDIA_BAD_REMOVAL);
        mf.addDataScheme("file");
        registerReceiver(mediaReceiver, mf);
        receiversRegistered = true;

        refreshUsbState(false);
        ensureBrightnessServiceEnabled();
        ensureMediaListenerEnabled();
        try {
            a11yObserver = new ContentObserver(handler) {
                @Override
                public void onChange(boolean selfChange) {
                    handler.postDelayed(() -> ensureBrightnessServiceEnabled(), 300L);
                }
            };
            getContentResolver().registerContentObserver(
                    Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
                    false, a11yObserver);
        } catch (Throwable ignored) { }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // HOME pressed while already home -> glide back to the start, like tvOS.
        goToStart();
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (activeWallpaperBmp == null) loadWallpaperAsync(false);
        if (cardsReleased) {
            cardsReleased = false;
            loadAppsAsync();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        BrightnessKeyService.setLauncherResumed(true);
        hideSystemBars();
        refreshUsbState(false);
        ensureBrightnessServiceEnabled();
        handler.removeCallbacks(ticker);
        handler.post(ticker);
        maybeRefreshNet();
    }

    @Override
    protected void onPause() {
        super.onPause();
        BrightnessKeyService.setLauncherResumed(false);
        handler.removeCallbacks(ticker);
    }

    @Override
    protected void onStop() {
        detachNowController();
        nowKey = "";
        super.onStop();
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        // Home is hidden and the system is under pressure: hand everything back to the video app.
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
            releaseWallpaper();
        }
        if (level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE && !hasWindowFocus()) {
            releaseCards();
        }
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        detachNowController();
        releaseWallpaper();
        releaseCards();
        if (a11yObserver != null) {
            try { getContentResolver().unregisterContentObserver(a11yObserver); } catch (Exception ignored) { }
            a11yObserver = null;
        }
        if (receiversRegistered) {
            try { unregisterReceiver(pkgReceiver); } catch (Exception ignored) { }
            try { unregisterReceiver(netReceiver); } catch (Exception ignored) { }
            try { unregisterReceiver(mediaReceiver); } catch (Exception ignored) { }
            receiversRegistered = false;
        }
        super.onDestroy();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    // =====================================================================================
    // UI construction
    // =====================================================================================

    private void buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#05070B"));

        wallpaperView = new ImageView(this);
        wallpaperView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        wallpaperView.setScaleX(1.04f);
        wallpaperView.setScaleY(1.04f);
        wallpaperView.setAlpha(0f);
        root.addView(wallpaperView, matchParent());

        // Balanced Apple TV cinema scrim: protects top & bottom widgets on bright wallpapers
        // while keeping the scenic center rich and luminous.
        View scrim = new View(this);
        scrim.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{
                Color.parseColor("#8C04070D"), Color.parseColor("#2404070D"),
                Color.parseColor("#4D04070D"), Color.parseColor("#CC04070D")}));
        root.addView(scrim, matchParent());

        // Focus-tinted colour wash over the lower part of the screen (rows area).
        // Two static single-gradient layers crossfaded by alpha: cheap on Mali-400.
        int washH = Math.round(getResources().getDisplayMetrics().heightPixels * 0.72f);
        washA = new View(this);
        washB = new View(this);
        for (View w : new View[]{washA, washB}) {
            w.setAlpha(0f);
            FrameLayout.LayoutParams wlp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, washH);
            wlp.gravity = Gravity.BOTTOM;
            root.addView(w, wlp);
        }

        // Fixed single-screen executive shell: top widgets stay 100% locked at top;
        // all 3 sections fit cleanly in one glance on 1080p with zero vertical scroll.
        LinearLayout shell = new LinearLayout(this);
        shell.setOrientation(LinearLayout.VERTICAL);
        shell.setPadding(dp(56), dp(20), dp(56), dp(14));
        shell.setClipChildren(false);
        shell.setClipToPadding(false);

        header = buildHeader();
        shell.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        sections[ROW_QUICK] = header;

        Track page = new Track(this, true);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setClipChildren(false);
        content.setClipToPadding(false);
        page.addView(content);
        shell.addView(page, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(shell, matchParent());

        sections[ROW_TV] = buildSection(ROW_TV, "TV Apps", 14, dp(2));
        sections[ROW_MOBILE] = buildSection(ROW_MOBILE, "Mobile Apps", 4, dp(2));
        sections[ROW_SETTINGS] = buildSection(ROW_SETTINGS, "Settings", 6, dp(6));

        buildSettingsTiles();
        setContentView(root);
    }

    private View buildHeader() {
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setClipChildren(false);

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);

        // Apple tvOS frosted greeting pill with dynamic time-of-day icon
        LinearLayout greetPill = new LinearLayout(this);
        greetPill.setOrientation(LinearLayout.HORIZONTAL);
        greetPill.setGravity(Gravity.CENTER_VERTICAL);
        greetPill.setBackground(fastGlassRect(20, Color.parseColor("#B50A0F1A"), Color.parseColor("#54FFFFFF")));
        greetPill.setPadding(dp(11), dp(5), dp(14), dp(5));

        greetingIconView = new ImageView(this);
        greetingIconView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams giLp = new LinearLayout.LayoutParams(dp(16), dp(16));
        giLp.rightMargin = dp(7);
        greetPill.addView(greetingIconView, giLp);

        greetingView = new TextView(this);
        greetingView.setTextColor(Color.parseColor("#F5F8FF"));
        greetingView.setTextSize(13.5f);
        greetingView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        greetingView.setLetterSpacing(0.02f);
        greetPill.addView(greetingView);
        left.addView(greetPill, wrap());

        clockView = new TextView(this);
        clockView.setTextColor(Color.WHITE);
        clockView.setTextSize(62f);
        clockView.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        clockView.setIncludeFontPadding(false);
        clockView.setLetterSpacing(-0.02f);
        strongShadow(clockView);
        LinearLayout.LayoutParams clp = wrap();
        clp.topMargin = dp(3);
        left.addView(clockView, clp);

        // Date + Dark Frosted Weather Pill with Dynamic Weather Icon
        LinearLayout metaRow = new LinearLayout(this);
        metaRow.setOrientation(LinearLayout.HORIZONTAL);
        metaRow.setGravity(Gravity.CENTER_VERTICAL);

        dateView = new TextView(this);
        dateView.setTextColor(Color.parseColor("#F5F8FF"));
        dateView.setTextSize(14.5f);
        dateView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        strongShadow(dateView);
        metaRow.addView(dateView, wrap());

        LinearLayout wxPill = new LinearLayout(this);
        wxPill.setOrientation(LinearLayout.HORIZONTAL);
        wxPill.setGravity(Gravity.CENTER_VERTICAL);
        wxPill.setBackground(fastGlassRect(16, Color.parseColor("#B50A0F1A"), Color.parseColor("#4DFFFFFF")));
        wxPill.setPadding(dp(10), dp(4), dp(12), dp(4));

        weatherIconView = new ImageView(this);
        weatherIconView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams wiLp = new LinearLayout.LayoutParams(dp(18), dp(18));
        wiLp.rightMargin = dp(6);
        wxPill.addView(weatherIconView, wiLp);

        weatherView = new TextView(this);
        weatherView.setTextColor(Color.parseColor("#F5F8FF"));
        weatherView.setTextSize(13.5f);
        weatherView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        wxPill.addView(weatherView, wrap());

        weatherPill = wxPill;
        LinearLayout.LayoutParams wxLp = wrap();
        wxLp.leftMargin = dp(12);
        metaRow.addView(wxPill, wxLp);

        LinearLayout.LayoutParams dlp = wrap();
        dlp.topMargin = dp(3);
        left.addView(metaRow, dlp);

        top.addView(left, wrap());

        // Middle of the header: always-on Now Playing widget. Same top edge, height, radius and glass
        // as the System card on the right (quick bar 42dp + 9dp gap above it), so the row lines up.
        FrameLayout middle = new FrameLayout(this);
        middle.setClipChildren(false);
        FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(112));
        cardLp.topMargin = dp(51);
        middle.addView(buildNowPlayingCard(), cardLp);
        LinearLayout.LayoutParams midLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        midLp.leftMargin = dp(28);
        midLp.rightMargin = dp(20);
        top.addView(middle, midLp);

        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setGravity(Gravity.END);
        right.setClipChildren(false);

        LinearLayout quickBarWrap = new LinearLayout(this);
        quickBarWrap.setOrientation(LinearLayout.HORIZONTAL);
        quickBarWrap.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        quickBarWrap.setClipChildren(false);

        quickHintView = new TextView(this);
        quickHintView.setTextColor(Color.WHITE);
        quickHintView.setTextSize(12.5f);
        quickHintView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        quickHintView.setBackground(fastGlassRect(14, Color.parseColor("#C40A0F1A"), Color.parseColor("#4DFFFFFF")));
        quickHintView.setPadding(dp(10), dp(4), dp(10), dp(4));
        quickHintView.setAlpha(0f);
        LinearLayout.LayoutParams hlp = wrap();
        hlp.rightMargin = dp(8);
        quickBarWrap.addView(quickHintView, hlp);

        LinearLayout quick = new LinearLayout(this);
        quick.setOrientation(LinearLayout.HORIZONTAL);
        quick.setGravity(Gravity.END);
        quick.setClipChildren(false);
        rows[ROW_QUICK] = quick;
        usbBtn = makeUsbQuickButton();
        quick.addView(makeQuickButton(R.drawable.ic_clean, "Boost RAM", v -> cleanRam()));
        quick.addView(makeQuickButton(R.drawable.ic_wallpaper, "Next Wallpaper", v -> nextWallpaper()));
        quick.addView(makeQuickButton(R.drawable.ic_wifi, "Wi-Fi", v -> openSettingsAction(Settings.ACTION_WIFI_SETTINGS)));
        quick.addView(makeQuickButton(R.drawable.ic_bluetooth, "Bluetooth", v -> openBluetoothSettings()));
        quickBarWrap.addView(quick, wrap());

        LinearLayout.LayoutParams qlp = wrap();
        qlp.bottomMargin = dp(9);
        right.addView(quickBarWrap, qlp);

        statsView = new SystemStatsView(this);
        right.addView(statsView, new LinearLayout.LayoutParams(dp(312), dp(112)));

        top.addView(right, wrap());
        return top;
    }

    private View buildSection(int rowIdx, String title, int topMarginDp, int bottomPad) {
        LinearLayout sec = new LinearLayout(this);
        sec.setOrientation(LinearLayout.VERTICAL);
        sec.setClipChildren(false);
        sec.setClipToPadding(false);

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(Color.WHITE);
        t.setAlpha(0.6f);
        t.setTextSize(16.5f);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setLetterSpacing(0.02f);
        softShadow(t);
        titles[rowIdx] = t;
        sec.addView(t, wrap());

        Track track = new Track(this, false);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        row.setPadding(0, dp(12), 0, bottomPad);
        track.addView(row);
        rows[rowIdx] = row;
        sec.addView(track, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topMarginDp);
        content.addView(sec, lp);
        return sec;
    }

    /** Glowing emerald-rimmed USB button that pops into the top quick bar whenever a USB drive is attached. */
    private ImageView makeUsbQuickButton() {
        final ImageView btn = new ImageView(this);
        btn.setImageResource(R.drawable.ic_usb);
        btn.setScaleType(ImageView.ScaleType.FIT_CENTER);
        btn.setPadding(dp(9), dp(9), dp(9), dp(9));
        btn.setContentDescription("USB Drive");
        btn.setFocusable(true);
        btn.setClickable(true);
        final GradientDrawable idle = pill(Color.parseColor("#D60A1E1A"), 2, Color.parseColor("#B36CF2C2"));
        final GradientDrawable focused = pill(Color.parseColor("#FAFFFFFF"), 0, 0);
        btn.setBackground(idle);
        btn.setColorFilter(Color.parseColor("#7CF7CC"), PorterDuff.Mode.SRC_IN);
        btn.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(42), dp(42));
        lp.leftMargin = dp(12);
        btn.setLayoutParams(lp);
        btn.setOnFocusChangeListener((v, f) -> {
            btn.setBackground(f ? focused : idle);
            btn.setColorFilter(Color.parseColor(f ? "#111318" : "#7CF7CC"), PorterDuff.Mode.SRC_IN);
            v.animate().scaleX(f ? 1.16f : 1f).scaleY(f ? 1.16f : 1f)
                    .translationZ(f ? dp(12) : 0).setDuration(220L).setInterpolator(EMPH).start();
            if (f) {
                if (quickHintView != null) {
                    quickHintView.setText(usbLabel + " \u2022 Open Files");
                    quickHintView.animate().alpha(0.95f).setDuration(180L).start();
                }
                onItemFocused(ROW_QUICK, v);
            } else if (quickHintView != null && rowIndexOf(getCurrentFocus()) != ROW_QUICK) {
                quickHintView.animate().alpha(0f).setDuration(150L).start();
            }
        });
        btn.setOnClickListener(v -> pressThen(v, 1.16f, this::openUsbFileManager));
        return btn;
    }

    /** Detects mounted removable USB drives via StorageManager + /storage fallback. */
    private String detectUsbDriveLabel() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                StorageManager sm = (StorageManager) getSystemService(Context.STORAGE_SERVICE);
                if (sm != null) {
                    for (StorageVolume vol : sm.getStorageVolumes()) {
                        if (vol != null && vol.isRemovable()
                                && Environment.MEDIA_MOUNTED.equals(vol.getState())) {
                            String d = vol.getDescription(this);
                            return (d != null && !d.trim().isEmpty()) ? d.trim() : "USB Drive";
                        }
                    }
                }
            }
        } catch (Throwable ignored) { }
        try {
            File[] dirs = new File("/storage").listFiles();
            if (dirs != null) {
                for (File f : dirs) {
                    String n = f.getName();
                    if (!f.isDirectory() || n.startsWith(".")
                            || "emulated".equalsIgnoreCase(n)
                            || "self".equalsIgnoreCase(n)) continue;
                    return "USB Drive";
                }
            }
        } catch (Throwable ignored) { }
        return null;
    }

    private void refreshUsbState(boolean announce) {
        if (usbBtn == null || rows[ROW_QUICK] == null) return;
        String found = detectUsbDriveLabel();
        boolean nowConnected = (found != null);
        if (nowConnected) usbLabel = found;
        if (nowConnected == usbConnected) return;
        usbConnected = nowConnected;
        LinearLayout quick = rows[ROW_QUICK];
        if (nowConnected) {
            if (usbBtn.getParent() == null) {
                usbBtn.setScaleX(0.6f);
                usbBtn.setScaleY(0.6f);
                usbBtn.setAlpha(0f);
                quick.addView(usbBtn, 0);
                usbBtn.animate().scaleX(1f).scaleY(1f).alpha(1f)
                        .setDuration(260L).setInterpolator(EMPH).start();
            }
            if (announce) toast(usbLabel + " connected \u2022 Press Up to browse");
        } else {
            boolean wasFocused = usbBtn.hasFocus();
            if (usbBtn.getParent() == quick) quick.removeView(usbBtn);
            lastIndex[ROW_QUICK] = Math.max(0, Math.min(lastIndex[ROW_QUICK], rowItems(ROW_QUICK).size() - 1));
            if (wasFocused && quick.getChildCount() > 0) quick.getChildAt(0).requestFocus();
            if (announce) toast("USB drive removed");
        }
    }

    private void openUsbFileManager() {
        try {
            Intent fm = new Intent(Intent.ACTION_MAIN);
            fm.setComponent(new ComponentName("com.cultraview.filemanager", "com.cultraview.filemanager.FileManager"));
            fm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            startActivity(fm);
            return;
        } catch (Exception ignored) { }
        try {
            Intent fb = getPackageManager().getLaunchIntentForPackage("com.cultraview.filemanager");
            if (fb != null) {
                fb.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(fb);
                return;
            }
        } catch (Exception ignored) { }
        toast("File Manager not found");
    }

    private View makeQuickButton(int iconRes, String desc, View.OnClickListener onClick) {
        final ImageView btn = new ImageView(this);
        btn.setImageResource(iconRes);
        btn.setScaleType(ImageView.ScaleType.FIT_CENTER);
        btn.setPadding(dp(10), dp(10), dp(10), dp(10));
        btn.setContentDescription(desc);
        btn.setFocusable(true);
        btn.setClickable(true);
        final Drawable idle = fastGlassOval(Color.parseColor("#B50B101C"), Color.parseColor("#54FFFFFF"));
        final GradientDrawable focused = pill(Color.parseColor("#FAFFFFFF"), 0, 0);
        btn.setBackground(idle);
        btn.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(42), dp(42));
        lp.leftMargin = dp(12);
        btn.setLayoutParams(lp);
        btn.setOnFocusChangeListener((v, f) -> {
            btn.setBackground(f ? focused : idle);
            if (f) btn.setColorFilter(Color.parseColor("#111318"), PorterDuff.Mode.SRC_IN);
            else btn.clearColorFilter();
            v.animate().scaleX(f ? 1.16f : 1f).scaleY(f ? 1.16f : 1f)
                    .translationZ(f ? dp(12) : 0).setDuration(220L).setInterpolator(EMPH).start();
            if (f) {
                if (quickHintView != null) {
                    quickHintView.setText(desc);
                    quickHintView.animate().alpha(0.95f).setDuration(180L).start();
                }
                onItemFocused(ROW_QUICK, v);
            } else if (quickHintView != null && rowIndexOf(getCurrentFocus()) != ROW_QUICK) {
                quickHintView.animate().alpha(0f).setDuration(150L).start();
            }
        });
        btn.setOnClickListener(v -> pressThen(v, 1.16f, () -> onClick.onClick(v)));
        return btn;
    }

    private void buildSettingsTiles() {
        LinearLayout row = rows[ROW_SETTINGS];
        row.removeAllViews();
        row.addView(makeSettingsTile(R.drawable.ic_apps, "All Apps", v -> showAllAppsDialog()));
        row.addView(makeSettingsTile(R.drawable.ic_tv, "Inputs", v -> openSettingsAction("com.android.tv.action.VIEW_INPUTS")));
        row.addView(makeSettingsTile(R.drawable.ic_wifi, "Wi-Fi", v -> openSettingsAction(Settings.ACTION_WIFI_SETTINGS)));
        row.addView(makeSettingsTile(R.drawable.ic_bluetooth, "Bluetooth", v -> openBluetoothSettings()));
        row.addView(makeSettingsTile(R.drawable.ic_settings, "TV Settings", v -> openSettingsAction(Settings.ACTION_SETTINGS)));
        row.addView(makeSettingsTile(R.drawable.ic_sliders, "Home Options", v -> showLauncherOptions()));
    }

    private View makeSettingsTile(int iconRes, String title, View.OnClickListener onClick) {
        final LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER);
        tile.setFocusable(true);
        tile.setClickable(true);
        final Drawable idle = fastGlassRect(18, Color.parseColor("#B50B101C"), Color.parseColor("#4DFFFFFF"));
        final GradientDrawable focused = roundRect(Color.parseColor("#FAFFFFFF"), 18, 3, Color.parseColor("#F2C138"));
        tile.setBackground(idle);
        tile.setOutlineProvider(ViewOutlineProvider.BACKGROUND);

        final ImageView icon = new ImageView(this);
        icon.setImageResource(iconRes);
        tile.addView(icon, new LinearLayout.LayoutParams(dp(28), dp(28)));

        final TextView label = new TextView(this);
        label.setText(title);
        label.setTextColor(Color.parseColor("#F5FFFFFF"));
        label.setTextSize(13f);
        label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        label.setSingleLine(true);
        LinearLayout.LayoutParams llp = wrap();
        llp.topMargin = dp(8);
        tile.addView(label, llp);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(134), dp(80));
        lp.rightMargin = dp(20);
        tile.setLayoutParams(lp);

        tile.setOnFocusChangeListener((v, f) -> {
            tile.setBackground(f ? focused : idle);
            if (f) icon.setColorFilter(Color.parseColor("#111318"), PorterDuff.Mode.SRC_IN);
            else icon.clearColorFilter();
            label.setTextColor(f ? Color.parseColor("#111318") : Color.parseColor("#F5FFFFFF"));
            v.animate().scaleX(f ? 1.12f : 1f).scaleY(f ? 1.12f : 1f)
                    .translationY(f ? -dp(2) : 0f)
                    .translationZ(f ? dp(24) : 0).setDuration(230L).setInterpolator(EMPH).start();
            if (f) onItemFocused(ROW_SETTINGS, v);
        });
        tile.setOnClickListener(v -> pressThen(v, 1.12f, () -> onClick.onClick(v)));
        return tile;
    }

    /** Crisp cinema app tile with concentric outer dark-gold focus ring and true 3D pop-out lift. */
    private View makeAppCell(final LoadedCard lc, final int rowIdx, int wDp, int hDp) {
        final LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setClipChildren(false);
        cell.setClipToPadding(false);
        cell.setFocusable(true);
        cell.setClickable(true);
        cell.setLongClickable(true);

        final int cornerDp = (rowIdx == ROW_TV) ? 7 : 9;
        final int strokePx = dp(3);
        final int innerRad = dp(cornerDp);

        // Outer concentric focus frame: padding == strokeWidth & outerRadius == innerRadius + strokeWidth
        // so the warm-gold outline wraps all 4 edges & corners of every TV & Mobile app with exact symmetry.
        final FrameLayout frame = new FrameLayout(this);
        frame.setClipChildren(false);
        frame.setClipToPadding(false);
        frame.setPadding(strokePx, strokePx, strokePx, strokePx);

        final GradientDrawable focusRing = new GradientDrawable();
        focusRing.setColor(Color.TRANSPARENT);
        focusRing.setCornerRadius(innerRad + strokePx);
        focusRing.setStroke(strokePx, Color.parseColor("#F2C138"));

        final FrameLayout art = new FrameLayout(this);
        art.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), innerRad);
            }
        });
        art.setClipToOutline(true);
        art.setBackgroundColor(Color.parseColor("#11151E"));
        art.setElevation(dp(4));

        if (lc.bmp != null) {
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.FIT_XY);
            iv.setImageBitmap(lc.bmp);
            art.addView(iv, matchParent());
        } else {
            TextView fb = new TextView(this);
            fb.setText(lc.meta.label);
            fb.setTextColor(Color.WHITE);
            fb.setTextSize(17f);
            fb.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            fb.setGravity(Gravity.CENTER);
            art.addView(fb, matchParent());
        }

        // Subtle resting hairline edge so dark cards separate cleanly from any wallpaper
        final View idleRim = new View(this);
        idleRim.setBackground(roundRect(Color.TRANSPARENT, cornerDp, 1, Color.parseColor("#2EFFFFFF")));
        art.addView(idleRim, matchParent());

        frame.addView(art, new FrameLayout.LayoutParams(dp(wDp), dp(hDp)));
        cell.addView(frame, wrap());

        final TextView label = new TextView(this);
        label.setText(lc.meta.label);
        label.setTextColor(Color.WHITE);
        label.setTextSize(14f);
        label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        label.setGravity(Gravity.CENTER_HORIZONTAL);
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setAlpha(0f);
        softShadow(label);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(dp(wDp) + strokePx * 2, ViewGroup.LayoutParams.WRAP_CONTENT);
        llp.topMargin = dp(4);
        cell.addView(label, llp);

        LinearLayout.LayoutParams lp = wrap();
        lp.rightMargin = dp(rowIdx == ROW_TV ? 18 : 18);
        cell.setLayoutParams(lp);

        cell.setOnFocusChangeListener((v, f) -> {
            cell.setTranslationZ(f ? dp(24) : 0f);
            frame.setBackground(f ? focusRing : null);
            frame.setElevation(f ? dp(22) : 0f);
            idleRim.setAlpha(f ? 0f : 1f);
            frame.animate().scaleX(f ? 1.085f : 1f).scaleY(f ? 1.085f : 1f)
                    .translationY(f ? -dp(2) : 0f)
                    .setDuration(f ? 220L : 170L).setInterpolator(EMPH).start();
            label.animate().alpha(f ? 1f : 0f).translationY(f ? dp(5) : 0f)
                    .setDuration(f ? 210L : 120L).setInterpolator(EMPH).start();
            if (f) {
                onItemFocused(rowIdx, v);
                requestWash(lc.tint);
            }
        });
        cell.setOnClickListener(v -> pressThen(frame, 1.085f, () -> launchApp(lc.meta)));
        cell.setOnLongClickListener(v -> {
            showAppOptionsDialog(lc.meta);
            return true;
        });
        return cell;
    }

    // =====================================================================================
    // Navigation & motion
    // =====================================================================================

    /** Focusable items of a row. The quick row also includes the Now Playing widget's buttons (when shown). */
    private List<View> rowItems(int r) {
        List<View> out = new ArrayList<>();
        if (r == ROW_QUICK && nowShown && nowControls != null) {
            for (int j = 0; j < nowControls.getChildCount(); j++) out.add(nowControls.getChildAt(j));
        }
        LinearLayout row = rows[r];
        if (row != null) for (int j = 0; j < row.getChildCount(); j++) out.add(row.getChildAt(j));
        return out;
    }

    private int rowIndexOf(View v) {
        if (v == null) return -1;
        if (nowControls != null && v.getParent() == nowControls) return ROW_QUICK;
        for (int i = 0; i < rows.length; i++) {
            if (rows[i] != null && v.getParent() == rows[i]) return i;
        }
        return -1;
    }

    private boolean rowUsable(int r) {
        return rows[r] != null && rows[r].getChildCount() > 0
                && sections[r].getVisibility() == View.VISIBLE;
    }

    private boolean navigate(int keyCode, KeyEvent ev) {
        View f = getCurrentFocus();
        int r = rowIndexOf(f);
        if (r < 0) {
            focusDefault();
            return true;
        }
        boolean vertical = keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN;
        long now = SystemClock.uptimeMillis();
        // Exact v3.7 instant single-tap response + smooth held-key glide (never drop quick taps).
        if (ev.getRepeatCount() > 0 && now - lastNavAt < (vertical ? 200L : 95L)) return true;
        lastNavAt = now;

        List<View> items = rowItems(r);
        int i = items.indexOf(f);
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
                if (i > 0) items.get(i - 1).requestFocus();
                else bump(f, -1, false);
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (i >= 0 && i < items.size() - 1) items.get(i + 1).requestFocus();
                else bump(f, 1, false);
                return true;
            default:
                int dir = keyCode == KeyEvent.KEYCODE_DPAD_DOWN ? 1 : -1;
                int nr = r + dir;
                while (nr >= 0 && nr < rows.length && !rowUsable(nr)) nr += dir;
                if (nr < 0 || nr >= rows.length) {
                    bump(f, dir, true);
                    return true;
                }
                lastIndex[r] = Math.max(0, i);
                List<View> target = rowItems(nr);
                if (target.isEmpty()) return true;
                int idx = Math.max(0, Math.min(lastIndex[nr], target.size() - 1));
                // Coming up into the header always lands on Play / Pause.
                if (nr == ROW_QUICK && dir < 0 && nowShown && nowPlayBtn != null) {
                    int p = target.indexOf(nowPlayBtn);
                    if (p >= 0) idx = p;
                }
                target.get(idx).requestFocus();
                return true;
        }
    }

    private void onItemFocused(int r, View v) {
        lastIndex[r] = Math.max(0, rowItems(r).indexOf(v));
        if (r == ROW_QUICK || r == ROW_SETTINGS) requestWash(0);
        if (r != currentRow) {
            currentRow = r;
            scrollPageTo(r);
        }
        if (r != ROW_QUICK) scrollRowTo(r, v);
        for (int i = 1; i < titles.length; i++) {
            if (titles[i] != null) {
                titles[i].animate().alpha(i == r ? 1f : 0.6f).setDuration(220L).start();
            }
        }
    }

    private void scrollRowTo(int r, View cell) {
        LinearLayout row = rows[r];
        View track = (View) row.getParent();
        int w = track.getWidth();
        if (w <= 0 || cell.getWidth() == 0) {
            cell.post(() -> { if (cell.getWidth() > 0) scrollRowTo(r, cell); });
            return;
        }
        int count = row.getChildCount();
        int idx = row.indexOfChild(cell);
        if (idx < 0 || count == 0) return;

        int first = Math.max(0, Math.min(rowFirstIdx[r], count - 1));
        if (idx < first) {
            // Stepping left past the start of the visible window -> align focused card flush with section title
            first = idx;
        } else {
            // Stepping right past the visible shelf -> slide whole cards completely out of view on the left
            while (first < idx && cell.getRight() - row.getChildAt(first).getLeft() > w) {
                first++;
            }
        }
        rowFirstIdx[r] = first;
        float t = -row.getChildAt(first).getLeft();
        if (Math.abs(t - rowTargetX[r]) > 0.5f) {
            rowTargetX[r] = t;
            row.animate().translationX(t).setDuration(320L).setInterpolator(EMPH).start();
        }
        // Smoothly fade out cards that slid past the left margin so no awkward sliver remains on screen
        for (int j = 0; j < count; j++) {
            View child = row.getChildAt(j);
            float targetAlpha = (j < first) ? 0f : 1f;
            if (Math.abs(child.getAlpha() - targetAlpha) > 0.01f) {
                child.animate().alpha(targetAlpha).setDuration(220L).setInterpolator(SOFT).start();
            }
        }
    }

    private float pageTargetY = 0f;

    /** Keeps the top widgets 100% fixed; only translates rows below the header if a smaller screen ever overflows. */
    private void scrollPageTo(int r) {
        View page = (View) content.getParent();
        int vh = page.getHeight();
        if (vh <= 0 || content.getHeight() <= 0) {
            content.post(() -> { if (content.getHeight() > 0 && currentRow == r) scrollPageTo(r); });
            return;
        }
        int maxShift = Math.max(0, content.getHeight() - vh);
        if (maxShift == 0) {
            if (pageTargetY != 0f) {
                pageTargetY = 0f;
                content.animate().translationY(0f).setDuration(240L).setInterpolator(EMPH).start();
            }
            return;
        }
        float ty = pageTargetY;
        if (r <= ROW_TV) {
            ty = 0f;
        } else {
            int margin = dp(12);
            View sec = sections[r];
            if (sec.getBottom() + ty > vh - margin) ty = vh - margin - sec.getBottom();
            if (sec.getTop() + ty < margin) ty = margin - sec.getTop();
        }
        ty = Math.max(-maxShift, Math.min(0f, ty));
        if (Math.abs(ty - pageTargetY) > 0.5f) {
            pageTargetY = ty;
            content.animate().translationY(ty).setDuration(260L).setInterpolator(EMPH).start();
        }
    }

    /** Gentle rubber-band nudge when you hit the end of a row (other running props keep going). */
    private void bump(View v, int dir, boolean vertical) {
        if (v == null) return;
        float d = dp(8) * dir;
        v.animate().translationX(vertical ? 0 : d).translationY(vertical ? d : 0).setDuration(70L)
                .setInterpolator(SOFT)
                .withEndAction(() -> v.animate().translationX(0).translationY(0)
                        .setDuration(180L).setInterpolator(EMPH).start())
                .start();
    }

    /** Quick tactile "press in" before acting - the tvOS click feel. */
    private void pressThen(View target, float restScale, Runnable action) {
        target.animate().scaleX(restScale * 0.94f).scaleY(restScale * 0.94f).setDuration(70L)
                .setInterpolator(SOFT)
                .withEndAction(() -> {
                    target.animate().scaleX(restScale).scaleY(restScale).setDuration(160L)
                            .setInterpolator(EMPH).start();
                    action.run();
                }).start();
    }

    private void focusDefault() {
        if (rowUsable(ROW_TV)) rows[ROW_TV].getChildAt(Math.min(lastIndex[ROW_TV],
                rows[ROW_TV].getChildCount() - 1)).requestFocus();
        else if (rowUsable(ROW_MOBILE)) rows[ROW_MOBILE].getChildAt(0).requestFocus();
        else if (rowUsable(ROW_SETTINGS)) rows[ROW_SETTINGS].getChildAt(0).requestFocus();
    }

    private void goToStart() {
        Arrays.fill(lastIndex, 0);
        Arrays.fill(rowFirstIdx, 0);
        for (int r = 0; r < rows.length; r++) {
            rowTargetX[r] = 0;
            if (rows[r] != null) {
                rows[r].animate().translationX(0).setDuration(340L).setInterpolator(EMPH).start();
                for (int j = 0; j < rows[r].getChildCount(); j++) {
                    View ch = rows[r].getChildAt(j);
                    if (ch.getAlpha() < 0.99f) ch.animate().alpha(1f).setDuration(220L).start();
                }
            }
        }
        currentRow = -1;
        focusDefault();
        if (currentRow == -1) {
            currentRow = ROW_TV;
            scrollPageTo(ROW_TV);
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            switch (event.getKeyCode()) {
                case KeyEvent.KEYCODE_DPAD_LEFT:
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                case KeyEvent.KEYCODE_DPAD_UP:
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    return navigate(event.getKeyCode(), event);
                case KeyEvent.KEYCODE_MENU:
                    showLauncherOptions();
                    return true;
                case KeyEvent.KEYCODE_BACK:
                    goToStart();
                    return true;
                default:
                    break;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    // =====================================================================================
    // Wallpaper (1280x720 RGB_565, crossfaded)
    // =====================================================================================

    private void loadWallpaperAsync(final boolean crossfade) {
        new Thread(() -> {
            Bitmap bmp = decodeOptimalWallpaper();
            handler.post(() -> setWallpaperBitmap(bmp, crossfade));
        }, "lite-wp").start();
    }

    private Bitmap decodeOptimalWallpaper() {
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inPreferredConfig = Bitmap.Config.RGB_565;
        File dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        for (File f : new File[]{new File(dl, "wallpaper.jpg"), new File(dl, "wallpaper.png")}) {
            Bitmap b = decodeFileScaled(f, 960, opts);
            if (b != null) return b;
        }
        Bitmap b = decodeFileScaled(new File(getFilesDir(), NetService.FILE_WALLPAPER), 960, opts);
        if (b != null) return b;
        opts.inSampleSize = 1;
        try {
            return BitmapFactory.decodeResource(getResources(), R.drawable.wallpaper_default, opts);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Bitmap decodeFileScaled(File f, int targetW, BitmapFactory.Options opts) {
        if (f == null || !f.exists() || f.length() < 4096) return null;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getAbsolutePath(), bounds);
            int sample = 1;
            while (bounds.outWidth / (sample * 2) >= targetW) sample *= 2;
            opts.inSampleSize = sample;
            return BitmapFactory.decodeFile(f.getAbsolutePath(), opts);
        } catch (Throwable e) {
            return null;
        }
    }

    private void setWallpaperBitmap(final Bitmap next, boolean crossfade) {
        if (next == null || wallpaperView == null) return;
        if (crossfade && wallpaperView.getAlpha() > 0f) {
            wallpaperView.animate().alpha(0f).setDuration(220L).setInterpolator(SOFT)
                    .withEndAction(() -> applyWallpaper(next)).start();
        } else {
            applyWallpaper(next);
        }
    }

    private void applyWallpaper(Bitmap next) {
        Bitmap prev = activeWallpaperBmp;
        activeWallpaperBmp = next;
        wallpaperView.setImageBitmap(next);
        wallpaperView.animate().alpha(1f).setDuration(450L).setInterpolator(SOFT).start();
        if (prev != null && prev != next && !prev.isRecycled()) prev.recycle();
    }

    private void releaseWallpaper() {
        if (wallpaperView != null) {
            wallpaperView.setImageDrawable(null);
            wallpaperView.setAlpha(0f);
        }
        if (activeWallpaperBmp != null && !activeWallpaperBmp.isRecycled()) activeWallpaperBmp.recycle();
        activeWallpaperBmp = null;
    }

    private void nextWallpaper() {
        nextWallpaperInternal(false);
    }

    private void maybeAutoRotateWallpaper() {
        int mins = prefs.getInt(KEY_WP_AUTO_MIN, 30); // default: auto-rotate every 30 minutes
        if (mins <= 0) return;
        long now = System.currentTimeMillis();
        long last = prefs.getLong(KEY_WP_LAST_SWAP, 0L);
        if (last == 0L) {
            prefs.edit().putLong(KEY_WP_LAST_SWAP, now).apply();
            return;
        }
        if (now - last >= mins * 60_000L) {
            prefs.edit().putLong(KEY_WP_LAST_SWAP, now).apply();
            nextWallpaperInternal(true);
        }
    }

    private void nextWallpaperInternal(boolean silent) {
        File list = new File(getFilesDir(), NetService.FILE_BING);
        String raw = readSmallFile(list);
        if (raw == null || raw.isEmpty()) {
            if (!silent) toast("Fetching HD wallpapers\u2026");
            advanceWallpaperAfterList = true;
            requestNet(NetService.WHAT_BING, null);
            return;
        }
        try {
            JSONArray arr = new JSONArray(raw);
            if (arr.length() == 0) return;
            int idx = (prefs.getInt(KEY_WP_INDEX, -1) + 1) % arr.length();
            prefs.edit()
                    .putInt(KEY_WP_INDEX, idx)
                    .putLong(KEY_WP_LAST_SWAP, System.currentTimeMillis())
                    .apply();
            JSONObject item = arr.getJSONObject(idx);
            pendingWallpaperTitle = silent ? null : item.optString("title", "HD Wallpaper");
            if (!silent) toast("Loading wallpaper\u2026");
            requestNet(NetService.WHAT_WALLPAPER, item.getString("url"));
        } catch (Exception ignored) { }
    }

    // =====================================================================================
    // Network (delegated to the :net process)
    // =====================================================================================

    private void requestNet(String what, String url) {
        try {
            Intent i = new Intent(this, NetService.class).putExtra(NetService.EXTRA_WHAT, what);
            if (url != null) i.putExtra(NetService.EXTRA_URL, url);
            startService(i);
        } catch (Exception ignored) { }
    }

    private void maybeRefreshNet() {
        long now = System.currentTimeMillis();
        File wf = new File(getFilesDir(), NetService.FILE_WEATHER);
        if ((!wf.exists() || now - wf.lastModified() > WEATHER_TTL_MS) && now - lastWeatherReq > NET_RETRY_MS) {
            lastWeatherReq = now;
            requestNet(NetService.WHAT_WEATHER, null);
        }
        File bf = new File(getFilesDir(), NetService.FILE_BING);
        if ((!bf.exists() || now - bf.lastModified() > BING_TTL_MS) && now - lastBingReq > NET_RETRY_MS) {
            lastBingReq = now;
            requestNet(NetService.WHAT_BING, null);
        }
    }

    private void readWeatherFile() {
        String s = readSmallFile(new File(getFilesDir(), NetService.FILE_WEATHER));
        if (s == null || s.trim().isEmpty()) {
            weatherText = "";
            weatherCode = -1;
            return;
        }
        s = s.trim();
        int sep = s.indexOf('|');
        if (sep > 0) {
            try { weatherCode = Integer.parseInt(s.substring(0, sep).trim()); } catch (Exception e) { weatherCode = -1; }
            weatherText = s.substring(sep + 1).trim();
        } else {
            weatherText = s;
            weatherCode = inferWeatherCode(s);
        }
    }

    private static int inferWeatherCode(String s) {
        String low = s.toLowerCase(Locale.US);
        if (low.contains("thunder")) return 95;
        if (low.contains("rain") || low.contains("shower")) return 61;
        if (low.contains("partly")) return 2;
        if (low.contains("cloud") || low.contains("fog")) return 3;
        if (low.contains("clear")) return 0;
        return 2;
    }

    private static int weatherIconRes(int code, int hour) {
        boolean night = (hour >= 19 || hour < 6);
        if (code == 0) return night ? R.drawable.ic_wx_moon : R.drawable.ic_wx_sun;
        if (code <= 2) return R.drawable.ic_wx_partly;
        if (code <= 48) return R.drawable.ic_wx_cloud;
        if (code <= 82) return R.drawable.ic_wx_rain;
        return R.drawable.ic_wx_storm;
    }

    private static String readSmallFile(File f) {
        if (f == null || !f.exists() || f.length() > 64 * 1024) return null;
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[(int) f.length()];
            int off = 0, n;
            while (off < buf.length && (n = in.read(buf, off, buf.length - off)) > 0) off += n;
            return new String(buf, 0, off, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    // =====================================================================================
    // Apps
    // =====================================================================================

    private void loadAppsAsync() {
        new Thread(() -> {
            PackageManager pm = getPackageManager();
            String selfPkg = getPackageName();
            Set<String> hidden = getStringSet(KEY_HIDDEN);
            List<String> pinned = getOrderedList(KEY_PINNED);

            List<AppMeta> tvMeta = new ArrayList<>();
            List<AppMeta> mobMeta = new ArrayList<>();
            Set<String> seen = new HashSet<>();

            Intent tvIntent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
            for (ResolveInfo ri : pm.queryIntentActivities(tvIntent, 0)) {
                ActivityInfo ai = ri.activityInfo;
                if (ai == null || selfPkg.equals(ai.packageName) || !seen.add(ai.packageName)) continue;
                tvMeta.add(new AppMeta(ai.packageName, ai.name, safeLabel(ri, pm), true));
            }
            Intent mobIntent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            for (ResolveInfo ri : pm.queryIntentActivities(mobIntent, 0)) {
                ActivityInfo ai = ri.activityInfo;
                if (ai == null || selfPkg.equals(ai.packageName) || !seen.add(ai.packageName)) continue;
                AppMeta m = new AppMeta(ai.packageName, ai.name, safeLabel(ri, pm), false);
                if (PROMOTE_TO_TV_ROW.contains(ai.packageName)) tvMeta.add(m);
                else mobMeta.add(m);
            }
            sortApps(tvMeta, pinned);
            sortApps(mobMeta, pinned);

            final List<AppMeta> all = new ArrayList<>(tvMeta);
            all.addAll(mobMeta);

            // Exact 1:1 crisp screen-pixel dimensions matching 5-across stock TV card geometry (208x117 dp @ 1.5x).
            int tvW = 312, tvH = 176;
            int mW = 270, mH = 152;
            final List<LoadedCard> tvCards = new ArrayList<>();
            for (AppMeta m : tvMeta) {
                if (hidden.contains(m.pkg) || AUTO_EXCLUDED_ROWS.contains(m.pkg)) continue;
                tvCards.add(new LoadedCard(m, renderBanner(pm, m, tvW, tvH)));
            }
            final List<LoadedCard> mobCards = new ArrayList<>();
            for (AppMeta m : mobMeta) {
                if (hidden.contains(m.pkg) || AUTO_EXCLUDED_ROWS.contains(m.pkg)) continue;
                mobCards.add(new LoadedCard(m, renderIconTile(pm, m, mW, mH)));
            }
            handler.post(() -> {
                allAppsMeta.clear();
                allAppsMeta.addAll(all);
                populateAppRows(tvCards, mobCards);
            });
        }, "lite-apps").start();
    }

    private void sortApps(List<AppMeta> list, List<String> pinned) {
        Collections.sort(list, (a, b) -> {
            int pa = pinned.indexOf(a.pkg), pb = pinned.indexOf(b.pkg);
            if (pa >= 0 && pb >= 0) return Integer.compare(pa, pb);
            if (pa >= 0) return -1;
            if (pb >= 0) return 1;
            int da = DEFAULT_ORDER.indexOf(a.pkg), db = DEFAULT_ORDER.indexOf(b.pkg);
            if (da >= 0 && db >= 0) return Integer.compare(da, db);
            if (da >= 0) return -1;
            if (db >= 0) return 1;
            return a.label.compareToIgnoreCase(b.label);
        });
    }

    private void populateAppRows(List<LoadedCard> tvCards, List<LoadedCard> mobCards) {
        View prevFocus = getCurrentFocus();
        int prevRow = rowIndexOf(prevFocus);

        rows[ROW_TV].removeAllViews();
        rows[ROW_MOBILE].removeAllViews();
        for (Bitmap old : cardBitmaps) if (old != null && !old.isRecycled()) old.recycle();
        cardBitmaps.clear();

        for (LoadedCard lc : tvCards) {
            if (lc.bmp != null) cardBitmaps.add(lc.bmp);
            rows[ROW_TV].addView(makeAppCell(lc, ROW_TV, 198, 112));
        }
        for (LoadedCard lc : mobCards) {
            if (lc.bmp != null) cardBitmaps.add(lc.bmp);
            rows[ROW_MOBILE].addView(makeAppCell(lc, ROW_MOBILE, 172, 96));
        }
        sections[ROW_TV].setVisibility(tvCards.isEmpty() ? View.GONE : View.VISIBLE);
        sections[ROW_MOBILE].setVisibility(mobCards.isEmpty() ? View.GONE : View.VISIBLE);

        rowFirstIdx[ROW_TV] = rowFirstIdx[ROW_MOBILE] = 0;
        rowTargetX[ROW_TV] = rowTargetX[ROW_MOBILE] = 0;
        rows[ROW_TV].setTranslationX(0);
        rows[ROW_MOBILE].setTranslationX(0);

        if (initialFocusDone && (prevRow == ROW_QUICK || prevRow == ROW_SETTINGS)) return; // focus untouched
        initialFocusDone = true;
        int r = (prevRow == ROW_MOBILE && rowUsable(ROW_MOBILE)) ? ROW_MOBILE : ROW_TV;
        if (!rowUsable(r)) { focusDefault(); return; }
        int idx = Math.min(lastIndex[r], rows[r].getChildCount() - 1);
        rows[r].getChildAt(idx).requestFocus();
    }

    /** Loads the highest-resolution drawable (XXXHIGH / 640 dpi) instead of TV's low 240 dpi hdpi bucket. */
    private Drawable loadHiResDrawable(PackageManager pm, ActivityInfo ai, int resId) {
        if (resId == 0) return null;
        try {
            Resources res = pm.getResourcesForApplication(ai.applicationInfo);
            Drawable d = res.getDrawableForDensity(resId, DisplayMetrics.DENSITY_XXXHIGH, null);
            if (d != null) return d;
        } catch (Throwable ignored) { }
        return null;
    }

    private Drawable loadHiResIcon(PackageManager pm, AppMeta meta) {
        try {
            ActivityInfo ai = pm.getActivityInfo(new ComponentName(meta.pkg, meta.activity), 0);
            Drawable d = loadHiResDrawable(pm, ai, ai.icon != 0 ? ai.icon : ai.applicationInfo.icon);
            if (d != null) return d;
            return ai.loadIcon(pm);
        } catch (Exception e) {
            return null;
        }
    }

    /** Crisp native full-bleed banner loaded at max density with pure, un-washed colors. */
    private Bitmap renderBanner(PackageManager pm, AppMeta meta, int w, int h) {
        Drawable d = null;
        try {
            ActivityInfo ai = pm.getActivityInfo(new ComponentName(meta.pkg, meta.activity), 0);
            int banId = ai.banner != 0 ? ai.banner : ai.applicationInfo.banner;
            d = loadHiResDrawable(pm, ai, banId);
            if (d == null) d = ai.loadBanner(pm);
            if (d == null) d = pm.getApplicationBanner(ai.applicationInfo);
            if (d == null) {
                if ("com.netflix.mediaclient".equals(meta.pkg)) {
                    return renderCenteredBrandBanner(pm, meta, w, h, Color.BLACK);
                }
                return renderIconTile(pm, meta, w, h);
            }
        } catch (Exception ignored) { }
        if (d == null) return null;
        if (d.getIntrinsicWidth() > 0 && d.getIntrinsicHeight() > 0
                && d.getIntrinsicWidth() < d.getIntrinsicHeight() * 1.25f) {
            if ("com.netflix.mediaclient".equals(meta.pkg)) {
                return renderCenteredBrandBanner(pm, meta, w, h, Color.BLACK);
            }
            return renderIconTile(pm, meta, w, h);
        }
        try {
            Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565);
            Canvas c = new Canvas(bmp);
            c.drawColor(Color.parseColor("#0D1017"));
            drawDrawableCrisp(c, d, 0, 0, w, h);
            return bmp;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Signature pure-color centered brand banner (e.g. Netflix N on pure black, matching stock TV cards). */
    private Bitmap renderCenteredBrandBanner(PackageManager pm, AppMeta meta, int w, int h, int bgColor) {
        try {
            Drawable icon = loadHiResIcon(pm, meta);
            if (icon == null) return renderIconTile(pm, meta, w, h);
            Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565);
            Canvas c = new Canvas(bmp);
            c.drawColor(bgColor);
            int sz = Math.round(h * 0.78f);
            int l = (w - sz) / 2, t = (h - sz) / 2;
            drawDrawableCrisp(c, icon, l, t, l + sz, t + sz);
            return bmp;
        } catch (Throwable t) {
            return renderIconTile(pm, meta, w, h);
        }
    }

    private static void drawDrawableCrisp(Canvas c, Drawable d, int l, int t, int r, int b) {
        if (d instanceof BitmapDrawable) {
            Bitmap src = ((BitmapDrawable) d).getBitmap();
            if (src != null && !src.isRecycled()) {
                Paint bp = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
                c.drawBitmap(src, null, new Rect(l, t, r, b), bp);
                return;
            }
        }
        d.setFilterBitmap(true);
        d.setBounds(l, t, r, b);
        d.draw(c);
    }

    /**
     * Crisp 32-bit Apple TV horizontal banner for mobile & icon-only apps:
     * vibrant banding-free gradient + squircle icon badge on left + crisp title on right.
     * Replaces ugly low-res built-in OEM icons (File Manager / Settings) with sharp vectors.
     */
    private Bitmap renderIconTile(PackageManager pm, AppMeta meta, int w, int h) {
        try {
            int customVector = 0;
            int customLight = 0, customDark = 0;
            if ("com.cultraview.filemanager".equals(meta.pkg)) {
                customVector = R.drawable.ic_folder;
                customLight = Color.parseColor("#2B8CFF");
                customDark = Color.parseColor("#0D3B8C");
            } else if ("com.cultraview.setting".equals(meta.pkg)) {
                customVector = R.drawable.ic_settings;
                customLight = Color.parseColor("#54688A");
                customDark = Color.parseColor("#1D2638");
            } else if ("com.android.settings".equals(meta.pkg)) {
                customVector = R.drawable.ic_settings;
                customLight = Color.parseColor("#3878C9");
                customDark = Color.parseColor("#142C54");
            }

            Drawable icon = customVector == 0 ? loadHiResIcon(pm, meta) : null;
            int iconSz = Math.round(h * 0.50f);
            int light, dark;
            Bitmap iconBmp = null;

            if (customVector != 0) {
                light = customLight;
                dark = customDark;
            } else {
                if (icon == null) return null;
                iconBmp = Bitmap.createBitmap(iconSz, iconSz, Bitmap.Config.ARGB_8888);
                Canvas ic = new Canvas(iconBmp);
                if (Build.VERSION.SDK_INT >= 26 && icon instanceof AdaptiveIconDrawable) {
                    // Fill squircle cleanly edge-to-edge without outer transparent margin
                    int bleed = Math.round(iconSz * 0.12f);
                    icon.setBounds(-bleed, -bleed, iconSz + bleed, iconSz + bleed);
                    icon.draw(ic);
                } else {
                    drawDrawableCrisp(ic, icon, 0, 0, iconSz, iconSz);
                }

                int base = vibrantColor(iconBmp);
                float[] hsv = new float[3];
                Color.colorToHSV(base, hsv);
                float hue = hsv[1] < 0.12f ? 215f : hsv[0];
                float sat = hsv[1] < 0.12f ? 0.55f : Math.max(0.55f, Math.min(0.88f, hsv[1] * 1.1f));
                light = Color.HSVToColor(new float[]{hue, Math.max(0.42f, sat * 0.85f), 0.72f});
                dark = Color.HSVToColor(new float[]{(hue + 24f) % 360f, Math.min(1f, sat + 0.08f), 0.24f});
            }

            Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565);
            Canvas c = new Canvas(out);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);

            // 1. Silky 32-bit diagonal jewel gradient (zero banding)
            p.setShader(new LinearGradient(0, 0, w, h, light, dark, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, p);

            // 2. Soft luminous aura behind the left icon badge
            float badgeCx = w * 0.23f;
            float badgeCy = h * 0.50f;
            p.setShader(new RadialGradient(badgeCx, badgeCy, h * 0.65f,
                    Color.argb(80, 255, 255, 255), Color.argb(0, 255, 255, 255), Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, p);

            // 3. Top Apple TV glass sheen
            p.setShader(new LinearGradient(0, 0, 0, h * 0.44f,
                    Color.argb(48, 255, 255, 255), Color.argb(0, 255, 255, 255), Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h * 0.44f, p);
            p.setShader(null);

            // 4. Crisp Apple Squircle Icon Badge on the left
            float half = iconSz * 0.5f;
            float rad = iconSz * 0.24f;
            RectF badgeRect = new RectF(badgeCx - half, badgeCy - half, badgeCx + half, badgeCy + half);

            // Soft drop shadow behind squircle
            Paint sh = new Paint(Paint.ANTI_ALIAS_FLAG);
            sh.setColor(Color.argb(95, 0, 0, 0));
            RectF shRect = new RectF(badgeRect.left, badgeRect.top + 5f, badgeRect.right, badgeRect.bottom + 5f);
            c.drawRoundRect(shRect, rad, rad, sh);

            if (customVector != 0) {
                // Sleek frosted glass squircle + crisp vector emblem
                Paint glass = new Paint(Paint.ANTI_ALIAS_FLAG);
                glass.setColor(Color.argb(56, 255, 255, 255));
                c.drawRoundRect(badgeRect, rad, rad, glass);
                Drawable vd = getDrawable(customVector);
                if (vd != null) {
                    int pad = Math.round(iconSz * 0.20f);
                    vd.setBounds(Math.round(badgeRect.left) + pad, Math.round(badgeRect.top) + pad,
                            Math.round(badgeRect.right) - pad, Math.round(badgeRect.bottom) - pad);
                    vd.draw(c);
                }
            } else {
                // Clip icon cleanly inside the rounded Apple squircle
                c.save();
                Path clip = new Path();
                clip.addRoundRect(badgeRect, rad, rad, Path.Direction.CW);
                c.clipPath(clip);
                Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
                bg.setColor(Color.argb(40, 255, 255, 255));
                c.drawRect(badgeRect, bg);
                Paint bp = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
                c.drawBitmap(iconBmp, null, badgeRect, bp);
                c.restore();
                iconBmp.recycle();
            }

            // Crisp hairline glass border around squircle
            Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
            rim.setStyle(Paint.Style.STROKE);
            rim.setStrokeWidth(2f);
            rim.setColor(Color.argb(95, 255, 255, 255));
            c.drawRoundRect(badgeRect, rad, rad, rim);

            // 5. Crisp Apple-style app title on the right (up to 2 balanced lines)
            float textLeft = badgeRect.right + w * 0.055f;
            float textMaxW = w - textLeft - w * 0.06f;
            TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
            tp.setColor(Color.WHITE);
            tp.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            tp.setTextSize(h * 0.148f);
            tp.setShadowLayer(6f, 0f, 2f, Color.argb(120, 0, 0, 0));

            String label = meta.label != null ? meta.label.trim() : "";
            String line1 = label, line2 = null;
            if (tp.measureText(label) > textMaxW && label.contains(" ")) {
                int split = label.indexOf(' ');
                int best = split;
                float bestDiff = Float.MAX_VALUE;
                while (split > 0) {
                    float w1 = tp.measureText(label.substring(0, split));
                    float w2 = tp.measureText(label.substring(split + 1));
                    float diff = Math.abs(w1 - w2);
                    if (diff < bestDiff) { bestDiff = diff; best = split; }
                    split = label.indexOf(' ', split + 1);
                }
                line1 = TextUtils.ellipsize(label.substring(0, best), tp, textMaxW, TextUtils.TruncateAt.END).toString();
                line2 = TextUtils.ellipsize(label.substring(best + 1), tp, textMaxW, TextUtils.TruncateAt.END).toString();
            } else {
                line1 = TextUtils.ellipsize(label, tp, textMaxW, TextUtils.TruncateAt.END).toString();
            }

            Paint.FontMetrics fm = tp.getFontMetrics();
            float lineH = fm.descent - fm.ascent;
            if (line2 == null) {
                float y = badgeCy - (fm.ascent + fm.descent) * 0.5f;
                c.drawText(line1, textLeft, y, tp);
            } else {
                float gap = h * 0.025f;
                float totalH = lineH * 2f + gap;
                float y1 = badgeCy - totalH * 0.5f - fm.ascent;
                c.drawText(line1, textLeft, y1, tp);
                c.drawText(line2, textLeft, y1 + lineH + gap, tp);
            }
            return out;
        } catch (Throwable t) {
            return null;
        }
    }

    private static int vibrantColor(Bitmap b) {
        Bitmap s = Bitmap.createScaledBitmap(b, 16, 16, true);
        float[] hsv = new float[3];
        double r = 0, g = 0, bl = 0, wsum = 0;
        double ar = 0, ag = 0, ab = 0;
        int an = 0;
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 16; x++) {
                int px = s.getPixel(x, y);
                if (Color.alpha(px) < 170) continue;
                ar += Color.red(px); ag += Color.green(px); ab += Color.blue(px); an++;
                Color.colorToHSV(px, hsv);
                if (hsv[1] < 0.2f || hsv[2] < 0.18f) continue;
                double wgt = hsv[1] * hsv[2];
                r += Color.red(px) * wgt; g += Color.green(px) * wgt; bl += Color.blue(px) * wgt;
                wsum += wgt;
            }
        }
        if (s != b) s.recycle();
        if (wsum > 0.5) return Color.rgb((int) (r / wsum), (int) (g / wsum), (int) (bl / wsum));
        if (an > 0) return Color.rgb((int) (ar / an), (int) (ag / an), (int) (ab / an));
        return Color.parseColor("#3A4A66");
    }

    private void releaseCards() {
        if (cardBitmaps.isEmpty()) return;
        rows[ROW_TV].removeAllViews();
        rows[ROW_MOBILE].removeAllViews();
        for (Bitmap b : cardBitmaps) if (b != null && !b.isRecycled()) b.recycle();
        cardBitmaps.clear();
        cardsReleased = true;
    }

    private void launchApp(AppMeta app) {
        try {
            Intent i = new Intent(Intent.ACTION_MAIN);
            i.addCategory(app.isLeanback ? Intent.CATEGORY_LEANBACK_LAUNCHER : Intent.CATEGORY_LAUNCHER);
            i.setComponent(new ComponentName(app.pkg, app.activity));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            startActivity(i);
        } catch (Exception e) {
            try {
                Intent fb = getPackageManager().getLaunchIntentForPackage(app.pkg);
                if (fb != null) startActivity(fb);
            } catch (Exception ignored) {
                toast("Couldn't open " + app.label);
            }
        }
    }

    // =====================================================================================
    // Dialogs
    // =====================================================================================

    private AlertDialog.Builder dialog() {
        return new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert);
    }

    private void showAppOptionsDialog(final AppMeta app) {
        String[] items = {"Open", "Move to front", "App info / Force stop", "Hide from Home"};
        dialog().setTitle(app.label)
                .setItems(items, (d, which) -> {
                    switch (which) {
                        case 0: launchApp(app); break;
                        case 1:
                            List<String> pinned = getOrderedList(KEY_PINNED);
                            pinned.remove(app.pkg);
                            pinned.add(0, app.pkg);
                            saveOrderedList(KEY_PINNED, pinned);
                            lastIndex[ROW_TV] = lastIndex[ROW_MOBILE] = 0;
                            loadAppsAsync();
                            break;
                        case 2:
                            try {
                                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.parse("package:" + app.pkg)));
                            } catch (Exception ignored) { }
                            break;
                        case 3:
                            Set<String> hidden = getStringSet(KEY_HIDDEN);
                            hidden.add(app.pkg);
                            prefs.edit().putStringSet(KEY_HIDDEN, hidden).apply();
                            loadAppsAsync();
                            toast("Hidden " + app.label);
                            break;
                    }
                })
                .setOnDismissListener(d -> hideSystemBars())
                .show();
    }

    private void showAllAppsDialog() {
        if (allAppsMeta.isEmpty()) return;
        final String[] names = new String[allAppsMeta.size()];
        for (int i = 0; i < names.length; i++) names[i] = allAppsMeta.get(i).label;
        dialog().setTitle("All apps (" + names.length + ")")
                .setItems(names, (d, which) -> launchApp(allAppsMeta.get(which)))
                .setOnDismissListener(d -> hideSystemBars())
                .show();
    }

    private void showLauncherOptions() {
        int autoMin = prefs.getInt(KEY_WP_AUTO_MIN, 30);
        String autoLabel = autoMin <= 0 ? "Off"
                : (autoMin < 60 ? ("Every " + autoMin + " min")
                : (autoMin == 60 ? "Every 1 hour" : "Daily"));
        String[] items = {
                "Next HD wallpaper now",
                "Auto-change wallpaper (" + autoLabel + ")",
                "Restore built-in wallpaper",
                "Boost / clean RAM now",
                "Change greeting name (" + prefs.getString(KEY_USER_NAME, "Bajee") + ")",
                "Refresh weather",
                "Unhide all hidden apps",
                "Default home app settings"
        };
        dialog().setTitle("Home Options")
                .setItems(items, (d, which) -> {
                    switch (which) {
                        case 0: nextWallpaper(); break;
                        case 1: showWallpaperIntervalDialog(); break;
                        case 2:
                            new File(getFilesDir(), NetService.FILE_WALLPAPER).delete();
                            loadWallpaperAsync(true);
                            break;
                        case 3: cleanRam(); break;
                        case 4: showNameDialog(); break;
                        case 5:
                            manualWeatherReq = true;
                            lastWeatherReq = System.currentTimeMillis();
                            requestNet(NetService.WHAT_WEATHER, null);
                            toast("Updating weather\u2026");
                            break;
                        case 6:
                            prefs.edit().remove(KEY_HIDDEN).apply();
                            loadAppsAsync();
                            break;
                        case 7: openSettingsAction(Settings.ACTION_HOME_SETTINGS); break;
                    }
                })
                .setOnDismissListener(d -> hideSystemBars())
                .show();
    }

    private void showWallpaperIntervalDialog() {
        final String[] labels = {"Every 15 minutes", "Every 30 minutes", "Every 1 hour", "Daily", "Off (manual only)"};
        final int[] vals = {15, 30, 60, 1440, 0};
        dialog().setTitle("Auto-Change Wallpaper")
                .setItems(labels, (d, which) -> {
                    prefs.edit()
                            .putInt(KEY_WP_AUTO_MIN, vals[which])
                            .putLong(KEY_WP_LAST_SWAP, System.currentTimeMillis())
                            .apply();
                    toast("Auto-wallpaper: " + labels[which]);
                })
                .setOnDismissListener(d -> hideSystemBars())
                .show();
    }

    private void showNameDialog() {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setText(prefs.getString(KEY_USER_NAME, "Bajee"));
        input.setSelection(input.getText().length());
        dialog().setTitle("Greeting name")
                .setView(input)
                .setPositiveButton("Save", (d, w) -> {
                    String n = input.getText().toString().trim();
                    if (!n.isEmpty()) {
                        prefs.edit().putString(KEY_USER_NAME, n).apply();
                        lastClockText = "";
                        updateClockAndGreeting();
                    }
                })
                .setNegativeButton("Cancel", null)
                .setOnDismissListener(d -> hideSystemBars())
                .show();
    }

    // =====================================================================================
    // Focus colour wash
    // =====================================================================================

    /** Calm, saturated tint taken from an app's card art (0 = no wash). Runs on the loader thread. */
    private static int washTint(Bitmap b) {
        if (b == null || b.isRecycled()) return 0;
        try {
            int c = vibrantColor(b);
            float[] hsv = new float[3];
            Color.colorToHSV(c, hsv);
            if (hsv[1] < 0.15f) return Color.HSVToColor(new float[]{218f, 0.35f, 0.50f});
            return Color.HSVToColor(new float[]{hsv[0], Math.max(0.5f, Math.min(0.9f, hsv[1])), 0.62f});
        } catch (Throwable t) {
            return 0;
        }
    }

    /** Debounced so holding LEFT/RIGHT doesn't crossfade on every step. */
    private void requestWash(int color) {
        pendingWash = color;
        handler.removeCallbacks(washApply);
        handler.postDelayed(washApply, 160L);
    }

    private void applyWash(int color) {
        if (washA == null || washB == null) return;
        if (color == washColor) return;
        washColor = color;
        View front = washAFront ? washA : washB;
        View back = washAFront ? washB : washA;
        if (color == 0) {
            front.animate().alpha(0f).setDuration(320L).setInterpolator(SOFT).start();
            back.animate().alpha(0f).setDuration(320L).setInterpolator(SOFT).start();
            return;
        }
        int r = Color.red(color), g = Color.green(color), b = Color.blue(color);
        back.animate().cancel();
        back.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, new int[]{
                Color.argb(0x8C, r, g, b), Color.argb(0x38, r, g, b), Color.argb(0, r, g, b)}));
        back.animate().alpha(1f).setDuration(380L).setInterpolator(SOFT).start();
        front.animate().alpha(0f).setDuration(380L).setInterpolator(SOFT).start();
        washAFront = !washAFront;
    }

    // =====================================================================================
    // Now Playing (background music)
    // =====================================================================================

    private View buildNowPlayingCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(roundRect(Color.parseColor("#C20B101C"), 18, 1, Color.parseColor("#54FFFFFF")));
        card.setPadding(dp(12), dp(12), dp(16), dp(12));
        card.setClipChildren(false);
        card.setClipToPadding(false);

        nowArt = new ImageView(this);
        nowArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        nowArt.setBackgroundColor(Color.parseColor("#1B2336"));
        final int artRad = dp(12);
        nowArt.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), artRad);
            }
        });
        nowArt.setClipToOutline(true);
        card.addView(nowArt, new LinearLayout.LayoutParams(dp(88), dp(88)));

        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        text.setGravity(Gravity.CENTER_VERTICAL);

        nowSrc = new TextView(this);
        nowSrc.setTextColor(Color.parseColor("#F2C138"));
        nowSrc.setTextSize(11f);
        nowSrc.setLetterSpacing(0.08f);
        nowSrc.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        nowSrc.setSingleLine(true);
        nowSrc.setEllipsize(TextUtils.TruncateAt.END);
        text.addView(nowSrc, wrap());

        nowTitle = new TextView(this);
        nowTitle.setTextColor(Color.WHITE);
        nowTitle.setTextSize(17f);
        nowTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        nowTitle.setSingleLine(true);
        nowTitle.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tlp = wrap();
        tlp.topMargin = dp(2);
        text.addView(nowTitle, tlp);

        nowSub = new TextView(this);
        nowSub.setTextColor(Color.parseColor("#B8C2D6"));
        nowSub.setTextSize(13.5f);
        nowSub.setSingleLine(true);
        nowSub.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams slp = wrap();
        slp.topMargin = dp(1);
        text.addView(nowSub, slp);

        LinearLayout.LayoutParams xlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        xlp.leftMargin = dp(14);
        card.addView(text, xlp);

        // Universal controls for whatever is playing (any app with a media session, or a media key fallback)
        nowControls = new LinearLayout(this);
        nowControls.setOrientation(LinearLayout.HORIZONTAL);
        nowControls.setGravity(Gravity.CENTER_VERTICAL);
        nowControls.setClipChildren(false);
        nowPrevBtn = (ImageView) makeQuickButton(R.drawable.ic_prev, "Previous",
                v -> mediaCommand(KeyEvent.KEYCODE_MEDIA_PREVIOUS));
        nowPlayBtn = (ImageView) makeQuickButton(R.drawable.ic_pause, "Play / Pause",
                v -> mediaCommand(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE));
        nowNextBtn = (ImageView) makeQuickButton(R.drawable.ic_next, "Next",
                v -> mediaCommand(KeyEvent.KEYCODE_MEDIA_NEXT));
        nowControls.addView(nowPrevBtn);
        nowControls.addView(nowPlayBtn);
        nowControls.addView(nowNextBtn);
        LinearLayout.LayoutParams clp2 = wrap();
        clp2.leftMargin = dp(4);
        card.addView(nowControls, clp2);

        nowCard = card;
        nowShown = true; // always on screen; its buttons are always part of the quick row
        lastIndex[ROW_QUICK] = 1; // pressing UP from the apps lands on Play / Pause
        nowLastPkg = prefs.getString(KEY_NOW_LAST_PKG, null);
        renderIdle();
        return card;
    }

    /** Self-enables the (empty) notification listener so media sessions are readable; harmless if refused. */
    private void ensureMediaListenerEnabled() {
        try {
            String target = new ComponentName(this, MediaListener.class).flattenToString();
            String cur = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
            if (cur != null && cur.contains(target)) return;
            String next = (cur == null || cur.trim().isEmpty()) ? target : (cur.trim() + ":" + target);
            Settings.Secure.putString(getContentResolver(), "enabled_notification_listeners", next);
        } catch (Throwable ignored) { }
    }

    private final MediaController.Callback nowCallback = new MediaController.Callback() {
        @Override
        public void onMetadataChanged(MediaMetadata metadata) {
            nowMetaDirty = true;
            refreshNowPlaying();
        }

        @Override
        public void onPlaybackStateChanged(PlaybackState state) {
            refreshNowPlaying();
        }

        @Override
        public void onSessionDestroyed() {
            detachNowController();
            refreshNowPlaying();
        }
    };

    private void detachNowController() {
        if (nowController != null) {
            try { nowController.unregisterCallback(nowCallback); } catch (Throwable ignored) { }
        }
        nowController = null;
        nowMetaDirty = true;
    }

    /**
     * Polled from the 2 s ticker (only while Home is on screen) and driven by session callbacks.
     * Playback state is cheap; metadata + cover art are read only when the track changes. Never throws.
     */
    private void refreshNowPlaying() {
        if (nowCard == null) return;
        try {
            long now = SystemClock.uptimeMillis();
            boolean sessionsReadable = false;

            if (now >= listenerRetryAt) {
                try {
                    MediaSessionManager msm = (MediaSessionManager) getSystemService(Context.MEDIA_SESSION_SERVICE);
                    List<MediaController> list = msm == null ? null
                            : msm.getActiveSessions(new ComponentName(this, MediaListener.class));
                    sessionsReadable = list != null;
                    MediaController best = null;
                    int bestRank = 0;
                    if (list != null) {
                        for (MediaController mc : list) {
                            if (mc == null || "com.android.bluetooth".equals(mc.getPackageName())) continue;
                            int rank = stateRank(mc.getPlaybackState());
                            if (rank > bestRank) { bestRank = rank; best = mc; }
                        }
                    }
                    if (best == null) {
                        detachNowController();
                    } else if (nowController == null
                            || !best.getSessionToken().equals(nowController.getSessionToken())) {
                        detachNowController();
                        nowController = best;
                        nowController.registerCallback(nowCallback, handler);
                        nowMetaDirty = true;
                    }
                } catch (SecurityException se) {
                    // Listener not allowed (yet): retry in a minute, use the audio-only fallback meanwhile.
                    listenerRetryAt = now + 60_000L;
                    detachNowController();
                    ensureMediaListenerEnabled();
                }
            }

            String pkg = null;
            boolean playing = false;
            MediaController ctl = nowController;
            if (ctl != null) {
                pkg = ctl.getPackageName();
                playing = stateRank(ctl.getPlaybackState()) == 3;
                if (nowMetaDirty) {
                    nowMetaDirty = false;
                    String title = null, sub = null;
                    Bitmap art = null;
                    MediaMetadata md = ctl.getMetadata();
                    if (md != null) {
                        title = md.getString(MediaMetadata.METADATA_KEY_TITLE);
                        if (title == null) title = md.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
                        sub = md.getString(MediaMetadata.METADATA_KEY_ARTIST);
                        if (sub == null) sub = md.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
                        if (sub == null) sub = md.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE);
                        art = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
                        if (art == null) art = md.getBitmap(MediaMetadata.METADATA_KEY_ART);
                        if (art == null) art = md.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
                    }
                    nowTitleStr = title;
                    nowSubStr = sub;
                    setNowArt(art, pkg);
                    nowKey = "";
                }
            } else {
                AudioManager au = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
                if (au != null && au.isMusicActive()) {
                    playing = true;
                    if (nowMetaDirty) {
                        nowMetaDirty = false;
                        nowTitleStr = "Music playing";
                        nowSubStr = "Playing in the background";
                        setNowArt(null, null);
                    }
                }
            }

            if (playing) lastPlayingAt = now;
            boolean show = (ctl != null || playing) && (playing || now - lastPlayingAt < NOW_PAUSED_KEEP_MS);
            nowPkg = show ? pkg : null;

            String key = show ? (pkg + "|" + nowTitleStr + "|" + nowSubStr + "|" + playing) : ("idle|" + nowLastPkg);
            if (key.equals(nowKey)) return;
            nowKey = key;

            if (!show) {
                renderIdle();
                return;
            }
            if (playing && pkg != null && !pkg.equals(nowLastPkg)) {
                nowLastPkg = pkg;
                prefs.edit().putString(KEY_NOW_LAST_PKG, pkg).apply();
            }
            String appLabel = "";
            if (pkg != null) {
                try {
                    appLabel = getPackageManager().getApplicationLabel(
                            getPackageManager().getApplicationInfo(pkg, 0)).toString();
                } catch (Exception ignored) { }
            }
            nowSrc.setText((playing ? "NOW PLAYING" : "PAUSED")
                    + (appLabel.isEmpty() ? "" : "  \u00B7  " + appLabel.toUpperCase(Locale.getDefault())));
            String t = nowTitleStr;
            nowTitle.setText(t != null && !t.isEmpty() ? t : (appLabel.isEmpty() ? "Music" : appLabel));
            String s = nowSubStr;
            nowSub.setText(s != null ? s : "");
            nowSub.setVisibility(s != null && !s.isEmpty() ? View.VISIBLE : View.GONE);
            nowPlayBtn.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
            nowPrevBtn.setAlpha(1f);
            nowNextBtn.setAlpha(1f);
            nowIdle = false;
        } catch (Throwable ignored) { }
    }

    private static int stateRank(PlaybackState ps) {
        int st = ps == null ? PlaybackState.STATE_NONE : ps.getState();
        if (st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING) return 3;
        if (st == PlaybackState.STATE_PAUSED) return 2;
        return 0;
    }

    /** Keeps only a small scaled copy of the cover (never the app's full-size bitmap). */
    private void setNowArt(Bitmap src, String pkg) {
        Bitmap prev = nowArtBmp;
        nowArtBmp = null;
        if (src != null && !src.isRecycled() && src.getWidth() > 0 && src.getHeight() > 0) {
            try {
                int s = dp(88);
                nowArtBmp = Bitmap.createScaledBitmap(src, s, s, true);
                if (nowArtBmp == src) nowArtBmp = src.copy(Bitmap.Config.RGB_565, false);
            } catch (Throwable ignored) {
                nowArtBmp = null;
            }
        }
        if (nowArtBmp != null) {
            nowArt.setPadding(0, 0, 0, 0);
            nowArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
            nowArt.setImageBitmap(nowArtBmp);
        } else {
            Drawable icon = null;
            if (pkg != null) {
                try { icon = getPackageManager().getApplicationIcon(pkg); } catch (Exception ignored) { }
            }
            nowArt.setScaleType(ImageView.ScaleType.FIT_CENTER);
            nowArt.setPadding(dp(18), dp(18), dp(18), dp(18));
            if (icon != null) nowArt.setImageDrawable(icon);
            else nowArt.setImageResource(R.drawable.ic_music);
        }
        if (prev != null && prev != nowArtBmp && !prev.isRecycled()) prev.recycle();
    }

    /** Nothing playing: the widget stays, showing the last app used (Play opens it) or a hint. */
    private void renderIdle() {
        nowIdle = true;
        nowMetaDirty = true;
        nowKey = "idle|" + nowLastPkg;
        String label = "";
        if (nowLastPkg != null) {
            try {
                label = getPackageManager().getApplicationLabel(
                        getPackageManager().getApplicationInfo(nowLastPkg, 0)).toString();
            } catch (Exception e) {
                nowLastPkg = null; // uninstalled
            }
        }
        if (nowArtBmp != null) {
            nowArt.setImageDrawable(null);
            if (!nowArtBmp.isRecycled()) nowArtBmp.recycle();
            nowArtBmp = null;
        }
        setNowArt(null, nowLastPkg);
        if (nowLastPkg != null) {
            nowSrc.setText("NOT PLAYING  \u00B7  LAST USED");
            nowTitle.setText(label);
            nowSub.setText("Press \u25B6 to open " + label);
        } else {
            nowSrc.setText("NOT PLAYING");
            nowTitle.setText("Nothing playing");
            nowSub.setText("Hold Back to keep music on");
        }
        nowSub.setVisibility(View.VISIBLE);
        nowPlayBtn.setImageResource(R.drawable.ic_play);
        nowPrevBtn.setAlpha(0.45f);
        nowNextBtn.setAlpha(0.45f);
    }

    /** Idle Play: open the last music app (or All Apps) so you can start something. */
    private void openLastMediaApp() {
        if (nowLastPkg != null) {
            try {
                PackageManager pm = getPackageManager();
                Intent i = pm.getLeanbackLaunchIntentForPackage(nowLastPkg);
                if (i == null) i = pm.getLaunchIntentForPackage(nowLastPkg);
                if (i != null) {
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                    return;
                }
            } catch (Exception ignored) { }
        }
        showAllAppsDialog();
    }

    /** Uses the session's own controls when we have them, else a system media key (works without any permission). */
    private void mediaCommand(int keyCode) {
        if (nowIdle && nowController == null) {
            if (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) openLastMediaApp();
            return; // Prev / Next do nothing while idle
        }
        try {
            MediaController c = nowController;
            if (c != null) {
                MediaController.TransportControls tc = c.getTransportControls();
                if (keyCode == KeyEvent.KEYCODE_MEDIA_NEXT) {
                    tc.skipToNext();
                } else if (keyCode == KeyEvent.KEYCODE_MEDIA_PREVIOUS) {
                    tc.skipToPrevious();
                } else {
                    PlaybackState ps = c.getPlaybackState();
                    if (ps != null && ps.getState() == PlaybackState.STATE_PLAYING) tc.pause();
                    else tc.play();
                }
            } else {
                AudioManager au = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
                if (au != null) {
                    au.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, keyCode));
                    au.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, keyCode));
                }
            }
        } catch (Throwable ignored) { }
        nowKey = ""; // force the card to redraw with the new state
        handler.postDelayed(this::refreshNowPlaying, 450L);
    }

    // =====================================================================================
    // Misc
    // =====================================================================================

    private void cleanRam() {
        final List<AppMeta> snapshot = new ArrayList<>(allAppsMeta);
        // Never cut off background music: keep whatever is playing, plus all music apps while audio is on.
        final Set<String> keep = new HashSet<>();
        if (nowPkg != null) keep.add(nowPkg);
        try {
            AudioManager au = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            if (au != null && au.isMusicActive()) keep.addAll(MUSIC_PKGS);
        } catch (Throwable ignored) { }
        new Thread(() -> {
            try {
                ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
                if (am != null) {
                    String self = getPackageName();
                    for (AppMeta e : snapshot) {
                        if (!self.equals(e.pkg) && !keep.contains(e.pkg)) {
                            try { am.killBackgroundProcesses(e.pkg); } catch (Exception ignored) { }
                        }
                    }
                    String[] extras = {
                            "com.android.vending",
                            "com.android.settings",
                            "com.cultraview.setting",
                            "com.android.permissioncontroller",
                            "com.google.android.gms",
                            "com.google.android.gsf",
                            "com.eshare.receiver.tv",
                            "com.android.providers.tv"
                    };
                    for (String ep : extras) {
                        try { am.killBackgroundProcesses(ep); } catch (Exception ignored) { }
                    }
                }
            } catch (Exception ignored) { }
            handler.postDelayed(() -> {
                if (statsView != null) {
                    statsView.refreshStats();
                    toast("RAM boosted \u2022 " + statsView.getRamFreeMb() + " MB free");
                }
            }, 450L);
        }, "lite-clean").start();
    }

    /** Opens the TV's sleek native floating Bluetooth panel (matching Wi-Fi), falling back if absent. */
    private void openBluetoothSettings() {
        try {
            Intent tvBt = new Intent("android.settings.Bluetooth_SETTINGS")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(tvBt);
        } catch (Exception e) {
            openSettingsAction(Settings.ACTION_BLUETOOTH_SETTINGS);
        }
    }

    private void openSettingsAction(String action) {
        try {
            startActivity(new Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Exception ignored) { }
        }
    }

    private String lastClockText = "";

    private void updateClockAndGreeting() {
        Calendar cal = Calendar.getInstance();
        Date now = cal.getTime();
        String clock = new SimpleDateFormat("HH:mm", Locale.getDefault()).format(now);
        String key = clock + "|" + weatherCode + "|" + weatherText;
        if (key.equals(lastClockText)) return;
        lastClockText = key;

        int hr = cal.get(Calendar.HOUR_OF_DAY);
        String part;
        int timeIcon;
        if (hr >= 5 && hr < 12) {
            part = "Good morning";
            timeIcon = R.drawable.ic_time_morning;
        } else if (hr >= 12 && hr < 17) {
            part = "Good afternoon";
            timeIcon = R.drawable.ic_time_afternoon;
        } else if (hr >= 17 && hr < 20) {
            part = "Good evening";
            timeIcon = R.drawable.ic_time_evening;
        } else if (hr >= 20) {
            part = "Good evening";
            timeIcon = R.drawable.ic_time_night;
        } else {
            part = "Good night";
            timeIcon = R.drawable.ic_time_night;
        }
        if (greetingIconView != null) greetingIconView.setImageResource(timeIcon);
        greetingView.setText(part + ", " + prefs.getString(KEY_USER_NAME, "Bajee"));
        clockView.setText(clock);

        String date = new SimpleDateFormat("EEEE, d MMMM", Locale.getDefault()).format(now);
        dateView.setText(date);

        String city = prefs.getString(KEY_CITY, "Kutus");
        if (weatherText.isEmpty()) {
            weatherIconView.setVisibility(View.GONE);
            weatherView.setText(city);
        } else {
            weatherIconView.setVisibility(View.VISIBLE);
            weatherIconView.setImageResource(weatherIconRes(weatherCode >= 0 ? weatherCode : 2, hr));
            weatherView.setText(weatherText + "  \u00B7  " + city);
        }
    }

    private static String safeLabel(ResolveInfo ri, PackageManager pm) {
        try {
            CharSequence cs = ri.loadLabel(pm);
            if (cs != null && cs.length() > 0) return cs.toString();
        } catch (Exception ignored) { }
        return ri.activityInfo != null ? ri.activityInfo.packageName : "App";
    }

    private Set<String> getStringSet(String key) {
        Set<String> s = prefs.getStringSet(key, null);
        return s != null ? new HashSet<>(s) : new HashSet<>();
    }

    private List<String> getOrderedList(String key) {
        String raw = prefs.getString(key, "");
        List<String> out = new ArrayList<>();
        if (raw != null) for (String s : raw.split(",")) if (!s.trim().isEmpty()) out.add(s.trim());
        return out;
    }

    private void saveOrderedList(String key, List<String> list) {
        prefs.edit().putString(key, TextUtils.join(",", list)).apply();
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    private void softShadow(TextView tv) {
        tv.setShadowLayer(dp(6), 0, dp(1), Color.parseColor("#A6000000"));
    }

    private void strongShadow(TextView tv) {
        tv.setShadowLayer(dp(10), 0, dp(2), Color.parseColor("#D9000000"));
    }

    /** Single-layer hardware-friendly frosted glass rect (half the GPU passes of LayerDrawable). */
    private Drawable fastGlassRect(int radiusDp, int baseColor, int borderColor) {
        GradientDrawable d = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.parseColor("#CC1B2336"), baseColor});
        d.setCornerRadius(dp(radiusDp));
        d.setStroke(dp(1), borderColor);
        return d;
    }

    /** Single-layer hardware-friendly frosted glass oval (half the GPU passes of LayerDrawable). */
    private Drawable fastGlassOval(int baseColor, int borderColor) {
        GradientDrawable d = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.parseColor("#CC1D263B"), baseColor});
        d.setShape(GradientDrawable.OVAL);
        d.setStroke(dp(1), borderColor);
        return d;
    }

    private GradientDrawable roundRect(int fill, int radiusDp, int strokeDp, int strokeColor) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radiusDp));
        if (strokeDp > 0) d.setStroke(dp(strokeDp), strokeColor);
        return d;
    }

    private GradientDrawable pill(int fill, int strokeDp, int strokeColor) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(fill);
        if (strokeDp > 0) d.setStroke(dp(strokeDp), strokeColor);
        return d;
    }

    private static FrameLayout.LayoutParams matchParent() {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private static LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int v) {
        return Math.round(v * density);
    }

    private void hideSystemBars() {
        Window w = getWindow();
        if (w == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController c = w.getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            hideSystemBarsLegacy(w);
        }
    }

    @SuppressWarnings("deprecation")
    private void hideSystemBarsLegacy(Window w) {
        w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }
}
