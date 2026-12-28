package com.bajee.stagelauncher.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.bajee.stagelauncher.data.MaliBitmapLoader;
import com.bajee.stagelauncher.model.StageModels;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/**
 * Mode B — Full-Bleed 1080p Cinema Hero Stage (Netflix, Vidbox TV, MovieBox, Prime Video, Disney+).
 *
 * Matches @scubchris frames 07_netflix_cinema_hero.jpg, 08_prime_cinema_hero.jpg, 09_disney_cinema_hero.jpg:
 *  - Left-aligned theatrical eyebrow, transparent PNG logo (or commanding 48vsp bold serif display title),
 *    2-line synopsis, White Play Pill ("▶ Open <App>"), and Dark Glass Live End-Time Pill ("★ 8.4 · ⏱ Ends at 22:47")!
 *  - "Trending & Continue Watching" 6-card 16:9 widescreen shelf right above the 5-icon squircle dock!
 *  - Navigating Left/Right across the 6 shelf cards live-updates the 1080p hero backdrop, title/logo,
 *    synopsis, rating, and calculated end time (debounced 110ms for buttery 60fps Mali-400 scrolling).
 */
public final class CinemaStageView extends FrameLayout {

    public interface Listener {
        void onHeroBackdropRequested(String backdropUrl);
        void onOpenCinemaItem(StageModels.CinemaItem item, StageModels.DockItem dockItem);
        void onOpenDockApp(StageModels.DockItem dockItem);
    }

    public static final int ZONE_NONE = -1;
    public static final int ZONE_SHELF = 0; // Physically directly above the 5-icon dock
    public static final int ZONE_PILLS = 1; // Above the shelf inside the left hero info block

    private final UiScale ui;
    private final Listener listener;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final SimpleDateFormat timeFmt = new SimpleDateFormat("HH:mm", Locale.US);

    private final TextView eyebrowView;
    private final ImageView logoImageView;
    private final TextView displayTitleView;
    private final TextView overviewView;
    private final TextView primaryPill;
    private final TextView metaPill;
    private final TextView shelfHeaderView;
    private final LinearLayout shelfRow;

    private final List<ShelfCardView> shelfCards = new ArrayList<ShelfCardView>();
    private final List<StageModels.CinemaItem> items = new ArrayList<StageModels.CinemaItem>();

    private StageModels.DockItem currentDockItem;
    private int activeHeroIndex = 0;
    private int focusZone = ZONE_NONE;
    private int focusCol = 0;
    private String activeLogoRequestUrl;

    private final Runnable debouncedHeroCommit = new Runnable() {
        @Override
        public void run() {
            applyHeroItem(activeHeroIndex, true);
        }
    };

    public CinemaStageView(Context ctx, UiScale ui, Listener listener) {
        super(ctx);
        this.ui = ui;
        this.listener = listener;
        setClipChildren(false);
        setClipToPadding(false);

        // Left-side Theatrical Hero Info Block (left=66vdp, top=82vdp, maxWidth=630vdp)
        LinearLayout heroInfo = new LinearLayout(ctx);
        heroInfo.setOrientation(LinearLayout.VERTICAL);
        heroInfo.setClipChildren(false);
        LayoutParams infoLp = new LayoutParams(ui.s(630f), LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.LEFT);
        infoLp.leftMargin = ui.s(66f);
        infoLp.topMargin = ui.s(82f);
        addView(heroInfo, infoLp);

        eyebrowView = new TextView(ctx);
        eyebrowView.setTextColor(0xE0FFFFFF);
        eyebrowView.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        eyebrowView.setSingleLine(true);
        eyebrowView.setEllipsize(TextUtils.TruncateAt.END);
        ui.textSize(eyebrowView, 13.5f);
        eyebrowView.setShadowLayer(ui.vPx(6f), 0f, ui.vPx(2f), 0xCC000000);
        heroInfo.addView(eyebrowView);

        // Logo / Display Title container
        FrameLayout titleSlot = new FrameLayout(ctx);
        LinearLayout.LayoutParams tsLp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        tsLp.topMargin = ui.s(6f);
        heroInfo.addView(titleSlot, tsLp);

        logoImageView = new ImageView(ctx);
        logoImageView.setScaleType(ImageView.ScaleType.FIT_START);
        logoImageView.setVisibility(GONE);
        titleSlot.addView(logoImageView, new LayoutParams(ui.s(410f), ui.s(84f), Gravity.LEFT | Gravity.CENTER_VERTICAL));

        displayTitleView = new TextView(ctx);
        displayTitleView.setTextColor(0xFFFFF8E8);
        displayTitleView.setTypeface(Typeface.create(Typeface.SERIF, Typeface.BOLD));
        displayTitleView.setLetterSpacing(0.04f);
        displayTitleView.setMaxLines(2);
        displayTitleView.setEllipsize(TextUtils.TruncateAt.END);
        ui.textSize(displayTitleView, 46f);
        displayTitleView.setShadowLayer(ui.vPx(12f), 0f, ui.vPx(3f), 0xDD000000);
        titleSlot.addView(displayTitleView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        overviewView = new TextView(ctx);
        overviewView.setTextColor(0xE6FFFFFF);
        overviewView.setMaxLines(2);
        overviewView.setEllipsize(TextUtils.TruncateAt.END);
        overviewView.setLineSpacing(ui.vPx(3f), 1.0f);
        ui.textSize(overviewView, 14.5f);
        overviewView.setShadowLayer(ui.vPx(7f), 0f, ui.vPx(2f), 0xDD000000);
        LinearLayout.LayoutParams ovLp = new LinearLayout.LayoutParams(ui.s(580f), LayoutParams.WRAP_CONTENT);
        ovLp.topMargin = ui.s(10f);
        heroInfo.addView(overviewView, ovLp);

        // Two Action Pills Row ("▶ Open Netflix" + "★ 8.4 · ⏱ Ends at 22:47")
        LinearLayout pillsRow = new LinearLayout(ctx);
        pillsRow.setOrientation(LinearLayout.HORIZONTAL);
        pillsRow.setGravity(Gravity.CENTER_VERTICAL);
        pillsRow.setClipChildren(false);
        LinearLayout.LayoutParams prLp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, ui.s(42f));
        prLp.topMargin = ui.s(16f);
        heroInfo.addView(pillsRow, prLp);

        primaryPill = new TextView(ctx);
        primaryPill.setGravity(Gravity.CENTER);
        primaryPill.setSingleLine(true);
        primaryPill.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        ui.textSize(primaryPill, 13.5f);
        primaryPill.setPadding(ui.s(20f), 0, ui.s(20f), 0);
        pillsRow.addView(primaryPill, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT));

        metaPill = new TextView(ctx);
        metaPill.setGravity(Gravity.CENTER);
        metaPill.setSingleLine(true);
        metaPill.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        ui.textSize(metaPill, 13f);
        metaPill.setPadding(ui.s(17f), 0, ui.s(17f), 0);
        LinearLayout.LayoutParams mpLp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT);
        mpLp.leftMargin = ui.s(10f);
        pillsRow.addView(metaPill, mpLp);

        // Bottom 6-Card 16:9 Horizontal Shelf right above the 5-icon dock (top=404vdp -> cards y=428..529, dock starts y=566)
        LinearLayout shelfBlock = new LinearLayout(ctx);
        shelfBlock.setOrientation(LinearLayout.VERTICAL);
        shelfBlock.setClipChildren(false);
        LayoutParams sbLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.TOP);
        sbLp.leftMargin = ui.s(66f);
        sbLp.rightMargin = ui.s(66f);
        sbLp.topMargin = ui.s(402f);
        addView(shelfBlock, sbLp);

        shelfHeaderView = new TextView(ctx);
        shelfHeaderView.setText("Trending & Continue Watching");
        shelfHeaderView.setTextColor(0xE8FFFFFF);
        shelfHeaderView.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        ui.textSize(shelfHeaderView, 13f);
        shelfHeaderView.setShadowLayer(ui.vPx(5f), 0f, ui.vPx(1.5f), 0xCC000000);
        shelfBlock.addView(shelfHeaderView);

        shelfRow = new LinearLayout(ctx);
        shelfRow.setOrientation(LinearLayout.HORIZONTAL);
        shelfRow.setClipChildren(false);
        LinearLayout.LayoutParams srLp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, ui.s(101f));
        srLp.topMargin = ui.s(8f);
        shelfBlock.addView(shelfRow, srLp);

        for (int i = 0; i < 6; i++) {
            ShelfCardView card = new ShelfCardView(ctx, ui);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f);
            if (i > 0) clp.leftMargin = ui.s(13f);
            shelfRow.addView(card, clp);
            shelfCards.add(card);
        }

        refreshFocusVisuals();
    }

    public void bind(StageModels.DockItem dockItem, List<StageModels.CinemaItem> cinemaList) {
        handler.removeCallbacks(debouncedHeroCommit);
        this.currentDockItem = dockItem;
        this.items.clear();
        if (cinemaList != null) {
            for (int i = 0; i < Math.min(6, cinemaList.size()); i++) {
                this.items.add(cinemaList.get(i));
            }
        }

        if (items.isEmpty() && dockItem != null) {
            // Instant zero-blank fallback item while network feed warms up
            items.add(new StageModels.CinemaItem(
                    "fallback_" + dockItem.id,
                    dockItem.label.toUpperCase(Locale.US),
                    dockItem.label + " \u00B7 Featured Cinema Stage",
                    "Stream movies, series, and live originals in crisp high definition. Press OK to launch " + dockItem.label + ".",
                    null, null, null, 8.6, "2026", 122, "movie", null, dockItem.packageName));
        }

        activeHeroIndex = 0;
        if (focusZone == ZONE_SHELF && focusCol >= items.size()) {
            focusCol = Math.max(0, items.size() - 1);
        }

        int cardW = ui.s(180f);
        int cardH = ui.s(101f);
        int rad = ui.s(11f);
        for (int i = 0; i < 6; i++) {
            ShelfCardView cv = shelfCards.get(i);
            if (i < items.size()) {
                cv.setVisibility(VISIBLE);
                cv.bind(items.get(i), cardW, cardH, rad, dockItem != null ? dockItem.primaryTint : 0xFF28344A);
            } else {
                cv.setVisibility(INVISIBLE);
                cv.bind(null, cardW, cardH, rad, 0);
            }
        }

        shelfHeaderView.setVisibility(items.size() > 1 ? VISIBLE : INVISIBLE);
        shelfRow.setVisibility(items.size() > 1 ? VISIBLE : INVISIBLE);

        applyHeroItem(0, true);
        refreshFocusVisuals();
    }

    /** Recomputes live "Ends at HH:mm" pill every minute from StageActivity's clock ticker! */
    public void refreshLiveEndTime() {
        if (items.isEmpty() || activeHeroIndex < 0 || activeHeroIndex >= items.size()) return;
        metaPill.setText(formatMetaBadge(items.get(activeHeroIndex)));
    }

    private void applyHeroItem(int index, boolean requestBackdrop) {
        if (items.isEmpty() || index < 0 || index >= items.size()) return;
        StageModels.CinemaItem item = items.get(index);

        String eyebrow = !TextUtils.isEmpty(item.eyebrow)
                ? item.eyebrow
                : ((currentDockItem != null ? currentDockItem.label : "Cinema") + " \u00B7 Popular Right Now");
        eyebrowView.setText(eyebrow);

        String titleUpper = item.title != null ? item.title : "";
        displayTitleView.setText(titleUpper);
        displayTitleView.setVisibility(VISIBLE);
        logoImageView.setVisibility(GONE);
        logoImageView.setImageDrawable(null);

        if (!TextUtils.isEmpty(item.logoUrl)) {
            final String reqLogo = item.logoUrl;
            activeLogoRequestUrl = reqLogo;
            MaliBitmapLoader.get(getContext()).loadLogo(reqLogo, ui.s(410f), ui.s(84f),
                    new MaliBitmapLoader.ImageCallback() {
                        @Override
                        public void onLoaded(String key, Bitmap bmp) {
                            if (reqLogo.equals(activeLogoRequestUrl) && bmp != null && !bmp.isRecycled()) {
                                logoImageView.setImageBitmap(bmp);
                                logoImageView.setVisibility(VISIBLE);
                                displayTitleView.setVisibility(GONE);
                            }
                        }
                    });
        } else {
            activeLogoRequestUrl = null;
        }

        overviewView.setText(!TextUtils.isEmpty(item.overview)
                ? item.overview
                : "Press OK to watch right away.");

        String appName = currentDockItem != null ? currentDockItem.label : "App";
        if (focusZone == ZONE_SHELF && !TextUtils.isEmpty(item.deepLinkUrl)) {
            primaryPill.setText("\u25B6  Watch on " + appName);
        } else {
            primaryPill.setText("\u25B6  Open " + appName);
        }

        metaPill.setText(formatMetaBadge(item));

        if (requestBackdrop && listener != null) {
            String bgUrl = !TextUtils.isEmpty(item.backdropUrl) ? item.backdropUrl : item.thumbUrl;
            listener.onHeroBackdropRequested(bgUrl);
        }
    }

    private String formatMetaBadge(StageModels.CinemaItem item) {
        StringBuilder sb = new StringBuilder();
        if (item.rating > 0.1) {
            sb.append("\u2605 ").append(String.format(Locale.US, "%.1f", item.rating));
        }
        if (item.runtimeMinutes > 0) {
            // Only real runtimes: a guessed length would show the same fake end time on every title.
            Calendar cal = Calendar.getInstance();
            cal.add(Calendar.MINUTE, item.runtimeMinutes);
            if (sb.length() > 0) sb.append("  \u00B7  ");
            sb.append("\u23F1 Ends at ").append(timeFmt.format(cal.getTime()));
        } else {
            if (sb.length() > 0) sb.append("  \u00B7  ");
            sb.append("tv".equalsIgnoreCase(item.mediaType) ? "Series" : "Movie");
        }
        return sb.toString();
    }

    /** Current D-pad zone (ZONE_NONE when the dock owns focus). Field name {@code focusZone} is kept too. */
    public int getFocusZone() {
        return focusZone;
    }

    public boolean hasStageFocus() {
        return focusZone != ZONE_NONE;
    }

    public void enterFromDock() {
        if (items.size() > 1) {
            focusZone = ZONE_SHELF;
            focusCol = activeHeroIndex;
        } else {
            focusZone = ZONE_PILLS;
            focusCol = 0;
        }
        refreshFocusVisuals();
    }

    public void clearStageFocus() {
        focusZone = ZONE_NONE;
        refreshFocusVisuals();
    }

    public boolean handleKeyDown(int keyCode) {
        if (focusZone == ZONE_NONE) return false;

        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
            if (focusCol > 0) {
                focusCol--;
                if (focusZone == ZONE_SHELF) {
                    scheduleShelfHeroPreview(focusCol);
                }
                refreshFocusVisuals();
            }
            return true;
        } else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
            int max = (focusZone == ZONE_SHELF) ? Math.max(0, items.size() - 1) : 1;
            if (focusCol < max) {
                focusCol++;
                if (focusZone == ZONE_SHELF) {
                    scheduleShelfHeroPreview(focusCol);
                }
                refreshFocusVisuals();
            }
            return true;
        } else if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            if (focusZone == ZONE_SHELF) {
                focusZone = ZONE_PILLS;
                focusCol = 0;
                refreshFocusVisuals();
            }
            return true;
        } else if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            if (focusZone == ZONE_PILLS) {
                if (items.size() > 1) {
                    focusZone = ZONE_SHELF;
                    focusCol = activeHeroIndex;
                    refreshFocusVisuals();
                    return true;
                }
            }
            clearStageFocus();
            return false; // Step down cleanly to center Dock icon
        } else if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
            if (listener != null) {
                StageModels.CinemaItem active = (!items.isEmpty() && activeHeroIndex < items.size())
                        ? items.get(activeHeroIndex) : null;
                if (focusZone == ZONE_SHELF && active != null) {
                    listener.onOpenCinemaItem(active, currentDockItem);
                } else if (focusZone == ZONE_PILLS) {
                    if (focusCol == 0 && active != null && !TextUtils.isEmpty(active.deepLinkUrl)) {
                        listener.onOpenCinemaItem(active, currentDockItem);
                    } else {
                        listener.onOpenDockApp(currentDockItem);
                    }
                }
            }
            return true;
        }
        return false;
    }

    private void scheduleShelfHeroPreview(int newIndex) {
        if (newIndex < 0 || newIndex >= items.size() || newIndex == activeHeroIndex) return;
        activeHeroIndex = newIndex;
        handler.removeCallbacks(debouncedHeroCommit);
        handler.postDelayed(debouncedHeroCommit, 110L);
    }

    private void refreshFocusVisuals() {
        boolean p0 = (focusZone == ZONE_PILLS && focusCol == 0);
        boolean p1 = (focusZone == ZONE_PILLS && focusCol == 1);

        int tint = focusTint();
        if (primaryIdleBg == null) {
            primaryIdleBg = LiquidGlass.solidPill(ui, 21f, 0xF7FFFFFF, tint, false);
            primaryFocusBg = LiquidGlass.solidPill(ui, 21f, 0xFFFFFFFF, tint, true);
            metaIdleBg = LiquidGlass.surface(ui, 21f, 0.58f, 0.24f, true);
            metaFocusBg = LiquidGlass.tinted(ui, 21f, tint);
        }
        primaryFocusBg.setTint(tint);
        metaFocusBg.setTint(tint);
        primaryPill.setBackground(p0 ? primaryFocusBg : primaryIdleBg);
        primaryPill.setTextColor(0xFF0C0F15);
        animateScale(primaryPill, p0 ? 1.06f : 1.0f);

        metaPill.setBackground(p1 ? metaFocusBg : metaIdleBg);
        metaPill.setTextColor(Color.WHITE);
        animateScale(metaPill, p1 ? 1.06f : 1.0f);

        for (int i = 0; i < shelfCards.size(); i++) {
            shelfCards.get(i).setFocusTint(tint);
            boolean focused = (focusZone == ZONE_SHELF && focusCol == i);
            boolean selected = (activeHeroIndex == i);
            shelfCards.get(i).setFocusState(focused, selected);
        }
    }

    private LiquidGlass.GlassDrawable primaryIdleBg;
    private LiquidGlass.GlassDrawable primaryFocusBg;
    private LiquidGlass.GlassDrawable metaIdleBg;
    private LiquidGlass.GlassDrawable metaFocusBg;

    /** Glass tint for focus = the selected app's own icon colour (falls back to its wash tint). */
    private int focusTint() {
        if (currentDockItem == null) return LiquidGlass.ICE;
        int fb = currentDockItem.primaryTint != 0 ? currentDockItem.primaryTint : LiquidGlass.ICE;
        return LiquidGlass.glassTint(DockIconFactory.peekDockAccent(currentDockItem, fb));
    }

    private static void animateScale(View v, float target) {
        if (Math.abs(v.getScaleX() - target) < 0.005f) return;
        v.animate().scaleX(target).scaleY(target).setDuration(140L).setInterpolator(UiScale.EASE_OUT).start();
    }

    // =========================================================================
    // 16:9 Widescreen Cinema Shelf Card (Pre-baked rounded corners + bottom scrim)
    // =========================================================================

    private static final class ShelfCardView extends FrameLayout {
        private final UiScale ui;
        private final ImageView thumbView;
        private final TextView titleView;
        private final View borderOverlay;
        private String boundUrl;

        ShelfCardView(Context ctx, UiScale ui) {
            super(ctx);
            this.ui = ui;
            setClipChildren(false);
            setBackground(ui.roundedBox(11f, 0xFF161B26, 0f, 0));
            idleRim = LiquidGlass.rim(ui, 11f);
            activeRim = LiquidGlass.surface(ui, 11f, 0.5f, 0.2f, false);
            activeRim.painter().bodyScale(0f);
            focusRim = LiquidGlass.focusFrame(ui, 11f, LiquidGlass.ICE);

            thumbView = new ImageView(ctx);
            thumbView.setScaleType(ImageView.ScaleType.FIT_XY);
            addView(thumbView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

            titleView = new TextView(ctx);
            titleView.setTextColor(0xF5FFFFFF);
            titleView.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
            titleView.setMaxLines(1);
            titleView.setEllipsize(TextUtils.TruncateAt.END);
            ui.textSize(titleView, 11f);
            titleView.setShadowLayer(ui.vPx(5f), 0f, ui.vPx(1.5f), 0xEE000000);
            int pad = ui.s(9f);
            titleView.setPadding(pad, 0, pad, ui.s(7f));
            addView(titleView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));

            borderOverlay = new View(ctx);
            borderOverlay.setBackground(idleRim);
            addView(borderOverlay, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        }

        void bind(StageModels.CinemaItem item, int wPx, int hPx, int radPx, int fallbackTint) {
            if (item == null) {
                thumbView.setImageDrawable(null);
                boundUrl = null;
                return;
            }
            titleView.setText(item.title != null ? item.title : "");
            String url = !TextUtils.isEmpty(item.thumbUrl) ? item.thumbUrl : item.backdropUrl;
            if (!TextUtils.isEmpty(url)) {
                final String req = url;
                boundUrl = req;
                thumbView.setImageBitmap(buildFallbackThumb(item, wPx, hPx, radPx, fallbackTint));
                MaliBitmapLoader.get(getContext()).loadRoundedCard(req, wPx, hPx, radPx, true,
                        new MaliBitmapLoader.ImageCallback() {
                            @Override
                            public void onLoaded(String key, Bitmap bmp) {
                                if (req.equals(boundUrl) && bmp != null) {
                                    thumbView.setImageBitmap(bmp);
                                }
                            }
                        });
            } else {
                boundUrl = null;
                thumbView.setImageBitmap(buildFallbackThumb(item, wPx, hPx, radPx, fallbackTint));
            }
        }

        private final LiquidGlass.GlassDrawable idleRim;
        private final LiquidGlass.GlassDrawable activeRim;
        private final LiquidGlass.GlassDrawable focusRim;

        void setFocusTint(int tint) {
            focusRim.setTint(tint);
        }

        void setFocusState(boolean dpadFocused, boolean activeHero) {
            if (dpadFocused) {
                borderOverlay.setBackground(focusRim);
                animateScale(this, 1.06f);
            } else if (activeHero) {
                // the card whose art is the hero backdrop keeps the bright specular glass rim
                borderOverlay.setBackground(activeRim);
                animateScale(this, 1.0f);
            } else {
                borderOverlay.setBackground(idleRim);
                animateScale(this, 1.0f);
            }
        }

        /** Gradient + play glyph + app squircle; stays in place if the thumbnail download fails. */
        private Bitmap buildFallbackThumb(StageModels.CinemaItem item, int w, int h, int rad, int tint) {
            Bitmap b = CardArtFactory.featureFallback(getContext(), w, h, rad, tint,
                    com.bajee.stagelauncher.R.drawable.ic_play, item != null ? item.targetPackage : null, true);
            if (b != null) return b;
            int cTop = (tint != 0) ? ((tint & 0x00FFFFFF) | 0xFF000000) : 0xFF28334A;
            Bitmap src = Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(src);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setShader(new LinearGradient(0, 0, 64, 36, cTop, 0xFF0E121B, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, 64, 36, p);
            Bitmap baked = MaliBitmapLoader.bakeRoundedBitmap(src, w, h, rad, true);
            src.recycle();
            return baked;
        }
    }
}
