package com.vidbox.tv;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.ComponentCallbacks2;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.SslErrorHandler;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

public class MainActivity extends Activity {

    private static final String PREFS_NAME = "vidbox_tv_prefs";
    private static final String KEY_SITE_URL = "site_url";
    private static final String KEY_RESOLVED_ORIGIN = "resolved_origin";
    private static final String KEY_PRELOADED_UI = "preloaded_ui";
    private static final String KEY_AD_BLOCK = "ad_block";
    private static final String TVUI_URL = "file:///android_asset/tvui.html";
    private static final String KEY_VB_ENABLED = "vb_enabled";
    private static final String KEY_VB_BUFFER = "vb_buffer";
    private static final String KEY_VB_MAX_BYTES = "vb_max_bytes";
    private static final String KEY_VB_BACK_BUFFER = "vb_back_buffer";
    private static final String KEY_VB_CAP = "vb_cap";
    private static final String KEY_VB_HUD = "vb_hud";
    private static final String KEY_VB_START_LOW = "vb_start_low";

    private static final long BACK_LONG_PRESS_MS = 520L;
    private static final long DOUBLE_BACK_EXIT_MS = 2200L;
    private static final long CURSOR_IDLE_HIDE_MS = 4000L;
    private static final long CRASH_WINDOW_MS = 15000L;
    private static final long DPAD_REPEAT_THROTTLE_MS = 95L;
    private static final long SPLASH_MAX_MS = 3800L;
    private static final int MAX_CRASHES_IN_WINDOW = 3;
    private static final int MAX_HTML_INJECT_BYTES = 1500000;

    private static final Pattern HEAD_TAG_PATTERN =
            Pattern.compile("<head(?:\\s[^>]*)?>", Pattern.CASE_INSENSITIVE);
    private static final Pattern HTML_TAG_PATTERN =
            Pattern.compile("<html(?:\\s[^>]*)?>", Pattern.CASE_INSENSITIVE);
    private static final Pattern NON_HTML_EXT_PATTERN =
            Pattern.compile(".*\\.(?:mp4|m3u8|ts|m4s|m4a|mp3|webm|mkv|avi|mov|jpg|jpeg|png|webp|gif|svg|ico|woff|woff2|ttf|otf|css|js|mjs|json|xml|vtt|srt)(?:\\?.*)?$",
                    Pattern.CASE_INSENSITIVE);

    // Track renderer crashes across Activity.recreate() to avoid infinite crash loops
    private static long crashWindowStart = 0L;
    private static int crashCountInWindow = 0;

    // Streaming ad, popunder, tracker, and heavy chat-widget domains (saves RAM & CPU on 1 GB TV)
    private static final Set<String> AD_HOSTS = new HashSet<>(Arrays.asList(
            "doubleclick.net",
            "googlesyndication.com",
            "googleadservices.com",
            "adservice.google.com",
            "google-analytics.com",
            "googletagmanager.com",
            "clarity.ms",
            "hotjar.com",
            "sentry.io",
            "cloudflareinsights.com",
            "connect.facebook.net",
            "facebook.net",
            "crisp.chat",
            "tidio.co",
            "tawk.to",
            "intercom.io",
            "intercomcdn.com",
            "popads.net",
            "popcash.net",
            "propellerads.com",
            "propellerclick.com",
            "onclickads.net",
            "monetag.com",
            "adsterra.com",
            "adcash.com",
            "highperformanceformat.com",
            "effectivegatecpm.com",
            "profitablegatecpm.com",
            "profitableratecpm.com",
            "topcreativeformat.com",
            "exoclick.com",
            "exosrv.com",
            "juicyads.com",
            "trafficjunky.net",
            "hilltopads.net",
            "clickadu.com",
            "adskeeper.com",
            "mgid.com",
            "taboola.com",
            "outbrain.com",
            "revcontent.com",
            "adnxs.com",
            "criteo.com",
            "pubmatic.com",
            "rubiconproject.com",
            "amazon-adsystem.com",
            "histats.com",
            "acscdn.com",
            "dtscout.com",
            "onclkds.com",
            "pushame.com",
            "tsyndicate.com",
            "a-ads.com",
            "admaven.com",
            "ad-maven.com",
            "bidgear.com",
            "galaksion.com",
            "richpush.co",
            "evadav.com",
            "pushub.net",
            "onclickalgo.com",
            "onclickperformance.com",
            "alwingulla.com",
            "glizauvo.net",
            "dolohen.com",
            "whos.amung.us",
            "mc.yandex.ru",
            "syndication.realsrv.com",
            "realsrv.com",
            "trafficstars.com"
    ));

    private static final int[] QUALITY_STEPS = new int[]{720, 1080, 0, 480, 360};
    private static final DecelerateInterpolator EASE_OUT = new DecelerateInterpolator(2.0f);

    private final Handler handler = new Handler(Looper.getMainLooper());

    private SharedPreferences prefs;
    private String currentSiteUrl;
    private String resolvedOrigin;
    private boolean preloadedUiEnabled = true;
    private boolean adBlockEnabled = true;
    private volatile boolean catalogRefreshing = false;

    // VidBoost TV settings (RAM-aware defaults)
    private boolean lowRamDevice = true;
    private boolean vbEnabled = true;
    private int vbBufferSec = 60;
    private int vbMaxBytes = 50000000;
    private int vbBackBufferSec = 20;
    private int vbCapHeight = 720;
    private boolean vbHud = true;
    private boolean vbStartLow = false;

    private String desktopUserAgent;
    private String spatialNavJs;
    private String vidBoostJs;
    private boolean scriptsInjectedForPage = false;

    private FrameLayout rootLayout;
    private WebView webView;
    private FrameLayout customViewContainer;
    private ProgressBar progressBar;
    private LinearLayout splashOverlay;
    private boolean splashDismissed = false;
    private LinearLayout errorOverlay;
    private TextView errorMessageView;
    private CursorOverlayView cursorView;
    private TextView modeBadge;

    // Apple TV-style Control Center side drawer
    private FrameLayout menuBackdrop;
    private LinearLayout menuDrawer;
    private TextView menuStatusLine;
    private TextView badgeNavMode;
    private TextView badgeHomeUi;
    private TextView badgeBuffer;
    private TextView badgeQuality;
    private TextView badgeHud;
    private TextView badgeFastStart;
    private TextView badgeAdBlock;
    private TextView badgeMirror;
    private View firstMenuRow;
    private boolean menuOpen = false;

    private WebChromeClient webChromeClient;
    private View customView;
    private WebChromeClient.CustomViewCallback customViewCallback;
    private volatile boolean cinemaFullscreen = false;

    // Virtual mouse cursor mode state
    private boolean cursorMode = false;
    private float cursorX = -1f;
    private float cursorY = -1f;
    private boolean cursorVisible = true;
    private float density = 1f;

    // Key timing
    private boolean backLongPressTriggered = false;
    private long lastBackExitPressMs = 0L;
    private long lastBlockedToastMs = 0L;
    private long lastDpadRepeatMs = 0L;

    private final Runnable backLongPressRunnable = new Runnable() {
        @Override
        public void run() {
            backLongPressTriggered = true;
            if (menuOpen) closeTvMenu();
            else openTvMenu();
        }
    };

    private final Runnable hideBadgeRunnable = new Runnable() {
        @Override
        public void run() {
            if (modeBadge != null && modeBadge.getVisibility() == View.VISIBLE) {
                modeBadge.animate().alpha(0f).setDuration(200L)
                        .withEndAction(() -> modeBadge.setVisibility(View.GONE)).start();
            }
        }
    };

    private final Runnable fadeCursorRunnable = new Runnable() {
        @Override
        public void run() {
            if (cursorMode && customView != null) {
                cursorVisible = false;
                if (cursorView != null) cursorView.invalidate();
            }
        }
    };

    private final Runnable splashFailsafeRunnable = new Runnable() {
        @Override
        public void run() {
            dismissSplash();
        }
    };

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        density = getResources().getDisplayMetrics().density;
        lowRamDevice = detectLowRamDevice();
        loadPreferences();

        Window w = getWindow();
        w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        desktopUserAgent = buildDesktopUserAgent();
        spatialNavJs = readAsset("spatialnav.js");
        vidBoostJs = readAsset("vidboost.js");

        buildUi();
        hideSystemBars();
        configureWebView();

        handler.postDelayed(splashFailsafeRunnable, SPLASH_MAX_MS);
        webView.loadUrl(preloadedUiEnabled ? TVUI_URL : currentSiteUrl);
        webView.requestFocus();
    }

    private boolean detectLowRamDevice() {
        try {
            ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                return mi.totalMem <= 1600L * 1024L * 1024L || am.isLowRamDevice();
            }
        } catch (Exception ignored) { }
        return true;
    }

    private String getRamStatusText() {
        try {
            ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                long freeMb = mi.availMem / (1024L * 1024L);
                long totalMb = mi.totalMem / (1024L * 1024L);
                return "Free RAM: " + freeMb + " / " + totalMb + " MB";
            }
        } catch (Exception ignored) { }
        return lowRamDevice ? "Low-RAM TV Mode" : "TV Mode";
    }

    private void loadPreferences() {
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        currentSiteUrl = prefs.getString(KEY_SITE_URL, BuildConfig.SITE_URL);
        resolvedOrigin = prefs.getString(KEY_RESOLVED_ORIGIN, originOf(currentSiteUrl));
        preloadedUiEnabled = prefs.getBoolean(KEY_PRELOADED_UI, true);
        adBlockEnabled = prefs.getBoolean(KEY_AD_BLOCK, true);

        int defBuf = lowRamDevice ? 60 : 90;
        int defMaxBytes = lowRamDevice ? 50000000 : 85000000;
        int defBack = lowRamDevice ? 20 : 35;
        int defCap = lowRamDevice ? 720 : 0;

        vbEnabled = prefs.getBoolean(KEY_VB_ENABLED, true);
        vbBufferSec = prefs.getInt(KEY_VB_BUFFER, defBuf);
        vbMaxBytes = prefs.getInt(KEY_VB_MAX_BYTES, defMaxBytes);
        vbBackBufferSec = prefs.getInt(KEY_VB_BACK_BUFFER, defBack);
        vbCapHeight = prefs.getInt(KEY_VB_CAP, defCap);
        vbHud = prefs.getBoolean(KEY_VB_HUD, true);
        vbStartLow = prefs.getBoolean(KEY_VB_START_LOW, false);
    }

    private void saveVidBoostPrefs() {
        prefs.edit()
                .putBoolean(KEY_VB_ENABLED, vbEnabled)
                .putInt(KEY_VB_BUFFER, vbBufferSec)
                .putInt(KEY_VB_MAX_BYTES, vbMaxBytes)
                .putInt(KEY_VB_BACK_BUFFER, vbBackBufferSec)
                .putInt(KEY_VB_CAP, vbCapHeight)
                .putBoolean(KEY_VB_HUD, vbHud)
                .putBoolean(KEY_VB_START_LOW, vbStartLow)
                .apply();
    }

    private String buildVidBoostConfigJson() {
        return "{\"enabled\":" + vbEnabled
                + ",\"buffer\":" + vbBufferSec
                + ",\"maxBytes\":" + vbMaxBytes
                + ",\"backBuffer\":" + vbBackBufferSec
                + ",\"cap\":" + vbCapHeight
                + ",\"hud\":" + vbHud
                + ",\"startLow\":" + vbStartLow
                + "}";
    }

    private void pushVidBoostConfigLive() {
        if (webView == null) return;
        String json = buildVidBoostConfigJson();
        webView.evaluateJavascript(
                "window.__vidboostCfg=" + json + ";window.__vidboostApi && window.__vidboostApi.update(" + json + ");",
                null);
    }

    private GradientDrawable roundRect(int fillColor, int radiusDp, int strokeWidthDp, int strokeColor) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadius(dp(radiusDp));
        if (strokeWidthDp > 0) d.setStroke(dp(strokeWidthDp), strokeColor);
        return d;
    }

    private void buildUi() {
        rootLayout = new FrameLayout(this);
        rootLayout.setBackgroundColor(Color.parseColor("#070B12"));

        // 1. Main WebView (hardware-accelerated, clean no-scrollbar cinema viewport)
        webView = new WebView(this);
        webView.setBackgroundColor(Color.parseColor("#070B12"));
        webView.setFocusable(true);
        webView.setFocusableInTouchMode(true);
        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        webView.setVerticalScrollBarEnabled(false);
        webView.setHorizontalScrollBarEnabled(false);
        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        rootLayout.addView(webView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 2. Fullscreen video container
        customViewContainer = new FrameLayout(this);
        customViewContainer.setBackgroundColor(Color.BLACK);
        customViewContainer.setVisibility(View.GONE);
        rootLayout.addView(customViewContainer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 3. Sleek slim cyan top progress bar
        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        ClipDrawable progressClip = new ClipDrawable(
                new ColorDrawable(Color.parseColor("#00E5FF")), Gravity.START, ClipDrawable.HORIZONTAL);
        LayerDrawable layers = new LayerDrawable(new android.graphics.drawable.Drawable[]{
                new ColorDrawable(Color.TRANSPARENT), progressClip
        });
        layers.setId(0, android.R.id.background);
        layers.setId(1, android.R.id.progress);
        progressBar.setProgressDrawable(layers);
        progressBar.setVisibility(View.GONE);
        rootLayout.addView(progressBar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(3), Gravity.TOP));

        // 4. Sleek startup splash overlay (cross-fades out smoothly once first content paints)
        splashOverlay = new LinearLayout(this);
        splashOverlay.setOrientation(LinearLayout.VERTICAL);
        splashOverlay.setGravity(Gravity.CENTER);
        splashOverlay.setBackgroundColor(Color.parseColor("#070B12"));

        TextView splashBrand = new TextView(this);
        splashBrand.setText("VIDBOX TV");
        splashBrand.setTypeface(Typeface.DEFAULT_BOLD);
        splashBrand.setTextColor(Color.WHITE);
        splashBrand.setTextSize(34f);
        splashBrand.setLetterSpacing(0.14f);
        splashBrand.setGravity(Gravity.CENTER);
        splashOverlay.addView(splashBrand, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        View accentLine = new View(this);
        accentLine.setBackground(roundRect(Color.parseColor("#00E5FF"), 4, 0, 0));
        LinearLayout.LayoutParams lineLp = new LinearLayout.LayoutParams(dp(92), dp(4));
        lineLp.topMargin = dp(10);
        lineLp.bottomMargin = dp(14);
        splashOverlay.addView(accentLine, lineLp);

        TextView splashSub = new TextView(this);
        splashSub.setText("VidBoost TV  \u2022  Hold Back for Menu");
        splashSub.setTextColor(Color.parseColor("#8CA3C4"));
        splashSub.setTextSize(14f);
        splashSub.setGravity(Gravity.CENTER);
        splashOverlay.addView(splashSub, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        rootLayout.addView(splashOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 5. Error / Offline fallback overlay
        errorOverlay = new LinearLayout(this);
        errorOverlay.setOrientation(LinearLayout.VERTICAL);
        errorOverlay.setGravity(Gravity.CENTER);
        errorOverlay.setBackgroundColor(Color.parseColor("#070B12"));
        errorOverlay.setPadding(dp(48), dp(32), dp(48), dp(32));
        errorOverlay.setVisibility(View.GONE);

        TextView titleView = new TextView(this);
        titleView.setText("VIDBOX TV");
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        titleView.setTextColor(Color.parseColor("#00E5FF"));
        titleView.setTextSize(28f);
        titleView.setGravity(Gravity.CENTER);
        errorOverlay.addView(titleView);

        errorMessageView = new TextView(this);
        errorMessageView.setTextColor(Color.parseColor("#DCE6F5"));
        errorMessageView.setTextSize(17f);
        errorMessageView.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams msgLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        msgLp.topMargin = dp(16);
        msgLp.bottomMargin = dp(28);
        errorOverlay.addView(errorMessageView, msgLp);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER);

        Button retryBtn = makeTvPillButton("Retry", v -> {
            hideErrorOverlay();
            webView.loadUrl(currentSiteUrl);
        });
        Button mirrorBtn = makeTvPillButton("Switch Mirror", v -> showMirrorDialog());

        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        btnLp.leftMargin = dp(12);
        btnLp.rightMargin = dp(12);
        btnRow.addView(retryBtn, btnLp);
        btnRow.addView(mirrorBtn, btnLp);
        errorOverlay.addView(btnRow);

        rootLayout.addView(errorOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 6. Floating frosted-style status pill (top-right)
        modeBadge = new TextView(this);
        modeBadge.setBackground(roundRect(Color.parseColor("#E60D1726"), 20, 1, Color.parseColor("#5500E5FF")));
        modeBadge.setTextColor(Color.parseColor("#E8F8FF"));
        modeBadge.setTextSize(13.5f);
        modeBadge.setPadding(dp(18), dp(8), dp(18), dp(8));
        modeBadge.setVisibility(View.GONE);
        FrameLayout.LayoutParams badgeLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        badgeLp.topMargin = dp(18);
        badgeLp.rightMargin = dp(22);
        rootLayout.addView(modeBadge, badgeLp);

        // 7. Apple TV-style Control Center Side Drawer (zero-dependency, 60fps slide-in)
        buildControlCenterDrawer();

        // 8. Virtual Mouse Cursor overlay (always top-most)
        cursorView = new CursorOverlayView(this);
        cursorView.setFocusable(false);
        cursorView.setClickable(false);
        rootLayout.addView(cursorView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        setContentView(rootLayout);
    }

    private void buildControlCenterDrawer() {
        menuBackdrop = new FrameLayout(this);
        menuBackdrop.setBackgroundColor(Color.parseColor("#99000000"));
        menuBackdrop.setVisibility(View.GONE);
        menuBackdrop.setAlpha(0f);

        menuDrawer = new LinearLayout(this);
        menuDrawer.setOrientation(LinearLayout.VERTICAL);
        menuDrawer.setBackground(roundRect(Color.parseColor("#F50D1422"), 20, 1, Color.parseColor("#334D6E")));
        menuDrawer.setPadding(dp(22), dp(22), dp(22), dp(20));

        // Header
        TextView hdr = new TextView(this);
        hdr.setText("Vidbox TV");
        hdr.setTypeface(Typeface.DEFAULT_BOLD);
        hdr.setTextColor(Color.WHITE);
        hdr.setTextSize(22f);
        menuDrawer.addView(hdr);

        menuStatusLine = new TextView(this);
        menuStatusLine.setTextColor(Color.parseColor("#7FA3CC"));
        menuStatusLine.setTextSize(12.5f);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stLp.topMargin = dp(4);
        stLp.bottomMargin = dp(16);
        menuDrawer.addView(menuStatusLine, stLp);

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Setting rows (1-click instant feedback!)
        badgeNavMode = makePillBadge();
        firstMenuRow = makeDrawerRow("Navigation Mode", badgeNavMode, v -> {
            setCursorMode(!cursorMode);
            refreshMenuBadges();
            closeTvMenu();
        });
        list.addView(firstMenuRow);

        badgeHomeUi = makePillBadge();
        list.addView(makeDrawerRow("Home UI Mode", badgeHomeUi, v -> {
            preloadedUiEnabled = !preloadedUiEnabled;
            prefs.edit().putBoolean(KEY_PRELOADED_UI, preloadedUiEnabled).apply();
            refreshMenuBadges();
            closeTvMenu();
            webView.loadUrl(preloadedUiEnabled ? TVUI_URL : currentSiteUrl);
            showModeBadge(preloadedUiEnabled ? "Preloaded Instant UI" : "Full Web Mode");
        }));

        badgeBuffer = makePillBadge();
        list.addView(makeDrawerRow("VidBoost Buffer", badgeBuffer, v -> {
            cycleBufferPreset();
            refreshMenuBadges();
        }));

        badgeQuality = makePillBadge();
        list.addView(makeDrawerRow("Max Quality (Live)", badgeQuality, v -> {
            cycleQualityCap();
            refreshMenuBadges();
        }));

        badgeHud = makePillBadge();
        list.addView(makeDrawerRow("On-Video Buffer HUD", badgeHud, v -> {
            vbHud = !vbHud;
            saveVidBoostPrefs();
            pushVidBoostConfigLive();
            refreshMenuBadges();
            showModeBadge("Buffer HUD: " + (vbHud ? "ON" : "OFF"));
        }));

        badgeFastStart = makePillBadge();
        list.addView(makeDrawerRow("Fast Start", badgeFastStart, v -> {
            vbStartLow = !vbStartLow;
            saveVidBoostPrefs();
            pushVidBoostConfigLive();
            refreshMenuBadges();
            showModeBadge("Fast Start: " + (vbStartLow ? "ON" : "OFF"));
        }));

        badgeAdBlock = makePillBadge();
        list.addView(makeDrawerRow("Ad & Redirect Blocker", badgeAdBlock, v -> {
            adBlockEnabled = !adBlockEnabled;
            prefs.edit().putBoolean(KEY_AD_BLOCK, adBlockEnabled).apply();
            refreshMenuBadges();
            showModeBadge("Ad Blocker: " + (adBlockEnabled ? "ON" : "OFF"));
        }));

        badgeMirror = makePillBadge();
        list.addView(makeDrawerRow("Mirror Domain", badgeMirror, v -> {
            closeTvMenu();
            showMirrorDialog();
        }));

        // Bottom quick actions row (Reload / Home / Exit)
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams actLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actLp.topMargin = dp(12);

        Button bReload = makeCompactDrawerBtn("Reload", v -> {
            closeTvMenu();
            hideErrorOverlay();
            if (isShowingPreloadedUi()) triggerCatalogRefresh();
            else webView.reload();
        });
        Button bHome = makeCompactDrawerBtn("Home", v -> {
            closeTvMenu();
            hideErrorOverlay();
            webView.loadUrl(preloadedUiEnabled ? TVUI_URL : currentSiteUrl);
        });
        Button bExit = makeCompactDrawerBtn("Exit", v -> finish());

        LinearLayout.LayoutParams qLp = new LinearLayout.LayoutParams(0, dp(42), 1f);
        qLp.leftMargin = dp(4);
        qLp.rightMargin = dp(4);
        actions.addView(bReload, qLp);
        actions.addView(bHome, qLp);
        actions.addView(bExit, qLp);
        list.addView(actions, actLp);

        menuDrawer.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        FrameLayout.LayoutParams drawerLp = new FrameLayout.LayoutParams(
                dp(360), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END);
        drawerLp.topMargin = dp(20);
        drawerLp.bottomMargin = dp(20);
        drawerLp.rightMargin = dp(20);
        menuBackdrop.addView(menuDrawer, drawerLp);

        rootLayout.addView(menuBackdrop, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private TextView makePillBadge() {
        TextView tv = new TextView(this);
        tv.setTextSize(12.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(dp(10), dp(4), dp(10), dp(4));
        return tv;
    }

    private LinearLayout makeDrawerRow(String title, TextView badge, View.OnClickListener onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(12), dp(14), dp(12));
        row.setFocusable(true);
        row.setClickable(true);
        row.setBackground(roundRect(Color.parseColor("#141E30"), 12, 1, Color.parseColor("#1F2F48")));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        row.setLayoutParams(lp);

        TextView label = new TextView(this);
        label.setText(title);
        label.setTextColor(Color.parseColor("#E6EFFA"));
        label.setTextSize(14.5f);
        row.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(badge);

        row.setOnFocusChangeListener((v, hasFocus) -> {
            v.setBackground(hasFocus
                    ? roundRect(Color.parseColor("#1D3452"), 12, 2, Color.parseColor("#00E5FF"))
                    : roundRect(Color.parseColor("#141E30"), 12, 1, Color.parseColor("#1F2F48")));
            v.animate().scaleX(hasFocus ? 1.03f : 1f).scaleY(hasFocus ? 1.03f : 1f)
                    .setDuration(105L).setInterpolator(EASE_OUT).start();
        });
        row.setOnClickListener(onClick);
        return row;
    }

    private Button makeCompactDrawerBtn(String text, View.OnClickListener onClick) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(13.5f);
        b.setTextColor(Color.WHITE);
        b.setFocusable(true);
        b.setBackground(roundRect(Color.parseColor("#19263B"), 10, 1, Color.parseColor("#2A3F5F")));
        b.setOnFocusChangeListener((v, hasFocus) -> {
            v.setBackground(hasFocus
                    ? roundRect(Color.parseColor("#00A8C6"), 10, 2, Color.WHITE)
                    : roundRect(Color.parseColor("#19263B"), 10, 1, Color.parseColor("#2A3F5F")));
            v.animate().scaleX(hasFocus ? 1.04f : 1f).scaleY(hasFocus ? 1.04f : 1f)
                    .setDuration(100L).setInterpolator(EASE_OUT).start();
        });
        b.setOnClickListener(onClick);
        return b;
    }

    private Button makeTvPillButton(String label, View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(16f);
        b.setTextColor(Color.WHITE);
        b.setBackground(roundRect(Color.parseColor("#182840"), 12, 1, Color.parseColor("#2A4166")));
        b.setPadding(dp(28), dp(12), dp(28), dp(12));
        b.setFocusable(true);
        b.setOnFocusChangeListener((v, hasFocus) -> {
            v.setBackground(hasFocus
                    ? roundRect(Color.parseColor("#00A8C6"), 12, 2, Color.WHITE)
                    : roundRect(Color.parseColor("#182840"), 12, 1, Color.parseColor("#2A4166")));
            v.animate().scaleX(hasFocus ? 1.05f : 1f).scaleY(hasFocus ? 1.05f : 1f)
                    .setDuration(110L).setInterpolator(EASE_OUT).start();
        });
        b.setOnClickListener(listener);
        return b;
    }

    private void styleBadge(TextView tv, String text, boolean active) {
        tv.setText(text);
        tv.setTextColor(active ? Color.parseColor("#07131E") : Color.parseColor("#B4C6DF"));
        tv.setBackground(roundRect(
                active ? Color.parseColor("#00E5FF") : Color.parseColor("#24344D"),
                8, 0, 0));
    }

    private void refreshMenuBadges() {
        if (menuStatusLine != null) {
            menuStatusLine.setText(getRamStatusText() + "  •  " + hostOf(currentSiteUrl));
        }
        styleBadge(badgeNavMode, cursorMode ? "CURSOR" : "D-PAD", cursorMode);
        styleBadge(badgeHomeUi, preloadedUiEnabled ? "INSTANT" : "FULL WEB", preloadedUiEnabled);
        styleBadge(badgeBuffer, vbEnabled ? (vbBufferSec + "s / " + (vbMaxBytes / 1000000) + "MB") : "OFF", vbEnabled);
        styleBadge(badgeQuality, vbCapHeight > 0 ? (vbCapHeight + "p") : "AUTO", vbCapHeight > 0);
        styleBadge(badgeHud, vbHud ? "ON" : "OFF", vbHud);
        styleBadge(badgeFastStart, vbStartLow ? "ON" : "OFF", vbStartLow);
        styleBadge(badgeAdBlock, adBlockEnabled ? "ON" : "OFF", adBlockEnabled);
        styleBadge(badgeMirror, hostOf(currentSiteUrl), false);
    }

    private void openTvMenu() {
        if (menuOpen) return;
        menuOpen = true;
        refreshMenuBadges();
        menuBackdrop.setVisibility(View.VISIBLE);
        menuBackdrop.setAlpha(0f);
        menuDrawer.setTranslationX(dp(380));
        menuBackdrop.animate().alpha(1f).setDuration(190L).setInterpolator(EASE_OUT).start();
        menuDrawer.animate().translationX(0f).setDuration(220L).setInterpolator(EASE_OUT)
                .withEndAction(() -> {
                    if (firstMenuRow != null) firstMenuRow.requestFocus();
                }).start();
    }

    private void closeTvMenu() {
        if (!menuOpen) return;
        menuOpen = false;
        menuBackdrop.animate().alpha(0f).setDuration(170L).setInterpolator(EASE_OUT).start();
        menuDrawer.animate().translationX(dp(380)).setDuration(180L).setInterpolator(EASE_OUT)
                .withEndAction(() -> {
                    menuBackdrop.setVisibility(View.GONE);
                    if (customView != null) customViewContainer.requestFocus();
                    else if (errorOverlay.getVisibility() == View.VISIBLE) errorOverlay.requestFocus();
                    else if (webView != null) webView.requestFocus();
                    hideSystemBars();
                }).start();
    }

    private void cycleBufferPreset() {
        if (!vbEnabled) {
            vbEnabled = true; vbBufferSec = 30; vbMaxBytes = 30000000; vbBackBufferSec = 12;
        } else if (vbBufferSec <= 30) {
            vbBufferSec = 60; vbMaxBytes = 50000000; vbBackBufferSec = 20;
        } else if (vbBufferSec <= 60) {
            vbBufferSec = 90; vbMaxBytes = 65000000; vbBackBufferSec = 25;
        } else if (vbBufferSec <= 90) {
            vbBufferSec = 120; vbMaxBytes = 80000000; vbBackBufferSec = 30;
        } else {
            vbEnabled = false;
        }
        saveVidBoostPrefs();
        pushVidBoostConfigLive();
        showModeBadge("Buffer: " + (vbEnabled ? (vbBufferSec + "s / " + (vbMaxBytes / 1000000) + " MB") : "OFF"));
    }

    private void cycleQualityCap() {
        int nextIdx = 0;
        for (int i = 0; i < QUALITY_STEPS.length; i++) {
            if (QUALITY_STEPS[i] == vbCapHeight) {
                nextIdx = (i + 1) % QUALITY_STEPS.length;
                break;
            }
        }
        vbCapHeight = QUALITY_STEPS[nextIdx];
        saveVidBoostPrefs();
        pushVidBoostConfigLive();
        showModeBadge("Max Quality: " + (vbCapHeight > 0 ? (vbCapHeight + "p") : "Auto"));
    }

    private void dismissSplash() {
        if (splashDismissed || splashOverlay == null) return;
        splashDismissed = true;
        handler.removeCallbacks(splashFailsafeRunnable);
        splashOverlay.animate().alpha(0f).setDuration(240L).setInterpolator(EASE_OUT)
                .withEndAction(() -> splashOverlay.setVisibility(View.GONE)).start();
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void configureWebView() {
        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        s.setUserAgentString(desktopUserAgent);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setSupportMultipleWindows(true);
        s.setJavaScriptCanOpenWindowsAutomatically(false);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            s.setOffscreenPreRaster(false); // conserve GPU texture RAM on 1 GB Mali-450 TV
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            s.setSafeBrowsingEnabled(false); // avoid SafeBrowsing background IPC overhead on personal TV
            webView.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false);
        }

        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true);
        webView.addJavascriptInterface(new VidboxBridge(), "VidboxBridge");

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                scriptsInjectedForPage = false;
                cinemaFullscreen = false;
                hideErrorOverlay();
                progressBar.setProgress(12);
                progressBar.setVisibility(View.VISIBLE);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                progressBar.setVisibility(View.GONE);
                dismissSplash();
                if (!TVUI_URL.equals(url)) {
                    injectMainFrameScripts();
                }
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                return handleNavigation(req.getUrl(), req.isForMainFrame());
            }

            @SuppressWarnings("deprecation")
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return handleNavigation(Uri.parse(url), true);
            }

            @Override
            public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
                super.doUpdateVisitedHistory(view, url, isReload);
                if (url != null && !TVUI_URL.equals(url)) {
                    injectMainFrameScripts();
                }
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                if (req == null || req.getUrl() == null) return null;
                String host = req.getUrl().getHost();
                String path = req.getUrl().getPath();

                if (adBlockEnabled && isAdHost(host)) {
                    return emptyResponse();
                }

                // Block Vidbox's Workbox PWA service worker (causes QuotaExceededError spam on 1 GB TV)
                if (path != null && (path.endsWith("/sw.js") || path.contains("workbox-"))) {
                    return emptyResponse();
                }

                // Block auto-embedded YouTube background trailer iframes on /movie/ detail pages
                // (saves ~50 MB RAM, cuts detail page load time by 4s, stops postMessage spam!)
                if (!req.isForMainFrame() && host != null && path != null
                        && (host.contains("youtube.com") || host.contains("youtube-nocookie.com"))
                        && (path.startsWith("/embed/") || path.contains("iframe_api") || path.contains("www-widgetapi"))) {
                    return emptyResponse();
                }

                // Only intercept cross-origin video IFRAMES for document_start VidBoost injection.
                // Let vidbox.* main-frame pages load 100% natively in Chromium so Next.js Server
                // Actions & /watch/movie session cookies never get disrupted!
                if (vbEnabled && vidBoostJs != null && !req.isForMainFrame() && shouldInjectIframe(req)) {
                    WebResourceResponse injected = fetchAndInjectIframe(req);
                    if (injected != null) return injected;
                }

                return super.shouldInterceptRequest(view, req);
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest req, WebResourceError error) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && req != null && req.isForMainFrame()) {
                    dismissSplash();
                    CharSequence desc = error != null ? error.getDescription() : "Network error";
                    showErrorOverlay("Couldn't load " + hostOf(currentSiteUrl) + "\n(" + desc + ")");
                }
            }

            @SuppressWarnings("deprecation")
            @Override
            public void onReceivedError(WebView view, int errorCode, String description, String failingUrl) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M && failingUrl != null
                        && failingUrl.equals(view.getUrl())) {
                    dismissSplash();
                    showErrorOverlay("Couldn't load " + hostOf(currentSiteUrl) + "\n(" + description + ")");
                }
            }

            @Override
            public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
                String failingUrl = error != null ? error.getUrl() : null;
                String failingHost = failingUrl != null ? Uri.parse(failingUrl).getHost() : null;
                if (isAllowedSiteHost(failingHost)) {
                    handler.proceed();
                } else {
                    handler.cancel();
                }
            }

            @Override
            public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                long now = SystemClock.uptimeMillis();
                if (now - crashWindowStart > CRASH_WINDOW_MS) {
                    crashWindowStart = now;
                    crashCountInWindow = 1;
                } else {
                    crashCountInWindow++;
                }

                if (crashCountInWindow <= MAX_CRASHES_IN_WINDOW) {
                    recreate();
                } else {
                    dismissSplash();
                    showErrorOverlay("The video renderer ran out of memory.\nHold Back to lower VidBoost Buffer or Quality.");
                }
                return true;
            }
        });

        webChromeClient = new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (newProgress >= 100) {
                    progressBar.setVisibility(View.GONE);
                } else {
                    progressBar.setVisibility(View.VISIBLE);
                    progressBar.setProgress(Math.max(newProgress, 8));
                }
                // Inject early as soon as DOM is interactive—never wait for 50 lazy images!
                if (newProgress >= 25 && !scriptsInjectedForPage && !isShowingPreloadedUi()) {
                    injectMainFrameScripts();
                }
                if (newProgress >= 60) {
                    dismissSplash();
                }
            }

            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture,
                                          android.os.Message resultMsg) {
                if (adBlockEnabled) showBlockedToast("Blocked popup");
                return false;
            }

            @Override
            public void onShowCustomView(View v, CustomViewCallback callback) {
                if (customView != null) {
                    callback.onCustomViewHidden();
                    return;
                }
                customView = v;
                customViewCallback = callback;
                webView.setVisibility(View.GONE);
                customViewContainer.removeAllViews();
                customViewContainer.addView(v, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                customViewContainer.setVisibility(View.VISIBLE);
                customViewContainer.requestFocus();
                hideSystemBars();
                if (cursorMode) scheduleCursorFade();
            }

            @Override
            public void onHideCustomView() {
                hideCustomView();
            }
        };
        webView.setWebChromeClient(webChromeClient);
    }

    private boolean shouldInjectIframe(WebResourceRequest req) {
        if (!"GET".equalsIgnoreCase(req.getMethod())) return false;
        Uri uri = req.getUrl();
        String scheme = uri.getScheme();
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) return false;

        String path = uri.getPath();
        if (path != null && NON_HTML_EXT_PATTERN.matcher(path).matches()) return false;

        Map<String, String> headers = req.getRequestHeaders();
        String dest = headerIgnoreCase(headers, "Sec-Fetch-Dest");
        if (dest != null) return "iframe".equalsIgnoreCase(dest);
        String accept = headerIgnoreCase(headers, "Accept");
        if (accept != null && accept.toLowerCase(Locale.US).contains("text/html")) return true;
        if (path != null) {
            String pl = path.toLowerCase(Locale.US);
            if (!pl.contains("/api/") && (pl.contains("/embed") || pl.contains("/player")
                    || pl.startsWith("/e/") || pl.startsWith("/v/"))) {
                return true;
            }
        }
        return false;
    }

    private WebResourceResponse fetchAndInjectIframe(WebResourceRequest req) {
        HttpURLConnection conn = null;
        try {
            String initialUrl = req.getUrl().toString();
            String currentUrl = initialUrl;
            Map<String, String> reqHeaders = req.getRequestHeaders();
            String ua = headerIgnoreCase(reqHeaders, "User-Agent");
            String accept = headerIgnoreCase(reqHeaders, "Accept");
            String lang = headerIgnoreCase(reqHeaders, "Accept-Language");
            String referer = headerIgnoreCase(reqHeaders, "Referer");
            String origin = headerIgnoreCase(reqHeaders, "Origin");

            int code = -1;
            for (int hop = 0; hop < 4; hop++) {
                if (conn != null) conn.disconnect();
                URL url = new URL(currentUrl);
                conn = (HttpURLConnection) url.openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(4500);
                conn.setReadTimeout(6500);
                conn.setRequestMethod("GET");

                conn.setRequestProperty("User-Agent", ua != null ? ua : desktopUserAgent);
                conn.setRequestProperty("Accept", accept != null ? accept : "text/html,application/xhtml+xml,*/*;q=0.8");
                if (lang != null) conn.setRequestProperty("Accept-Language", lang);
                if (referer != null) conn.setRequestProperty("Referer", referer);
                if (origin != null) conn.setRequestProperty("Origin", origin);
                conn.setRequestProperty("Sec-Fetch-Dest", "iframe");
                conn.setRequestProperty("Sec-Fetch-Mode", "navigate");
                conn.setRequestProperty("Sec-Fetch-Site", "cross-site");
                conn.setRequestProperty("Accept-Encoding", "gzip");

                String cookies = CookieManager.getInstance().getCookie(currentUrl);
                if (cookies != null && !cookies.isEmpty()) {
                    conn.setRequestProperty("Cookie", cookies);
                }

                code = conn.getResponseCode();
                Map<String, List<String>> hopHeaders = conn.getHeaderFields();
                if (hopHeaders != null) {
                    for (Map.Entry<String, List<String>> e : hopHeaders.entrySet()) {
                        if ("Set-Cookie".equalsIgnoreCase(e.getKey()) && e.getValue() != null) {
                            for (String c : e.getValue()) {
                                CookieManager.getInstance().setCookie(currentUrl, c);
                            }
                        }
                    }
                }

                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    if (loc == null || loc.isEmpty()) return null;
                    URL nextUrl = new URL(url, loc);
                    String nextPath = nextUrl.getPath();
                    // Embed server redirecting to bare root homepage (e.g. ythd.org/embed/123 -> ythd.org/)
                    // means this title is missing on this server; trigger automatic fallback to next server!
                    if (nextPath == null || nextPath.isEmpty() || "/".equals(nextPath)) {
                        android.util.Log.w("VidboxTV", "Dead embed redirect to root: " + initialUrl + " -> " + nextUrl);
                        notifyDeadServer(initialUrl);
                        return emptyResponse();
                    }
                    referer = currentUrl;
                    currentUrl = nextUrl.toString();
                    continue;
                }
                break;
            }

            if (code == 404 || code == 410 || code >= 500) {
                android.util.Log.w("VidboxTV", "Dead embed HTTP " + code + ": " + initialUrl);
                notifyDeadServer(initialUrl);
                return null;
            }
            if (code != 200) return null;

            String contentType = conn.getContentType();
            if (contentType == null || !contentType.toLowerCase(Locale.US).contains("text/html")) {
                return null;
            }

            Map<String, List<String>> rawHeaders = conn.getHeaderFields();

            String encoding = conn.getContentEncoding();
            InputStream in = conn.getInputStream();
            if (encoding != null && encoding.toLowerCase(Locale.US).contains("gzip")) {
                in = new GZIPInputStream(in);
            }

            byte[] bytes = readLimited(in, MAX_HTML_INJECT_BYTES);
            if (bytes == null || bytes.length < 200) return null;

            String charsetName = parseCharset(contentType);
            Charset cs;
            try {
                cs = Charset.forName(charsetName);
            } catch (Exception e) {
                cs = StandardCharsets.UTF_8;
                charsetName = "UTF-8";
            }

            String html = new String(bytes, cs);
            // Skip real interactive challenge pages, but allow normal HTTP 200 embed pages
            // that merely include Cloudflare's passive jsd/main.js beacon at the bottom of <body>.
            if (html.contains("_cf_chl_opt")
                    || html.contains("cf-browser-verification")
                    || html.contains("cf-turnstile")
                    || html.contains("<title>Just a moment")) {
                return null;
            }
            android.util.Log.i("VidboxTV", "Injected VidBoost+ES2024 into iframe: " + currentUrl);

            String snippet = "<script>window.__vidboostCfg=" + buildVidBoostConfigJson() + ";\n"
                    + vidBoostJs.replace("</script", "<\\/script") + "\n</script>";

            String injectedHtml;
            Matcher headMatcher = HEAD_TAG_PATTERN.matcher(html);
            if (headMatcher.find()) {
                int pos = headMatcher.end();
                injectedHtml = html.substring(0, pos) + snippet + html.substring(pos);
            } else {
                Matcher htmlMatcher = HTML_TAG_PATTERN.matcher(html);
                if (htmlMatcher.find()) {
                    int pos = htmlMatcher.end();
                    injectedHtml = html.substring(0, pos) + "<head>" + snippet + "</head>" + html.substring(pos);
                } else {
                    injectedHtml = snippet + html;
                }
            }

            Map<String, String> outHeaders = new HashMap<>();
            if (rawHeaders != null) {
                for (Map.Entry<String, List<String>> e : rawHeaders.entrySet()) {
                    String k = e.getKey();
                    if (k == null || e.getValue() == null || e.getValue().isEmpty()) continue;
                    String kl = k.toLowerCase(Locale.US);
                    if (kl.equals("content-encoding")
                            || kl.equals("content-length")
                            || kl.equals("transfer-encoding")
                            || kl.equals("content-security-policy")
                            || kl.equals("content-security-policy-report-only")
                            || kl.equals("x-frame-options")
                            || kl.equals("cross-origin-resource-policy")
                            || kl.equals("cross-origin-embedder-policy")
                            || kl.equals("cross-origin-opener-policy")
                            || kl.equals("set-cookie")) {
                        continue;
                    }
                    outHeaders.put(k, e.getValue().get(0));
                }
            }

            byte[] outBytes = injectedHtml.getBytes(cs);
            return new WebResourceResponse(
                    "text/html", charsetName, 200, "OK", outHeaders, new ByteArrayInputStream(outBytes));
        } catch (Exception ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private void notifyDeadServer(final String deadUrl) {
        if (deadUrl == null) return;
        final String safe = deadUrl.replace("\\", "\\\\").replace("'", "\\'");
        handler.post(() -> {
            if (webView != null && !isShowingPreloadedUi()) {
                webView.evaluateJavascript("window.__tv && window.__tv.onServerDead('" + safe + "');", null);
            }
        });
    }

    private static byte[] readLimited(InputStream in, int maxBytes) throws IOException {
        try (InputStream src = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[16384];
            int total = 0;
            int n;
            while ((n = src.read(buf)) != -1) {
                total += n;
                if (total > maxBytes) return null;
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    private static String parseCharset(String contentType) {
        if (contentType == null) return "UTF-8";
        for (String p : contentType.split(";")) {
            String t = p.trim();
            if (t.toLowerCase(Locale.US).startsWith("charset=")) {
                String c = t.substring(8).trim().replace("\"", "");
                if (!c.isEmpty()) return c;
            }
        }
        return "UTF-8";
    }

    private static String headerIgnoreCase(Map<String, String> headers, String name) {
        if (headers == null) return null;
        for (Map.Entry<String, String> e : headers.entrySet()) {
            if (name.equalsIgnoreCase(e.getKey())) return e.getValue();
        }
        return null;
    }

    private String buildDesktopUserAgent() {
        try {
            String def = WebSettings.getDefaultUserAgent(this);
            if (def != null && !def.isEmpty()) {
                return def
                        .replaceAll("\\(Linux; Android [^)]*\\)", "(X11; Linux x86_64)")
                        .replace("; wv", "")
                        .replace(" Mobile", "");
            }
        } catch (Exception ignored) { }
        return "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) "
                + "Chrome/134.0.0.0 Safari/537.36";
    }

    private void injectMainFrameScripts() {
        if (webView == null) return;
        scriptsInjectedForPage = true;
        if (vidBoostJs != null && vbEnabled) {
            webView.evaluateJavascript("window.__vidboostCfg=" + buildVidBoostConfigJson() + ";\n" + vidBoostJs, null);
        }
        if (spatialNavJs != null) {
            webView.evaluateJavascript(spatialNavJs, null);
            syncSpatialNavMode();
        }
    }

    private void syncSpatialNavMode() {
        if (webView == null) return;
        webView.evaluateJavascript("window.__tv && window.__tv.setEnabled(" + (!cursorMode) + ");", null);
    }

    private boolean handleNavigation(Uri uri, boolean isMainFrame) {
        if (uri == null) return true;
        String scheme = uri.getScheme();
        if (scheme == null) return true;
        scheme = scheme.toLowerCase(Locale.US);

        if ("file".equals(scheme) && TVUI_URL.equals(uri.toString())) {
            return false;
        }
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            showBlockedToast("Blocked external redirect");
            return true;
        }

        String host = uri.getHost();
        if (adBlockEnabled && isAdHost(host)) {
            showBlockedToast("Blocked ad redirect");
            return true;
        }

        if (adBlockEnabled && isMainFrame && !isAllowedSiteHost(host)) {
            showBlockedToast("Blocked redirect to " + (host != null ? host : "external site"));
            return true;
        }
        return false;
    }

    private boolean isAllowedSiteHost(String host) {
        if (host == null || host.isEmpty()) return false;
        String h = host.toLowerCase(Locale.US);
        String activeRoot = rootDomain(hostOf(currentSiteUrl));
        if (activeRoot != null && (h.equals(activeRoot) || h.endsWith("." + activeRoot))) {
            return true;
        }
        if (h.startsWith("vidbox.") || h.contains(".vidbox.")) return true;
        for (String mirror : getMirrorList()) {
            String mr = rootDomain(hostOf(mirror));
            if (mr != null && (h.equals(mr) || h.endsWith("." + mr))) return true;
        }
        return false;
    }

    private boolean isAdHost(String host) {
        if (host == null || host.isEmpty()) return false;
        String h = host.toLowerCase(Locale.US);
        if (AD_HOSTS.contains(h)) return true;
        int dot = h.indexOf('.');
        while (dot > 0 && dot < h.length() - 1) {
            h = h.substring(dot + 1);
            if (AD_HOSTS.contains(h)) return true;
            dot = h.indexOf('.');
        }
        return false;
    }

    private WebResourceResponse emptyResponse() {
        return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
    }

    private void hideCustomView() {
        if (customView == null) return;
        customViewContainer.removeAllViews();
        customViewContainer.setVisibility(View.GONE);
        customView = null;
        if (customViewCallback != null) {
            customViewCallback.onCustomViewHidden();
            customViewCallback = null;
        }
        webView.setVisibility(View.VISIBLE);
        webView.requestFocus();
        handler.removeCallbacks(fadeCursorRunnable);
        if (cursorMode) {
            cursorVisible = true;
            cursorView.invalidate();
        }
        hideSystemBars();
    }

    private void showErrorOverlay(final String msg) {
        handler.post(() -> {
            progressBar.setVisibility(View.GONE);
            errorMessageView.setText(msg);
            errorOverlay.setVisibility(View.VISIBLE);
            errorOverlay.requestFocus();
        });
    }

    private void hideErrorOverlay() {
        if (errorOverlay != null && errorOverlay.getVisibility() == View.VISIBLE) {
            errorOverlay.setVisibility(View.GONE);
            if (webView != null) webView.requestFocus();
        }
    }

    private void showBlockedToast(final String msg) {
        long now = SystemClock.uptimeMillis();
        if (now - lastBlockedToastMs < 3000L) return;
        lastBlockedToastMs = now;
        handler.post(() -> showModeBadge(msg));
    }

    private void showModeBadge(String text) {
        if (modeBadge == null) return;
        modeBadge.animate().cancel();
        modeBadge.setText(text);
        modeBadge.setVisibility(View.VISIBLE);
        modeBadge.setAlpha(0f);
        modeBadge.animate().alpha(1f).setDuration(150L).start();
        handler.removeCallbacks(hideBadgeRunnable);
        handler.postDelayed(hideBadgeRunnable, 2400L);
    }

    private void setCursorMode(boolean on) {
        cursorMode = on;
        cursorVisible = true;
        handler.removeCallbacks(fadeCursorRunnable);
        if (on && (cursorX < 0 || cursorY < 0)) {
            cursorX = rootLayout.getWidth() > 0 ? rootLayout.getWidth() / 2f : 960f;
            cursorY = rootLayout.getHeight() > 0 ? rootLayout.getHeight() / 2f : 540f;
        }
        syncSpatialNavMode();
        cursorView.invalidate();
        if (on) {
            showModeBadge("Mouse Cursor ON  •  Hold Back for Menu");
            if (customView != null) scheduleCursorFade();
        } else {
            showModeBadge("D-pad Navigation ON");
            if (customView == null && !menuOpen) webView.requestFocus();
        }
    }

    private void scheduleCursorFade() {
        handler.removeCallbacks(fadeCursorRunnable);
        handler.postDelayed(fadeCursorRunnable, CURSOR_IDLE_HIDE_MS);
    }

    private void moveCursor(int dxDir, int dyDir, int repeatCount) {
        int w = rootLayout.getWidth();
        int h = rootLayout.getHeight();
        if (w <= 0 || h <= 0) return;
        if (cursorX < 0 || cursorY < 0) {
            cursorX = w / 2f;
            cursorY = h / 2f;
        }

        cursorVisible = true;
        if (customView != null) scheduleCursorFade();

        float step = Math.min(16f + repeatCount * 4.5f, 52f) * density;
        cursorX = Math.max(0f, Math.min(w - 1f, cursorX + dxDir * step));
        cursorY = Math.max(0f, Math.min(h - 1f, cursorY + dyDir * step));

        if (customView == null && webView != null) {
            int edge = dp(28);
            int scrollStep = Math.round(step * 2.2f);
            if (dyDir > 0 && cursorY >= h - edge) webView.scrollBy(0, scrollStep);
            else if (dyDir < 0 && cursorY <= edge) webView.scrollBy(0, -scrollStep);
        }

        cursorView.invalidate();
    }

    private void clickAtCursor() {
        View target = (customView != null) ? customViewContainer : webView;
        if (target == null) return;
        cursorVisible = true;
        if (customView != null) scheduleCursorFade();

        long downTime = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, cursorX, cursorY, 0);
        MotionEvent up = MotionEvent.obtain(downTime, downTime + 40, MotionEvent.ACTION_UP, cursorX, cursorY, 0);
        target.dispatchTouchEvent(down);
        target.dispatchTouchEvent(up);
        down.recycle();
        up.recycle();

        cursorView.flashClick();
    }

    private void dispatchMediaAction(String action, KeyEvent originalEvent) {
        if (webView != null) {
            webView.evaluateJavascript(
                    "if(window.__vidboostApi){window.__vidboostApi.media('" + action + "');}"
                            + "else if(window.__tv){window.__tv.media('" + action + "');}",
                    null);
        }
        View target = (customView != null) ? customViewContainer : webView;
        if (target != null) target.dispatchKeyEvent(originalEvent);
    }

    private void handleBackPress() {
        if (menuOpen) {
            closeTvMenu();
            return;
        }
        if (customView != null) {
            hideCustomView();
            return;
        }
        if (cinemaFullscreen) {
            cinemaFullscreen = false;
            if (webView != null) {
                webView.evaluateJavascript("window.__tv && window.__tv.setFullscreen(false);", null);
            }
            showModeBadge("Exited Fullscreen");
            return;
        }
        if (errorOverlay.getVisibility() == View.VISIBLE) {
            confirmAndExit();
            return;
        }
        if (webView != null && !isShowingPreloadedUi()) {
            webView.evaluateJavascript("window.__tv && window.__tv.closeOverlay ? window.__tv.closeOverlay() : false;", val -> {
                if ("true".equals(val)) return;
                if (webView != null && webView.canGoBack()) {
                    webView.goBack();
                } else {
                    confirmAndExit();
                }
            });
            return;
        }
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
            return;
        }
        confirmAndExit();
    }

    private void confirmAndExit() {
        long now = SystemClock.uptimeMillis();
        if (now - lastBackExitPressMs < DOUBLE_BACK_EXIT_MS) {
            finish();
        } else {
            lastBackExitPressMs = now;
            showModeBadge("Press Back again to exit  •  Hold Back for Menu");
        }
    }

    private void showMirrorDialog() {
        final String[] mirrors = getMirrorList();
        final String[] labels = new String[mirrors.length + 1];
        for (int i = 0; i < mirrors.length; i++) {
            boolean active = mirrors[i].equalsIgnoreCase(currentSiteUrl);
            labels[i] = (active ? "●  " : "    ") + mirrors[i];
        }
        labels[mirrors.length] = "    Enter Custom URL...";

        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Select Vidbox Mirror")
                .setItems(labels, (dialog, which) -> {
                    if (which < mirrors.length) switchSiteUrl(mirrors[which]);
                    else showCustomUrlDialog();
                })
                .setOnDismissListener(d -> hideSystemBars())
                .show();
    }

    private void showCustomUrlDialog() {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setText(currentSiteUrl);
        input.setSelection(input.getText().length());

        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Enter Site URL")
                .setView(input)
                .setPositiveButton("Load", (d, w) -> {
                    String u = input.getText().toString().trim();
                    if (!u.isEmpty()) {
                        if (!u.startsWith("http://") && !u.startsWith("https://")) u = "https://" + u;
                        switchSiteUrl(u);
                    }
                })
                .setNegativeButton("Cancel", null)
                .setOnDismissListener(d -> hideSystemBars())
                .show();
    }

    private void switchSiteUrl(String url) {
        currentSiteUrl = url;
        resolvedOrigin = originOf(url);
        prefs.edit()
                .putString(KEY_SITE_URL, url)
                .putString(KEY_RESOLVED_ORIGIN, resolvedOrigin)
                .apply();
        hideErrorOverlay();
        webView.stopLoading();
        webView.clearHistory();
        if (preloadedUiEnabled) {
            webView.loadUrl(TVUI_URL);
            triggerCatalogRefresh();
        } else {
            webView.loadUrl(url);
        }
        showModeBadge("Mirror: " + hostOf(url));
    }

    private boolean isShowingPreloadedUi() {
        return webView != null && TVUI_URL.equals(webView.getUrl());
    }

    private void triggerCatalogRefresh() {
        if (catalogRefreshing) return;
        catalogRefreshing = true;
        new Thread(() -> {
            try {
                CatalogFetcher.Result res = CatalogFetcher.fetchFresh(currentSiteUrl, desktopUserAgent);
                CatalogFetcher.writeCache(MainActivity.this, res.catalogJson);
                if (res.resolvedOrigin != null && !res.resolvedOrigin.isEmpty()) {
                    resolvedOrigin = res.resolvedOrigin;
                    prefs.edit().putString(KEY_RESOLVED_ORIGIN, resolvedOrigin).apply();
                }
                handler.post(() -> {
                    if (isShowingPreloadedUi()) {
                        webView.evaluateJavascript(
                                "window.__tvui && window.__tvui.onCatalog(" + res.catalogJson + ", 'Synced');",
                                null);
                    }
                });
            } catch (Exception e) {
                final String err = e.getMessage() != null ? e.getMessage() : "Offline";
                handler.post(() -> {
                    if (isShowingPreloadedUi()) {
                        String safe = err.replace("'", "\\'");
                        webView.evaluateJavascript("window.__tvui && window.__tvui.onError('" + safe + "');", null);
                    }
                });
            } finally {
                catalogRefreshing = false;
            }
        }, "vidbox-catalog").start();
    }

    private void showSearchDialog() {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setHint("Movie or TV show title...");

        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Search Vidbox")
                .setView(input)
                .setPositiveButton("Search", (d, w) -> {
                    String q = input.getText().toString().trim();
                    if (!q.isEmpty()) {
                        String base = (resolvedOrigin != null && !resolvedOrigin.isEmpty())
                                ? resolvedOrigin : originOf(currentSiteUrl);
                        webView.loadUrl(base + "/search?q=" + Uri.encode(q));
                    }
                })
                .setNegativeButton("Cancel", null)
                .setOnDismissListener(d -> hideSystemBars())
                .show();
    }

    private final class VidboxBridge {
        @JavascriptInterface
        public String getCachedCatalog() {
            String c = CatalogFetcher.readCache(MainActivity.this);
            return c != null ? c : "";
        }

        @JavascriptInterface
        public void refreshCatalog() {
            triggerCatalogRefresh();
        }

        @JavascriptInterface
        public void openTitle(final String mediaType, final String id) {
            handler.post(() -> {
                String safeType = "tv".equals(mediaType) ? "tv" : "movie";
                String base = (resolvedOrigin != null && !resolvedOrigin.isEmpty())
                        ? resolvedOrigin : originOf(currentSiteUrl);
                webView.loadUrl(base + "/" + safeType + "/" + id);
            });
        }

        @JavascriptInterface
        public void openSearch() {
            handler.post(MainActivity.this::showSearchDialog);
        }

        @JavascriptInterface
        public void openFullSite() {
            handler.post(() -> webView.loadUrl(currentSiteUrl));
        }

        @JavascriptInterface
        public void openMenu() {
            handler.post(MainActivity.this::openTvMenu);
        }

        @JavascriptInterface
        public void showBadge(final String msg) {
            if (msg != null && !msg.isEmpty()) {
                handler.post(() -> showModeBadge(msg));
            }
        }

        @JavascriptInterface
        public void setCinemaFullscreen(final boolean on) {
            cinemaFullscreen = on;
            handler.post(MainActivity.this::hideSystemBars);
        }

        @JavascriptInterface
        public void tapCssPoint(final float cssX, final float cssY) {
            handler.post(() -> {
                View target = (customView != null) ? customViewContainer : webView;
                if (target == null) return;
                float px = cssX * density;
                float py = cssY * density;
                long now = SystemClock.uptimeMillis();
                MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, px, py, 0);
                MotionEvent up = MotionEvent.obtain(now, now + 40, MotionEvent.ACTION_UP, px, py, 0);
                target.dispatchTouchEvent(down);
                target.dispatchTouchEvent(up);
                down.recycle();
                up.recycle();
            });
        }
    }

    private String[] getMirrorList() {
        String raw = BuildConfig.MIRROR_URLS;
        if (raw == null || raw.trim().isEmpty()) return new String[]{BuildConfig.SITE_URL};
        String[] parts = raw.split(",");
        for (int i = 0; i < parts.length; i++) parts[i] = parts[i].trim();
        return parts;
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW && webView != null) {
            webView.clearCache(false);
            webView.evaluateJavascript("window.__vidboostApi && window.__vidboostApi.trim();", null);
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int action = event.getAction();
        int keyCode = event.getKeyCode();

        // Back key: short press = Back/Close Menu/Exit fullscreen; long press = toggle Control Center
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (action == KeyEvent.ACTION_DOWN) {
                if (event.getRepeatCount() == 0) {
                    backLongPressTriggered = false;
                    handler.removeCallbacks(backLongPressRunnable);
                    handler.postDelayed(backLongPressRunnable, BACK_LONG_PRESS_MS);
                }
                return true;
            } else if (action == KeyEvent.ACTION_UP) {
                handler.removeCallbacks(backLongPressRunnable);
                if (!backLongPressTriggered) handleBackPress();
                backLongPressTriggered = false;
                return true;
            }
        }

        // Menu / shortcut keys
        if (action == KeyEvent.ACTION_DOWN) {
            if (keyCode == KeyEvent.KEYCODE_MENU || keyCode == KeyEvent.KEYCODE_M
                    || keyCode == KeyEvent.KEYCODE_INFO) {
                if (event.getRepeatCount() == 0) {
                    if (menuOpen) closeTvMenu();
                    else openTvMenu();
                }
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_PROG_BLUE || keyCode == KeyEvent.KEYCODE_CAPTIONS) {
                if (event.getRepeatCount() == 0) setCursorMode(!cursorMode);
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_R && !menuOpen) {
                if (event.getRepeatCount() == 0) {
                    hideErrorOverlay();
                    webView.reload();
                }
                return true;
            }
        } else if (action == KeyEvent.ACTION_UP) {
            if (keyCode == KeyEvent.KEYCODE_MENU || keyCode == KeyEvent.KEYCODE_M
                    || keyCode == KeyEvent.KEYCODE_INFO || keyCode == KeyEvent.KEYCODE_PROG_BLUE
                    || keyCode == KeyEvent.KEYCODE_CAPTIONS || keyCode == KeyEvent.KEYCODE_R) {
                return true;
            }
        }

        // When Control Center drawer or Error overlay is open, let native Android D-pad focus drive it!
        if (menuOpen || (errorOverlay != null && errorOverlay.getVisibility() == View.VISIBLE)) {
            return super.dispatchKeyEvent(event);
        }

        // Media keys: drive HTML5 video (even inside cross-origin iframes) + forward to active view
        switch (keyCode) {
            case KeyEvent.KEYCODE_MEDIA_PLAY:
                if (action == KeyEvent.ACTION_DOWN) dispatchMediaAction("play", event);
                return true;
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
                if (action == KeyEvent.ACTION_DOWN) dispatchMediaAction("pause", event);
                return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                if (action == KeyEvent.ACTION_DOWN) dispatchMediaAction("toggle", event);
                return true;
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                if (action == KeyEvent.ACTION_DOWN) dispatchMediaAction("ff", event);
                return true;
            case KeyEvent.KEYCODE_MEDIA_REWIND:
                if (action == KeyEvent.ACTION_DOWN) dispatchMediaAction("rew", event);
                return true;
            case KeyEvent.KEYCODE_MEDIA_STOP:
                if (action == KeyEvent.ACTION_DOWN) dispatchMediaAction("stop", event);
                return true;
        }

        // Virtual Mouse Cursor Mode
        if (cursorMode) {
            if (action == KeyEvent.ACTION_DOWN) {
                int rep = event.getRepeatCount();
                switch (keyCode) {
                    case KeyEvent.KEYCODE_DPAD_UP: moveCursor(0, -1, rep); return true;
                    case KeyEvent.KEYCODE_DPAD_DOWN: moveCursor(0, 1, rep); return true;
                    case KeyEvent.KEYCODE_DPAD_LEFT: moveCursor(-1, 0, rep); return true;
                    case KeyEvent.KEYCODE_DPAD_RIGHT: moveCursor(1, 0, rep); return true;
                    case KeyEvent.KEYCODE_DPAD_CENTER:
                    case KeyEvent.KEYCODE_ENTER:
                        if (rep == 0) clickAtCursor();
                        return true;
                }
            } else if (action == KeyEvent.ACTION_UP) {
                switch (keyCode) {
                    case KeyEvent.KEYCODE_DPAD_UP:
                    case KeyEvent.KEYCODE_DPAD_DOWN:
                    case KeyEvent.KEYCODE_DPAD_LEFT:
                    case KeyEvent.KEYCODE_DPAD_RIGHT:
                    case KeyEvent.KEYCODE_DPAD_CENTER:
                    case KeyEvent.KEYCODE_ENTER:
                        return true;
                }
            }
        }

        // Fullscreen video D-pad shortcuts (works for BOTH native WebChromeClient & Cinema Fullscreen):
        // Left = -10s, Right = +10s, OK/Enter = Play/Pause, Back = exit Fullscreen
        if (!cursorMode && (customView != null || cinemaFullscreen)) {
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                if (action == KeyEvent.ACTION_DOWN) {
                    dispatchMediaAction("rew", event);
                    showModeBadge("\u23EA -10s");
                }
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (action == KeyEvent.ACTION_DOWN) {
                    dispatchMediaAction("ff", event);
                    showModeBadge("\u23E9 +10s");
                }
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
                if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                    if (cinemaFullscreen && webView != null) {
                        webView.evaluateJavascript(
                                "window.__tv && window.__tv.toggleFullscreenPlay();", null);
                    } else {
                        dispatchMediaAction("toggle", event);
                    }
                    showModeBadge("\u23EF Play / Pause");
                }
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0 && cinemaFullscreen) {
                    showModeBadge("OK Play/Pause  \u2022  Left/Right Seek  \u2022  Back Exit");
                }
                return true;
            }
        }

        // D-pad Navigation Mode: O(1) instant engine on Preloaded UI, spatialnav.js on web pages
        if (!cursorMode && customView == null && webView != null) {
            String navDir = null;
            switch (keyCode) {
                case KeyEvent.KEYCODE_DPAD_UP: navDir = "up"; break;
                case KeyEvent.KEYCODE_DPAD_DOWN: navDir = "down"; break;
                case KeyEvent.KEYCODE_DPAD_LEFT: navDir = "left"; break;
                case KeyEvent.KEYCODE_DPAD_RIGHT: navDir = "right"; break;
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER: navDir = "enter"; break;
            }
            if (navDir != null) {
                if (action == KeyEvent.ACTION_DOWN) {
                    int rep = event.getRepeatCount();
                    boolean localUi = isShowingPreloadedUi();
                    String jsCmd = localUi
                            ? ("window.__tvui && window.__tvui.key('" + navDir + "');")
                            : ("window.__tv && window.__tv.key('" + navDir + "');");
                    if ("enter".equals(navDir)) {
                        if (rep == 0) {
                            if (!localUi && !scriptsInjectedForPage) injectMainFrameScripts();
                            webView.evaluateJavascript(jsCmd, null);
                        }
                    } else {
                        long now = SystemClock.uptimeMillis();
                        if (rep == 0 || (now - lastDpadRepeatMs >= DPAD_REPEAT_THROTTLE_MS)) {
                            lastDpadRepeatMs = now;
                            if (!localUi && !scriptsInjectedForPage) injectMainFrameScripts();
                            webView.evaluateJavascript(jsCmd, null);
                        }
                    }
                }
                return true;
            }
        }

        return super.dispatchKeyEvent(event);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    private void hideSystemBars() {
        Window w = getWindow();
        if (w == null) return;
        View decor = w.getDecorView();
        if (decor == null) return;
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
        View d = w.getDecorView();
        d.setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(backLongPressRunnable);
        if (webView != null) webView.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) {
            webView.onResume();
            if (!menuOpen && customView == null && errorOverlay.getVisibility() != View.VISIBLE) {
                webView.requestFocus();
            }
        }
        hideSystemBars();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (webView != null) {
            webView.stopLoading();
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }

    private int dp(int value) {
        return Math.round(value * density);
    }

    private static String hostOf(String url) {
        if (url == null) return "";
        try {
            String h = Uri.parse(url).getHost();
            return h != null ? h : url;
        } catch (Exception e) {
            return url;
        }
    }

    private static String originOf(String url) {
        if (url == null) return "https://vidbox.cc";
        try {
            Uri u = Uri.parse(url);
            if (u.getScheme() != null && u.getHost() != null) {
                return u.getScheme() + "://" + u.getHost();
            }
        } catch (Exception ignored) { }
        return "https://vidbox.cc";
    }

    private static String rootDomain(String host) {
        if (host == null || host.isEmpty()) return null;
        String[] parts = host.toLowerCase(Locale.US).split("\\.");
        if (parts.length < 2) return host.toLowerCase(Locale.US);
        return parts[parts.length - 2] + "." + parts[parts.length - 1];
    }

    private String readAsset(String name) {
        try (InputStream in = getAssets().open(name);
             BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line).append('\n');
            return sb.toString();
        } catch (IOException e) {
            return null;
        }
    }

    /** Lightweight pointer cursor drawn over WebView and fullscreen video in Cursor Mode. */
    private class CursorOverlayView extends View {
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ripplePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path pointerPath = new Path();
        private boolean clicking = false;

        CursorOverlayView(Context ctx) {
            super(ctx);
            fillPaint.setColor(Color.parseColor("#00E5FF"));
            fillPaint.setStyle(Paint.Style.FILL);

            strokePaint.setColor(Color.parseColor("#07101C"));
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeWidth(2.2f * density);
            strokePaint.setStrokeJoin(Paint.Join.ROUND);

            ripplePaint.setColor(Color.parseColor("#8800E5FF"));
            ripplePaint.setStyle(Paint.Style.STROKE);
            ripplePaint.setStrokeWidth(3f * density);
        }

        void flashClick() {
            clicking = true;
            invalidate();
            postDelayed(() -> {
                clicking = false;
                invalidate();
            }, 130L);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (!cursorMode || !cursorVisible || cursorX < 0 || cursorY < 0) return;

            float s = density;
            if (clicking) canvas.drawCircle(cursorX, cursorY, 18f * s, ripplePaint);

            pointerPath.reset();
            pointerPath.moveTo(cursorX, cursorY);
            pointerPath.lineTo(cursorX, cursorY + 22f * s);
            pointerPath.lineTo(cursorX + 6f * s, cursorY + 16.5f * s);
            pointerPath.lineTo(cursorX + 11f * s, cursorY + 25f * s);
            pointerPath.lineTo(cursorX + 14.5f * s, cursorY + 23f * s);
            pointerPath.lineTo(cursorX + 9.5f * s, cursorY + 14.5f * s);
            pointerPath.lineTo(cursorX + 17f * s, cursorY + 14.5f * s);
            pointerPath.close();

            canvas.drawPath(pointerPath, fillPaint);
            canvas.drawPath(pointerPath, strokePaint);
        }
    }
}
