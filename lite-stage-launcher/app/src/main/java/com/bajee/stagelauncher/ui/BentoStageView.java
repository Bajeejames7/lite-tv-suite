package com.bajee.stagelauncher.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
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

import com.bajee.stagelauncher.R;
import com.bajee.stagelauncher.data.MaliBitmapLoader;
import com.bajee.stagelauncher.data.StageDataHub;
import com.bajee.stagelauncher.model.StageModels;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Mode A — Frosted Dark Glass Bento Stage + Centered Capsule Action Pill Strip.
 *
 * Handles all 3 Bento archetypes from @scubchris frames 02..06:
 *  1) MEDIA_BENTO (YouTube/SmartTube, Spotify, Live TV/EShare): 3 tall feature cards + 4 compact mini-cards
 *  2) SYSTEM_BENTO (TV Health Activity Rings): 3 live gauge cards + 5 colorful quick control chips
 *  3) ALL_APPS_BENTO (All Your Apps): Bold 32vsp header, app count subtitle, and 5 crisp 16:9 app banners
 *
 * Zero canvas.clipPath() and zero setClipToOutline(true): all image corners are pre-baked off-thread
 * via MaliBitmapLoader and DockIconFactory.
 */
public final class BentoStageView extends FrameLayout {

    public interface Listener {
        void onExecuteAction(String actionUri, String targetPackage);
        void onOpenPrimaryDockApp(StageModels.DockItem dockItem);
        void onSecondaryPillClicked(StageModels.DockItem dockItem);
        void onOpenAllAppsDrawer();
        void onEnterAmbientClock();
        void onToggleDefaultHome();
        void onReturnClassicHome();
        void onBoostRamRequested();
    }

    public static final int ZONE_NONE = -1;
    public static final int ZONE_PILLS = 0;
    public static final int ZONE_BOTTOM = 1;
    public static final int ZONE_TOP = 2;

    private final UiScale ui;
    private final Listener listener;

    private final FrameLayout bentoBox;
    private final LinearLayout mediaRoot;
    private final LinearLayout mediaTopRow;
    private final TextView mediaBottomTitle;
    private final LinearLayout mediaBottomRow;

    private final LinearLayout systemRoot;
    private final LinearLayout systemTopRow;
    private final LinearLayout systemChipsRow;
    private final SystemGaugeCard[] gaugeCards = new SystemGaugeCard[3];
    private final SystemChipView[] systemChips = new SystemChipView[5];

    private final LinearLayout allAppsRoot;
    private final TextView allAppsTitle;
    private final TextView allAppsSubtitle;
    private final LinearLayout allAppsBannersRow;

    private final LinearLayout pillsTray;
    private final TextView primaryPill;
    private final TextView secondaryPill;

    private final List<MediaFeatureCardView> featureCardViews = new ArrayList<MediaFeatureCardView>();
    private final List<MediaMiniCardView> miniCardViews = new ArrayList<MediaMiniCardView>();
    private final List<AppBannerTileView> appBannerViews = new ArrayList<AppBannerTileView>();

    private StageModels.DockItem currentDockItem;
    private StageModels.BentoFeed currentFeed;
    private StageModels.SystemSnapshot currentSnap;
    private List<StageModels.InstalledApp> currentApps = new ArrayList<StageModels.InstalledApp>();

    private int focusZone = ZONE_NONE;
    private int focusCol = 0;

    public BentoStageView(Context ctx, UiScale ui, Listener listener) {
        super(ctx);
        this.ui = ui;
        this.listener = listener;
        setClipChildren(false);
        setClipToPadding(false);

        // 1. Main Bento Frosted Dark Glass Container (width=924vdp, height=432vdp, top=40vdp)
        bentoBox = new FrameLayout(ctx);
        // Liquid Glass panel (kaa Tinted dark): luminous top edge, deep smoked body that keeps text
        // readable over the vivid per-app backdrop, chromatic bevel + specular rim, soft drop shadow.
        bentoBox.setBackground(LiquidGlass.surface(ui, 26f, 0.70f, 0.05f, true));
        int pad = ui.s(18f);
        bentoBox.setPadding(pad, pad, pad, pad);
        bentoBox.setClipChildren(false);
        bentoBox.setClipToPadding(false);
        LayoutParams boxLp = new LayoutParams(ui.s(924f), ui.s(432f), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        boxLp.topMargin = ui.s(40f);
        addView(bentoBox, boxLp);

        // 2. Subtle thin white grabber bar right under Bento bottom edge (exact @scubchris signature detail!)
        View grabber = new View(ctx);
        grabber.setBackground(ui.roundedBox(2f, 0x8CFFFFFF, 0f, 0));
        LayoutParams grabLp = new LayoutParams(ui.s(44f), ui.s(3.5f), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        grabLp.topMargin = ui.s(478.5f);
        addView(grabber, grabLp);

        // 3. Outer Frosted Capsule Pill Tray (holds Primary White Pill + Secondary Dark Status Pill)
        pillsTray = new LinearLayout(ctx);
        pillsTray.setOrientation(LinearLayout.HORIZONTAL);
        pillsTray.setGravity(Gravity.CENTER_VERTICAL);
        // Liquid Glass capsule strip under the panel
        pillsTray.setBackground(LiquidGlass.surface(ui, 22f, 0.56f, 0.24f, true));
        pillsTray.setClipChildren(false);
        pillsTray.setClipToPadding(false);
        int trayPad = ui.s(4f);
        pillsTray.setPadding(trayPad, trayPad, trayPad, trayPad);
        LayoutParams trayLp = new LayoutParams(LayoutParams.WRAP_CONTENT, ui.s(44f), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        trayLp.topMargin = ui.s(490f);
        addView(pillsTray, trayLp);

        primaryPill = new TextView(ctx);
        primaryPill.setGravity(Gravity.CENTER);
        primaryPill.setSingleLine(true);
        primaryPill.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        ui.textSize(primaryPill, 13.5f);
        primaryPill.setPadding(ui.s(18f), 0, ui.s(18f), 0);
        pillsTray.addView(primaryPill, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT));

        secondaryPill = new TextView(ctx);
        secondaryPill.setGravity(Gravity.CENTER);
        secondaryPill.setSingleLine(true);
        secondaryPill.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        ui.textSize(secondaryPill, 13f);
        secondaryPill.setPadding(ui.s(16f), 0, ui.s(16f), 0);
        LinearLayout.LayoutParams secLp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT);
        secLp.leftMargin = ui.s(6f);
        pillsTray.addView(secondaryPill, secLp);

        // --- Build MEDIA_BENTO child tree ---
        mediaRoot = new LinearLayout(ctx);
        mediaRoot.setOrientation(LinearLayout.VERTICAL);
        mediaRoot.setClipChildren(false);
        bentoBox.addView(mediaRoot, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        mediaTopRow = new LinearLayout(ctx);
        mediaTopRow.setOrientation(LinearLayout.HORIZONTAL);
        mediaTopRow.setClipChildren(false);
        mediaRoot.addView(mediaTopRow, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, ui.s(284f)));

        for (int i = 0; i < 3; i++) {
            MediaFeatureCardView card = new MediaFeatureCardView(ctx, ui);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f);
            if (i > 0) lp.leftMargin = ui.s(12f);
            mediaTopRow.addView(card, lp);
            featureCardViews.add(card);
        }

        mediaBottomTitle = new TextView(ctx);
        mediaBottomTitle.setTextColor(0xE6FFFFFF);
        mediaBottomTitle.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        ui.textSize(mediaBottomTitle, 13f);
        LinearLayout.LayoutParams mbtLp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        mbtLp.topMargin = ui.s(12f);
        mbtLp.bottomMargin = ui.s(7f);
        mediaRoot.addView(mediaBottomTitle, mbtLp);

        mediaBottomRow = new LinearLayout(ctx);
        mediaBottomRow.setOrientation(LinearLayout.HORIZONTAL);
        mediaBottomRow.setClipChildren(false);
        mediaRoot.addView(mediaBottomRow, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, ui.s(68f)));

        for (int i = 0; i < 4; i++) {
            MediaMiniCardView mini = new MediaMiniCardView(ctx, ui);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f);
            if (i > 0) lp.leftMargin = ui.s(10f);
            mediaBottomRow.addView(mini, lp);
            miniCardViews.add(mini);
        }

        // --- Build SYSTEM_BENTO child tree (matches frame 05_system_rings_bento.jpg) ---
        systemRoot = new LinearLayout(ctx);
        systemRoot.setOrientation(LinearLayout.VERTICAL);
        systemRoot.setVisibility(GONE);
        systemRoot.setClipChildren(false);
        bentoBox.addView(systemRoot, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        systemTopRow = new LinearLayout(ctx);
        systemTopRow.setOrientation(LinearLayout.HORIZONTAL);
        systemTopRow.setClipChildren(false);
        systemRoot.addView(systemTopRow, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, ui.s(284f)));

        for (int i = 0; i < 3; i++) {
            gaugeCards[i] = new SystemGaugeCard(ctx, ui, i);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f);
            if (i > 0) lp.leftMargin = ui.s(12f);
            systemTopRow.addView(gaugeCards[i], lp);
        }

        TextView sysSubHeader = new TextView(ctx);
        sysSubHeader.setText("Quick TV Controls");
        sysSubHeader.setTextColor(0xE6FFFFFF);
        sysSubHeader.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        ui.textSize(sysSubHeader, 13f);
        LinearLayout.LayoutParams sshLp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        sshLp.topMargin = ui.s(12f);
        sshLp.bottomMargin = ui.s(7f);
        systemRoot.addView(sysSubHeader, sshLp);

        systemChipsRow = new LinearLayout(ctx);
        systemChipsRow.setOrientation(LinearLayout.HORIZONTAL);
        systemChipsRow.setClipChildren(false);
        systemRoot.addView(systemChipsRow, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, ui.s(68f)));

        int[] chipColors = { 0xFFE69D24, 0xFFE03B5B, 0xFF2B8AE8, 0xFF1FA866, 0xFF8A4FFF };
        int[] chipGlyphs = { R.drawable.ic_clean, R.drawable.ic_clock, R.drawable.ic_bluetooth, R.drawable.ic_home, R.drawable.ic_exit };
        String[] chipTitles = { "Boost RAM", "Ambient Clock", "Bluetooth", "Default Home", "Classic Home" };
        String[] chipSubs = { "Free memory", "Aerial sunset", "AirPods & audio", "Choose default home", "Open Lite Home" };

        for (int i = 0; i < 5; i++) {
            systemChips[i] = new SystemChipView(ctx, ui, chipColors[i], chipGlyphs[i], chipTitles[i], chipSubs[i]);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f);
            if (i > 0) lp.leftMargin = ui.s(9f);
            systemChipsRow.addView(systemChips[i], lp);
        }

        // --- Build ALL_APPS_BENTO child tree (matches frame 06_all_apps_bento.jpg) ---
        allAppsRoot = new LinearLayout(ctx);
        allAppsRoot.setOrientation(LinearLayout.VERTICAL);
        allAppsRoot.setGravity(Gravity.CENTER_VERTICAL);
        allAppsRoot.setPadding(ui.s(22f), 0, ui.s(22f), 0);
        allAppsRoot.setVisibility(GONE);
        allAppsRoot.setClipChildren(false);
        bentoBox.addView(allAppsRoot, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        allAppsTitle = new TextView(ctx);
        allAppsTitle.setText("All Your Apps");
        allAppsTitle.setTextColor(Color.WHITE);
        allAppsTitle.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        ui.textSize(allAppsTitle, 32f);
        allAppsRoot.addView(allAppsTitle, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        allAppsSubtitle = new TextView(ctx);
        allAppsSubtitle.setTextColor(0xB8FFFFFF);
        allAppsSubtitle.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        ui.textSize(allAppsSubtitle, 14f);
        LinearLayout.LayoutParams aasLp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        aasLp.topMargin = ui.s(5f);
        allAppsRoot.addView(allAppsSubtitle, aasLp);

        allAppsBannersRow = new LinearLayout(ctx);
        allAppsBannersRow.setOrientation(LinearLayout.HORIZONTAL);
        allAppsBannersRow.setClipChildren(false);
        LinearLayout.LayoutParams aabrLp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, ui.s(94f));
        aabrLp.topMargin = ui.s(26f);
        allAppsRoot.addView(allAppsBannersRow, aabrLp);

        for (int i = 0; i < 5; i++) {
            AppBannerTileView tile = new AppBannerTileView(ctx, ui);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f);
            if (i > 0) lp.leftMargin = ui.s(11f);
            allAppsBannersRow.addView(tile, lp);
            appBannerViews.add(tile);
        }

        refreshFocusVisuals();
    }

    public void bind(StageModels.DockItem dockItem,
                     StageModels.BentoFeed feed,
                     StageModels.SystemSnapshot snap,
                     List<StageModels.InstalledApp> apps) {
        this.currentDockItem = dockItem;
        this.currentFeed = feed;
        this.currentSnap = snap;
        this.currentApps = apps != null ? apps : new ArrayList<StageModels.InstalledApp>();

        if (dockItem == null) return;

        mediaRoot.setVisibility(dockItem.mode == StageModels.StageMode.MEDIA_BENTO ? VISIBLE : GONE);
        systemRoot.setVisibility(dockItem.mode == StageModels.StageMode.SYSTEM_BENTO ? VISIBLE : GONE);
        allAppsRoot.setVisibility(dockItem.mode == StageModels.StageMode.ALL_APPS_BENTO ? VISIBLE : GONE);

        // Bind Centered Action Pills
        String pLabel = !TextUtils.isEmpty(dockItem.primaryActionLabel)
                ? dockItem.primaryActionLabel : ("\u25B6  Open " + dockItem.label);
        if (!pLabel.startsWith("\u25B6")) {
            pLabel = "\u25B6  " + pLabel;
        }
        primaryPill.setText(pLabel);

        String sLabel = dockItem.secondaryBadgeLabel;
        if (dockItem.mode == StageModels.StageMode.MEDIA_BENTO && feed != null && !TextUtils.isEmpty(feed.statusBadge)) {
            sLabel = "\u2261  " + feed.statusBadge;
        } else if (dockItem.mode == StageModels.StageMode.SYSTEM_BENTO && snap != null) {
            sLabel = "\u26A1 " + snap.ramFreeMb + " MB free \u00B7 \u21A9 Classic Home";
        } else if (dockItem.mode == StageModels.StageMode.ALL_APPS_BENTO) {
            sLabel = "\u229E  " + currentApps.size() + " apps";
        }
        if (TextUtils.isEmpty(sLabel)) {
            sLabel = "\u21A9  Classic Home";
        }
        secondaryPill.setText(sLabel);

        if (dockItem.mode == StageModels.StageMode.MEDIA_BENTO) {
            bindMediaBento(feed);
        } else if (dockItem.mode == StageModels.StageMode.SYSTEM_BENTO) {
            bindSystemBento(snap);
        } else if (dockItem.mode == StageModels.StageMode.ALL_APPS_BENTO) {
            bindAllAppsBento(currentApps);
        }

        // Clamp focus column if active mode changed item counts
        if (focusZone != ZONE_NONE) {
            int maxCol = getZoneCount(focusZone) - 1;
            if (maxCol < 0) {
                focusZone = ZONE_PILLS;
                focusCol = 0;
            } else if (focusCol > maxCol) {
                focusCol = maxCol;
            }
        }
        refreshFocusVisuals();
    }

    public void updateSystemSnapshot(StageModels.SystemSnapshot snap) {
        this.currentSnap = snap;
        if (currentDockItem != null && currentDockItem.mode == StageModels.StageMode.SYSTEM_BENTO) {
            bindSystemBento(snap);
            if (snap != null) {
                secondaryPill.setText("\u26A1 " + snap.ramFreeMb + " MB free \u00B7 \u21A9 Classic Home");
            }
        }
    }

    private void bindMediaBento(StageModels.BentoFeed feed) {
        List<StageModels.BentoCard> top = (feed != null) ? feed.topCards : new ArrayList<StageModels.BentoCard>();
        List<StageModels.BentoCard> minis = (feed != null) ? feed.miniCards : new ArrayList<StageModels.BentoCard>();

        boolean hasMinis = !minis.isEmpty();
        LinearLayout.LayoutParams topLp = (LinearLayout.LayoutParams) mediaTopRow.getLayoutParams();
        int targetTopH = hasMinis ? ui.s(284f) : ui.s(394f);
        if (topLp.height != targetTopH) {
            topLp.height = targetTopH;
            mediaTopRow.setLayoutParams(topLp);
        }
        mediaBottomTitle.setVisibility(hasMinis ? VISIBLE : GONE);
        mediaBottomRow.setVisibility(hasMinis ? VISIBLE : GONE);
        if (hasMinis) {
            mediaBottomTitle.setText(!TextUtils.isEmpty(feed.bottomSectionTitle)
                    ? feed.bottomSectionTitle : "More from channels");
        }

        int cardW = ui.s(286f);
        for (int i = 0; i < 3; i++) {
            MediaFeatureCardView view = featureCardViews.get(i);
            if (i < top.size()) {
                view.setVisibility(VISIBLE);
                view.bind(top.get(i), cardW, targetTopH);
            } else {
                view.setVisibility(INVISIBLE);
                view.bind(null, cardW, targetTopH);
            }
        }

        // Live MediaSession cover (if a top card carries one) doubles as Play/Pause mini art
        Bitmap liveArt = null;
        for (StageModels.BentoCard tc : top) {
            if (tc != null && tc.liveBitmap != null && !tc.liveBitmap.isRecycled()) {
                liveArt = tc.liveBitmap;
                break;
            }
        }
        int thumbW = ui.s(64f);
        int thumbH = ui.s(46f);
        for (int i = 0; i < 4; i++) {
            MediaMiniCardView mini = miniCardViews.get(i);
            if (i < minis.size()) {
                mini.setVisibility(VISIBLE);
                mini.bind(minis.get(i), thumbW, thumbH, liveArt);
            } else {
                mini.setVisibility(INVISIBLE);
                mini.bind(null, thumbW, thumbH, null);
            }
        }
    }

    private void bindSystemBento(StageModels.SystemSnapshot snap) {
        boolean defHome = StageDataHub.isDefaultHomeEnabled(getContext());
        systemChips[3].updateSubtitle(defHome ? "Lite Stage is Home" : "Choose default home");
        for (SystemGaugeCard g : gaugeCards) {
            g.updateSnapshot(snap);
        }
    }

    private void bindAllAppsBento(List<StageModels.InstalledApp> apps) {
        int count = apps.size();
        allAppsSubtitle.setText(count + " apps installed on your TV \u00B7 Press OK to browse all");
        int bw = ui.s(158f);
        int bh = ui.s(94f);
        int br = ui.s(13f);
        for (int i = 0; i < 5; i++) {
            AppBannerTileView tile = appBannerViews.get(i);
            if (i < apps.size()) {
                tile.setVisibility(VISIBLE);
                tile.bind(apps.get(i), bw, bh, br);
            } else {
                tile.setVisibility(INVISIBLE);
                tile.bind(null, bw, bh, br);
            }
        }
    }

    /** Current D-pad zone (ZONE_NONE when the dock owns focus). Field name {@code focusZone} is kept too. */
    public int getFocusZone() {
        return focusZone;
    }

    public boolean hasStageFocus() {
        return focusZone != ZONE_NONE;
    }

    public void enterFromDock() {
        focusZone = ZONE_PILLS;
        focusCol = 0;
        refreshFocusVisuals();
    }

    public void clearStageFocus() {
        focusZone = ZONE_NONE;
        refreshFocusVisuals();
    }

    /**
     * Handles D-pad inside Mode A. Returns true if consumed, false if focus should drop back to Dock.
     */
    public boolean handleKeyDown(int keyCode) {
        if (focusZone == ZONE_NONE) return false;

        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
            if (focusCol > 0) {
                focusCol--;
                refreshFocusVisuals();
            }
            return true;
        } else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
            int max = getZoneCount(focusZone) - 1;
            if (focusCol < max) {
                focusCol++;
                refreshFocusVisuals();
            }
            return true;
        } else if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            int nextZone = findNextZoneUp(focusZone);
            if (nextZone != focusZone) {
                int oldCount = Math.max(1, getZoneCount(focusZone));
                int newCount = Math.max(1, getZoneCount(nextZone));
                focusCol = Math.min(newCount - 1, Math.round(((float) focusCol / Math.max(1, oldCount - 1)) * (newCount - 1)));
                if (newCount == 1) focusCol = 0;
                focusZone = nextZone;
                refreshFocusVisuals();
            }
            return true;
        } else if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            int prevZone = findNextZoneDown(focusZone);
            if (prevZone == ZONE_NONE) {
                clearStageFocus();
                return false; // StageActivity returns focus to center Dock icon
            }
            int oldCount = Math.max(1, getZoneCount(focusZone));
            int newCount = Math.max(1, getZoneCount(prevZone));
            if (prevZone == ZONE_PILLS) {
                focusCol = 0; // Land cleanly on Primary White Pill when coming down
            } else {
                focusCol = Math.min(newCount - 1, Math.round(((float) focusCol / Math.max(1, oldCount - 1)) * (newCount - 1)));
            }
            focusZone = prevZone;
            refreshFocusVisuals();
            return true;
        } else if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
            activateFocusedElement();
            return true;
        }
        return false;
    }

    private int findNextZoneUp(int fromZone) {
        if (currentDockItem == null) return fromZone;
        StageModels.StageMode m = currentDockItem.mode;
        if (fromZone == ZONE_PILLS) {
            if (getZoneCount(ZONE_BOTTOM) > 0) return ZONE_BOTTOM;
            if (getZoneCount(ZONE_TOP) > 0) return ZONE_TOP;
            return ZONE_PILLS;
        } else if (fromZone == ZONE_BOTTOM) {
            if (m != StageModels.StageMode.ALL_APPS_BENTO && getZoneCount(ZONE_TOP) > 0) {
                return ZONE_TOP;
            }
            return ZONE_BOTTOM;
        }
        return fromZone;
    }

    private int findNextZoneDown(int fromZone) {
        if (fromZone == ZONE_TOP) {
            if (getZoneCount(ZONE_BOTTOM) > 0) return ZONE_BOTTOM;
            return ZONE_PILLS;
        } else if (fromZone == ZONE_BOTTOM) {
            return ZONE_PILLS;
        } else if (fromZone == ZONE_PILLS) {
            return ZONE_NONE;
        }
        return ZONE_NONE;
    }

    private int getZoneCount(int zone) {
        if (zone == ZONE_PILLS) return 2;
        if (currentDockItem == null) return 0;
        if (currentDockItem.mode == StageModels.StageMode.MEDIA_BENTO) {
            if (zone == ZONE_TOP) {
                return currentFeed != null ? Math.min(3, currentFeed.topCards.size()) : 0;
            } else if (zone == ZONE_BOTTOM) {
                return currentFeed != null ? Math.min(4, currentFeed.miniCards.size()) : 0;
            }
        } else if (currentDockItem.mode == StageModels.StageMode.SYSTEM_BENTO) {
            if (zone == ZONE_TOP) return 3;
            if (zone == ZONE_BOTTOM) return 5;
        } else if (currentDockItem.mode == StageModels.StageMode.ALL_APPS_BENTO) {
            if (zone == ZONE_BOTTOM) return Math.min(5, currentApps.size());
            if (zone == ZONE_TOP) return 0;
        }
        return 0;
    }

    private void activateFocusedElement() {
        if (listener == null || currentDockItem == null) return;
        if (focusZone == ZONE_PILLS) {
            if (focusCol == 0) {
                listener.onOpenPrimaryDockApp(currentDockItem);
            } else {
                listener.onSecondaryPillClicked(currentDockItem);
            }
            return;
        }

        if (currentDockItem.mode == StageModels.StageMode.MEDIA_BENTO && currentFeed != null) {
            if (focusZone == ZONE_TOP && focusCol < currentFeed.topCards.size()) {
                StageModels.BentoCard c = currentFeed.topCards.get(focusCol);
                listener.onExecuteAction(c.actionUri, c.targetPackage);
            } else if (focusZone == ZONE_BOTTOM && focusCol < currentFeed.miniCards.size()) {
                StageModels.BentoCard c = currentFeed.miniCards.get(focusCol);
                listener.onExecuteAction(c.actionUri, c.targetPackage);
            }
        } else if (currentDockItem.mode == StageModels.StageMode.SYSTEM_BENTO) {
            if (focusZone == ZONE_TOP) {
                if (focusCol == 0) listener.onBoostRamRequested();
                else if (focusCol == 1) listener.onEnterAmbientClock();
                else if (focusCol == 2) {
                    boolean hasUsb = currentSnap != null && currentSnap.usbConnected;
                    listener.onExecuteAction(hasUsb ? "system:usb" : "system:settings", null);
                }
            } else if (focusZone == ZONE_BOTTOM) {
                if (focusCol == 0) listener.onBoostRamRequested();
                else if (focusCol == 1) listener.onEnterAmbientClock();
                else if (focusCol == 2) listener.onExecuteAction("system:bluetooth", null);
                else if (focusCol == 3) listener.onToggleDefaultHome();
                else if (focusCol == 4) listener.onReturnClassicHome();
            }
        } else if (currentDockItem.mode == StageModels.StageMode.ALL_APPS_BENTO) {
            if (focusZone == ZONE_BOTTOM && focusCol < currentApps.size()) {
                StageModels.InstalledApp app = currentApps.get(focusCol);
                listener.onExecuteAction(null, app.packageName);
            }
        }
    }

    private void refreshFocusVisuals() {
        boolean p0 = (focusZone == ZONE_PILLS && focusCol == 0);
        boolean p1 = (focusZone == ZONE_PILLS && focusCol == 1);

        int tint = focusTint();
        if (primaryIdleBg == null) {
            primaryIdleBg = LiquidGlass.solidPill(ui, 18f, 0xF7FFFFFF, tint, false);
            primaryFocusBg = LiquidGlass.solidPill(ui, 18f, 0xFFFFFFFF, tint, true);
            secondaryFocusBg = LiquidGlass.tinted(ui, 18f, tint);
        }
        primaryFocusBg.setTint(tint);
        secondaryFocusBg.setTint(tint);
        primaryPill.setBackground(p0 ? primaryFocusBg : primaryIdleBg);
        primaryPill.setTextColor(0xFF0C0F16);
        animateScale(primaryPill, p0 ? 1.06f : 1.0f);

        secondaryPill.setBackground(p1 ? secondaryFocusBg : null);
        secondaryPill.setTextColor(p1 ? Color.WHITE : 0xE6FFFFFF);
        animateScale(secondaryPill, p1 ? 1.06f : 1.0f);

        for (MediaFeatureCardView v : featureCardViews) v.setFocusTint(tint);
        for (MediaMiniCardView v : miniCardViews) v.setFocusTint(tint);
        for (int i = 0; i < featureCardViews.size(); i++) {
            featureCardViews.get(i).setCardFocused(focusZone == ZONE_TOP && focusCol == i
                    && currentDockItem != null && currentDockItem.mode == StageModels.StageMode.MEDIA_BENTO);
        }
        for (int i = 0; i < miniCardViews.size(); i++) {
            miniCardViews.get(i).setCardFocused(focusZone == ZONE_BOTTOM && focusCol == i
                    && currentDockItem != null && currentDockItem.mode == StageModels.StageMode.MEDIA_BENTO);
        }
        for (int i = 0; i < gaugeCards.length; i++) {
            gaugeCards[i].setCardFocused(focusZone == ZONE_TOP && focusCol == i
                    && currentDockItem != null && currentDockItem.mode == StageModels.StageMode.SYSTEM_BENTO);
        }
        for (int i = 0; i < systemChips.length; i++) {
            systemChips[i].setChipFocused(focusZone == ZONE_BOTTOM && focusCol == i
                    && currentDockItem != null && currentDockItem.mode == StageModels.StageMode.SYSTEM_BENTO);
        }
        for (int i = 0; i < appBannerViews.size(); i++) {
            appBannerViews.get(i).setTileFocused(focusZone == ZONE_BOTTOM && focusCol == i
                    && currentDockItem != null && currentDockItem.mode == StageModels.StageMode.ALL_APPS_BENTO);
        }
    }

    private LiquidGlass.GlassDrawable primaryIdleBg;
    private LiquidGlass.GlassDrawable primaryFocusBg;
    private LiquidGlass.GlassDrawable secondaryFocusBg;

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
    // Inner Custom Card Views (Mali-400 Pre-Baked Rounded Bitmaps, Zero clipPath)
    // =========================================================================

    private static final class MediaFeatureCardView extends FrameLayout {
        private final UiScale ui;
        private final ImageView artView;
        private final TextView badgeView;
        private final TextView titleView;
        private final TextView subtitleView;
        private final TextView captionView;
        private final View borderOverlay;
        private String boundUrl;

        MediaFeatureCardView(Context ctx, UiScale ui) {
            super(ctx);
            this.ui = ui;
            setClipChildren(false);
            setBackground(ui.roundedBox(16f, 0xFF181D28, 0f, 0));
            idleRim = LiquidGlass.rim(ui, 16f);
            focusRim = LiquidGlass.focusFrame(ui, 16f, LiquidGlass.ICE);

            artView = new ImageView(ctx);
            artView.setScaleType(ImageView.ScaleType.FIT_XY);
            addView(artView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

            badgeView = new TextView(ctx);
            badgeView.setTextColor(0xF5FFFFFF);
            badgeView.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
            badgeView.setLetterSpacing(0.06f);
            ui.textSize(badgeView, 9.5f);
            badgeView.setBackground(LiquidGlass.surface(ui, 9f, 0.62f, 0.30f, false));
            badgeView.setPadding(ui.s(9f), ui.s(4f), ui.s(9f), ui.s(4f));
            LayoutParams blp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.LEFT);
            blp.leftMargin = ui.s(13f);
            blp.topMargin = ui.s(13f);
            addView(badgeView, blp);

            LinearLayout bottomStack = new LinearLayout(ctx);
            bottomStack.setOrientation(LinearLayout.VERTICAL);
            int pad = ui.s(14f);
            bottomStack.setPadding(pad, pad, pad, ui.s(13f));
            addView(bottomStack, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));

            titleView = new TextView(ctx);
            titleView.setTextColor(0xEBFFFFFF);
            titleView.setMaxLines(2);
            titleView.setEllipsize(TextUtils.TruncateAt.END);
            ui.textSize(titleView, 12f);
            titleView.setShadowLayer(ui.vPx(5f), 0f, ui.vPx(1.5f), 0xCC000000);
            bottomStack.addView(titleView);

            subtitleView = new TextView(ctx);
            subtitleView.setTextColor(Color.WHITE);
            subtitleView.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
            subtitleView.setSingleLine(true);
            subtitleView.setEllipsize(TextUtils.TruncateAt.END);
            ui.textSize(subtitleView, 17.5f);
            subtitleView.setShadowLayer(ui.vPx(6f), 0f, ui.vPx(2f), 0xDD000000);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            slp.topMargin = ui.s(2f);
            bottomStack.addView(subtitleView, slp);

            captionView = new TextView(ctx);
            captionView.setTextColor(0xB5FFFFFF);
            captionView.setSingleLine(true);
            captionView.setEllipsize(TextUtils.TruncateAt.END);
            ui.textSize(captionView, 10.5f);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            clp.topMargin = ui.s(2f);
            bottomStack.addView(captionView, clp);

            borderOverlay = new View(ctx);
            borderOverlay.setBackground(idleRim);
            addView(borderOverlay, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        }

        private final LiquidGlass.GlassDrawable idleRim;
        private final LiquidGlass.GlassDrawable focusRim;

        void setFocusTint(int tint) {
            focusRim.setTint(tint);
        }

        void bind(StageModels.BentoCard card, int wPx, int hPx) {
            if (card == null) {
                artView.setImageDrawable(null);
                boundUrl = null;
                return;
            }
            if (!TextUtils.isEmpty(card.badge)) {
                badgeView.setVisibility(VISIBLE);
                badgeView.setText(card.badge.toUpperCase(Locale.US));
            } else {
                badgeView.setVisibility(GONE);
            }
            titleView.setText(card.title != null ? card.title : "");
            subtitleView.setText(card.subtitle != null ? card.subtitle : "");
            captionView.setText(card.caption != null ? card.caption : "");
            captionView.setVisibility(!TextUtils.isEmpty(card.caption) ? VISIBLE : GONE);

            int radPx = ui.s(16f);
            if (card.liveBitmap != null && !card.liveBitmap.isRecycled()) {
                boundUrl = "live:" + card.id;
                Bitmap baked = CardArtFactory.bakedLive(card.id, card.liveBitmap, wPx, hPx, radPx, true);
                artView.setImageBitmap(baked != null ? baked : buildPlaceholderCard(card, wPx, hPx, radPx));
            } else if (!TextUtils.isEmpty(card.imageUrl)) {
                final String reqUrl = card.imageUrl;
                boundUrl = reqUrl;
                // Fallback art stays if the download fails (no blank gradient box)
                artView.setImageBitmap(buildPlaceholderCard(card, wPx, hPx, radPx));
                MaliBitmapLoader.get(getContext()).loadRoundedCard(reqUrl, wPx, hPx, radPx, true,
                        new MaliBitmapLoader.ImageCallback() {
                            @Override
                            public void onLoaded(String key, Bitmap bmp) {
                                if (reqUrl.equals(boundUrl) && bmp != null) {
                                    artView.setImageBitmap(bmp);
                                }
                            }
                        });
            } else {
                boundUrl = null;
                artView.setImageBitmap(buildPlaceholderCard(card, wPx, hPx, radPx));
            }
        }

        void setCardFocused(boolean focused) {
            borderOverlay.setBackground(focused ? focusRim : idleRim);
            animateScale(this, focused ? 1.03f : 1.0f);
        }

        private Bitmap buildPlaceholderCard(StageModels.BentoCard card, int w, int h, int rad) {
            int glyph = CardArtFactory.glyphFor(card.actionUri, card.targetPackage, card.id, card.title, card.badge);
            return CardArtFactory.featureFallback(getContext(), w, h, rad, card.accentColor, glyph,
                    card.targetPackage, true);
        }
    }

    private static final class MediaMiniCardView extends LinearLayout {
        private final UiScale ui;
        private final ImageView thumbView;
        private final TextView titleView;
        private final TextView subView;
        private String boundUrl;

        MediaMiniCardView(Context ctx, UiScale ui) {
            super(ctx);
            this.ui = ui;
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(ui.s(8f), ui.s(6f), ui.s(10f), ui.s(6f));
            idleBg = LiquidGlass.card(ui, 13f);
            focusBg = LiquidGlass.tinted(ui, 13f, LiquidGlass.ICE);
            setBackground(idleBg);

            thumbView = new ImageView(ctx);
            thumbView.setScaleType(ImageView.ScaleType.FIT_XY);
            addView(thumbView, new LayoutParams(ui.s(64f), ui.s(46f)));

            LinearLayout texts = new LinearLayout(ctx);
            texts.setOrientation(VERTICAL);
            LayoutParams tlp = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
            tlp.leftMargin = ui.s(9f);
            addView(texts, tlp);

            titleView = new TextView(ctx);
            titleView.setTextColor(0xF5FFFFFF);
            titleView.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
            titleView.setMaxLines(2);
            titleView.setEllipsize(TextUtils.TruncateAt.END);
            ui.textSize(titleView, 11.2f);
            texts.addView(titleView);

            subView = new TextView(ctx);
            subView.setTextColor(0xA8FFFFFF);
            subView.setSingleLine(true);
            subView.setEllipsize(TextUtils.TruncateAt.END);
            ui.textSize(subView, 10f);
            texts.addView(subView);
        }

        void bind(StageModels.BentoCard card, int tw, int th, Bitmap liveArt) {
            if (card == null) {
                thumbView.setImageDrawable(null);
                boundUrl = null;
                return;
            }
            boolean transport = card.actionUri != null && card.actionUri.startsWith("media:");
            String title = card.title != null ? card.title : "";
            // Glyph lives in the thumbnail now, so drop the unicode transport prefix from the title
            titleView.setText(transport ? CardArtFactory.stripLeadingSymbols(title) : title);
            subView.setText(card.subtitle != null ? card.subtitle : "");

            int rad = ui.s(8f);
            int glyph = CardArtFactory.glyphFor(card.actionUri, card.targetPackage, card.id, card.title, card.badge);
            thumbView.setBackground(null);
            if (card.liveBitmap != null && !card.liveBitmap.isRecycled()) {
                boundUrl = "live:" + card.id;
                Bitmap b = transport
                        ? CardArtFactory.glyphOverArt(getContext(), card.liveBitmap, tw, th, rad, glyph)
                        : CardArtFactory.bakedLive(card.id, card.liveBitmap, tw, th, rad, false);
                thumbView.setImageBitmap(b != null ? b : CardArtFactory.glyphThumb(getContext(), tw, th, rad, card.accentColor, glyph));
            } else if (transport && glyph != R.drawable.ic_prev && glyph != R.drawable.ic_next
                    && liveArt != null && !liveArt.isRecycled()) {
                // Play / Pause shows the real now-playing cover with the glyph on top
                boundUrl = "live:" + card.id;
                Bitmap b = CardArtFactory.glyphOverArt(getContext(), liveArt, tw, th, rad, glyph);
                thumbView.setImageBitmap(b != null ? b : CardArtFactory.glyphThumb(getContext(), tw, th, rad, card.accentColor, glyph));
            } else if (!TextUtils.isEmpty(card.imageUrl)) {
                final String req = card.imageUrl;
                boundUrl = req;
                thumbView.setImageBitmap(CardArtFactory.glyphThumb(getContext(), tw, th, rad, card.accentColor, glyph));
                MaliBitmapLoader.get(getContext()).loadRoundedCard(req, tw, th, rad, false,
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
                thumbView.setImageBitmap(CardArtFactory.glyphThumb(getContext(), tw, th, rad, card.accentColor, glyph));
            }
        }

        private final LiquidGlass.GlassDrawable idleBg;
        private final LiquidGlass.GlassDrawable focusBg;

        void setFocusTint(int tint) {
            focusBg.setTint(tint);
        }

        void setCardFocused(boolean focused) {
            setBackground(focused ? focusBg : idleBg);
            animateScale(this, focused ? 1.04f : 1.0f);
        }
    }

    /** Custom painted telemetry card for SYSTEM_BENTO matching frame 05_system_rings_bento.jpg! */
    private static final class SystemGaugeCard extends View {
        private final UiScale ui;
        private final int kind; // 0 = RAM, 1 = Display/Kutus, 2 = Network/USB
        private StageModels.SystemSnapshot snap;
        private boolean cardFocused = false;

        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint badgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final RectF arcRect = new RectF();
        private final RectF badgeRect = new RectF();
        private LinearGradient bgShader;
        private int shaderH = -1;
        private final LiquidGlass.Painter idleGlass;
        private final LiquidGlass.Painter focusGlass;
        private static final Typeface TF_BOLD = Typeface.create("sans-serif", Typeface.BOLD);
        private static final Typeface TF_REG = Typeface.create("sans-serif", Typeface.NORMAL);

        SystemGaugeCard(Context ctx, UiScale ui, int kind) {
            super(ctx);
            this.ui = ui;
            this.kind = kind;
            strokePaint.setStyle(Paint.Style.STROKE);
            ringPaint.setStyle(Paint.Style.STROKE);
            ringPaint.setStrokeCap(Paint.Cap.ROUND);
            idleGlass = new LiquidGlass.Painter(LiquidGlass.CARD, ui.unit, 0.5f, 0.2f).bodyScale(0f);
            focusGlass = new LiquidGlass.Painter(LiquidGlass.TINTED, ui.unit, 0.5f, 0.2f).bodyScale(0.30f);
            focusGlass.setTint(kind == 0 ? 0xFFFA114F : (kind == 1 ? 0xFFA4FF00 : 0xFF00F5EA));
        }

        void updateSnapshot(StageModels.SystemSnapshot s) {
            this.snap = s;
            invalidate();
        }

        void setCardFocused(boolean focused) {
            if (this.cardFocused != focused) {
                this.cardFocused = focused;
                animateScale(this, focused ? 1.028f : 1.0f);
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas c) {
            super.onDraw(c);
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            float rad = ui.vPx(16f);
            rect.set(ui.vPx(1f), ui.vPx(1f), w - ui.vPx(1f), h - ui.vPx(1f));

            if (bgShader == null || shaderH != h) {
                int topTint = (kind == 0) ? 0xFF281622 : (kind == 1 ? 0xFF17261E : 0xFF152230);
                bgShader = new LinearGradient(0, 0, 0, h, topTint, 0xFF10141D, Shader.TileMode.CLAMP);
                shaderH = h;
            }
            bgPaint.setShader(bgShader);
            c.drawRoundRect(rect, rad, rad, bgPaint);

            if (cardFocused) focusGlass.draw(c, rect, rad, 1f);
            else idleGlass.draw(c, rect, rad, 1f);

            // Top-left pill badge
            String badge = (kind == 0) ? "MEMORY \u00B7 MALI-400" : (kind == 1 ? "DISPLAY \u00B7 KUTUS" : "NETWORK \u00B7 STORAGE");
            textPaint.setTypeface(TF_BOLD);
            textPaint.setTextSize(ui.vPx(9.5f));
            float bw = textPaint.measureText(badge) + ui.vPx(18f);
            badgePaint.setColor(0x660B0E14);
            badgeRect.set(ui.vPx(14f), ui.vPx(14f), ui.vPx(14f) + bw, ui.vPx(34f));
            c.drawRoundRect(badgeRect, ui.vPx(9f), ui.vPx(9f), badgePaint);
            textPaint.setColor(0xE8FFFFFF);
            c.drawText(badge, ui.vPx(23f), ui.vPx(27.5f), textPaint);

            // Center visual Activity Ring gauge
            float cx = w * 0.5f;
            float cy = h * 0.42f;
            float r = ui.vPx(44f);
            ringPaint.setStrokeWidth(ui.vPx(9.5f));
            arcRect.set(cx - r, cy - r, cx + r, cy + r);

            if (kind == 0) {
                int used = snap != null ? snap.ramUsedMb : 540;
                int total = (snap != null && snap.ramTotalMb > 0) ? snap.ramTotalMb : 963;
                int free = snap != null ? snap.ramFreeMb : Math.max(0, total - used);
                float pct = Math.min(1f, Math.max(0.08f, (float) used / total));

                ringPaint.setColor(0x33FA114F);
                c.drawOval(arcRect, ringPaint);
                ringPaint.setColor(0xFFFA114F);
                c.drawArc(arcRect, -90f, 360f * pct, false, ringPaint);

                drawCenteredRingText(c, cx, cy, Math.round(pct * 100f) + "%", "USED");
                drawBottomTexts(c, h,
                        "Used " + used + " / " + total + " MB",
                        free + " MB Free",
                        "Press OK to Boost TV RAM");
            } else if (kind == 1) {
                int bright = snap != null ? snap.brightnessPercent : 85;
                int temp = snap != null ? snap.tempCelsius : 23;
                String wx = (snap != null && !TextUtils.isEmpty(snap.weatherLine))
                        ? snap.weatherLine : "Kutus \u00B7 23\u00B0 \u00B7 Clear sky";
                float pct = Math.min(1f, Math.max(0.15f, bright / 100f));

                ringPaint.setColor(0x33A4FF00);
                c.drawOval(arcRect, ringPaint);
                ringPaint.setColor(0xFFA4FF00);
                c.drawArc(arcRect, -90f, 360f * pct, false, ringPaint);

                drawCenteredRingText(c, cx, cy, temp + "\u00B0", "KUTUS");
                drawBottomTexts(c, h,
                        wx,
                        "Panel " + bright + "%",
                        "CH+/CH- Brightness \u00B7 OK Aerial Clock");
            } else {
                String net = (snap != null && !TextUtils.isEmpty(snap.networkName)) ? snap.networkName : "Wi-Fi Connected";
                String spd = (snap != null && !TextUtils.isEmpty(snap.speedLine)) ? snap.speedLine : "\u2193 Live Link Ready";
                String usb = (snap != null && snap.usbConnected)
                        ? ("USB: " + (!TextUtils.isEmpty(snap.usbLabel) ? snap.usbLabel : "Connected"))
                        : "Internal Flash \u00B7 OK Settings";

                ringPaint.setColor(0x3300F5EA);
                c.drawOval(arcRect, ringPaint);
                ringPaint.setColor(0xFF00F5EA);
                c.drawArc(arcRect, -90f, snap != null && snap.usbConnected ? 310f : 235f, false, ringPaint);

                drawCenteredRingText(c, cx, cy, (snap != null && snap.usbConnected) ? "USB" : "LINK", "ONLINE");
                drawBottomTexts(c, h, spd, net, usb);
            }
        }

        private void drawCenteredRingText(Canvas c, float cx, float cy, String big, String small) {
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setColor(Color.WHITE);
            textPaint.setTypeface(TF_BOLD);
            textPaint.setTextSize(ui.vPx(17f));
            c.drawText(big, cx, cy + ui.vPx(2f), textPaint);

            textPaint.setColor(0xA8FFFFFF);
            textPaint.setTextSize(ui.vPx(8.5f));
            c.drawText(small, cx, cy + ui.vPx(14f), textPaint);
            textPaint.setTextAlign(Paint.Align.LEFT);
        }

        private void drawBottomTexts(Canvas c, int h, String eyebrow, String bigTitle, String caption) {
            float x = ui.vPx(15f);
            textPaint.setTextAlign(Paint.Align.LEFT);

            textPaint.setTypeface(TF_REG);
            textPaint.setTextSize(ui.vPx(11f));
            textPaint.setColor(0xCCFFFFFF);
            c.drawText(trimToWidth(eyebrow, getWidth() - ui.vPx(30f)), x, h - ui.vPx(52f), textPaint);

            textPaint.setTypeface(TF_BOLD);
            textPaint.setTextSize(ui.vPx(18f));
            textPaint.setColor(Color.WHITE);
            c.drawText(trimToWidth(bigTitle, getWidth() - ui.vPx(30f)), x, h - ui.vPx(30f), textPaint);

            textPaint.setTypeface(TF_REG);
            textPaint.setTextSize(ui.vPx(10.5f));
            textPaint.setColor(0x9EFFFFFF);
            c.drawText(trimToWidth(caption, getWidth() - ui.vPx(30f)), x, h - ui.vPx(13f), textPaint);
        }

        private String trimToWidth(String s, float maxW) {
            if (s == null) return "";
            if (textPaint.measureText(s) <= maxW) return s;
            while (s.length() > 4 && textPaint.measureText(s + "\u2026") > maxW) {
                s = s.substring(0, s.length() - 1);
            }
            return s + "\u2026";
        }
    }

    /** Colorful rounded-square icon chip matching the 5 bottom chips in frame 05_system_rings_bento.jpg! */
    private static final class SystemChipView extends LinearLayout {
        private final UiScale ui;
        private final TextView subView;

        SystemChipView(Context ctx, UiScale ui, int badgeColor, int glyphRes, String title, String sub) {
            super(ctx);
            this.ui = ui;
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(ui.s(8f), ui.s(6f), ui.s(8f), ui.s(6f));
            idleBg = LiquidGlass.card(ui, 13f);
            focusBg = LiquidGlass.tinted(ui, 13f, LiquidGlass.glassTint(badgeColor));
            setBackground(idleBg);

            ImageView iconBox = new ImageView(ctx);
            iconBox.setScaleType(ImageView.ScaleType.FIT_CENTER);
            iconBox.setImageResource(glyphRes);
            int ip = ui.s(9.5f);
            iconBox.setPadding(ip, ip, ip, ip);
            GradientDrawable chipBg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[] { lighten(badgeColor, 0.18f), badgeColor });
            chipBg.setCornerRadius(ui.vPx(10f));
            iconBox.setBackground(chipBg);
            addView(iconBox, new LayoutParams(ui.s(40f), ui.s(40f)));

            LinearLayout col = new LinearLayout(ctx);
            col.setOrientation(VERTICAL);
            LayoutParams clp = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
            clp.leftMargin = ui.s(8f);
            addView(col, clp);

            TextView tv = new TextView(ctx);
            tv.setText(title);
            tv.setTextColor(Color.WHITE);
            tv.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
            tv.setSingleLine(true);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            ui.textSize(tv, 11.2f);
            col.addView(tv);

            subView = new TextView(ctx);
            subView.setText(sub);
            subView.setTextColor(0xA8FFFFFF);
            subView.setSingleLine(true);
            subView.setEllipsize(TextUtils.TruncateAt.END);
            ui.textSize(subView, 9.8f);
            col.addView(subView);
        }

        void updateSubtitle(String sub) {
            subView.setText(sub);
        }

        private static int lighten(int c, float t) {
            return Color.rgb(
                    Math.round(Color.red(c) + (255 - Color.red(c)) * t),
                    Math.round(Color.green(c) + (255 - Color.green(c)) * t),
                    Math.round(Color.blue(c) + (255 - Color.blue(c)) * t));
        }

        private final LiquidGlass.GlassDrawable idleBg;
        private final LiquidGlass.GlassDrawable focusBg;

        void setChipFocused(boolean focused) {
            setBackground(focused ? focusBg : idleBg);
            animateScale(this, focused ? 1.05f : 1.0f);
        }
    }

    /** Wide 16:9 app banner tile for ALL_APPS_BENTO matching frame 06_all_apps_bento.jpg! */
    /** Background baker for wide app banners (PackageManager drawables never decode on the UI thread). */
    private static final ExecutorService BANNER_BAKER = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static final class AppBannerTileView extends FrameLayout {
        private final ImageView bannerImg;
        private final View focusBorder;
        private String boundPkg;

        private final LiquidGlass.GlassDrawable idleRim;
        private final LiquidGlass.GlassDrawable focusRim;

        AppBannerTileView(Context ctx, UiScale ui) {
            super(ctx);
            setClipChildren(false);
            setBackground(ui.roundedBox(13f, 0x26FFFFFF, 0f, 0));
            idleRim = LiquidGlass.rim(ui, 13f);
            focusRim = LiquidGlass.focusFrame(ui, 13f, LiquidGlass.ICE);
            bannerImg = new ImageView(ctx);
            bannerImg.setScaleType(ImageView.ScaleType.FIT_XY);
            addView(bannerImg, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

            focusBorder = new View(ctx);
            focusBorder.setBackground(idleRim);
            addView(focusBorder, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        }

        void bind(final StageModels.InstalledApp app, final int wPx, final int hPx, final int radPx) {
            if (app == null) {
                boundPkg = null;
                bannerImg.setImageDrawable(null);
                return;
            }
            final String key = app.packageName != null ? app.packageName : app.label;
            boundPkg = key;
            Bitmap hit = DockIconFactory.peekWideAppBanner(app.packageName, app.label, wPx, hPx);
            if (hit != null) {
                bannerImg.setImageBitmap(hit);
                return;
            }
            bannerImg.setImageDrawable(null);
            final Context appCtx = getContext().getApplicationContext();
            BANNER_BAKER.execute(new Runnable() {
                @Override
                public void run() {
                    Bitmap b = null;
                    try {
                        b = DockIconFactory.getWideAppBanner(appCtx, app.packageName, app.label, wPx, hPx, radPx);
                    } catch (Throwable ignored) { }
                    final Bitmap result = b;
                    MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            if (result != null && key.equals(boundPkg)) {
                                bannerImg.setImageBitmap(result);
                            }
                        }
                    });
                }
            });
        }

        void setTileFocused(boolean focused) {
            if (focused) {
                focusRim.setTint(LiquidGlass.glassTint(DockIconFactory.peekAppAccent(boundPkg, LiquidGlass.ICE)));
            }
            focusBorder.setBackground(focused ? focusRim : idleRim);
            animateScale(this, focused ? 1.05f : 1.0f);
        }
    }
}
