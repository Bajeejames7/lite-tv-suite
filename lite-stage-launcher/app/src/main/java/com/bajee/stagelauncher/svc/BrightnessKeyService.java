package com.bajee.stagelauncher.svc;

import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.media.AudioManager;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.bajee.stagelauncher.R;
import com.bajee.stagelauncher.StageActivity;
import com.bajee.stagelauncher.data.StageMediaListener;

import java.util.List;

/**
 * Global CH+ / CH- screen brightness controller, ported from Lite Home (com.bajee.tvlauncher).
 *
 * - Leaves TV hardware VOL+/VOL-/MUTE untouched so Cultraview/HiDPT native volume works cleanly.
 * - CH+ / CH- dims the screen (15%-100% in 5% steps) across all apps with an overlay.
 * - Hold BACK while media plays = go to Lite Stage and keep playing.
 * - Cold-boot guard against the stock launcher, AirPods proximity pop-up.
 * - StageActivity feeds {@link #setLauncherResumed(boolean)} from onResume/onPause.
 */
public class BrightnessKeyService extends AccessibilityService {

    public static final String PREFS = "lite_brightness_prefs";
    public static final String KEY_LEVEL = "brightness_pct";
    public static final int MIN_LEVEL = 15;
    public static final int MAX_LEVEL = 100;
    public static final int STEP = 5;
    /** First-run level: James had 45% in Lite Home (other app's prefs are not readable). */
    public static final int DEFAULT_LEVEL = 45;
    private static final float MAX_DIM_ALPHA = 0.85f;

    private static volatile BrightnessKeyService instance;
    private static volatile boolean launcherResumed = false;

    private static final long BOOT_GUARD_WINDOW_MS = 120_000L;
    private static final String STOCK_LAUNCHER_PKG = "com.zeasn.launcher.ru";
    private static final String ACTION_PREVIEW_PODS = "com.bajee.stagelauncher.PREVIEW_PODS";
    private static final Interpolator APPLE_SPRING = new PathInterpolator(0.16f, 1f, 0.3f, 1f);

    private final Handler handler = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private SharedPreferences prefs;

    private int bootRedirects = 0;
    private long lastBootRedirectAt = 0L;
    private String lastForegroundPkg = "";

    private View dimView;
    private boolean dimAttached = false;
    private int dimRetryCount = 0;

    private FrameLayout osdRoot;
    private View osdFill;
    private TextView osdPct;
    private boolean osdAttached = false;

    // Apple tvOS AirPods proximity pop-up overlay
    private AirPodsMonitor airPodsMonitor;
    private FrameLayout podRoot;
    private AirPodsPopupView podCardView;
    private boolean podAttached = false;
    private boolean podVisible = false;
    private boolean podActionable = false;
    private boolean previewReceiverRegistered = false;

    private final BroadcastReceiver previewReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            AirPodsMonitor.PodState s = new AirPodsMonitor.PodState();
            s.model = "AirPods Pro 2";
            s.leftPct = 40;
            s.rightPct = 100;
            s.casePct = 90;
            s.leftCharging = true;
            s.rightCharging = true;
            s.caseCharging = true;
            s.connected = false;
            showPodCard(s, true, 7000L);
        }
    };

    private int level = MAX_LEVEL;
    private float density = 1f;

    /**
     * The itel/Cultraview TV service force-stops every app playing audio whenever the physical HOME
     * key is pressed (CtvSourceManager.killAudioLockApp), before any app can intercept it.
     * So while media plays, holding BACK opens Lite Stage directly instead: the app is only
     * backgrounded, never killed, and keeps playing.
     */
    private static final long BACK_HOLD_MS = 550L;
    private boolean backHeld = false, backLongFired = false;
    private final Runnable backLongPress = () -> {
        backLongFired = true;
        goHomeDirect();
    };

    private final Runnable hidePodPopup = () -> hidePodCard();

    private final Runnable hideOsd = () -> {
        if (osdRoot != null) {
            osdRoot.animate().alpha(0f).scaleX(0.96f).scaleY(0.96f).setDuration(220L)
                    .withEndAction(() -> {
                        if (osdRoot != null && osdRoot.getAlpha() == 0f) {
                            osdRoot.setVisibility(View.GONE);
                        }
                    }).start();
        }
    };

    /** True while the system has this accessibility service bound and running. */
    public static boolean isConnected() {
        return instance != null;
    }

    /**
     * Called by StageActivity: true in onResume, false in onPause. The service runs in its own
     * ":keys" process (so a busy launcher can never delay key events and fake key repeats), so
     * the state also travels over a private broadcast.
     */
    public static void setLauncherResumed(boolean resumed) {
        launcherResumed = resumed;
    }

    public static final String ACTION_LAUNCHER_STATE = "com.bajee.stagelauncher.LAUNCHER_STATE";
    public static final String ACTION_QUERY_LAUNCHER_STATE = "com.bajee.stagelauncher.QUERY_LAUNCHER_STATE";

    public static void setLauncherResumed(Context ctx, boolean resumed) {
        launcherResumed = resumed;
        if (ctx == null) return;
        try {
            Intent i = new Intent(ACTION_LAUNCHER_STATE);
            i.setPackage(ctx.getPackageName());
            i.putExtra("resumed", resumed);
            ctx.sendBroadcast(i);
        } catch (Throwable ignored) { }
    }

    private final android.content.BroadcastReceiver launcherStateReceiver = new android.content.BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent intent) {
            launcherResumed = intent.getBooleanExtra("resumed", false);
        }
    };

    public static boolean isLauncherResumed() {
        return launcherResumed;
    }

    public static int getCurrentLevel(Context ctx) {
        BrightnessKeyService svc = instance;
        if (svc != null) return svc.level;
        if (ctx != null) {
            return clamp(ctx.getSharedPreferences(PREFS, MODE_PRIVATE).getInt(KEY_LEVEL, DEFAULT_LEVEL));
        }
        return MAX_LEVEL;
    }

    public static void applyExternalBrightness(Context ctx, int pct) {
        int clamped = clamp(pct);
        if (ctx != null) {
            ctx.getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt(KEY_LEVEL, clamped).apply();
        }
        BrightnessKeyService svc = instance;
        if (svc != null) {
            svc.handler.post(() -> {
                svc.level = clamped;
                svc.applyDim();
            });
        }
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        try {
            android.content.IntentFilter lf = new android.content.IntentFilter(ACTION_LAUNCHER_STATE);
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(launcherStateReceiver, lf, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(launcherStateReceiver, lf);
            }
            // Ask StageActivity (main process) for its live resumed state in case it resumed before :keys bound
            sendBroadcast(new Intent(ACTION_QUERY_LAUNCHER_STATE).setPackage(getPackageName()));
        } catch (Throwable ignored) { }
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        density = getResources().getDisplayMetrics().density;
        if (!prefs.contains(KEY_LEVEL)) prefs.edit().putInt(KEY_LEVEL, DEFAULT_LEVEL).apply();
        level = clamp(prefs.getInt(KEY_LEVEL, DEFAULT_LEVEL));
        applyDim();

        // Start ultra-lightweight BLE proximity monitor for AirPods / clone pop-up
        airPodsMonitor = new AirPodsMonitor(this, new AirPodsMonitor.Listener() {
            @Override
            public void onPodPopupTriggered(AirPodsMonitor.PodState state) {
                showPodCard(state, !state.connected, state.connected ? 4200L : 9000L);
            }

            @Override
            public void onPodStateUpdated(AirPodsMonitor.PodState state) {
                if (podVisible && podCardView != null) podCardView.bind(state, podActionable);
            }

            @Override
            public void onPodConnected(AirPodsMonitor.PodState state) {
                showPodCard(state, false, 4200L);
            }

            @Override
            public void onPodDisconnected() {
                // Keep quiet on disconnect
            }
        });
        airPodsMonitor.start();

        if (!previewReceiverRegistered) {
            try {
                IntentFilter pf = new IntentFilter(ACTION_PREVIEW_PODS);
                if (Build.VERSION.SDK_INT >= 33) registerReceiver(previewReceiver, pf, Context.RECEIVER_EXPORTED);
                else registerReceiver(previewReceiver, pf);
                previewReceiverRegistered = true;
            } catch (Throwable ignored) { }
        }

        // Safe cold-boot guard: only redirect if stock itel/Zeasn launcher actually took foreground;
        // never fire blind HOME presses when StageActivity, HDMI (livetv), or a user app is in front.
        if (SystemClock.elapsedRealtime() < BOOT_GUARD_WINDOW_MS) {
            handler.postDelayed(() -> {
                if (!launcherResumed && STOCK_LAUNCHER_PKG.equals(lastForegroundPkg)
                        && SystemClock.elapsedRealtime() < BOOT_GUARD_WINDOW_MS && isSelfDefaultHome()) {
                    triggerBootHomeReturn();
                }
            }, 6000L);
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null || event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        CharSequence pkgCs = event.getPackageName();
        if (pkgCs != null) {
            String p = pkgCs.toString();
            if (getPackageName().equals(p)) {
                CharSequence cls = event.getClassName();
                if (cls != null && StageActivity.class.getName().contentEquals(cls)) {
                    lastForegroundPkg = p;
                    launcherResumed = true;
                }
            } else if (!"android".equals(p) && !"com.android.systemui".equals(p)
                    && !p.contains("inputmethod") && !"com.google.android.leanback.ime".equals(p)) {
                lastForegroundPkg = p;
            }
        }
        // Only active during the cold-boot window; zero overhead afterwards and never traps manual launches.
        if (SystemClock.elapsedRealtime() >= BOOT_GUARD_WINDOW_MS || bootRedirects >= 3) return;
        if (pkgCs != null && STOCK_LAUNCHER_PKG.contentEquals(pkgCs) && isSelfDefaultHome()) {
            triggerBootHomeReturn();
        }
    }

    private void triggerBootHomeReturn() {
        long now = SystemClock.uptimeMillis();
        if (now - lastBootRedirectAt < 1000L || bootRedirects >= 3) return;
        lastBootRedirectAt = now;
        bootRedirects++;
        try {
            performGlobalAction(GLOBAL_ACTION_HOME);
        } catch (Throwable ignored) { }
    }

    private boolean isSelfDefaultHome() {
        try {
            Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
            ResolveInfo ri = getPackageManager().resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
            if (ri == null || ri.activityInfo == null) return false;
            return getPackageName().equals(ri.activityInfo.packageName);
        } catch (Throwable ignored) {
            return false;
        }
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        // While the AirPods "Connect" prompt is visible, OK connects and BACK dismisses cleanly
        if (podVisible && podActionable) {
            if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
                if (event.getAction() == KeyEvent.ACTION_DOWN) {
                    handlePodConnectPress();
                }
                return true;
            }
            if (code == KeyEvent.KEYCODE_BACK) {
                if (event.getAction() == KeyEvent.ACTION_DOWN) {
                    hidePodCard();
                }
                return true;
            }
        }
        if (code == KeyEvent.KEYCODE_BACK) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                // Only while something is playing and Home isn't already showing: hold BACK = go Home, keep playing.
                backHeld = !launcherResumed && isAnythingPlaying();
                backLongFired = false;
                if (backHeld) handler.postDelayed(backLongPress, BACK_HOLD_MS);
                return backHeld;
            }
            if (!backHeld) return false;
            if (event.getAction() == KeyEvent.ACTION_UP) {
                handler.removeCallbacks(backLongPress);
                backHeld = false;
                if (!backLongFired) {
                    // Short press: give the app its normal BACK.
                    try { performGlobalAction(GLOBAL_ACTION_BACK); } catch (Throwable ignored) { }
                }
            }
            return true;
        }
        if (code != KeyEvent.KEYCODE_CHANNEL_UP && code != KeyEvent.KEYCODE_CHANNEL_DOWN) {
            return false;
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            int delta = (code == KeyEvent.KEYCODE_CHANNEL_UP) ? STEP : -STEP;
            setLevel(level + delta);
        }
        return true;
    }

    /** Any app with a media session that is playing right now (the Home widget's listener grants access). */
    private boolean isAnythingPlaying() {
        try {
            // Session state first: Spotify plays via AAudio, which isMusicActive() misses.
            AudioManager au = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            boolean musicActive = au != null && au.isMusicActive();
            MediaSessionManager msm = (MediaSessionManager) getSystemService(Context.MEDIA_SESSION_SERVICE);
            if (msm == null) return musicActive;
            List<MediaController> list = msm.getActiveSessions(new ComponentName(this, StageMediaListener.class));
            if (list == null) return musicActive;
            for (MediaController mc : list) {
                if (mc == null || "com.android.bluetooth".equals(mc.getPackageName())) continue;
                PlaybackState ps = mc.getPlaybackState();
                int st = ps == null ? PlaybackState.STATE_NONE : ps.getState();
                if (st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING) return true;
            }
            return musicActive;
        } catch (Throwable ignored) { }
        return false;
    }

    private boolean goHomeDirect() {
        try {
            // Lite Stage, unless the user picked another default HOME (never the "android" chooser).
            ComponentName target = new ComponentName(this, StageActivity.class);
            try {
                ResolveInfo ri = getPackageManager().resolveActivity(
                        new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                        PackageManager.MATCH_DEFAULT_ONLY);
                if (ri != null && ri.activityInfo != null && !"android".equals(ri.activityInfo.packageName)
                        && !STOCK_LAUNCHER_PKG.equals(ri.activityInfo.packageName)) {
                    target = new ComponentName(ri.activityInfo.packageName, ri.activityInfo.name);
                }
            } catch (Throwable ignored) { }
            Intent home = new Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_HOME)
                    .setComponent(target)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            startActivity(home);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private void setLevel(int next) {
        level = clamp(next);
        if (prefs != null) prefs.edit().putInt(KEY_LEVEL, level).apply();
        applyDim();
        showOsd();
    }

    private void applyDim() {
        if (wm == null) return;
        if (level >= MAX_LEVEL) {
            if (dimView != null) dimView.setVisibility(View.GONE);
            return;
        }
        ensureDimView();
        if (dimView == null) return;
        float dimAlpha = ((MAX_LEVEL - level) / (float) (MAX_LEVEL - MIN_LEVEL)) * MAX_DIM_ALPHA;
        int alphaByte = Math.max(0, Math.min(220, Math.round(dimAlpha * 255f)));
        dimView.setBackgroundColor(Color.argb(alphaByte, 0, 0, 0));
        dimView.setVisibility(View.VISIBLE);
    }

    private void ensureDimView() {
        if (dimAttached && dimView != null) return;
        dimView = new View(this);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        try {
            wm.addView(dimView, lp);
            dimAttached = true;
            dimRetryCount = 0;
        } catch (Throwable ignored) {
            dimView = null;
            if (dimRetryCount < 4) {
                dimRetryCount++;
                handler.postDelayed(this::applyDim, 1000L);
            }
        }
    }

    private void ensureOsdView() {
        if (osdAttached && osdRoot != null) return;
        osdRoot = new FrameLayout(this);

        LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);

        GradientDrawable base = new GradientDrawable();
        base.setColor(Color.parseColor("#D60B101C"));
        base.setCornerRadius(dp(26));
        base.setStroke(dp(1), Color.parseColor("#6BFFFFFF"));

        GradientDrawable sheen = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.parseColor("#3DFFFFFF"), Color.parseColor("#08FFFFFF"), Color.parseColor("#18FFFFFF")});
        sheen.setCornerRadius(dp(26));

        pill.setBackground(new LayerDrawable(new android.graphics.drawable.Drawable[]{base, sheen}));
        pill.setElevation(dp(14));
        pill.setPadding(dp(20), dp(13), dp(22), dp(13));

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_wx_sun);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(22), dp(22));
        ilp.rightMargin = dp(12);
        pill.addView(icon, ilp);

        TextView title = new TextView(this);
        title.setText("Brightness");
        title.setTextColor(Color.parseColor("#F0FFFFFF"));
        title.setTextSize(14f);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.rightMargin = dp(14);
        pill.addView(title, tlp);

        int barW = dp(192);
        int barH = dp(10);
        FrameLayout track = new FrameLayout(this);
        GradientDrawable trackBg = new GradientDrawable();
        trackBg.setColor(Color.parseColor("#33FFFFFF"));
        trackBg.setCornerRadius(dp(5));
        trackBg.setStroke(1, Color.parseColor("#24FFFFFF"));
        track.setBackground(trackBg);

        osdFill = new View(this);
        GradientDrawable fillBg = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Color.parseColor("#E6FFFFFF"), Color.parseColor("#FAFFFFFF")});
        fillBg.setCornerRadius(dp(5));
        osdFill.setBackground(fillBg);
        track.addView(osdFill, new FrameLayout.LayoutParams(barW, barH));

        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(barW, barH);
        barLp.rightMargin = dp(14);
        pill.addView(track, barLp);

        osdPct = new TextView(this);
        osdPct.setTextColor(Color.WHITE);
        osdPct.setTextSize(14f);
        osdPct.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        osdPct.setMinWidth(dp(44));
        osdPct.setGravity(Gravity.END);
        pill.addView(osdPct, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        osdRoot.addView(pill, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        osdRoot.setAlpha(0f);
        osdRoot.setScaleX(0.96f);
        osdRoot.setScaleY(0.96f);
        osdRoot.setVisibility(View.GONE);

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.y = dp(30);
        try {
            wm.addView(osdRoot, lp);
            osdAttached = true;
        } catch (Throwable ignored) { }
    }

    private void showOsd() {
        if (wm == null) return;
        ensureOsdView();
        if (osdRoot == null) return;
        osdPct.setText(level + "%");
        int barW = dp(192);
        int fillW = Math.max(dp(10), Math.round(barW * (level / 100f)));
        ViewGroup.LayoutParams flp = osdFill.getLayoutParams();
        flp.width = fillW;
        osdFill.setLayoutParams(flp);

        handler.removeCallbacks(hideOsd);
        osdRoot.animate().cancel();
        osdRoot.setVisibility(View.VISIBLE);
        osdRoot.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(130L).start();
        handler.postDelayed(hideOsd, 1650L);
    }

    // =====================================================================================
    // Apple tvOS / iOS Studio-Lit Floating Glass AirPods Pop-up Card
    // =====================================================================================

    private void ensurePodView() {
        if (podAttached && podRoot != null) return;
        podRoot = new FrameLayout(this);
        podCardView = new AirPodsPopupView(this);
        podRoot.addView(podCardView, new FrameLayout.LayoutParams(dp(344), ViewGroup.LayoutParams.WRAP_CONTENT));
        podRoot.setAlpha(0f);
        podRoot.setScaleX(0.94f);
        podRoot.setScaleY(0.94f);
        podRoot.setTranslationY(dp(28));
        podRoot.setVisibility(View.GONE);

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.BOTTOM | Gravity.END;
        lp.x = dp(32);
        lp.y = dp(32);
        try {
            wm.addView(podRoot, lp);
            podAttached = true;
        } catch (Throwable ignored) { }
    }

    private void showPodCard(AirPodsMonitor.PodState state, boolean actionable, long durationMs) {
        if (wm == null) return;
        ensurePodView();
        if (podRoot == null || podCardView == null) return;
        podActionable = actionable;
        podCardView.bind(state, actionable);

        handler.removeCallbacks(hidePodPopup);
        podRoot.animate().cancel();
        podVisible = true;
        podRoot.setVisibility(View.VISIBLE);
        podRoot.animate()
                .alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                .setDuration(260L).setInterpolator(APPLE_SPRING).start();
        podCardView.startSubtleFloat();
        handler.postDelayed(hidePodPopup, durationMs);
    }

    private void handlePodConnectPress() {
        podActionable = false;
        if (podCardView != null) podCardView.setConnectingState();
        handler.removeCallbacks(hidePodPopup);
        boolean direct = (airPodsMonitor != null) && airPodsMonitor.connectOrOpenPairing();
        if (direct) {
            handler.postDelayed(hidePodPopup, 5000L);
        } else {
            hidePodCard();
        }
    }

    private void hidePodCard() {
        podVisible = false;
        podActionable = false;
        handler.removeCallbacks(hidePodPopup);
        if (podCardView != null) podCardView.stopSubtleFloat();
        if (podRoot != null) {
            podRoot.animate().cancel();
            podRoot.animate()
                    .alpha(0f).scaleX(0.95f).scaleY(0.95f).translationY(dp(24))
                    .setDuration(200L)
                    .withEndAction(() -> {
                        if (!podVisible && podRoot != null) {
                            podRoot.setVisibility(View.GONE);
                        }
                    }).start();
        }
    }

    @Override
    public void onDestroy() {
        if (instance == this) instance = null;
        try { unregisterReceiver(launcherStateReceiver); } catch (Throwable ignored) { }
        if (airPodsMonitor != null) {
            airPodsMonitor.stop();
            airPodsMonitor = null;
        }
        if (previewReceiverRegistered) {
            try { unregisterReceiver(previewReceiver); } catch (Throwable ignored) { }
            previewReceiverRegistered = false;
        }
        handler.removeCallbacksAndMessages(null);
        dimRetryCount = 0;
        if (wm != null) {
            if (dimAttached && dimView != null) {
                try { wm.removeView(dimView); } catch (Throwable ignored) { }
                dimAttached = false;
            }
            if (osdAttached && osdRoot != null) {
                try { wm.removeView(osdRoot); } catch (Throwable ignored) { }
                osdAttached = false;
            }
            if (podAttached && podRoot != null) {
                try { wm.removeView(podRoot); } catch (Throwable ignored) { }
                podAttached = false;
            }
        }
        super.onDestroy();
    }

    private static int clamp(int v) {
        return Math.max(MIN_LEVEL, Math.min(MAX_LEVEL, v));
    }

    private int dp(int v) {
        return Math.round(v * density);
    }
}
