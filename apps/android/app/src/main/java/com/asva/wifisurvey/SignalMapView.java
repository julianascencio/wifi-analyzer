package com.asva.wifisurvey;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;

/** Local metric survey. Colour always represents observed or interpolated RSSI, never height. */
final class SignalMapView extends View {
    interface PickListener { void pick(double x, double y); }

    private static final int PAPER = 0xff102d43, LIGHT = 0xffc7dae3, WHITE = 0xffffffff;
    private static final int GOLD = 0xffffce66;
    private static final String PHONE_LABEL = "Phone · estimate";
    private static final int[] PALETTE = {0xffff7e75, 0xffffb16d, 0xfff8dd72, 0xff84e8b3, 0xff2bdcca};
    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF area = new RectF(), box = new RectF();
    private final Path triangle = new Path();
    private final float d;
    private final GestureDetector gestures;
    private final ScaleGestureDetector pinch;
    private PickListener listener;
    private SignalField field = new SignalField(Collections.emptyList());
    private List<float[]> cloud = Collections.emptyList();
    private float[] projected = new float[0];
    private double cursorX, cursorY, cx, cy, cz, lowX, highX, lowY, highY, lowZ, highZ;
    private double phoneX = Double.NaN, phoneY = Double.NaN;
    private double sx, sy, zoom = 1, unit = 1, yaw = -0.5, tilt = 0.65, co, si, up, forward;
    private boolean threeD, moved, walked;
    private double originX = Double.NaN, originY = Double.NaN;

    void walked(boolean value) { walked = value; }
    void origin(double x, double y) { originX = x; originY = y; }
    private Bitmap heat;
    private volatile SignalField pending;

    SignalMapView(Context context) {
        super(context);
        d = getResources().getDisplayMetrics().density;
        setClickable(true);
        setFocusable(true);
        setContentDescription("Wi-Fi signal map. Pinch to zoom. Double tap to fit.");
        pen.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        pinch = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector gesture) {
                double next = Math.max(0.1, Math.min(20, zoom * gesture.getScaleFactor()));
                double ratio = next / zoom;
                sx = sx * ratio + (gesture.getFocusX() - area.centerX()) * (1 - ratio);
                sy = sy * ratio + (gesture.getFocusY() - area.centerY()) * (1 - ratio);
                zoom = next;
                moved = true;
                invalidate();
                return true;
            }
        });
        pinch.setQuickScaleEnabled(false);
        gestures = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }
            @Override public boolean onDoubleTap(MotionEvent e) { fit(); return true; }

            @Override public void onLongPress(MotionEvent e) {
                if (!pinch.isInProgress() && area.contains(e.getX(), e.getY())) {
                    inspect(e.getX(), e.getY());
                }
            }

            @Override public boolean onSingleTapConfirmed(MotionEvent e) {
                if (threeD || listener == null || !area.contains(e.getX(), e.getY())) return false;
                performClick();
                moved = true;
                listener.pick(cx + (e.getX() - area.centerX() - sx) / unit,
                              cy - (e.getY() - area.centerY() - sy) / unit);
                return true;
            }

            @Override public boolean onScroll(MotionEvent a, MotionEvent b, float dx, float dy) {
                if (pinch.isInProgress() || b.getPointerCount() > 1) return false;
                if (threeD) {
                    yaw -= 0.009 * dx / d;
                    tilt = Math.max(0.06, Math.min(1.54, tilt + 0.009 * dy / d));
                } else {
                    sx -= dx;
                    sy -= dy;
                }
                moved = true;
                invalidate();
                return true;
            }
        });
    }

    void setPickListener(PickListener listener) { this.listener = listener; }

    /** A temporary match on the survey grid. It never becomes a field observation. */
    void phone(double x, double y) {
        phoneX = x;
        phoneY = y;
        describe();
        if (!moved) fit();
        invalidate();
    }

    private boolean hasPhone() {
        return !threeD && Double.isFinite(phoneX) && Double.isFinite(phoneY);
    }

    void show(SignalField next, List<float[]> geometry, double x, double y) {
        cursorX = x;
        cursorY = y;
        cloud = new ArrayList<>(geometry);
        if (projected.length < 2 * cloud.size()) projected = new float[2 * cloud.size()];
        if (field != next) {
            field = next;
            heat = null;
            pending = next;
            if (next.hasArea()) {
                // Keep interpolation off the UI thread, and drop superseded results.
                CompletableFuture.supplyAsync(() -> raster(next)).thenAccept(image -> post(() -> {
                    if (field == next) { heat = image; invalidate(); }
                }));
            }
        }
        describe();
        if (!moved) fit();
        invalidate();
    }

    void setThreeD(boolean on) {
        if (threeD == on) return;
        threeD = on;
        describe();
        fit();
    }

    private void describe() {
        String mode = threeD ? "3D survey. Drag to rotate. " : "Signal map. Tap to position, drag to pan. ";
        String guidance = hasPhone() ? String.format(Locale.ROOT,
            "Estimated phone position at X %.1f, Y %.1f metres.", phoneX, phoneY) : field.direction();
        setContentDescription(mode + field.samples.size() + " signal readings. " + guidance
            + " Long press to inspect. Pinch to zoom. Double tap to fit.");
    }

    void fit() {
        lowX = lowY = lowZ = Double.POSITIVE_INFINITY;
        highX = highY = highZ = Double.NEGATIVE_INFINITY;
        for (SignalField.Sample p : field.samples) include(p.x, p.y, p.height);
        for (float[] p : cloud) include(p[0], p[1], p[2]);
        if (hasPhone()) include(phoneX, phoneY, 0);
        else if (!threeD && hasCursor()) include(cursorX, cursorY, 0);
        if (Double.isFinite(originX)) include(originX, originY, 0);
        if (lowX > highX) include(0, 0, 0);
        cx = (lowX + highX) / 2;
        cy = (lowY + highY) / 2;
        cz = (lowZ + highZ) / 2;
        sx = sy = 0;
        zoom = 1;
        moved = false;
        invalidate();
    }

    private void include(double x, double y, double z) {
        lowX = Math.min(lowX, x);
        highX = Math.max(highX, x);
        lowY = Math.min(lowY, y);
        highY = Math.max(highY, y);
        lowZ = Math.min(lowZ, z);
        highZ = Math.max(highZ, z);
    }

    private boolean hasCursor() { return Double.isFinite(cursorX) && Double.isFinite(cursorY); }

    // Single taps call performClick in onSingleTapConfirmed, after the double-tap window.
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    @Override public boolean onTouchEvent(MotionEvent e) {
        if (getParent() != null) {
            int action = e.getActionMasked();
            getParent().requestDisallowInterceptTouchEvent(
                action != MotionEvent.ACTION_UP && action != MotionEvent.ACTION_CANCEL);
        }
        pinch.onTouchEvent(e);
        gestures.onTouchEvent(e);
        return true;
    }

    @Override public boolean performClick() {
        super.performClick();
        return true;
    }

    private void inspect(float x, float y) {
        double nearest = 14 * d, power = Double.NaN;
        double mx = cx + (x - area.centerX() - sx) / unit;
        double my = cy - (y - area.centerY() - sy) / unit;
        double mz = 0;
        for (SignalField.Sample p : field.samples) {
            double gap = Math.hypot(x - px(p.x, p.y), y - py(p.x, p.y, p.height));
            if (gap <= nearest) {
                nearest = gap;
                mx = p.x;
                my = p.y;
                mz = p.height;
                power = threeD ? p.dbm : field.estimate(mx, my);
            }
        }
        String label = threeD ? "Measured" : "Measured median";
        if (!Double.isFinite(power) && !threeD) {
            power = field.estimate(mx, my);
            label = "Estimated";
        }
        String detail = "No signal data here";
        if (Double.isFinite(power)) {
            detail = String.format(Locale.ROOT, "%s %.1f dBm · X %.1f  Y %.1f", label, power, mx, my)
                + (threeD ? String.format(Locale.ROOT, "  Z %.1f", mz) : "") + " m";
        }
        if (walked && Double.isFinite(power)) detail += " · Estimated XY";
        Toast.makeText(getContext(), detail, Toast.LENGTH_SHORT).show();
    }

    static int colour(double dbm) {
        double t = Math.max(0, Math.min(4, (dbm + 85) / 10));
        int a = (int) Math.min(t, 3), first = PALETTE[a], second = PALETTE[a + 1];
        return android.graphics.Color.rgb(
            mix(first >> 16, second >> 16, t - a), mix(first >> 8, second >> 8, t - a),
            mix(first, second, t - a));
    }

    private static int mix(int a, int b, double t) {
        return (int) ((a & 255) * (1 - t) + (b & 255) * t);
    }

    private Bitmap raster(SignalField next) {
        int n = 96;
        int[] pixels = new int[n * n];
        for (int j = 0; j < n; j++) {
            if (pending != next) return null;
            double y = next.maxY - (j + 0.5) * (next.maxY - next.minY) / n;
            for (int i = 0; i < n; i++) {
                double x = next.minX + (i + 0.5) * (next.maxX - next.minX) / n;
                double dbm = next.estimate(x, y);
                if (Double.isFinite(dbm)) pixels[j * n + i] = colour(dbm) & 0x7affffff;
            }
        }
        return Bitmap.createBitmap(pixels, n, n, Bitmap.Config.ARGB_8888);
    }

    // Orthographic projection for the spatial point cloud. No invented heights.
    private float px(double x, double y) {
        return (float) (area.centerX() + sx + unit * ((x - cx) * co - (y - cy) * si));
    }

    private float py(double x, double y, double z) {
        return (float) (area.centerY() + sy - unit * (((x - cx) * si + (y - cy) * co) * forward
            + (z - cz) * up));
    }

    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        float w = getWidth(), h = getHeight();
        area.set(0, 31 * d, w, h - 46 * d);
        if (area.height() < 1 || w < 1) return;
        pen.setColor(PAPER);
        c.drawRoundRect(0, 0, w, h, 16 * d, 16 * d, pen);
        double diameter = Math.hypot(Math.hypot(highX - lowX, highY - lowY), highZ - lowZ);
        double rangeX = threeD ? Math.max(3, diameter * 1.15) : Math.max(12, (highX - lowX) * 1.25);
        double rangeY = threeD ? rangeX : Math.max(12, (highY - lowY) * 1.25);
        unit = zoom * Math.min(w / rangeX, area.height() / rangeY);
        co = threeD ? Math.cos(yaw) : 1;
        si = threeD ? Math.sin(yaw) : 0;
        up = threeD ? Math.cos(tilt) : 0;
        forward = threeD ? Math.sin(tilt) : 1;
        c.save();
        c.clipRect(area);
        double step = gridStep();
        if (!threeD) {
            grid(c, step);
            if (heat != null) {
                box.set(px(field.minX, 0), py(0, field.maxY, 0), px(field.maxX, 0), py(0, field.minY, 0));
                pen.setColor(WHITE);
                c.drawBitmap(heat, null, box, pen);
            }
        }
        if (!cloud.isEmpty()) {
            int count = 0;
            for (float[] p : cloud) {
                projected[count++] = px(p[0], p[1]);
                projected[count++] = py(p[0], p[1], p[2]);
            }
            pen.setColor(threeD ? 0x96bad1df : 0x55bad1df);
            pen.setStrokeWidth(d * (threeD ? 1.55f : 1.1f));
            c.drawPoints(projected, 0, count, pen);
        }
        if (threeD) {
            for (SignalField.Sample p : field.samples) {
                dot(c, px(p.x, p.y), py(p.x, p.y, p.height), p.dbm);
            }
        } else {
            for (SignalField.Spot p : field.spots) dot(c, px(p.x, p.y), py(p.x, p.y, 0), p.power);
            if (hasPhone()) {
                phoneMarker(c, px(phoneX, phoneY), py(phoneX, phoneY, 0));
            } else {
                if (Double.isFinite(originX) && hasCursor()) {
                    pen.setColor(GOLD);
                    pen.setStrokeWidth(2 * d);
                    c.drawLine(px(originX, originY), py(originX, originY, 0),
                        px(cursorX, cursorY), py(cursorX, cursorY, 0), pen);
                    c.drawCircle(px(originX, originY), py(originX, originY, 0), 5 * d, pen);
                } else if (Double.isFinite(field.angle)) {
                    arrow(c, px(field.last.x, field.last.y), py(field.last.x, field.last.y, 0));
                }
                if (hasCursor()) cursor(c, px(cursorX, cursorY), py(cursorX, cursorY, 0));
            }
        }
        c.restore();
        if (threeD) axes(c);
        labels(c, w, h, step);
    }

    private double gridStep() {
        double required = 34 * d / unit;
        double base = Math.pow(10, Math.floor(Math.log10(required)));
        return base * (required < base * 2 ? 2 : required < base * 5 ? 5 : 10);
    }

    private void grid(Canvas c, double step) {
        float originX = px(0, 0), originY = py(0, 0, 0);
        float pitch = (float) (unit * step);
        pen.setStrokeWidth(d * 0.8f);
        pen.setColor(0xff244358);
        for (float x = originX % pitch; x < area.right; x += pitch)
            c.drawLine(x, area.top, x, area.bottom, pen);
        for (float y = area.top + (originY - area.top) % pitch; y < area.bottom; y += pitch)
            c.drawLine(0, y, area.right, y, pen);
        pen.setColor(0xff567486);
        c.drawLine(originX, area.top, originX, area.bottom, pen);
        c.drawLine(0, originY, area.right, originY, pen);
    }

    private void dot(Canvas c, float x, float y, double dbm) {
        float radius = d * (field.samples.size() > 120 ? 2.2f : 4.5f);
        pen.setColor(WHITE);
        c.drawCircle(x, y, radius + d, pen);
        pen.setColor(colour(dbm));
        c.drawCircle(x, y, radius, pen);
    }

    private void phoneMarker(Canvas c, float x, float y) {
        if (!area.contains(x, y)) return;
        // A hollow ring leaves the selected radio's measured colour visible at the centre.
        pen.setStyle(Paint.Style.STROKE);
        pen.setColor(PAPER);
        pen.setStrokeWidth(6 * d);
        c.drawCircle(x, y, 10 * d, pen);
        pen.setColor(GOLD);
        pen.setStrokeWidth(3 * d);
        c.drawCircle(x, y, 10 * d, pen);
        pen.setStyle(Paint.Style.FILL);

        pen.setTextSize(12 * d);
        float width = pen.measureText(PHONE_LABEL) + 35 * d;
        if (area.width() < width + 8 * d || area.height() < 98 * d) return;
        float left = Math.max(4 * d, Math.min(x - width / 2, area.right - width - 4 * d));
        float sign = y - area.top >= 49 * d ? -1 : 1;
        float middle = y + sign * 32 * d;
        pen.setStrokeWidth(2 * d);
        c.drawLine(x, y + sign * 10 * d, Math.max(left + 10 * d, Math.min(x, left + width - 10 * d)),
            middle - sign * 11 * d, pen);
        c.drawRoundRect(left, middle - 12 * d, left + width, middle + 12 * d, 12 * d, 12 * d, pen);
        pen.setColor(PAPER);
        pen.setStyle(Paint.Style.STROKE);
        pen.setStrokeWidth(1.5f * d);
        c.drawRoundRect(left + 10 * d, middle - 6 * d, left + 18 * d, middle + 6 * d, 2 * d, 2 * d, pen);
        pen.setStyle(Paint.Style.FILL);
        c.drawCircle(left + 14 * d, middle + 3.5f * d, d, pen);
        c.drawText(PHONE_LABEL, left + 24 * d, middle - (pen.ascent() + pen.descent()) / 2, pen);
    }

    private void cursor(Canvas c, float x, float y) {
        pen.setColor(WHITE);
        pen.setStrokeWidth(1.5f * d);
        pen.setStyle(Paint.Style.STROKE);
        c.drawCircle(x, y, d * 10, pen);
        pen.setStyle(Paint.Style.FILL);
        for (int i = 0; i < 4; i++) {
            c.drawLine(x + 10 * d, y, x + 15 * d, y, pen);
            c.rotate(90, x, y);
        }
    }

    private void arrow(Canvas c, float x, float y) {
        c.save();
        c.translate(x, y);
        c.rotate((float) -Math.toDegrees(field.angle));
        pen.setStrokeWidth(3.2f * d);
        pen.setColor(WHITE);
        c.drawLine(15 * d, 0, 46 * d, 0, pen);
        triangle.rewind();
        triangle.moveTo(55 * d, 0);
        triangle.lineTo(42 * d, -7 * d);
        triangle.lineTo(42 * d, 7 * d);
        triangle.close();
        c.drawPath(triangle, pen);
        c.restore();
    }

    private void axes(Canvas c) {
        c.save();
        c.translate(39 * d, area.bottom - 34 * d);
        pen.setTextSize(10 * d);
        pen.setStrokeWidth(1.7f * d);
        pen.setTextAlign(Paint.Align.CENTER);
        axis(c, "X", co, -si * forward, 0xff79ecc8);
        axis(c, "Y", -si, -co * forward, 0xff8cc7ff);
        axis(c, "Z", 0, -up, 0xffffce7e);
        pen.setColor(WHITE);
        c.drawCircle(0, 0, 2 * d, pen);
        pen.setTextAlign(Paint.Align.LEFT);
        c.restore();
    }

    private void axis(Canvas c, String label, double a, double b, int color) {
        float x = (float) a * d, y = (float) b * d;
        pen.setColor(color);
        c.drawLine(0, 0, x * 20, y * 20, pen);
        if (a * a + b * b > 0.1) c.drawText(label, x * 27, y * 27 + 3 * d, pen);
    }

    private void labels(Canvas c, float w, float h, double step) {
        pen.setTextSize(12 * d);
        pen.setColor(LIGHT);
        c.drawText(threeD ? "3D   ·   Drag to rotate" : "PLAN   ·   X →   Y ↑", 13 * d, 21 * d, pen);
        while (unit * step > Math.max(12 * d, w - 208 * d)) step /= 2;
        String scale = String.format(Locale.ROOT, step % 1 == 0 ? "%.0f m" : "%.2f m", step);
        float right = w - 13 * d;
        pen.setTextAlign(Paint.Align.RIGHT);
        c.drawText(scale, right, 21 * d, pen);
        right -= pen.measureText(scale) + 7 * d;
        float start = right - (float) (unit * step);
        pen.setStrokeWidth(1.5f * d);
        c.drawLine(start, 17 * d, right, 17 * d, pen);
        c.drawLine(start, 14 * d, start, 20 * d, pen);
        c.drawLine(right, 14 * d, right, 20 * d, pen);
        pen.setTextAlign(Paint.Align.LEFT);
        pen.setColor(LIGHT);
        c.drawText("−85", 13 * d, h - 25 * d, pen);
        pen.setTextAlign(Paint.Align.RIGHT);
        c.drawText("−45 dBm", w - 13 * d, h - 25 * d, pen);
        float length = (w - 121 * d) / 40;
        for (int i = 0; i < 40; i++) {
            pen.setColor(colour(i - 85));
            float x = 43 * d + length * i;
            c.drawRect(x, h - 33 * d, x + length + 1, h - 27 * d, pen);
        }
        pen.setTextAlign(Paint.Align.CENTER);
        pen.setColor(LIGHT);
        String note = "Dots measured   ·   Shading estimated";
        if (threeD) note = cloud.isEmpty()
            ? "Signal samples   ·   Z is height" : "Signal dots   ·   Gray camera points";
        if (walked) note = "Measured Wi-Fi   ·   Estimated positions";
        if (Double.isFinite(originX)) note = "Gold start   ·   Tap to mark the end";
        if (hasPhone() && !area.contains(px(phoneX, phoneY), py(phoneX, phoneY, 0))) {
            note = "Phone off screen · Double tap to fit";
            pen.setColor(GOLD);
        }
        c.drawText(note, w / 2, h - 7 * d, pen);
        pen.setTextAlign(Paint.Align.LEFT);
    }
}
