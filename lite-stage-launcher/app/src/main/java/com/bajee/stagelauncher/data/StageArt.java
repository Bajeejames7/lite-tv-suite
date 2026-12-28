package com.bajee.stagelauncher.data;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.util.LruCache;

import com.bajee.stagelauncher.ui.DockIconFactory;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/**
 * Off-UI-thread art for stages that have no live content feed: Settings tiles (vector icon on a
 * tinted gradient) and the simple per-app stage (the app's real banner on a tinted gradient).
 * Small, cached, rendered once; never clipPath (rounded corners are baked by the card views).
 */
public final class StageArt {

    public interface Callback {
        void onArt(String key, Bitmap bmp);
    }

    private static final LruCache<String, Bitmap> CACHE = new LruCache<String, Bitmap>(12);
    private static final Set<String> PENDING = new HashSet<String>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static ExecutorService worker;

    private StageArt() {}

    public static synchronized Bitmap getCached(String key) {
        Bitmap b = CACHE.get(key);
        return (b != null && !b.isRecycled()) ? b : null;
    }

    public static synchronized void clear() {
        CACHE.evictAll();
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
                    }, "stage-art");
                    t.setDaemon(true);
                    return t;
                }
            });
        }
        return worker;
    }

    /** Vector icon tile art, e.g. Wi-Fi / Bluetooth / TV Settings. */
    public static void requestIconCard(final Context ctx, final String key, final int iconRes,
                                       final int accent, final int w, final int h, final Callback cb) {
        request(key, cb, new Producer() {
            @Override
            public Bitmap make() {
                return renderIconCard(ctx, iconRes, accent, w, h);
            }
        });
    }

    /** The app's own crisp banner centred on a tinted gradient (square-ish tall card). */
    public static void requestAppCard(final Context ctx, final String key, final String pkg, final String label,
                                      final int accent, final int w, final int h, final Callback cb) {
        request(key, cb, new Producer() {
            @Override
            public Bitmap make() {
                return renderAppCard(ctx, pkg, label, accent, w, h);
            }
        });
    }

    /** Small 16:9-ish banner thumbnail for the bottom strip. */
    public static void requestAppThumb(final Context ctx, final String key, final String pkg, final String label,
                                       final int w, final int h, final Callback cb) {
        request(key, cb, new Producer() {
            @Override
            public Bitmap make() {
                Bitmap b = DockIconFactory.getWideAppBanner(ctx, pkg, label, w, h, Math.max(2, h / 7));
                if (b == null) return null;
                // Own copy: DockIconFactory's LRU may recycle its entry later.
                return b.copy(Bitmap.Config.ARGB_8888, false);
            }
        });
    }

    private interface Producer {
        Bitmap make();
    }

    private static void request(final String key, final Callback cb, final Producer p) {
        Bitmap hit = getCached(key);
        if (hit != null) {
            if (cb != null) cb.onArt(key, hit);
            return;
        }
        synchronized (StageArt.class) {
            if (PENDING.contains(key)) return;
            PENDING.add(key);
        }
        try {
            worker().execute(new Runnable() {
                @Override
                public void run() {
                    Bitmap b = null;
                    try {
                        b = p.make();
                    } catch (Throwable ignored) { }
                    final Bitmap out = b;
                    synchronized (StageArt.class) {
                        PENDING.remove(key);
                        if (out != null) CACHE.put(key, out);
                    }
                    if (out != null && cb != null) {
                        MAIN.post(new Runnable() {
                            @Override
                            public void run() {
                                try { cb.onArt(key, out); } catch (Throwable ignored) { }
                            }
                        });
                    }
                }
            });
        } catch (Throwable t) {
            synchronized (StageArt.class) {
                PENDING.remove(key);
            }
        }
    }

    private static void paintBackdrop(Canvas c, int w, int h, int accent) {
        int top = (accent & 0x00FFFFFF) | 0xFF000000;
        float[] hsv = new float[3];
        Color.colorToHSV(top, hsv);
        hsv[2] = Math.min(0.62f, Math.max(0.30f, hsv[2] * 1.25f));
        int bright = Color.HSVToColor(hsv);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        p.setShader(new LinearGradient(0, 0, 0, h, bright, 0xFF0D1018, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        glow.setShader(new RadialGradient(w * 0.5f, h * 0.38f, Math.max(w, h) * 0.55f,
                0x33FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, glow);
    }

    static Bitmap renderIconCard(Context ctx, int iconRes, int accent, int w, int h) {
        Bitmap out = Bitmap.createBitmap(Math.max(8, w), Math.max(8, h), Bitmap.Config.RGB_565);
        Canvas c = new Canvas(out);
        paintBackdrop(c, out.getWidth(), out.getHeight(), accent);
        try {
            Drawable d = ctx.getResources().getDrawable(iconRes, null);
            if (d != null) {
                int side = (int) (Math.min(out.getWidth(), out.getHeight()) * 0.40f);
                int cx = out.getWidth() / 2;
                int cy = (int) (out.getHeight() * 0.40f);
                d.setBounds(cx - side / 2, cy - side / 2, cx + side / 2, cy + side / 2);
                d.draw(c);
            }
        } catch (Throwable ignored) { }
        return out;
    }

    static Bitmap renderAppCard(Context ctx, String pkg, String label, int accent, int w, int h) {
        Bitmap out = Bitmap.createBitmap(Math.max(8, w), Math.max(8, h), Bitmap.Config.RGB_565);
        Canvas c = new Canvas(out);
        int ow = out.getWidth(), oh = out.getHeight();
        int tint = accent;
        try { tint = DockIconFactory.getAppAccentColor(ctx, pkg, accent); } catch (Throwable ignored) { }
        paintBackdrop(c, ow, oh, tint);
        try {
            // Apple TV style: the app's own high-res squircle, large, on a glow of its colour.
            Bitmap icon = DockIconFactory.getAppSquircle(ctx, pkg, label);
            if (icon != null && !icon.isRecycled()) {
                int side = (int) (Math.min(ow, oh) * 0.44f);
                float cx = ow * 0.5f, cy = oh * 0.33f;
                Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
                int g = (tint & 0x00FFFFFF);
                glow.setShader(new RadialGradient(cx, cy, side * 1.05f,
                        new int[] { 0x88000000 | g, 0x33000000 | g, 0x00000000 | g },
                        new float[] { 0f, 0.55f, 1f }, Shader.TileMode.CLAMP));
                c.drawCircle(cx, cy, side * 1.05f, glow);
                float r = side * 0.225f;
                Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
                shadow.setColor(0x66000000);
                c.drawRoundRect(new RectF(cx - side / 2f + 3, cy - side / 2f + 10, cx + side / 2f - 3, cy + side / 2f + 12), r, r, shadow);
                Paint bp = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
                c.drawBitmap(icon, null, new Rect((int) (cx - side / 2f), (int) (cy - side / 2f),
                        (int) (cx + side / 2f), (int) (cy + side / 2f)), bp);
            }
        } catch (Throwable ignored) { }
        return out;
    }
}
