package com.bajee.stagelauncher.ui;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/**
 * Liquid Glass (dark, "Tinted") from James's kaa shell (src/gfx.rs draw_liquid_glass /
 * draw_glass_card), ported for the Mali-400:
 *
 *  - every gradient is built ONCE in unit space (0..1) and stretched onto the target rect with a
 *    reused local Matrix, so drawing at any size (even while animating) allocates nothing;
 *  - no clipPath, no RenderEffect, no blur: body = one gradient round rect, then a chromatic inner
 *    bevel, a black hairline and a diagonal specular rim (three strokes);
 *  - shaders are rebuilt only when the tint colour changes (focus moved to another app).
 */
public final class LiquidGlass {

    /** Panels, header pills, quick-action cluster, sheets: luminous top, deep smoked body. */
    public static final int SURFACE = 0;
    /** Neutral droplet card (tiles, chips): light frosted body + soft white rim. */
    public static final int CARD = 1;
    /** Active / focused: the app's accent colour through the glass + luminous rim + glow. */
    public static final int TINTED = 2;

    /** Thin gold accent kept from Lite Home (used sparingly next to the tinted glass). */
    public static final int GOLD = 0xFFF2C138;
    /** Neutral focus tint when there is no app colour: icy blue-white like kaa's focus glass. */
    public static final int ICE = 0xFF9FD4FF;

    private LiquidGlass() {}

    public static int argb(float a, int rgb) {
        int al = Math.round(Math.max(0f, Math.min(1f, a)) * 255f);
        return (al << 24) | (rgb & 0x00FFFFFF);
    }

    public static int lerp(int c1, int c2, float t) {
        float u = 1f - t;
        return Color.rgb(
                Math.round(Color.red(c1) * u + Color.red(c2) * t),
                Math.round(Color.green(c1) * u + Color.green(c2) * t),
                Math.round(Color.blue(c1) * u + Color.blue(c2) * t));
    }

    /**
     * Makes an accent colour usable as glass tint: keeps the hue, lifts very dark colours and
     * tames neon / near-white ones so white text on top always stays readable.
     */
    public static int glassTint(int accent) {
        if ((accent >>> 24) == 0) return ICE;
        float[] hsv = new float[3];
        Color.colorToHSV(accent | 0xFF000000, hsv);
        if (hsv[1] < 0.12f) {
            // grey / white / black icons: icy neutral glass
            return ICE;
        }
        hsv[1] = Math.min(0.85f, Math.max(0.45f, hsv[1]));
        hsv[2] = Math.min(0.95f, Math.max(0.62f, hsv[2]));
        return Color.HSVToColor(hsv);
    }

    // =========================================================================
    // Painter: draws one glass shape into any rect, zero allocation per draw
    // =========================================================================

    public static final class Painter {
        private final int mode;
        private final float unit;
        private final Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint body = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        private final Paint bevel = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint hair = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Matrix m = new Matrix();
        private final RectF tmp = new RectF();
        private LinearGradient bodyS;
        private LinearGradient bevelS;
        private LinearGradient rimS;

        private int tint = ICE;
        private final float dark;
        private final float topBand;
        private float bodyScale = 1f;
        private int solid = 0;
        private boolean withShadow;
        private boolean withGlow;
        private boolean built;

        /**
         * @param mode     SURFACE, CARD or TINTED
         * @param unit     UiScale.unit (virtual dp to px)
         * @param dark     body opacity 0.06..0.94 (kaa: 0.44 * tint + 0.30); higher = more readable
         * @param topBand  height fraction of the luminous top gradient (kaa uses 0.20; tall panels less)
         */
        public Painter(int mode, float unit, float dark, float topBand) {
            this.mode = mode;
            this.unit = unit;
            this.dark = Math.max(0.06f, Math.min(0.94f, dark));
            this.topBand = Math.max(0.02f, Math.min(0.40f, topBand));
            shadow.setStyle(Paint.Style.FILL);
            body.setStyle(Paint.Style.FILL);
            bevel.setStyle(Paint.Style.STROKE);
            hair.setStyle(Paint.Style.STROKE);
            rim.setStyle(Paint.Style.STROKE);
            glow.setStyle(Paint.Style.STROKE);
            bevel.setStrokeWidth(1.45f * unit);
            hair.setStrokeWidth(Math.max(1f, 0.5f * unit));
            hair.setColor(argb(0.26f, 0));
            rim.setStrokeWidth((mode == TINTED ? 1.25f : 0.9f) * unit);
            withShadow = mode == SURFACE;
            withGlow = mode == TINTED;
        }

        public Painter shadow(boolean on) {
            withShadow = on;
            return this;
        }

        public Painter glow(boolean on) {
            withGlow = on;
            return this;
        }

        /** Body opacity multiplier (0 = rim only, e.g. a focus frame over artwork). */
        public Painter bodyScale(float s) {
            bodyScale = Math.max(0f, Math.min(1f, s));
            built = false;
            return this;
        }

        /** Replaces the glass body with a solid colour (e.g. the white primary pill) keeping rim + glow. */
        public Painter solidFill(int color) {
            solid = color;
            built = false;
            return this;
        }

        public int getTint() {
            return tint;
        }

        /** Changes the accent colour (TINTED only). Rebuilds three shaders, only when it differs. */
        public void setTint(int t) {
            int nt = t | 0xFF000000;
            if (nt == tint && built) return;
            tint = nt;
            built = false;
        }

        private void build() {
            built = true;
            float bs = bodyScale;
            if (mode == SURFACE) {
                bodyS = new LinearGradient(0, 0, 0, 1,
                        new int[] {
                                argb(0.38f * bs, 0xE8F4FF),
                                argb(Math.min(0.95f, dark + 0.05f) * bs, 0x28324B),
                                argb(dark * bs, 0x141A2A),
                                argb(Math.min(0.96f, dark * 0.85f + 0.14f) * bs, 0x1E2842) },
                        new float[] { 0f, topBand, 0.66f, 1f }, Shader.TileMode.CLAMP);
                rimS = new LinearGradient(0.05f, 0, 0.95f, 1,
                        new int[] { argb(0.95f, 0xFFFFFF), argb(0.56f, 0xC8F0FF), argb(0.20f, 0xFFFFFF),
                                argb(0.44f, 0xE0C8FF), argb(0.76f, 0xFFFFFF) },
                        new float[] { 0f, 0.18f, 0.48f, 0.80f, 1f }, Shader.TileMode.CLAMP);
            } else if (mode == CARD) {
                bodyS = new LinearGradient(0, 0, 0, 1,
                        new int[] { argb(0.20f * bs, 0xFFFFFF), argb(0.10f * bs, 0xFFFFFF), argb(0.14f * bs, 0xD8EEFF) },
                        new float[] { 0f, 0.5f, 1f }, Shader.TileMode.CLAMP);
                rimS = new LinearGradient(0.05f, 0, 0.95f, 1,
                        new int[] { argb(0.54f, 0xFFFFFF), argb(0.16f, 0xFFFFFF), argb(0.36f, 0xE4D4FF) },
                        new float[] { 0f, 0.5f, 1f }, Shader.TileMode.CLAMP);
            } else {
                int top = lerp(tint, 0xFFFFFFFF, 0.22f);
                // deep base under the tint keeps white text readable on any vivid backdrop
                int deep = lerp(tint, 0xFF0A0E18, 0.62f);
                bodyS = new LinearGradient(0, 0, 0, 1,
                        new int[] { argb(0.50f * bs, top), argb(0.40f * bs, lerp(tint, 0xFF0A0E18, 0.25f)),
                                argb(0.46f * bs, deep) },
                        new float[] { 0f, 0.45f, 1f }, Shader.TileMode.CLAMP);
                rimS = new LinearGradient(0.05f, 0, 0.95f, 1,
                        new int[] { argb(0.95f, lerp(tint, 0xFFFFFFFF, 0.78f)), argb(0.82f, lerp(tint, 0xFFFFFFFF, 0.70f)),
                                argb(0.42f, tint), argb(0.66f, lerp(tint, 0xFFFFFFFF, 0.35f)) },
                        new float[] { 0f, 0.16f, 0.55f, 1f }, Shader.TileMode.CLAMP);
            }
            bevelS = new LinearGradient(0.12f, 0, 0.88f, 1,
                    new int[] { argb(0.30f, 0xC8F0FF), argb(0.05f, 0xFFFFFF), argb(0.10f, 0xE8B8FF), argb(0.24f, 0xFFD6F6) },
                    new float[] { 0f, 0.35f, 0.72f, 1f }, Shader.TileMode.CLAMP);
            if (solid != 0) {
                bodyS = null;
                body.setShader(null);
                body.setColor(solid);
            } else {
                body.setShader(bodyS);
            }
            bevel.setShader(bevelS);
            rim.setShader(rimS);
        }

        private void fit(Shader s, RectF r) {
            m.setScale(Math.max(1f, r.width()), Math.max(1f, r.height()));
            m.postTranslate(r.left, r.top);
            s.setLocalMatrix(m);
        }

        /** Draws the glass. {@code alpha} 0..1 fades the whole shape (focus transitions). */
        public void draw(Canvas c, RectF r, float radius, float alpha) {
            if (r.width() <= 1f || r.height() <= 1f || alpha <= 0.004f) return;
            if (!built) build();
            int a255 = Math.round(255f * Math.min(1f, alpha));
            float u = unit;

            if (withShadow) {
                // two soft offset plates instead of a blur: reads as a drop shadow on the backdrop
                shadow.setColor(argb(0.16f * alpha, 0));
                tmp.set(r.left - 1.5f * u, r.top + 1f * u, r.right + 1.5f * u, r.bottom + 7f * u);
                c.drawRoundRect(tmp, radius + 2f * u, radius + 2f * u, shadow);
                shadow.setColor(argb(0.18f * alpha, 0));
                tmp.set(r.left, r.top + 1.5f * u, r.right, r.bottom + 3.5f * u);
                c.drawRoundRect(tmp, radius, radius, shadow);
            }
            if (withGlow) {
                // luminous tint halo just outside the rim (two wide low-alpha strokes, no blur)
                float g1 = 2.2f * u;
                glow.setStrokeWidth(3.2f * u);
                glow.setColor(argb(0.30f * alpha, tint));
                tmp.set(r.left - g1, r.top - g1, r.right + g1, r.bottom + g1);
                c.drawRoundRect(tmp, radius + g1, radius + g1, glow);
                float g2 = 5f * u;
                glow.setStrokeWidth(4.4f * u);
                glow.setColor(argb(0.11f * alpha, tint));
                tmp.set(r.left - g2, r.top - g2, r.right + g2, r.bottom + g2);
                c.drawRoundRect(tmp, radius + g2, radius + g2, glow);
            }

            if (solid != 0) {
                body.setColor(solid);
                body.setAlpha(Math.round(Color.alpha(solid) * Math.min(1f, alpha)));
                c.drawRoundRect(r, radius, radius, body);
            } else if (bodyScale > 0f) {
                fit(bodyS, r);
                body.setAlpha(a255);
                c.drawRoundRect(r, radius, radius, body);
            }

            if (mode != CARD) {
                float in = 1.35f * u;
                tmp.set(r.left + in, r.top + in, r.right - in, r.bottom - in);
                fit(bevelS, tmp);
                bevel.setAlpha(a255);
                c.drawRoundRect(tmp, Math.max(1f, radius - in), Math.max(1f, radius - in), bevel);
            }

            hair.setAlpha(Math.round(0.26f * a255));
            c.drawRoundRect(r, radius, radius, hair);

            float ri = rim.getStrokeWidth() * 0.5f;
            tmp.set(r.left + ri, r.top + ri, r.right - ri, r.bottom - ri);
            fit(rimS, tmp);
            rim.setAlpha(a255);
            c.drawRoundRect(tmp, Math.max(1f, radius - ri), Math.max(1f, radius - ri), rim);
        }
    }

    // =========================================================================
    // Drawable wrapper for View backgrounds / focus overlays
    // =========================================================================

    public static final class GlassDrawable extends Drawable {
        private final Painter painter;
        private final float radius;
        private final RectF r = new RectF();
        private float inset;
        private int alpha = 255;

        public GlassDrawable(Painter painter, float radiusPx) {
            this.painter = painter;
            this.radius = radiusPx;
        }

        /** Shrinks the glass inside the bounds (room for an outer glow inside a clipped parent). */
        public GlassDrawable inset(float px) {
            inset = px;
            return this;
        }

        public Painter painter() {
            return painter;
        }

        public void setTint(int tint) {
            int before = painter.getTint();
            painter.setTint(tint);
            if (before != painter.getTint()) invalidateSelf();
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            r.set(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset);
            float rad = Math.min(radius, Math.min(r.width(), r.height()) * 0.5f);
            painter.draw(canvas, r, rad, alpha / 255f);
        }

        @Override
        public void setAlpha(int a) {
            alpha = a;
            invalidateSelf();
        }

        @Override
        public void setColorFilter(ColorFilter cf) { }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    // ----- factories --------------------------------------------------------------------------

    /** Glass panel / pill background. */
    public static GlassDrawable surface(UiScale ui, float radiusV, float dark, float topBand, boolean shadow) {
        return new GlassDrawable(new Painter(SURFACE, ui.unit, dark, topBand).shadow(shadow), ui.vPx(radiusV));
    }

    /** Neutral droplet card background. */
    public static GlassDrawable card(UiScale ui, float radiusV) {
        return new GlassDrawable(new Painter(CARD, ui.unit, 0.5f, 0.2f), ui.vPx(radiusV));
    }

    /** Tinted focus glass (filled). */
    public static GlassDrawable tinted(UiScale ui, float radiusV, int tint) {
        GlassDrawable d = new GlassDrawable(new Painter(TINTED, ui.unit, 0.5f, 0.2f), ui.vPx(radiusV));
        d.painter().setTint(tint);
        return d;
    }

    /** Neutral droplet rim only (hairline + soft white rim) for idle artwork cards. */
    public static GlassDrawable rim(UiScale ui, float radiusV) {
        return new GlassDrawable(new Painter(CARD, ui.unit, 0.5f, 0.2f).bodyScale(0f), ui.vPx(radiusV));
    }

    /** Solid pill (e.g. white "Open" pill) with a tinted luminous rim + glow when focused. */
    public static GlassDrawable solidPill(UiScale ui, float radiusV, int fill, int tint, boolean focused) {
        Painter p = new Painter(focused ? TINTED : CARD, ui.unit, 0.5f, 0.2f).solidFill(fill);
        if (!focused) p.glow(false);
        p.setTint(tint);
        return new GlassDrawable(p, ui.vPx(radiusV));
    }

    /** Focus frame over artwork: luminous tinted rim + glow + a faint tint wash, art stays visible. */
    public static GlassDrawable focusFrame(UiScale ui, float radiusV, int tint) {
        GlassDrawable d = new GlassDrawable(new Painter(TINTED, ui.unit, 0.5f, 0.2f).bodyScale(0.22f), ui.vPx(radiusV));
        d.painter().setTint(tint);
        return d;
    }
}
