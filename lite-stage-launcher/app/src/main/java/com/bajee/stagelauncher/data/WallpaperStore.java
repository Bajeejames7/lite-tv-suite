package com.bajee.stagelauncher.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;

import com.bajee.stagelauncher.R;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/**
 * Lite Home's wallpaper engine for Lite Stage: Bing Daily HD list, Next wallpaper, auto-change
 * (15 min / 30 min / 1 h / Daily / Off) and Restore built-in. All network + decoding runs on one
 * background thread; bitmaps are decoded scaled (about 960 px wide) in RGB_565.
 */
public final class WallpaperStore {

    /** Main thread. A slideshow photo the caller now owns, or null when none could be had. */
    public interface SlideCallback {
        void onSlide(Bitmap bmp);
    }

    public interface Listener {
        /** Main thread. A fresh bitmap the caller now owns (recycle the old one yourself). */
        void onWallpaperDecoded(Bitmap bmp);

        /** Main thread. Short user-facing status text. */
        void onWallpaperMessage(String msg);
    }

    private static final String PREFS = "lite_stage_wallpaper";
    private static final String KEY_INDEX = "wp_index";
    private static final String KEY_AUTO_MIN = "wp_auto_min";
    private static final String KEY_LAST_SWAP = "wp_last_swap";
    private static final String KEY_SLIDE = "wp_slide_idx";
    private static final String FILE_LIST = "bing.json";
    private static final String FILE_ACTIVE = "active_wallpaper.jpg";
    private static final long LIST_TTL_MS = 12L * 60L * 60L * 1000L;
    private static final int TARGET_W = 1920; // native TV width: home wallpaper stays sharp

    public static final int[] AUTO_VALUES = {15, 30, 60, 1440, 0};
    public static final String[] AUTO_LABELS = {"Every 15 minutes", "Every 30 minutes", "Every 1 hour", "Daily", "Off (manual only)"};

    private final Context appCtx;
    private final Listener listener;
    private final SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker;
    private volatile boolean busy = false;

    public WallpaperStore(Context ctx, Listener listener) {
        this.appCtx = ctx.getApplicationContext();
        this.listener = listener;
        this.prefs = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        this.worker = Executors.newSingleThreadExecutor(new ThreadFactory() {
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
                }, "stage-wallpaper");
                t.setDaemon(true);
                return t;
            }
        });
    }

    public int getAutoMinutes() {
        return prefs.getInt(KEY_AUTO_MIN, 30);
    }

    public String getAutoLabel() {
        int m = getAutoMinutes();
        if (m <= 0) return "Off";
        if (m < 60) return "Every " + m + " min";
        if (m == 60) return "Every 1 hour";
        return "Daily";
    }

    public void setAutoMinutes(int minutes) {
        prefs.edit().putInt(KEY_AUTO_MIN, minutes).putLong(KEY_LAST_SWAP, System.currentTimeMillis()).apply();
    }

    /** Decode the active wallpaper (downloaded Bing image, else the built-in one). */
    public void loadCurrentAsync() {
        post(new Runnable() {
            @Override
            public void run() {
                deliver(decodeActive());
            }
        });
    }

    public void nextWallpaper(final boolean silent) {
        if (busy) {
            if (!silent) message("Wallpaper already loading\u2026");
            return;
        }
        busy = true;
        if (!silent) message("Loading HD wallpaper\u2026");
        post(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONArray arr = readList();
                    if (arr == null || arr.length() == 0 || listIsStale()) {
                        if (fetchBingList()) arr = readList();
                    }
                    if (arr == null || arr.length() == 0) {
                        if (!silent) message("Couldn't reach the wallpaper server");
                        return;
                    }
                    int idx = (prefs.getInt(KEY_INDEX, -1) + 1) % arr.length();
                    prefs.edit().putInt(KEY_INDEX, idx).putLong(KEY_LAST_SWAP, System.currentTimeMillis()).apply();
                    JSONObject item = arr.getJSONObject(idx);
                    if (!download(item.getString("url"))) {
                        if (!silent) message("Couldn't download wallpaper (offline?)");
                        return;
                    }
                    Bitmap b = decodeActive();
                    deliver(b);
                    if (!silent && b != null) message(item.optString("title", "HD wallpaper"));
                } catch (Throwable t) {
                    if (!silent) message("Couldn't change wallpaper");
                } finally {
                    busy = false;
                }
            }
        });
    }

    public void restoreBuiltIn() {
        post(new Runnable() {
            @Override
            public void run() {
                try {
                    new File(appCtx.getFilesDir(), FILE_ACTIVE).delete();
                } catch (Throwable ignored) { }
                deliver(decodeActive());
                message("Built-in wallpaper restored");
            }
        });
    }

    /**
     * Next photo for the resting-screen slideshow. Photos come from the same Bing HD list,
     * are cached on disk (max 8, ~300 KB each) so each one downloads only once, and decode
     * to RGB_565 at 960 px wide (~1 MB). Works offline from the cache.
     */
    public void nextSlideAsync(final SlideCallback cb) {
        post(new Runnable() {
            @Override
            public void run() {
                Bitmap out = null;
                try {
                    File dir = new File(appCtx.getFilesDir(), "slides");
                    if (!dir.isDirectory()) dir.mkdirs();
                    JSONArray arr = readList();
                    if (arr == null || arr.length() == 0 || listIsStale()) {
                        if (fetchBingList()) arr = readList();
                    }
                    int n = arr != null ? arr.length() : 0;
                    int start = prefs.getInt(KEY_SLIDE, -1);
                    for (int k = 1; k <= Math.max(n, 1) && out == null; k++) {
                        File f;
                        int idx = n > 0 ? (start + k) % n : -1;
                        if (idx >= 0) {
                            String url = arr.getJSONObject(idx).getString("url");
                            f = new File(dir, "s" + Integer.toHexString(url.hashCode()) + ".jpg");
                            if (!f.exists() || f.length() < 8192) {
                                if (!downloadTo(url, f)) continue;
                                trimSlides(dir, f);
                            }
                            prefs.edit().putInt(KEY_SLIDE, idx).apply();
                        } else {
                            // No list (offline, first run): cycle what is already cached
                            File[] all = dir.listFiles();
                            if (all == null || all.length == 0) break;
                            java.util.Arrays.sort(all);
                            int i = (start + 1) % all.length;
                            prefs.edit().putInt(KEY_SLIDE, i).apply();
                            f = all[i];
                        }
                        out = decodeFile(f);
                    }
                } catch (Throwable ignored) { }
                final Bitmap b = out;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            cb.onSlide(b);
                        } catch (Throwable t) {
                            if (b != null && !b.isRecycled()) b.recycle();
                        }
                    }
                });
            }
        });
    }

    /** Slideshow photos: native 1920x1080 in full 32-bit colour (no banding in skies). ~8 MB. */
    private Bitmap decodeFile(File f) {
        try {
            BitmapFactory.Options b = new BitmapFactory.Options();
            b.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getAbsolutePath(), b);
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inPreferredConfig = Bitmap.Config.ARGB_8888;
            o.inSampleSize = b.outWidth > 2400 ? 2 : 1;
            return BitmapFactory.decodeFile(f.getAbsolutePath(), o);
        } catch (Throwable t) {
            return null;
        }
    }

    private void trimSlides(File dir, File keep) {
        File[] all = dir.listFiles();
        if (all == null || all.length <= 8) return;
        java.util.Arrays.sort(all, new java.util.Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return Long.compare(a.lastModified(), b.lastModified());
            }
        });
        for (int i = 0; i < all.length - 8; i++) {
            if (!all[i].equals(keep)) all[i].delete();
        }
    }

    private boolean downloadTo(String u, File dst) {
        HttpURLConnection c = null;
        File tmp = new File(dst.getPath() + ".tmp");
        try {
            c = (HttpURLConnection) new URL(u).openConnection();
            c.setConnectTimeout(6000);
            c.setReadTimeout(12000);
            if (c.getResponseCode() != 200) return false;
            try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(tmp)) {
                byte[] buf = new byte[16384];
                int r;
                while ((r = in.read(buf)) != -1) out.write(buf, 0, r);
            }
            if (tmp.length() < 8192) {
                tmp.delete();
                return false;
            }
            dst.delete();
            return tmp.renameTo(dst);
        } catch (Throwable t) {
            try { tmp.delete(); } catch (Throwable ignored) { }
            return false;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** Call from a periodic UI tick: rotates when the auto-change interval has passed. */
    public void maybeAutoRotate() {
        int mins = getAutoMinutes();
        if (mins <= 0) return;
        long now = System.currentTimeMillis();
        long last = prefs.getLong(KEY_LAST_SWAP, 0L);
        if (last == 0L) {
            prefs.edit().putLong(KEY_LAST_SWAP, now).apply();
            return;
        }
        if (now - last >= mins * 60_000L) {
            prefs.edit().putLong(KEY_LAST_SWAP, now).apply();
            nextWallpaper(true);
        }
    }

    // ------------------------------------------------------------------------------------

    private void post(Runnable r) {
        try {
            worker.execute(r);
        } catch (Throwable ignored) { }
    }

    private void deliver(final Bitmap b) {
        if (b == null) return;
        main.post(new Runnable() {
            @Override
            public void run() {
                if (listener != null) {
                    try {
                        listener.onWallpaperDecoded(b);
                    } catch (Throwable ignored) { }
                } else if (!b.isRecycled()) {
                    b.recycle();
                }
            }
        });
    }

    private void message(final String msg) {
        main.post(new Runnable() {
            @Override
            public void run() {
                if (listener != null) {
                    try { listener.onWallpaperMessage(msg); } catch (Throwable ignored) { }
                }
            }
        });
    }

    private boolean listIsStale() {
        File f = new File(appCtx.getFilesDir(), FILE_LIST);
        return !f.exists() || System.currentTimeMillis() - f.lastModified() > LIST_TTL_MS;
    }

    private JSONArray readList() {
        try {
            File f = new File(appCtx.getFilesDir(), FILE_LIST);
            if (!f.exists() || f.length() > 64 * 1024) return null;
            byte[] buf = new byte[(int) f.length()];
            try (FileInputStream in = new FileInputStream(f)) {
                int off = 0, n;
                while (off < buf.length && (n = in.read(buf, off, buf.length - off)) > 0) off += n;
            }
            return new JSONArray(new String(buf, StandardCharsets.UTF_8));
        } catch (Throwable t) {
            return null;
        }
    }

    private boolean fetchBingList() {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL("https://www.bing.com/HPImageArchive.aspx?format=js&idx=0&n=8&mkt=en-US").openConnection();
            c.setConnectTimeout(6000);
            c.setReadTimeout(7000);
            c.setRequestProperty("User-Agent", "LiteStage/1.0 (AndroidTV)");
            if (c.getResponseCode() != 200) return false;
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
            }
            JSONArray imgs = new JSONObject(sb.toString()).optJSONArray("images");
            if (imgs == null) return false;
            JSONArray out = new JSONArray();
            for (int i = 0; i < imgs.length(); i++) {
                JSONObject im = imgs.optJSONObject(i);
                if (im == null) continue;
                String ub = im.optString("urlbase", "");
                if (ub.isEmpty()) continue;
                JSONObject item = new JSONObject();
                item.put("title", im.optString("title", "Scenic"));
                item.put("url", "https://www.bing.com" + ub + "_1920x1080.jpg");
                out.put(item);
            }
            if (out.length() == 0) return false;
            writeAtomic(FILE_LIST, out.toString().getBytes(StandardCharsets.UTF_8));
            return true;
        } catch (Throwable t) {
            return false;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private boolean download(String u) {
        HttpURLConnection c = null;
        File tmp = new File(appCtx.getFilesDir(), FILE_ACTIVE + ".tmp");
        try {
            c = (HttpURLConnection) new URL(u).openConnection();
            c.setConnectTimeout(6000);
            c.setReadTimeout(12000);
            if (c.getResponseCode() != 200) return false;
            try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(tmp)) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            }
            if (tmp.length() < 8192) {
                tmp.delete();
                return false;
            }
            File dst = new File(appCtx.getFilesDir(), FILE_ACTIVE);
            dst.delete();
            return tmp.renameTo(dst);
        } catch (Throwable t) {
            try { tmp.delete(); } catch (Throwable ignored) { }
            return false;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private void writeAtomic(String name, byte[] data) throws Exception {
        File tmp = new File(appCtx.getFilesDir(), name + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(data);
        }
        File dst = new File(appCtx.getFilesDir(), name);
        dst.delete();
        tmp.renameTo(dst);
    }

    private Bitmap decodeActive() {
        try {
            File f = new File(appCtx.getFilesDir(), FILE_ACTIVE);
            if (f.exists() && f.length() >= 4096) {
                BitmapFactory.Options b = new BitmapFactory.Options();
                b.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(f.getAbsolutePath(), b);
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inPreferredConfig = Bitmap.Config.RGB_565;
                o.inSampleSize = sampleFor(b.outWidth);
                Bitmap bmp = BitmapFactory.decodeFile(f.getAbsolutePath(), o);
                if (bmp != null) return bmp;
            }
        } catch (Throwable ignored) { }
        try {
            BitmapFactory.Options b = new BitmapFactory.Options();
            b.inJustDecodeBounds = true;
            BitmapFactory.decodeResource(appCtx.getResources(), R.drawable.wallpaper_default, b);
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inPreferredConfig = Bitmap.Config.RGB_565;
            o.inScaled = false;
            o.inSampleSize = sampleFor(b.outWidth);
            return BitmapFactory.decodeResource(appCtx.getResources(), R.drawable.wallpaper_default, o);
        } catch (Throwable t) {
            return null;
        }
    }

    private static int sampleFor(int width) {
        int sample = 1;
        while (width > 0 && width / (sample * 2) >= TARGET_W) sample *= 2;
        return sample;
    }
}
