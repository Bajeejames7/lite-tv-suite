package com.bajee.tvlauncher;

import android.app.Service;
import android.content.Intent;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Process;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Runs in its own short-lived ":net" process. All HTTPS / TLS / JSON work happens here so the
 * home-screen process never loads Conscrypt, the cert store or socket buffers (several MB of
 * native heap that would otherwise stay resident forever). The process kills itself when idle.
 */
public final class NetService extends Service {

    static final String ACTION_DONE = "com.bajee.tvlauncher.NET_DONE";
    static final String EXTRA_WHAT = "what";
    static final String EXTRA_URL = "url";
    static final String EXTRA_OK = "ok";

    static final String WHAT_WEATHER = "weather";
    static final String WHAT_BING = "bing";
    static final String WHAT_WALLPAPER = "wallpaper";

    static final String FILE_WEATHER = "weather.txt";
    static final String FILE_BING = "bing.json";
    static final String FILE_WALLPAPER = "active_wallpaper.jpg";

    private static final double LAT = -0.5690;
    private static final double LON = 37.3260;

    private HandlerThread thread;
    private Handler worker;
    private final AtomicInteger pending = new AtomicInteger();

    @Override
    public void onCreate() {
        super.onCreate();
        thread = new HandlerThread("lite-net");
        thread.start();
        worker = new Handler(thread.getLooper());
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            maybeDie();
            return START_NOT_STICKY;
        }
        final String what = intent.getStringExtra(EXTRA_WHAT);
        final String url = intent.getStringExtra(EXTRA_URL);
        pending.incrementAndGet();
        worker.post(() -> {
            boolean ok = false;
            try {
                if (WHAT_WEATHER.equals(what)) ok = fetchWeather();
                else if (WHAT_BING.equals(what)) ok = fetchBingList();
                else if (WHAT_WALLPAPER.equals(what) && url != null) ok = downloadWallpaper(url);
            } catch (Throwable ignored) { }
            Intent done = new Intent(ACTION_DONE).setPackage(getPackageName());
            done.putExtra(EXTRA_WHAT, what);
            done.putExtra(EXTRA_OK, ok);
            sendBroadcast(done);
            if (pending.decrementAndGet() == 0) worker.postDelayed(this::maybeDie, 1500L);
        });
        return START_NOT_STICKY;
    }

    private void maybeDie() {
        if (pending.get() > 0) return;
        stopSelf();
        // Give the broadcast a moment to be dispatched, then free the whole process.
        new Handler(getMainLooper()).postDelayed(() -> Process.killProcess(Process.myPid()), 300L);
    }

    private String httpGet(String u, int readTimeout) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
        try {
            c.setConnectTimeout(6000);
            c.setReadTimeout(readTimeout);
            if (c.getResponseCode() != 200) return null;
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
            }
            return sb.toString();
        } finally {
            c.disconnect();
        }
    }

    private boolean fetchWeather() throws Exception {
        String body = httpGet(String.format(Locale.US,
                "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f&current_weather=true",
                LAT, LON), 6000);
        if (body == null) return false;
        JSONObject cur = new JSONObject(body).optJSONObject("current_weather");
        if (cur == null) return false;
        int temp = (int) Math.round(cur.optDouble("temperature", 22.0));
        int code = cur.optInt("weathercode", 2);
        String text = code + "|" + temp + "\u00B0  " + weatherCodeText(code);
        writeAtomic(FILE_WEATHER, text.getBytes(StandardCharsets.UTF_8));
        return true;
    }

    private boolean fetchBingList() throws Exception {
        String body = httpGet("https://www.bing.com/HPImageArchive.aspx?format=js&idx=0&n=8&mkt=en-US", 7000);
        if (body == null) return false;
        JSONArray imgs = new JSONObject(body).optJSONArray("images");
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
        writeAtomic(FILE_BING, out.toString().getBytes(StandardCharsets.UTF_8));
        return true;
    }

    private boolean downloadWallpaper(String u) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
        try {
            c.setConnectTimeout(6000);
            c.setReadTimeout(12000);
            if (c.getResponseCode() != 200) return false;
            File tmp = new File(getFilesDir(), FILE_WALLPAPER + ".tmp");
            try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(tmp)) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            }
            if (tmp.length() < 8192) { tmp.delete(); return false; }
            return tmp.renameTo(new File(getFilesDir(), FILE_WALLPAPER));
        } finally {
            c.disconnect();
        }
    }

    private void writeAtomic(String name, byte[] data) throws Exception {
        File tmp = new File(getFilesDir(), name + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(data);
        }
        tmp.renameTo(new File(getFilesDir(), name));
    }

    private static String weatherCodeText(int code) {
        if (code == 0) return "Clear";
        if (code <= 3) return "Partly cloudy";
        if (code <= 48) return "Foggy";
        if (code <= 67) return "Rain";
        if (code <= 77) return "Snow";
        if (code <= 82) return "Showers";
        return "Thunderstorms";
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        if (thread != null) thread.quitSafely();
        super.onDestroy();
    }
}
