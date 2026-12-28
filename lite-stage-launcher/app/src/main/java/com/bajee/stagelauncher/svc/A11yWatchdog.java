package com.bajee.stagelauncher.svc;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.view.accessibility.AccessibilityManager;

import java.util.List;

/**
 * Keeps the CH+/CH- BrightnessKeyService really bound, also while another app
 * (i-Cast, a player) is on screen. Ported from Lite Home.
 *
 * Android can leave the service "enabled" but unbound (after an app update, or
 * marked crashed after a low-memory kill). Our own static instance can stay set
 * in that state, so we ask the system for its bound services list instead.
 *
 * Step 1: drop our entry from enabled_accessibility_services and put it back
 * (also removes the retired Lite Home entry, keeps everything else).
 * Step 2: if that did not bind it, restart our own process. The system rebinds
 * StageMediaListener and the accessibility service into the fresh process, and
 * step 1 runs again there. Never while Lite Stage is on screen.
 *
 * Runs from StageMediaListener (bound in the background by the system) every 20 s
 * and from StageActivity.onResume. One shared state, so the two never fight.
 */
public final class A11yWatchdog {
    private static final String TAG = "A11yWatchdog";
    private static final String PREFS = "a11y_watchdog";
    private static final String KEY_LAST_RESTART = "last_restart_wall";

    /** Lite Home's old service entry; dropped so only one key handler exists. */
    private static final String OLD_SHORT_ID = "com.bajee.tvlauncher/.BrightnessKeyService";
    private static final String OLD_FULL_ID = "com.bajee.tvlauncher/com.bajee.tvlauncher.BrightnessKeyService";

    private static final long BOOT_GRACE_MS = 35_000L;    // let cold boot settle before touching a11y settings
    private static final long START_GRACE_MS = 12_000L;   // let the system bind on its own first
    private static final long REBIND_EVERY_MS = 45_000L;  // step 1 at most this often
    private static final long RESTART_AFTER_MS = 25_000L; // unbound this long after step 1 -> step 2
    private static final long RESTART_MIN_GAP_MS = 10 * 60_000L; // never restart-loop

    private static final long PROCESS_START = SystemClock.elapsedRealtime();
    private static long lastRebindAt = 0L;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private A11yWatchdog() { }

    /** True if the system lists BrightnessKeyService among its bound accessibility services. */
    public static boolean isBound(Context ctx) {
        try {
            AccessibilityManager am = (AccessibilityManager) ctx.getSystemService(Context.ACCESSIBILITY_SERVICE);
            if (am == null) return BrightnessKeyService.isConnected();
            List<AccessibilityServiceInfo> list =
                    am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK);
            if (list == null) return false;
            String want = BrightnessKeyService.class.getName();
            for (AccessibilityServiceInfo info : list) {
                if (info == null || info.getResolveInfo() == null) continue;
                ServiceInfo si = info.getResolveInfo().serviceInfo;
                if (si != null && ctx.getPackageName().equals(si.packageName) && want.equals(si.name)) return true;
            }
            return false;
        } catch (Throwable t) {
            return BrightnessKeyService.isConnected();
        }
    }

    private static int findProcess(Context ctx, String name) {
        try {
            android.app.ActivityManager am = (android.app.ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            List<android.app.ActivityManager.RunningAppProcessInfo> ps = am != null ? am.getRunningAppProcesses() : null;
            if (ps != null) {
                for (android.app.ActivityManager.RunningAppProcessInfo pi : ps) {
                    if (pi != null && name.equals(pi.processName)) return pi.pid;
                }
            }
        } catch (Throwable ignored) { }
        return -1;
    }

    /** Call on the main thread, every few seconds. Cheap when everything is fine. */
    public static void check(Context ctx) {
        final Context app = ctx.getApplicationContext();
        long now = SystemClock.elapsedRealtime();
        if (now < BOOT_GRACE_MS || now - PROCESS_START < START_GRACE_MS) return;
        if (isBound(app)) return;

        final String pkg = app.getPackageName();
        // The service lives in the .svc sub-package, so the short form is "/.svc.BrightnessKeyService".
        final String shortId = pkg + "/.svc.BrightnessKeyService";
        final String fullId = pkg + "/" + BrightnessKeyService.class.getName();
        String cur;
        try {
            cur = Settings.Secure.getString(app.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        } catch (Throwable t) {
            return;
        }
        boolean listed = cur != null && (cur.contains(shortId) || cur.contains(fullId));

        // Step 2: step 1 already ran and it is still unbound. Not while Home is in front.
        if (lastRebindAt != 0L && now - lastRebindAt > RESTART_AFTER_MS && now - lastRebindAt < REBIND_EVERY_MS
                && !BrightnessKeyService.isLauncherResumed()) {
            SharedPreferences p = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            long wall = System.currentTimeMillis();
            if (wall - p.getLong(KEY_LAST_RESTART, 0L) > RESTART_MIN_GAP_MS) {
                p.edit().putLong(KEY_LAST_RESTART, wall).commit();
                Log.w(TAG, "BrightnessKeyService still unbound after rebind, restarting its :keys process");
                int keysPid = findProcess(app, app.getPackageName() + ":keys");
                if (keysPid > 0) {
                    Process.killProcess(keysPid);
                    lastRebindAt = 0L; // rebind again once it is gone
                    return;
                }
                Process.killProcess(Process.myPid());
                return;
            }
        }
        if (now - lastRebindAt < REBIND_EVERY_MS) return;
        lastRebindAt = now;

        // Step 1: remove our entry (if any) and Lite Home's, then always put ours back.
        StringBuilder rest = new StringBuilder();
        if (cur != null) {
            for (String part : cur.split(":")) {
                if (part.isEmpty() || part.equals(shortId) || part.equals(fullId)
                        || part.equals(OLD_SHORT_ID) || part.equals(OLD_FULL_ID)) continue;
                if (rest.length() > 0) rest.append(':');
                rest.append(part);
            }
        }
        final String without = rest.toString();
        final String with = without.isEmpty() ? fullId : without + ":" + fullId;
        Log.w(TAG, "BrightnessKeyService unbound (listed=" + listed + "), re-adding");
        try {
            if (listed) {
                Settings.Secure.putString(app.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, without);
            }
        } catch (Throwable ignored) {
        } finally {
            MAIN.postDelayed(() -> {
                try {
                    Settings.Secure.putString(app.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, with);
                    Settings.Secure.putInt(app.getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, 1);
                } catch (Throwable ignored) { }
            }, listed ? 700L : 0L);
        }
    }
}
