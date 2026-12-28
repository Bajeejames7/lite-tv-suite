package com.bajee.stagelauncher.ui;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.util.LruCache;

/**
 * Mali-400 friendly Ambient Mesh Wash & Cinema Hero Vignette pre-renderer.
 *
 * Pre-renders compact 320x180 RGB_565 mesh bitmaps (115 KB each) with soft radial color blobs
 * and subtle 4x4 Bayer dithering so ImageView bilinear hardware scaling produces silky-smooth
 * Apple tvOS / ScubChris ambient lighting at 60.0 fps with zero frame stalls.
 */
public final class AmbientWashGenerator {

    private static final int MESH_W = 320;
    private static final int MESH_H = 180;

    // 4x4 ordered Bayer matrix (-7..+8) to eliminate 16-bit RGB_565 gradient banding on 43" 1080p panels
    private static final int[] BAYER_4X4 = {
             0,  8,  2, 10,
            12,  4, 14,  6,
             3, 11,  1,  9,
            15,  7, 13,  5
    };

    private static final LruCache<Long, Bitmap> MESH_CACHE = new LruCache<Long, Bitmap>(14);
    private static Bitmap sCinemaVignette;
    private static Bitmap sAmbientClockVignette;

    private AmbientWashGenerator() {}

    public static synchronized Bitmap getWashBitmap(int primaryArgb, int secondaryArgb) {
        long key = (((long) primaryArgb) << 32) | (secondaryArgb & 0xFFFFFFFFL);
        Bitmap cached = MESH_CACHE.get(key);
        if (cached != null && !cached.isRecycled()) {
            return cached;
        }

        // Render in ARGB_8888 scratch first, apply subtle 16-bit Bayer dither, then pack into RGB_565
        Bitmap scratch = Bitmap.createBitmap(MESH_W, MESH_H, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(scratch);
        c.drawColor(0xFF07090F);

        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);

        int pRgb = primaryArgb & 0x00FFFFFF;
        int sRgb = secondaryArgb & 0x00FFFFFF;

        // Blob 1: Upper-left / side atmospheric glow (matches YouTube crimson-olive & LiveTV emerald glow)
        RadialGradient g1 = new RadialGradient(
                MESH_W * 0.16f, MESH_H * 0.34f, MESH_W * 0.62f,
                new int[] { (0x92 << 24) | pRgb, (0x44 << 24) | pRgb, 0x0007090F },
                new float[] { 0f, 0.52f, 1f },
                Shader.TileMode.CLAMP);
        p.setShader(g1);
        c.drawRect(0, 0, MESH_W, MESH_H, p);

        // Blob 2: Bottom-center dock & Bento under-glow
        RadialGradient g2 = new RadialGradient(
                MESH_W * 0.50f, MESH_H * 0.88f, MESH_W * 0.56f,
                new int[] { (0x88 << 24) | sRgb, (0x3D << 24) | pRgb, 0x0007090F },
                new float[] { 0f, 0.55f, 1f },
                Shader.TileMode.CLAMP);
        p.setShader(g2);
        c.drawRect(0, 0, MESH_W, MESH_H, p);

        // Blob 3: Soft top-center ambient halo behind Bento top border
        RadialGradient g3 = new RadialGradient(
                MESH_W * 0.52f, MESH_H * 0.14f, MESH_W * 0.46f,
                new int[] { (0x54 << 24) | sRgb, 0x0007090F },
                new float[] { 0f, 1f },
                Shader.TileMode.CLAMP);
        p.setShader(g3);
        c.drawRect(0, 0, MESH_W, MESH_H, p);

        // Subtle dark vignette at far right & bottom corners so text and clock always pop
        LinearGradient topBottom = new LinearGradient(
                0, 0, 0, MESH_H,
                new int[] { 0x3005070C, 0x0005070C, 0x5805070C },
                new float[] { 0f, 0.5f, 1f },
                Shader.TileMode.CLAMP);
        p.setShader(topBottom);
        c.drawRect(0, 0, MESH_W, MESH_H, p);

        Bitmap out565 = packDithered565(scratch);
        scratch.recycle();
        MESH_CACHE.put(key, out565);
        return out565;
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
