package com.bajee.stagelauncher.data;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.util.LruCache;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/**
 * Mali-400 GPU-safe asynchronous image loader & bitmap pre-baker for 1 GB RAM Android TV.
 *
 * Rules enforced:
 * - ZERO UI-thread {@code canvas.clipPath()}, {@code RenderEffect}, or multi-layer gradient overdraw.
 * - Hero backdrops (1280x720) pre-composite left (58%) & bottom (48%) cinema vignettes on a background
 *   thread and convert to opaque {@link Bitmap.Config#RGB_565} (~1.75 MB each, single flat texture upload).
 * - Rounded Bento/Shelf cards pre-bake {@link BitmapShader} rounded corners + optional bottom scrim
 *   on a 2-thread background pool.
 * - Bounded ~10 MB in-memory {@link LruCache} + 24 MB disk cache under {@code cacheDir/img_cache/}.
 */
public final class MaliBitmapLoader {

    public interface ImageCallback {
        void onLoaded(String key, Bitmap bitmap);
    }

    private static final int HERO_W = 1280;
    private static final int HERO_H = 720;
    private static final int MEM_CACHE_BYTES = 10 * 1024 * 1024; // 10 MB ceiling for 963 MB RAM TV
    private static final long DISK_CACHE_MAX_BYTES = 24L * 1024L * 1024L;
    private static final int MAX_DOWNLOAD_BYTES = 4 * 1024 * 1024;

    private static MaliBitmapLoader instance;

    private final File diskDir;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final LruCache<String, Bitmap> memCache;
    private final ConcurrentHashMap<String, String> urlAliasMap = new ConcurrentHashMap<String, String>();
    private final Map<String, List<ImageCallback>> inFlight = new HashMap<String, List<ImageCallback>>();
    private final ExecutorService executor;

    public static synchronized MaliBitmapLoader get(Context ctx) {
        if (instance == null) {
            instance = new MaliBitmapLoader(ctx.getApplicationContext());
        }
        return instance;
    }

    private MaliBitmapLoader(Context appCtx) {
        this.diskDir = new File(appCtx.getCacheDir(), "img_cache");
        if (!diskDir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            diskDir.mkdirs();
        }

        this.memCache = new LruCache<String, Bitmap>(MEM_CACHE_BYTES) {
            @Override
            protected int sizeOf(String key, Bitmap value) {
                if (value == null) return 1;
                return Math.max(1, value.getAllocationByteCount());
            }
        };

        this.executor = Executors.newFixedThreadPool(2, new ThreadFactory() {
            private int seq = 1;

            @Override
            public synchronized Thread newThread(final Runnable r) {
                Thread t = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
                        } catch (Throwable ignored) { }
                        r.run();
                    }
                }, "mali-bmp-" + (seq++));
                t.setDaemon(true);
                return t;
            }
        });

        executor.execute(new Runnable() {
            @Override
            public void run() {
                pruneDiskCacheIfNeeded();
            }
        });
    }

    /**
     * Looks up a pre-baked bitmap by exact variant key or raw source URL.
     */
    public Bitmap getCached(String key) {
        if (key == null || key.isEmpty()) return null;
        Bitmap direct = memCache.get(key);
        if (direct != null && !direct.isRecycled()) {
            return direct;
        }
        String mapped = urlAliasMap.get(key);
        if (mapped != null) {
            Bitmap aliased = memCache.get(mapped);
            if (aliased != null && !aliased.isRecycled()) {
                return aliased;
            }
        }
        return null;
    }

    /**
     * Downloads & pre-bakes a 1280x720 RGB_565 Cinema Hero backdrop with left (58%, 0xE8080A0F)
     * and bottom (48%, 0xF2080A0F) cinematic vignettes directly composited onto the bitmap.
     */
    public void loadHeroBackdrop(final String url, final ImageCallback cb) {
        if (url == null || url.isEmpty()) {
            deliverMain(cb, url, null);
            return;
        }
        final String cacheKey = "hero|" + url;
        Bitmap hit = memCache.get(cacheKey);
        if (hit != null && !hit.isRecycled()) {
            deliverMain(cb, url, hit);
            return;
        }
        enqueueLoad(cacheKey, url, cb, new BitmapProducer() {
            @Override
            public Bitmap produce(byte[] rawBytes) {
                Bitmap decoded = decodeDownsampled(rawBytes, HERO_W, HERO_H, Bitmap.Config.ARGB_8888);
                if (decoded == null) return null;
                try {
                    return bakeHeroVignette565(decoded);
                } finally {
                    if (!decoded.isRecycled()) decoded.recycle();
                }
            }
        });
    }

    /**
     * Downloads, center-crops to {@code widthPx x heightPx}, rounds corners to {@code radiusPx}
     * via {@link BitmapShader}, and optionally bakes a razor-sharp bottom typography scrim.
     */
    public void loadRoundedCard(final String url, final int widthPx, final int heightPx,
                                final int radiusPx, final boolean bottomScrim,
                                final ImageCallback cb) {
        final int w = Math.max(16, widthPx);
        final int h = Math.max(16, heightPx);
        final int r = Math.max(0, radiusPx);
        if (url == null || url.isEmpty()) {
            deliverMain(cb, url, null);
            return;
        }
        final String cacheKey = "card|" + w + "x" + h + "|" + r + "|" + (bottomScrim ? "1" : "0") + "|" + url;
        Bitmap hit = memCache.get(cacheKey);
        if (hit != null && !hit.isRecycled()) {
            deliverMain(cb, url, hit);
            return;
        }
        enqueueLoad(cacheKey, url, cb, new BitmapProducer() {
            @Override
            public Bitmap produce(byte[] rawBytes) {
                Bitmap decoded = decodeDownsampled(rawBytes, w, h, Bitmap.Config.ARGB_8888);
                if (decoded == null) return null;
                try {
                    return bakeRoundedBitmap(decoded, w, h, r, bottomScrim);
                } finally {
                    if (!decoded.isRecycled()) decoded.recycle();
                }
            }
        });
    }

    /**
     * Loads a transparent {@link Bitmap.Config#ARGB_8888} PNG movie/series title logo scaled
     * proportionally inside {@code maxWidthPx x maxHeightPx}.
     */
    public void loadLogo(final String url, final int maxWidthPx, final int maxHeightPx,
                         final ImageCallback cb) {
        final int maxW = Math.max(32, maxWidthPx);
        final int maxH = Math.max(24, maxHeightPx);
        if (url == null || url.isEmpty()) {
            deliverMain(cb, url, null);
            return;
        }
        final String cacheKey = "logo|" + maxW + "x" + maxH + "|" + url;
        Bitmap hit = memCache.get(cacheKey);
        if (hit != null && !hit.isRecycled()) {
            deliverMain(cb, url, hit);
            return;
        }
        enqueueLoad(cacheKey, url, cb, new BitmapProducer() {
            @Override
            public Bitmap produce(byte[] rawBytes) {
                Bitmap decoded = decodeDownsampled(rawBytes, maxW, maxH, Bitmap.Config.ARGB_8888);
                if (decoded == null) return null;
                int sw = decoded.getWidth();
                int sh = decoded.getHeight();
                if (sw <= 0 || sh <= 0) return decoded;
                float scale = Math.min(maxW / (float) sw, maxH / (float) sh);
                if (scale >= 0.98f && scale <= 1.05f) {
                    return decoded;
                }
                int tw = Math.max(1, Math.round(sw * scale));
                int th = Math.max(1, Math.round(sh * scale));
                Bitmap scaled = Bitmap.createScaledBitmap(decoded, tw, th, true);
                if (scaled != decoded && !decoded.isRecycled()) {
                    decoded.recycle();
                }
                return scaled;
            }
        });
    }

    /**
     * Synchronous helper for live {@code MediaSession} cover art or local app drawables.
     * Pre-bakes center-cropped rounded corners via {@link BitmapShader} + optional bottom 55% dark scrim.
     */
    public static Bitmap bakeRoundedBitmap(Bitmap src, int widthPx, int heightPx,
                                           int radiusPx, boolean bottomScrim) {
        if (src == null || src.isRecycled() || widthPx <= 0 || heightPx <= 0) {
            return null;
        }
        int sw = src.getWidth();
        int sh = src.getHeight();
        if (sw <= 0 || sh <= 0) return null;

        try {
            Bitmap out = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(out);
            RectF rect = new RectF(0f, 0f, widthPx, heightPx);
            float rad = Math.max(0f, radiusPx);

            // Center-crop transform matrix
            float scale = Math.max(widthPx / (float) sw, heightPx / (float) sh);
            float dx = (widthPx - sw * scale) * 0.5f;
            float dy = (heightPx - sh * scale) * 0.5f;
            Matrix shaderMatrix = new Matrix();
            shaderMatrix.setScale(scale, scale);
            shaderMatrix.postTranslate(dx, dy);

            BitmapShader shader = new BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            shader.setLocalMatrix(shaderMatrix);

            Paint imgPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
            imgPaint.setShader(shader);
            canvas.drawRoundRect(rect, rad, rad, imgPaint);

            if (bottomScrim) {
                Paint scrimPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
                scrimPaint.setShader(new LinearGradient(
                        0f, heightPx * 0.45f,
                        0f, heightPx,
                        new int[]{0x00000000, 0x7A090B10, 0xDF090B10},
                        new float[]{0f, 0.52f, 1f},
                        Shader.TileMode.CLAMP));
                canvas.drawRoundRect(rect, rad, rad, scrimPaint);
            }

            return out;
        } catch (OutOfMemoryError oom) {
            System.gc();
            return null;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Evicts all in-memory bitmaps cleanly when the launcher moves to background ({@code onStop} / {@code onTrimMemory}).
     */
    public void trimMemory() {
        urlAliasMap.clear();
        memCache.evictAll();
    }

    // =========================================================================================
    // Internal worker pipeline
    // =========================================================================================

    private interface BitmapProducer {
        Bitmap produce(byte[] rawBytes);
    }

    private void enqueueLoad(final String cacheKey, final String url,
                             final ImageCallback cb, final BitmapProducer producer) {
        synchronized (inFlight) {
            List<ImageCallback> waiters = inFlight.get(cacheKey);
            if (waiters != null) {
                if (cb != null) waiters.add(cb);
                return;
            }
            waiters = new ArrayList<ImageCallback>(2);
            if (cb != null) waiters.add(cb);
            inFlight.put(cacheKey, waiters);
        }

        executor.execute(new Runnable() {
            @Override
            public void run() {
                Bitmap result = null;
                try {
                    String netUrl = stripFragment(url);
                    byte[] raw = readOrDownloadBytes(netUrl);
                    if (raw != null && raw.length > 0) {
                        result = producer.produce(raw);
                    }
                    if (result != null && !result.isRecycled()) {
                        memCache.put(cacheKey, result);
                        urlAliasMap.put(url, cacheKey);
                    }
                } catch (OutOfMemoryError oom) {
                    trimMemory();
                    System.gc();
                } catch (Throwable ignored) { }

                final List<ImageCallback> callbacks;
                synchronized (inFlight) {
                    callbacks = inFlight.remove(cacheKey);
                }
                if (callbacks != null && !callbacks.isEmpty()) {
                    final Bitmap finalBmp = result;
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            for (int i = 0; i < callbacks.size(); i++) {
                                ImageCallback listener = callbacks.get(i);
                                if (listener != null) {
                                    listener.onLoaded(url, finalBmp);
                                }
                            }
                        }
                    });
                }
            }
        });
    }

    private void deliverMain(final ImageCallback cb, final String key, final Bitmap bmp) {
        if (cb == null) return;
        if (Looper.myLooper() == Looper.getMainLooper()) {
            cb.onLoaded(key, bmp);
        } else {
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    cb.onLoaded(key, bmp);
                }
            });
        }
    }

    /**
     * Composites the cinema hero backdrop at 1280x720 with left (58%) and bottom (48%) vignettes
     * and converts to opaque RGB_565 so Mali-400 renders 1 flat layer with zero alpha overdraw.
     */
    private static Bitmap bakeHeroVignette565(Bitmap src) {
        int sw = src.getWidth();
        int sh = src.getHeight();
        if (sw <= 0 || sh <= 0) return null;

        Bitmap work = Bitmap.createBitmap(HERO_W, HERO_H, Bitmap.Config.ARGB_8888);
        try {
            Canvas c = new Canvas(work);
            c.drawColor(0xFF080A0F);

            // Center-crop image across 1280x720
            float scale = Math.max(HERO_W / (float) sw, HERO_H / (float) sh);
            float dx = (HERO_W - sw * scale) * 0.5f;
            float dy = (HERO_H - sh * scale) * 0.5f;
            Matrix m = new Matrix();
            m.setScale(scale, scale);
            m.postTranslate(dx, dy);

            Paint bp = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
            c.drawBitmap(src, m, bp);

            Paint gradPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);

            // 1. Left-side cinema vignette across left 58% (0xE8080A0F -> transparent)
            float leftEnd = HERO_W * 0.58f;
            gradPaint.setShader(new LinearGradient(
                    0f, 0f, leftEnd, 0f,
                    new int[]{0xE8080A0F, 0xC4080A0F, 0x5C080A0F, 0x00080A0F},
                    new float[]{0f, 0.36f, 0.72f, 1f},
                    Shader.TileMode.CLAMP));
            c.drawRect(0f, 0f, leftEnd, HERO_H, gradPaint);

            // 2. Bottom-side shelf vignette across bottom 48% (0xF2080A0F -> transparent)
            float bottomStart = HERO_H * 0.52f;
            gradPaint.setShader(new LinearGradient(
                    0f, HERO_H, 0f, bottomStart,
                    new int[]{0xF2080A0F, 0xC2080A0F, 0x54080A0F, 0x00080A0F},
                    new float[]{0f, 0.38f, 0.74f, 1f},
                    Shader.TileMode.CLAMP));
            c.drawRect(0f, bottomStart, HERO_W, HERO_H, gradPaint);

            // 3. Subtle top status-bar protection (top 18%)
            float topEnd = HERO_H * 0.18f;
            gradPaint.setShader(new LinearGradient(
                    0f, 0f, 0f, topEnd,
                    new int[]{0x66080A0F, 0x00080A0F},
                    null,
                    Shader.TileMode.CLAMP));
            c.drawRect(0f, 0f, HERO_W, topEnd, gradPaint);

            Bitmap out565 = work.copy(Bitmap.Config.RGB_565, false);
            return out565 != null ? out565 : work;
        } finally {
            if (!work.isRecycled()) {
                work.recycle();
            }
        }
    }

    private static Bitmap decodeDownsampled(byte[] bytes, int reqW, int reqH, Bitmap.Config config) {
        if (bytes == null || bytes.length == 0) return null;
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;

        int sample = 1;
        int halfW = bounds.outWidth / 2;
        int halfH = bounds.outHeight / 2;
        while ((halfW / sample) >= reqW && (halfH / sample) >= reqH) {
            sample *= 2;
        }

        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = Math.max(1, sample);
        opts.inPreferredConfig = config;
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
    }

    private byte[] readOrDownloadBytes(String netUrl) {
        if (netUrl == null || netUrl.isEmpty()) return null;
        String hash = sha1Hex(netUrl);
        File diskFile = new File(diskDir, hash + ".bin");

        if (diskFile.exists() && diskFile.length() > 128) {
            byte[] cached = readFileBytes(diskFile);
            if (cached != null && cached.length > 128) {
                // Touch timestamp for LRU disk pruning
                //noinspection ResultOfMethodCallIgnored
                diskFile.setLastModified(System.currentTimeMillis());
                return cached;
            }
        }

        byte[] downloaded = downloadUrl(netUrl);
        if (downloaded != null && downloaded.length > 128) {
            writeFileAtomic(diskFile, downloaded);
        }
        return downloaded;
    }

    private static byte[] downloadUrl(String urlStr) {
        String current = urlStr;
        for (int hop = 0; hop < 4; hop++) {
            HttpURLConnection conn = null;
            try {
                URL u = new URL(current);
                conn = (HttpURLConnection) u.openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(6500);
                conn.setReadTimeout(9500);
                conn.setRequestProperty("User-Agent", "LiteStageTV/1.0 (Android 14; itel TV)");
                conn.setRequestProperty("Accept", "image/webp,image/apng,image/*,*/*;q=0.8");

                int code = conn.getResponseCode();
                if (code >= 300 && code < 400) {
                    String loc = conn.getHeaderField("Location");
                    if (loc == null || loc.isEmpty()) return null;
                    current = new URL(u, loc).toString();
                    continue;
                }
                if (code != 200) return null;

                InputStream in = conn.getInputStream();
                ByteArrayOutputStream baos = new ByteArrayOutputStream(32768);
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) {
                    baos.write(buf, 0, n);
                    if (baos.size() > MAX_DOWNLOAD_BYTES) {
                        in.close();
                        return null;
                    }
                }
                in.close();
                return baos.toByteArray();
            } catch (Throwable t) {
                return null;
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        return null;
    }

    private static byte[] readFileBytes(File f) {
        try (FileInputStream in = new FileInputStream(f);
             ByteArrayOutputStream out = new ByteArrayOutputStream((int) Math.min(f.length(), 262144))) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } catch (Throwable t) {
            return null;
        }
    }

    private void writeFileAtomic(File target, byte[] bytes) {
        File tmp = new File(diskDir, target.getName() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(bytes);
            out.flush();
        } catch (Throwable t) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            return;
        }
        if (!tmp.renameTo(target)) {
            //noinspection ResultOfMethodCallIgnored
            target.delete();
            //noinspection ResultOfMethodCallIgnored
            tmp.renameTo(target);
        }
    }

    private void pruneDiskCacheIfNeeded() {
        try {
            File[] files = diskDir.listFiles();
            if (files == null || files.length < 40) return;
            long total = 0L;
            for (File f : files) {
                if (f != null && f.isFile()) total += f.length();
            }
            if (total <= DISK_CACHE_MAX_BYTES) return;

            Arrays.sort(files, new Comparator<File>() {
                @Override
                public int compare(File a, File b) {
                    return Long.compare(a.lastModified(), b.lastModified());
                }
            });
            long targetBytes = (DISK_CACHE_MAX_BYTES * 70L) / 100L;
            for (File f : files) {
                if (total <= targetBytes) break;
                if (f != null && f.isFile()) {
                    long len = f.length();
                    if (f.delete()) total -= len;
                }
            }
        } catch (Throwable ignored) { }
    }

    private static String stripFragment(String url) {
        int hash = url.indexOf('#');
        return hash >= 0 ? url.substring(0, hash) : url;
    }

    private static String sha1Hex(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] dig = md.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(dig.length * 2);
            for (byte b : dig) {
                int v = b & 0xFF;
                if (v < 16) sb.append('0');
                sb.append(Integer.toHexString(v));
            }
            return sb.toString();
        } catch (Throwable t) {
            return Integer.toHexString(text.hashCode());
        }
    }
}
