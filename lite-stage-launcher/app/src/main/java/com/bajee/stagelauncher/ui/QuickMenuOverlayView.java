package com.bajee.stagelauncher.ui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * Dark-glass option sheet used for Home Options, App options, the auto-wallpaper interval
 * picker and other small menus. D-pad Up / Down moves, OK runs the row, Back / MENU closes.
 * Long lists scroll inside a fixed window of rows (no ScrollView, no per-frame allocation).
 */
public final class QuickMenuOverlayView extends FrameLayout {

    public interface Listener {
        /** Called after the sheet closes (by Back, MENU or after a row ran). */
        void onMenuClosed();
    }

    public static final class Item {
        public final String label;
        public final String badge;
        public final Runnable action;

        public Item(String label, String badge, Runnable action) {
            this.label = label;
            this.badge = badge;
            this.action = action;
        }
    }

    private static final int MAX_VISIBLE = 8;

    private final UiScale ui;
    private final Listener listener;

    private final TextView titleView;
    private final TextView subtitleView;
    private final TextView moreUp;
    private final TextView moreDown;
    private final LinearLayout rowsContainer;

    private final List<Item> items = new ArrayList<Item>();
    private final List<LinearLayout> rowViews = new ArrayList<LinearLayout>();
    private final List<TextView> rowTitleViews = new ArrayList<TextView>();
    private final List<TextView> rowBadgeViews = new ArrayList<TextView>();
    private final List<LiquidGlass.GlassDrawable> rowIdleBg = new ArrayList<LiquidGlass.GlassDrawable>();
    private final List<LiquidGlass.GlassDrawable> rowFocusBg = new ArrayList<LiquidGlass.GlassDrawable>();

    private boolean open = false;
    private int selectedIdx = 0;
    private int firstVisible = 0;

    public QuickMenuOverlayView(Context ctx, UiScale ui, Listener listener) {
        super(ctx);
        this.ui = ui;
        this.listener = listener;
        setBackgroundColor(0xDC06080E);
        setVisibility(GONE);
        setAlpha(0f);

        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(LiquidGlass.surface(ui, 24f, 0.86f, 0.06f, true));
        card.setClipChildren(false);
        card.setClipToPadding(false);
        int pad = ui.s(26f);
        card.setPadding(pad, ui.s(22f), pad, ui.s(18f));
        LayoutParams clp = new LayoutParams(ui.s(540f), LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        addView(card, clp);

        titleView = new TextView(ctx);
        titleView.setTextColor(Color.WHITE);
        titleView.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        ui.textSize(titleView, 21f);
        card.addView(titleView);

        subtitleView = new TextView(ctx);
        subtitleView.setTextColor(0xAAFFFFFF);
        ui.textSize(subtitleView, 12.5f);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        slp.topMargin = ui.s(4f);
        slp.bottomMargin = ui.s(10f);
        card.addView(subtitleView, slp);

        moreUp = new TextView(ctx);
        moreUp.setText("\u25B2");
        moreUp.setGravity(Gravity.CENTER);
        moreUp.setTextColor(0x88FFFFFF);
        ui.textSize(moreUp, 9f);
        card.addView(moreUp, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, ui.s(14f)));

        rowsContainer = new LinearLayout(ctx);
        rowsContainer.setOrientation(LinearLayout.VERTICAL);
        rowsContainer.setClipChildren(false);
        card.addView(rowsContainer, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        moreDown = new TextView(ctx);
        moreDown.setText("\u25BC");
        moreDown.setGravity(Gravity.CENTER);
        moreDown.setTextColor(0x88FFFFFF);
        ui.textSize(moreDown, 9f);
        LinearLayout.LayoutParams mdLp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, ui.s(14f));
        mdLp.topMargin = ui.s(4f);
        card.addView(moreDown, mdLp);

        for (int i = 0; i < MAX_VISIBLE; i++) {
            buildRow(ctx, i);
        }
    }

    public boolean isOpen() {
        return open;
    }

    public void show(String title, String subtitle, List<Item> newItems) {
        show(title, subtitle, newItems, 0);
    }

    /** Opens the sheet with the given rows and the given row selected. */
    public void show(String title, String subtitle, List<Item> newItems, int selected) {
        titleView.setText(title != null ? title : "");
        subtitleView.setText(subtitle != null ? subtitle : "");
        subtitleView.setVisibility(TextUtils.isEmpty(subtitle) ? GONE : VISIBLE);
        items.clear();
        if (newItems != null) items.addAll(newItems);
        selectedIdx = Math.max(0, Math.min(selected, items.size() - 1));
        firstVisible = 0;
        ensureVisible();
        bindRows();
        open = true;
        animate().cancel();
        setVisibility(VISIBLE);
        setAlpha(0f);
        animate().alpha(1f).setDuration(170L).setInterpolator(UiScale.EASE_OUT).start();
    }

    public void close() {
        if (!open) return;
        open = false;
        animate().cancel();
        animate().alpha(0f).setDuration(140L).setInterpolator(UiScale.EASE_OUT)
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        if (!open) setVisibility(GONE);
                    }
                }).start();
        if (listener != null) {
            try { listener.onMenuClosed(); } catch (Throwable ignored) { }
        }
    }

    public boolean handleKeyDown(int keyCode) {
        if (!open) return false;
        if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE || keyCode == KeyEvent.KEYCODE_MENU) {
            close();
            return true;
        }
        if (items.isEmpty()) {
            close();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            if (selectedIdx > 0) {
                selectedIdx--;
                ensureVisible();
                bindRows();
            }
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            if (selectedIdx < items.size() - 1) {
                selectedIdx++;
                ensureVisible();
                bindRows();
            }
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER
                || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
            Item it = items.get(selectedIdx);
            close();
            if (it.action != null) {
                try {
                    it.action.run();
                } catch (Throwable ignored) { }
            }
            return true;
        }
        return true;
    }

    private void ensureVisible() {
        if (selectedIdx < firstVisible) firstVisible = selectedIdx;
        if (selectedIdx >= firstVisible + MAX_VISIBLE) firstVisible = selectedIdx - MAX_VISIBLE + 1;
        int maxFirst = Math.max(0, items.size() - MAX_VISIBLE);
        if (firstVisible > maxFirst) firstVisible = maxFirst;
        if (firstVisible < 0) firstVisible = 0;
    }

    private void buildRow(Context ctx, int i) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(ui.s(16f), 0, ui.s(14f), 0);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, ui.s(44f));
        if (i > 0) rlp.topMargin = ui.s(7f);
        rowsContainer.addView(row, rlp);

        TextView tv = new TextView(ctx);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        ui.textSize(tv, 13.5f);
        row.addView(tv, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        TextView bv = new TextView(ctx);
        bv.setSingleLine(true);
        bv.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        ui.textSize(bv, 11.5f);
        bv.setPadding(ui.s(10f), ui.s(3f), ui.s(10f), ui.s(3f));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        blp.leftMargin = ui.s(10f);
        row.addView(bv, blp);

        rowIdleBg.add(LiquidGlass.card(ui, 13f));
        rowFocusBg.add(LiquidGlass.tinted(ui, 13f, LiquidGlass.ICE));
        rowViews.add(row);
        rowTitleViews.add(tv);
        rowBadgeViews.add(bv);
    }

    private void bindRows() {
        for (int i = 0; i < MAX_VISIBLE; i++) {
            int idx = firstVisible + i;
            LinearLayout row = rowViews.get(i);
            if (idx >= items.size()) {
                row.setVisibility(GONE);
                continue;
            }
            row.setVisibility(VISIBLE);
            Item it = items.get(idx);
            boolean f = (idx == selectedIdx);
            TextView tv = rowTitleViews.get(i);
            TextView bv = rowBadgeViews.get(i);
            tv.setText(it.label);
            if (TextUtils.isEmpty(it.badge)) {
                bv.setVisibility(GONE);
            } else {
                bv.setVisibility(VISIBLE);
                bv.setText(it.badge);
            }
            row.setBackground(f ? rowFocusBg.get(i) : rowIdleBg.get(i));
            tv.setTextColor(f ? Color.WHITE : 0xEBFFFFFF);
            bv.setBackground(ui.roundedBox(9f, f ? 0x33FFFFFF : 0x22FFFFFF, 0.8f, f ? 0x66FFFFFF : 0x22FFFFFF));
            bv.setTextColor(f ? 0xFFFFE08A : 0xCCFFFFFF);
        }
        moreUp.setVisibility(firstVisible > 0 ? VISIBLE : INVISIBLE);
        moreDown.setVisibility(firstVisible + MAX_VISIBLE < items.size() ? VISIBLE : INVISIBLE);
    }
}
