package com.asva.wifisurvey;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.View;

/** Two synchronized views of just the latest observation. The camera looks up the plan. */
final class PersonView extends View {
    private static final int MINT = 0xff62efd0, GOLD = 0xffffc65e, WHITE = 0xffedfbff;
    private static final int[] TINT = {0xff75f9e3, 0xff47cfcb, 0xff4395b8, 0xff305773, 0xff23394c};
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final boolean plan;
    private final float d;
    private final float[][] dots = new float[TINT.length][0];
    private final int[] count = new int[TINT.length];
    private PersonFrame frame;
    private boolean camera;

    public PersonView(Context context) { this(context, false); }

    PersonView(Context context, boolean plan) {
        super(context);
        this.plan = plan;
        d = getResources().getDisplayMetrics().density;
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setTypeface(Typeface.DEFAULT_BOLD);
        p.setTextSize(11 * d);
        setContentDescription(plan ? "Top view relative to the phone" : "Pose of one person in camera view");
    }

    void show(PersonFrame next, boolean showCamera) {
        frame = next;
        camera = showCamera;
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        p.setStyle(Paint.Style.FILL);
        if (plan) {
            c.drawColor(0xff102537);
            float scale = Math.min((h - 30 * d) / 5.3f, w / 6.8f);
            if (frame != null && frame.location != null) {
                scale = Math.min(scale, (h - 30 * d) / (frame.location.ahead + .45f));
                scale = Math.min(scale, .46f * w / (Math.abs(frame.location.right) + .4f));
            }
            if (scale > d) overhead(c, w, h, scale);
        } else {
            if (!camera) {
                c.drawColor(0xff071624);
                if (frame != null) depth(c, w, h);
            }
            if (frame != null) skeleton(c, w, h);
        }
    }

    private void depth(Canvas c, float w, float h) {
        float[] data = frame.points;
        // Bin by distance to avoid issuing a draw call for every depth texel.
        int capacity = data.length * 2 / 5;
        for (int k = 0; k < dots.length; k++) {
            if (dots[k].length < capacity) dots[k] = new float[capacity];
            count[k] = 0;
        }
        for (int i = 0; i < data.length; i += 5) {
            int k = Math.min(4, Math.max(0, (int) (data[i + 2] - 1)));
            dots[k][count[k]++] = w * data[i];
            dots[k][count[k]++] = h * data[i + 1];
        }
        for (int k = 4; k >= 0; k--) {
            p.setColor(TINT[k]);
            p.setStrokeWidth(d * (1.7f - .17f * k));
            c.drawPoints(dots[k], 0, count[k], p);
        }
    }

    private void skeleton(Canvas c, float w, float h) {
        float[] body = frame.body;
        for (int pass = 0; pass <= 1; pass++) {
            p.setColor(pass == 0 ? 0xb4002331 : WHITE);
            p.setStrokeWidth((pass == 0 ? 5 : 2) * d);
            for (int i = 0; i < PersonFrame.BONES.length; i += 2) {
                int a = PersonFrame.BONES[i], b = PersonFrame.BONES[i+1];
                if (frame.has(a) && frame.has(b))
                    c.drawLine(w * body[a*2], h * body[a*2+1], w * body[b*2], h * body[b*2+1], p);
            }
        }
        if (frame.has(0) && frame.has(11) && frame.has(12)) {
            float diameter = Math.min(w * .12f, (float) Math.hypot(w*(body[22]-body[24]), h*(body[23]-body[25])) * .51f);
            p.setStyle(Paint.Style.STROKE);
            p.setColor(WHITE);
            c.drawCircle(w * body[0], h * body[1], Math.max(5 * d, diameter / 2), p);
            p.setStyle(Paint.Style.FILL);
        }
        for (int j : PersonFrame.BONES) {
            if (!frame.has(j)) continue;
            p.setColor(0xff092331);
            c.drawCircle(w * body[2*j], h * body[2*j+1], 4 * d, p);
            p.setColor(MINT);
            c.drawCircle(w * body[2*j], h * body[2*j+1], 2.5f * d, p);
        }
        if (frame.location == null) return;
        float x = 0, y = 0;
        for (int i : PersonFrame.TORSO) {
            x += body[i*2] * w * .25f;
            y += body[i*2+1] * h * .25f;
        }
        marker(c, x, y);
    }

    private void overhead(Canvas c, float w, float h, float scale) {
        float x = w / 2, y = h - 17 * d;
        p.setTextAlign(Paint.Align.LEFT);
        p.setColor(0xffa4c7d7);
        c.drawText("TOP VIEW", 14 * d, 19 * d, p);
        p.setStrokeWidth(d);
        p.setStyle(Paint.Style.STROKE);
        for (int i = 1; i <= 6; i++) {
            if (i * scale > y) break;
            p.setColor(0xff274254);
            c.drawArc(x-i*scale, y-i*scale, x+i*scale, y+i*scale, 180, 180, false, p);
            if (i % 2 == 0 && scale > 12*d) {
                p.setStyle(Paint.Style.FILL);
                p.setColor(0xff8cb0c1);
                c.drawText(i == 2 ? "2 m" : i == 4 ? "4 m" : "6 m",
                    x + .59f*i*scale + 3*d, y - .81f*i*scale, p);
                p.setStyle(Paint.Style.STROKE);
            }
        }
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xff284758);
        c.drawLine(x, y, x, 0, p);
        c.drawLine(x, y, x - y*.7f, 0, p);
        c.drawLine(x, y, x + y*.7f, 0, p);
        if (frame != null) {
            float[] data = frame.points;
            int n = 0;
            if (dots[0].length < data.length * 2/5) dots[0] = new float[data.length * 2/5];
            for (int i = 0; i < data.length; i += 5) {
                if (!(data[i+4] > 0) || data[i+4] * scale > y) continue;
                dots[0][n++] = x + data[i+3] * scale;
                dots[0][n++] = y - data[i+4] * scale;
            }
            p.setColor(0x5557cdbf);
            p.setStrokeWidth(1.7f * d);
            c.drawPoints(dots[0], 0, n, p);
            if (frame.location != null) {
                float tx = x + frame.location.right * scale;
                float ty = y - frame.location.ahead * scale;
                p.setColor(0xbaffc65e);
                p.setStrokeWidth(1.5f * d);
                c.drawLine(x, y, tx, ty, p);
                marker(c, tx, ty);
            }
        }
        p.setColor(MINT);
        p.setStrokeWidth(2.4f * d);
        c.drawLine(x-6*d, y+4*d, x, y-7*d, p);
        c.drawLine(x+6*d, y+4*d, x, y-7*d, p);
        p.setColor(WHITE);
        c.drawText("Phone", x + 12*d, y+4*d, p);
    }

    private void marker(Canvas c, float x, float y) {
        p.setColor(0x55ffb335);
        c.drawCircle(x, y, 13*d, p);
        p.setColor(0xff152332);
        c.drawCircle(x, y, 7*d, p);
        p.setColor(GOLD);
        c.drawCircle(x, y, 5*d, p);
    }
}
