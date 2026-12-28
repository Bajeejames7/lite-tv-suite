package com.bajee.stagelauncher.ui;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.util.DisplayMetrics;
import android.util.LruCache;

import com.bajee.stagelauncher.model.StageModels;

import java.util.Locale;

/**
 * Bespoke High-Craft Squircle Dock Icon & Wide App Banner Factory.
 *
 * Pre-bakes 192x192 24%-radius squircle bitmaps matching @scubchris's tvOS-inspired dock
 * (Netflix porcelain + red wordmark, YouTube white + red play badge, Spotify green waves,
 * Prime Video sky-blue smile, Disney+ deep teal aurora, Vidbox TV crimson-gold cinema emblem,
 * MovieBox royal-purple gold reel, Apple TV charcoal, Activity Rings 3-color glowing rings,
 * All Your Apps 3x3 frosted grid, Classic Lite Home gold house, plus harmonized squircle
 * wrapping for every other installed app).
 *
 * Zero canvas.clipPath() on scrolling views: every corner is pre-baked once into cached Bitmaps.
 */
public final class DockIconFactory {

    /** Logical drawing grid: every hand-made brand icon is authored on a 192 x 192 canvas. */
    private static final int ICON_SIZE = 192;
    private static final float SQUIRCLE_RADIUS = 46f; // 24% of 192px

    private static final LruCache<String, Bitmap> SQUIRCLE_CACHE = new LruCache<String, Bitmap>(72);
    private static final LruCache<String, Bitmap> BANNER_CACHE = new LruCache<String, Bitmap>(36);
    private static final LruCache<String, Integer> ACCENT_CACHE = new LruCache<String, Integer>(96);

    /** Output pixel size of the baked squircle (>= 192, grows on 4K panels so the hero slot stays razor sharp). */
    private static int sOutSize = 0;

    private DockIconFactory() {}

    private static int outSize(Context ctx) {
        if (sOutSize > 0) return sOutSize;
        int s = ICON_SIZE;
        try {
            DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
            int w = Math.max(dm.widthPixels, dm.heightPixels);
            int h = Math.min(dm.widthPixels, dm.heightPixels);
            float unit = Math.min(w / 1280f, h / 720f);
            // Hero slot is 88 virtual px; bake ~1.25x larger so the 1.0 -> focus scale never upsamples.
            s = Math.max(ICON_SIZE, Math.min(384, Math.round(88f * unit * 1.25f)));
        } catch (Throwable ignored) { }
        sOutSize = s;
        return s;
    }

    private static String dockKey(StageModels.DockItem item) {
        return item.id + "|" + (item.packageName != null ? item.packageName : "");
    }

    public static synchronized Bitmap getDockSquircle(Context ctx, StageModels.DockItem item) {
        if (item == null) return null;
        String key = dockKey(item);
        Bitmap cached = SQUIRCLE_CACHE.get(key);
        if (cached != null && !cached.isRecycled()) {
            return cached;
        }
        Bitmap bmp = renderSquircle(ctx, item.id, item.label, item.packageName);
        SQUIRCLE_CACHE.put(key, bmp);
        if (item.packageName != null && !item.packageName.isEmpty()
                && SQUIRCLE_CACHE.get("pkg|" + item.packageName) == null) {
            SQUIRCLE_CACHE.put("pkg|" + item.packageName, bmp);
        }
        return bmp;
    }

    /** Cache-only lookup (never renders): safe to call from onDraw / bind paths on the UI thread. */
    public static synchronized Bitmap peekDockSquircle(StageModels.DockItem item) {
        if (item == null) return null;
        Bitmap b = SQUIRCLE_CACHE.get(dockKey(item));
        return (b != null && !b.isRecycled()) ? b : null;
    }

    /** Cache-only lookup of an app squircle by package (never renders). */
    public static synchronized Bitmap peekAppSquircle(String packageName) {
        if (packageName == null || packageName.isEmpty()) return null;
        Bitmap b = SQUIRCLE_CACHE.get("pkg|" + packageName);
        return (b != null && !b.isRecycled()) ? b : null;
    }

    public static synchronized Bitmap getAppSquircle(Context ctx, String packageName, String label) {
        String key = "pkg|" + (packageName != null ? packageName : label);
        Bitmap cached = SQUIRCLE_CACHE.get(key);
        if (cached != null && !cached.isRecycled()) {
            return cached;
        }
        Bitmap bmp = renderSquircle(ctx, packageName != null ? packageName : "", label, packageName);
        SQUIRCLE_CACHE.put(key, bmp);
        return bmp;
    }

    /**
     * Vibrant accent colour of an app's real icon (for focus colour washes / card tints).
     * Cached; loads the icon once. Call off the UI thread when the package is not cached yet.
     */
    public static int getAppAccentColor(Context ctx, String packageName, int fallback) {
        if (ctx == null || packageName == null || packageName.isEmpty()) return fallback;
        synchronized (DockIconFactory.class) {
            Integer hit = ACCENT_CACHE.get(packageName);
            if (hit != null) return hit;
        }
        int color = fallback;
        try {
            Drawable d = loadHiResIcon(ctx, packageName);
            if (d != null) {
                Bitmap probe = Bitmap.createBitmap(PROBE, PROBE, Bitmap.Config.ARGB_8888);
                Canvas pc = new Canvas(probe);
                drawIconFullBleed(pc, d, PROBE);
                color = vibrantColor(probe, fallback);
                probe.recycle();
            }
        } catch (Throwable ignored) { }
        synchronized (DockIconFactory.class) {
            ACCENT_CACHE.put(packageName, color);
        }
        return color;
    }

    /**
     * Renders a crisp pre-baked rounded 16:9 wide banner bitmap (widthPx x heightPx, radiusPx)
     * for "All Your Apps" Bento tiles and the Categorized All Apps Drawer.
     */
    public static synchronized Bitmap getWideAppBanner(Context ctx, String packageName, String label,
                                                       int widthPx, int heightPx, int radiusPx) {
        String key = (packageName != null ? packageName : label) + "@" + widthPx + "x" + heightPx;
        Bitmap cached = BANNER_CACHE.get(key);
        if (cached != null && !cached.isRecycled()) {
            return cached;
        }
        Bitmap raw = buildRawWideBanner(ctx, packageName, label, widthPx, heightPx);
        Bitmap baked = bakeRoundedExact(raw, widthPx, heightPx, radiusPx);
        if (baked != raw) {
            raw.recycle();
        }
        BANNER_CACHE.put(key, baked);
        return baked;
    }

    /** Cache-only lookup of a wide banner (never renders). */
    public static synchronized Bitmap peekWideAppBanner(String packageName, String label, int widthPx, int heightPx) {
        String key = (packageName != null ? packageName : label) + "@" + widthPx + "x" + heightPx;
        Bitmap b = BANNER_CACHE.get(key);
        return (b != null && !b.isRecycled()) ? b : null;
    }

    public static synchronized void clearCache() {
        SQUIRCLE_CACHE.evictAll();
        BANNER_CACHE.evictAll();
        CardArtFactory.clear();
    }

    private static Bitmap renderSquircle(Context ctx, String id, String label, String pkg) {
        String token = ((id != null ? id : "") + " " + (pkg != null ? pkg : "") + " " + (label != null ? label : ""))
                .toLowerCase(Locale.US);

        final int out = outSize(ctx);
        final float k = out / (float) ICON_SIZE;
        Bitmap raw = Bitmap.createBitmap(out, out, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(raw);
        c.scale(k, k); // author in 192 logical units, rasterize at full output resolution
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
        boolean ytFamilyOther = token.contains("music") || token.contains("kids");

        if (id != null && id.equals("system_hub") || token.contains("tv health") || token.contains("activity_rings")) {
            drawActivityRingsIcon(c, p);
        } else if (id != null && id.equals("all_apps") || token.contains("all your apps")) {
            drawAllAppsGridIcon(c, p);
        } else if (id != null && id.equals("settings")) {
            drawSettingsGearIcon(ctx, c, p);
        } else if ((id != null && id.equals("classic_home")) || "com.bajee.tvlauncher".equals(pkg)) {
            drawClassicHomeIcon(c, p);
        } else if (token.contains("netflix")) {
            drawNetflixIcon(c, p);
        } else if ((token.contains("smarttube") || token.contains("youtube")) && !ytFamilyOther) {
            drawYouTubeIcon(c, p);
        } else if (token.contains("spotify")) {
            drawSpotifyIcon(c, p);
        } else if (token.contains("amazonvideo") || token.contains("prime video") || token.contains("prime_video")) {
            drawPrimeVideoIcon(c, p);
        } else if (token.contains("disney")) {
            drawDisneyPlusIcon(c, p);
        } else if (token.contains("vidbox")) {
            drawVidboxIcon(c, p);
        } else if (token.contains("mbox") || token.contains("moviebox")) {
            drawMovieBoxIcon(c, p);
        } else if (token.contains("appletv") || token.contains("apple tv")) {
            drawAppleTvIcon(c, p);
        } else if (token.contains("stremio")) {
            drawStremioIcon(c, p);
        } else if (token.contains("plex")) {
            drawPlexIcon(c, p);
        } else if (token.contains("eshare") || token.contains("icast") || token.contains("live_tv") || token.contains("orange")) {
            drawLiveCastIcon(c, p, label);
        } else {
            drawGenericInstalledAppIcon(ctx, c, p, pkg, label);
        }

        // Bake clean anti-aliased squircle mask using BitmapShader (zero runtime clipPath!)
        Bitmap outBmp = Bitmap.createBitmap(out, out, Bitmap.Config.ARGB_8888);
        Canvas oc = new Canvas(outBmp);
        Paint sp = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        sp.setShader(new BitmapShader(raw, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        float rad = SQUIRCLE_RADIUS * k;
        RectF rect = new RectF(0f, 0f, out, out);
        oc.drawRoundRect(rect, rad, rad, sp);

        // Soft top glass sheen + crisp hairline rim (tvOS tile finish)
        Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG);
        sheen.setShader(new LinearGradient(0, 0, 0, out * 0.5f, 0x16FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
        oc.drawRoundRect(rect, rad, rad, sheen);

        Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
        border.setStyle(Paint.Style.STROKE);
        border.setStrokeWidth(1.6f * k);
        border.setColor(0x26FFFFFF);
        float in = 0.8f * k;
        RectF inset = new RectF(in, in, out - in, out - in);
        oc.drawRoundRect(inset, rad - in, rad - in, border);

        raw.recycle();
        return outBmp;
    }

    /** Frame 05: Sleek obsidian squircle with concentric glowing Crimson / Neon-Lime / Cyan Activity Rings. */
    private static void drawActivityRingsIcon(Canvas c, Paint p) {
        p.setShader(new LinearGradient(0, 0, 0, ICON_SIZE, 0xFF171A22, 0xFF0D0F14, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, ICON_SIZE, ICON_SIZE, p);
        p.setShader(null);

        float cx = ICON_SIZE * 0.5f;
        float cy = ICON_SIZE * 0.5f;
        float stroke = 15.5f;

        drawSingleActivityRing(c, cx, cy, 64f, stroke, 0x38FA114F, 0xFFFA114F, 305f);
        drawSingleActivityRing(c, cx, cy, 45f, stroke, 0x389BFF00, 0xFFA4FF00, 265f);
        drawSingleActivityRing(c, cx, cy, 26f, stroke, 0x3800F5EA, 0xFF00F5EA, 230f);
    }

    private static void drawSingleActivityRing(Canvas c, float cx, float cy, float radius,
                                               float stroke, int trackColor, int progressColor, float sweepDeg) {
        Paint rp = new Paint(Paint.ANTI_ALIAS_FLAG);
        rp.setStyle(Paint.Style.STROKE);
        rp.setStrokeWidth(stroke);
        rp.setStrokeCap(Paint.Cap.ROUND);
        RectF oval = new RectF(cx - radius, cy - radius, cx + radius, cy + radius);

        rp.setColor(trackColor);
        c.drawOval(oval, rp);

        rp.setColor(progressColor);
        c.drawArc(oval, -90f, sweepDeg, false, rp);
    }

    /** Frame 06: Slate frosted squircle with 3x3 crisp white rounded mini-squares. */
    private static void drawAllAppsGridIcon(Canvas c, Paint p) {
        p.setShader(new LinearGradient(0, 0, ICON_SIZE, ICON_SIZE, 0xFF343A46, 0xFF232732, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, ICON_SIZE, ICON_SIZE, p);
        p.setShader(null);

        p.setColor(0xF2FFFFFF);
        float cell = 20f;
        float gap = 10f;
        float total = cell * 3f + gap * 2f;
        float start = (ICON_SIZE - total) * 0.5f;
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 3; col++) {
                float l = start + col * (cell + gap);
                float t = start + row * (cell + gap);
                c.drawRoundRect(new RectF(l, t, l + cell, t + cell), 5.5f, 5.5f, p);
            }
        }
    }

    /** TV Settings dock: brushed graphite squircle with a crisp white vector gear (ic_settings). */
    private static void drawSettingsGearIcon(Context ctx, Canvas c, Paint p) {
        p.setShader(new LinearGradient(0, 0, 0, ICON_SIZE, 0xFF8E96A3, 0xFF4B525E, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, ICON_SIZE, ICON_SIZE, p);
        p.setShader(null);
        try {
            Drawable gear = ctx.getResources().getDrawable(com.bajee.stagelauncher.R.drawable.ic_settings, null);
            if (gear != null) {
                gear = gear.mutate();
                gear.setBounds(34, 34, ICON_SIZE - 34, ICON_SIZE - 34);
                gear.draw(c);
            }
        } catch (Throwable ignored) { }
    }

    /** Classic Lite Home v3.24 return icon: Midnight navy + warm #F2C138 gold home roofline & screen. */
    private static void drawClassicHomeIcon(Canvas c, Paint p) {
        p.setShader(new LinearGradient(0, 0, ICON_SIZE, ICON_SIZE, 0xFF172238, 0xFF0C1220, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, ICON_SIZE, ICON_SIZE, p);
        p.setShader(null);

        Paint hp = new Paint(Paint.ANTI_ALIAS_FLAG);
        hp.setColor(0xFFF2C138);
        hp.setStyle(Paint.Style.STROKE);
        hp.setStrokeWidth(11f);
        hp.setStrokeCap(Paint.Cap.ROUND);
        hp.setStrokeJoin(Paint.Join.ROUND);

        Path roof = new Path();
        roof.moveTo(42f, 96f);
        roof.lineTo(96f, 48f);
        roof.lineTo(150f, 96f);
        c.drawPath(roof, hp);

        hp.setStyle(Paint.Style.FILL);
        c.drawRoundRect(new RectF(58f, 92f, 134f, 144f), 12f, 12f, hp);
        hp.setColor(0xFF0E1526);
        c.drawRoundRect(new RectF(84f, 110f, 108f, 144f), 6f, 6f, hp);
    }

    /** Frame 05-09: Warm porcelain-ivory squircle with bold condensed red NETFLIX wordmark. */
    private static void drawNetflixIcon(Canvas c, Paint p) {
        p.setShader(new LinearGradient(0, 0, 0, ICON_SIZE, 0xFFF7F5F0, 0xFFE8E4DC, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, ICON_SIZE, ICON_SIZE, p);
        p.setShader(null);

        Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
        tp.setColor(0xFFE50914);
        tp.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        tp.setTextSize(37f);
        tp.setTextAlign(Paint.Align.CENTER);
        tp.setFakeBoldText(true);
        c.drawText("NETFLIX", ICON_SIZE * 0.5f, 109f, tp);
    }

    /** Frame 03: Crisp porcelain-white squircle with centered #FF0033 YouTube rounded badge + white play triangle. */
    private static void drawYouTubeIcon(Canvas c, Paint p) {
        p.setShader(new LinearGradient(0, 0, 0, ICON_SIZE, 0xFFFAFAFC, 0xFFEAECEF, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, ICON_SIZE, ICON_SIZE, p);
        p.setShader(null);

        p.setColor(0xFFFF0033);
        RectF badge = new RectF(36f, 54f, 156f, 138f);
        c.drawRoundRect(badge, 24f, 24f, p);

        p.setColor(Color.WHITE);
        Path tri = new Path();
        tri.moveTo(84f, 77f);
        tri.lineTo(118f, 96f);
        tri.lineTo(84f, 115f);
        tri.close();
        c.drawPath(tri, p);
    }

    /** Frame 04: Deep obsidian squircle with vibrant #1ED760 circle and 3 curved sound-wave arcs. */
    private static void drawSpotifyIcon(Canvas c, Paint p) {
        c.drawColor(0xFF101316);
        p.setColor(0xFF1ED760);
        c.drawCircle(96f, 96f, 68f, p);

        Paint wp = new Paint(Paint.ANTI_ALIAS_FLAG);
        wp.setColor(0xFF0E1114);
        wp.setStyle(Paint.Style.STROKE);
        wp.setStrokeCap(Paint.Cap.ROUND);

        wp.setStrokeWidth(11f);
        c.drawArc(new RectF(50f, 64f, 146f, 136f), -148f, 100f, false, wp);

        wp.setStrokeWidth(9.5f);
        c.drawArc(new RectF(57f, 84f, 137f, 146f), -146f, 96f, false, wp);

        wp.setStrokeWidth(8f);
        c.drawArc(new RectF(64f, 103f, 129f, 154f), -144f, 92f, false, wp);
    }

    /** Frame 08: Vibrant Prime sky-blue squircle with crisp white prime video + signature curved smile. */
    private static void drawPrimeVideoIcon(Canvas c, Paint p) {
        p.setShader(new LinearGradient(0, 0, 0, ICON_SIZE, 0xFF21A2FF, 0xFF0079E0, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, ICON_SIZE, ICON_SIZE, p);
        p.setShader(null);

        Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
        tp.setColor(Color.WHITE);
        tp.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        tp.setTextAlign(Paint.Align.CENTER);
        tp.setTextSize(34f);
        c.drawText("prime", 96f, 80f, tp);
        tp.setTextSize(32f);
        c.drawText("video", 96f, 114f, tp);

        Paint sp = new Paint(Paint.ANTI_ALIAS_FLAG);
        sp.setColor(Color.WHITE);
        sp.setStyle(Paint.Style.STROKE);
        sp.setStrokeWidth(6.5f);
        sp.setStrokeCap(Paint.Cap.ROUND);
        c.drawArc(new RectF(54f, 96f, 138f, 142f), 24f, 132f, false, sp);

        // Arrow head on right end of smile
        Path head = new Path();
        head.moveTo(131f, 122f);
        head.lineTo(141f, 127f);
        head.lineTo(134f, 137f);
        sp.setStyle(Paint.Style.STROKE);
        sp.setStrokeWidth(5.5f);
        c.drawPath(head, sp);
    }

    /** Frame 09: Deep teal-aurora gradient squircle with crisp Disney+ wordmark & shooting star arc. */
    private static void drawDisneyPlusIcon(Canvas c, Paint p) {
        p.setShader(new RadialGradient(96f, 140f, 145f,
                new int[] { 0xFF1CC5C8, 0xFF0B5C78, 0xFF051C34 },
                new float[] { 0f, 0.55f, 1f }, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, ICON_SIZE, ICON_SIZE, p);
        p.setShader(null);

        Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG);
        arc.setColor(0xBBFFFFFF);
        arc.setStyle(Paint.Style.STROKE);
        arc.setStrokeWidth(3.8f);
        arc.setStrokeCap(Paint.Cap.ROUND);
        c.drawArc(new RectF(42f, 44f, 152f, 136f), -162f, 138f, false, arc);

        Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
        tp.setColor(Color.WHITE);
        tp.setTypeface(Typeface.create(Typeface.SERIF, Typeface.BOLD_ITALIC));
        tp.setTextAlign(Paint.Align.CENTER);
        tp.setTextSize(36f);
        c.drawText("Disney+", 96f, 114f, tp);
    }

    /** Vidbox TV: Deep theatrical crimson-obsidian squircle with cinema gold 'V' play prism & VIDBOX label. */
    private static void drawVidboxIcon(Canvas c, Paint p) {
        p.setShader(new LinearGradient(0, 0, ICON_SIZE, ICON_SIZE, 0xFF2B0B14, 0xFF11070C, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, ICON_SIZE, ICON_SIZE, p);
        p.setShader(null);

        // Glowing ruby/gold cinema play emblem
        Paint gp = new Paint(Paint.ANTI_ALIAS_FLAG);
        gp.setShader(new LinearGradient(54f, 42f, 140f, 128f, 0xFFFFD86B, 0xFFE53935, Shader.TileMode.CLAMP));
        c.drawRoundRect(new RectF(48f, 38f, 144f, 122f), 22f, 22f, gp);

        Paint wp = new Paint(Paint.ANTI_ALIAS_FLAG);
        wp.setColor(0xFF14080D);
        Path play = new Path();
        play.moveTo(83f, 61f);
        play.lineTo(117f, 80f);
        play.lineTo(83f, 99f);
        play.close();
        c.drawPath(play, wp);

        Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
        tp.setColor(0xFFF7E7B4);
        tp.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        tp.setTextAlign(Paint.Align.CENTER);
        tp.setTextSize(23f);
        tp.setLetterSpacing(0.10f);
        c.drawText("VIDBOX", 96f, 154f, tp);
    }

    /** MovieBox: Royal purple-indigo squircle with glowing violet-gold cinema ticket badge. */
    private static void drawMovieBoxIcon(Canvas c, Paint p) {
        p.setShader(new LinearGradient(0, 0, ICON_SIZE, ICON_SIZE, 0xFF2D1654, 0xFF120924, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, ICON_SIZE, ICON_SIZE, p);
        p.setShader(null);

        Paint badge = new Paint(Paint.ANTI_ALIAS_FLAG);
        badge.setShader(new LinearGradient(46f, 40f, 146f, 124f, 0xFFB36BFF, 0xFFF2C138, Shader.TileMode.CLAMP));
        c.drawRoundRect(new RectF(48f, 38f, 144f, 120f), 22f, 22f, badge);

        Paint mp = new Paint(Paint.ANTI_ALIAS_FLAG);
        mp.setColor(0xFF150A28);
        mp.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        mp.setTextAlign(Paint.Align.CENTER);
        mp.setTextSize(50f);
        c.drawText("M", 96f, 97f, mp);

        Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
        tp.setColor(0xFFEBDFFF);
        tp.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        tp.setTextAlign(Paint.Align.CENTER);
        tp.setTextSize(21f);
        tp.setLetterSpacing(0.06f);
        c.drawText("MOVIEBOX", 96f, 154f, tp);
    }

    /** Apple TV: Sleek anodized graphite squircle with crisp white tvOS wordmark. */
    private static void drawAppleTvIcon(Canvas c, Paint p) {
        p.setShader(new LinearGradient(0, 0, 0, ICON_SIZE, 0xFF2C2F36, 0xFF16181D, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, ICON_SIZE, ICON_SIZE, p);
        p.setShader(null);

        Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
        tp.setColor(Color.WHITE);
        tp.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        tp.setTextAlign(Paint.Align.CENTER);
        tp.setTextSize(54f);
        c.drawText("\uF8FFtv", 96f, 114f, tp);
    }

    private static void drawStremioIcon(Canvas c, Paint p) {
        p.setShader(new LinearGradient(0, 0, ICON_SIZE, ICON_SIZE, 0xFF3B246B, 0xFF1B1035, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, ICON_SIZE, ICON_SIZE, p);
        p.setShader(null);

        Paint dp = new Paint(Paint.ANTI_ALIAS_FLAG);
        dp.setColor(0xFF8A5CFF);
        c.save();
        c.rotate(45f, 96f, 96f);
        c.drawRoundRect(new RectF(54f, 54f, 138f, 138f), 16f, 16f, dp);
        c.restore();

        dp.setColor(Color.WHITE);
        Path tri = new Path();
        tri.moveTo(85f, 76f);
        tri.lineTo(117f, 96f);
        tri.lineTo(85f, 116f);
        tri.close();
        c.drawPath(tri, dp);
    }

    private static void drawPlexIcon(Canvas c, Paint p) {
        c.drawColor(0xFF181A1F);
        Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
        tp.setColor(0xFFE5A00D);
        tp.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        tp.setTextAlign(Paint.Align.CENTER);
        tp.setTextSize(46f);
        c.drawText("plex", 96f, 110f, tp);
    }

    /** Frame 02 style: Crisp porcelain squircle with vivid orange screen badge (EShare / i-Cast / Live TV). */
    private static void drawLiveCastIcon(Canvas c, Paint p, String label) {
        p.setShader(new LinearGradient(0, 0, 0, ICON_SIZE, 0xFFF7F5F0, 0xFFE6E3DC, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, ICON_SIZE, ICON_SIZE, p);
        p.setShader(null);

        p.setColor(0xFFFF7900);
        c.drawRoundRect(new RectF(56f, 36f, 136f, 112f), 12f, 12f, p);
        p.setColor(0x55FFFFFF);
        c.drawRect(66f, 98f, 126f, 103f, p);

        Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
        tp.setColor(0xFF1A1D24);
        tp.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        tp.setTextAlign(Paint.Align.CENTER);
        tp.setTextSize(22f);
        String shortLbl = (label != null && label.length() > 0) ? label : "Live TV";
        if (shortLbl.length() > 10) shortLbl = shortLbl.substring(0, 10);
        c.drawText(shortLbl, 96f, 148f, tp);
    }

    /** Wraps any installed Android TV or sideloaded app icon cleanly inside a harmonized high-craft squircle. */
    private static final int PROBE = 64;

    /**
     * Apple-TV-style tile for ANY installed app:
     *  1. Leanback banner with a flat background: logo fitted on its own edge colour.
     *  2. Adaptive icon: background + foreground layers drawn full bleed (no OEM circle mask).
     *  3. Legacy full-square icon: scaled edge to edge.
     *  4. Round / rounded icon: drawn on its own edge colour so the shape melts into the squircle.
     *  5. Sparse glyph: on white (or a deep tinted gradient when the glyph itself is white).
     * Icons come from getDrawableForDensity(XXXHIGH) so nothing is upscaled from 48 px.
     */
    private static void drawGenericInstalledAppIcon(Context ctx, Canvas c, Paint p, String pkg, String label) {
        final float S = ICON_SIZE;
        Drawable icon = null;
        try {
            icon = loadHiResIcon(ctx, pkg);
        } catch (Throwable ignored) { }

        // --- Adaptive icon: full-bleed layers, the squircle mask is ours ---
        if (icon != null && Build.VERSION.SDK_INT >= 26 && icon instanceof AdaptiveIconDrawable) {
            c.drawColor(Color.WHITE);
            drawIconFullBleed(c, icon, ICON_SIZE);
            return;
        }

        Bitmap probe = null;
        if (icon != null) {
            try {
                probe = Bitmap.createBitmap(PROBE, PROBE, Bitmap.Config.ARGB_8888);
                drawDrawableCrisp(new Canvas(probe), icon, 0, 0, PROBE, PROBE);
            } catch (Throwable t) {
                probe = null;
            }
        }

        // --- Leanback banner with uniform background (TV-only apps whose icon is missing or low-res) ---
        boolean lowResIcon = icon instanceof BitmapDrawable && ((BitmapDrawable) icon).getBitmap() != null
                && ((BitmapDrawable) icon).getBitmap().getWidth() < 128;
        if (icon == null || probe == null || lowResIcon) {
            if (drawBannerTile(ctx, c, pkg)) {
                if (probe != null) probe.recycle();
                return;
            }
        }

        if (icon != null && probe != null) {
            int total = PROBE * PROBE;
            int opaque = 0;
            long lumSum = 0;
            for (int y = 0; y < PROBE; y++) {
                for (int x = 0; x < PROBE; x++) {
                    int px = probe.getPixel(x, y);
                    if (Color.alpha(px) > 200) {
                        opaque++;
                        lumSum += luminance(px);
                    }
                }
            }
            float opaqueFrac = opaque / (float) total;
            int avgLum = opaque > 0 ? (int) (lumSum / opaque) : 0;
            boolean cornersOpaque = Color.alpha(probe.getPixel(1, 1)) > 220
                    && Color.alpha(probe.getPixel(PROBE - 2, 1)) > 220
                    && Color.alpha(probe.getPixel(1, PROBE - 2)) > 220
                    && Color.alpha(probe.getPixel(PROBE - 2, PROBE - 2)) > 220;
            int edge = uniformEdgeColor(probe);

            if (cornersOpaque) {
                // Square full-bleed artwork: fill the tile, tiny overscan hides soft resampled borders.
                c.drawColor(probe.getPixel(PROBE / 2, 2) | 0xFF000000);
                drawDrawableCrisp(c, icon, -2, -2, ICON_SIZE + 2, ICON_SIZE + 2);
            } else if (opaqueFrac > 0.42f && edge != 0) {
                // Round / rounded-square icon: extend its own rim colour to the squircle edges.
                c.drawColor(edge);
                float sz = opaqueFrac > 0.70f ? S * 0.96f : S * 0.90f;
                float o = (S - sz) * 0.5f;
                drawDrawableCrisp(c, icon, Math.round(o), Math.round(o), Math.round(o + sz), Math.round(o + sz));
            } else {
                // Sparse glyph / transparent logo: Apple TV white tile, or deep tint for white glyphs.
                if (avgLum > 205) {
                    int base = vibrantColor(probe, 0xFF2A3550);
                    int top = blendColor(base, 0xFF1C2332, 0.35f);
                    int bot = blendColor(base, 0xFF0B0E15, 0.70f);
                    p.setShader(new LinearGradient(0, 0, S, S, top, bot, Shader.TileMode.CLAMP));
                    c.drawRect(0, 0, S, S, p);
                    p.setShader(null);
                } else {
                    p.setShader(new LinearGradient(0, 0, 0, S, 0xFFFFFFFF, 0xFFEDEEF1, Shader.TileMode.CLAMP));
                    c.drawRect(0, 0, S, S, p);
                    p.setShader(null);
                }
                float sz = S * 0.74f;
                float o = (S - sz) * 0.5f;
                drawDrawableCrisp(c, icon, Math.round(o), Math.round(o), Math.round(o + sz), Math.round(o + sz));
            }
            probe.recycle();
            return;
        }

        // --- Nothing loadable: tinted gradient + crisp initial ---
        int hue = Math.abs((label != null ? label : (pkg != null ? pkg : "app")).hashCode()) % 360;
        int top = Color.HSVToColor(new float[] { hue, 0.55f, 0.62f });
        int bot = Color.HSVToColor(new float[] { (hue + 28) % 360, 0.70f, 0.24f });
        p.setShader(new LinearGradient(0, 0, S, S, top, bot, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, S, S, p);
        p.setShader(null);
        Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
        tp.setColor(Color.WHITE);
        tp.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        tp.setTextAlign(Paint.Align.CENTER);
        tp.setTextSize(78f);
        String init = (label != null && label.trim().length() > 0)
                ? label.trim().substring(0, 1).toUpperCase(Locale.US) : "A";
        Paint.FontMetrics fm = tp.getFontMetrics();
        c.drawText(init, 96f, 96f - (fm.ascent + fm.descent) * 0.5f, tp);
    }

    /** Draws a leanback banner fitted into the square tile on its own flat edge colour. Returns false if unsuitable. */
    private static boolean drawBannerTile(Context ctx, Canvas c, String pkg) {
        Drawable banner = loadHiResBanner(ctx, pkg);
        if (banner == null) return false;
        int bw = banner.getIntrinsicWidth();
        int bh = banner.getIntrinsicHeight();
        if (bw <= 0 || bh <= 0) {
            bw = 320;
            bh = 180;
        }
        Bitmap probe = Bitmap.createBitmap(96, 54, Bitmap.Config.ARGB_8888);
        drawDrawableCrisp(new Canvas(probe), banner, 0, 0, 96, 54);
        int edge = uniformEdgeColor(probe);
        probe.recycle();
        if (edge == 0) return false;
        c.drawColor(edge);
        float w = ICON_SIZE * 1.10f; // banners carry generous side padding: crop ~5% each side
        float h = w * bh / (float) bw;
        float l = (ICON_SIZE - w) * 0.5f;
        float t = (ICON_SIZE - h) * 0.5f;
        drawDrawableCrisp(c, banner, Math.round(l), Math.round(t), Math.round(l + w), Math.round(t + h));
        return true;
    }

    /** Returns the opaque rim colour if all four sides agree (round/flat-background icons), else 0. */
    private static int uniformEdgeColor(Bitmap b) {
        int w = b.getWidth();
        int h = b.getHeight();
        int cy = h / 2;
        int cx = w / 2;
        int[] samples = new int[4];
        int n = 0;
        // first opaque pixel scanning inward from each side, then 2 px further in
        for (int x = 0; x < cx; x++) {
            if (Color.alpha(b.getPixel(x, cy)) > 230) { samples[n++] = b.getPixel(Math.min(cx, x + 2), cy); break; }
        }
        for (int x = w - 1; x > cx; x--) {
            if (Color.alpha(b.getPixel(x, cy)) > 230) { samples[n++] = b.getPixel(Math.max(cx, x - 2), cy); break; }
        }
        for (int y = 0; y < cy; y++) {
            if (Color.alpha(b.getPixel(cx, y)) > 230) { samples[n++] = b.getPixel(cx, Math.min(cy, y + 2)); break; }
        }
        for (int y = h - 1; y > cy; y--) {
            if (Color.alpha(b.getPixel(cx, y)) > 230) { samples[n++] = b.getPixel(cx, Math.max(cy, y - 2)); break; }
        }
        if (n < 4) return 0;
        for (int i = 1; i < 4; i++) {
            if (colorDistance(samples[0], samples[i]) > 46) return 0;
        }
        int r = 0, g = 0, bl = 0;
        for (int s : samples) { r += Color.red(s); g += Color.green(s); bl += Color.blue(s); }
        return Color.rgb(r / 4, g / 4, bl / 4);
    }

    private static int colorDistance(int a, int b) {
        return Math.abs(Color.red(a) - Color.red(b)) + Math.abs(Color.green(a) - Color.green(b))
                + Math.abs(Color.blue(a) - Color.blue(b));
    }

    private static int luminance(int px) {
        return (Color.red(px) * 299 + Color.green(px) * 587 + Color.blue(px) * 114) / 1000;
    }

    /** Draws an icon edge-to-edge in a {@code size} square: adaptive layers bleed past the 72/108 safe zone. */
    private static void drawIconFullBleed(Canvas c, Drawable d, int size) {
        if (Build.VERSION.SDK_INT >= 26 && d instanceof AdaptiveIconDrawable) {
            AdaptiveIconDrawable ad = (AdaptiveIconDrawable) d;
            int bleed = Math.round(size * 0.25f); // 108dp layer, 72dp visible -> 1/6 each side of 1.5x
            Drawable bg = ad.getBackground();
            Drawable fg = ad.getForeground();
            if (bg != null) {
                bg.setBounds(-bleed, -bleed, size + bleed, size + bleed);
                bg.draw(c);
            }
            if (fg != null) {
                fg.setBounds(-bleed, -bleed, size + bleed, size + bleed);
                fg.draw(c);
            }
            return;
        }
        drawDrawableCrisp(c, d, 0, 0, size, size);
    }

    private static void drawDrawableCrisp(Canvas c, Drawable d, int l, int t, int r, int b) {
        if (d instanceof BitmapDrawable) {
            Bitmap src = ((BitmapDrawable) d).getBitmap();
            if (src != null && !src.isRecycled()) {
                Paint bp = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
                c.drawBitmap(src, null, new RectF(l, t, r, b), bp);
                return;
            }
        }
        d.setFilterBitmap(true);
        d.setBounds(l, t, r, b);
        d.draw(c);
    }

    private static int vibrantColor(Bitmap b, int fallback) {
        float[] hsv = new float[3];
        double r = 0, g = 0, bl = 0, wsum = 0;
        double ar = 0, ag = 0, ab = 0;
        int an = 0;
        int stepX = Math.max(1, b.getWidth() / 16);
        int stepY = Math.max(1, b.getHeight() / 16);
        for (int y = 0; y < b.getHeight(); y += stepY) {
            for (int x = 0; x < b.getWidth(); x += stepX) {
                int px = b.getPixel(x, y);
                if (Color.alpha(px) < 170) continue;
                ar += Color.red(px); ag += Color.green(px); ab += Color.blue(px); an++;
                Color.colorToHSV(px, hsv);
                if (hsv[1] < 0.2f || hsv[2] < 0.18f) continue;
                double wgt = hsv[1] * hsv[2];
                r += Color.red(px) * wgt; g += Color.green(px) * wgt; bl += Color.blue(px) * wgt;
                wsum += wgt;
            }
        }
        if (wsum > 0.5) return Color.rgb((int) (r / wsum), (int) (g / wsum), (int) (bl / wsum));
        if (an > 0) return Color.rgb((int) (ar / an), (int) (ag / an), (int) (ab / an));
        return fallback;
    }

    private static Bitmap buildRawWideBanner(Context ctx, String pkg, String label, int w, int h) {
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

        // 1. Genuine Leanback TV wide banner first, loaded at XXXHIGH and drawn straight at target size
        Drawable nativeBanner = loadHiResBanner(ctx, pkg);
        if (nativeBanner != null && nativeBanner.getIntrinsicWidth() > 0 && nativeBanner.getIntrinsicHeight() > 0
                && nativeBanner.getIntrinsicWidth() >= nativeBanner.getIntrinsicHeight() * 1.25f) {
            c.drawColor(0xFF0D1017);
            float bw = nativeBanner.getIntrinsicWidth();
            float bh = nativeBanner.getIntrinsicHeight();
            float scale = Math.max(w / bw, h / bh);
            float sw = bw * scale;
            float sh = bh * scale;
            int l = Math.round((w - sw) * 0.5f);
            int t = Math.round((h - sh) * 0.5f);
            drawDrawableCrisp(c, nativeBanner, l, t, l + Math.round(sw), t + Math.round(sh));
            return bmp;
        }

        // 2. Otherwise synthesize a crisp Apple-TV-grade branded wide banner (matches frame 06_all_apps_bento.jpg!)
        String token = ((pkg != null ? pkg : "") + " " + (label != null ? label : "")).toLowerCase(Locale.US);
        int bgTop = 0xFF282E3B;
        int bgBot = 0xFF191D26;
        int fgText = Color.WHITE;

        if (token.contains("appletv") || token.contains("apple tv")) {
            bgTop = 0xFF3A3E47; bgBot = 0xFF1F2229;
        } else if (token.contains("disney")) {
            bgTop = 0xFF157F8E; bgBot = 0xFF07253E;
        } else if (token.contains("netflix")) {
            bgTop = 0xFF1B090C; bgBot = 0xFF0E0709; fgText = 0xFFE50914;
        } else if (token.contains("amazonvideo") || token.contains("prime")) {
            bgTop = 0xFF1D9BFF; bgBot = 0xFF0064C8;
        } else if (token.contains("vidbox")) {
            bgTop = 0xFF34101B; bgBot = 0xFF16080D; fgText = 0xFFF2C138;
        } else if (token.contains("mbox") || token.contains("moviebox")) {
            bgTop = 0xFF32185A; bgBot = 0xFF170B2C; fgText = 0xFFF2C138;
        } else if (token.contains("spotify")) {
            bgTop = 0xFF163824; bgBot = 0xFF0C1A12; fgText = 0xFF1ED760;
        } else if (token.contains("smarttube") || token.contains("youtube")) {
            bgTop = 0xFF361219; bgBot = 0xFF190A0E;
        } else if ("com.bajee.tvlauncher".equals(pkg) || token.contains("lite home")) {
            bgTop = 0xFF1E2B48; bgBot = 0xFF101728; fgText = 0xFFF2C138;
        }

        p.setShader(new LinearGradient(0, 0, w, h, bgTop, bgBot, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        p.setShader(null);

        Bitmap sq = getAppSquircle(ctx, pkg, label);
        float iconSide = h * 0.56f;
        float pad = w * 0.09f;
        float iy = (h - iconSide) * 0.5f;
        if (sq != null) {
            c.drawBitmap(sq, null, new RectF(pad, iy, pad + iconSide, iy + iconSide), p);
        }

        Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
        tp.setColor(fgText);
        tp.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        tp.setTextSize(h * 0.21f);
        String title = label != null ? label : "App";
        float tx = pad + iconSide + (w * 0.06f);
        float maxTw = w - tx - pad;
        while (title.length() > 3 && tp.measureText(title) > maxTw) {
            title = title.substring(0, title.length() - 2) + "\u2026";
        }
        Paint.FontMetrics fm = tp.getFontMetrics();
        float ty = (h * 0.5f) - ((fm.ascent + fm.descent) * 0.5f);
        c.drawText(title, tx, ty, tp);

        return bmp;
    }

    /** Launch activity of a package: Leanback launcher first, then the phone launcher. */
    private static ActivityInfo resolveLaunchActivity(PackageManager pm, String pkg) {
        try {
            Intent i = pm.getLeanbackLaunchIntentForPackage(pkg);
            if (i == null) i = pm.getLaunchIntentForPackage(pkg);
            if (i != null && i.getComponent() != null) {
                return pm.getActivityInfo(i.getComponent(), 0);
            }
        } catch (Throwable ignored) { }
        return null;
    }

    private static Drawable loadForDensity(PackageManager pm, ApplicationInfo app, int resId) {
        if (resId == 0 || app == null) return null;
        try {
            Resources res = pm.getResourcesForApplication(app);
            int[] densities = { DisplayMetrics.DENSITY_XXXHIGH, DisplayMetrics.DENSITY_XXHIGH, DisplayMetrics.DENSITY_XHIGH };
            for (int dpi : densities) {
                try {
                    Drawable d = res.getDrawableForDensity(resId, dpi, null);
                    if (d != null) return d;
                } catch (Throwable ignored) { }
            }
        } catch (Throwable ignored) { }
        return null;
    }

    /** App icon at the highest density the APK ships (never the blurry 48 px default). */
    static Drawable loadHiResIcon(Context ctx, String pkg) {
        if (ctx == null || pkg == null || pkg.isEmpty()) return null;
        PackageManager pm = ctx.getPackageManager();
        try {
            ActivityInfo ai = resolveLaunchActivity(pm, pkg);
            ApplicationInfo app = ai != null ? ai.applicationInfo : pm.getApplicationInfo(pkg, 0);
            int resId = (ai != null && ai.icon != 0) ? ai.icon : app.icon;
            Drawable d = loadForDensity(pm, app, resId);
            if (d == null && ai != null) d = ai.loadIcon(pm);
            if (d == null) d = pm.getApplicationIcon(pkg);
            return d;
        } catch (Throwable ignored) { }
        return null;
    }

    /** Leanback banner (activity banner, then application banner) at the highest density. */
    static Drawable loadHiResBanner(Context ctx, String pkg) {
        if (ctx == null || pkg == null || pkg.isEmpty()) return null;
        PackageManager pm = ctx.getPackageManager();
        try {
            ActivityInfo ai = resolveLaunchActivity(pm, pkg);
            ApplicationInfo app = ai != null ? ai.applicationInfo : pm.getApplicationInfo(pkg, 0);
            int resId = (ai != null && ai.banner != 0) ? ai.banner : app.banner;
            Drawable d = loadForDensity(pm, app, resId);
            if (d == null && ai != null) d = ai.loadBanner(pm);
            if (d == null) d = pm.getApplicationBanner(pkg);
            return d;
        } catch (Throwable ignored) { }
        return null;
    }

    private static Bitmap bakeRoundedExact(Bitmap src, int w, int h, int radiusPx) {
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        BitmapShader shader = new BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        if (src.getWidth() != w || src.getHeight() != h) {
            Matrix m = new Matrix();
            float scale = Math.max((float) w / src.getWidth(), (float) h / src.getHeight());
            m.setScale(scale, scale);
            m.postTranslate((w - src.getWidth() * scale) * 0.5f, (h - src.getHeight() * scale) * 0.5f);
            shader.setLocalMatrix(m);
        }
        p.setShader(shader);
        c.drawRoundRect(new RectF(0, 0, w, h), radiusPx, radiusPx, p);

        Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
        border.setStyle(Paint.Style.STROKE);
        border.setStrokeWidth(1.5f);
        border.setColor(0x24FFFFFF);
        c.drawRoundRect(new RectF(0.75f, 0.75f, w - 0.75f, h - 0.75f), radiusPx, radiusPx, border);
        return out;
    }

    private static int sampleDominantColor(Bitmap bmp, int fallback) {
        if (bmp == null || bmp.isRecycled()) return fallback;
        int w = bmp.getWidth();
        int h = bmp.getHeight();
        long rSum = 0, gSum = 0, bSum = 0, count = 0;
        int stepX = Math.max(1, w / 6);
        int stepY = Math.max(1, h / 6);
        for (int y = stepY; y < h - stepY; y += stepY) {
            for (int x = stepX; x < w - stepX; x += stepX) {
                int px = bmp.getPixel(x, y);
                if (Color.alpha(px) > 160) {
                    rSum += Color.red(px);
                    gSum += Color.green(px);
                    bSum += Color.blue(px);
                    count++;
                }
            }
        }
        if (count == 0) return fallback;
        return Color.rgb((int) (rSum / count), (int) (gSum / count), (int) (bSum / count));
    }

    private static int blendColor(int c1, int c2, float ratioC2) {
        float r1 = 1f - ratioC2;
        int r = Math.round(Color.red(c1) * r1 + Color.red(c2) * ratioC2);
        int g = Math.round(Color.green(c1) * r1 + Color.green(c2) * ratioC2);
        int b = Math.round(Color.blue(c1) * r1 + Color.blue(c2) * ratioC2);
        return Color.rgb(clamp(r), clamp(g), clamp(b));
    }

    private static int clamp(int v) {
        return v < 0 ? 0 : (v > 255 ? 255 : v);
    }
}
