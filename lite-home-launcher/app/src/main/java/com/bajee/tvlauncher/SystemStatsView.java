package com.bajee.tvlauncher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.TrafficStats;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.os.SystemClock;
import android.view.View;

import java.io.BufferedReader;
import java.io.FileReader;
import java.util.Locale;

/**
 * Ultra-lightweight single-View System Monitor Widget (RAM / Swap / Disk gauges, uptime, live net KB/s).
 * Zero allocations in onDraw(), pauses completely when launcher is in background.
 */
public final class SystemStatsView extends View {

    private final float d;
    private final Paint cardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dividerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint titlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint memSubPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint subPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pctPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint lblPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint netLblPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dlPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ulPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final RectF cardRect = new RectF();
    private final RectF ringRect = new RectF();
    private final ConnectivityManager connMgr;

    private int ramPct = 0;
    private int swapPct = 0;
    private int diskPct = 0;
    private long ramUsedMb = 0;
    private long ramTotalMb = 0;
    private String uptimeStr = "up 0m";
    private String dlStr = "\u2193 0.0 KB/s";
    private String ulStr = "\u2191 0.0 KB/s";
    private String ramFootStr = "";
    private boolean netOnline = true;
    private String netLabel = "Internet";

    private long lastRx = -1L;
    private long lastTx = -1L;
    private long lastSampleMs = 0L;

    public SystemStatsView(Context ctx) {
        super(ctx);
        d = ctx.getResources().getDisplayMetrics().density;
        connMgr = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);

        cardPaint.setColor(Color.parseColor("#C20B101C"));
        cardPaint.setStyle(Paint.Style.FILL);

        borderPaint.setColor(Color.parseColor("#54FFFFFF"));
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(1.2f * d);

        dividerPaint.setColor(Color.parseColor("#2BFFFFFF"));
        dividerPaint.setStrokeWidth(1f * d);

        dotPaint.setStyle(Paint.Style.FILL);

        trackPaint.setColor(Color.parseColor("#38FFFFFF"));
        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStrokeWidth(4.0f * d);

        arcPaint.setStyle(Paint.Style.STROKE);
        arcPaint.setStrokeWidth(4.0f * d);
        arcPaint.setStrokeCap(Paint.Cap.ROUND);

        titlePaint.setColor(Color.WHITE);
        titlePaint.setTextSize(12.5f * d);
        titlePaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));

        memSubPaint.setColor(Color.parseColor("#9EB4D1"));
        memSubPaint.setTextSize(10f * d);

        subPaint.setColor(Color.parseColor("#CCDAE8"));
        subPaint.setTextSize(11f * d);
        subPaint.setTextAlign(Paint.Align.RIGHT);

        pctPaint.setColor(Color.WHITE);
        pctPaint.setTextSize(11.5f * d);
        pctPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        pctPaint.setTextAlign(Paint.Align.CENTER);

        lblPaint.setColor(Color.parseColor("#D4E0F0"));
        lblPaint.setTextSize(10f * d);
        lblPaint.setTextAlign(Paint.Align.CENTER);

        netLblPaint.setColor(Color.parseColor("#F0F6FF"));
        netLblPaint.setTextSize(11f * d);
        netLblPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));

        dlPaint.setColor(Color.parseColor("#6CF2C2"));
        dlPaint.setTextSize(10.5f * d);
        dlPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        dlPaint.setTextAlign(Paint.Align.RIGHT);

        ulPaint.setColor(Color.parseColor("#E8B838"));
        ulPaint.setTextSize(10.5f * d);
        ulPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        ulPaint.setTextAlign(Paint.Align.RIGHT);

        refreshStats();
    }

    public int getRamFreeMb() {
        return (int) Math.max(0, ramTotalMb - ramUsedMb);
    }

    public void refreshStats() {
        // 1. Read /proc/meminfo for exact RAM & Swap
        long memTotal = 0, memAvail = 0, swapTotal = 0, swapFree = 0;
        try (BufferedReader br = new BufferedReader(new FileReader("/proc/meminfo"))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (line.startsWith("MemTotal:")) memTotal = parseKb(line);
                else if (line.startsWith("MemAvailable:")) memAvail = parseKb(line);
                else if (line.startsWith("SwapTotal:")) swapTotal = parseKb(line);
                else if (line.startsWith("SwapFree:")) swapFree = parseKb(line);
            }
        } catch (Exception ignored) { }

        if (memTotal > 0) {
            long used = Math.max(0, memTotal - memAvail);
            ramPct = (int) Math.min(100, Math.round(used * 100.0 / memTotal));
            ramUsedMb = used / 1024L;
            ramTotalMb = memTotal / 1024L;
            ramFootStr = ramUsedMb + "M / " + ramTotalMb + "M";
        }
        if (swapTotal > 0) {
            long swapUsed = Math.max(0, swapTotal - swapFree);
            swapPct = (int) Math.min(100, Math.round(swapUsed * 100.0 / swapTotal));
        } else {
            swapPct = 0;
        }

        // 2. Disk usage
        try {
            StatFs sf = new StatFs(Environment.getDataDirectory().getPath());
            long total = sf.getTotalBytes();
            long avail = sf.getAvailableBytes();
            if (total > 0) {
                diskPct = (int) Math.min(100, Math.round((total - avail) * 100.0 / total));
            }
        } catch (Exception ignored) { }

        // 3. Uptime
        long mins = SystemClock.elapsedRealtime() / 60000L;
        long hrs = mins / 60L;
        long rem = mins % 60L;
        uptimeStr = hrs > 0 ? ("up " + hrs + "h " + rem + "m") : ("up " + rem + "m");

        // 4. Live Internet status + Downlink / Uplink speeds
        boolean online = false;
        try {
            if (connMgr != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                Network active = connMgr.getActiveNetwork();
                NetworkCapabilities nc = (active != null) ? connMgr.getNetworkCapabilities(active) : null;
                online = (nc != null) && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
            }
        } catch (Throwable ignored) { }
        netOnline = online;
        netLabel = online ? "Internet" : "Offline";

        long now = SystemClock.uptimeMillis();
        long rx = TrafficStats.getTotalRxBytes();
        long tx = TrafficStats.getTotalTxBytes();
        if (rx >= 0 && tx >= 0 && lastRx >= 0 && lastSampleMs > 0 && now > lastSampleMs) {
            double dt = (now - lastSampleMs) / 1000.0;
            double downKbs = Math.max(0, (rx - lastRx) / 1024.0 / dt);
            double upKbs = Math.max(0, (tx - lastTx) / 1024.0 / dt);
            dlStr = "\u2193 " + fmtRate(downKbs);
            ulStr = "\u2191 " + fmtRate(upKbs);
        }
        lastRx = rx;
        lastTx = tx;
        lastSampleMs = now;

        invalidate();
    }

    private static String fmtRate(double kbs) {
        if (kbs >= 1024.0) return String.format(Locale.US, "%.1f MB/s", kbs / 1024.0);
        return String.format(Locale.US, "%.1f KB/s", kbs);
    }

    private static long parseKb(String line) {
        String[] parts = line.trim().split("\\s+");
        if (parts.length >= 2) {
            try { return Long.parseLong(parts[1]); } catch (Exception ignored) { }
        }
        return 0L;
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;

        float pad = 1f * d;
        float rad = 18f * d;
        cardRect.set(pad, pad, w - pad, h - pad);
        cardPaint.setColor(Color.parseColor("#C20B101C"));
        c.drawRoundRect(cardRect, rad, rad, cardPaint);
        borderPaint.setColor(Color.parseColor("#54FFFFFF"));
        c.drawRoundRect(cardRect, rad, rad, borderPaint);

        // Header: System · RAM MB   |   uptime
        float hx = 14f * d;
        float hy = 17.5f * d;
        c.drawText("System", hx, hy, titlePaint);
        if (!ramFootStr.isEmpty()) {
            c.drawText("\u00B7  " + ramFootStr, hx + 49f * d, hy - 0.5f * d, memSubPaint);
        }
        c.drawText(uptimeStr, w - hx, hy, subPaint);

        // 3 Circular Gauges: RAM (emerald/coral), Swap (sky blue), Disk (amber)
        float cy = 46f * d;
        float r = 17f * d;
        float c1 = w * 0.20f;
        float c2 = w * 0.50f;
        float c3 = w * 0.80f;

        drawGauge(c, c1, cy, r, ramPct, ramPct >= 78 ? Color.parseColor("#FF7A6B") : Color.parseColor("#6CF2C2"), "RAM");
        drawGauge(c, c2, cy, r, swapPct, Color.parseColor("#79B8FF"), "Swap");
        drawGauge(c, c3, cy, r, diskPct, Color.parseColor("#FFC66B"), "Disk");

        // Crisp divider separating the dedicated Internet uplink/downlink section
        float divY = h - 27f * d;
        c.drawLine(hx, divY, w - hx, divY, dividerPaint);

        // Dedicated Internet section: [dot] Internet    ↓ Downlink   ↑ Uplink
        float iy = h - 9.5f * d;
        dotPaint.setColor(netOnline ? Color.parseColor("#34E89E") : Color.parseColor("#FF6B6B"));
        c.drawCircle(hx + 3.5f * d, iy - 3.6f * d, 3.2f * d, dotPaint);
        c.drawText(netLabel, hx + 11f * d, iy, netLblPaint);

        c.drawText(ulStr, w - hx, iy, ulPaint);
        float ulW = ulPaint.measureText(ulStr);
        c.drawText(dlStr, w - hx - ulW - 12f * d, iy, dlPaint);
    }

    private void drawGauge(Canvas c, float cx, float cy, float r, int pct, int color, String label) {
        ringRect.set(cx - r, cy - r, cx + r, cy + r);
        c.drawArc(ringRect, 0f, 360f, false, trackPaint);
        arcPaint.setColor(color);
        float sweep = Math.max(4f, pct * 3.6f);
        c.drawArc(ringRect, -90f, sweep, false, arcPaint);

        c.drawText(pct + "%", cx, cy + 4.0f * d, pctPaint);
        c.drawText(label, cx, cy + r + 12.5f * d, lblPaint);
    }
}
