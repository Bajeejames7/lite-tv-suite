package com.bajee.tvlauncher;

import android.os.Handler;
import android.os.Looper;
import android.service.notification.NotificationListenerService;

/**
 * Notification listener. Its main job is to give Lite Home permission to read the
 * active media sessions (song title, artist, cover art) for the Now Playing card.
 * It does nothing with notifications themselves.
 *
 * The system keeps it bound in the background, so it also hosts the
 * {@link A11yWatchdog} that keeps CH+/CH- brightness working while other apps
 * are on screen.
 */
public class MediaListener extends NotificationListenerService {
    private static final long WATCH_MS = 20_000L;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Runnable watch = new Runnable() {
        @Override
        public void run() {
            try { A11yWatchdog.check(MediaListener.this); } catch (Throwable ignored) { }
            handler.postDelayed(this, WATCH_MS);
        }
    };

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        handler.removeCallbacks(watch);
        handler.postDelayed(watch, WATCH_MS);
    }

    @Override
    public void onListenerDisconnected() {
        handler.removeCallbacks(watch);
        super.onListenerDisconnected();
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(watch);
        super.onDestroy();
    }
}
