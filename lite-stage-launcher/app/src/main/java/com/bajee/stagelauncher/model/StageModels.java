package com.bajee.stagelauncher.model;

import android.graphics.Bitmap;
import java.util.ArrayList;
import java.util.List;

/**
 * Shared data contract between Stage data providers (com.bajee.stagelauncher.data)
 * and the ScubChris UI & D-pad choreographer (com.bajee.stagelauncher.ui).
 */
public final class StageModels {

    private StageModels() {}

    public enum StageMode {
        /** Full-bleed 1080p hero movie/series backdrop + title logo + synopsis + 6-card shelf (Netflix, Vidbox, MovieBox, Prime, Disney+, Stremio, Plex). */
        CINEMA_HERO,
        /** Rounded dark glass Bento preview card (3 tall top cards + bottom strip) + tinted ambient mesh wash (YouTube/SmartTube, Spotify, Live TV/EShare). */
        MEDIA_BENTO,
        /** Activity-Rings System & Controls Bento card (RAM/Boost, Brightness/Ambient, Network/USB + 5 quick chips including Classic Lite Home return). */
        SYSTEM_BENTO,
        /** All-Apps ("All Your Apps") Bento card preview + full categorized installed apps drawer. */
        ALL_APPS_BENTO
    }

    public static final class DockItem {
        public final String id;
        public final String label;
        public final String packageName; // null for virtual items like "system_hub", "all_apps", "classic_home"
        public final StageMode mode;
        public final int primaryTint;    // ARGB ambient wash primary glow
        public final int secondaryTint;  // ARGB ambient wash secondary glow
        public final String primaryActionLabel;
        public final String secondaryBadgeLabel;

        public DockItem(String id, String label, String packageName, StageMode mode,
                        int primaryTint, int secondaryTint,
                        String primaryActionLabel, String secondaryBadgeLabel) {
            this.id = id;
            this.label = label;
            this.packageName = packageName;
            this.mode = mode;
            this.primaryTint = primaryTint;
            this.secondaryTint = secondaryTint;
            this.primaryActionLabel = primaryActionLabel;
            this.secondaryBadgeLabel = secondaryBadgeLabel;
        }
    }

    /** A full-bleed Cinema Hero item + shelf card (Mode B: Netflix / Vidbox / MovieBox / Prime / Disney+). */
    public static final class CinemaItem {
        public final String id;
        public final String title;
        public final String eyebrow;       // e.g. "Vidbox TV · Top 10 · #1 Trending Today"
        public final String overview;      // 2-line crisp description
        public final String backdropUrl;   // 16:9 HD backdrop URL
        public final String thumbUrl;      // 16:9 card thumbnail URL
        public final String logoUrl;       // Optional transparent PNG logo URL
        public final double rating;        // e.g. 8.4 (0 if unknown)
        public final String year;          // e.g. "2026"
        public final int runtimeMinutes;   // e.g. 118 -> used to compute live "Ends at HH:mm"
        public final String mediaType;     // "movie" or "tv"
        public final String deepLinkUrl;   // e.g. "https://vidbox.wtf/movie/12345" or "stremio:///detail/movie/tt..."
        public final String targetPackage; // package to open on click

        public CinemaItem(String id, String title, String eyebrow, String overview,
                          String backdropUrl, String thumbUrl, String logoUrl,
                          double rating, String year, int runtimeMinutes,
                          String mediaType, String deepLinkUrl, String targetPackage) {
            this.id = id;
            this.title = title;
            this.eyebrow = eyebrow;
            this.overview = overview;
            this.backdropUrl = backdropUrl;
            this.thumbUrl = thumbUrl;
            this.logoUrl = logoUrl;
            this.rating = rating;
            this.year = year;
            this.runtimeMinutes = runtimeMinutes;
            this.mediaType = mediaType;
            this.deepLinkUrl = deepLinkUrl;
            this.targetPackage = targetPackage;
        }
    }

    /** A card inside Mode A's Bento Glass Preview (YouTube videos, Spotify tracks/playlists, Live TV channels). */
    public static final class BentoCard {
        public final String id;
        public final String badge;         // Top-left pill inside tall card e.g. "SCIENCE", "NOW PLAYING", "STUDIO", "TECH"
        public final String title;         // Main title / track name / video title
        public final String subtitle;      // Bold author / channel / artist
        public final String caption;       // Date / duration / playlist meta
        public final String imageUrl;      // Remote artwork URL (null if using live MediaSession bitmap)
        public final Bitmap liveBitmap;    // Optional live MediaSession album art
        public final String actionUri;     // Deep link URI e.g. "https://www.youtube.com/watch?v=..." or "spotify:search:..." or "media:play_pause"
        public final String targetPackage; // Preferred package e.g. "org.smarttube.stable" or "com.spotify.tv.android"
        public final int accentColor;      // Optional card accent tint

        public BentoCard(String id, String badge, String title, String subtitle, String caption,
                         String imageUrl, Bitmap liveBitmap, String actionUri, String targetPackage, int accentColor) {
            this.id = id;
            this.badge = badge;
            this.title = title;
            this.subtitle = subtitle;
            this.caption = caption;
            this.imageUrl = imageUrl;
            this.liveBitmap = liveBitmap;
            this.actionUri = actionUri;
            this.targetPackage = targetPackage;
            this.accentColor = accentColor;
        }
    }

    /** Complete Bento feed payload for a Mode A app: 3 tall top hero cards + 4-5 bottom strip mini-cards. */
    public static final class BentoFeed {
        public final String bottomSectionTitle; // e.g. "More from channels", "Popular Playlists & Controls"
        public final String statusBadge;        // e.g. "7 live videos", "Playing on Spotify"
        public final List<BentoCard> topCards;  // Up to 3 tall cards
        public final List<BentoCard> miniCards; // Up to 5 compact bottom cards

        public BentoFeed(String bottomSectionTitle, String statusBadge,
                         List<BentoCard> topCards, List<BentoCard> miniCards) {
            this.bottomSectionTitle = bottomSectionTitle;
            this.statusBadge = statusBadge;
            this.topCards = topCards != null ? topCards : new ArrayList<BentoCard>();
            this.miniCards = miniCards != null ? miniCards : new ArrayList<BentoCard>();
        }
    }

    /** Live Weather + System Telemetry snapshot for Ambient Screensaver & System Bento Hub. */
    public static final class SystemSnapshot {
        public final String cityLabel;         // "Kutus"
        public final String weatherLine;       // "Kutus · 23° · Clear sky"
        public final int tempCelsius;
        public final String conditionText;
        public final int ramUsedMb;
        public final int ramTotalMb;
        public final int ramFreeMb;
        public final int brightnessPercent;    // 15..100 from BrightnessKeyService secure/prefs
        public final String networkName;       // Wi-Fi SSID or Ethernet
        public final String speedLine;         // "↓ 18.4 Mbps · ↑ 4.2 Mbps"
        public final boolean usbConnected;
        public final String usbLabel;
        public final boolean musicPlaying;
        public final String nowPlayingTitle;
        public final String nowPlayingArtist;
        public final String nowPlayingPkg;

        public SystemSnapshot(String cityLabel, String weatherLine, int tempCelsius, String conditionText,
                              int ramUsedMb, int ramTotalMb, int ramFreeMb, int brightnessPercent,
                              String networkName, String speedLine, boolean usbConnected, String usbLabel,
                              boolean musicPlaying, String nowPlayingTitle, String nowPlayingArtist, String nowPlayingPkg) {
            this.cityLabel = cityLabel;
            this.weatherLine = weatherLine;
            this.tempCelsius = tempCelsius;
            this.conditionText = conditionText;
            this.ramUsedMb = ramUsedMb;
            this.ramTotalMb = ramTotalMb;
            this.ramFreeMb = ramFreeMb;
            this.brightnessPercent = brightnessPercent;
            this.networkName = networkName;
            this.speedLine = speedLine;
            this.usbConnected = usbConnected;
            this.usbLabel = usbLabel;
            this.musicPlaying = musicPlaying;
            this.nowPlayingTitle = nowPlayingTitle;
            this.nowPlayingArtist = nowPlayingArtist;
            this.nowPlayingPkg = nowPlayingPkg;
        }
    }

    /** Installed app entry for All Apps Bento preview & full categorized All Apps Drawer. */
    public static final class InstalledApp {
        public final String label;
        public final String packageName;
        public final boolean isTvBannerApp;
        public final boolean isSystemTool;

        public InstalledApp(String label, String packageName, boolean isTvBannerApp, boolean isSystemTool) {
            this.label = label;
            this.packageName = packageName;
            this.isTvBannerApp = isTvBannerApp;
            this.isSystemTool = isSystemTool;
        }
    }
}
