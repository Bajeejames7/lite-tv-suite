package com.bajee.stagelauncher.data;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.TrafficStats;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.os.StatFs;
import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.FileReader;
import java.util.Locale;

/**
 * Lite Home's System + Internet monitor, ported: RAM / Swap / Disk percentages, RAM used/total,
 * and live downlink / uplink Mbps. Sampled every 3 s on a background HandlerThread (never the UI
 * thread) and only while the home screen is visible.
 */
public final class LiveStats {

    public static final class Sample {
        public int ramPct;
        public int swapPct;
        public int diskPct;
        public long ramUsedMb;
        public long ramTotalMb;
        public boolean online;
        public double downMbps;
        public double upMbps;

        public String ramText() {
            return ramTotalMb > 0 ? (ramUsedMb + " / " + ramTotalMb + " MB") : "";
        }

        public String downText() {
            return "\u2193 " + fmt(downMbps);
        }

        public String upText() {
            return "\u2191 " + fmt(upMbps);
        }

        private static String fmt(double mbps) {
            if (mbps >= 100.0) return String.format(Locale.US, "%.0f Mbps", mbps);
            return String.format(Locale.US, "%.1f Mbps", mbps);
        }
    }

    public interface Listener {
        void onStats(Sample s);
    }

    private static final long PERIOD_MS = 3000L;

    private final Context appCtx;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private HandlerThread thread;
    private Handler worker;
    private volatile boolean running = false;

    private long lastRx = -1L;
    private long lastTx = -1L;
    private long lastSampleMs = 0L;
    private double lastDown = 0.0;
    private double lastUp = 0.0;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            final Sample s = sample();
            main.post(new Runnable() {
                @Override
                public void run() {
                    if (running && listener != null) {
                        try { listener.onStats(s); } catch (Throwable ignored) { }
                    }
                }
            });
            if (running && worker != null) worker.postDelayed(this, PERIOD_MS);
        }
    };

    public LiveStats(Context ctx, Listener listener) {
        this.appCtx = ctx.getApplicationContext();
        this.listener = listener;
    }

    public void start() {
        if (running) return;
        running = true;
        try {
            if (thread == null) {
                thread = new HandlerThread("stage-stats", Process.THREAD_PRIORITY_BACKGROUND);
                thread.start();
                worker = new Handler(thread.getLooper());
            }
            worker.removeCallbacks(tick);
            worker.post(new Runnable() {
                @Override
                public void run() {
                    lastRx = -1L;
                    lastTx = -1L;
                    lastSampleMs = 0L;
                    lastDown = 0.0;
                    lastUp = 0.0;
                }
            });
            worker.post(tick);
        } catch (Throwable t) {
            running = false;
        }
    }

    /** Samples right now (e.g. after Boost RAM) without waiting for the next tick. */
    public void pokeNow() {
        if (running && worker != null) {
            worker.removeCallbacks(tick);
            worker.post(tick);
        }
    }

    public void stop() {
        running = false;
        if (worker != null) worker.removeCallbacks(tick);
    }

    public void shutdown() {
        stop();
        try {
            if (thread != null) thread.quitSafely();
        } catch (Throwable ignored) { }
        thread = null;
        worker = null;
    }

    private Sample sample() {
        Sample s = new Sample();
        long memTotal = 0, memAvail = 0, swapTotal = 0, swapFree = 0;
        try (BufferedReader br = new BufferedReader(new FileReader("/proc/meminfo"))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (line.startsWith("MemTotal:")) memTotal = parseKb(line);
                else if (line.startsWith("MemAvailable:")) memAvail = parseKb(line);
                else if (line.startsWith("SwapTotal:")) swapTotal = parseKb(line);
                else if (line.startsWith("SwapFree:")) swapFree = parseKb(line);
            }
        } catch (Throwable ignored) { }
        if (memTotal > 0) {
            long used = Math.max(0, memTotal - memAvail);
            s.ramPct = (int) Math.min(100, Math.round(used * 100.0 / memTotal));
            s.ramUsedMb = used / 1024L;
            s.ramTotalMb = memTotal / 1024L;
        }
        if (swapTotal > 0) {
            long su = Math.max(0, swapTotal - swapFree);
            s.swapPct = (int) Math.min(100, Math.round(su * 100.0 / swapTotal));
        }
        try {
            StatFs sf = new StatFs(Environment.getDataDirectory().getPath());
            long total = sf.getTotalBytes();
            long avail = sf.getAvailableBytes();
            if (total > 0) s.diskPct = (int) Math.min(100, Math.round((total - avail) * 100.0 / total));
        } catch (Throwable ignored) { }

        boolean online = false;
        try {
            ConnectivityManager cm = (ConnectivityManager) appCtx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                Network active = cm.getActiveNetwork();
                NetworkCapabilities nc = active != null ? cm.getNetworkCapabilities(active) : null;
                online = nc != null && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
            } else if (cm != null) {
                @SuppressWarnings("deprecation")
                android.net.NetworkInfo ni = cm.getActiveNetworkInfo();
                online = ni != null && ni.isConnected();
            }
        } catch (Throwable ignored) { }
        s.online = online;

        long now = SystemClock.uptimeMillis();
        long rx = TrafficStats.getTotalRxBytes();
        long tx = TrafficStats.getTotalTxBytes();
        if (rx >= 0 && tx >= 0 && lastRx >= 0 && lastSampleMs > 0 && now > lastSampleMs) {
            double dt = (now - lastSampleMs) / 1000.0;
            if (dt >= 0.5) {
                lastDown = Math.max(0.0, (rx - lastRx) * 8.0 / (dt * 1_000_000.0));
                lastUp = Math.max(0.0, (tx - lastTx) * 8.0 / (dt * 1_000_000.0));
            }
        }
        lastRx = rx;
        lastTx = tx;
        lastSampleMs = now;
        s.downMbps = lastDown;
        s.upMbps = lastUp;
        return s;
    }

    private static long parseKb(String line) {
        String[] parts = line.trim().split("\\s+");
        if (parts.length >= 2) {
            try { return Long.parseLong(parts[1]); } catch (Throwable ignored) { }
        }
        return 0L;
    }
}
