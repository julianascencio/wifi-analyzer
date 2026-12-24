package com.asva.wifisurvey;

import static com.asva.wifisurvey.PathHistory.*;
import static com.asva.wifisurvey.DeviceInventory.*;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

/** A diagram of saved assignments. Dashed connectors indicate assumed apartment uplinks. */
final class NetworkTree extends LinearLayout {
    private static final int INK = 0xff102d43, GREEN = 0xff006c5a, AMBER = 0xff97550d;
    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final DashPathEffect dashed;
    private final List<Integer> parents = new ArrayList<>();
    private final List<Boolean> uncertain = new ArrayList<>();
    private final DeviceInventory devices;
    private final PathHistory tests;
    private final long now = System.currentTimeMillis();

    public NetworkTree(Context context) { this(context, new DeviceInventory(), null, 1); }

    NetworkTree(Context context, DeviceInventory devices, PathHistory tests, int apartments) {
        super(context);
        dashed = new DashPathEffect(new float[]{dp(3), dp(2)}, 0);
        this.devices = devices;
        this.tests = tests;
        setOrientation(VERTICAL);
        setWillNotDraw(false);
        int root = stop(MODEM, -1, false);
        int relay = stop(WAVLINK, root, false);
        for (int group : new int[]{WAVLINK, MODEM, UNKNOWN}) {
            for (int point = FIRST_APARTMENT; point < FIRST_APARTMENT + apartments; point++) {
                int parent = devices.uplinks.getOrDefault(point, ASSUMED);
                if ((parent == ASSUMED ? WAVLINK : parent) != group) continue;
                stop(point, group == UNKNOWN ? -1 : group == WAVLINK ? relay : root, parent == ASSUMED);
            }
        }
        if (devices.clients.values().stream().anyMatch(c -> c.via == UNKNOWN)) stop(UNKNOWN, -1, false);
    }

    private int stop(int point, int parent, boolean assumed) {
        String title = point == UNKNOWN ? "Unassigned" : name(point);
        String note = assumed ? "  ·  Assumed" : parent == -1 && point >= FIRST_APARTMENT
            ? "  ·  Unknown uplink" : "";
        List<Client> clients = new ArrayList<>();
        for (Client client : devices.clients.values()) if (client.via == point) clients.add(client);
        Summary last = tests == null || point == UNKNOWN ? null : tests.summary(point, now);
        String speed = last != null && last.fresh ? "  ·  " + speed(last.median) + " Mbps" : "";
        int position = node(parent, assumed, title + note + "\n" + clients.size() + " saved" + speed, true);
        for (Client c : clients) node(position, false, c.label + "  ·  " + c.ip, false);
        return position;
    }

    private int node(int parent, boolean assumed, String label, boolean stop) {
        int depth = 0;
        for (int p = parent; p >= 0; p = parents.get(p)) depth++;
        int index = parents.size();
        parents.add(parent);
        uncertain.add(assumed);
        TextView view = new TextView(getContext());
        view.setText(label);
        view.setTextSize(stop ? 15 : 13);
        view.setTextColor(assumed ? AMBER : stop ? INK : GREEN);
        if (stop) view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setPadding(dp(32 + 18 * depth), dp(6), dp(4), dp(6));
        addView(view);
        return index;
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private float x(int i) { return getChildAt(i).getPaddingLeft() - dp(12); }
    private float y(int i) { return getChildAt(i).getTop() + dp(16); }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        pen.setStyle(Paint.Style.STROKE);
        pen.setStrokeWidth(dp(1));
        for (int i = 0; i < parents.size(); i++) {
            int parent = parents.get(i);
            if (parent < 0) continue;
            pen.setColor(0xff9cb7bf);
            canvas.drawLine(x(parent), y(parent), x(parent), y(i), pen);
            if (uncertain.get(i)) {
                pen.setColor(AMBER);
                pen.setPathEffect(dashed);
            }
            canvas.drawLine(x(parent), y(i), x(i), y(i), pen);
            pen.setPathEffect(null);
        }
        pen.setStyle(Paint.Style.FILL);
        for (int i = 0; i < parents.size(); i++) {
            pen.setColor(uncertain.get(i) ? AMBER : GREEN);
            canvas.drawCircle(x(i), y(i), dp(4), pen);
        }
    }
}
