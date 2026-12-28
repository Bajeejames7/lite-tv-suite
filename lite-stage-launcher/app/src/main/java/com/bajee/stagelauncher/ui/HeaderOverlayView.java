package com.bajee.stagelauncher.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.bajee.stagelauncher.R;
import com.bajee.stagelauncher.data.MaliBitmapLoader;

import java.util.ArrayList;
import java.util.List;

/**
 * Lite Home's header, rebuilt as one compact row of frosted glass pills that sits above the
 * bento / cinema stage (top band of the 1280x720 virtual grid, left of the clock):
 *
 *   [greeting]  [weather]  [Now Playing: art, title, Prev / Play / Next]  [RAM Swap Disk]  [net Mbps]  [USB] [Boost] [Wallpaper] [Wi-Fi] [BT]
 *
 * D-pad: StageActivity moves focus here with Up from the top of a stage. Left / Right walk the
 * pills, OK triggers, Down returns to the stage. Everything is plain Views + GradientDrawables
 * (no clipPath, no RenderEffect); the only bitmap is a 28 px pre-baked cover thumbnail.
 */
public final class HeaderOverlayView extends FrameLayout {

    public interface Listener {
        void onHeaderAction(String action);
    }

    public static final String A_GREETING = "greeting";
    public static final String A_WEATHER = "weather";
    public static final String A_NOW_OPEN = "now_open";
    public static final String A_PREV = "media:prev";
    public static final String A_PLAY = "media:play_pause";
    public static final String A_NEXT = "media:next";
    public static final String A_STATS = "stats";
    public static final String A_NET = "net";
    public static final String A_USB = "usb";
    public static final String A_BOOST = "boost";
    public static final String A_WALLPAPER = "wallpaper";
    public static final String A_WIFI = "wifi";
    public static final String A_BLUETOOTH = "bluetooth";

    private static final int IDLE_BG = 0xC20B101C;
    private static final int IDLE_STROKE = 0x48FFFFFF;
    private static final int FOCUS_BG = 0xFAFFFFFF;
    private static final int TEXT = 0xFFF5F8FF;
    private static final int TEXT_DARK = 0xFF111318;

    private final UiScale ui;
    private final Listener listener;
    private final LinearLayout row;
    /** Quick actions cluster, pinned to the top right corner above the clock. */
    private final LinearLayout quickRow;
    private final LayoutParams mainRowLp;
    private final TextView tooltip;

    private final Chip greetChip;
    private final ImageView greetIcon;
    private final TextView greetText;
    private final Chip weatherChip;
    private final ImageView weatherIcon;
    private final TextView weatherText;

    private final LinearLayout nowGroup;
    private final Chip nowBody;
    private final ImageView nowArt;
    private final TextView nowSrc;
    private final TextView nowTitle;
    private final Chip prevBtn;
    private final Chip playBtn;
    private final Chip nextBtn;
    private final ImageView playIcon;

    private final Chip statsChip;
    private final GaugesView gauges;
    private final Chip netChip;
    private final View netDot;
    private final TextView netText;

    private final Chip usbBtn;
    private final Chip boostBtn;
    private final Chip wallpaperBtn;
    private final Chip wifiBtn;
    private final Chip btBtn;

    private final List<Chip> focusOrder = new ArrayList<Chip>();
    private int focusIdx = -1;
    private int lastIdx = -1;
    private boolean usbShown = false;
    private String usbLabel = "USB Drive";
    private String nowAppLabel = "";
    private boolean nowIdle = true;
    private Bitmap nowArtBmp;
    private String nowArtKey = "";

    public HeaderOverlayView(Context ctx, UiScale ui, Listener listener) {
        super(ctx);
        this.ui = ui;
        this.listener = listener;
        setClipChildren(false);
        setClipToPadding(false);

        row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        LayoutParams rowLp = new LayoutParams(LayoutParams.MATCH_PARENT, ui.s(36f), Gravity.TOP | Gravity.LEFT);
        rowLp.topMargin = ui.s(3f);
        rowLp.leftMargin = ui.s(24f);
        rowLp.rightMargin = ui.s(QUICK_RIGHT + quickWidth(false) + 10f);
        mainRowLp = rowLp;
        addView(row, rowLp);

        quickRow = new LinearLayout(ctx);
        quickRow.setOrientation(LinearLayout.HORIZONTAL);
        quickRow.setGravity(Gravity.CENTER_VERTICAL);
        quickRow.setClipChildren(false);
        quickRow.setClipToPadding(false);
        LayoutParams qLp = new LayoutParams(LayoutParams.WRAP_CONTENT, ui.s(36f), Gravity.TOP | Gravity.RIGHT);
        qLp.topMargin = ui.s(3f);
        qLp.rightMargin = ui.s(QUICK_RIGHT);
        addView(quickRow, qLp);

        // 1. Greeting (time-of-day icon + "Good evening, Bajee")
        greetChip = new Chip(ctx, false);
        greetIcon = icon(ctx, R.drawable.ic_time_morning, false);
        greetChip.addView(greetIcon, iconLp(17f));
        greetText = label(ctx, 11.5f, true);
        greetChip.addView(greetText, textLp(6f));
        greetChip.hint = "Change greeting name";
        greetChip.action = A_GREETING;
        row.addView(greetChip, chipLp(0f));

        // 2. Weather pill
        weatherChip = new Chip(ctx, false);
        weatherIcon = icon(ctx, R.drawable.ic_wx_partly, false);
        weatherChip.addView(weatherIcon, iconLp(18f));
        weatherText = label(ctx, 11.5f, false);
        weatherText.setText("Kutus");
        weatherChip.addView(weatherText, textLp(6f));
        weatherChip.hint = "Refresh weather";
        weatherChip.action = A_WEATHER;
        row.addView(weatherChip, chipLp(7f));

        // 3. Now Playing group: [art + source + title] [Prev] [Play/Pause] [Next]
        nowGroup = new LinearLayout(ctx);
        nowGroup.setOrientation(LinearLayout.HORIZONTAL);
        nowGroup.setGravity(Gravity.CENTER_VERTICAL);
        nowGroup.setClipChildren(false);
        nowGroup.setBackground(glass(18f));
        nowGroup.setPadding(ui.s(3f), 0, ui.s(4f), 0);
        LinearLayout.LayoutParams ngLp = new LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f);
        ngLp.leftMargin = ui.s(7f);
        row.addView(nowGroup, ngLp);

        nowBody = new Chip(ctx, false);
        nowBody.setPadding(ui.s(3f), 0, ui.s(9f), 0);
        nowBody.transparentIdle = true;
        nowBody.refresh();
        nowArt = new ImageView(ctx);
        nowArt.setScaleType(ImageView.ScaleType.FIT_CENTER);
        nowBody.addView(nowArt, new LinearLayout.LayoutParams(ui.s(28f), ui.s(28f)));
        LinearLayout texts = new LinearLayout(ctx);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setGravity(Gravity.CENTER_VERTICAL);
        nowSrc = label(ctx, 7.8f, true);
        nowSrc.setTextColor(0xFFF2C138);
        nowSrc.setLetterSpacing(0.06f);
        texts.addView(nowSrc);
        nowTitle = label(ctx, 10.8f, true);
        texts.addView(nowTitle);
        LinearLayout.LayoutParams txLp = new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
        txLp.leftMargin = ui.s(7f);
        nowBody.addView(texts, txLp);
        nowBody.extraText = nowSrc;
        nowBody.action = A_NOW_OPEN;
        nowGroup.addView(nowBody, new LinearLayout.LayoutParams(0, ui.s(32f), 1f));

        prevBtn = roundButton(ctx, R.drawable.ic_prev, "Previous", A_PREV);
        nowGroup.addView(prevBtn, roundLp(2f));
        playBtn = roundButton(ctx, R.drawable.ic_play, "Play / Pause", A_PLAY);
        playIcon = (ImageView) playBtn.getChildAt(0);
        nowGroup.addView(playBtn, roundLp(3f));
        nextBtn = roundButton(ctx, R.drawable.ic_next, "Next", A_NEXT);
        nowGroup.addView(nextBtn, roundLp(3f));

        // 4. System gauges: RAM / Swap / Disk + RAM used/total
        statsChip = new Chip(ctx, false);
        statsChip.setPadding(ui.s(8f), 0, ui.s(10f), 0);
        gauges = new GaugesView(ctx, ui);
        statsChip.addView(gauges, new LinearLayout.LayoutParams(ui.s(202f), ui.s(32f)));
        statsChip.gauges = gauges;
        statsChip.hint = "TV Health";
        statsChip.action = A_STATS;
        row.addView(statsChip, chipLp(7f));

        // 5. Internet monitor: live downlink / uplink
        netChip = new Chip(ctx, false);
        netDot = new View(ctx);
        netDot.setBackground(oval(0xFF34E89E, 0, 0));
        netChip.addView(netDot, new LinearLayout.LayoutParams(ui.s(6f), ui.s(6f)));
        netText = label(ctx, 10.5f, true);
        netText.setMinWidth(ui.s(104f));
        netText.setText("\u2193 0.0  \u2191 0.0 Mbps");
        netChip.addView(netText, textLp(6f));
        netChip.hint = "Wi-Fi settings";
        netChip.action = A_NET;
        row.addView(netChip, chipLp(7f));

        // 6. Quick actions (USB appears only while a drive is mounted)
        usbBtn = roundButton(ctx, R.drawable.ic_usb, "USB Drive \u00B7 Open files", A_USB);
        usbBtn.emerald = true;
        usbBtn.refresh();
        boostBtn = roundButton(ctx, R.drawable.ic_clean, "Boost RAM", A_BOOST);
        wallpaperBtn = roundButton(ctx, R.drawable.ic_wallpaper, "Next wallpaper", A_WALLPAPER);
        wifiBtn = roundButton(ctx, R.drawable.ic_wifi, "Wi-Fi", A_WIFI);
        btBtn = roundButton(ctx, R.drawable.ic_bluetooth, "Bluetooth", A_BLUETOOTH);
        quickRow.addView(boostBtn, roundLp(0f));
        quickRow.addView(wallpaperBtn, roundLp(QUICK_GAP));
        quickRow.addView(wifiBtn, roundLp(QUICK_GAP));
        quickRow.addView(btBtn, roundLp(QUICK_GAP));

        // Hint bubble under the focused pill
        tooltip = new TextView(ctx);
        tooltip.setTextColor(Color.WHITE);
        tooltip.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        ui.textSize(tooltip, 10.5f);
        tooltip.setSingleLine(true);
        tooltip.setBackground(ui.roundedBox(11f, 0xE60A0F1A, 1f, 0x4DFFFFFF));
        tooltip.setPadding(ui.s(10f), ui.s(3f), ui.s(10f), ui.s(3f));
        tooltip.setAlpha(0f);
        LayoutParams ttLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.LEFT);
        ttLp.topMargin = ui.s(43f);
        addView(tooltip, ttLp);

        rebuildFocusOrder();
        setNowPlaying(null, null, false, true, null, null);
    }

    // =========================================================================
    // Data binding
    // =========================================================================

    public void setGreeting(String text, int iconRes) {
        if (!TextUtils.equals(greetText.getText(), text)) greetText.setText(text);
        if (iconRes != 0 && !Integer.valueOf(iconRes).equals(greetIcon.getTag())) {
            greetIcon.setTag(iconRes);
            greetIcon.setImageResource(iconRes);
        }
    }

    public void setWeather(String text, int iconRes) {
        if (!TextUtils.equals(weatherText.getText(), text)) weatherText.setText(text);
        if (iconRes == 0) {
            weatherIcon.setVisibility(GONE);
        } else {
            weatherIcon.setVisibility(VISIBLE);
            if (!Integer.valueOf(iconRes).equals(weatherIcon.getTag())) {
                weatherIcon.setTag(iconRes);
                weatherIcon.setImageResource(iconRes);
            }
        }
    }

    /**
     * @param art      live cover (not owned; copied small), may be null
     * @param appIcon  fallback icon when there is no cover
     * @param playing  live playing state
     * @param idle     nothing playing: show "NOT PLAYING · LAST USED"
     * @param appLabel label of the playing / last app
     * @param title    track title (or app label when idle)
     */
    public void setNowPlaying(Bitmap art, Drawable appIcon, boolean playing, boolean idle,
                              String appLabel, String title) {
        nowIdle = idle;
        nowAppLabel = appLabel != null ? appLabel : "";
        String src;
        String ttl;
        if (idle) {
            src = !nowAppLabel.isEmpty() ? "NOT PLAYING \u00B7 LAST USED" : "NOT PLAYING";
            ttl = !nowAppLabel.isEmpty() ? nowAppLabel : "Nothing playing";
        } else {
            src = (playing ? "NOW PLAYING" : "PAUSED")
                    + (nowAppLabel.isEmpty() ? "" : " \u00B7 " + nowAppLabel.toUpperCase(java.util.Locale.getDefault()));
            ttl = !TextUtils.isEmpty(title) ? title : (nowAppLabel.isEmpty() ? "Music" : nowAppLabel);
        }
        if (!TextUtils.equals(nowSrc.getText(), src)) nowSrc.setText(src);
        if (!TextUtils.equals(nowTitle.getText(), ttl)) nowTitle.setText(ttl);
        int playRes = playing && !idle ? R.drawable.ic_pause : R.drawable.ic_play;
        if (!Integer.valueOf(playRes).equals(playIcon.getTag())) {
            playIcon.setTag(playRes);
            playIcon.setImageResource(playRes);
        }
        prevBtn.setAlpha(idle ? 0.45f : 1f);
        nextBtn.setAlpha(idle ? 0.45f : 1f);
        nowBody.hint = idle
                ? (!nowAppLabel.isEmpty() ? "Open " + nowAppLabel : "All apps")
                : ("Open " + (nowAppLabel.isEmpty() ? "player" : nowAppLabel));
        playBtn.hint = idle ? (!nowAppLabel.isEmpty() ? "Play: open " + nowAppLabel : "Play") : "Play / Pause";

        String key = (art != null ? ("a" + System.identityHashCode(art)) : ("i" + (appIcon != null ? System.identityHashCode(appIcon) : 0)));
        if (key.equals(nowArtKey)) return;
        nowArtKey = key;
        Bitmap prev = nowArtBmp;
        nowArtBmp = null;
        if (art != null && !art.isRecycled()) {
            int px = ui.s(28f);
            nowArtBmp = MaliBitmapLoader.bakeRoundedBitmap(art, px, px, ui.s(7f), false);
        }
        if (nowArtBmp != null) {
            nowArt.setPadding(0, 0, 0, 0);
            nowArt.setBackground(null);
            nowArt.clearColorFilter();
            nowArt.setImageBitmap(nowArtBmp);
        } else {
            int pad = ui.s(appIcon != null ? 2f : 6f);
            nowArt.setPadding(pad, pad, pad, pad);
            nowArt.setBackground(ui.roundedBox(7f, 0xFF1B2336, 0f, 0));
            if (appIcon != null) {
                nowArt.setImageDrawable(appIcon);
            } else {
                nowArt.setImageResource(R.drawable.ic_music);
            }
        }
        if (prev != null && prev != nowArtBmp && !prev.isRecycled()) {
            final Bitmap old = prev;
            postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (old != nowArtBmp && !old.isRecycled()) old.recycle();
                }
            }, 400L);
        }
    }

    public boolean isNowIdle() {
        return nowIdle;
    }

    public void setStats(int ramPct, int swapPct, int diskPct, String ramText) {
        gauges.set(ramPct, swapPct, diskPct, ramText);
    }

    public void setNet(boolean online, String down, String up) {
        String t = online ? (down + "  " + up) : "Offline";
        if (!TextUtils.equals(netText.getText(), t)) netText.setText(t);
        Object tag = netDot.getTag();
        if (tag == null || ((Boolean) tag) != online) {
            netDot.setTag(online);
            netDot.setBackground(oval(online ? 0xFF34E89E : 0xFFFF6B6B, 0, 0));
        }
    }

    public void setUsb(boolean present, String label) {
        if (label != null && !label.isEmpty()) usbLabel = label;
        usbBtn.hint = usbLabel + " \u00B7 Open files";
        if (present == usbShown) return;
        usbShown = present;
        Chip focused = (focusIdx >= 0 && focusIdx < focusOrder.size()) ? focusOrder.get(focusIdx) : null;
        if (present) {
            if (usbBtn.getParent() == null) {
                quickRow.addView(usbBtn, 0, roundLp(0f));
                setLp(boostBtn, QUICK_GAP);
            }
        } else if (usbBtn.getParent() == quickRow) {
            quickRow.removeView(usbBtn);
            setLp(boostBtn, 0f);
        }
        mainRowLp.rightMargin = ui.s(QUICK_RIGHT + quickWidth(present) + 10f);
        row.setLayoutParams(mainRowLp);
        rebuildFocusOrder();
        if (focused != null) {
            int ni = focusOrder.indexOf(focused);
            if (ni < 0) ni = Math.min(focusIdx, focusOrder.size() - 1);
            focusIdx = ni;
            refreshFocus();
        }
    }

    public void releaseBitmaps() {
        nowArt.setImageDrawable(null);
        if (nowArtBmp != null && !nowArtBmp.isRecycled()) nowArtBmp.recycle();
        nowArtBmp = null;
        nowArtKey = "";
    }

    // =========================================================================
    // Focus / keys
    // =========================================================================

    public boolean hasHeaderFocus() {
        return focusIdx >= 0;
    }

    /** Enter from the stage below: lands on Play / Pause (like Lite Home), or the last pill used. */
    public void enter() {
        int idx = lastIdx >= 0 && lastIdx < focusOrder.size() ? lastIdx : focusOrder.indexOf(playBtn);
        focusIdx = Math.max(0, idx);
        refreshFocus();
    }

    public void clearHeaderFocus() {
        if (focusIdx >= 0) lastIdx = focusIdx;
        focusIdx = -1;
        refreshFocus();
    }

    /** Returns false when focus should leave the header downwards (back to the stage). */
    public boolean handleKeyDown(int keyCode) {
        if (focusIdx < 0) return false;
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
                if (focusIdx > 0) {
                    focusIdx--;
                    refreshFocus();
                } else {
                    nudge(-1);
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (focusIdx < focusOrder.size() - 1) {
                    focusIdx++;
                    refreshFocus();
                } else {
                    nudge(1);
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                clearHeaderFocus();
                return false;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
                Chip c = focusOrder.get(focusIdx);
                pressPulse(c);
                if (listener != null && c.action != null) listener.onHeaderAction(c.action);
                return true;
            default:
                return true;
        }
    }

    private void rebuildFocusOrder() {
        focusOrder.clear();
        focusOrder.add(greetChip);
        focusOrder.add(weatherChip);
        focusOrder.add(nowBody);
        focusOrder.add(prevBtn);
        focusOrder.add(playBtn);
        focusOrder.add(nextBtn);
        focusOrder.add(statsChip);
        focusOrder.add(netChip);
        if (usbShown) focusOrder.add(usbBtn);
        focusOrder.add(boostBtn);
        focusOrder.add(wallpaperBtn);
        focusOrder.add(wifiBtn);
        focusOrder.add(btBtn);
        if (focusIdx >= focusOrder.size()) focusIdx = focusOrder.size() - 1;
    }

    private void refreshFocus() {
        for (int i = 0; i < focusOrder.size(); i++) {
            focusOrder.get(i).setChipFocused(i == focusIdx);
        }
        if (focusIdx < 0) {
            tooltip.animate().alpha(0f).setDuration(120L).start();
            return;
        }
        final Chip c = focusOrder.get(focusIdx);
        if (TextUtils.isEmpty(c.hint)) {
            tooltip.animate().alpha(0f).setDuration(120L).start();
            return;
        }
        tooltip.setText(c.hint);
        post(new Runnable() {
            @Override
            public void run() {
                if (focusIdx < 0) return;
                int cx = centerXInSelf(c);
                int tw = tooltip.getWidth() > 0 ? tooltip.getWidth() : tooltip.getMeasuredWidth();
                float x = Math.max(ui.s(8f), Math.min(getWidth() - tw - ui.s(8f), cx - tw / 2f));
                tooltip.setTranslationX(x);
                tooltip.animate().alpha(0.96f).setDuration(150L).start();
            }
        });
    }

    private int centerXInSelf(View v) {
        int x = v.getWidth() / 2;
        View cur = v;
        while (cur != null && cur != this) {
            x += cur.getLeft();
            if (!(cur.getParent() instanceof View)) break;
            cur = (View) cur.getParent();
        }
        return x;
    }

    private void nudge(int dir) {
        if (focusIdx < 0) return;
        final View v = focusOrder.get(focusIdx);
        v.animate().cancel();
        v.animate().translationX(dir * ui.vPx(5f)).setDuration(80L).withEndAction(new Runnable() {
            @Override
            public void run() {
                v.animate().translationX(0f).setDuration(140L).setInterpolator(UiScale.EASE_OUT).start();
            }
        }).start();
    }

    private void pressPulse(final View v) {
        v.animate().cancel();
        v.animate().scaleX(0.94f).scaleY(0.94f).setDuration(70L).withEndAction(new Runnable() {
            @Override
            public void run() {
                v.animate().scaleX(1.08f).scaleY(1.08f).setDuration(150L).setInterpolator(UiScale.EASE_OUT).start();
            }
        }).start();
    }

    // =========================================================================
    // Builders
    // =========================================================================

    private GradientDrawable glass(float radius) {
        return ui.roundedBox(radius, IDLE_BG, 1f, IDLE_STROKE);
    }

    private GradientDrawable oval(int fill, float strokeV, int strokeColor) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(fill);
        if (strokeV > 0f) d.setStroke(ui.s(strokeV), strokeColor);
        return d;
    }

    private ImageView icon(Context ctx, int res, boolean tintable) {
        ImageView iv = new ImageView(ctx);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setImageResource(res);
        iv.setTag(res);
        return iv;
    }

    private TextView label(Context ctx, float sp, boolean bold) {
        TextView tv = new TextView(ctx);
        tv.setTextColor(TEXT);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setIncludeFontPadding(false);
        tv.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        ui.textSize(tv, sp);
        return tv;
    }

    private LinearLayout.LayoutParams iconLp(float size) {
        return new LinearLayout.LayoutParams(ui.s(size), ui.s(size));
    }

    private LinearLayout.LayoutParams textLp(float leftMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = ui.s(leftMargin);
        return lp;
    }

    private LinearLayout.LayoutParams chipLp(float leftMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT);
        lp.leftMargin = ui.s(leftMargin);
        return lp;
    }

    private static final float QUICK_RIGHT = 24f;
    private static final float QUICK_GAP = 8f;

    /** Width (virtual dp) of the quick cluster: 30 dp buttons with QUICK_GAP between them. */
    private static float quickWidth(boolean withUsb) {
        int n = withUsb ? 5 : 4;
        return n * 30f + (n - 1) * QUICK_GAP;
    }

    private LinearLayout.LayoutParams roundLp(float leftMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ui.s(30f), ui.s(30f));
        lp.leftMargin = ui.s(leftMargin);
        return lp;
    }

    private void setLp(View v, float leftMargin) {
        ViewGroup.LayoutParams p = v.getLayoutParams();
        if (p instanceof LinearLayout.LayoutParams) {
            ((LinearLayout.LayoutParams) p).leftMargin = ui.s(leftMargin);
            v.setLayoutParams(p);
        }
    }

    private Chip roundButton(Context ctx, int iconRes, String hint, String action) {
        Chip b = new Chip(ctx, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(0, 0, 0, 0);
        ImageView iv = icon(ctx, iconRes, true);
        int p = ui.s(7f);
        iv.setPadding(p, p, p, p);
        b.addView(iv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        b.tintIcon = iv;
        b.hint = hint;
        b.action = action;
        b.refresh();
        return b;
    }

    /** One focusable pill / round button. */
    private final class Chip extends LinearLayout {
        final boolean round;
        boolean focusedNow = false;
        boolean transparentIdle = false;
        boolean emerald = false;
        String hint;
        String action;
        ImageView tintIcon;
        TextView extraText;
        GaugesView gauges;

        Chip(Context ctx, boolean round) {
            super(ctx);
            this.round = round;
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setClipChildren(false);
            if (!round) setPadding(ui.s(11f), 0, ui.s(13f), 0);
            refresh();
        }

        void setChipFocused(boolean f) {
            if (f == focusedNow) return;
            focusedNow = f;
            refresh();
            float target = f ? 1.08f : 1f;
            animate().cancel();
            animate().scaleX(target).scaleY(target).translationX(0f).setDuration(170L)
                    .setInterpolator(UiScale.EASE_OUT).start();
        }

        void refresh() {
            if (round) {
                if (focusedNow) setBackground(oval(FOCUS_BG, 0f, 0));
                else if (emerald) setBackground(oval(0xD60A1E1A, 1.6f, 0xB36CF2C2));
                else setBackground(oval(IDLE_BG, 1f, IDLE_STROKE));
            } else if (focusedNow) {
                setBackground(ui.roundedBox(transparentIdle ? 15f : 18f, FOCUS_BG, 0f, 0));
            } else {
                setBackground(transparentIdle ? null : glass(18f));
            }
            int txt = focusedNow ? TEXT_DARK : TEXT;
            for (int i = 0; i < getChildCount(); i++) tintText(getChildAt(i), txt);
            if (extraText != null) extraText.setTextColor(focusedNow ? 0xFF8A5A00 : 0xFFF2C138);
            if (tintIcon != null) {
                if (focusedNow) tintIcon.setColorFilter(TEXT_DARK, PorterDuff.Mode.SRC_IN);
                else if (emerald) tintIcon.setColorFilter(0xFF7CF7CC, PorterDuff.Mode.SRC_IN);
                else tintIcon.clearColorFilter();
            }
            if (gauges != null) gauges.setInverted(focusedNow);
        }

        private void tintText(View v, int color) {
            if (v instanceof TextView) {
                ((TextView) v).setTextColor(color);
            } else if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                for (int i = 0; i < g.getChildCount(); i++) tintText(g.getChildAt(i), color);
            }
        }
    }

    /** Three mini activity rings (RAM / Swap / Disk) + RAM used/total, drawn in one View. */
    private static final class GaugesView extends View {
        private final UiScale ui;
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pct = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint lbl = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mem = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF oval = new RectF();
        private int ram, swap, disk;
        private String ramText = "";
        private boolean inverted = false;

        GaugesView(Context ctx, UiScale ui) {
            super(ctx);
            this.ui = ui;
            track.setStyle(Paint.Style.STROKE);
            track.setStrokeWidth(ui.vPx(2.6f));
            arc.setStyle(Paint.Style.STROKE);
            arc.setStrokeWidth(ui.vPx(2.6f));
            arc.setStrokeCap(Paint.Cap.ROUND);
            pct.setTextAlign(Paint.Align.CENTER);
            pct.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            pct.setTextSize(ui.vPx(7.6f));
            lbl.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            lbl.setTextSize(ui.vPx(8.4f));
            mem.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            mem.setTextSize(ui.vPx(9.2f));
            mem.setTextAlign(Paint.Align.RIGHT);
        }

        void set(int r, int s, int d, String rt) {
            String t = rt != null ? rt : "";
            if (r == ram && s == swap && d == disk && t.equals(ramText)) return;
            ram = r;
            swap = s;
            disk = d;
            ramText = t;
            invalidate();
        }

        void setInverted(boolean inv) {
            if (inv != inverted) {
                inverted = inv;
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas c) {
            float h = getHeight();
            float w = getWidth();
            if (h <= 0 || w <= 0) return;
            float r = ui.vPx(10.5f);
            float cy = h / 2f;
            float x = r + ui.vPx(1.5f);
            int fg = inverted ? 0xFF111318 : Color.WHITE;
            track.setColor(inverted ? 0x30000000 : 0x38FFFFFF);
            pct.setColor(fg);
            lbl.setColor(inverted ? 0xFF3A4152 : 0xFFD4E0F0);
            mem.setColor(inverted ? 0xFF3A4152 : 0xFF9EB4D1);
            x = ring(c, x, cy, r, ram, ram >= 78 ? 0xFFFF7A6B : 0xFF34C99A, "RAM");
            x = ring(c, x, cy, r, swap, 0xFF5AA2F0, "Swap");
            ring(c, x, cy, r, disk, 0xFFE8A93C, "Disk");
            if (!ramText.isEmpty()) {
                c.drawText(ramText.replace(" MB", "M").replace(" / ", "/"), w, cy + ui.vPx(3.2f), mem);
            }
        }

        private float ring(Canvas c, float cx, float cy, float r, int value, int color, String label) {
            oval.set(cx - r, cy - r, cx + r, cy + r);
            c.drawArc(oval, 0f, 360f, false, track);
            arc.setColor(color);
            c.drawArc(oval, -90f, Math.max(4f, value * 3.6f), false, arc);
            c.drawText(String.valueOf(value), cx, cy + ui.vPx(2.7f), pct);
            float lx = cx + r + ui.vPx(3.5f);
            c.drawText(label, lx, cy + ui.vPx(3f), lbl);
            return lx + lbl.measureText(label) + ui.vPx(8f) + r;
        }
    }
}
