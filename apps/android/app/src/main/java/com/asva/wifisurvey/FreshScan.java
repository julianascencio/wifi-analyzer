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
import java.util.List;
import java.util.Locale;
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
            if (manager == null || !permitted()) { fail("Allow precise location and enable Wi-Fi."); return; }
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

    private boolean permitted() {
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
            && dbm < 0 && dbm >= -127 && mhz >= 2300 && mhz <= 7125;
    }

    @Override public void onReceive(Context context, Intent intent) {
        if (!listening || !WifiManager.SCAN_RESULTS_AVAILABLE_ACTION.equals(intent.getAction())) return;
        if (!intent.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false) || !permitted()) {
            fail("Scan failed or throttled. No cached readings saved.");
            return;
        }
        List<Point> samples = new ArrayList<>();
        try {
            WifiManager manager = app.getSystemService(WifiManager.class);
            if (manager == null) { fail("Wi-Fi unavailable."); return; }
            List<ScanResult> observations = manager.getScanResults();
            long now = SystemClock.elapsedRealtimeNanos() / 1000;
            long wall = System.currentTimeMillis();
            for (ScanResult r : observations) {
                if (!usable(started, r.timestamp, now, r.BSSID, r.frequency, r.level)) continue;
                samples.add(new Point(SurveyRow.apId(salt, r.BSSID.toLowerCase(Locale.ROOT)),
                    r.frequency, r.level, wall - (now - r.timestamp) / 1000));
            }
        } catch (SecurityException denied) { fail("Enable precise location and system Location."); return; }
        cancel();
        if (samples.isEmpty()) failure.accept("No fresh Wi-Fi readings. Stay here and retry later.");
        else receive.accept(samples);
    }
}
