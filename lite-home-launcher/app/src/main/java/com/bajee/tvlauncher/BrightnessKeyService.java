package com.bajee.tvlauncher;

import android.accessibilityservice.AccessibilityService;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Global CH+ / CH- screen brightness controller (works across Home and every TV app).
 * - CH+ (KEYCODE_CHANNEL_UP): brightens in 5% steps up to 100% (dimmer removed at 100%).
 * - CH- (KEYCODE_CHANNEL_DOWN): dims smoothly down to 15% (never blacks out the screen).
 * - Displays a sleek frosted obsidian brightness OSD pill while adjusting.
 */
public class BrightnessKeyService extends AccessibilityService {

    private static final String PREFS = "lite_brightness_prefs";
    private static final String KEY_LEVEL = "brightness_pct";
    private static final int MIN_LEVEL = 15;
    private static final int MAX_LEVEL = 100;
    private static final int STEP = 5;
    private static final float MAX_DIM_ALPHA = 0.85f;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private SharedPreferences prefs;

    private View dimView;
    private boolean dimAttached = false;

    private FrameLayout osdRoot;
    private View osdFill;
    private TextView osdPct;
    private boolean osdAttached = false;

    private int level = MAX_LEVEL;
    private float density = 1f;

    private final Runnable hideOsd = () -> {
        if (osdRoot != null) {
            osdRoot.animate().alpha(0f).setDuration(220L)
                    .withEndAction(() -> {
                        if (osdRoot != null && osdRoot.getAlpha() == 0f) {
                            osdRoot.setVisibility(View.GONE);
                        }
                    }).start();
        }
    };

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        density = getResources().getDisplayMetrics().density;
        level = clamp(prefs.getInt(KEY_LEVEL, MAX_LEVEL));
        applyDim();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // Key-only service; no window traversal overhead.
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        if (code != KeyEvent.KEYCODE_CHANNEL_UP && code != KeyEvent.KEYCODE_CHANNEL_DOWN) {
            return false;
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            int delta = (code == KeyEvent.KEYCODE_CHANNEL_UP) ? STEP : -STEP;
            setLevel(level + delta);
        }
        // Consume both DOWN and UP so underlying apps don't react to CH+/CH-.
        return true;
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
        } catch (Throwable ignored) { }
    }

    private void ensureOsdView() {
        if (osdAttached && osdRoot != null) return;
        osdRoot = new FrameLayout(this);

        LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#E60A0F18"));
        bg.setCornerRadius(dp(24));
        bg.setStroke(dp(1), Color.parseColor("#4DFFFFFF"));
        pill.setBackground(bg);
        pill.setPadding(dp(18), dp(12), dp(20), dp(12));

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_wx_sun);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(22), dp(22));
        ilp.rightMargin = dp(12);
        pill.addView(icon, ilp);

        TextView title = new TextView(this);
        title.setText("Brightness");
        title.setTextColor(Color.parseColor("#E6FFFFFF"));
        title.setTextSize(14f);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.rightMargin = dp(14);
        pill.addView(title, tlp);

        int barW = dp(176);
        int barH = dp(7);
        FrameLayout track = new FrameLayout(this);
        GradientDrawable trackBg = new GradientDrawable();
        trackBg.setColor(Color.parseColor("#38FFFFFF"));
        trackBg.setCornerRadius(dp(4));
        track.setBackground(trackBg);

        osdFill = new View(this);
        GradientDrawable fillBg = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Color.parseColor("#6CF2C2"), Color.parseColor("#FFD76A")});
        fillBg.setCornerRadius(dp(4));
        osdFill.setBackground(fillBg);
        track.addView(osdFill, new FrameLayout.LayoutParams(barW, barH));

        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(barW, barH);
        barLp.rightMargin = dp(12);
        pill.addView(track, barLp);

        osdPct = new TextView(this);
        osdPct.setTextColor(Color.WHITE);
        osdPct.setTextSize(14f);
        osdPct.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        osdPct.setMinWidth(dp(42));
        osdPct.setGravity(Gravity.END);
        pill.addView(osdPct, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        osdRoot.addView(pill, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        osdRoot.setAlpha(0f);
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
        lp.y = dp(32);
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
        int barW = dp(176);
        int fillW = Math.max(dp(8), Math.round(barW * (level / 100f)));
        ViewGroup.LayoutParams flp = osdFill.getLayoutParams();
        flp.width = fillW;
        osdFill.setLayoutParams(flp);

        handler.removeCallbacks(hideOsd);
        osdRoot.animate().cancel();
        osdRoot.setVisibility(View.VISIBLE);
        osdRoot.animate().alpha(1f).setDuration(120L).start();
        handler.postDelayed(hideOsd, 1600L);
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (wm != null) {
            if (dimAttached && dimView != null) {
                try { wm.removeView(dimView); } catch (Throwable ignored) { }
                dimAttached = false;
            }
            if (osdAttached && osdRoot != null) {
                try { wm.removeView(osdRoot); } catch (Throwable ignored) { }
                osdAttached = false;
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
