package com.bajee.stagelauncher.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.bajee.stagelauncher.R;
import com.bajee.stagelauncher.model.StageModels;

/**
 * Fullscreen Ambient Aerial Clock Screensaver Overlay (matching @scubchris 00:00 - 00:05 frame 01).
 *
 * - Decodes R.drawable.ambient_aerial in RGB_565 (~3.9 MB instead of 8.3 MB on 963 MB RAM TV)
 * - Zero idle CPU/GPU redraws: updates text once per minute from StageActivity's clock ticker
 * - Bottom-left giant 78vsp heavy white HH:mm clock + bold 21vsp city ("Kutus") + 14.5vsp live weather
 * - Smooth 260ms crossfade + subtle scale settle on wake when any remote key is pressed!
 */
public final class AmbientClockOverlayView extends FrameLayout {

    private final UiScale ui;
    private final ImageView aerialBackdrop;
    private final TextView bigClockView;
    private final TextView cityView;
    private final TextView weatherView;
    private final TextView musicLineView;

    private Bitmap aerialBitmap;
    private Bitmap customBackdrop; // not owned (the HD wallpaper); never recycled here
    private boolean active = false;
    private boolean decoding = false;
    private int decodeGen = 0;

    public AmbientClockOverlayView(Context ctx, UiScale ui) {
        super(ctx);
        this.ui = ui;
        setBackgroundColor(0xFF06080D);
        setVisibility(GONE);
        setAlpha(0f);

        aerialBackdrop = new ImageView(ctx);
        aerialBackdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
        addView(aerialBackdrop, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        ImageView scrimView = new ImageView(ctx);
        scrimView.setScaleType(ImageView.ScaleType.FIT_XY);
        scrimView.setImageBitmap(AmbientWashGenerator.getAmbientClockVignette());
        addView(scrimView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        LinearLayout bottomLeft = new LinearLayout(ctx);
        bottomLeft.setOrientation(LinearLayout.VERTICAL);
        LayoutParams blp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.LEFT);
        blp.leftMargin = ui.s(64f);
        blp.bottomMargin = ui.s(54f);
        addView(bottomLeft, blp);

        bigClockView = new TextView(ctx);
        bigClockView.setTextColor(Color.WHITE);
        bigClockView.setTypeface(Typeface.create("sans-serif-black", Typeface.BOLD));
        bigClockView.setLetterSpacing(-0.03f);
        bigClockView.setIncludeFontPadding(false);
        ui.textSize(bigClockView, 82f);
        bigClockView.setShadowLayer(ui.vPx(16f), 0f, ui.vPx(4f), 0xBB000000);
        bottomLeft.addView(bigClockView);

        cityView = new TextView(ctx);
        cityView.setText("Kutus");
        cityView.setTextColor(Color.WHITE);
        cityView.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        ui.textSize(cityView, 21f);
        cityView.setShadowLayer(ui.vPx(8f), 0f, ui.vPx(2f), 0xCC000000);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        clp.topMargin = ui.s(2f);
        bottomLeft.addView(cityView, clp);

        weatherView = new TextView(ctx);
        weatherView.setText("");
        weatherView.setTextColor(0xE2FFFFFF);
        weatherView.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        ui.textSize(weatherView, 14.5f);
        weatherView.setShadowLayer(ui.vPx(7f), 0f, ui.vPx(2f), 0xCC000000);
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        wlp.topMargin = ui.s(2f);
        bottomLeft.addView(weatherView, wlp);

        musicLineView = new TextView(ctx);
        musicLineView.setTextColor(0xFFF2C138);
        musicLineView.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        ui.textSize(musicLineView, 12.5f);
        musicLineView.setShadowLayer(ui.vPx(6f), 0f, ui.vPx(2f), 0xCC000000);
        musicLineView.setVisibility(GONE);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        mlp.topMargin = ui.s(8f);
        bottomLeft.addView(musicLineView, mlp);
    }

    public boolean isAmbientVisible() {
        return active;
    }

    public void updateClockAndSnapshot(String hhMm, StageModels.SystemSnapshot snap) {
        if (!TextUtils.isEmpty(hhMm)) {
            bigClockView.setText(hhMm);
        }
        if (snap != null) {
            cityView.setText(!TextUtils.isEmpty(snap.cityLabel) ? snap.cityLabel : "Kutus");
            // City already sits on the line above: show just temperature and condition here
            String cond = !TextUtils.isEmpty(snap.conditionText) ? snap.conditionText : "";
            weatherView.setText(snap.tempCelsius + "\u00B0" + (cond.isEmpty() ? "" : "  \u00B7  " + cond));
            if (snap.musicPlaying && !TextUtils.isEmpty(snap.nowPlayingTitle)) {
                String artist = !TextUtils.isEmpty(snap.nowPlayingArtist) ? (" \u00B7 " + snap.nowPlayingArtist) : "";
                musicLineView.setText("\u266B  " + snap.nowPlayingTitle + artist);
                musicLineView.setVisibility(VISIBLE);
            } else {
                musicLineView.setVisibility(GONE);
            }
        }
    }

    public void show(boolean immediate) {
        ensureAerialLoaded();
        active = true;
        animate().cancel();
        setVisibility(VISIBLE);
        if (immediate) {
            setAlpha(1f);
            aerialBackdrop.setScaleX(1f);
            aerialBackdrop.setScaleY(1f);
        } else {
            setAlpha(0f);
            aerialBackdrop.setScaleX(1.035f);
            aerialBackdrop.setScaleY(1.035f);
            animate().alpha(1f).setDuration(300L).setInterpolator(UiScale.EASE_OUT).start();
            aerialBackdrop.animate().scaleX(1f).scaleY(1f).setDuration(650L).setInterpolator(UiScale.SOFT_EASE).start();
        }
    }

    public void dismiss() {
        if (!active) return;
        active = false;
        animate().cancel();
        animate()
                .alpha(0f)
                .setDuration(260L)
                .setInterpolator(UiScale.EASE_OUT)
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        if (!active) {
                            setVisibility(GONE);
                        }
                    }
                })
                .start();
    }

    /**
     * Use the HD wallpaper (or null for the built-in golden-hour aerial) behind the ambient clock.
     * The bitmap stays owned by the caller.
     */
    public void setCustomBackdrop(Bitmap bmp) {
        Bitmap b = (bmp != null && !bmp.isRecycled()) ? bmp : null;
        if (b == customBackdrop) return;
        customBackdrop = b;
        if (active) {
            ensureAerialLoaded();
        } else {
            aerialBackdrop.setImageDrawable(null);
        }
    }

    public void releaseBitmap() {
        decodeGen++; // any decode still in flight is dropped
        aerialBackdrop.setImageDrawable(null);
        if (aerialBitmap != null && !aerialBitmap.isRecycled()) {
            aerialBitmap.recycle();
        }
        aerialBitmap = null;
    }

    private void ensureAerialLoaded() {
        if (customBackdrop != null && !customBackdrop.isRecycled()) {
            aerialBackdrop.animate().cancel();
            aerialBackdrop.setAlpha(1f);
            aerialBackdrop.setImageBitmap(customBackdrop);
            if (aerialBitmap != null && !aerialBitmap.isRecycled()) {
                aerialBitmap.recycle();
            }
            aerialBitmap = null;
            return;
        }
        if (aerialBitmap != null && !aerialBitmap.isRecycled()) {
            aerialBackdrop.setAlpha(1f);
            aerialBackdrop.setImageBitmap(aerialBitmap);
            return;
        }
        if (decoding) return;
        // The aerial is a big JPEG: decode it off the UI thread, then fade it in under the clock
        decoding = true;
        final int gen = ++decodeGen;
        final android.content.res.Resources res = getResources();
        try {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    Bitmap b = null;
                    BitmapFactory.Options opts = new BitmapFactory.Options();
                    opts.inPreferredConfig = Bitmap.Config.RGB_565;
                    try {
                        b = BitmapFactory.decodeResource(res, R.drawable.ambient_aerial, opts);
                    } catch (Throwable ignored) { }
                    if (b == null) {
                        try {
                            b = BitmapFactory.decodeResource(res, R.drawable.wallpaper_default, opts);
                        } catch (Throwable ignored) { }
                    }
                    final Bitmap out = b;
                    post(new Runnable() {
                        @Override
                        public void run() {
                            decoding = false;
                            if (out == null) return;
                            if (gen != decodeGen || (customBackdrop != null && !customBackdrop.isRecycled())) {
                                out.recycle();
                                return;
                            }
                            if (aerialBitmap != null && aerialBitmap != out && !aerialBitmap.isRecycled()) {
                                aerialBitmap.recycle();
                            }
                            aerialBitmap = out;
                            aerialBackdrop.setImageBitmap(out);
                            aerialBackdrop.setAlpha(0f);
                            aerialBackdrop.animate().alpha(1f).setDuration(320L).setInterpolator(UiScale.SOFT_EASE).start();
                        }
                    });
                }
            }, "stage-aerial").start();
        } catch (Throwable t) {
            decoding = false;
        }
    }
}
