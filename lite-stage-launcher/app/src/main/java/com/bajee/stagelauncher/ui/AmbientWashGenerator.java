package com.bajee.stagelauncher.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.util.LruCache;

import com.bajee.stagelauncher.model.StageModels;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/**
 * Video-style per-app colour wash (the vivid soft gradient behind the stage panel) plus the
 * cinema / ambient clock vignettes.
 *
 * Each wash is a 320x180 RGB_565 bitmap (115 KB) baked once per app on a background thread:
 * three big radial glows in the app's own colours (left, right, under the dock) over a deep
 * tinted base, darker towards the bottom so white dock labels stay readable, then a 4x4 Bayer
 * dither so the bilinear upscale to 1080p shows no banding. Known apps use a hand-tuned palette;
 * any other app derives 3 hues from its icon's accent colour.
 *
 * Mali-400 safe: no clipPath, no RenderEffect, bitmaps are never recycled here (an ImageView may
 * still show them), so evicting the cache on trim is always safe.
 */
public final class AmbientWashGenerator {

    public interface WashCallback {
        void onWash(String key, Bitmap bmp);
    }

    private static final int MESH_W = 320;
    private static final int MESH_H = 180;

    // 4x4 ordered Bayer matrix to eliminate 16-bit RGB_565 gradient banding on 43" 1080p panels
    private static final int[] BAYER_4X4 = {
             0,  8,  2, 10,
            12,  4, 14,  6,
             3, 11,  1,  9,
            15,  7, 13,  5
    };

    private static final LruCache<String, Bitmap> WASH_CACHE = new LruCache<String, Bitmap>(20);
    private static final LruCache<Long, Bitmap> MESH_CACHE = new LruCache<Long, Bitmap>(6);
    private static final Set<String> PENDING = new HashSet<String>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static ExecutorService worker;
    private static Bitmap sCinemaVignette;
    private static Bitmap sAmbientClockVignette;

    private AmbientWashGenerator() {}

    // =========================================================================
    // Palettes
    // =========================================================================

    /**
     * Hand-tuned 3-colour palettes {left glow, right glow, under-dock glow} for known apps,
     * matched to each brand and to the reference video (YouTube warm red into violet / magenta,
     * Spotify indigo into purple / pink, Disney+ deep teal, Netflix red into ember...).
     */
    private static int[] knownPalette(String id, String pkg) {
        String i = id != null ? id : "";
        String p = pkg != null ? pkg : "";
        if ("netflix".equals(i) || p.startsWith("com.netflix.")) return pal(0xD0202A, 0x7A1530, 0xE0602A);
        if ("tizentube".equals(i) || "io.gh.reisxd.tizentube.cobalt".equals(p))
            return pal(0xD82448, 0x7A2FD0, 0xE05228);
        if ("smarttube".equals(i) || "org.smarttube.stable".equals(p))
            return pal(0xC2452D, 0x7B3FD0, 0xC42A78);
        if ("youtube".equals(i) || p.startsWith("com.google.android.youtube"))
            return pal(0xD42432, 0x8A1A3A, 0xE04828);
        if ("spotify".equals(i) || p.startsWith("com.spotify.")) return pal(0x4F46A8, 0x9B3FD6, 0xD0408F);
        if ("prime".equals(i) || p.startsWith("com.amazon.amazonvideo")) return pal(0x1A8FE0, 0x0F4FA8, 0x13B5C8);
        if ("disney".equals(i) || p.startsWith("com.disney.")) return pal(0x0E8A8F, 0x1B3F9E, 0x0B7E8B);
        if ("vidbox".equals(i) || "com.vidbox.tv".equals(p)) return pal(0xE8731C, 0xB8321E, 0xF0A030);
        if ("moviebox".equals(i) || "com.community.mbox.tv".equals(p)) return pal(0x8A3FD0, 0xD0408A, 0x5A2FB0);
        if ("appletv".equals(i) || p.startsWith("com.apple.atve")) return pal(0x4A6FB0, 0x7A5AB8, 0x3A8AB0);
        if ("plex".equals(i) || p.startsWith("com.plexapp.")) return pal(0xE0A00E, 0xD06A12, 0xB8861A);
        if ("stremio".equals(i) || p.startsWith("com.stremio.")) return pal(0x7B4FE0, 0x4A2FB0, 0xA040C8);
        if ("eshare".equals(i) || p.startsWith("com.eshare.")) return pal(0xE8801E, 0x1E78C8, 0xD85A1E);
        if ("com.android.vending".equals(p)) return pal(0x19A974, 0x2D6FE0, 0x138A9E);
        if ("settings".equals(i)) return pal(0x3D5A8A, 0x5A4A9A, 0x2A6A8A);
        if ("system_hub".equals(i)) return pal(0x2FB36A, 0xD0306A, 0x2AA8C8);
        if ("all_apps".equals(i)) return pal(0x3A5AC8, 0x7A4AC8, 0x2A8AB0);
        if ("classic_home".equals(i) || "com.bajee.tvlauncher".equals(p)) return pal(0xC89A2A, 0x8A4A1A, 0x4A3A9A);
        if (p.startsWith("com.google.android.apps.youtube.music") || p.startsWith("com.google.android.youtube.tvmusic"))
            return pal(0xC8283A, 0x6A2AA8, 0xD04A2A);
        if ("com.android.chrome".equals(p)) return pal(0x2D7FE0, 0x1FA05A, 0xD0A020);
        if ("deezer.android.tv".equals(p) || "deezer.android.app".equals(p)) return pal(0xA23FD8, 0xD8408A, 0x4A3FC8);
        if ("com.afmobi.boomplayer".equals(p)) return pal(0x2A8AE0, 0x16B8B8, 0x6A3FD0);
        if ("com.audiomack".equals(p)) return pal(0xF08A1E, 0xD04A1E, 0xE8B030);
        if (p.startsWith("com.zeasn.") || "zeasn.open.technical.tv.store".equals(p)) return pal(0x8A3FD0, 0x3A5AC8, 0xC0409A);
        return null;
    }

    private static int[] pal(int a, int b, int c) {
        return new int[] { 0xFF000000 | a, 0xFF000000 | b, 0xFF000000 | c };
    }

    /**
     * 3 wash colours for a dock item. May read the app icon the first time
     * (DockIconFactory.getAppAccentColor): call off the UI thread.
     */
    public static int[] paletteFor(Context ctx, StageModels.DockItem item) {
        if (item == null) return pal(0x3A5AC8, 0x7A4AC8, 0x2A8AB0);
        int[] known = knownPalette(item.id, item.packageName);
        if (known != null) return known;
        int accent = item.primaryTint;
        if (ctx != null && item.packageName != null && !item.packageName.isEmpty()) {
            try {
                accent = DockIconFactory.getAppAccentColor(ctx, item.packageName, item.primaryTint);
            } catch (Throwable ignored) { }
        }
        return derivePalette(accent, item.packageName);
    }

    /** Icon accent -> left glow, a neighbour hue (+38 deg) on the right, a counter hue (-28 deg) under the dock. */
    static int[] derivePalette(int accent, String seed) {
        float[] hsv = new float[3];
        Color.colorToHSV(accent | 0xFF000000, hsv);
        if (hsv[1] < 0.20f || hsv[2] < 0.12f) {
            // White / grey / black icon: no usable hue. A cool blue-violet reads well, never muddy grey.
            int h = seed != null ? ((seed.hashCode() & 0x7FFFFFFF) % 3) : 0;
            if (h == 0) return pal(0x3F5F9A, 0x6A4FA8, 0x2F7F9F);
            if (h == 1) return pal(0x3A6AB0, 0x2F8F9A, 0x5A4AA8);
            return pal(0x5A4AA8, 0x3A5AC8, 0x8A4A9A);
        }
        float hue = hsv[0];
        float sat = Math.max(0.60f, Math.min(0.88f, hsv[1]));
        int a = Color.HSVToColor(new float[] { hue, sat, 0.78f });
        int b = Color.HSVToColor(new float[] { (hue + 38f) % 360f, Math.min(0.90f, sat + 0.05f), 0.68f });
        int c = Color.HSVToColor(new float[] { (hue + 332f) % 360f, sat, 0.72f });
        return new int[] { a, b, c };
    }

    // =========================================================================
    // Per-app wash (async, cached)
    // =========================================================================

    /** Cache key: id + tint so a re-sampled icon colour re-bakes. */
    public static String washKey(StageModels.DockItem item) {
        if (item == null) return "w:none";
        return "w:" + item.id + ":" + Integer.toHexString(item.primaryTint);
    }

    /** Cache-only lookup, safe on the UI thread. */
    public static synchronized Bitmap peekWash(String key) {
        Bitmap b = WASH_CACHE.get(key);
        return (b != null && !b.isRecycled()) ? b : null;
    }

    /** Bakes the item's wash on a background thread (no-op if cached or in flight); cb on the main thread. */
    public static void requestWash(final Context ctx, final StageModels.DockItem item, final WashCallback cb) {
        if (item == null) return;
        final String key = washKey(item);
        Bitmap hit = peekWash(key);
        if (hit != null) {
            if (cb != null) cb.onWash(key, hit);
            return;
        }
        synchronized (AmbientWashGenerator.class) {
            if (PENDING.contains(key)) {
                if (cb == null) return;
            } else {
                PENDING.add(key);
            }
        }
        final Context app = ctx != null ? ctx.getApplicationContext() : null;
        try {
            worker().execute(new Runnable() {
                @Override
                public void run() {
                    Bitmap out = peekWash(key);
                    if (out == null) {
                        try {
                            int[] p = paletteFor(app, item);
                            out = renderWash(p[0], p[1], p[2]);
                        } catch (Throwable ignored) {
                            out = null;
                        }
                    }
                    synchronized (AmbientWashGenerator.class) {
                        PENDING.remove(key);
                        if (out != null) WASH_CACHE.put(key, out);
                    }
                    final Bitmap fin = out;
                    if (fin != null && cb != null) {
                        MAIN.post(new Runnable() {
                            @Override
                            public void run() {
                                try { cb.onWash(key, fin); } catch (Throwable ignored) { }
                            }
                        });
                    }
                }
            });
        } catch (Throwable t) {
            synchronized (AmbientWashGenerator.class) {
                PENDING.remove(key);
            }
        }
    }

    /** Pre-bakes the washes around the selected dock index so moving along the dock never waits. */
    public static void prebakeAround(Context ctx, List<StageModels.DockItem> items, int center, int radius) {
        if (items == null || items.isEmpty()) return;
        int n = items.size();
        for (int d = 1; d <= radius; d++) {
            for (int s = -1; s <= 1; s += 2) {
                int i = center + s * d;
                if (i >= 0 && i < n) requestWash(ctx, items.get(i), null);
            }
        }
    }

    /** Drops cached washes (on-screen ones stay alive through their ImageViews). */
    public static synchronized void trimCache() {
        WASH_CACHE.evictAll();
        MESH_CACHE.evictAll();
    }

    private static synchronized ExecutorService worker() {
        if (worker == null) {
            worker = Executors.newSingleThreadExecutor(new ThreadFactory() {
                @Override
                public Thread newThread(final Runnable r) {
                    Thread t = new Thread(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
                            } catch (Throwable ignored) { }
                            r.run();
                        }
                    }, "stage-wash");
                    t.setDaemon(true);
                    return t;
                }
            });
        }
        return worker;
    }

    // =========================================================================
    // Rendering
    // =========================================================================

    /** Clamp a glow colour into the "saturated, not neon, never grey" band. */
    private static int vivid(int c) {
        float[] hsv = new float[3];
        Color.colorToHSV(c | 0xFF000000, hsv);
        hsv[1] = Math.max(0.55f, Math.min(0.92f, hsv[1]));
        float vMax = (hsv[0] > 36f && hsv[0] < 72f) ? 0.78f : 0.82f; // yellows glare first
        hsv[2] = Math.max(0.58f, Math.min(vMax, hsv[2]));
        return Color.HSVToColor(hsv);
    }

    /** Same hue, deep value: the base under the glows (keeps the centre rich instead of black or grey). */
    private static int deep(int c, float value) {
        float[] hsv = new float[3];
        Color.colorToHSV(c | 0xFF000000, hsv);
        hsv[1] = Math.max(0.45f, Math.min(0.80f, hsv[1]));
        hsv[2] = value;
        return Color.HSVToColor(hsv);
    }

    private static int withAlpha(int rgb, int a) {
        return (a << 24) | (rgb & 0x00FFFFFF);
    }

    private static void glow(Canvas c, Paint p, float cx, float cy, float r, int color, int a0, int aMid, float midStop) {
        p.setShader(new RadialGradient(cx, cy, r,
                new int[] { withAlpha(color, a0), withAlpha(color, aMid), withAlpha(color, 0) },
                new float[] { 0f, midStop, 1f }, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, MESH_W, MESH_H, p);
    }

    /** Bakes one 320x180 RGB_565 wash: left glow A, right glow B, under-dock glow C. Background thread. */
    public static Bitmap renderWash(int colorA, int colorB, int colorC) {
        int a = vivid(colorA), b = vivid(colorB), cc = vivid(colorC);
        Bitmap scratch = Bitmap.createBitmap(MESH_W, MESH_H, Bitmap.Config.ARGB_8888);
        try {
            Canvas c = new Canvas(scratch);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);

            // Deep tinted base: B at the top, A through the middle, C almost black at the bottom
            p.setShader(new LinearGradient(0, 0, 0, MESH_H,
                    new int[] { deep(b, 0.20f), deep(a, 0.13f), deep(cc, 0.07f) },
                    new float[] { 0f, 0.5f, 1f }, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, MESH_W, MESH_H, p);

            glow(c, p, MESH_W * 0.04f, MESH_H * 0.40f, MESH_W * 0.80f, a, 0xF2, 0x8C, 0.45f);
            glow(c, p, MESH_W * 0.97f, MESH_H * 0.66f, MESH_W * 0.74f, b, 0xEA, 0x80, 0.50f);
            glow(c, p, MESH_W * 0.52f, MESH_H * 1.06f, MESH_W * 0.58f, cc, 0xC8, 0x5C, 0.50f);
            // Soft halo along the top edge (behind the header pills)
            p.setShader(new RadialGradient(MESH_W * 0.56f, -MESH_H * 0.12f, MESH_W * 0.62f,
                    withAlpha(b, 0x6A), withAlpha(b, 0), Shader.TileMode.CLAMP));
            c.drawRect(0, 0, MESH_W, MESH_H, p);

            // Legibility: a touch darker at the very top, clearly darker at the bottom (dock labels)
            p.setShader(new LinearGradient(0, 0, 0, MESH_H,
                    new int[] { 0x38000000, 0x00000000, 0x0D000000, 0x7A000000 },
                    new float[] { 0f, 0.28f, 0.60f, 1f }, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, MESH_W, MESH_H, p);

            return packDithered565(scratch);
        } finally {
            scratch.recycle();
        }
    }

    /** Legacy 2-tint wash (derives the third colour). Prefer {@link #requestWash}. */
    public static synchronized Bitmap getWashBitmap(int primaryArgb, int secondaryArgb) {
        long key = (((long) primaryArgb) << 32) | (secondaryArgb & 0xFFFFFFFFL);
        Bitmap cached = MESH_CACHE.get(key);
        if (cached != null && !cached.isRecycled()) {
            return cached;
        }
        float[] hsv = new float[3];
        Color.colorToHSV(primaryArgb | 0xFF000000, hsv);
        int third = Color.HSVToColor(new float[] { (hsv[0] + 332f) % 360f, Math.max(0.6f, hsv[1]), 0.72f });
        Bitmap out = renderWash(primaryArgb, secondaryArgb, third);
        MESH_CACHE.put(key, out);
        return out;
    }

    /**
     * Single static 320x180 ARGB_8888 vignette overlay for Mode B (Full-Bleed Cinema Hero).
     * Gives crisp contrast for left-side movie title/synopsis and bottom 6-card shelf + dock
     * while letting the right/upper-center 1080p hero artwork shine vividly.
     */
    public static synchronized Bitmap getCinemaVignette() {
        if (sCinemaVignette != null && !sCinemaVignette.isRecycled()) {
            return sCinemaVignette;
        }
        Bitmap bmp = Bitmap.createBitmap(MESH_W, MESH_H, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);

        // Left-to-right theatrical text scrim
        LinearGradient leftScrim = new LinearGradient(
                0, 0, MESH_W * 0.68f, 0,
                new int[] { 0xCC06080D, 0x9406080D, 0x3806080D, 0x0006080D },
                new float[] { 0f, 0.38f, 0.72f, 1f },
                Shader.TileMode.CLAMP);
        p.setShader(leftScrim);
        c.drawRect(0, 0, MESH_W, MESH_H, p);

        // Bottom-to-top shelf & dock anchor scrim
        LinearGradient bottomScrim = new LinearGradient(
                0, MESH_H * 0.44f, 0, MESH_H,
                new int[] { 0x0006080D, 0x6E06080D, 0xCC06080D, 0xEE06080D },
                new float[] { 0f, 0.45f, 0.78f, 1f },
                Shader.TileMode.CLAMP);
        p.setShader(bottomScrim);
        c.drawRect(0, 0, MESH_W, MESH_H, p);

        // Top-right subtle clock legibility feather
        RadialGradient clockFeather = new RadialGradient(
                MESH_W * 0.94f, MESH_H * 0.08f, MESH_W * 0.25f,
                new int[] { 0x6606080D, 0x0006080D },
                new float[] { 0f, 1f },
                Shader.TileMode.CLAMP);
        p.setShader(clockFeather);
        c.drawRect(0, 0, MESH_W, MESH_H, p);

        sCinemaVignette = bmp;
        return bmp;
    }

    /** Subtle bottom-left scrim for Mode 0 (Fullscreen Ambient Aerial Clock) so 20:19 + Kutus always pop. */
    public static synchronized Bitmap getAmbientClockVignette() {
        if (sAmbientClockVignette != null && !sAmbientClockVignette.isRecycled()) {
            return sAmbientClockVignette;
        }
        Bitmap bmp = Bitmap.createBitmap(MESH_W, MESH_H, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);

        RadialGradient bl = new RadialGradient(
                MESH_W * 0.14f, MESH_H * 0.88f, MESH_W * 0.55f,
                new int[] { 0x8A05070C, 0x3805070C, 0x0005070C },
                new float[] { 0f, 0.58f, 1f },
                Shader.TileMode.CLAMP);
        p.setShader(bl);
        c.drawRect(0, 0, MESH_W, MESH_H, p);

        sAmbientClockVignette = bmp;
        return bmp;
    }

    private static Bitmap packDithered565(Bitmap src8888) {
        int w = src8888.getWidth();
        int h = src8888.getHeight();
        int[] px = new int[w * h];
        src8888.getPixels(px, 0, w, 0, 0, w, h);

        for (int y = 0; y < h; y++) {
            int rowOff = y * w;
            int bRow = (y & 3) << 2;
            for (int x = 0; x < w; x++) {
                int c = px[rowOff + x];
                int d = BAYER_4X4[bRow + (x & 3)] - 7; // -7..+8
                int r = clampByte(((c >> 16) & 0xFF) + (d >> 1));
                int g = clampByte(((c >> 8) & 0xFF) + (d >> 2));
                int b = clampByte((c & 0xFF) + (d >> 1));
                px[rowOff + x] = Color.rgb(r, g, b);
            }
        }
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565);
        out.setPixels(px, 0, w, 0, 0, w, h);
        return out;
    }

    private static int clampByte(int v) {
        return v < 0 ? 0 : (v > 255 ? 255 : v);
    }
}
