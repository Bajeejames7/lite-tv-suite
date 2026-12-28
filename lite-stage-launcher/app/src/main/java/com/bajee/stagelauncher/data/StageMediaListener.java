package com.bajee.stagelauncher.data;

import android.service.notification.NotificationListenerService;

/**
 * Lightweight empty NotificationListenerService that grants Lite Stage read access
 * to active MediaSessions (Spotify TV, SmartTube, Plex, etc.) on Android 14 low-RAM TVs
 * via {@code MediaSessionManager.getActiveSessions(new ComponentName(ctx, StageMediaListener.class))}.
 *
 * Zero notification processing or background memory overhead.
 */
public class StageMediaListener extends NotificationListenerService {

    private static volatile boolean connected = false;

    public static boolean isListenerConnected() {
        return connected;
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        connected = true;
    }

    @Override
    public void onListenerDisconnected() {
        connected = false;
        super.onListenerDisconnected();
    }

    @Override
    public void onDestroy() {
        connected = false;
        super.onDestroy();
    }
}
