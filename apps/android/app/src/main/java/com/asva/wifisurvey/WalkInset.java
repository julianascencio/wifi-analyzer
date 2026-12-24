package com.asva.wifisurvey;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import java.util.Arrays;
import java.util.List;

/** A top-down view centered on the camera. The triangle is camera yaw, never an RF bearing. */
final class WalkInset extends View {
    static final float HALF_SPAN = 5f;
    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float d;
    private float[] points = new float[0], wifi = new float[0];
    private float heading = Float.NaN;

    WalkInset(Context context) {
        super(context);
        d = getResources().getDisplayMetrics().density;
        setContentDescription("Top view of estimated scene points. Coloured dots show Wi-Fi readings. Triangle shows where the camera faces.");
        pen.setTextSize(12 * d);
        pen.setTextAlign(Paint.Align.CENTER);
    }

    /** Snapshot on the render thread, then transfer ownership to the UI thread. */
    static float[] nearby(List<float[]> cloud, float x, float y) {
        int step = Math.max(1, (cloud.size() + 3999) / 4000);
        float[] data = new float[2 * ((cloud.size() + step - 1) / step)];
        int n = 0;
        for (int i = 0; i < cloud.size(); i += step) {
            float[] point = cloud.get(i);
            float dx = point[0] - x, dy = point[1] - y;
            if (Math.abs(dx) <= HALF_SPAN && Math.abs(dy) <= HALF_SPAN) {
                data[n++] = dx;
                data[n++] = -dy;
            }
        }
        return Arrays.copyOf(data, n);
    }

    void show(float[] next, float[] readings, float direction) {
        wifi = readings;
        points = next;
        heading = direction;
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        float w = getWidth(), h = getHeight(), size = Math.min(w, h - 21 * d);
        pen.setColor(0xe5102d43);
        canvas.drawRoundRect(0, 0, w, h, 14 * d, 14 * d, pen);
        pen.setColor(0xffe4f6fb);
        canvas.drawText("Camera · 10 m", w / 2, h - 7 * d, pen);
        canvas.translate(w / 2, size / 2);
        float scale = (size / 2 - 7 * d) / HALF_SPAN;
        pen.setColor(0x50758a99);
        pen.setStrokeWidth(d);
        for (int i = -4; i <= 4; i += 2) {
            canvas.drawLine(i * scale, -5 * scale, i * scale, 5 * scale, pen);
            canvas.drawLine(-5 * scale, i * scale, 5 * scale, i * scale, pen);
        }
        canvas.save();
        canvas.scale(scale, scale);
        pen.setStrokeWidth(1.7f * d / scale);
        pen.setColor(0xc3b4d7ec);
        if (points.length > 0) canvas.drawPoints(points, pen);
        canvas.restore();
        for (int i = 0; i < wifi.length; i += 3) {
            pen.setColor(SignalMapView.colour(wifi[i + 2]));
            canvas.drawCircle(wifi[i] * scale, -wifi[i + 1] * scale, 3 * d, pen);
        }
        pen.setColor(0xffffffff);
        if (Float.isFinite(heading)) {
            canvas.rotate(heading);
            pen.setStrokeWidth(2.5f * d);
            canvas.drawLine(0, 0, 0, -13 * d, pen);
            canvas.drawLine(-4 * d, -8 * d, 0, -14 * d, pen);
            canvas.drawLine(4 * d, -8 * d, 0, -14 * d, pen);
        }
        pen.setStyle(Paint.Style.STROKE);
        pen.setStrokeWidth(1.5f * d);
        canvas.drawCircle(0, 0, 4.5f * d, pen);
        pen.setStyle(Paint.Style.FILL);
    }
}
