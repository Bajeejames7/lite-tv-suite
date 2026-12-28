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
import java.util.Locale;

/**
 * Lite Home's header, laid out like a calm TV OS status area on the 1280x720 virtual grid
 * (the bento panel starts at y = 40 and spans x = 178..1102):
 *
 *   x 24 .. ~200, y 3..38    identity: "Good evening, Bajee" over a quiet weather line, no plate
 *   centred, y 5..35         Now Playing island: one glass capsule that hugs its content
 *   right 24, y 5..35        quick actions capsule (USB, Boost, Wallpaper, Wi-Fi, Bluetooth)
 *   right 24, y 44..         right status column: big clock, date, then one small glass card
 *                            (RAM / Swap / Disk concentric rings + live internet speed)
 *
 * Every row in the top band shares the same 20 dp centre line, and every right-hand element
 * shares the same right edge (x = 1256), so nothing fights for space above the panel.
 *
 * D-pad: Up from the stage lands on Play / Pause (or the last item used). Left / Right walk the
 * top band; Down from the greeting reaches the weather line; Down from the quick actions drops
 * into the status card (RAM row, then internet row); Down anywhere else returns to the stage.
 * Plain Views + GradientDrawables + LiquidGlass painters (no clipPath, no RenderEffect).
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

    private static final int TEXT = 0xFFF5F8FF;
    private static final int TEXT_QUIET = 0xD2E8EEF8;
    private static final int TEXT_SHADOW = 0x99000000;

    // ---- grid (virtual dp) ----
    private static final float EDGE = 24f;        // outer margin, left text + right edge
    private static final float BAND_TOP = 5f;     // top of the 30 dp capsules
    private static final float BAND_H = 30f;      // capsule height (centre line y = 20)
    private static final float BTN = 24f;         // round button inside a capsule
    private static final float BTN_GAP = 2f;
    private static final float CAP_PAD = 3f;
    private static final float COL_TOP = 44f;     // right status column (clock) top
    private static final float CARD_W = 144f;     // status card width (x 1112..1256, 10 dp off the panel)

    private final UiScale ui;
    private final Listener listener;
    private final TextView tooltip;

    private final LinearLayout idCol;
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

    private final LinearLayout quickRow;
    private final Chip usbBtn;
    private final Chip boostBtn;
    private final Chip wallpaperBtn;
    private final Chip wifiBtn;
    private final Chip btBtn;

    private final LinearLayout statusCol;
    private final TextView clockText;
    private final TextView dateText;
    private final LinearLayout statusCard;
    private final Chip statsChip;
    private final GaugesView gauges;
    private final Chip netChip;
    private final View netDot;
    private final TextView netText;

    /** Left / Right order along the top band (the weather line shares the greeting's slot). */
    private final List<Chip> topRow = new ArrayList<Chip>();
    private final List<Chip> allChips = new ArrayList<Chip>();
    private Chip focused;
    private Chip lastFocused;
    private Chip lastQuick;
    private Chip lastIdentity;

    private boolean usbShown = false;
    private String usbLabel = "USB Drive";
    private String nowAppLabel = "";
    private boolean nowIdle = true;
    private boolean nowIdleApplied = false;
    private Bitmap nowArtBmp;
    private String nowArtKey = "";

    public HeaderOverlayView(Context ctx, UiScale ui, Listener listener) {
        super(ctx);
        this.ui = ui;
        this.listener = listener;
        setClipChildren(false);
        setClipToPadding(false);

        // ------------------------------------------------------------------
        // 1. Identity (top left): greeting over a quiet weather line, plain text
        // ------------------------------------------------------------------
        idCol = new LinearLayout(ctx);
        idCol.setOrientation(LinearLayout.VERTICAL);
        idCol.setClipChildren(false);
        idCol.setClipToPadding(false);
        LayoutParams idLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.LEFT);
        idLp.topMargin = ui.s(3f);
        idLp.leftMargin = ui.s(EDGE - 8f); // chip padding 8 puts the glyphs on x = 24
        addView(idCol, idLp);

        greetChip = textChip(ctx, 19f, TEXT);
        greetIcon = icon(ctx, R.drawable.ic_time_morning);
        greetChip.addView(greetIcon, iconLp(13f));
        greetText = label(ctx, 13f, true);
        greetText.setMaxWidth(ui.s(230f));
        greetText.setShadowLayer(ui.vPx(6f), 0f, ui.vPx(1.5f), TEXT_SHADOW);
        greetChip.addView(greetText, textLp(6f));
        greetChip.hint = "Change greeting name";
        greetChip.action = A_GREETING;
        greetChip.anchor = idCol;
        idCol.addView(greetChip, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ui.s(19f)));

        weatherChip = textChip(ctx, 16f, TEXT_QUIET);
        weatherIcon = icon(ctx, R.drawable.ic_wx_partly);
        weatherChip.addView(weatherIcon, iconLp(13f));
        weatherText = label(ctx, 10.5f, false);
        weatherText.setMaxWidth(ui.s(230f));
        weatherText.setShadowLayer(ui.vPx(5f), 0f, ui.vPx(1.2f), TEXT_SHADOW);
        weatherText.setText("Kutus");
        weatherChip.addView(weatherText, textLp(6f));
        weatherChip.hint = "Refresh weather";
        weatherChip.action = A_WEATHER;
        weatherChip.anchor = idCol;
        idCol.addView(weatherChip, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ui.s(16f)));

        // ------------------------------------------------------------------
        // 2. Now Playing island (top centre): [art + source + title] [Prev] [Play] [Next]
        // ------------------------------------------------------------------
        nowGroup = new LinearLayout(ctx);
        nowGroup.setOrientation(LinearLayout.HORIZONTAL);
        nowGroup.setGravity(Gravity.CENTER_VERTICAL);
        nowGroup.setClipChildren(false);
        nowGroup.setClipToPadding(false);
        nowGroup.setBackground(LiquidGlass.surface(ui, BAND_H / 2f, 0.66f, 0.30f, true));
        nowGroup.setPadding(ui.s(CAP_PAD), 0, ui.s(CAP_PAD), 0);
        LayoutParams ngLp = new LayoutParams(LayoutParams.WRAP_CONTENT, ui.s(BAND_H), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        ngLp.topMargin = ui.s(BAND_TOP);
        addView(nowGroup, ngLp);

        nowBody = new Chip(ctx, false);
        nowBody.radiusV = (BAND_H - 2f * CAP_PAD) / 2f;
        nowBody.setPadding(ui.s(2f), 0, ui.s(10f), 0);
        nowBody.transparentIdle = true;
        nowBody.anchor = nowGroup;
        nowBody.refresh();
        nowArt = new ImageView(ctx);
        nowArt.setScaleType(ImageView.ScaleType.FIT_CENTER);
        nowArt.setForeground(LiquidGlass.rim(ui, 6f));
        nowBody.addView(nowArt, new LinearLayout.LayoutParams(ui.s(20f), ui.s(20f)));
        LinearLayout texts = new LinearLayout(ctx);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setGravity(Gravity.CENTER_VERTICAL);
        nowSrc = label(ctx, 7.2f, true);
        nowSrc.setTextColor(LiquidGlass.GOLD);
        nowSrc.setLetterSpacing(0.07f);
        nowSrc.setMaxWidth(ui.s(230f));
        texts.addView(nowSrc);
        nowTitle = label(ctx, 10.2f, true);
        nowTitle.setMaxWidth(ui.s(230f));
        LinearLayout.LayoutParams ttlLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ttlLp.topMargin = ui.s(1f);
        texts.addView(nowTitle, ttlLp);
        nowBody.addView(texts, textLp(7f));
        nowBody.extraText = nowSrc;
        nowBody.action = A_NOW_OPEN;
        nowGroup.addView(nowBody, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ui.s(BAND_H - 2f * CAP_PAD)));

        prevBtn = roundButton(ctx, R.drawable.ic_prev, "Previous", A_PREV, true);
        prevBtn.anchor = nowGroup;
        nowGroup.addView(prevBtn, roundLp(4f));
        playBtn = roundButton(ctx, R.drawable.ic_play, "Play / Pause", A_PLAY, false);
        playBtn.anchor = nowGroup;
        playIcon = (ImageView) playBtn.getChildAt(0);
        nowGroup.addView(playBtn, roundLp(BTN_GAP));
        nextBtn = roundButton(ctx, R.drawable.ic_next, "Next", A_NEXT, true);
        nextBtn.anchor = nowGroup;
        nowGroup.addView(nextBtn, roundLp(BTN_GAP));

        // ------------------------------------------------------------------
        // 3. Quick actions capsule (top right; USB appears only while a drive is mounted)
        // ------------------------------------------------------------------
        quickRow = new LinearLayout(ctx);
        quickRow.setOrientation(LinearLayout.HORIZONTAL);
        quickRow.setGravity(Gravity.CENTER_VERTICAL);
        quickRow.setClipChildren(false);
        quickRow.setClipToPadding(false);
        quickRow.setBackground(LiquidGlass.surface(ui, BAND_H / 2f, 0.66f, 0.30f, true));
        quickRow.setPadding(ui.s(CAP_PAD), 0, ui.s(CAP_PAD), 0);
        LayoutParams qLp = new LayoutParams(LayoutParams.WRAP_CONTENT, ui.s(BAND_H), Gravity.TOP | Gravity.RIGHT);
        qLp.topMargin = ui.s(BAND_TOP);
        qLp.rightMargin = ui.s(EDGE);
        addView(quickRow, qLp);

        usbBtn = roundButton(ctx, R.drawable.ic_usb, "USB Drive \u00B7 Open files", A_USB, true);
        usbBtn.emerald = true;
        usbBtn.tint = 0xFF6CF2C2;
        boostBtn = roundButton(ctx, R.drawable.ic_clean, "Boost RAM", A_BOOST, true);
        wallpaperBtn = roundButton(ctx, R.drawable.ic_wallpaper, "Next wallpaper", A_WALLPAPER, true);
        wifiBtn = roundButton(ctx, R.drawable.ic_wifi, "Wi-Fi", A_WIFI, true);
        btBtn = roundButton(ctx, R.drawable.ic_bluetooth, "Bluetooth", A_BLUETOOTH, true);
        boostBtn.tint = 0xFFFFC46B;
        wallpaperBtn.tint = 0xFFC9A6FF;
        wifiBtn.tint = 0xFF7CC8FF;
        btBtn.tint = 0xFF6FA8FF;
        Chip[] quick = { usbBtn, boostBtn, wallpaperBtn, wifiBtn, btBtn };
        for (Chip q : quick) {
            q.tipLeft = true;
            q.anchor = quickRow;
            q.refresh();
        }
        quickRow.addView(boostBtn, roundLp(0f));
        quickRow.addView(wallpaperBtn, roundLp(BTN_GAP));
        quickRow.addView(wifiBtn, roundLp(BTN_GAP));
        quickRow.addView(btBtn, roundLp(BTN_GAP));

        // ------------------------------------------------------------------
        // 4. Right status column: clock, date, status card
        // ------------------------------------------------------------------
        statusCol = new LinearLayout(ctx);
        statusCol.setOrientation(LinearLayout.VERTICAL);
        statusCol.setGravity(Gravity.RIGHT);
        statusCol.setClipChildren(false);
        statusCol.setClipToPadding(false);
        LayoutParams scLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.RIGHT);
        scLp.topMargin = ui.s(COL_TOP);
        scLp.rightMargin = ui.s(EDGE);
        addView(statusCol, scLp);

        clockText = new TextView(ctx);
        clockText.setTextColor(Color.WHITE);
        clockText.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        clockText.setIncludeFontPadding(false);
        clockText.setLetterSpacing(-0.02f);
        clockText.setSingleLine(true);
        ui.textSize(clockText, 34f);
        clockText.setShadowLayer(ui.vPx(8f), 0f, ui.vPx(2f), 0xBB000000);
        statusCol.addView(clockText, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        dateText = new TextView(ctx);
        dateText.setTextColor(0xC8FFFFFF);
        dateText.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        dateText.setIncludeFontPadding(false);
        dateText.setSingleLine(true);
        ui.textSize(dateText, 12.5f);
        dateText.setShadowLayer(ui.vPx(6f), 0f, ui.vPx(1.5f), 0xAA000000);
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dLp.topMargin = ui.s(4f);
        dLp.rightMargin = ui.s(1f);
        statusCol.addView(dateText, dLp);

        statusCard = new LinearLayout(ctx);
        statusCard.setOrientation(LinearLayout.VERTICAL);
        statusCard.setClipChildren(false);
        statusCard.setClipToPadding(false);
        statusCard.setBackground(LiquidGlass.surface(ui, 14f, 0.66f, 0.22f, true));
        statusCard.setPadding(ui.s(3f), ui.s(3f), ui.s(3f), ui.s(3f));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(ui.s(CARD_W), ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.topMargin = ui.s(11f);
        statusCol.addView(statusCard, cardLp);

        // Row 1: RAM / Swap / Disk concentric rings + "62% RAM" + used/total
        statsChip = new Chip(ctx, false);
        statsChip.radiusV = 11f;
        statsChip.transparentIdle = true;
        statsChip.tint = 0xFF5FD6AE;
        statsChip.focusScale = 1.03f;
        statsChip.anchor = statusCard;
        statsChip.setPadding(ui.s(5f), 0, ui.s(8f), 0);
        gauges = new GaugesView(ctx, ui);
        statsChip.addView(gauges, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        statsChip.hint = "TV Health";
        statsChip.action = A_STATS;
        statsChip.refresh();
        statusCard.addView(statsChip, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.s(26f)));

        // Row 2: status dot (centred under the rings) + live downlink / uplink
        netChip = new Chip(ctx, false);
        netChip.radiusV = 11f;
        netChip.transparentIdle = true;
        netChip.tint = LiquidGlass.ICE;
        netChip.focusScale = 1.03f;
        netChip.anchor = statusCard;
        netChip.textColor = 0xFFE4ECF7;
        netChip.setPadding(ui.s(5f), 0, ui.s(8f), 0);
        netDot = new View(ctx);
        netDot.setBackground(oval(0xFF34E89E, 0.8f, 0x66FFFFFF));
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(ui.s(6f), ui.s(6f));
        dotLp.leftMargin = ui.s(GaugesView.RING_CX - 3f);
        netChip.addView(netDot, dotLp);
        netText = label(ctx, 10f, true);
        netText.setText("\u2193 0.0  \u2191 0.0 Mbps");
        // text starts on the same x as "62%" in the row above
        netChip.addView(netText, textLp(GaugesView.TEXT_X - GaugesView.RING_CX - 3f));
        netChip.hint = "Internet \u00B7 Wi-Fi settings";
        netChip.action = A_NET;
        netChip.refresh();
        LinearLayout.LayoutParams netLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.s(21f));
        netLp.topMargin = ui.s(1f);
        statusCard.addView(netChip, netLp);

        // ------------------------------------------------------------------
        // Hint bubble next to the focused item
        // ------------------------------------------------------------------
        tooltip = new TextView(ctx);
        tooltip.setTextColor(Color.WHITE);
        tooltip.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        ui.textSize(tooltip, 10.5f);
        tooltip.setSingleLine(true);
        tooltip.setIncludeFontPadding(false);
        tooltip.setBackground(LiquidGlass.surface(ui, 10f, 0.84f, 0.30f, true));
        tooltip.setPadding(ui.s(10f), ui.s(5f), ui.s(10f), ui.s(5f));
        tooltip.setAlpha(0f);
        addView(tooltip, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.LEFT));

        Chip[] every = { greetChip, weatherChip, nowBody, prevBtn, playBtn, nextBtn,
                usbBtn, boostBtn, wallpaperBtn, wifiBtn, btBtn, statsChip, netChip };
        for (Chip c : every) allChips.add(c);

        rebuildFocusOrder();
        setNowPlaying(null, null, false, true, null, null);
    }

    // =========================================================================
    // Clock (StageActivity.updateClocks writes into these)
    // =========================================================================

    public TextView clockView() {
        return clockText;
    }

    public TextView dateView() {
        return dateText;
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
        // quiet single-spaced line: "19° Partly cloudy · Kutus"
        String t = text != null ? text.replace("\u00B0  ", "\u00B0 ").replace("  \u00B7  ", " \u00B7 ") : "";
        if (!TextUtils.equals(weatherText.getText(), t)) weatherText.setText(t);
        if (iconRes == 0) {
            weatherIcon.setVisibility(GONE);
            setLp(weatherText, 0f);
        } else {
            weatherIcon.setVisibility(VISIBLE);
            setLp(weatherText, 6f);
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
            src = !nowAppLabel.isEmpty() ? "LAST PLAYED" : "NOT PLAYING";
            ttl = !nowAppLabel.isEmpty() ? nowAppLabel : "Nothing playing";
        } else {
            src = (playing ? "NOW PLAYING" : "PAUSED")
                    + (nowAppLabel.isEmpty() ? "" : " \u00B7 " + nowAppLabel.toUpperCase(Locale.getDefault()));
            ttl = !TextUtils.isEmpty(title) ? title : (nowAppLabel.isEmpty() ? "Music" : nowAppLabel);
        }
        if (!TextUtils.equals(nowSrc.getText(), src)) nowSrc.setText(src);
        if (!TextUtils.equals(nowTitle.getText(), ttl)) nowTitle.setText(ttl);
        // Letter-spaced labels can be measured short when the text changes: re-measure the island.
        nowSrc.requestLayout();
        nowGroup.requestLayout();
        int playRes = playing && !idle ? R.drawable.ic_pause : R.drawable.ic_play;
        if (!Integer.valueOf(playRes).equals(playIcon.getTag())) {
            playIcon.setTag(playRes);
            playIcon.setImageResource(playRes);
        }
        nowBody.hint = idle
                ? (!nowAppLabel.isEmpty() ? "Open " + nowAppLabel : "All apps")
                : ("Open " + (nowAppLabel.isEmpty() ? "player" : nowAppLabel));
        playBtn.hint = idle ? (!nowAppLabel.isEmpty() ? "Play: open " + nowAppLabel : "Play") : "Play / Pause";

        // Idle island stays compact: Previous / Next only appear while something plays or is paused
        if (!nowIdleApplied || prevBtn.getVisibility() != (idle ? GONE : VISIBLE)) {
            nowIdleApplied = true;
            prevBtn.setVisibility(idle ? GONE : VISIBLE);
            nextBtn.setVisibility(idle ? GONE : VISIBLE);
            setLp(playBtn, idle ? 4f : BTN_GAP);
            boolean moveToPlay = focused == prevBtn || focused == nextBtn;
            rebuildFocusOrder();
            if (moveToPlay) moveFocus(playBtn);
            if (lastFocused == prevBtn || lastFocused == nextBtn) lastFocused = playBtn;
        }

        String key = (art != null ? ("a" + System.identityHashCode(art)) : ("i" + (appIcon != null ? System.identityHashCode(appIcon) : 0)));
        if (key.equals(nowArtKey)) return;
        nowArtKey = key;
        Bitmap prev = nowArtBmp;
        nowArtBmp = null;
        if (art != null && !art.isRecycled()) {
            int px = ui.s(20f);
            nowArtBmp = MaliBitmapLoader.bakeRoundedBitmap(art, px, px, ui.s(6f), false);
        }
        if (nowArtBmp != null) {
            nowArt.setPadding(0, 0, 0, 0);
            nowArt.setBackground(null);
            nowArt.clearColorFilter();
            nowArt.setImageBitmap(nowArtBmp);
        } else {
            int pad = ui.s(appIcon != null ? 1.5f : 5f);
            nowArt.setPadding(pad, pad, pad, pad);
            nowArt.setBackground(LiquidGlass.tinted(ui, 6f, LiquidGlass.ICE));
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
        if (gauges.set(ramPct, swapPct, diskPct, ramText)) {
            statsChip.hint = "TV Health \u00B7 RAM " + ramPct + "%  Swap " + swapPct + "%  Disk " + diskPct + "%";
            if (focused == statsChip) tooltip.setText(statsChip.hint);
        }
    }

    public void setNet(boolean online, String down, String up) {
        String t;
        if (online) {
            String d = down != null ? down.replace(" Mbps", "") : "";
            t = d + "  " + (up != null ? up : "");
        } else {
            t = "Offline";
        }
        if (!TextUtils.equals(netText.getText(), t)) netText.setText(t);
        Object tag = netDot.getTag();
        if (tag == null || ((Boolean) tag) != online) {
            netDot.setTag(online);
            netDot.setBackground(oval(online ? 0xFF34E89E : 0xFFFF6B6B, 0.8f, 0x66FFFFFF));
        }
    }

    public void setUsb(boolean present, String label) {
        if (label != null && !label.isEmpty()) usbLabel = label;
        usbBtn.hint = usbLabel + " \u00B7 Open files";
        if (present == usbShown) return;
        usbShown = present;
        if (present) {
            if (usbBtn.getParent() == null) {
                quickRow.addView(usbBtn, 0, roundLp(0f));
                setLp(boostBtn, BTN_GAP);
            }
        } else if (usbBtn.getParent() == quickRow) {
            quickRow.removeView(usbBtn);
            setLp(boostBtn, 0f);
        }
        rebuildFocusOrder();
        if (focused == usbBtn && !present) moveFocus(boostBtn);
        if (lastFocused == usbBtn && !present) lastFocused = boostBtn;
        if (lastQuick == usbBtn && !present) lastQuick = boostBtn;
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
        return focused != null;
    }

    /** Enter from the stage below: lands on Play / Pause (like Lite Home), or the last item used. */
    public void enter() {
        moveFocus(reachable(lastFocused) ? lastFocused : playBtn);
    }

    public void clearHeaderFocus() {
        if (focused != null) lastFocused = focused;
        focused = null;
        refreshFocus();
    }

    /** Returns false when focus should leave the header downwards (back to the stage). */
    public boolean handleKeyDown(int keyCode) {
        if (focused == null) return false;
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
                stepRow(-1);
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                stepRow(1);
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
                if (focused == weatherChip) {
                    moveFocus(greetChip);
                } else if (focused == netChip) {
                    moveFocus(statsChip);
                } else if (focused == statsChip) {
                    moveFocus(reachable(lastQuick) ? lastQuick : btBtn);
                } else {
                    nudgeY(-1);
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (focused == greetChip) {
                    moveFocus(weatherChip);
                    return true;
                }
                if (focused == statsChip) {
                    moveFocus(netChip);
                    return true;
                }
                if (focused.getParent() == quickRow) {
                    moveFocus(statsChip);
                    return true;
                }
                clearHeaderFocus();
                return false;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
                Chip c = focused;
                pressPulse(c);
                if (listener != null && c.action != null) listener.onHeaderAction(c.action);
                return true;
            default:
                return true;
        }
    }

    /**
     * Top band, left to right: identity (greeting / weather share one slot), Now Playing body,
     * Prev, Play, Next (Prev / Next only while media is live), USB (while mounted), Boost,
     * Wallpaper, Wi-Fi, Bluetooth. The status card under the clock is reached with Down from the
     * quick actions.
     */
    private void rebuildFocusOrder() {
        topRow.clear();
        topRow.add(greetChip);
        topRow.add(nowBody);
        if (prevBtn.getVisibility() == VISIBLE) topRow.add(prevBtn);
        topRow.add(playBtn);
        if (nextBtn.getVisibility() == VISIBLE) topRow.add(nextBtn);
        if (usbShown) topRow.add(usbBtn);
        topRow.add(boostBtn);
        topRow.add(wallpaperBtn);
        topRow.add(wifiBtn);
        topRow.add(btBtn);
        if (focused != null && !reachable(focused)) moveFocus(playBtn);
    }

    private boolean reachable(Chip c) {
        if (c == null) return false;
        return topRow.contains(c) || c == weatherChip || c == statsChip || c == netChip;
    }

    private void stepRow(int dir) {
        if (focused == statsChip || focused == netChip) {
            // the card sits alone under the clock: Left goes back up to the quick actions
            if (dir < 0) {
                moveFocus(reachable(lastQuick) ? lastQuick : btBtn);
            } else {
                nudge(1);
            }
            return;
        }
        int i = topRow.indexOf(focused == weatherChip ? greetChip : focused);
        int ni = i + dir;
        if (i < 0 || ni < 0 || ni >= topRow.size()) {
            nudge(dir);
            return;
        }
        Chip target = topRow.get(ni);
        if (target == greetChip && lastIdentity == weatherChip) target = weatherChip;
        moveFocus(target);
    }

    private void moveFocus(Chip c) {
        focused = c;
        if (c != null) {
            lastFocused = c;
            if (c.getParent() == quickRow) lastQuick = c;
            if (c == greetChip || c == weatherChip) lastIdentity = c;
        }
        refreshFocus();
    }

    private void refreshFocus() {
        for (int i = 0; i < allChips.size(); i++) {
            Chip c = allChips.get(i);
            c.setChipFocused(c == focused);
        }
        if (focused == null || TextUtils.isEmpty(focused.hint)) {
            tooltip.animate().alpha(0f).setDuration(120L).start();
            return;
        }
        final Chip c = focused;
        tooltip.setText(c.hint);
        post(new Runnable() {
            @Override
            public void run() {
                if (focused != c) return;
                placeTooltip(c);
                tooltip.animate().alpha(0.97f).setDuration(150L).start();
            }
        });
    }

    private void placeTooltip(Chip c) {
        tooltip.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        int tw = tooltip.getMeasuredWidth();
        int th = tooltip.getMeasuredHeight();
        int margin = ui.s(8f);
        float x;
        float y;
        if (c.tipLeft) {
            // quick actions: bubble sits left of the capsule so it never covers the clock
            View a = c.anchor != null ? c.anchor : c;
            x = leftInSelf(a) - tw - ui.s(8f);
            y = topInSelf(c) + (c.getHeight() - th) / 2f;
        } else {
            View a = c.anchor != null ? c.anchor : c;
            x = leftInSelf(c) + c.getWidth() / 2f - tw / 2f;
            y = topInSelf(a) + a.getHeight() + ui.s(6f);
        }
        x = Math.max(margin, Math.min(getWidth() - tw - margin, x));
        tooltip.setTranslationX(x);
        tooltip.setTranslationY(y);
    }

    private int leftInSelf(View v) {
        int x = 0;
        View cur = v;
        while (cur != null && cur != this) {
            x += cur.getLeft();
            if (!(cur.getParent() instanceof View)) break;
            cur = (View) cur.getParent();
        }
        return x;
    }

    private int topInSelf(View v) {
        int y = 0;
        View cur = v;
        while (cur != null && cur != this) {
            y += cur.getTop();
            if (!(cur.getParent() instanceof View)) break;
            cur = (View) cur.getParent();
        }
        return y;
    }

    private void nudge(int dir) {
        if (focused == null) return;
        final View v = focused;
        v.animate().cancel();
        v.animate().translationX(dir * ui.vPx(5f)).setDuration(80L).withEndAction(new Runnable() {
            @Override
            public void run() {
                v.animate().translationX(0f).setDuration(140L).setInterpolator(UiScale.EASE_OUT).start();
            }
        }).start();
    }

    private void nudgeY(int dir) {
        if (focused == null) return;
        final View v = focused;
        v.animate().cancel();
        v.animate().translationY(dir * ui.vPx(3f)).setDuration(80L).withEndAction(new Runnable() {
            @Override
            public void run() {
                v.animate().translationY(0f).setDuration(140L).setInterpolator(UiScale.EASE_OUT).start();
            }
        }).start();
    }

    private void pressPulse(final Chip v) {
        v.animate().cancel();
        v.animate().scaleX(0.94f).scaleY(0.94f).setDuration(70L).withEndAction(new Runnable() {
            @Override
            public void run() {
                float s = v.focusedNow ? v.focusScale : 1f;
                v.animate().scaleX(s).scaleY(s).setDuration(150L).setInterpolator(UiScale.EASE_OUT).start();
            }
        }).start();
    }

    // =========================================================================
    // Builders
    // =========================================================================

    private GradientDrawable oval(int fill, float strokeV, int strokeColor) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(fill);
        if (strokeV > 0f) d.setStroke(ui.s(strokeV), strokeColor);
        return d;
    }

    private ImageView icon(Context ctx, int res) {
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

    /** Plain text line (no plate) that shows tinted glass only while focused. */
    private Chip textChip(Context ctx, float heightV, int color) {
        Chip c = new Chip(ctx, false);
        c.radiusV = heightV / 2f;
        c.transparentIdle = true;
        c.textColor = color;
        c.focusScale = 1.04f;
        c.leftPivot = true;
        c.setPadding(ui.s(8f), 0, ui.s(10f), 0);
        c.refresh();
        return c;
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

    private LinearLayout.LayoutParams roundLp(float leftMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ui.s(BTN), ui.s(BTN));
        lp.leftMargin = ui.s(leftMargin);
        return lp;
    }

    private void setLp(View v, float leftMargin) {
        ViewGroup.LayoutParams p = v.getLayoutParams();
        if (p instanceof LinearLayout.LayoutParams) {
            int px = ui.s(leftMargin);
            if (leftMargin <= 0f) px = 0;
            if (((LinearLayout.LayoutParams) p).leftMargin == px) return;
            ((LinearLayout.LayoutParams) p).leftMargin = px;
            v.setLayoutParams(p);
        }
    }

    private Chip roundButton(Context ctx, int iconRes, String hint, String action, boolean inCapsule) {
        Chip b = new Chip(ctx, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(0, 0, 0, 0);
        b.radiusV = BTN / 2f;
        b.inCluster = inCapsule;
        ImageView iv = icon(ctx, iconRes);
        int p = ui.s(6f);
        iv.setPadding(p, p, p, p);
        b.addView(iv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        b.tintIcon = iv;
        b.hint = hint;
        b.action = action;
        b.refresh();
        return b;
    }

    /** One focusable item: text line, capsule segment or round button. */
    private final class Chip extends LinearLayout {
        final boolean round;
        boolean focusedNow = false;
        boolean transparentIdle = false;
        boolean emerald = false;
        /** Sits inside a glass capsule: no own plate while idle (the capsule is the glass). */
        boolean inCluster = false;
        /** Tooltip goes to the left of the anchor instead of below it. */
        boolean tipLeft = false;
        boolean leftPivot = false;
        float radiusV = 15f;
        float focusScale = 1.08f;
        int textColor = TEXT;
        /** Liquid Glass focus tint for this item. */
        int tint = LiquidGlass.ICE;
        /** Container the tooltip is positioned against (capsule / column), or null for self. */
        View anchor;
        private LiquidGlass.GlassDrawable idleBg;
        private LiquidGlass.GlassDrawable focusBg;
        private int focusBgTint;
        String hint;
        String action;
        ImageView tintIcon;
        TextView extraText;

        Chip(Context ctx, boolean round) {
            super(ctx);
            this.round = round;
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setClipChildren(false);
            if (!round) setPadding(ui.s(11f), 0, ui.s(13f), 0);
            refresh();
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            if (leftPivot) {
                setPivotX(0f);
                setPivotY(h / 2f);
            }
        }

        void setChipFocused(boolean f) {
            if (f == focusedNow) return;
            focusedNow = f;
            refresh();
            float target = f ? focusScale : 1f;
            animate().cancel();
            animate().scaleX(target).scaleY(target).translationX(0f).translationY(0f).setDuration(170L)
                    .setInterpolator(UiScale.EASE_OUT).start();
        }

        void refresh() {
            if (focusedNow) {
                if (focusBg == null || focusBgTint != tint) {
                    focusBg = LiquidGlass.tinted(ui, radiusV, tint);
                    focusBgTint = tint;
                }
                setBackground(focusBg);
            } else if (transparentIdle || (round && inCluster && !emerald)) {
                setBackground(null);
            } else {
                if (idleBg == null) {
                    if (round && emerald) {
                        idleBg = LiquidGlass.tinted(ui, radiusV, 0xFF2FBF8F);
                        idleBg.painter().glow(false);
                    } else if (round) {
                        idleBg = LiquidGlass.card(ui, radiusV);
                    } else {
                        idleBg = LiquidGlass.surface(ui, radiusV, 0.66f, 0.30f, true);
                    }
                }
                setBackground(idleBg);
            }
            int col = focusedNow ? TEXT : textColor;
            for (int i = 0; i < getChildCount(); i++) tintText(getChildAt(i), col);
            if (extraText != null) extraText.setTextColor(focusedNow ? 0xFFFFE08A : LiquidGlass.GOLD);
            if (tintIcon != null) {
                if (emerald) tintIcon.setColorFilter(0xFF7CF7CC, PorterDuff.Mode.SRC_IN);
                else tintIcon.clearColorFilter();
            }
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

    /**
     * RAM / Swap / Disk as three concentric activity rings (outer to inner), then "62%" + "RAM"
     * and the used / total on the right. All strings and widths are prepared in set(); onDraw
     * only draws.
     */
    private static final class GaugesView extends View {
        /** Ring centre x and text start x (virtual dp, from the view's left edge). */
        static final float RING_CX = 12f;
        static final float TEXT_X = 30f;
        private static final float STROKE = 2.3f;
        private static final float R_OUT = 10.6f;
        private static final float R_MID = 7.2f;
        private static final float R_IN = 3.8f;

        private final UiScale ui;
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pct = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint lbl = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mem = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF oval = new RectF();
        private int ram = -1, swap = -1, disk = -1;
        private String ramText = "";
        private String ramShort = "";
        private String ramPctStr = "0%";
        private float ramPctW = 0f;

        GaugesView(Context ctx, UiScale ui) {
            super(ctx);
            this.ui = ui;
            track.setStyle(Paint.Style.STROKE);
            track.setStrokeWidth(ui.vPx(STROKE));
            arc.setStyle(Paint.Style.STROKE);
            arc.setStrokeWidth(ui.vPx(STROKE));
            arc.setStrokeCap(Paint.Cap.ROUND);
            pct.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            pct.setTextSize(ui.vPx(11f));
            pct.setColor(Color.WHITE);
            lbl.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            lbl.setTextSize(ui.vPx(8.4f));
            lbl.setColor(0xFFB9C8DC);
            mem.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            mem.setTextSize(ui.vPx(8.6f));
            mem.setTextAlign(Paint.Align.RIGHT);
            mem.setColor(0xFF9EB4D1);
            ramPctW = pct.measureText(ramPctStr);
        }

        /** @return true when anything changed. */
        boolean set(int r, int s, int d, String rt) {
            String t = rt != null ? rt : "";
            if (r == ram && s == swap && d == disk && t.equals(ramText)) return false;
            ram = r;
            swap = s;
            disk = d;
            ramText = t;
            ramShort = t.replace(" MB", "M").replace(" / ", "/");
            ramPctStr = r + "%";
            ramPctW = pct.measureText(ramPctStr);
            invalidate();
            return true;
        }

        @Override
        protected void onDraw(Canvas c) {
            float h = getHeight();
            float w = getWidth();
            if (h <= 0 || w <= 0) return;
            float u = ui.unit;
            float cx = RING_CX * u;
            float cy = h / 2f;
            int ramCol = ram >= 78 ? 0xFFFF7A6B : 0xFF34C99A;
            ring(c, cx, cy, R_OUT * u, Math.max(0, ram), ramCol);
            ring(c, cx, cy, R_MID * u, Math.max(0, swap), 0xFF5AA2F0);
            ring(c, cx, cy, R_IN * u, Math.max(0, disk), 0xFFE8A93C);
            float tx = TEXT_X * u;
            float base = cy + 3.9f * u;
            c.drawText(ramPctStr, tx, base, pct);
            c.drawText("RAM", tx + ramPctW + 3.5f * u, base, lbl);
            if (!ramShort.isEmpty()) c.drawText(ramShort, w, base, mem);
        }

        private void ring(Canvas c, float cx, float cy, float r, int value, int color) {
            oval.set(cx - r, cy - r, cx + r, cy + r);
            track.setColor((color & 0x00FFFFFF) | 0x3A000000);
            c.drawArc(oval, 0f, 360f, false, track);
            arc.setColor(color);
            c.drawArc(oval, -90f, Math.max(4f, Math.min(100, value) * 3.6f), false, arc);
        }
    }
}
