package com.bajee.stagelauncher.ui;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;
import android.widget.TextView;

/**
 * Resolution-locked 1280x720 virtual grid scaler for 1080p/720p/4K Android TVs.
 * Ensures identical ScubChris proportions regardless of TV firmware DPI (160/213/240/320)
 * or oversized system fontScale settings.
 */
public final class UiScale {

    public static final Interpolator EASE_OUT = new PathInterpolator(0.16f, 1.0f, 0.30f, 1.0f);
    public static final Interpolator SOFT_EASE = new PathInterpolator(0.25f, 0.1f, 0.25f, 1.0f);

    public final int screenWidthPx;
    public final int screenHeightPx;
    public final float unit;

    public UiScale(Context ctx) {
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        int w = Math.max(dm.widthPixels, dm.heightPixels);
        int h = Math.min(dm.widthPixels, dm.heightPixels);
        if (w <= 0) w = 1920;
        if (h <= 0) h = 1080;
        this.screenWidthPx = w;
        this.screenHeightPx = h;
        this.unit = Math.min(w / 1280f, h / 720f);
    }

    /** Virtual stage pixels (1280 x 720 coordinate system -> 1.5x on 1920x1080). */
    public int s(float v) {
        int px = Math.round(v * unit);
        return (v > 0f && px < 1) ? 1 : px;
    }

    /** Apply DPI-independent text size immune to Android TV accessibility font inflation. */
    public void textSize(TextView tv, float virtualSp) {
        tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, virtualSp * unit);
    }

    /** Fast Mali-400 safe solid rounded rectangle + optional stroke (zero clipPath, zero multi-layer gradient). */
    public GradientDrawable roundedBox(float radiusVirtual, int fillColor, float strokeVirtual, int strokeColor) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.RECTANGLE);
        gd.setCornerRadius(vPx(radiusVirtual));
        gd.setColor(fillColor);
        if (strokeVirtual > 0f && (strokeColor >>> 24) > 0) {
            gd.setStroke(s(strokeVirtual), strokeColor);
        }
        return gd;
    }

    public float vPx(float v) {
        return v * unit;
    }
}
