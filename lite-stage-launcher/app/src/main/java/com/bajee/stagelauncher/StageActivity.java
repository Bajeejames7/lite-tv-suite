package com.bajee.stagelauncher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.ComponentCallbacks2;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.bajee.stagelauncher.data.LiveStats;
import com.bajee.stagelauncher.data.MaliBitmapLoader;
import com.bajee.stagelauncher.data.StageArt;
import com.bajee.stagelauncher.data.StageDataHub;
import com.bajee.stagelauncher.data.WallpaperStore;
import com.bajee.stagelauncher.model.StageModels;
import com.bajee.stagelauncher.ui.AllAppsDrawerView;
import com.bajee.stagelauncher.ui.AmbientClockOverlayView;
import com.bajee.stagelauncher.ui.AmbientWashGenerator;
import com.bajee.stagelauncher.ui.BentoStageView;
import com.bajee.stagelauncher.ui.CinemaStageView;
import com.bajee.stagelauncher.ui.DockIconFactory;
import com.bajee.stagelauncher.ui.HeaderOverlayView;
import com.bajee.stagelauncher.ui.QuickMenuOverlayView;
import com.bajee.stagelauncher.ui.StageDockView;
import com.bajee.stagelauncher.ui.UiScale;

import java.lang.reflect.Field;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Lite Stage (com.bajee.stagelauncher): the TV's HOME screen.
 *
 * Video look (bento stages, cinema hero, centred carousel dock, ambient clock) plus every
 * feature of Lite Home v3.24: greeting, weather, quick actions, system + internet monitor,
 * Now Playing, HD wallpapers, all apps in the dock, pinned / hidden apps, app options,
 * Settings tiles, Home Options and a music-safe Boost RAM.
 *
 * Remote:
 *  - Dock: Left / Right move, OK opens, Up goes into the stage, MENU = app options.
 *  - Stage: arrows move, Down / Back return to the dock, Up from the top row goes to the header.
 *  - Header: Left / Right walk the pills, OK runs, Down returns to the stage, Back to the dock.
 *  - MENU anywhere else = Home Options. HOME while on Stage = back to the first dock item.
 *  - Back on the dock does nothing (Stage is HOME; there is nothing to exit to).
 */
public class StageActivity extends Activity implements StageDataHub.Listener {

    private static final long IDLE_AMBIENT_TIMEOUT_MS = 90_000L;
    private static final long WASH_DEBOUNCE_MS = 150L;
    private static final long WASH_FADE_MS = 360L;
    private static final long STAGE_BIND_DEBOUNCE_MS = 75L;
    private static final long KEY_REPEAT_THROTTLE_MS = 130L;
    private static final long KEY_HOLD_BEFORE_REPEAT_MS = 380L;
    private static final long KEY_BOUNCE_MS = 120L;
    private static final boolean KEY_DEBUG = false;
    private int lastDirUpKey = -1;
    private long lastDirUpAt = 0L;

    private static final String PREFS_UI = "lite_stage_ui";
    private static final String KEY_USER_NAME = "user_name";
    private static final String KEY_BG_MODE = "bg_mode";
    private static final String KEY_AMBIENT_WALL = "ambient_wallpaper";
    /** One-time switch to the video colour wash as the default background (2026-12-28). */
    private static final String KEY_BG_WASH_DEFAULT_V2 = "bg_wash_default_v2";

    private static final int BG_WASH = 0;
    private static final int BG_WALL_WASH = 1;
    private static final int BG_WALL = 2;
    private static final String[] BG_LABELS = {"Colour wash (video look)", "HD wallpaper + colour wash", "HD wallpaper only"};

    private static final String CLASSIC_PKG = "com.bajee.tvlauncher";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final SimpleDateFormat clockFormat = new SimpleDateFormat("HH:mm", Locale.US);
    private final SimpleDateFormat dateFormat = new SimpleDateFormat("EEE d MMM", Locale.US);

    private UiScale ui;
    private StageDataHub dataHub;
    private WallpaperStore wallpaperStore;
    private LiveStats liveStats;
    private SharedPreferences uiPrefs;

    // Background: HD wallpaper (optional) under the tinted colour wash
    private ImageView wallpaperView;
    private Bitmap wallpaperBmp;
    private FrameLayout washLayer;
    private ImageView washBgA;
    private ImageView washBgB;
    private boolean washAOnTop = true;
    private String currentWashKey = "";
    private String washWantedKey = "";

    private FrameLayout cinemaBackdropLayer;
    private ImageView heroBgA;
    private ImageView heroBgB;
    private ImageView cinemaVignetteView;
    private boolean heroAOnTop = true;
    private boolean heroLoaded = false;
    private String currentHeroBackdropUrl;

    private TextView topClockView;
    private TextView topDateView;

    private BentoStageView bentoStageView;
    private CinemaStageView cinemaStageView;
    private StageDockView dockView;
    private HeaderOverlayView header;

    private AllAppsDrawerView allAppsDrawer;
    private QuickMenuOverlayView quickMenuOverlay;
    private AmbientClockOverlayView ambientOverlay;
    private AlertDialog activeDialog;

    private StageModels.DockItem pendingDockItem;
    private StageModels.StageMode displayedModeGroup;
    private String dockSignature = "";
    private String boundStageSig = "";
    private long lastRepeatStepAt = 0L;
    private boolean isResumed = false;
    private boolean stoppedSinceResume = true;
    private boolean stateQueryRegistered = false;

    private final BroadcastReceiver stateQueryReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            com.bajee.stagelauncher.svc.BrightnessKeyService.setLauncherResumed(StageActivity.this, isResumed);
        }
    };
    private int swallowUpKey = -1;
    private int consecutiveStageUps = 0;
    private boolean usbKnown = false;
    private boolean usbWasPresent = false;
    private boolean manualWeatherPending = false;
    private String lastWeatherShown = "";

    private final Map<String, String> labelCache = new HashMap<String, String>();
    private final Map<String, Drawable> iconCache = new HashMap<String, Drawable>();

    private static Field bentoZoneField;
    private static Field cinemaZoneField;
    private static boolean zoneFieldsResolved = false;

    private final Runnable applyWashRunnable = new Runnable() {
        @Override
        public void run() {
            if (pendingDockItem != null) {
                crossfadeWash(pendingDockItem);
            }
        }
    };

    private final Runnable bindStageRunnable = new Runnable() {
        @Override
        public void run() {
            if (pendingDockItem != null) {
                commitStageForDockItem(pendingDockItem, true);
            }
        }
    };

    private final Runnable minuteClockTicker = new Runnable() {
        @Override
        public void run() {
            updateClocks();
            if (wallpaperStore != null && usesWallpaper()) {
                wallpaperStore.maybeAutoRotate();
            }
            if (isResumed) {
                long now = System.currentTimeMillis();
                long delay = 60_000L - (now % 60_000L) + 50L;
                handler.postDelayed(this, delay);
            }
        }
    };

    private final Runnable idleAmbientRunnable = new Runnable() {
        @Override
        public void run() {
            if (isResumed && ambientOverlay != null && !ambientOverlay.isAmbientVisible()
                    && !allAppsDrawer.isOpen() && !quickMenuOverlay.isOpen()
                    && (activeDialog == null || !activeDialog.isShowing())) {
                enterAmbientClock(false);
            }
        }
    };

    private final Runnable hideBackdropForCinema = new Runnable() {
        @Override
        public void run() {
            if (displayedModeGroup == StageModels.StageMode.CINEMA_HERO && heroLoaded) {
                if (washLayer != null) washLayer.setVisibility(View.INVISIBLE);
                if (wallpaperView != null) wallpaperView.setVisibility(View.INVISIBLE);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        ui = new UiScale(this);
        uiPrefs = getSharedPreferences(PREFS_UI, MODE_PRIVATE);
        migrateBackgroundDefault();

        FrameLayout root = buildStageHierarchy();
        setContentView(root);
        applyImmersiveFullscreen();
        applyBackgroundMode(false);

        try {
            dataHub = new StageDataHub(this, this);
        } catch (Throwable t) {
            dataHub = null; // UI still works with the emergency dock; never crash-loop the HOME app
        }
        wallpaperStore = new WallpaperStore(this, new WallpaperStore.Listener() {
            @Override
            public void onWallpaperDecoded(Bitmap bmp) {
                applyWallpaperBitmap(bmp);
            }

            @Override
            public void onWallpaperMessage(String msg) {
                toast(msg);
            }
        });
        liveStats = new LiveStats(this, new LiveStats.Listener() {
            @Override
            public void onStats(LiveStats.Sample s) {
                if (header != null && s != null) {
                    header.setStats(s.ramPct, s.swapPct, s.diskPct, s.ramText());
                    header.setNet(s.online, s.downText(), s.upText());
                }
            }
        });

        refreshDockAndActiveStage(false);
        updateClocks();
        refreshNowPlayingHeader();

        try {
            IntentFilter qf = new IntentFilter(com.bajee.stagelauncher.svc.BrightnessKeyService.ACTION_QUERY_LAUNCHER_STATE);
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(stateQueryReceiver, qf, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(stateQueryReceiver, qf);
            }
            stateQueryRegistered = true;
        } catch (Throwable ignored) { }

        if (getIntent() != null && getIntent().getBooleanExtra("start_ambient", false)) {
            enterAmbientClock(true);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && intent.getBooleanExtra("start_ambient", false)) {
            enterAmbientClock(false);
            return;
        }
        // HOME pressed: close everything. If Stage was already on screen, glide back to the first app.
        boolean wasOnScreen = !stoppedSinceResume;
        dismissActiveDialog();
        if (quickMenuOverlay != null && quickMenuOverlay.isOpen()) quickMenuOverlay.close();
        if (allAppsDrawer != null && allAppsDrawer.isOpen()) allAppsDrawer.close();
        if (ambientOverlay != null && ambientOverlay.isAmbientVisible()) {
            handler.removeCallbacks(ambientSlideTicker);
            ambientOverlay.dismiss();
        }
        if (header != null) header.clearHeaderFocus();
        if (wasOnScreen && dockView != null && dockView.getItemCount() > 0 && dockView.getSelectedIndex() != 0) {
            dockView.selectIndex(0, true);
        }
        returnFocusToDock();
    }

    @Override
    protected void onStart() {
        super.onStart();
        try {
            if (dataHub != null) dataHub.start();
        } catch (Throwable ignored) { }
        if (liveStats != null) liveStats.start();
        if (usesWallpaper() && (wallpaperBmp == null || wallpaperBmp.isRecycled()) && wallpaperStore != null) {
            wallpaperStore.loadCurrentAsync();
        }
    }

    @Override
    protected void onResume() {
        com.bajee.stagelauncher.svc.BrightnessKeyService.setLauncherResumed(this, true);
        try { com.bajee.stagelauncher.svc.A11yWatchdog.check(this); } catch (Throwable ignored) { }
        super.onResume();
        isResumed = true;
        stoppedSinceResume = false;
        applyImmersiveFullscreen();
        updateClocks();

        handler.removeCallbacks(minuteClockTicker);
        long now = System.currentTimeMillis();
        handler.postDelayed(minuteClockTicker, 60_000L - (now % 60_000L) + 50L);

        resetIdleAmbientTimer();
        if (dataHub != null) {
            refreshDockAndActiveStage(false);
            refreshNowPlayingHeader();
        }
        if (wallpaperStore != null && usesWallpaper()) {
            wallpaperStore.maybeAutoRotate();
        }
    }

    @Override
    protected void onPause() {
        com.bajee.stagelauncher.svc.BrightnessKeyService.setLauncherResumed(this, false);
        isResumed = false;
        handler.removeCallbacks(minuteClockTicker);
        handler.removeCallbacks(idleAmbientRunnable);
        handler.removeCallbacks(ambientSlideTicker);
        super.onPause();
    }

    @Override
    protected void onStop() {
        super.onStop();
        stoppedSinceResume = true;
        handler.removeCallbacks(ambientSlideTicker);
        slideLoading = false;
        try {
            if (dataHub != null) dataHub.stop();
        } catch (Throwable ignored) { }
        if (liveStats != null) liveStats.stop();
        if (header != null) header.releaseBitmaps();
        if (ambientOverlay != null) {
            if (ambientOverlay.isAmbientVisible()) {
                ambientOverlay.dismissImmediate();
            }
            ambientOverlay.releaseBitmap();
        }
        MaliBitmapLoader.get(this).trimMemory();
    }

    @Override
    protected void onDestroy() {
        if (stateQueryRegistered) {
            try { unregisterReceiver(stateQueryReceiver); } catch (Throwable ignored) { }
            stateQueryRegistered = false;
        }
        handler.removeCallbacksAndMessages(null);
        dismissActiveDialog();
        if (liveStats != null) liveStats.shutdown();
        releaseWallpaper();
        super.onDestroy();
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN
                || level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            MaliBitmapLoader.get(this).trimMemory();
            if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
                DockIconFactory.clearCache();
                StageArt.clear();
                AmbientWashGenerator.trimCache();
                boundStageSig = "";
                dockSignature = "";
                if (ambientOverlay != null && !ambientOverlay.isAmbientVisible()) {
                    ambientOverlay.releaseBitmap();
                }
            }
            if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
                releaseWallpaper();
            }
        }
    }

    @Override
    public void onBackPressed() {
        // Stage is HOME: Back never exits. Key handling lives in dispatchKeyEvent.
        returnFocusToDock();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) applyImmersiveFullscreen();
    }

    // =========================================================================
    // View hierarchy
    // =========================================================================

    private FrameLayout buildStageHierarchy() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF07090F);
        root.setClipChildren(false);

        FrameLayout.LayoutParams fullLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);

        // 0. HD wallpaper (Bing daily / built-in), RGB_565 ~960 px, under the wash
        wallpaperView = new ImageView(this);
        wallpaperView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        wallpaperView.setAlpha(0f);
        root.addView(wallpaperView, fullLp);

        // 1. Tinted colour wash (crossfades per focused dock item)
        washLayer = new FrameLayout(this);
        root.addView(washLayer, fullLp);

        // Wash bitmaps are 320x180 RGB_565, baked off the UI thread and scaled up with filtering
        washBgA = new ImageView(this);
        washBgA.setScaleType(ImageView.ScaleType.FIT_XY);
        washBgA.setAlpha(0f);
        washBgA.setVisibility(View.INVISIBLE);
        washLayer.addView(washBgA, fullLp);

        washBgB = new ImageView(this);
        washBgB.setScaleType(ImageView.ScaleType.FIT_XY);
        washBgB.setAlpha(0f);
        washBgB.setVisibility(View.INVISIBLE);
        washLayer.addView(washBgB, fullLp);

        // 2. Cinema hero backdrop
        cinemaBackdropLayer = new FrameLayout(this);
        cinemaBackdropLayer.setAlpha(0f);
        cinemaBackdropLayer.setVisibility(View.GONE);
        root.addView(cinemaBackdropLayer, fullLp);

        heroBgA = new ImageView(this);
        heroBgA.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cinemaBackdropLayer.addView(heroBgA, fullLp);

        heroBgB = new ImageView(this);
        heroBgB.setScaleType(ImageView.ScaleType.CENTER_CROP);
        heroBgB.setAlpha(0f);
        cinemaBackdropLayer.addView(heroBgB, fullLp);

        cinemaVignetteView = new ImageView(this);
        cinemaVignetteView.setScaleType(ImageView.ScaleType.FIT_XY);
        cinemaVignetteView.setImageBitmap(AmbientWashGenerator.getCinemaVignette());
        cinemaVignetteView.setAlpha(0.24f);
        cinemaBackdropLayer.addView(cinemaVignetteView, fullLp);

        // 3. Bento stage
        bentoStageView = new BentoStageView(this, ui, new BentoStageView.Listener() {
            @Override
            public void onExecuteAction(String actionUri, String targetPackage) {
                executeHubAction(actionUri, targetPackage);
            }

            @Override
            public void onOpenPrimaryDockApp(StageModels.DockItem dockItem) {
                activateDockItem(dockItem);
            }

            @Override
            public void onSecondaryPillClicked(StageModels.DockItem dockItem) {
                handleSecondaryPillAction(dockItem);
            }

            @Override
            public void onOpenAllAppsDrawer() {
                openAllAppsDrawer();
            }

            @Override
            public void onEnterAmbientClock() {
                enterAmbientClock(false);
            }

            @Override
            public void onToggleDefaultHome() {
                // Never flips the Home role by itself: opens the system "Default home app" screen.
                executeHubAction("system:home_settings", null);
            }

            @Override
            public void onReturnClassicHome() {
                openClassicLiteHome();
            }

            @Override
            public void onBoostRamRequested() {
                performBoostRam();
            }
        });
        root.addView(bentoStageView, fullLp);

        // 4. Cinema stage
        cinemaStageView = new CinemaStageView(this, ui, new CinemaStageView.Listener() {
            @Override
            public void onHeroBackdropRequested(String backdropUrl) {
                loadAndCrossfadeHeroBackdrop(backdropUrl);
            }

            @Override
            public void onOpenCinemaItem(StageModels.CinemaItem item, StageModels.DockItem dockItem) {
                if (item != null) {
                    String pkg = !TextUtils.isEmpty(item.targetPackage)
                            ? item.targetPackage : (dockItem != null ? dockItem.packageName : null);
                    executeHubAction(item.deepLinkUrl, pkg);
                } else if (dockItem != null) {
                    activateDockItem(dockItem);
                }
            }

            @Override
            public void onOpenDockApp(StageModels.DockItem dockItem) {
                activateDockItem(dockItem);
            }
        });
        cinemaStageView.setVisibility(View.GONE);
        cinemaStageView.setAlpha(0f);
        root.addView(cinemaStageView, fullLp);

        // 5. Header row (greeting, weather, Now Playing, gauges, internet, quick actions)
        header = new HeaderOverlayView(this, ui, new HeaderOverlayView.Listener() {
            @Override
            public void onHeaderAction(String action) {
                handleHeaderAction(action);
            }
        });
        // Covers the top band (y 0..40) plus the right status column (clock, date, status card
        // and its tooltip, down to y ~190). Transparent: draws only its own glass pieces.
        FrameLayout.LayoutParams hLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, ui.s(200f), Gravity.TOP);
        root.addView(header, hLp);

        // 6. Bottom centred carousel dock
        dockView = new StageDockView(this, ui, new StageDockView.Listener() {
            @Override
            public void onDockItemSelected(int index, StageModels.DockItem item) {
                scheduleDockStageSwitch(item);
            }

            @Override
            public void onDockItemActivated(int index, StageModels.DockItem item) {
                activateDockItem(item);
            }
        });
        FrameLayout.LayoutParams dockLp = new FrameLayout.LayoutParams(
                ui.s(640f), ui.s(138f), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        dockLp.bottomMargin = ui.s(16f);
        root.addView(dockView, dockLp);

        // 7. Clock + date, top right, always. They live in the header's right status column
        // (under the quick actions, above the RAM / internet card) so the whole column shares
        // one right edge; updateClocks() keeps writing to these two views.
        topClockView = header.clockView();
        topDateView = header.dateView();

        // 8. All Apps drawer
        allAppsDrawer = new AllAppsDrawerView(this, ui, new AllAppsDrawerView.Listener() {
            @Override
            public void onLaunchPackage(String packageName) {
                executeHubAction(null, packageName);
            }

            @Override
            public void onReturnClassicHome() {
                openClassicLiteHome();
            }

            @Override
            public void onAppOptions(String packageName, String label) {
                showAppOptions(packageName, label);
            }

            @Override
            public void onDrawerClosed() {
            }
        });
        root.addView(allAppsDrawer, fullLp);

        // 9. Option sheets (Home Options, App options, pickers)
        quickMenuOverlay = new QuickMenuOverlayView(this, ui, new QuickMenuOverlayView.Listener() {
            @Override
            public void onMenuClosed() {
                resetIdleAmbientTimer();
            }
        });
        root.addView(quickMenuOverlay, fullLp);

        // 10. Ambient aerial clock (topmost)
        ambientOverlay = new AmbientClockOverlayView(this, ui);
        root.addView(ambientOverlay, fullLp);

        return root;
    }

    // =========================================================================
    // Data callbacks & stage binding
    // =========================================================================

    @Override
    public void onDataUpdated() {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                refreshDockAndActiveStage(false);
                refreshNowPlayingHeader();
            }
        });
    }

    @Override
    public void onSystemUpdated(final StageModels.SystemSnapshot snap) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                applySystemSnapshot(snap);
            }
        });
    }

    private void refreshDockAndActiveStage(boolean animateTransition) {
        List<StageModels.DockItem> dockItems = dataHub != null ? dataHub.getDockItems() : null;
        if (dockItems == null || dockItems.isEmpty()) {
            dockItems = buildEmergencyFallbackDock();
        }
        String sig = dockSignatureOf(dockItems);
        if (!sig.equals(dockSignature)) {
            dockSignature = sig;
            dockView.setItems(dockItems);
        }
        StageModels.DockItem selected = dockView.getSelectedItem();
        if (selected != null) {
            pendingDockItem = selected;
            crossfadeWash(selected);
            commitStageForDockItem(selected, animateTransition);
        }
        if (dataHub != null) applySystemSnapshot(dataHub.getSystemSnapshot());
    }

    private static String dockSignatureOf(List<StageModels.DockItem> items) {
        StringBuilder sb = new StringBuilder(items.size() * 24);
        for (StageModels.DockItem d : items) {
            sb.append(d.id).append('|').append(d.label).append('|').append(d.primaryTint).append(';');
        }
        return sb.toString();
    }

    private void scheduleDockStageSwitch(StageModels.DockItem item) {
        if (item == null) return;
        pendingDockItem = item;

        handler.removeCallbacks(applyWashRunnable);
        handler.postDelayed(applyWashRunnable, WASH_DEBOUNCE_MS);

        handler.removeCallbacks(bindStageRunnable);
        handler.postDelayed(bindStageRunnable, STAGE_BIND_DEBOUNCE_MS);
    }

    private void commitStageForDockItem(StageModels.DockItem item, boolean animateModeSwap) {
        if (item == null) return;

        boolean isCinema = (item.mode == StageModels.StageMode.CINEMA_HERO);
        StageModels.StageMode nextGroup = isCinema
                ? StageModels.StageMode.CINEMA_HERO : StageModels.StageMode.MEDIA_BENTO;

        try {
            if (isCinema) {
                List<StageModels.CinemaItem> cinemaItems = dataHub != null
                        ? dataHub.getCinemaItems(item.id) : new ArrayList<StageModels.CinemaItem>();
                String sig = "C|" + item.id + "|" + cinemaSig(cinemaItems);
                if (!sig.equals(boundStageSig)) {
                    boundStageSig = sig;
                    cinemaStageView.bind(item, cinemaItems);
                }
            } else {
                StageModels.BentoFeed feed = (item.mode == StageModels.StageMode.MEDIA_BENTO) ? feedFor(item) : null;
                StageModels.SystemSnapshot snap = dataHub != null ? dataHub.getSystemSnapshot() : null;
                List<StageModels.InstalledApp> apps = (item.mode == StageModels.StageMode.ALL_APPS_BENTO && dataHub != null)
                        ? dataHub.getAllInstalledApps() : null;
                String sig = "B|" + item.id + "|" + item.label + "|" + feedSig(feed) + "|" + (apps != null ? apps.size() : -1);
                if (!sig.equals(boundStageSig)) {
                    boundStageSig = sig;
                    bentoStageView.bind(item, feed, snap, apps);
                }
                currentHeroBackdropUrl = null;
            }
        } catch (Throwable ignored) {
            boundStageSig = "";
        }

        if (displayedModeGroup == nextGroup) {
            return;
        }
        displayedModeGroup = nextGroup;

        if (isCinema) {
            showViewSmooth(cinemaBackdropLayer, animateModeSwap, 230L, false);
            showViewSmooth(cinemaStageView, animateModeSwap, 200L, true);
            hideViewSmooth(bentoStageView, animateModeSwap, 160L);
            handler.removeCallbacks(hideBackdropForCinema);
            handler.postDelayed(hideBackdropForCinema, 320L);
        } else {
            handler.removeCallbacks(hideBackdropForCinema);
            restoreBackdropVisibility();
            hideViewSmooth(cinemaBackdropLayer, animateModeSwap, 230L);
            hideViewSmooth(cinemaStageView, animateModeSwap, 160L);
            showViewSmooth(bentoStageView, animateModeSwap, 200L, true);
        }
    }

    private static String cinemaSig(List<StageModels.CinemaItem> list) {
        if (list == null || list.isEmpty()) return "0";
        return list.size() + ":" + list.get(0).id + ":" + list.get(list.size() - 1).id;
    }

    private static String feedSig(StageModels.BentoFeed f) {
        if (f == null) return "null";
        StringBuilder sb = new StringBuilder();
        sb.append(f.statusBadge).append('#');
        for (StageModels.BentoCard c : f.topCards) {
            sb.append(c.id).append(':').append(c.title).append(':').append(c.badge)
                    .append(':').append(c.liveBitmap != null ? System.identityHashCode(c.liveBitmap) : 0).append(',');
        }
        sb.append('#');
        for (StageModels.BentoCard c : f.miniCards) {
            sb.append(c.id).append(':').append(c.title).append(':').append(c.badge)
                    .append(':').append(c.liveBitmap != null ? System.identityHashCode(c.liveBitmap) : 0).append(',');
        }
        return sb.toString();
    }

    // =========================================================================
    // Feeds for stages without live content (Settings tiles, simple per-app stage)
    // =========================================================================

    private StageModels.BentoFeed feedFor(StageModels.DockItem item) {
        String id = item.id != null ? item.id : "";
        if (StageDataHub.SETTINGS_ID.equals(id)) {
            return buildSettingsFeed(item);
        }
        if (("youtube".equals(id) || "tizentube".equals(id) || "smarttube".equals(id) || "spotify".equals(id) || "eshare".equals(id)) && dataHub != null) {
            return dataHub.getBentoFeed(id);
        }
        return buildAppFeed(item);
    }

    private final StageArt.Callback artReady = new StageArt.Callback() {
        @Override
        public void onArt(String key, Bitmap bmp) {
            handler.removeCallbacks(rebindAfterArt);
            handler.postDelayed(rebindAfterArt, 40L);
        }
    };

    private final Runnable rebindAfterArt = new Runnable() {
        @Override
        public void run() {
            StageModels.DockItem cur = dockView != null ? dockView.getSelectedItem() : null;
            if (cur != null && cur.mode == StageModels.StageMode.MEDIA_BENTO) {
                commitStageForDockItem(cur, false);
            }
        }
    };

    private Bitmap iconArt(String key, int iconRes, int accent, boolean mini) {
        String k = (mini ? "mi:" : "ic:") + key;
        Bitmap b = StageArt.getCached(k);
        if (b == null) {
            int w = mini ? ui.s(64f) : ui.s(288f);
            int h = mini ? ui.s(46f) : ui.s(284f);
            StageArt.requestIconCard(this, k, iconRes, accent, w, h, artReady);
        }
        return b;
    }

    private Bitmap appArt(String pkg, String label, int accent) {
        String k = "app:" + pkg;
        Bitmap b = StageArt.getCached(k);
        if (b == null) {
            StageArt.requestAppCard(this, k, pkg, label, accent, ui.s(288f), ui.s(284f), artReady);
        }
        return b;
    }

    private Bitmap appThumb(String pkg, String label) {
        String k = "th:" + pkg;
        Bitmap b = StageArt.getCached(k);
        if (b == null) {
            StageArt.requestAppThumb(this, k, pkg, label, ui.s(64f), ui.s(46f), artReady);
        }
        return b;
    }

    private StageModels.BentoFeed buildSettingsFeed(StageModels.DockItem item) {
        StageModels.SystemSnapshot snap = dataHub != null ? dataHub.getSystemSnapshot() : null;
        String net = (snap != null && !TextUtils.isEmpty(snap.networkName)) ? snap.networkName : "Network";
        int appCount = dataHub != null ? dataHub.getAllInstalledApps().size() : 0;

        List<StageModels.BentoCard> top = new ArrayList<StageModels.BentoCard>(3);
        top.add(new StageModels.BentoCard("set_tv", "SYSTEM", "Picture, sound, network and more", "TV Settings",
                "Open the TV's settings", null, iconArt("tv", R.drawable.ic_settings, 0xFF3A4A66, false),
                "system:settings", null, 0xFF3A4A66));
        top.add(new StageModels.BentoCard("set_wifi", "NETWORK", "Connect or switch Wi-Fi", "Wi-Fi",
                net, null, iconArt("wifi", R.drawable.ic_wifi, 0xFF1D4E89, false),
                "system:wifi", null, 0xFF1D4E89));
        top.add(new StageModels.BentoCard("set_bt", "AUDIO", "AirPods, speakers and remotes", "Bluetooth",
                "Pair a device", null, iconArt("bt", R.drawable.ic_bluetooth, 0xFF34408F, false),
                "system:bluetooth", null, 0xFF34408F));

        List<StageModels.BentoCard> mini = new ArrayList<StageModels.BentoCard>(4);
        mini.add(new StageModels.BentoCard("set_inputs", "INPUTS", "Inputs", "HDMI and sources", null, null,
                iconArt("inputs", R.drawable.ic_tv, 0xFF6B4A14, true), "system:inputs", null, 0xFF6B4A14));
        mini.add(new StageModels.BentoCard("set_apps", "APPS", "All Apps", appCount + " apps", null, null,
                iconArt("apps", R.drawable.ic_apps, 0xFF1E6B52, true), "system:all_apps", null, 0xFF1E6B52));
        mini.add(new StageModels.BentoCard("set_home", "HOME", "Home Options", "Wallpaper, name, apps", null, null,
                iconArt("home", R.drawable.ic_sliders, 0xFF6B2A5A, true), "stage:home_options", null, 0xFF6B2A5A));
        mini.add(new StageModels.BentoCard("set_ambient", "CLOCK", "Ambient Clock", "Aerial screensaver", null, null,
                iconArt("ambient", R.drawable.ic_time_night, 0xFF2A3570, true), "system:ambient", null, 0xFF2A3570));
        return new StageModels.BentoFeed("More settings", "Home Options", top, mini);
    }

    private StageModels.BentoFeed buildAppFeed(StageModels.DockItem item) {
        String pkg = item.packageName != null ? item.packageName : "";
        String label = item.label != null ? item.label : pkg;
        int tint = item.primaryTint;

        // Every card shows real app art (no placeholder glyph cards): the selected app first,
        // then the next apps in the dock. App options stay on MENU and the secondary pill.
        List<StageModels.BentoCard> top = new ArrayList<StageModels.BentoCard>(3);
        // This app is the one playing: its live session (real cover, title) leads its own stage
        StageModels.BentoCard live = (dataHub != null && !pkg.isEmpty()) ? dataHub.buildNowPlayingCard(pkg, tint) : null;
        if (live != null) top.add(live);
        top.add(new StageModels.BentoCard("app_open_" + pkg, "OPEN", "Press OK to open", label,
                "MENU for app options", null, pkg.isEmpty() ? null : appArt(pkg, label, tint),
                "app:" + pkg, pkg, tint));

        List<StageModels.BentoCard> mini = new ArrayList<StageModels.BentoCard>(4);
        List<StageModels.DockItem> dock = dataHub != null ? dataHub.getDockItems() : null;
        if (dock != null && !dock.isEmpty()) {
            int start = 0;
            for (int i = 0; i < dock.size(); i++) {
                if (dock.get(i).id.equals(item.id)) {
                    start = i + 1;
                    break;
                }
            }
            for (int n = 0; n < dock.size() && mini.size() < 4; n++) {
                StageModels.DockItem d = dock.get((start + n) % dock.size());
                if (d.packageName == null || d.id.equals(item.id)
                        || d.mode == StageModels.StageMode.SYSTEM_BENTO
                        || d.mode == StageModels.StageMode.ALL_APPS_BENTO
                        || StageDataHub.SETTINGS_ID.equals(d.id)) continue;
                if (top.size() < 3) {
                    top.add(new StageModels.BentoCard("upnext_" + d.packageName, "UP NEXT", "Press OK to open", d.label,
                            "In your dock", null, appArt(d.packageName, d.label, d.primaryTint),
                            "app:" + d.packageName, d.packageName, d.primaryTint));
                } else {
                    mini.add(new StageModels.BentoCard("next_" + d.packageName, "APP", d.label, "Open", null, null,
                            appThumb(d.packageName, d.label), "app:" + d.packageName, d.packageName, d.primaryTint));
                }
            }
        }
        if (top.size() > 3) top = new ArrayList<StageModels.BentoCard>(top.subList(0, 3));
        return new StageModels.BentoFeed("More in your dock", "App options", top, mini);
    }

    // =========================================================================
    // Background: wallpaper + wash
    // =========================================================================

    private int bgMode() {
        int m = uiPrefs != null ? uiPrefs.getInt(KEY_BG_MODE, BG_WASH) : BG_WASH;
        return (m < BG_WASH || m > BG_WALL) ? BG_WASH : m;
    }

    /** The vivid per-app colour wash (video look) becomes the default once; wallpaper stays an option. */
    private void migrateBackgroundDefault() {
        try {
            if (uiPrefs != null && !uiPrefs.getBoolean(KEY_BG_WASH_DEFAULT_V2, false)) {
                uiPrefs.edit().putInt(KEY_BG_MODE, BG_WASH).putBoolean(KEY_BG_WASH_DEFAULT_V2, true).apply();
            }
        } catch (Throwable ignored) { }
    }

    private boolean usesWallpaper() {
        int m = bgMode();
        return m == BG_WALL_WASH || m == BG_WALL || (uiPrefs != null && uiPrefs.getBoolean(KEY_AMBIENT_WALL, false));
    }

    private void applyBackgroundMode(boolean announce) {
        int m = bgMode();
        boolean showWall = (m == BG_WALL_WASH || m == BG_WALL);
        if (showWall) {
            wallpaperView.setVisibility(View.VISIBLE);
            if (wallpaperBmp != null && !wallpaperBmp.isRecycled()) {
                wallpaperView.setAlpha(1f);
            } else if (wallpaperStore != null) {
                wallpaperStore.loadCurrentAsync();
            }
        } else {
            wallpaperView.setVisibility(View.GONE);
        }
        if (m == BG_WALL) {
            washLayer.setVisibility(View.GONE);
        } else {
            washLayer.setVisibility(View.VISIBLE);
            washLayer.setAlpha(m == BG_WALL_WASH ? 0.66f : 1f);
        }
        if (!usesWallpaper()) releaseWallpaper();
        if (announce) toast("Background: " + BG_LABELS[Math.max(0, Math.min(2, m))]);
    }

    private void restoreBackdropVisibility() {
        int m = bgMode();
        washLayer.setVisibility(m == BG_WALL ? View.GONE : View.VISIBLE);
        wallpaperView.setVisibility((m == BG_WALL_WASH || m == BG_WALL) ? View.VISIBLE : View.GONE);
    }

    private void applyWallpaperBitmap(Bitmap bmp) {
        if (bmp == null || bmp.isRecycled()) return;
        if (!usesWallpaper()) {
            bmp.recycle();
            return;
        }
        final Bitmap prev = wallpaperBmp;
        wallpaperBmp = bmp;
        wallpaperView.setImageBitmap(bmp);
        wallpaperView.animate().cancel();
        wallpaperView.animate().alpha(1f).setDuration(420L).setInterpolator(UiScale.SOFT_EASE).start();
        if (ambientOverlay != null) {
            boolean ambWall = uiPrefs.getBoolean(KEY_AMBIENT_WALL, false);
            ambientOverlay.setCustomBackdrop(ambWall ? bmp : null);
        }
        if (prev != null && prev != bmp) {
            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (prev != wallpaperBmp && !prev.isRecycled()) prev.recycle();
                }
            }, 600L);
        }
    }

    private void releaseWallpaper() {
        if (ambientOverlay != null) ambientOverlay.setCustomBackdrop(null);
        if (wallpaperView != null) {
            wallpaperView.animate().cancel();
            wallpaperView.setImageDrawable(null);
            wallpaperView.setAlpha(0f);
        }
        if (wallpaperBmp != null && !wallpaperBmp.isRecycled()) wallpaperBmp.recycle();
        wallpaperBmp = null;
    }

    /** Crossfades the background to the item's colour wash (baked off the UI thread, cached per app). */
    private void crossfadeWash(final StageModels.DockItem item) {
        if (item == null || washBgA == null) return;
        final String key = AmbientWashGenerator.washKey(item);
        if (key.equals(currentWashKey)) return;
        washWantedKey = key;
        Bitmap ready = AmbientWashGenerator.peekWash(key);
        if (ready != null) {
            showWash(key, ready);
        } else {
            AmbientWashGenerator.requestWash(this, item, new AmbientWashGenerator.WashCallback() {
                @Override
                public void onWash(String k, Bitmap bmp) {
                    // Only the latest selection wins: holding Left/Right never queues stale fades
                    if (k.equals(washWantedKey) && !isFinishing()) showWash(k, bmp);
                }
            });
        }
        // Neighbours next, so moving one step along the dock is instant
        try {
            List<StageModels.DockItem> items = dataHub != null ? dataHub.getDockItems() : null;
            if (items != null && dockView != null) {
                AmbientWashGenerator.prebakeAround(this, items, dockView.getSelectedIndex(), 2);
            }
        } catch (Throwable ignored) { }
    }

    private void showWash(String key, Bitmap bmp) {
        if (bmp == null || bmp.isRecycled() || key.equals(currentWashKey)) return;
        boolean first = currentWashKey.isEmpty();
        currentWashKey = key;
        // The layer that is more visible right now stays underneath; the other fades in on top
        float aAlpha = washBgA.getVisibility() == View.VISIBLE ? washBgA.getAlpha() : 0f;
        float bAlpha = washBgB.getVisibility() == View.VISIBLE ? washBgB.getAlpha() : 0f;
        final ImageView incoming = (aAlpha >= bAlpha) ? washBgB : washBgA;
        final ImageView outgoing = (incoming == washBgA) ? washBgB : washBgA;
        washAOnTop = (incoming == washBgA);

        incoming.animate().cancel();
        outgoing.animate().cancel();
        incoming.setImageBitmap(bmp);
        incoming.setVisibility(View.VISIBLE);
        incoming.bringToFront();
        if (first) {
            incoming.setAlpha(0f);
            incoming.animate().alpha(1f).setDuration(WASH_FADE_MS + 120L).setInterpolator(UiScale.SOFT_EASE).start();
            outgoing.setAlpha(0f);
            outgoing.setVisibility(View.INVISIBLE);
            return;
        }
        incoming.setAlpha(0f);
        // Outgoing stays opaque underneath while the new wash fades in (no dark dip mid-fade),
        // then it is hidden: one full-screen layer less for the Mali-400.
        incoming.animate().alpha(1f).setDuration(WASH_FADE_MS).setInterpolator(UiScale.SOFT_EASE)
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        if (incoming.getAlpha() > 0.98f) {
                            outgoing.setVisibility(View.INVISIBLE);
                            outgoing.setAlpha(0f);
                            outgoing.setImageDrawable(null);
                        }
                    }
                }).start();
    }

    private void loadAndCrossfadeHeroBackdrop(final String url) {
        if (TextUtils.isEmpty(url)) {
            heroLoaded = false;
            restoreBackdropVisibility();
            heroBgA.animate().alpha(0f).setDuration(200L).start();
            heroBgB.animate().alpha(0f).setDuration(200L).start();
            cinemaVignetteView.animate().alpha(1f).setDuration(200L).start();
            currentHeroBackdropUrl = null;
            return;
        }
        if (url.equals(currentHeroBackdropUrl)) return;
        currentHeroBackdropUrl = url;

        MaliBitmapLoader.get(this).loadHeroBackdrop(url, new MaliBitmapLoader.ImageCallback() {
            @Override
            public void onLoaded(String key, Bitmap bmp) {
                if (!url.equals(currentHeroBackdropUrl) || bmp == null || bmp.isRecycled()) return;
                ImageView incoming = heroAOnTop ? heroBgB : heroBgA;
                ImageView outgoing = heroAOnTop ? heroBgA : heroBgB;
                heroAOnTop = !heroAOnTop;

                incoming.animate().cancel();
                outgoing.animate().cancel();
                incoming.setImageBitmap(bmp);
                incoming.setAlpha(0f);
                incoming.bringToFront();
                cinemaVignetteView.bringToFront();
                cinemaVignetteView.animate().alpha(0.22f).setDuration(220L).start();

                incoming.animate().alpha(1f).setDuration(240L).setInterpolator(UiScale.SOFT_EASE).start();
                outgoing.animate().alpha(0f).setDuration(260L).setInterpolator(UiScale.SOFT_EASE).start();
                heroLoaded = true;
                handler.removeCallbacks(hideBackdropForCinema);
                handler.postDelayed(hideBackdropForCinema, 320L);
            }
        });
    }

    private void showViewSmooth(View v, boolean animate, long durationMs, boolean subtleSlide) {
        v.animate().cancel();
        v.setVisibility(View.VISIBLE);
        if (!animate) {
            v.setAlpha(1f);
            v.setTranslationY(0f);
            return;
        }
        if (subtleSlide) {
            v.setTranslationY(ui.vPx(9f));
        }
        v.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(durationMs)
                .setInterpolator(UiScale.EASE_OUT)
                .start();
    }

    private void hideViewSmooth(final View v, boolean animate, long durationMs) {
        v.animate().cancel();
        if (!animate) {
            v.setAlpha(0f);
            v.setVisibility(View.GONE);
            return;
        }
        v.animate()
                .alpha(0f)
                .setDuration(durationMs)
                .setInterpolator(UiScale.SOFT_EASE)
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        if (v.getAlpha() < 0.03f) {
                            v.setVisibility(View.GONE);
                        }
                    }
                })
                .start();
    }

    // =========================================================================
    // Header: snapshot, clock, greeting, Now Playing
    // =========================================================================

    private void applySystemSnapshot(StageModels.SystemSnapshot snap) {
        if (snap == null) return;
        try {
            bentoStageView.updateSystemSnapshot(snap);
        } catch (Throwable ignored) { }
        ambientOverlay.updateClockAndSnapshot(clockFormat.format(new Date()), snap);

        // Weather pill
        boolean known = dataHub != null && dataHub.isWeatherKnown();
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        String city = !TextUtils.isEmpty(snap.cityLabel) ? snap.cityLabel : "Kutus";
        String wx = known ? (snap.tempCelsius + "\u00B0  " + snap.conditionText + "  \u00B7  " + city) : city;
        header.setWeather(wx, known ? weatherIconRes(snap.conditionText, hour) : 0);
        if (manualWeatherPending && known && !wx.equals(lastWeatherShown)) {
            manualWeatherPending = false;
            toast("Weather: " + snap.tempCelsius + "\u00B0 " + snap.conditionText);
        }
        lastWeatherShown = wx;

        // USB quick button + plug-in toast
        boolean usb = snap.usbConnected;
        String usbLabel = !TextUtils.isEmpty(snap.usbLabel) ? snap.usbLabel : "USB Drive";
        header.setUsb(usb, usbLabel);
        if (usbKnown && usb != usbWasPresent) {
            toast(usb ? (usbLabel + " connected \u00B7 open it from the USB icon, top right") : "USB drive removed");
        }
        usbKnown = true;
        usbWasPresent = usb;

        refreshNowPlayingHeader();
    }

    private void refreshNowPlayingHeader() {
        if (header == null) return;
        try {
            StageModels.SystemSnapshot snap = dataHub != null ? dataHub.getSystemSnapshot() : null;
            boolean playing = snap != null && snap.musicPlaying;
            boolean paused = dataHub != null && dataHub.isMediaPausedRecent();
            boolean idle = !(playing || paused);
            if (idle) {
                String last = dataHub != null ? dataHub.getLastMediaPkg() : null;
                header.setNowPlaying(null, last != null ? appIcon(last) : null, false, true,
                        last != null ? appLabel(last) : null, null);
            } else {
                String pkg = snap != null ? snap.nowPlayingPkg : null;
                String title = snap != null ? snap.nowPlayingTitle : null;
                if (snap != null && !TextUtils.isEmpty(snap.nowPlayingArtist) && !TextUtils.isEmpty(title)) {
                    title = title + "  \u00B7  " + snap.nowPlayingArtist;
                }
                // Real cover only; when the session has none the pill shows the playing app's icon
                Bitmap art = dataHub != null ? dataHub.getNowPlayingSessionArt() : null;
                header.setNowPlaying(art, !TextUtils.isEmpty(pkg) ? appIcon(pkg) : null, playing, false,
                        !TextUtils.isEmpty(pkg) ? appLabel(pkg) : null, title);
            }
        } catch (Throwable ignored) { }
    }

    private String appLabel(String pkg) {
        if (pkg == null) return "";
        String c = labelCache.get(pkg);
        if (c != null) return c;
        String label = pkg;
        try {
            PackageManager pm = getPackageManager();
            CharSequence cs = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0));
            if (cs != null && cs.length() > 0) label = cs.toString();
        } catch (Throwable ignored) { }
        if ("io.gh.reisxd.tizentube.cobalt".equals(pkg)) label = "YouTube";
        if ("org.smarttube.stable".equals(pkg)) label = "SmartTube";
        labelCache.put(pkg, label);
        return label;
    }

    private Drawable appIcon(String pkg) {
        if (pkg == null) return null;
        if (iconCache.containsKey(pkg)) return iconCache.get(pkg);
        Drawable d = null;
        if ("io.gh.reisxd.tizentube.cobalt".equals(pkg)) {
            try {
                Bitmap sq = DockIconFactory.getAppSquircle(this, pkg, "YouTube");
                if (sq != null) d = new android.graphics.drawable.BitmapDrawable(getResources(), sq);
            } catch (Throwable ignored) { }
        }
        if (d == null) {
            try {
                d = getPackageManager().getApplicationIcon(pkg);
            } catch (Throwable ignored) { }
        }
        if (iconCache.size() > 12) iconCache.clear();
        iconCache.put(pkg, d);
        return d;
    }

    private void updateClocks() {
        Date now = new Date();
        String hhMm = clockFormat.format(now);
        topClockView.setText(hhMm);
        topDateView.setText(dateFormat.format(now));

        StageModels.SystemSnapshot snap = dataHub != null ? dataHub.getSystemSnapshot() : null;
        ambientOverlay.updateClockAndSnapshot(hhMm, snap);
        try {
            cinemaStageView.refreshLiveEndTime();
        } catch (Throwable ignored) { }
        updateGreeting();
    }

    private void updateGreeting() {
        int hr = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        String part;
        int icon;
        if (hr >= 5 && hr < 12) {
            part = "Good morning";
            icon = R.drawable.ic_time_morning;
        } else if (hr >= 12 && hr < 17) {
            part = "Good afternoon";
            icon = R.drawable.ic_time_afternoon;
        } else if (hr >= 17 && hr < 20) {
            part = "Good evening";
            icon = R.drawable.ic_time_evening;
        } else if (hr >= 20) {
            part = "Good evening";
            icon = R.drawable.ic_time_night;
        } else {
            part = "Good night";
            icon = R.drawable.ic_time_night;
        }
        header.setGreeting(part + ", " + userName(), icon);
    }

    private String userName() {
        String n = uiPrefs != null ? uiPrefs.getString(KEY_USER_NAME, "Bajee") : "Bajee";
        return TextUtils.isEmpty(n) ? "Bajee" : n;
    }

    private static int weatherIconRes(String cond, int hour) {
        String c = cond != null ? cond.toLowerCase(Locale.US) : "";
        boolean night = (hour >= 19 || hour < 6);
        if (c.contains("thunder") || c.contains("storm")) return R.drawable.ic_wx_storm;
        if (c.contains("rain") || c.contains("shower") || c.contains("drizzle")) return R.drawable.ic_wx_rain;
        if (c.contains("partly")) return R.drawable.ic_wx_partly;
        if (c.contains("cloud") || c.contains("mist") || c.contains("fog")) return R.drawable.ic_wx_cloud;
        if (c.contains("clear") || c.contains("sun")) return night ? R.drawable.ic_wx_moon : R.drawable.ic_wx_sun;
        return R.drawable.ic_wx_partly;
    }

    private void handleHeaderAction(String action) {
        if (action == null) return;
        switch (action) {
            case HeaderOverlayView.A_GREETING:
                showNameDialog();
                break;
            case HeaderOverlayView.A_WEATHER:
                refreshWeatherManual();
                break;
            case HeaderOverlayView.A_NOW_OPEN: {
                StageModels.SystemSnapshot snap = dataHub != null ? dataHub.getSystemSnapshot() : null;
                if (!header.isNowIdle() && snap != null && !TextUtils.isEmpty(snap.nowPlayingPkg)) {
                    executeHubAction(null, snap.nowPlayingPkg);
                } else {
                    openLastMediaApp();
                }
                break;
            }
            case HeaderOverlayView.A_PLAY:
                if (header.isNowIdle() && (dataHub == null || !dataHub.hasMediaSession())) {
                    openLastMediaApp();
                } else {
                    executeHubAction("media:play_pause", null);
                }
                break;
            case HeaderOverlayView.A_PREV:
            case HeaderOverlayView.A_NEXT:
                if (!header.isNowIdle() || (dataHub != null && dataHub.hasMediaSession())) {
                    executeHubAction(action, null);
                }
                break;
            case HeaderOverlayView.A_STATS:
                focusDockItemById("system_hub");
                break;
            case HeaderOverlayView.A_NET:
            case HeaderOverlayView.A_WIFI:
                executeHubAction("system:wifi", null);
                break;
            case HeaderOverlayView.A_BLUETOOTH:
                executeHubAction("system:bluetooth", null);
                break;
            case HeaderOverlayView.A_USB:
                executeHubAction("system:usb", null);
                break;
            case HeaderOverlayView.A_BOOST:
                performBoostRam();
                break;
            case HeaderOverlayView.A_WALLPAPER:
                nextWallpaper();
                break;
            default:
                break;
        }
    }

    private void openLastMediaApp() {
        String last = dataHub != null ? dataHub.getLastMediaPkg() : null;
        if (last != null) {
            executeHubAction(null, last);
        } else {
            openAllAppsDrawer();
        }
    }

    private void focusDockItemById(String id) {
        if (dockView == null || id == null) return;
        List<StageModels.DockItem> items = dataHub != null ? dataHub.getDockItems() : null;
        if (items == null) return;
        for (int i = 0; i < items.size(); i++) {
            if (id.equals(items.get(i).id)) {
                header.clearHeaderFocus();
                dockView.selectIndex(i, true);
                returnFocusToDock();
                return;
            }
        }
    }

    // =========================================================================
    // Keys
    // =========================================================================

    private static boolean isOkKey(int k) {
        return k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER;
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int keyCode = event.getKeyCode();
        int action = event.getAction();

        // System volume and CH+/CH- brightness keys pass untouched
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP
                || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
                || keyCode == KeyEvent.KEYCODE_VOLUME_MUTE
                || keyCode == KeyEvent.KEYCODE_CHANNEL_UP
                || keyCode == KeyEvent.KEYCODE_CHANNEL_DOWN
                || keyCode == KeyEvent.KEYCODE_HOME
                || keyCode == KeyEvent.KEYCODE_POWER) {
            return super.dispatchKeyEvent(event);
        }

        try {
            return handleKey(event, keyCode, action);
        } catch (Throwable t) {
            // A key must never crash HOME
            return true;
        }
    }

    private boolean handleKey(KeyEvent event, int keyCode, int action) {
        if (KEY_DEBUG) android.util.Log.d("StageKey", "a=" + action + " k=" + keyCode + " rep=" + event.getRepeatCount()
                + " held=" + (event.getEventTime() - event.getDownTime()) + " dev=" + event.getDeviceId() + " flags=" + event.getFlags());
        if (action == KeyEvent.ACTION_UP && swallowUpKey == keyCode) {
            swallowUpKey = -1;
            if (isOkKey(keyCode) && allAppsDrawer != null && allAppsDrawer.isOpen()) {
                allAppsDrawer.resetLongPress();
            }
            return true;
        }

        resetIdleAmbientTimer();

        // 1. Ambient clock: any key wakes
        if (ambientOverlay != null && ambientOverlay.isAmbientVisible()) {
            if (action == KeyEvent.ACTION_DOWN) {
                handler.removeCallbacks(ambientSlideTicker);
                ambientOverlay.dismiss();
                swallowUpKey = keyCode;
            }
            return true;
        }

        // Key repeat: IR remotes send a repeat ~100 ms into an ordinary press, which made one press
        // move two items. Ignore repeats until the key is really held, then step at a steady pace.
        if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() > 0 && isDirectionalKey(keyCode)) {
            long now = SystemClock.uptimeMillis();
            if (event.getEventTime() - event.getDownTime() < KEY_HOLD_BEFORE_REPEAT_MS
                    || now - lastRepeatStepAt < KEY_REPEAT_THROTTLE_MS) {
                return true;
            }
            lastRepeatStepAt = now;
        } else if (action == KeyEvent.ACTION_DOWN && isDirectionalKey(keyCode)) {
            // Some IR receivers report a repeat as UP + a new DOWN: a second press of the same
            // arrow within 120 ms of letting go is not a human double tap, so drop it.
            if (keyCode == lastDirUpKey && event.getEventTime() - lastDirUpAt < KEY_BOUNCE_MS) {
                return true;
            }
            lastRepeatStepAt = SystemClock.uptimeMillis();
        } else if (action == KeyEvent.ACTION_UP && isDirectionalKey(keyCode)) {
            lastDirUpKey = keyCode;
            lastDirUpAt = event.getEventTime();
        }

        // 2. Option sheet
        if (quickMenuOverlay != null && quickMenuOverlay.isOpen()) {
            if (action == KeyEvent.ACTION_DOWN) {
                if (isOkKey(keyCode) && event.getRepeatCount() > 0) {
                    swallowUpKey = keyCode; // held OK that opened the sheet: ignore repeats
                    return true;
                }
                if (isOkKey(keyCode)) swallowUpKey = keyCode;
                quickMenuOverlay.handleKeyDown(keyCode);
            } else if (isOkKey(keyCode) && allAppsDrawer != null && allAppsDrawer.isOpen()) {
                allAppsDrawer.resetLongPress();
            }
            return true;
        }

        // 3. All Apps drawer (uses OK down/up for hold-OK app options)
        if (allAppsDrawer != null && allAppsDrawer.isOpen()) {
            return allAppsDrawer.handleKeyEvent(event);
        }

        if (action != KeyEvent.ACTION_DOWN) {
            return true; // consume all UPs (incl. Back): HOME never finishes on Back
        }

        // Held OK must not launch the same thing over and over
        if (isOkKey(keyCode)) {
            swallowUpKey = keyCode;
            if (event.getRepeatCount() > 0) return true;
        }

        // 4. Hardware media keys
        if (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || keyCode == KeyEvent.KEYCODE_MEDIA_PLAY || keyCode == KeyEvent.KEYCODE_MEDIA_PAUSE) {
            executeHubAction("media:play_pause", null);
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_MEDIA_NEXT) {
            executeHubAction("media:next", null);
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_MEDIA_PREVIOUS) {
            executeHubAction("media:prev", null);
            return true;
        }

        // 5. MENU: app options on a dock app, Home Options everywhere else
        if (keyCode == KeyEvent.KEYCODE_MENU || keyCode == KeyEvent.KEYCODE_SETTINGS) {
            StageModels.DockItem sel = dockView.getSelectedItem();
            if (keyCode == KeyEvent.KEYCODE_MENU && dockView.isDockFocused() && !header.hasHeaderFocus()
                    && sel != null && isAppDockItem(sel)) {
                showAppOptions(sel.packageName, sel.label);
            } else {
                showHomeOptions();
            }
            return true;
        }

        // 6. Back: header / stage -> dock; on the dock it does nothing
        if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) {
            if (header.hasHeaderFocus() || !dockView.isDockFocused()) {
                returnFocusToDock();
            }
            return true;
        }

        // 7. Header row
        if (header.hasHeaderFocus()) {
            boolean stay = header.handleKeyDown(keyCode);
            if (!stay) enterStageFromHeader();
            return true;
        }

        // 8. Dock
        if (dockView.isDockFocused()) {
            consecutiveStageUps = 0;
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                dockView.step(-1);
            } else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                dockView.step(1);
            } else if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                moveFocusIntoActiveStage();
            } else if (isOkKey(keyCode)) {
                dockView.activateCurrent();
            }
            return true;
        }

        // 9. Stage (bento or cinema)
        StageModels.DockItem current = dockView.getSelectedItem();
        boolean isCinema = (current != null && current.mode == StageModels.StageMode.CINEMA_HERO);
        View stage = isCinema ? cinemaStageView : bentoStageView;
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            int before = readFocusZone(stage, isCinema);
            boolean consumed = isCinema ? cinemaStageView.handleKeyDown(keyCode) : bentoStageView.handleKeyDown(keyCode);
            int after = readFocusZone(stage, isCinema);
            consecutiveStageUps++;
            boolean atTop = (before != Integer.MIN_VALUE)
                    ? (before == after)
                    : (consecutiveStageUps >= 3);
            if (!consumed) {
                returnFocusToDock();
            } else if (atTop) {
                moveFocusToHeader();
            }
            return true;
        }
        consecutiveStageUps = 0;
        boolean consumed = isCinema ? cinemaStageView.handleKeyDown(keyCode) : bentoStageView.handleKeyDown(keyCode);
        if (!consumed) {
            returnFocusToDock();
        }
        return true;
    }

    /** Reads the stage's private focus zone (Integer.MIN_VALUE if unavailable) to detect "Up at the top row". */
    private static int readFocusZone(View stage, boolean cinema) {
        try {
            if (!zoneFieldsResolved) {
                zoneFieldsResolved = true;
                try {
                    bentoZoneField = BentoStageView.class.getDeclaredField("focusZone");
                    bentoZoneField.setAccessible(true);
                } catch (Throwable ignored) {
                    bentoZoneField = null;
                }
                try {
                    cinemaZoneField = CinemaStageView.class.getDeclaredField("focusZone");
                    cinemaZoneField.setAccessible(true);
                } catch (Throwable ignored) {
                    cinemaZoneField = null;
                }
            }
            Field f = cinema ? cinemaZoneField : bentoZoneField;
            if (f == null) return Integer.MIN_VALUE;
            return f.getInt(stage);
        } catch (Throwable t) {
            return Integer.MIN_VALUE;
        }
    }

    private void moveFocusIntoActiveStage() {
        StageModels.DockItem current = dockView.getSelectedItem();
        if (current == null) return;

        handler.removeCallbacks(bindStageRunnable);
        commitStageForDockItem(current, false);

        dockView.setDockFocused(false);
        header.clearHeaderFocus();
        consecutiveStageUps = 0;
        if (current.mode == StageModels.StageMode.CINEMA_HERO) {
            bentoStageView.clearStageFocus();
            cinemaStageView.enterFromDock();
        } else {
            cinemaStageView.clearStageFocus();
            bentoStageView.enterFromDock();
        }
    }

    private void moveFocusToHeader() {
        bentoStageView.clearStageFocus();
        cinemaStageView.clearStageFocus();
        dockView.setDockFocused(false);
        consecutiveStageUps = 0;
        header.enter();
    }

    /** Down from the header lands on the top row of the stage. */
    private void enterStageFromHeader() {
        StageModels.DockItem current = dockView.getSelectedItem();
        if (current == null) {
            returnFocusToDock();
            return;
        }
        dockView.setDockFocused(false);
        consecutiveStageUps = 0;
        if (current.mode == StageModels.StageMode.CINEMA_HERO) {
            bentoStageView.clearStageFocus();
            cinemaStageView.enterFromDock();
        } else {
            cinemaStageView.clearStageFocus();
            bentoStageView.enterFromDock();
            for (int i = 0; i < 3; i++) {
                bentoStageView.handleKeyDown(KeyEvent.KEYCODE_DPAD_UP);
            }
        }
    }

    private void returnFocusToDock() {
        if (bentoStageView == null) return;
        bentoStageView.clearStageFocus();
        cinemaStageView.clearStageFocus();
        if (header != null) header.clearHeaderFocus();
        dockView.setDockFocused(true);
        consecutiveStageUps = 0;
    }

    private static boolean isAppDockItem(StageModels.DockItem d) {
        if (d == null || TextUtils.isEmpty(d.packageName)) return false;
        if (d.mode == StageModels.StageMode.SYSTEM_BENTO || d.mode == StageModels.StageMode.ALL_APPS_BENTO) return false;
        return !StageDataHub.SETTINGS_ID.equals(d.id);
    }

    // =========================================================================
    // Actions
    // =========================================================================

    private void activateDockItem(StageModels.DockItem item) {
        if (item == null) return;
        if ("all_apps".equals(item.id) || item.mode == StageModels.StageMode.ALL_APPS_BENTO) {
            openAllAppsDrawer();
            return;
        }
        if ("system_hub".equals(item.id) || item.mode == StageModels.StageMode.SYSTEM_BENTO) {
            performBoostRam();
            return;
        }
        if (StageDataHub.SETTINGS_ID.equals(item.id)) {
            executeHubAction("system:settings", null);
            return;
        }
        if ("classic_home".equals(item.id) || CLASSIC_PKG.equals(item.packageName)) {
            openClassicLiteHome();
            return;
        }
        executeHubAction(null, item.packageName);
    }

    private void handleSecondaryPillAction(StageModels.DockItem item) {
        if (item == null) return;
        if (item.mode == StageModels.StageMode.SYSTEM_BENTO) {
            showHomeOptions();
        } else if (item.mode == StageModels.StageMode.ALL_APPS_BENTO) {
            openAllAppsDrawer();
        } else if (StageDataHub.SETTINGS_ID.equals(item.id)) {
            showHomeOptions();
        } else if (item.mode == StageModels.StageMode.MEDIA_BENTO) {
            String id = item.id != null ? item.id : "";
            if ("youtube".equals(id) || "tizentube".equals(id) || "smarttube".equals(id) || "spotify".equals(id) || "eshare".equals(id)) {
                if ("spotify".equals(id) && dataHub != null && dataHub.isPlayingFrom(item.packageName)) {
                    executeHubAction("media:play_pause", item.packageName);
                } else if (dataHub != null) {
                    dataHub.refreshAll();
                    toast("Refreshing " + item.label + " feed\u2026");
                }
            } else {
                showAppOptions(item.packageName, item.label);
            }
        }
    }

    private void openAllAppsDrawer() {
        List<StageModels.InstalledApp> apps = dataHub != null
                ? dataHub.getAllInstalledApps() : new ArrayList<StageModels.InstalledApp>();
        header.clearHeaderFocus();
        allAppsDrawer.open(apps);
    }

    private void enterAmbientClock(boolean immediate) {
        String hhMm = clockFormat.format(new Date());
        StageModels.SystemSnapshot snap = dataHub != null ? dataHub.getSystemSnapshot() : null;
        boolean ambWall = uiPrefs.getBoolean(KEY_AMBIENT_WALL, false);
        ambientOverlay.setCustomBackdrop(ambWall && wallpaperBmp != null && !wallpaperBmp.isRecycled() ? wallpaperBmp : null);
        ambientOverlay.updateClockAndSnapshot(hhMm, snap);
        ambientOverlay.show(immediate);
        // Resting screen: a new HD photo every SLIDE_INTERVAL_MS while nobody touches the remote
        handler.removeCallbacks(ambientSlideTicker);
        if (uiPrefs.getBoolean(KEY_AMBIENT_SLIDES, true)) {
            handler.postDelayed(ambientSlideTicker, immediate ? 8_000L : SLIDE_FIRST_MS);
        }
    }

    private static final long SLIDE_FIRST_MS = 25_000L;
    private static final long SLIDE_INTERVAL_MS = 60_000L;
    private static final String KEY_AMBIENT_SLIDES = "ambient_slideshow";
    private boolean slideLoading = false;

    private final Runnable ambientSlideTicker = new Runnable() {
        @Override
        public void run() {
            if (ambientOverlay == null || !ambientOverlay.isAmbientVisible() || wallpaperStore == null) return;
            if (!slideLoading) {
                slideLoading = true;
                wallpaperStore.nextSlideAsync(new WallpaperStore.SlideCallback() {
                    @Override
                    public void onSlide(Bitmap bmp) {
                        slideLoading = false;
                        if (bmp == null) return;
                        if (ambientOverlay != null && ambientOverlay.isAmbientVisible()) {
                            ambientOverlay.showSlide(bmp);
                        } else if (!bmp.isRecycled()) {
                            bmp.recycle();
                        }
                    }
                });
            }
            handler.postDelayed(this, SLIDE_INTERVAL_MS);
        }
    };

    private void performBoostRam() {
        if (dataHub == null) return;
        toast("\u26A1 Boosting RAM\u2026 (music keeps playing)");
        dataHub.boostRamAsync(new StageDataHub.BoostCallback() {
            @Override
            public void onBoosted(int freedMb, int freeNowMb) {
                applySystemSnapshot(dataHub.getSystemSnapshot());
                if (liveStats != null) liveStats.pokeNow();
                String msg = (freedMb > 0)
                        ? ("\u26A1 RAM boosted: freed " + freedMb + " MB (" + freeNowMb + " MB free)")
                        : ("\u26A1 RAM already clean (" + freeNowMb + " MB free, audio protected)");
                toast(msg);
            }
        });
    }

    private void nextWallpaper() {
        if (wallpaperStore == null) return;
        if (bgMode() == BG_WASH) {
            uiPrefs.edit().putInt(KEY_BG_MODE, BG_WALL_WASH).apply();
            applyBackgroundMode(false);
        }
        wallpaperStore.nextWallpaper(false);
    }

    private void refreshWeatherManual() {
        if (dataHub == null) return;
        manualWeatherPending = true;
        lastWeatherShown = "";
        dataHub.refreshWeather();
        toast("Updating weather\u2026");
    }

    /** Manual only (Home Options / Lite Home dock item): Stage stays HOME, nothing is disabled. */
    private void openClassicLiteHome() {
        boolean launched = false;
        try {
            if (dataHub != null) launched = dataHub.executeAction(this, "system:classic_home", CLASSIC_PKG);
        } catch (Throwable ignored) { }
        if (!launched) {
            try {
                Intent i = getPackageManager().getLaunchIntentForPackage(CLASSIC_PKG);
                if (i == null) i = getPackageManager().getLeanbackLaunchIntentForPackage(CLASSIC_PKG);
                if (i != null) {
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                    launched = true;
                }
            } catch (Throwable ignored) { }
        }
        if (!launched) toast("Classic Lite Home is not installed");
    }

    private void openAppInfo(String pkg) {
        if (TextUtils.isEmpty(pkg)) return;
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable t) {
            toast("App info is not available");
        }
    }

    private void executeHubAction(String actionUri, String targetPackage) {
        try {
            if ("system:classic_home".equals(actionUri) || "classic_home".equals(actionUri)
                    || (TextUtils.isEmpty(actionUri) && CLASSIC_PKG.equals(targetPackage))) {
                openClassicLiteHome();
                return;
            }
            if ("system:boost".equals(actionUri) || "system:boost_ram".equals(actionUri) || "boost_ram".equals(actionUri)) {
                performBoostRam();
                return;
            }
            if ("system:ambient".equals(actionUri) || "ambient_clock".equals(actionUri)) {
                enterAmbientClock(false);
                return;
            }
            if ("system:all_apps".equals(actionUri) || "all_apps".equals(actionUri)) {
                openAllAppsDrawer();
                return;
            }
            if ("stage:home_options".equals(actionUri)) {
                showHomeOptions();
                return;
            }
            if (actionUri != null && actionUri.startsWith("stage:app_options:")) {
                String pkg = actionUri.substring("stage:app_options:".length());
                showAppOptions(pkg, appLabel(pkg));
                return;
            }
            if (actionUri != null && actionUri.startsWith("stage:app_info:")) {
                openAppInfo(actionUri.substring("stage:app_info:".length()));
                return;
            }
            if (dataHub != null) {
                boolean ok = dataHub.executeAction(this, actionUri, targetPackage);
                if (!ok && !TextUtils.isEmpty(targetPackage)) {
                    toast("Couldn't open " + appLabel(targetPackage));
                }
            }
        } catch (Throwable t) {
            toast("Couldn't open that");
        }
    }

    // =========================================================================
    // Menus: Home Options, App options, pickers, greeting name
    // =========================================================================

    private void showHomeOptions() {
        header.clearHeaderFocus();
        List<QuickMenuOverlayView.Item> items = new ArrayList<QuickMenuOverlayView.Item>();
        StageModels.SystemSnapshot snap = dataHub != null ? dataHub.getSystemSnapshot() : null;
        int hidden = dataHub != null ? dataHub.getHiddenPackages().size() : 0;
        boolean ambWall = uiPrefs.getBoolean(KEY_AMBIENT_WALL, false);

        items.add(new QuickMenuOverlayView.Item("Next HD wallpaper now", "Bing daily", new Runnable() {
            @Override
            public void run() {
                nextWallpaper();
            }
        }));
        items.add(new QuickMenuOverlayView.Item("Auto-change wallpaper",
                wallpaperStore != null ? wallpaperStore.getAutoLabel() : "", new Runnable() {
            @Override
            public void run() {
                showWallpaperIntervalPicker();
            }
        }));
        items.add(new QuickMenuOverlayView.Item("Restore built-in wallpaper", null, new Runnable() {
            @Override
            public void run() {
                if (bgMode() == BG_WASH) {
                    uiPrefs.edit().putInt(KEY_BG_MODE, BG_WALL_WASH).apply();
                    applyBackgroundMode(false);
                }
                if (wallpaperStore != null) wallpaperStore.restoreBuiltIn();
            }
        }));
        items.add(new QuickMenuOverlayView.Item("Background style", shortBgLabel(bgMode()), new Runnable() {
            @Override
            public void run() {
                showBackgroundPicker();
            }
        }));
        items.add(new QuickMenuOverlayView.Item("Boost / clean RAM now",
                snap != null ? (snap.ramFreeMb + " MB free") : null, new Runnable() {
            @Override
            public void run() {
                performBoostRam();
            }
        }));
        items.add(new QuickMenuOverlayView.Item("Change greeting name", userName(), new Runnable() {
            @Override
            public void run() {
                showNameDialog();
            }
        }));
        items.add(new QuickMenuOverlayView.Item("Refresh weather", "Kutus", new Runnable() {
            @Override
            public void run() {
                refreshWeatherManual();
            }
        }));
        items.add(new QuickMenuOverlayView.Item("Unhide all hidden apps", hidden + " hidden", new Runnable() {
            @Override
            public void run() {
                if (dataHub != null) {
                    int n = dataHub.unhideAllApps();
                    toast(n > 0 ? ("Unhid " + n + (n == 1 ? " app" : " apps")) : "No hidden apps");
                }
            }
        }));
        items.add(new QuickMenuOverlayView.Item("Default home app settings",
                StageDataHub.isDefaultHomeEnabled(this) ? "Lite Stage" : "Not Lite Stage", new Runnable() {
            @Override
            public void run() {
                executeHubAction("system:home_settings", null);
            }
        }));
        items.add(new QuickMenuOverlayView.Item("Ambient aerial clock now", null, new Runnable() {
            @Override
            public void run() {
                enterAmbientClock(false);
            }
        }));
        items.add(new QuickMenuOverlayView.Item("Ambient clock background", ambWall ? "HD wallpaper" : "Aerial", new Runnable() {
            @Override
            public void run() {
                boolean next = !uiPrefs.getBoolean(KEY_AMBIENT_WALL, false);
                uiPrefs.edit().putBoolean(KEY_AMBIENT_WALL, next).apply();
                if (next && (wallpaperBmp == null || wallpaperBmp.isRecycled()) && wallpaperStore != null) {
                    wallpaperStore.loadCurrentAsync();
                }
                ambientOverlay.setCustomBackdrop(next ? wallpaperBmp : null);
                toast("Ambient clock: " + (next ? "HD wallpaper" : "Golden-hour aerial"));
            }
        }));
        final boolean slides = uiPrefs.getBoolean(KEY_AMBIENT_SLIDES, true);
        items.add(new QuickMenuOverlayView.Item("Resting screen slideshow",
                slides ? "New HD photo every minute" : "Off", new Runnable() {
            @Override
            public void run() {
                boolean next = !uiPrefs.getBoolean(KEY_AMBIENT_SLIDES, true);
                uiPrefs.edit().putBoolean(KEY_AMBIENT_SLIDES, next).apply();
                if (!next) handler.removeCallbacks(ambientSlideTicker);
                toast("Resting screen slideshow: " + (next ? "on" : "off"));
            }
        }));
        items.add(new QuickMenuOverlayView.Item("Refresh apps and live feeds", null, new Runnable() {
            @Override
            public void run() {
                if (dataHub != null) {
                    dataHub.refreshAll();
                    toast("Refreshing apps, feeds and weather\u2026");
                }
            }
        }));
        quickMenuOverlay.show("Home Options",
                "CH+/CH- brightness, hold Back for music and the AirPods pop-up run inside Lite Stage.", items);
    }

    private static String shortBgLabel(int m) {
        if (m == BG_WASH) return "Colour wash";
        if (m == BG_WALL) return "Wallpaper";
        return "Wallpaper + wash";
    }

    private void showBackgroundPicker() {
        List<QuickMenuOverlayView.Item> items = new ArrayList<QuickMenuOverlayView.Item>();
        for (int i = 0; i < BG_LABELS.length; i++) {
            final int mode = i;
            items.add(new QuickMenuOverlayView.Item(BG_LABELS[i], bgMode() == i ? "Current" : null, new Runnable() {
                @Override
                public void run() {
                    uiPrefs.edit().putInt(KEY_BG_MODE, mode).apply();
                    applyBackgroundMode(true);
                }
            }));
        }
        quickMenuOverlay.show("Background style", "Behind the bento stages.", items, bgMode());
    }

    private void showWallpaperIntervalPicker() {
        if (wallpaperStore == null) return;
        List<QuickMenuOverlayView.Item> items = new ArrayList<QuickMenuOverlayView.Item>();
        int cur = wallpaperStore.getAutoMinutes();
        int sel = 0;
        for (int i = 0; i < WallpaperStore.AUTO_VALUES.length; i++) {
            final int val = WallpaperStore.AUTO_VALUES[i];
            final String label = WallpaperStore.AUTO_LABELS[i];
            if (val == cur) sel = i;
            items.add(new QuickMenuOverlayView.Item(label, val == cur ? "Current" : null, new Runnable() {
                @Override
                public void run() {
                    wallpaperStore.setAutoMinutes(val);
                    toast("Auto-wallpaper: " + label);
                }
            }));
        }
        quickMenuOverlay.show("Auto-change wallpaper", "New Bing HD wallpaper on a timer.", items, sel);
    }

    private void showAppOptions(final String pkg, String label) {
        if (TextUtils.isEmpty(pkg)) {
            showHomeOptions();
            return;
        }
        header.clearHeaderFocus();
        final String name = !TextUtils.isEmpty(label) ? label : appLabel(pkg);
        List<QuickMenuOverlayView.Item> items = new ArrayList<QuickMenuOverlayView.Item>();
        items.add(new QuickMenuOverlayView.Item("Open", null, new Runnable() {
            @Override
            public void run() {
                if (allAppsDrawer.isOpen()) allAppsDrawer.close();
                if (CLASSIC_PKG.equals(pkg)) openClassicLiteHome();
                else executeHubAction(null, pkg);
            }
        }));
        items.add(new QuickMenuOverlayView.Item("Move to front", null, new Runnable() {
            @Override
            public void run() {
                if (dataHub != null) {
                    dataHub.moveAppToFront(pkg);
                    if (!allAppsDrawer.isOpen()) {
                        handler.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                if (dockView.getItemCount() > 0) dockView.selectIndex(0, true);
                            }
                        }, 450L);
                    }
                    toast(name + " moved to the front");
                }
            }
        }));
        items.add(new QuickMenuOverlayView.Item("App info / Force stop", null, new Runnable() {
            @Override
            public void run() {
                openAppInfo(pkg);
            }
        }));
        items.add(new QuickMenuOverlayView.Item("Hide from Home", null, new Runnable() {
            @Override
            public void run() {
                if (dataHub != null) {
                    dataHub.hideApp(pkg);
                    toast("Hidden " + name + " (Home Options can unhide)");
                }
            }
        }));
        quickMenuOverlay.show(name, pkg, items);
    }

    private void showNameDialog() {
        try {
            dismissActiveDialog();
            header.clearHeaderFocus();
            final EditText input = new EditText(this);
            input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
            input.setSingleLine(true);
            input.setText(userName());
            input.setSelection(input.getText().length());
            activeDialog = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle("Greeting name")
                    .setView(input)
                    .setPositiveButton("Save", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface d, int w) {
                            String n = input.getText() != null ? input.getText().toString().trim() : "";
                            if (!n.isEmpty()) {
                                uiPrefs.edit().putString(KEY_USER_NAME, n).apply();
                                updateGreeting();
                            }
                        }
                    })
                    .setNegativeButton("Cancel", null)
                    .create();
            activeDialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
                @Override
                public void onDismiss(DialogInterface dialog) {
                    activeDialog = null;
                    applyImmersiveFullscreen();
                    resetIdleAmbientTimer();
                }
            });
            activeDialog.show();
        } catch (Throwable t) {
            activeDialog = null;
            toast("Couldn't open the name editor");
        }
    }

    private void dismissActiveDialog() {
        try {
            if (activeDialog != null && activeDialog.isShowing()) activeDialog.dismiss();
        } catch (Throwable ignored) { }
        activeDialog = null;
    }

    // =========================================================================
    // Misc
    // =========================================================================

    private void toast(String msg) {
        try {
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) { }
    }

    private void resetIdleAmbientTimer() {
        handler.removeCallbacks(idleAmbientRunnable);
        if (isResumed) {
            handler.postDelayed(idleAmbientRunnable, IDLE_AMBIENT_TIMEOUT_MS);
        }
    }

    private void applyImmersiveFullscreen() {
        try {
            Window w = getWindow();
            if (w == null) return;
            if (Build.VERSION.SDK_INT >= 30) {
                WindowInsetsController ic = w.getInsetsController();
                if (ic != null) {
                    ic.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                    ic.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                }
            } else {
                View decor = w.getDecorView();
                decor.setSystemUiVisibility(
                        View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                                | View.SYSTEM_UI_FLAG_FULLSCREEN
                                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
            }
        } catch (Throwable ignored) {}
    }

    private static boolean isDirectionalKey(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_DPAD_LEFT
                || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                || keyCode == KeyEvent.KEYCODE_DPAD_UP
                || keyCode == KeyEvent.KEYCODE_DPAD_DOWN;
    }

    private static List<StageModels.DockItem> buildEmergencyFallbackDock() {
        List<StageModels.DockItem> list = new ArrayList<StageModels.DockItem>();
        list.add(new StageModels.DockItem("vidbox", "Vidbox TV", "com.vidbox.tv",
                StageModels.StageMode.CINEMA_HERO, 0xFF8C1D2E, 0xFF3D2710, "\u25B6 Open Vidbox TV", "Trending Cinema"));
        list.add(new StageModels.DockItem("youtube", "SmartTube", "org.smarttube.stable",
                StageModels.StageMode.MEDIA_BENTO, 0xFF8A2232, 0xFF3E4A1E, "\u25B6 Open SmartTube", "Live Channels"));
        list.add(new StageModels.DockItem("spotify", "Spotify", "com.spotify.tv.android",
                StageModels.StageMode.MEDIA_BENTO, 0xFF3C2D84, 0xFF145E38, "\u25B6 Open Spotify", "Popular Playlists"));
        list.add(new StageModels.DockItem("system_hub", "TV Health", null,
                StageModels.StageMode.SYSTEM_BENTO, 0xFF421A2C, 0xFF12363A, "\u25B6 Boost TV RAM", "System Telemetry"));
        list.add(new StageModels.DockItem(StageDataHub.SETTINGS_ID, "Settings", null,
                StageModels.StageMode.MEDIA_BENTO, 0xFF26324A, 0xFF141A26, "Open TV Settings", "Home Options"));
        list.add(new StageModels.DockItem("all_apps", "All Your Apps", null,
                StageModels.StageMode.ALL_APPS_BENTO, 0xFF1E2636, 0xFF141A24, "\u25B6 All Your Apps", "Installed Apps"));
        return list;
    }
}
