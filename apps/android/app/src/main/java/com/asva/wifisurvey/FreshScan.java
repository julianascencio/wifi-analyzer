package com.asva.wifisurvey;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/** One explicitly requested, foreground scan. Deliver only observations newer than the request. */
final class FreshScan extends BroadcastReceiver {
    static final class Point {
        final String ap;
        final int mhz, dbm;
        final long time;

        Point(String ap, int mhz, int dbm, long time) {
            this.ap = ap;
            this.mhz = mhz;
            this.dbm = dbm;
            this.time = time;
        }
    }

    private final Context app;
    private final Handler timer = new Handler(Looper.getMainLooper());
    private boolean listening;
    private long started;
    private String salt;
    private Consumer<List<Point>> receive;
    private Consumer<String> failure;
    private final Runnable timeout = () -> fail("Scan timed out. Stay in place and try again later.");

    FreshScan(Context context) { app = context.getApplicationContext(); }
    boolean pending() { return listening; }

    @SuppressWarnings("deprecation")
    void request(String sessionSalt, Consumer<List<Point>> receive, Consumer<String> failure) {
        if (listening) return;
        this.salt = sessionSalt;
        this.receive = receive;
        this.failure = failure;
        try {
            WifiManager manager = app.getSystemService(WifiManager.class);
            if (manager == null || !permitted(app)) { fail("Allow precise location and enable Wi-Fi."); return; }
            // Only a protected Android system broadcast is registered.
            app.registerReceiver(this, new IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION));
            listening = true;
            started = SystemClock.elapsedRealtimeNanos() / 1000;
            if (!manager.startScan()) {
                fail("Scan rejected. Check Wi-Fi and Location, or wait for Android's scan limit.");
                return;
            }
            timer.postDelayed(timeout, 15000);
        } catch (SecurityException denied) { fail("Enable Wi-Fi, precise location and system Location."); }
    }

    static boolean permitted(Context app) {
        return app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
            == PackageManager.PERMISSION_GRANTED;
    }

    void cancel() {
        timer.removeCallbacks(timeout);
        if (listening) app.unregisterReceiver(this);
        listening = false;
    }

    private void fail(String message) {
        cancel();
        failure.accept(message);
    }

    static boolean usable(long requested, long observed, long now, String id, int mhz, int dbm) {
        return observed >= requested && observed <= now && id != null
            && id.matches("(?i)[0-9a-f][02468ace](:[0-9a-f]{2}){5}")
            && !id.equals("02:00:00:00:00:00") && !id.equals("00:00:00:00:00:00")
            && dbm < 0 && dbm > -127 && mhz >= 2300 && mhz <= 7125;
    }

    // ScanResult timestamps are elapsed microseconds since boot. Only convert to
    // wall time after filtering so a clock correction cannot replay observations.
    static final class Batch {
        private final String salt;
        private final long earliest, now, wall;
        private final Map<String, Long> lastSeen;
        private final Map<String, Point> points = new LinkedHashMap<>();

        Batch(String salt, long started, long now, long wall, Map<String, Long> lastSeen) {
            this.salt = salt;
            this.earliest = Math.max(started, now - 15_000_000L);
            this.now = now;
            this.wall = wall;
            this.lastSeen = lastSeen;
            lastSeen.values().removeIf(t -> t < earliest);
        }

        void add(long observed, String bssid, int mhz, int dbm) {
            if (!usable(earliest, observed, now, bssid, mhz, dbm)) return;
            String ap = SurveyRow.apId(salt, bssid.toLowerCase(Locale.ROOT));
            String key = ap + "/" + mhz;
            if (observed <= lastSeen.getOrDefault(key, 0L)) return;
            lastSeen.put(key, observed);
            points.put(key, new Point(ap, mhz, dbm, wall - (now - observed) / 1000));
        }

        List<Point> points() { return new ArrayList<>(points.values()); }
    }

    static List<Point> collect(String salt, long started, Map<String, Long> lastSeen,
                               List<ScanResult> observations) {
        Batch batch = new Batch(salt, started, SystemClock.elapsedRealtimeNanos() / 1000,
            System.currentTimeMillis(), lastSeen);
        for (ScanResult r : observations) batch.add(r.timestamp, r.BSSID, r.frequency, r.level);
        return batch.points();
    }

    @Override public void onReceive(Context context, Intent intent) {
        if (!listening || !WifiManager.SCAN_RESULTS_AVAILABLE_ACTION.equals(intent.getAction())) return;
        if (!intent.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false) || !permitted(app)) {
            fail("Scan failed or throttled. No cached readings saved.");
            return;
        }
        List<Point> samples;
        try {
            WifiManager manager = app.getSystemService(WifiManager.class);
            if (manager == null) { fail("Wi-Fi unavailable."); return; }
            samples = collect(salt, started, new HashMap<>(), manager.getScanResults());
        } catch (SecurityException denied) { fail("Enable precise location and system Location."); return; }
        cancel();
        if (samples.isEmpty()) failure.accept("No fresh Wi-Fi readings. Stay here and retry later.");
        else receive.accept(samples);
    }
}
