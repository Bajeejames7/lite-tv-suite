package com.bajee.tvlauncher;

import android.service.notification.NotificationListenerService;

/**
 * Empty notification listener. Its only job is to give Lite Home permission to read the
 * active media sessions (song title, artist, cover art) for the Now Playing card.
 * It does nothing with notifications themselves.
 */
public class MediaListener extends NotificationListenerService {
}
