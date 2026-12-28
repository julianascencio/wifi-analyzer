package com.asva.wifisurvey;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.SystemClock;
import java.util.List;

/** Only the pending leg survives a rotation. Listeners and Context stay with their Activity. */
final class WalkRecorder implements SensorEventListener {
    static final class Leg {
        final String mapId;
        final double x, y;
        final long start;
        final WalkSegment segment;
        long end;
        boolean picked;
        int scans;

        Leg(WalkStore map, double x, double y) {
            mapId = map.id();
            this.x = x;
            this.y = y;
            start = SystemClock.elapsedRealtime();
            segment = new WalkSegment(x, y, start, WalkStore.MAX_SAMPLES - map.sampleCount());
        }
    }

    private final WalkScans scans;
    private final SensorManager sensors;
    private StepPeaks peaks;
    private Leg leg;
    private String scanStatus = "";

    WalkRecorder(Context context) {
        scans = new WalkScans(context);
        sensors = context.getSystemService(SensorManager.class);
    }

    boolean active() { return leg != null; }
    boolean frozen() { return active() && leg.end != 0; }
    Leg pending() { return leg; }
    void restore(Leg pending) { leg = pending; }

    void begin(WalkStore map, double x, double y, String salt, WifiMonitor.Link first) {
        leg = new Leg(map, x, y);
        peaks = new StepPeaks();
        scanStatus = "";
        if (sensors != null) {
            Sensor a = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            if (a != null) sensors.registerListener(this, a, SensorManager.SENSOR_DELAY_GAME);
        }
        leg.segment.link(first, leg.start, System.currentTimeMillis());
        if (leg.segment.full()) freeze();
        if (!frozen()) scans.start(salt, this::nearby, message -> scanStatus = message);
    }

    void link(WifiMonitor.Link radio) {
        if (!active() || frozen()) return;
        leg.segment.link(radio, SystemClock.elapsedRealtime(), System.currentTimeMillis());
        if (leg.segment.full()) freeze();
    }

    private void nearby(List<FreshScan.Point> results) {
        if (!active() || frozen()) return;
        int before = leg.segment.size();
        leg.segment.scan(results, SystemClock.elapsedRealtime(), System.currentTimeMillis());
        if (leg.segment.size() > before) { leg.scans++; scanStatus = ""; }
        if (leg.segment.full()) freeze();
    }

    @Override public void onSensorChanged(SensorEvent event) {
        if (!active() || frozen() || event.values.length < 3) return;
        long ms = event.timestamp / 1_000_000;
        if (ms > leg.start && peaks.observe(ms, event.values[0], event.values[1], event.values[2])) {
            leg.segment.step(ms);
        }
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) { }

    void freeze() {
        if (!active() || frozen()) return;
        leg.end = Math.max(leg.start + 1, SystemClock.elapsedRealtime());
        scans.stop();
        if (sensors != null) sensors.unregisterListener(this);
    }

    void clear() {
        freeze();
        leg = null;
    }

    String summary() {
        long seconds = ((frozen() ? leg.end : SystemClock.elapsedRealtime()) - leg.start) / 1000;
        String state = leg.segment.full() ? "Map full" : frozen() ? "Paused" : "Recording";
        String stats = String.format(java.util.Locale.ROOT, "%s  ·  %d:%02d  ·  %d readings  ·  %d steps",
            state, seconds / 60, seconds % 60, leg.segment.size(), leg.segment.steps());
        if (!frozen()) return stats + "\n" + leg.scans + " nearby scans" + (scanStatus.isEmpty() ? "  ·  Auto every 35 s" : "  ·  " + scanStatus);
        return stats + "\n" + (leg.segment.usesSteps(leg.end) ? "Step-based" : "Time-based")
            + " position estimates";
    }
}
