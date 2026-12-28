package com.bajee.stagelauncher.ui;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.bajee.stagelauncher.model.StageModels;

import java.util.ArrayList;
import java.util.List;

/**
 * Full Categorized "All Your Apps" Modal Drawer.
 *
 * Categories:
 *  0) All Apps
 *  1) TV & Streaming Apps
 *  2) Mobile & Sideloaded Apps
 *  3) System & Classic Lite Home
 *
 * Fixed 3x5 virtualized window (15 tiles on screen at once, zero RecyclerView / zero ScrollView /
 * zero clipPath) for instant 60fps D-pad response on Mali-400.
 * Long-press OK or press MENU on any app tile for App options (Open, Move to front, App info, Hide).
 */
public final class AllAppsDrawerView extends FrameLayout {

    public interface Listener {
        void onLaunchPackage(String packageName);
        void onReturnClassicHome();
        /** MENU or hold OK on a tile: Open / Move to front / App info / Hide from Home. */
        void onAppOptions(String packageName, String label);
        void onDrawerClosed();
    }

    private static final int COLS = 5;
    private static final int VISIBLE_ROWS = 3;
    private static final String[] TAB_NAMES = {
            "All Apps", "TV & Streaming", "Mobile & Sideloaded", "System & Classic Home"
    };

    private final UiScale ui;
    private final Listener listener;

    private final TextView countSubtitle;
    private final TextView pageIndicator;
    private final TextView[] tabViews = new TextView[TAB_NAMES.length];
    private final TextView classicExitBtn;
    private final DrawerAppTile[][] gridTiles = new DrawerAppTile[VISIBLE_ROWS][COLS];
    private final LiquidGlass.GlassDrawable[] tabIdleBg = new LiquidGlass.GlassDrawable[TAB_NAMES.length];
    private final LiquidGlass.GlassDrawable[] tabActiveBg = new LiquidGlass.GlassDrawable[TAB_NAMES.length];
    private final LiquidGlass.GlassDrawable[] tabFocusBg = new LiquidGlass.GlassDrawable[TAB_NAMES.length];
    private LiquidGlass.GlassDrawable exitIdleBg;
    private LiquidGlass.GlassDrawable exitFocusBg;

    private final List<StageModels.InstalledApp> allApps = new ArrayList<StageModels.InstalledApp>();
    private final List<StageModels.InstalledApp> filteredApps = new ArrayList<StageModels.InstalledApp>();

    private boolean open = false;
    private int activeTab = 0;
    private boolean focusInTopBar = false; // false = app grid, true = category tabs + classic home button
    private int topBarCol = 0;             // 0..3 tabs, 4 = Classic Lite Home button
    private int selectedIndex = 0;
    private int firstVisibleRow = 0;
    private boolean longPressConsumed = false;

    public AllAppsDrawerView(Context ctx, UiScale ui, Listener listener) {
        super(ctx);
        this.ui = ui;
        this.listener = listener;
        setBackgroundColor(0xE607090F);
        setVisibility(GONE);
        setAlpha(0f);

        FrameLayout sheet = new FrameLayout(ctx);
        sheet.setBackground(LiquidGlass.surface(ui, 26f, 0.86f, 0.04f, true));
        sheet.setClipChildren(false);
        sheet.setClipToPadding(false);
        int pad = ui.s(28f);
        sheet.setPadding(pad, ui.s(24f), pad, ui.s(22f));
        LayoutParams slp = new LayoutParams(ui.s(1060f), ui.s(596f), Gravity.CENTER);
        addView(sheet, slp);

        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setClipChildren(false);
        sheet.addView(col, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // Top Header Row
        LinearLayout headerRow = new LinearLayout(ctx);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        col.addView(headerRow, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        LinearLayout titleCol = new LinearLayout(ctx);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        headerRow.addView(titleCol, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        TextView title = new TextView(ctx);
        title.setText("All Your Apps");
        title.setTextColor(Color.WHITE);
        title.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        ui.textSize(title, 26f);
        titleCol.addView(title);

        countSubtitle = new TextView(ctx);
        countSubtitle.setTextColor(0xA8FFFFFF);
        ui.textSize(countSubtitle, 12.5f);
        titleCol.addView(countSubtitle);

        classicExitBtn = new TextView(ctx);
        classicExitBtn.setText("\u21A9  Classic Lite Home");
        classicExitBtn.setGravity(Gravity.CENTER);
        classicExitBtn.setSingleLine(true);
        classicExitBtn.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        ui.textSize(classicExitBtn, 12.5f);
        classicExitBtn.setPadding(ui.s(16f), 0, ui.s(16f), 0);
        headerRow.addView(classicExitBtn, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, ui.s(38f)));

        // Category Filter Tabs Row
        LinearLayout tabsRow = new LinearLayout(ctx);
        tabsRow.setOrientation(LinearLayout.HORIZONTAL);
        tabsRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams trLp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, ui.s(36f));
        trLp.topMargin = ui.s(14f);
        col.addView(tabsRow, trLp);

        tabsRow.setClipChildren(false);
        headerRow.setClipChildren(false);
        exitIdleBg = LiquidGlass.tinted(ui, 19f, 0xFFFA114F);
        exitIdleBg.painter().glow(false);
        exitFocusBg = LiquidGlass.tinted(ui, 19f, 0xFFFF6B8E);
        for (int i = 0; i < TAB_NAMES.length; i++) {
            tabIdleBg[i] = null;
            tabActiveBg[i] = LiquidGlass.card(ui, 18f);
            tabFocusBg[i] = LiquidGlass.tinted(ui, 18f, LiquidGlass.ICE);
            TextView tab = new TextView(ctx);
            tab.setText(TAB_NAMES[i]);
            tab.setGravity(Gravity.CENTER);
            tab.setSingleLine(true);
            tab.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
            ui.textSize(tab, 12.5f);
            tab.setPadding(ui.s(16f), 0, ui.s(16f), 0);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT);
            if (i > 0) tlp.leftMargin = ui.s(9f);
            tabsRow.addView(tab, tlp);
            tabViews[i] = tab;
        }

        View spacer = new View(ctx);
        tabsRow.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        pageIndicator = new TextView(ctx);
        pageIndicator.setTextColor(0x99FFFFFF);
        pageIndicator.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        ui.textSize(pageIndicator, 12f);
        tabsRow.addView(pageIndicator);

        // 3 x 5 Virtualized Wide App Banner Grid
        LinearLayout gridContainer = new LinearLayout(ctx);
        gridContainer.setOrientation(LinearLayout.VERTICAL);
        gridContainer.setClipChildren(false);
        LinearLayout.LayoutParams gcLp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f);
        gcLp.topMargin = ui.s(16f);
        col.addView(gridContainer, gcLp);

        for (int r = 0; r < VISIBLE_ROWS; r++) {
            LinearLayout rowLayout = new LinearLayout(ctx);
            rowLayout.setOrientation(LinearLayout.HORIZONTAL);
            rowLayout.setClipChildren(false);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f);
            if (r > 0) rlp.topMargin = ui.s(12f);
            gridContainer.addView(rowLayout, rlp);

            for (int c = 0; c < COLS; c++) {
                DrawerAppTile tile = new DrawerAppTile(ctx, ui);
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f);
                if (c > 0) clp.leftMargin = ui.s(12f);
                rowLayout.addView(tile, clp);
                gridTiles[r][c] = tile;
            }
        }
    }

    public boolean isOpen() {
        return open;
    }

    /** Forget a pending hold-OK so the next OK press launches normally (used after App options). */
    public void resetLongPress() {
        longPressConsumed = false;
    }

    public void open(List<StageModels.InstalledApp> apps) {
        this.allApps.clear();
        if (apps != null) {
            this.allApps.addAll(apps);
        }
        // Always ensure Classic Lite Home entry is present so James can launch it from All Apps too!
        boolean hasClassic = false;
        for (StageModels.InstalledApp a : this.allApps) {
            if ("com.bajee.tvlauncher".equals(a.packageName)) {
                hasClassic = true;
                break;
            }
        }
        if (!hasClassic) {
            this.allApps.add(0, new StageModels.InstalledApp("Classic Lite Home", "com.bajee.tvlauncher", true, true));
        }

        open = true;
        activeTab = 0;
        focusInTopBar = false;
        selectedIndex = 0;
        firstVisibleRow = 0;
        rebuildFilter();
        if (filteredApps.isEmpty()) {
            focusInTopBar = true;
            topBarCol = 0;
        }
        refreshUi();

        animate().cancel();
        setVisibility(VISIBLE);
        setAlpha(0f);
        animate().alpha(1f).setDuration(200L).setInterpolator(UiScale.EASE_OUT).start();
    }

    public void close() {
        if (!open) return;
        open = false;
        animate().cancel();
        animate().alpha(0f).setDuration(170L).setInterpolator(UiScale.EASE_OUT)
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        if (!open) setVisibility(GONE);
                    }
                }).start();
        if (listener != null) {
            listener.onDrawerClosed();
        }
    }

    public boolean handleKeyEvent(KeyEvent event) {
        if (!open) return false;
        int action = event.getAction();
        int keyCode = event.getKeyCode();

        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
            if (action == KeyEvent.ACTION_DOWN) {
                if (event.getRepeatCount() > 0 && !longPressConsumed && !focusInTopBar) {
                    longPressConsumed = true;
                    openSelectedAppInfo();
                }
                return true;
            } else if (action == KeyEvent.ACTION_UP) {
                if (!longPressConsumed) {
                    activateCurrent();
                }
                longPressConsumed = false;
                return true;
            }
        }

        if (action != KeyEvent.ACTION_DOWN) return true;

        if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) {
            close();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            if (!focusInTopBar) {
                openSelectedAppInfo();
            }
            return true;
        }

        if (focusInTopBar) {
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                if (topBarCol > 0) {
                    topBarCol--;
                    if (topBarCol < TAB_NAMES.length) {
                        activeTab = topBarCol;
                        rebuildFilter();
                    }
                    refreshUi();
                }
                return true;
            } else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (topBarCol < TAB_NAMES.length) {
                    topBarCol++;
                    if (topBarCol < TAB_NAMES.length) {
                        activeTab = topBarCol;
                        rebuildFilter();
                    }
                    refreshUi();
                }
                return true;
            } else if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                if (!filteredApps.isEmpty()) {
                    focusInTopBar = false;
                    selectedIndex = Math.min(filteredApps.size() - 1, firstVisibleRow * COLS + Math.min(COLS - 1, topBarCol));
                    refreshUi();
                }
                return true;
            }
            return true;
        }

        // Inside 3x5 Grid
        int total = filteredApps.size();
        if (total == 0) {
            focusInTopBar = true;
            refreshUi();
            return true;
        }
        int row = selectedIndex / COLS;
        int col = selectedIndex % COLS;
        int totalRows = (total + COLS - 1) / COLS;

        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
            if (col > 0) {
                selectedIndex--;
                refreshUi();
            }
            return true;
        } else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
            if (col < COLS - 1 && selectedIndex + 1 < total) {
                selectedIndex++;
                refreshUi();
            }
            return true;
        } else if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            if (row > 0) {
                selectedIndex -= COLS;
                ensureRowVisible(selectedIndex / COLS, totalRows);
                refreshUi();
            } else {
                focusInTopBar = true;
                topBarCol = Math.min(TAB_NAMES.length, activeTab);
                refreshUi();
            }
            return true;
        } else if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            if (row + 1 < totalRows) {
                selectedIndex = Math.min(total - 1, selectedIndex + COLS);
                ensureRowVisible(selectedIndex / COLS, totalRows);
                refreshUi();
            }
            return true;
        }
        return true;
    }

    private void ensureRowVisible(int targetRow, int totalRows) {
        if (targetRow < firstVisibleRow) {
            firstVisibleRow = targetRow;
        } else if (targetRow >= firstVisibleRow + VISIBLE_ROWS) {
            firstVisibleRow = targetRow - VISIBLE_ROWS + 1;
        }
        int maxFirst = Math.max(0, totalRows - VISIBLE_ROWS);
        if (firstVisibleRow > maxFirst) firstVisibleRow = maxFirst;
    }

    private void activateCurrent() {
        if (focusInTopBar) {
            if (topBarCol == TAB_NAMES.length) {
                close();
                if (listener != null) listener.onReturnClassicHome();
            } else {
                activeTab = topBarCol;
                rebuildFilter();
                if (!filteredApps.isEmpty()) {
                    focusInTopBar = false;
                }
                refreshUi();
            }
            return;
        }
        if (selectedIndex >= 0 && selectedIndex < filteredApps.size()) {
            StageModels.InstalledApp app = filteredApps.get(selectedIndex);
            close();
            if ("com.bajee.tvlauncher".equals(app.packageName)) {
                if (listener != null) listener.onReturnClassicHome();
            } else if (listener != null) {
                listener.onLaunchPackage(app.packageName);
            }
        }
    }

    private void openSelectedAppInfo() {
        if (selectedIndex < 0 || selectedIndex >= filteredApps.size()) return;
        StageModels.InstalledApp app = filteredApps.get(selectedIndex);
        if (TextUtils.isEmpty(app.packageName)) return;
        if (listener != null) {
            try {
                listener.onAppOptions(app.packageName, app.label);
                return;
            } catch (Throwable ignored) { }
        }
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + app.packageName));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(i);
        } catch (Throwable ignored) {}
    }

    private void rebuildFilter() {
        filteredApps.clear();
        for (StageModels.InstalledApp app : allApps) {
            if (activeTab == 0) {
                filteredApps.add(app);
            } else if (activeTab == 1 && app.isTvBannerApp && !app.isSystemTool) {
                filteredApps.add(app);
            } else if (activeTab == 2 && !app.isTvBannerApp && !app.isSystemTool) {
                filteredApps.add(app);
            } else if (activeTab == 3 && (app.isSystemTool || "com.bajee.tvlauncher".equals(app.packageName))) {
                filteredApps.add(app);
            }
        }
        selectedIndex = 0;
        firstVisibleRow = 0;
    }

    private void refreshUi() {
        countSubtitle.setText(filteredApps.size() + " apps  \u00B7  OK to launch  \u00B7  Hold OK or MENU for app options");

        for (int i = 0; i < TAB_NAMES.length; i++) {
            boolean tabFocused = focusInTopBar && topBarCol == i;
            boolean tabActive = activeTab == i;
            int fg = tabFocused || tabActive ? Color.WHITE : 0xB5FFFFFF;
            tabViews[i].setBackground(tabFocused ? tabFocusBg[i] : (tabActive ? tabActiveBg[i] : null));
            tabViews[i].setTextColor(fg);
        }

        boolean exitFocused = focusInTopBar && topBarCol == TAB_NAMES.length;
        classicExitBtn.setBackground(exitFocused ? exitFocusBg : exitIdleBg);
        classicExitBtn.setTextColor(exitFocused ? Color.WHITE : 0xFFFFD6E0);

        int total = filteredApps.size();
        int totalRows = Math.max(1, (total + COLS - 1) / COLS);
        int curRow = total > 0 ? (selectedIndex / COLS) + 1 : 1;
        pageIndicator.setText("Row " + curRow + " of " + totalRows);

        int bw = ui.s(188f);
        int bh = ui.s(104f);
        int br = ui.s(14f);

        for (int vr = 0; vr < VISIBLE_ROWS; vr++) {
            int dataRow = firstVisibleRow + vr;
            for (int c = 0; c < COLS; c++) {
                int idx = dataRow * COLS + c;
                DrawerAppTile tile = gridTiles[vr][c];
                if (idx < total) {
                    tile.setVisibility(VISIBLE);
                    tile.bind(filteredApps.get(idx), bw, bh, br);
                    tile.setTileFocused(!focusInTopBar && idx == selectedIndex);
                } else {
                    tile.setVisibility(INVISIBLE);
                    tile.setTileFocused(false);
                }
            }
        }
    }

    private static final java.util.concurrent.ExecutorService TILE_BAKER =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private static final android.os.Handler TILE_MAIN = new android.os.Handler(android.os.Looper.getMainLooper());

    private static final Typeface TF_BOLD = Typeface.create("sans-serif", Typeface.BOLD);
    private static final Typeface TF_REG = Typeface.create("sans-serif", Typeface.NORMAL);

    private static final class DrawerAppTile extends LinearLayout {
        private final UiScale ui;
        private final FrameLayout bannerBox;
        private final ImageView bannerImg;
        private final View focusRing;
        private final TextView labelView;

        DrawerAppTile(Context ctx, UiScale ui) {
            super(ctx);
            this.ui = ui;
            setOrientation(VERTICAL);
            setClipChildren(false);

            bannerBox = new FrameLayout(ctx);
            bannerBox.setClipChildren(false);
            idleRim = LiquidGlass.rim(ui, 14f);
            focusRim = LiquidGlass.focusFrame(ui, 14f, LiquidGlass.ICE);
            addView(bannerBox, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f));

            bannerImg = new ImageView(ctx);
            bannerImg.setScaleType(ImageView.ScaleType.FIT_XY);
            bannerBox.addView(bannerImg, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

            focusRing = new View(ctx);
            focusRing.setBackground(idleRim);
            bannerBox.addView(focusRing, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

            labelView = new TextView(ctx);
            labelView.setTextColor(0xD8FFFFFF);
            labelView.setSingleLine(true);
            labelView.setEllipsize(TextUtils.TruncateAt.END);
            labelView.setGravity(Gravity.CENTER_HORIZONTAL);
            ui.textSize(labelView, 11.5f);
            LayoutParams llp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            llp.topMargin = ui.s(5f);
            addView(labelView, llp);
        }

        private final LiquidGlass.GlassDrawable idleRim;
        private final LiquidGlass.GlassDrawable focusRim;
        private String boundKey;

        /** Cache hit shows at once; a miss bakes on a background thread (no UI-thread PackageManager work). */
        void bind(final StageModels.InstalledApp app, final int wPx, final int hPx, final int radPx) {
            labelView.setText(app.label != null ? app.label : app.packageName);
            final String key = (app.packageName != null ? app.packageName : app.label) + "@" + wPx;
            if (key.equals(boundKey) && bannerImg.getDrawable() != null) return;
            boundKey = key;
            Bitmap hit = DockIconFactory.peekWideAppBanner(app.packageName, app.label, wPx, hPx);
            if (hit != null) {
                bannerImg.setImageBitmap(hit);
                return;
            }
            bannerImg.setImageDrawable(null);
            final Context appCtx = getContext().getApplicationContext();
            TILE_BAKER.execute(new Runnable() {
                @Override
                public void run() {
                    Bitmap b = null;
                    try {
                        b = DockIconFactory.getWideAppBanner(appCtx, app.packageName, app.label, wPx, hPx, radPx);
                    } catch (Throwable ignored) { }
                    final Bitmap result = b;
                    TILE_MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            if (result != null && !result.isRecycled() && key.equals(boundKey)) {
                                bannerImg.setImageBitmap(result);
                                bannerImg.setAlpha(0f);
                                bannerImg.animate().alpha(1f).setDuration(180L).start();
                            }
                        }
                    });
                }
            });
        }

        void setTileFocused(boolean focused) {
            if (focused && boundKey != null) {
                String pkg = boundKey.substring(0, Math.max(0, boundKey.lastIndexOf('@')));
                focusRim.setTint(LiquidGlass.glassTint(DockIconFactory.peekAppAccent(pkg, LiquidGlass.ICE)));
            }
            focusRing.setBackground(focused ? focusRim : idleRim);
            labelView.setTextColor(focused ? Color.WHITE : 0xCCFFFFFF);
            labelView.setTypeface(focused ? TF_BOLD : TF_REG);
            float target = focused ? 1.045f : 1.0f;
            if (Math.abs(bannerBox.getScaleX() - target) > 0.005f) {
                bannerBox.animate().scaleX(target).scaleY(target).setDuration(130L).setInterpolator(UiScale.EASE_OUT).start();
            }
        }
    }
}
