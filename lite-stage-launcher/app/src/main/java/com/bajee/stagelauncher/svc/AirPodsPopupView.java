package com.bajee.stagelauncher.svc;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Studio-lit Apple tvOS / iOS style AirPods Pro floating glass pop-up card.
 *
 * Pure vector Canvas rendering (0 KB bitmap RAM, zero clipPath() GPU stalls):
 *  - Sculpted 3D-shaded AirPods Pro earbuds + open MagSafe charging case with live LED
 *  - Apple circular battery rings for Left, Right, and Case with charging indicators
 *  - Crisp tvOS pearl-white "OK Connect" pill + subtle "Back to dismiss" caption
 */
public final class AirPodsPopupView extends LinearLayout {

    private final float d;
    private final TextView titleView;
    private final View statusDot;
    private final TextView statusText;
    private final HeroCanvasView heroView;
    private final BatteryRingsView ringsView;
    private final LinearLayout actionBlock;
    private final TextView actionBtnText;
    private final TextView dismissHint;

    public AirPodsPopupView(Context ctx) {
        super(ctx);
        this.d = ctx.getResources().getDisplayMetrics().density;

        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER_HORIZONTAL);
        setPadding(dp(22), dp(20), dp(22), dp(18));

        GradientDrawable cardBg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.parseColor("#F2171E30"), Color.parseColor("#F50B0F1A")});
        cardBg.setCornerRadius(dp(28));
        cardBg.setStroke(dp(1), Color.parseColor("#70FFFFFF"));
        setBackground(cardBg);
        setElevation(dp(24));

        // 1. Centered Apple Modal Title
        titleView = new TextView(ctx);
        titleView.setText("AirPods Pro 2");
        titleView.setTextColor(Color.WHITE);
        titleView.setTextSize(19f);
        titleView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        titleView.setLetterSpacing(-0.01f);
        titleView.setSingleLine(true);
        addView(titleView, wrap());

        // 2. Live Status Pill directly under title
        LinearLayout statusPill = new LinearLayout(ctx);
        statusPill.setOrientation(HORIZONTAL);
        statusPill.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable spBg = new GradientDrawable();
        spBg.setColor(Color.parseColor("#1FFFFFFF"));
        spBg.setCornerRadius(dp(12));
        spBg.setStroke(1, Color.parseColor("#2BFFFFFF"));
        statusPill.setBackground(spBg);
        statusPill.setPadding(dp(10), dp(3), dp(11), dp(3));

        statusDot = new View(ctx);
        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(Color.parseColor("#52B6FF"));
        statusDot.setBackground(dotBg);
        LayoutParams dotLp = new LayoutParams(dp(7), dp(7));
        dotLp.rightMargin = dp(6);
        statusPill.addView(statusDot, dotLp);

        statusText = new TextView(ctx);
        statusText.setText("Nearby");
        statusText.setTextColor(Color.parseColor("#E6F0FF"));
        statusText.setTextSize(12f);
        statusText.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        statusPill.addView(statusText, wrap());

        LayoutParams spLp = wrap();
        spLp.topMargin = dp(6);
        addView(statusPill, spLp);

        // 3. Sculpted 3D AirPods Pro + Open MagSafe Case Showcase
        heroView = new HeroCanvasView(ctx, d);
        LayoutParams heroLp = new LayoutParams(dp(300), dp(118));
        heroLp.topMargin = dp(8);
        addView(heroView, heroLp);

        // 4. Apple Circular Battery Rings Row (L | R | Case)
        ringsView = new BatteryRingsView(ctx, d);
        LayoutParams ringLp = new LayoutParams(dp(300), dp(86));
        ringLp.topMargin = dp(4);
        addView(ringsView, ringLp);

        // 5. Sleek tvOS Pearl-White Action Pill + Subtle Dismiss Hint
        actionBlock = new LinearLayout(ctx);
        actionBlock.setOrientation(VERTICAL);
        actionBlock.setGravity(Gravity.CENTER_HORIZONTAL);

        LinearLayout btn = new LinearLayout(ctx);
        btn.setOrientation(HORIZONTAL);
        btn.setGravity(Gravity.CENTER);
        GradientDrawable btnBg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.parseColor("#FFFFFFFF"), Color.parseColor("#EBF1FA")});
        btnBg.setCornerRadius(dp(20));
        btn.setBackground(btnBg);
        btn.setPadding(dp(20), dp(10), dp(22), dp(10));

        TextView okCap = new TextView(ctx);
        okCap.setText("OK");
        okCap.setTextColor(Color.WHITE);
        okCap.setTextSize(10.5f);
        okCap.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        okCap.setGravity(Gravity.CENTER);
        GradientDrawable capBg = new GradientDrawable();
        capBg.setColor(Color.parseColor("#181E2C"));
        capBg.setCornerRadius(dp(7));
        okCap.setBackground(capBg);
        okCap.setPadding(dp(7), dp(2), dp(7), dp(2));
        LayoutParams capLp = wrap();
        capLp.rightMargin = dp(9);
        btn.addView(okCap, capLp);

        actionBtnText = new TextView(ctx);
        actionBtnText.setText("Connect");
        actionBtnText.setTextColor(Color.parseColor("#0F131D"));
        actionBtnText.setTextSize(14.5f);
        actionBtnText.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        btn.addView(actionBtnText, wrap());

        actionBlock.addView(btn, new LayoutParams(dp(260), ViewGroup.LayoutParams.WRAP_CONTENT));

        dismissHint = new TextView(ctx);
        dismissHint.setText("Press Back to dismiss");
        dismissHint.setTextColor(Color.parseColor("#8CD0DEF2"));
        dismissHint.setTextSize(11.5f);
        LayoutParams dhLp = wrap();
        dhLp.topMargin = dp(7);
        actionBlock.addView(dismissHint, dhLp);

        LayoutParams abLp = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        abLp.topMargin = dp(10);
        addView(actionBlock, abLp);
    }

    public void bind(AirPodsMonitor.PodState state, boolean actionable) {
        if (state == null) return;
        titleView.setText(state.displayTitle());

        GradientDrawable dot = (GradientDrawable) statusDot.getBackground();
        if (state.connected) {
            statusText.setText("Connected");
            dot.setColor(Color.parseColor("#34E89E"));
        } else if (state.bondedMac != null) {
            statusText.setText("Ready to Connect");
            dot.setColor(Color.parseColor("#52B6FF"));
        } else {
            statusText.setText("Nearby  \u00B7  Not Paired");
            dot.setColor(Color.parseColor("#52B6FF"));
        }

        heroView.setLedState(state.connected, state.casePct, state.caseCharging);

        if (state.hasAnyBattery()) {
            ringsView.setVisibility(VISIBLE);
            ringsView.setValues(state.leftPct, state.leftCharging,
                    state.rightPct, state.rightCharging,
                    state.casePct, state.caseCharging);
        } else {
            ringsView.setVisibility(GONE);
        }

        if (actionable && !state.connected) {
            actionBlock.setVisibility(VISIBLE);
            actionBtnText.setText(state.bondedMac != null ? "Connect" : "Pair & Connect");
        } else {
            actionBlock.setVisibility(GONE);
        }
    }

    public void setConnectingState() {
        GradientDrawable dot = (GradientDrawable) statusDot.getBackground();
        dot.setColor(Color.parseColor("#FFB84D"));
        statusText.setText("Connecting\u2026");
        actionBlock.setVisibility(GONE);
    }

    public void startSubtleFloat() {
        heroView.animate().cancel();
        heroView.setTranslationY(0f);
        floatLoop(true);
    }

    public void stopSubtleFloat() {
        heroView.animate().cancel();
        heroView.setTranslationY(0f);
    }

    private void floatLoop(final boolean up) {
        if (getVisibility() != VISIBLE) return;
        heroView.animate()
                .translationY(up ? -dp(3) : dp(2))
                .setDuration(1400L)
                .withEndAction(() -> floatLoop(!up))
                .start();
    }

    private int dp(int v) {
        return Math.round(v * d);
    }

    private static LayoutParams wrap() {
        return new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    // =====================================================================================
    // Studio-Lit 3D Vector AirPods Pro 2 + Open MagSafe Charging Case
    // =====================================================================================

    private static final class HeroCanvasView extends View {
        private final float d;
        private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bodyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tipPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint darkPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint silverPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ledPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ledGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rf = new RectF();

        private int ledColor = Color.parseColor("#34E89E");
        private boolean shadersInit = false;

        HeroCanvasView(Context ctx, float d) {
            super(ctx);
            this.d = d;
            shadowPaint.setColor(Color.parseColor("#59000000"));
            darkPaint.setColor(Color.parseColor("#181C24"));
            silverPaint.setColor(Color.parseColor("#B8C3D4"));
            rimPaint.setStyle(Paint.Style.STROKE);
            rimPaint.setStrokeWidth(1.1f * d);
            rimPaint.setColor(Color.parseColor("#55FFFFFF"));
        }

        void setLedState(boolean connected, int casePct, boolean caseCharging) {
            if (connected) ledColor = Color.parseColor("#34E89E");
            else if (caseCharging || (casePct >= 0 && casePct <= 25)) ledColor = Color.parseColor("#FFB84D");
            else ledColor = Color.parseColor("#34E89E");
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth();
            float h = getHeight();
            if (w <= 0 || h <= 0) return;

            if (!shadersInit) {
                shadersInit = true;
                glowPaint.setShader(new RadialGradient(
                        w * 0.50f, h * 0.50f, w * 0.48f,
                        new int[]{Color.parseColor("#3870B8FF"), Color.parseColor("#125298FF"), Color.TRANSPARENT},
                        new float[]{0f, 0.55f, 1f},
                        Shader.TileMode.CLAMP));
                bodyPaint.setShader(new LinearGradient(
                        0f, h * 0.10f, 0f, h * 0.90f,
                        new int[]{Color.parseColor("#FFFFFF"), Color.parseColor("#EEF3FA"), Color.parseColor("#CFD8E6")},
                        new float[]{0f, 0.55f, 1f},
                        Shader.TileMode.CLAMP));
                tipPaint.setShader(new LinearGradient(
                        0f, h * 0.15f, 0f, h * 0.55f,
                        new int[]{Color.parseColor("#E6ECF5"), Color.parseColor("#C2CCDC")},
                        null,
                        Shader.TileMode.CLAMP));
            }

            // 1. Soft studio moonlight spotlight
            c.drawRect(0f, 0f, w, h, glowPaint);

            // 2. Ground shadows
            rf.set(w * 0.13f, h * 0.85f, w * 0.45f, h * 0.94f);
            c.drawOval(rf, shadowPaint);
            rf.set(w * 0.54f, h * 0.84f, w * 0.88f, h * 0.94f);
            c.drawOval(rf, shadowPaint);

            // 3. Left & Right AirPods Pro 2 (left cluster)
            drawAirPodPro(c, w * 0.22f, h * 0.47f, true);
            drawAirPodPro(c, w * 0.36f, h * 0.47f, false);

            // 4. Open MagSafe Charging Case (right side)
            drawOpenMagSafeCase(c, w * 0.71f, h * 0.53f);
        }

        private void drawAirPodPro(Canvas c, float cx, float cy, boolean isLeft) {
            c.save();
            c.translate(cx, cy);
            c.rotate(isLeft ? -7f : 7f);

            float dir = isLeft ? -1f : 1f; // ear tip points outward/inward neatly

            // Sculpted short Pro stem
            rf.set(-4.6f * d, 1f * d, 4.6f * d, 37f * d);
            c.drawRoundRect(rf, 4.6f * d, 4.6f * d, bodyPaint);

            // Subtle metallic mic ring at bottom of stem
            rf.set(-4.0f * d, 32.5f * d, 4.0f * d, 36.8f * d);
            c.drawRoundRect(rf, 3.5f * d, 3.5f * d, silverPaint);

            // Force-sensor indentation on stem
            darkPaint.setColor(Color.parseColor("#243040"));
            rf.set(dir * 1.4f * d - 1.2f * d, 15f * d, dir * 1.4f * d + 1.2f * d, 24f * d);
            c.drawRoundRect(rf, 1.2f * d, 1.2f * d, darkPaint);

            // Acoustic head bulb
            rf.set(-13.5f * d + dir * 2.5f * d, -22f * d, 13.5f * d + dir * 2.5f * d, 6f * d);
            c.drawRoundRect(rf, 13f * d, 13f * d, bodyPaint);

            // Soft silicone ear tip
            float tipX = dir * 14.5f * d;
            rf.set(tipX - 6.5f * d, -17.5f * d, tipX + 6.5f * d, 1.5f * d);
            c.drawOval(rf, tipPaint);
            // Inner ear tip nozzle
            darkPaint.setColor(Color.parseColor("#2C3340"));
            rf.set(tipX + dir * 1.5f * d - 2.6f * d, -12.5f * d, tipX + dir * 1.5f * d + 2.6f * d, -3.5f * d);
            c.drawOval(rf, darkPaint);

            // Iconic black outer Pro acoustic vent mesh
            darkPaint.setColor(Color.parseColor("#181D26"));
            rf.set(-dir * 4.5f * d - 2.6f * d, -14.5f * d, -dir * 4.5f * d + 2.6f * d, -2.5f * d);
            c.drawRoundRect(rf, 2.6f * d, 2.6f * d, darkPaint);

            // Top proximity sensor vent
            rf.set(dir * 1.5f * d - 3.2f * d, -19.5f * d, dir * 1.5f * d + 3.2f * d, -16.8f * d);
            c.drawRoundRect(rf, 1.4f * d, 1.4f * d, darkPaint);

            c.restore();
        }

        private void drawOpenMagSafeCase(Canvas c, float cx, float cy) {
            float cw = 82f * d;
            float ch = 56f * d;
            float left = cx - cw * 0.5f;
            float right = cx + cw * 0.5f;
            float bodyTop = cy - 12f * d;
            float bodyBot = cy + ch * 0.62f;

            // Open hinged top lid tilted slightly back
            rf.set(left + 2f * d, bodyTop - 28f * d, right - 2f * d, bodyTop + 10f * d);
            c.drawRoundRect(rf, 20f * d, 20f * d, bodyPaint);

            // Dark recessed interior cavity inside open lid
            darkPaint.setColor(Color.parseColor("#202736"));
            rf.set(left + 8f * d, bodyTop - 16f * d, right - 8f * d, bodyTop + 6f * d);
            c.drawRoundRect(rf, 12f * d, 12f * d, darkPaint);

            // Two sculpted inner cradle wells inside the open case
            darkPaint.setColor(Color.parseColor("#121620"));
            rf.set(cx - 24f * d, bodyTop - 11f * d, cx - 7f * d, bodyTop + 3f * d);
            c.drawRoundRect(rf, 7f * d, 7f * d, darkPaint);
            rf.set(cx + 7f * d, bodyTop - 11f * d, cx + 24f * d, bodyTop + 3f * d);
            c.drawRoundRect(rf, 7f * d, 7f * d, darkPaint);

            // Metallic hinge bar seam
            rf.set(cx - 18f * d, bodyTop - 3f * d, cx + 18f * d, bodyTop + 1.5f * d);
            c.drawRoundRect(rf, 2f * d, 2f * d, silverPaint);

            // Main glossy lower MagSafe case body
            rf.set(left, bodyTop, right, bodyBot);
            c.drawRoundRect(rf, 21f * d, 21f * d, bodyPaint);

            // Subtle thumb notch lip at top center
            silverPaint.setColor(Color.parseColor("#C6D0DF"));
            rf.set(cx - 14f * d, bodyTop + 1.5f * d, cx + 14f * d, bodyTop + 4.5f * d);
            c.drawRoundRect(rf, 2f * d, 2f * d, silverPaint);

            // Crisp hairline specular rim on body
            rf.set(left + 0.8f * d, bodyTop + 0.8f * d, right - 0.8f * d, bodyBot - 0.8f * d);
            c.drawRoundRect(rf, 20.5f * d, 20.5f * d, rimPaint);

            // Live glowing front LED indicator
            float ledY = bodyTop + (bodyBot - bodyTop) * 0.44f;
            ledGlowPaint.setColor(Color.argb(95, Color.red(ledColor), Color.green(ledColor), Color.blue(ledColor)));
            c.drawCircle(cx, ledY, 6.2f * d, ledGlowPaint);
            ledPaint.setColor(ledColor);
            c.drawCircle(cx, ledY, 2.7f * d, ledPaint);
        }
    }

    // =====================================================================================
    // Apple Watch / iOS Circular Battery Rings Row (Left | Right | Case)
    // =====================================================================================

    private static final class BatteryRingsView extends View {
        private final float d;
        private final Paint pillBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pillRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pctPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint lblPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rf = new RectF();
        private final RectF pillRf = new RectF();

        private int leftPct = -1, rightPct = -1, casePct = -1;
        private boolean leftChg, rightChg, caseChg;

        BatteryRingsView(Context ctx, float d) {
            super(ctx);
            this.d = d;

            pillBgPaint.setColor(Color.parseColor("#17FFFFFF"));
            pillBgPaint.setStyle(Paint.Style.FILL);
            pillRimPaint.setColor(Color.parseColor("#29FFFFFF"));
            pillRimPaint.setStyle(Paint.Style.STROKE);
            pillRimPaint.setStrokeWidth(1f * d);

            trackPaint.setColor(Color.parseColor("#33FFFFFF"));
            trackPaint.setStyle(Paint.Style.STROKE);
            trackPaint.setStrokeWidth(4.2f * d);

            arcPaint.setStyle(Paint.Style.STROKE);
            arcPaint.setStrokeWidth(4.2f * d);
            arcPaint.setStrokeCap(Paint.Cap.ROUND);

            pctPaint.setColor(Color.WHITE);
            pctPaint.setTextSize(12f * d);
            pctPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            pctPaint.setTextAlign(Paint.Align.CENTER);

            lblPaint.setColor(Color.parseColor("#C8DCF5"));
            lblPaint.setTextSize(11f * d);
            lblPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            lblPaint.setTextAlign(Paint.Align.CENTER);
        }

        void setValues(int l, boolean lc, int r, boolean rc, int c, boolean cc) {
            leftPct = l; leftChg = lc;
            rightPct = r; rightChg = rc;
            casePct = c; caseChg = cc;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            if (w <= 0 || h <= 0) return;

            float gap = 9f * d;
            float cardW = (w - gap * 2f) / 3f;
            drawRingCard(canvas, 0f, cardW, h, "Left", leftPct, leftChg);
            drawRingCard(canvas, cardW + gap, cardW, h, "Right", rightPct, rightChg);
            drawRingCard(canvas, (cardW + gap) * 2f, cardW, h, "Case", casePct, caseChg);
        }

        private void drawRingCard(Canvas c, float x, float cw, float h, String label, int pct, boolean chg) {
            pillRf.set(x, 1f * d, x + cw, h - 1f * d);
            c.drawRoundRect(pillRf, 16f * d, 16f * d, pillBgPaint);
            c.drawRoundRect(pillRf, 16f * d, 16f * d, pillRimPaint);

            float cx = x + cw * 0.5f;
            float cy = 34f * d;
            float rad = 21f * d;
            rf.set(cx - rad, cy - rad, cx + rad, cy + rad);

            c.drawArc(rf, 0f, 360f, false, trackPaint);
            if (pct >= 0) {
                int col;
                if (pct <= 15) col = Color.parseColor("#FF6B6B");
                else if (pct <= 35) col = Color.parseColor("#FFB84D");
                else col = Color.parseColor("#34E89E");
                arcPaint.setColor(col);
                float sweep = Math.max(8f, pct * 3.6f);
                c.drawArc(rf, -90f, sweep, false, arcPaint);
                c.drawText(pct + "%", cx, cy + 4.5f * d, pctPaint);
            } else {
                c.drawText("--", cx, cy + 4.5f * d, pctPaint);
            }

            c.drawText(chg ? (label + " \u26A1") : label, cx, h - 10f * d, lblPaint);
        }
    }
}
