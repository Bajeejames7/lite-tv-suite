package com.bajee.stagelauncher.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.view.View;

import com.bajee.stagelauncher.model.StageModels;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/**
 * Bottom Centered 5-Visible Squircle Carousel Dock (matching @scubchris 00:05.5 - 00:22.5).
 *
 * Custom single-View Canvas renderer:
 * - Zero child View inflation churn when scrolling Left/Right across dock items
 * - Zero canvas.clipPath() (uses pre-baked 192x192 squircle bitmaps from DockIconFactory)
 * - Smooth interpolated fractional offset animation (-1..+1 -> 0) so neighbor squircles
 *   fluidly grow into the 92vdp center hero slot with its signature outer rounded-square
 *   glass halo ring and bold white label underneath!
 */
public final class StageDockView extends View {

    public interface Listener {
        void onDockItemSelected(int index, StageModels.DockItem item);
        void onDockItemActivated(int index, StageModels.DockItem item);
    }

    /** One low-priority worker bakes squircles so the UI thread never touches PackageManager drawables. */
    private static final ExecutorService ICON_BAKER = Executors.newSingleThreadExecutor(new ThreadFactory() {
        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
                    } catch (Throwable ignored) { }
                    r.run();
                }
            }, "stage-icon-baker");
            t.setDaemon(true);
            return t;
        }
    });

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private volatile int bakeGeneration = 0;

    private final UiScale ui;
    private final Listener listener;
    private final List<StageModels.DockItem> items = new ArrayList<StageModels.DockItem>();
    private final List<Bitmap> icons = new ArrayList<Bitmap>();
    /** uptimeMillis when each icon finished baking (0 = was cached, no fade-in). */
    private long[] appearAt = new long[0];
    private static final long APPEAR_MS = 260L;

    private int selectedIndex = 0;
    private boolean dockHasFocus = true;

    // Animated scroll offset in slot units (e.g. starts at +1 or -1 when stepping and eases to 0f)
    private float animSlotOffset = 0f;
    private ValueAnimator slideAnimator;

    private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint placeholderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint placeholderRim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF dstRect = new RectF();
    private final RectF ringRect = new RectF();
    private final RectF shadowRect = new RectF();

    /** Liquid Glass focus frame around the centre icon, tinted with the selected app's colour. */
    private final LiquidGlass.Painter focusGlass;
    /** Dimmer, untinted frame while focus is up in the stage. */
    private final LiquidGlass.Painter restGlass;
    private int frameTint = LiquidGlass.ICE;

    /** Selection "pop": 0..1 bump right after the wheel settles on a new app. */
    private float popT = 1f;
    private ValueAnimator popAnimator;

    public StageDockView(Context ctx, UiScale ui, Listener listener) {
        super(ctx);
        this.ui = ui;
        this.listener = listener;

        setFocusable(false); // StageActivity choreographs D-pad explicitly with zero Android focus leaks
        setClickable(true);

        shadowPaint.setStyle(Paint.Style.FILL);
        shadowPaint.setColor(0xFF000000);

        placeholderPaint.setStyle(Paint.Style.FILL);
        placeholderPaint.setColor(0x2EFFFFFF);
        placeholderRim.setStyle(Paint.Style.STROKE);
        placeholderRim.setStrokeWidth(ui.vPx(1f));
        placeholderRim.setColor(0x40FFFFFF);

        focusGlass = new LiquidGlass.Painter(LiquidGlass.TINTED, ui.unit, 0.5f, 0.2f);
        focusGlass.setTint(frameTint);
        restGlass = new LiquidGlass.Painter(LiquidGlass.SURFACE, ui.unit, 0.36f, 0.22f).shadow(false);

        labelPaint.setColor(Color.WHITE);
        labelPaint.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        labelPaint.setTextSize(ui.vPx(14.5f));
        labelPaint.setLetterSpacing(0.01f);
        labelPaint.setTextAlign(Paint.Align.CENTER);
        labelPaint.setShadowLayer(ui.vPx(6f), 0f, ui.vPx(2f), 0xBB000000);
    }

    public void setItems(List<StageModels.DockItem> newItems) {
        String prevId = getSelectedItem() != null ? getSelectedItem().id : null;
        items.clear();
        icons.clear();
        if (newItems != null) {
            items.addAll(newItems);
            for (StageModels.DockItem di : items) {
                icons.add(DockIconFactory.peekDockSquircle(di)); // cache hit or null (baked async below)
            }
        }
        appearAt = new long[items.size()];
        if (items.isEmpty()) {
            selectedIndex = 0;
        } else {
            int found = -1;
            if (prevId != null) {
                for (int i = 0; i < items.size(); i++) {
                    if (prevId.equals(items.get(i).id)) {
                        found = i;
                        break;
                    }
                }
            }
            if (found >= 0) {
                selectedIndex = found;
            } else if (selectedIndex >= items.size()) {
                selectedIndex = 0;
            }
        }
        scheduleMissingIcons();
        updateFrameTint();
        invalidate();
    }

    /** Picks the focus-frame tint from the selected app's icon colour (cache only, never renders). */
    private void updateFrameTint() {
        StageModels.DockItem cur = getSelectedItem();
        int accent = DockIconFactory.peekDockAccent(cur, LiquidGlass.ICE);
        int t = LiquidGlass.glassTint(accent);
        if (t != frameTint) {
            frameTint = t;
            focusGlass.setTint(t);
        }
    }

    private void startPop() {
        if (popAnimator != null) popAnimator.cancel();
        popAnimator = ValueAnimator.ofFloat(0f, 1f);
        popAnimator.setDuration(320L);
        popAnimator.setInterpolator(UiScale.SOFT_EASE);
        popAnimator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                popT = (Float) animation.getAnimatedValue();
                invalidate();
            }
        });
        popAnimator.start();
    }

    /** Bakes missing squircles off the UI thread, nearest-to-centre first, then swaps them in. */
    private void scheduleMissingIcons() {
        final int gen = ++bakeGeneration;
        final int n = items.size();
        if (n == 0) return;
        final Context appCtx = getContext().getApplicationContext();
        for (int d = 0; d <= n / 2; d++) {
            int[] rels = (d == 0) ? new int[] { 0 } : new int[] { d, -d };
            for (int rel : rels) {
                final int idx = ((selectedIndex + rel) % n + n) % n;
                if (d > 0 && rel < 0 && ((selectedIndex - d) % n + n) % n == ((selectedIndex + d) % n + n) % n) continue;
                if (icons.get(idx) != null) continue;
                final StageModels.DockItem item = items.get(idx);
                ICON_BAKER.execute(new Runnable() {
                    @Override
                    public void run() {
                        if (gen != bakeGeneration) return; // superseded by a newer setItems()
                        Bitmap baked = null;
                        try {
                            baked = DockIconFactory.getDockSquircle(appCtx, item);
                        } catch (Throwable ignored) { }
                        if (baked == null) return;
                        final Bitmap result = baked;
                        mainHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                if (gen != bakeGeneration) return;
                                if (idx < items.size() && items.get(idx) == item && idx < icons.size()) {
                                    icons.set(idx, result);
                                    if (idx < appearAt.length) appearAt[idx] = SystemClock.uptimeMillis();
                                    if (idx == selectedIndex) updateFrameTint();
                                    invalidate();
                                }
                            }
                        });
                    }
                });
            }
        }
    }

    public int getItemCount() {
        return items.size();
    }

    public int getSelectedIndex() {
        return selectedIndex;
    }

    public StageModels.DockItem getSelectedItem() {
        if (items.isEmpty() || selectedIndex < 0 || selectedIndex >= items.size()) return null;
        return items.get(selectedIndex);
    }

    public void setDockFocused(boolean focused) {
        if (this.dockHasFocus != focused) {
            this.dockHasFocus = focused;
            invalidate();
        }
    }

    public boolean isDockFocused() {
        return dockHasFocus;
    }

    public void selectIndex(int index, boolean notify) {
        if (items.isEmpty()) return;
        int n = items.size();
        int wrapped = ((index % n) + n) % n;
        this.selectedIndex = wrapped;
        this.animSlotOffset = 0f;
        updateFrameTint();
        invalidate();
        if (notify && listener != null) {
            listener.onDockItemSelected(selectedIndex, items.get(selectedIndex));
        }
    }

    /** Move carousel Left (-1) or Right (+1) with silky 175ms interpolation. */
    public void step(int delta) {
        if (items.isEmpty() || delta == 0) return;
        int n = items.size();
        selectedIndex = ((selectedIndex + delta) % n + n) % n;

        if (slideAnimator != null) {
            slideAnimator.cancel();
        }
        // Wheel spin: keep the visual position continuous (items keep rolling when keys repeat),
        // then let the wheel settle with the selected app at the front.
        float startOffset = Math.max(-2f, Math.min(2f, animSlotOffset + delta));
        slideAnimator = ValueAnimator.ofFloat(startOffset, 0f);
        slideAnimator.setDuration(Math.abs(startOffset) > 1.2f ? 300L : 240L);
        slideAnimator.setInterpolator(UiScale.EASE_OUT);
        slideAnimator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                animSlotOffset = (Float) animation.getAnimatedValue();
                invalidate();
            }
        });
        slideAnimator.start();
        updateFrameTint();
        startPop();

        if (listener != null) {
            listener.onDockItemSelected(selectedIndex, items.get(selectedIndex));
        }
    }

    public void activateCurrent() {
        StageModels.DockItem item = getSelectedItem();
        if (item != null && listener != null) {
            listener.onDockItemActivated(selectedIndex, item);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int n = items.size();
        if (n == 0) return;

        float cx = getWidth() * 0.5f;
        float iconCenterY = ui.vPx(55f); // Leaves room for the glass frame (y=3..107) + label at y=127

        float heroSize = ui.vPx(88f);
        float nearSize = ui.vPx(64f);
        float farSize = ui.vPx(54f);

        // Icons ride a wheel (a cylinder seen from the front): x = R sin(theta), the sides sink
        // and shrink as they turn away, and the selected app is always at the front.
        float wheelR = ui.vPx(WHEEL_RADIUS);
        float wheelDrop = ui.vPx(WHEEL_DROP);
        long now = SystemClock.uptimeMillis();
        boolean animating = false;

        // Selection pop: hero swells ~4% and settles (sin bump), frame glow brightens with it
        float bump = (float) Math.sin(Math.PI * Math.min(1f, popT));

        // Draw outer slots first, center slot last so hero always sits cleanly on top
        int[] drawOrder = DRAW_ORDER;

        for (int rel : drawOrder) {
            // If fewer than 5 items exist, avoid drawing duplicate wrap copies beyond available count
            if (n < 7 && Math.abs(rel) > (n - 1) / 2) continue;

            float pos = rel + animSlotOffset; // Continuous visual slot coordinate
            float absPos = Math.abs(pos);
            if (absPos > MAX_VISIBLE) continue;
            float theta = pos * WHEEL_STEP_RAD;
            float depth = (float) Math.cos(theta); // 1 at the front, smaller as it turns away

            int idx = ((selectedIndex + rel) % n + n) % n;
            Bitmap bmp = (idx < icons.size()) ? icons.get(idx) : null;
            if (bmp != null && bmp.isRecycled()) bmp = null;

            float slotX = cx + wheelR * (float) Math.sin(theta);
            float slotY = iconCenterY + wheelDrop * (1f - depth);
            float size = computeSize(absPos, heroSize, nearSize, farSize);
            float alphaF = computeAlpha(absPos);
            if (!dockHasFocus) alphaF *= 0.86f;

            // Fade + scale in once the icon finishes baking (no hard pop-in)
            float appear = 1f;
            long t0 = (idx < appearAt.length) ? appearAt[idx] : 0L;
            if (bmp != null && t0 > 0L) {
                float t = (now - t0) / (float) APPEAR_MS;
                if (t < 1f) {
                    appear = 1f - (1f - t) * (1f - t) * (1f - t);
                    animating = true;
                } else {
                    appearAt[idx] = 0L;
                }
            }

            float heroness = Math.max(0f, 1f - absPos / 0.65f); // 1 at the centre, 0 by 0.65 slots out
            if (heroness > 0f && dockHasFocus) size *= 1f + 0.045f * bump * heroness;
            float drawSize = size * (0.90f + 0.10f * appear);

            float half = drawSize * 0.5f;
            dstRect.set(slotX - half, slotY - half, slotX + half, slotY + half);

            // Liquid Glass focus frame around the centre slot (tinted glass card + specular rim + glow)
            if (heroness > 0f) {
                float ringPad = ui.vPx(7.5f);
                float sh = size * 0.5f;
                ringRect.set(slotX - sh - ringPad, slotY - sh - ringPad, slotX + sh + ringPad, slotY + sh + ringPad);
                float ringRadius = (size + ringPad * 2f) * 0.27f;
                if (dockHasFocus) {
                    focusGlass.draw(canvas, ringRect, ringRadius, heroness * (0.86f + 0.14f * bump));
                } else {
                    restGlass.draw(canvas, ringRect, ringRadius, heroness * 0.75f);
                }
            }

            // Soft contact shadow under the squircle: two stacked plates (no blur)
            float shadowR = drawSize * 0.26f;
            float sa = alphaF * appear;
            shadowRect.set(dstRect.left + drawSize * 0.04f, dstRect.top + drawSize * 0.10f,
                    dstRect.right - drawSize * 0.04f, dstRect.bottom + drawSize * 0.07f);
            shadowPaint.setAlpha(Math.round(46 * sa));
            canvas.drawRoundRect(shadowRect, shadowR, shadowR, shadowPaint);
            shadowRect.set(dstRect.left + drawSize * 0.01f, dstRect.top + drawSize * 0.04f,
                    dstRect.right - drawSize * 0.01f, dstRect.bottom + drawSize * 0.025f);
            shadowPaint.setAlpha(Math.round(52 * sa));
            canvas.drawRoundRect(shadowRect, shadowR, shadowR, shadowPaint);

            if (bmp != null) {
                bitmapPaint.setAlpha(Math.round(255 * alphaF * appear));
                canvas.drawBitmap(bmp, null, dstRect, bitmapPaint);
            } else {
                // Still baking: frosted glass squircle placeholder (never an empty gap in the carousel)
                placeholderPaint.setAlpha(Math.round(0x2E * alphaF));
                canvas.drawRoundRect(dstRect, shadowR, shadowR, placeholderPaint);
                placeholderRim.setAlpha(Math.round(0x40 * alphaF));
                canvas.drawRoundRect(dstRect, shadowR, shadowR, placeholderRim);
            }
        }

        // Crisp centered app label underneath the centre icon
        StageModels.DockItem current = items.get(selectedIndex);
        if (current != null && current.label != null) {
            float labelAlpha = Math.max(0.25f, 1f - Math.abs(animSlotOffset) * 0.85f);
            labelPaint.setAlpha(Math.round((dockHasFocus ? 255 : 200) * labelAlpha));
            canvas.drawText(current.label, cx, ui.vPx(127f), labelPaint);
        }
        if (animating) postInvalidateOnAnimation();
    }

    private static final int[] DRAW_ORDER = { -5, 5, -4, 4, -3, 3, -2, 2, -1, 1, 0 };

    /** Angle between neighbouring icons on the wheel, radius and how far the sides sink (virtual dp). */
    private static final float WHEEL_STEP_RAD = (float) Math.toRadians(23.0);
    private static final float WHEEL_RADIUS = 280f;
    private static final float WHEEL_DROP = 30f;
    private static final float MAX_VISIBLE = 3.25f;

    private static float computeSize(float absPos, float hero, float near, float far) {
        if (absPos <= 1f) {
            return hero + (near - hero) * absPos;
        } else if (absPos <= 2f) {
            return near + (far - near) * (absPos - 1f);
        } else {
            return far * Math.max(0.72f, 1f - (absPos - 2f) * 0.28f);
        }
    }

    private static float computeAlpha(float absPos) {
        if (absPos <= 1f) {
            return 1f - 0.08f * absPos; // 1.00 -> 0.92
        } else if (absPos <= 2f) {
            return 0.92f - 0.20f * (absPos - 1f); // 0.92 -> 0.72
        } else {
            return Math.max(0f, 0.72f * (1f - (absPos - 2f) / (MAX_VISIBLE - 2f)));
        }
    }
}
