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

    private final ImageView slideView;
    private Bitmap slideBitmap;   // owned
    private Bitmap prevSlide;     // owned, recycled once the crossfade ends
    private int slideCount = 0;
    private android.animation.ObjectAnimator slideDrift;
    public static final long SLIDE_DRIFT_MS = 75_000L;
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

        // Slideshow layer: each new photo crossfades in over the last one with a slow drift
        slideView = new ImageView(ctx);
        slideView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        slideView.setAlpha(0f);
        addView(slideView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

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
        // "21:" bug: the time is one word ("21:43") and Android was wrapping it after the
        // colon when the old width was too small. One line, never wrapped, re-measured on change.
        bigClockView.setSingleLine(true);
        bigClockView.setMaxLines(1);
        bigClockView.setEllipsize(null);
        bigClockView.setPadding(0, 0, ui.s(10f), 0); // negative letter spacing: keep the last digit inside
        ui.textSize(bigClockView, 82f);
        bigClockView.setShadowLayer(ui.vPx(16f), 0f, ui.vPx(4f), 0xBB000000);
        // Explicit WRAP_CONTENT: the default params in a vertical row are MATCH_PARENT, which
        // squeezed the clock to the width of the weather line and cut "21:53" to "21:5".
        bottomLeft.addView(bigClockView, new LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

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
        if (!TextUtils.isEmpty(hhMm) && !TextUtils.equals(bigClockView.getText(), hhMm)) {
            bigClockView.setText(hhMm);
            bigClockView.requestLayout();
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

    /**
     * Crossfade a new slideshow photo in. Takes ownership of {@code bmp}. The photo under it
     * becomes the backdrop, so only two photos are ever in memory.
     */
    public void showSlide(Bitmap bmp) {
        if (bmp == null || bmp.isRecycled()) return;
        if (!active) {
            bmp.recycle();
            return;
        }
        slideView.animate().cancel();
        if (slideDrift != null) slideDrift.cancel();
        Bitmap goneSlide = prevSlide;
        Bitmap goneAerial = null;
        if (slideBitmap != null && !slideBitmap.isRecycled()) {
            // the current photo moves underneath while the new one fades in on top
            aerialBackdrop.animate().cancel();
            aerialBackdrop.setAlpha(1f);
            aerialBackdrop.setScaleX(slideView.getScaleX());
            aerialBackdrop.setScaleY(slideView.getScaleY());
            aerialBackdrop.setImageBitmap(slideBitmap);
            prevSlide = slideBitmap;
            goneAerial = aerialBitmap; // no longer on screen
            aerialBitmap = null;
        } else {
            prevSlide = null;
        }
        // only now, once nothing draws them, free what dropped out
        if (goneSlide != null && goneSlide != prevSlide && !goneSlide.isRecycled()) goneSlide.recycle();
        if (goneAerial != null && !goneAerial.isRecycled()) goneAerial.recycle();

        slideBitmap = bmp;
        slideView.setImageBitmap(bmp);
        slideView.setAlpha(0f);
        boolean zoomIn = (slideCount++ & 1) == 0;
        float from = zoomIn ? 1.0f : 1.06f;
        float to = zoomIn ? 1.06f : 1.0f;
        slideView.setScaleX(from);
        slideView.setScaleY(from);
        slideView.animate().alpha(1f).setDuration(1400L).setInterpolator(UiScale.SOFT_EASE)
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        // the new photo now covers everything: free the one under it (keeps only
                        // one full-quality photo in memory between fades)
                        if (prevSlide != null && slideView.getAlpha() >= 0.999f) {
                            aerialBackdrop.setImageDrawable(null);
                            if (!prevSlide.isRecycled()) prevSlide.recycle();
                            prevSlide = null;
                        }
                    }
                }).start();
        // slow drift: one long property animation per photo, nothing drawn by us per frame
        slideDrift = android.animation.ObjectAnimator.ofPropertyValuesHolder(slideView,
                android.animation.PropertyValuesHolder.ofFloat(SCALE_X, from, to),
                android.animation.PropertyValuesHolder.ofFloat(SCALE_Y, from, to));
        slideDrift.setDuration(SLIDE_DRIFT_MS);
        slideDrift.setInterpolator(new android.view.animation.LinearInterpolator());
        slideDrift.start();
    }

    private void releaseSlides() {
        slideView.animate().cancel();
        if (slideDrift != null) slideDrift.cancel();
        slideDrift = null;
        slideView.setImageDrawable(null);
        slideView.setAlpha(0f);
        if (prevSlide != null || slideBitmap != null) aerialBackdrop.setImageDrawable(null);
        if (slideBitmap != null && !slideBitmap.isRecycled()) slideBitmap.recycle();
        if (prevSlide != null && !prevSlide.isRecycled()) prevSlide.recycle();
        slideBitmap = null;
        prevSlide = null;
        aerialBackdrop.setScaleX(1f);
        aerialBackdrop.setScaleY(1f);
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
                            releaseSlides(); // free the photos while the TV is in use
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
        releaseSlides();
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
                            if (gen != decodeGen || slideBitmap != null || (customBackdrop != null && !customBackdrop.isRecycled())) {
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
