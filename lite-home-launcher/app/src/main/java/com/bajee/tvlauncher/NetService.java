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
            c.setRequestProperty("User-Agent", "LiteTVLauncher/3.18 (AndroidTV; Kutus)");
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

    /**
     * Fetches accurate local weather for Kutus, Kirinyaga, Kenya:
     * 1. Primary: MET Norway (Yr.no) ECMWF high-resolution locationforecast (accurate rain thresholds).
     * 2. Fallback: Open-Meteo current observation with <0.25mm trace-drizzle noise filtering.
     */
    private boolean fetchWeather() throws Exception {
        if (fetchWeatherMetNorway()) return true;
        return fetchWeatherOpenMeteo();
    }

    private boolean fetchWeatherMetNorway() {
        try {
            String body = httpGet(String.format(Locale.US,
                    "https://api.met.no/weatherapi/locationforecast/2.0/compact?lat=%.4f&lon=%.4f",
                    LAT, LON), 7000);
            if (body == null) return false;
            JSONArray ts = new JSONObject(body)
                    .getJSONObject("properties")
                    .getJSONArray("timeseries");
            if (ts.length() == 0) return false;

            // Pick the timeseries slot closest to now (UTC)
            long nowMs = System.currentTimeMillis();
            java.text.SimpleDateFormat iso = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
            iso.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
            JSONObject best = ts.getJSONObject(0);
            long bestDiff = Long.MAX_VALUE;
            int limit = Math.min(ts.length(), 6);
            for (int i = 0; i < limit; i++) {
                JSONObject item = ts.getJSONObject(i);
                try {
                    java.util.Date dt = iso.parse(item.optString("time", ""));
                    if (dt != null) {
                        long diff = Math.abs(dt.getTime() - nowMs);
                        if (diff < bestDiff) {
                            bestDiff = diff;
                            best = item;
                        }
                    }
                } catch (Exception ignored) { }
            }

            JSONObject data = best.getJSONObject("data");
            JSONObject details = data.getJSONObject("instant").getJSONObject("details");
            double tempVal = details.optDouble("air_temperature", Double.NaN);
            if (Double.isNaN(tempVal)) return false;
            double cloudPct = details.optDouble("cloud_area_fraction", 50.0);

            String sym = "";
            double precip = 0.0;
            JSONObject next1 = data.optJSONObject("next_1_hours");
            if (next1 == null) next1 = data.optJSONObject("next_6_hours");
            if (next1 != null) {
                JSONObject sum = next1.optJSONObject("summary");
                if (sum != null) sym = sum.optString("symbol_code", "");
                JSONObject nd = next1.optJSONObject("details");
                if (nd != null) precip = nd.optDouble("precipitation_amount", 0.0);
            }

            int code = metSymbolToWmo(sym, precip, cloudPct);
            int temp = (int) Math.round(tempVal);
            String text = code + "|" + temp + "\u00B0  " + weatherCodeText(code);
            writeAtomic(FILE_WEATHER, text.getBytes(StandardCharsets.UTF_8));
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private boolean fetchWeatherOpenMeteo() throws Exception {
        String body = httpGet(String.format(Locale.US,
                "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f&current=temperature_2m,weather_code,precipitation,cloud_cover&timezone=auto",
                LAT, LON), 6000);
        if (body == null) return false;
        JSONObject root = new JSONObject(body);
        JSONObject cur = root.optJSONObject("current");
        if (cur == null || !cur.has("temperature_2m")) return false;
        double tempVal = cur.optDouble("temperature_2m", 22.0);
        int code = cur.optInt("weather_code", 2);
        double precip = cur.optDouble("precipitation", 0.0);
        double cloudPct = cur.optDouble("cloud_cover", 50.0);

        // Ignore bogus <0.25mm model drizzle/rain noise; fall back to actual cloud cover
        if ((code >= 51 && code <= 67 || code >= 80 && code <= 82) && precip < 0.25) {
            code = cloudToWmo(cloudPct);
        }
        int temp = (int) Math.round(tempVal);
        String text = code + "|" + temp + "\u00B0  " + weatherCodeText(code);
        writeAtomic(FILE_WEATHER, text.getBytes(StandardCharsets.UTF_8));
        return true;
    }

    private static int metSymbolToWmo(String sym, double precip, double cloudPct) {
        String s = (sym != null) ? sym.toLowerCase(Locale.US) : "";
        if (s.contains("thunder")) return 95;
        if (s.contains("heavyrain") || s.contains("rain")) {
            if (precip < 0.2 && s.contains("light")) return cloudToWmo(cloudPct);
            return s.contains("shower") ? 80 : 61;
        }
        if (s.contains("sleet") || s.contains("snow")) return 71;
        if (s.contains("fog")) return 45;
        if (s.contains("partlycloudy") || s.contains("fair")) return 2;
        if (s.contains("cloudy")) return 3;
        if (s.contains("clearsky")) return 0;
        return cloudToWmo(cloudPct);
    }

    private static int cloudToWmo(double cloudPct) {
        if (cloudPct >= 78.0) return 3;
        if (cloudPct >= 28.0) return 2;
        return 0;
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
        if (code <= 2) return "Partly cloudy";
        if (code == 3) return "Cloudy";
        if (code <= 48) return "Foggy";
        if (code <= 55) return "Drizzle";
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
