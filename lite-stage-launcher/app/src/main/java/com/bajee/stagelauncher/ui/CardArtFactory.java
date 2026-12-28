package com.bajee.stagelauncher.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.util.LruCache;

import com.bajee.stagelauncher.R;
import com.bajee.stagelauncher.data.MaliBitmapLoader;

import java.util.Locale;

/**
 * Pre-baked card artwork for bento / cinema cards that have no image (or whose image is still
 * loading or failed): accent gradient + crisp vector glyph + the app's squircle. Never an empty box.
 *
 * Everything is baked once into a rounded ARGB bitmap (BitmapShader corners, zero clipPath) and
 * cached by key, so repeated bind() calls on dock moves cost a map lookup.
 */
final class CardArtFactory {

    private static final LruCache<String, Bitmap> CACHE = new LruCache<String, Bitmap>(5 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value.getByteCount();
        }
    };

    private CardArtFactory() {}

    static synchronized void clear() {
        CACHE.evictAll();
    }

    /** Picks a glyph from a card's action / package so placeholders say what the card does. */
    static int glyphFor(String actionUri, String pkg, String id, String title, String badge) {
        String a = actionUri != null ? actionUri : "";
        String t = title != null ? title.toLowerCase(Locale.US) : "";
        if (a.startsWith("media:prev")) return R.drawable.ic_prev;
        if (a.startsWith("media:next")) return R.drawable.ic_next;
        if (a.startsWith("media:play")) {
            boolean playing = "PLAYING".equalsIgnoreCase(badge) || t.contains("pause music")
                    || (t.contains("pause") && !t.contains("play"));
            return playing ? R.drawable.ic_pause : R.drawable.ic_play;
        }
        String token = (a + " " + (pkg != null ? pkg : "") + " " + (id != null ? id : "")).toLowerCase(Locale.US);
        if (token.contains("spotify") || token.contains("deezer") || token.contains("music")
                || token.startsWith("sp_")) return R.drawable.ic_music;
        if (token.contains("cast") || token.contains("eshare") || token.contains("live_tv")
                || token.contains("hdmi") || token.contains("input")) return R.drawable.ic_tv;
        if (token.contains("system:wifi")) return R.drawable.ic_wifi;
        if (token.contains("system:bluetooth")) return R.drawable.ic_bluetooth;
        if (token.contains("system:usb")) return R.drawable.ic_usb;
        if (token.contains("system:settings")) return R.drawable.ic_settings;
        return R.drawable.ic_play;
    }

    /** Opaque-looking accent colour, defaulting to slate. */
    static int solidAccent(int accent, int fallback) {
        return accent != 0 ? ((accent & 0x00FFFFFF) | 0xFF000000) : fallback;
    }

    /**
     * Large card placeholder: diagonal accent gradient, soft top-left light, glyph in a frosted
     * disc, and the app squircle top-right (only if already baked; never loads on the UI thread).
     */
    static synchronized Bitmap featureFallback(Context ctx, int w, int h, int rad, int accent,
                                               int glyphRes, String pkg, boolean bottomScrim) {
        if (w <= 0 || h <= 0) return null;
        Bitmap appIcon = DockIconFactory.peekAppSquircle(pkg);
        String key = "f|" + w + "x" + h + "|" + rad + "|" + accent + "|" + glyphRes + "|"
                + (appIcon != null ? pkg : "-") + "|" + bottomScrim;
        Bitmap hit = CACHE.get(key);
        if (hit != null && !hit.isRecycled()) return hit;

        Bitmap src = null;
        try {
            src = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(src);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG | Paint.FILTER_BITMAP_FLAG);
            int base = solidAccent(accent, 0xFF2A3550);
            int top = blend(base, 0xFFFFFFFF, 0.10f);
            int bot = blend(base, 0xFF0A0D14, 0.78f);
            p.setShader(new LinearGradient(0, 0, w * 0.6f, h, top, bot, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, p);

            p.setShader(new RadialGradient(w * 0.22f, h * 0.18f, Math.max(w, h) * 0.75f,
                    0x2EFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, p);
            p.setShader(null);

            float m = Math.min(w, h);
            float cx = w * 0.5f;
            float cy = h * (bottomScrim ? 0.40f : 0.5f);
            float discR = m * 0.20f;
            // Liquid Glass droplet disc: frosted body, chromatic bevel, diagonal specular rim
            p.setShader(new LinearGradient(0, cy - discR, 0, cy + discR,
                    new int[] { 0x40FFFFFF, 0x1AFFFFFF, 0x26D8EEFF }, new float[] { 0f, 0.5f, 1f }, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, discR, p);
            p.setShader(null);
            Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
            ring.setStyle(Paint.Style.STROKE);
            float sw = Math.max(1.5f, m * 0.007f);
            ring.setStrokeWidth(sw * 1.6f);
            ring.setShader(new LinearGradient(cx - discR, cy - discR, cx + discR, cy + discR,
                    new int[] { 0x4DC8F0FF, 0x0DFFFFFF, 0x1AE8B8FF, 0x3DFFD6F6 },
                    new float[] { 0f, 0.35f, 0.72f, 1f }, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, discR - sw * 1.8f, ring);
            ring.setStrokeWidth(sw);
            ring.setShader(new LinearGradient(cx - discR, cy - discR, cx + discR, cy + discR,
                    new int[] { 0xF2FFFFFF, 0x8FC8F0FF, 0x33FFFFFF, 0x70E0C8FF, 0xC2FFFFFF },
                    new float[] { 0f, 0.18f, 0.48f, 0.80f, 1f }, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, discR - sw * 0.5f, ring);
            drawGlyph(ctx, c, glyphRes, cx, cy, discR * 1.05f, 0xF0);

            if (appIcon != null) {
                float sz = m * 0.17f;
                float pad = m * 0.055f;
                RectF r = new RectF(w - pad - sz, pad, w - pad, pad + sz);
                Paint sh = new Paint(Paint.ANTI_ALIAS_FLAG);
                sh.setColor(0x55000000);
                float sr = sz * 0.24f;
                c.drawRoundRect(r.left, r.top + sz * 0.05f, r.right, r.bottom + sz * 0.06f, sr, sr, sh);
                c.drawBitmap(appIcon, null, r, p);
            }

            Bitmap baked = MaliBitmapLoader.bakeRoundedBitmap(src, w, h, rad, bottomScrim);
            if (baked != null) CACHE.put(key, baked);
            return baked;
        } catch (Throwable t) {
            return null;
        } finally {
            if (src != null && !src.isRecycled()) src.recycle();
        }
    }

    /** Small square/landscape thumb: accent gradient + big centred glyph (transport controls, playlists). */
    static synchronized Bitmap glyphThumb(Context ctx, int w, int h, int rad, int accent, int glyphRes) {
        if (w <= 0 || h <= 0) return null;
        String key = "g|" + w + "x" + h + "|" + rad + "|" + accent + "|" + glyphRes;
        Bitmap hit = CACHE.get(key);
        if (hit != null && !hit.isRecycled()) return hit;
        Bitmap src = null;
        try {
            src = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(src);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
            int base = solidAccent(accent, 0xFF2C364A);
            p.setShader(new LinearGradient(0, 0, w, h, blend(base, 0xFFFFFFFF, 0.12f),
                    blend(base, 0xFF07090E, 0.55f), Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, p);
            p.setShader(new LinearGradient(0, 0, 0, h * 0.5f, 0x22FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, p);
            p.setShader(null);
            drawGlyph(ctx, c, glyphRes, w * 0.5f, h * 0.5f, Math.min(w, h) * 0.30f, 0xFF);
            Bitmap baked = MaliBitmapLoader.bakeRoundedBitmap(src, w, h, rad, false);
            if (baked != null) CACHE.put(key, baked);
            return baked;
        } catch (Throwable t) {
            return null;
        } finally {
            if (src != null && !src.isRecycled()) src.recycle();
        }
    }

    /** Rounded bake of a live bitmap, cached per card id + source identity (no re-bake on every bind). */
    static synchronized Bitmap bakedLive(String id, Bitmap src, int w, int h, int rad, boolean scrim) {
        if (src == null || src.isRecycled()) return null;
        String key = "l|" + id + "|" + System.identityHashCode(src) + "|" + w + "x" + h + "|" + rad + "|" + scrim;
        Bitmap hit = CACHE.get(key);
        if (hit != null && !hit.isRecycled()) return hit;
        Bitmap b = MaliBitmapLoader.bakeRoundedBitmap(src, w, h, rad, scrim);
        if (b != null) CACHE.put(key, b);
        return b;
    }

    /** Real artwork (e.g. live MediaSession cover) darkened with a glyph on top: used for Play/Pause. */
    static synchronized Bitmap glyphOverArt(Context ctx, Bitmap art, int w, int h, int rad, int glyphRes) {
        if (art == null || art.isRecycled() || w <= 0 || h <= 0) return null;
        String key = "o|" + System.identityHashCode(art) + "|" + w + "x" + h + "|" + rad + "|" + glyphRes;
        Bitmap hit = CACHE.get(key);
        if (hit != null && !hit.isRecycled()) return hit;
        Bitmap baked = MaliBitmapLoader.bakeRoundedBitmap(art, w, h, rad, false);
        if (baked == null) return null;
        CACHE.put(key, baked);
        try {
            Canvas c = new Canvas(baked);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(0x66000000);
            c.drawRoundRect(new RectF(0, 0, w, h), rad, rad, p);
            drawGlyph(ctx, c, glyphRes, w * 0.5f, h * 0.5f, Math.min(w, h) * 0.30f, 0xFF);
        } catch (Throwable ignored) { }
        return baked;
    }

    private static void drawGlyph(Context ctx, Canvas c, int res, float cx, float cy, float halfSize, int alpha) {
        if (ctx == null || res == 0) return;
        try {
            Drawable d = ctx.getResources().getDrawable(res, null);
            if (d == null) return;
            d = d.mutate();
            d.setAlpha(alpha);
            d.setBounds(Math.round(cx - halfSize), Math.round(cy - halfSize),
                    Math.round(cx + halfSize), Math.round(cy + halfSize));
            d.draw(c);
        } catch (Throwable ignored) { }
    }

    /** Strips a leading unicode transport symbol ("\u23EE Previous Track" -> "Previous Track"). */
    static String stripLeadingSymbols(String s) {
        if (TextUtils.isEmpty(s)) return s;
        int i = 0;
        while (i < s.length()) {
            char ch = s.charAt(i);
            if (Character.isLetterOrDigit(ch)) break;
            i++;
        }
        return i > 0 && i < s.length() ? s.substring(i) : s;
    }

    private static int blend(int c1, int c2, float t) {
        float u = 1f - t;
        return Color.rgb(
                Math.round(Color.red(c1) * u + Color.red(c2) * t),
                Math.round(Color.green(c1) * u + Color.green(c2) * t),
                Math.round(Color.blue(c1) * u + Color.blue(c2) * t));
    }
}
