package com.bajee.stagelauncher.data;

import android.os.Handler;
import android.os.Looper;
import android.service.notification.NotificationListenerService;

import com.bajee.stagelauncher.svc.A11yWatchdog;

/**
 * Lightweight empty NotificationListenerService that grants Lite Stage read access
 * to active MediaSessions (Spotify TV, SmartTube, Plex, etc.) on Android 14 low-RAM TVs
 * via {@code MediaSessionManager.getActiveSessions(new ComponentName(ctx, StageMediaListener.class))}.
 *
 * Zero notification processing. The system keeps it bound in the background, so it also
 * hosts the {@link A11yWatchdog} (one main-thread post every 20 s) that keeps the
 * CH+/CH- brightness service bound while other apps are on screen.
 */
public class StageMediaListener extends NotificationListenerService {

    private static final long WATCH_MS = 20_000L;
    private static volatile boolean connected = false;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Runnable watch = new Runnable() {
        @Override
        public void run() {
            try { A11yWatchdog.check(StageMediaListener.this); } catch (Throwable ignored) { }
            handler.postDelayed(this, WATCH_MS);
        }
    };

    public static boolean isListenerConnected() {
        return connected;
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        connected = true;
        handler.removeCallbacks(watch);
        handler.postDelayed(watch, WATCH_MS);
    }

    @Override
    public void onListenerDisconnected() {
        connected = false;
        handler.removeCallbacks(watch);
        super.onListenerDisconnected();
    }

    @Override
    public void onDestroy() {
        connected = false;
        handler.removeCallbacks(watch);
        super.onDestroy();
    }
}
