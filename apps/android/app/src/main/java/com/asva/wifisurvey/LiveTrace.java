package com.asva.wifisurvey;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.View;

/** Last reported level each second. Display history only, never training data. */
final class LiveTrace extends View {
    private static final int WINDOW = 60;
    private final long[] times = new long[WINDOW + 1];
    private final WifiMonitor.Link[] history = new WifiMonitor.Link[WINDOW + 1];
    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float d;
    private long latest;

    LiveTrace(Context context) {
        super(context);
        d = getResources().getDisplayMetrics().density;
        setContentDescription("Last minute of connected Wi-Fi levels. Gaps indicate a lost or changed radio.");
    }

    void reset() {
        java.util.Arrays.fill(history, null);
        invalidate();
    }

    void tick(WifiMonitor.Link value) {
        latest = SystemClock.elapsedRealtime() / 1000;
        int i = (int) (latest % history.length);
        times[i] = latest;
        history[i] = WalkStore.valid(value) ? value : null;
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        float left = 32 * d, right = getWidth() - 9 * d, top = 10 * d, bottom = getHeight() - 19 * d;
        pen.setTextSize(11 * d);
        pen.setColor(0xffe6eef1);
        c.drawRoundRect(0, 0, getWidth(), getHeight(), 11 * d, 11 * d, pen);
        pen.setStrokeWidth(d);
        for (int line = 0; line < 3; line++) {
            float y = top + (bottom - top) * line / 2;
            pen.setColor(0xffc7d7de);
            c.drawLine(left, y, right, y, pen);
            pen.setColor(0xff415d70);
            c.drawText(line == 0 ? "−35" : line == 1 ? "−65" : "−95", 5 * d, y + 4 * d, pen);
        }
        c.drawText("60 s ago", left, getHeight() - 4 * d, pen);
        c.drawText("Now", right - 22 * d, getHeight() - 4 * d, pen);
        WifiMonitor.Link previous = null;
        float px = 0, py = 0;
        pen.setStrokeWidth(2.4f * d);
        for (long t = Math.max(0, latest - WINDOW); t <= latest; t++) {
            int i = (int) (t % history.length);
            WifiMonitor.Link current = times[i] == t ? history[i] : null;
            if (current != null) {
                float x = right - (right - left) * (latest - t) / WINDOW;
                float y = top + (bottom - top) * Math.max(0, Math.min(60, -35 - current.rssiDbm)) / 60;
                pen.setColor(current.rssiDbm < -75 ? 0xffc44e36 : 0xff006c5a);
                if (current.sameRoute(previous)) c.drawLine(px, py, x, y, pen);
                c.drawCircle(x, y, t == latest ? 4 * d : 1.4f * d, pen);
                px = x;
                py = y;
            }
            previous = current;
        }
    }
}
