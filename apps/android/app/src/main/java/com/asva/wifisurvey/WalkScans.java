package com.asva.wifisurvey;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Foreground nearby observations. A system scan can arrive between our own requests. */
final class WalkScans {
    // Android 9+ normally allows four foreground requests per two minutes.
    private static final long INTERVAL_MS = 35_000;
    private static final String SETTINGS = "Enable Wi-Fi, precise location and system Location.";
    private final Context app;
    private final WifiManager wifi;
    private final Handler timer = new Handler(Looper.getMainLooper());
    private Session session;
    private long nextRequestMs;

    WalkScans(Context context) {
        app = context.getApplicationContext();
        wifi = app.getSystemService(WifiManager.class);
    }

    void start(String salt, Consumer<List<FreshScan.Point>> receive, Consumer<String> status) {
        stop();
        if (wifi == null || !FreshScan.permitted(app)) {
            status.accept(SETTINGS);
            return;
        }
        Session next = new Session(salt, receive, status);
        try {
            // This filter contains only the protected Android system broadcast.
            app.registerReceiver(next, new IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION));
        } catch (SecurityException denied) {
            status.accept(SETTINGS);
            return;
        }
        session = next;
        // Stopping and restarting between legs must not spend another scan quota.
        long remaining = nextRequestMs - SystemClock.elapsedRealtime();
        if (remaining > 0) timer.postDelayed(next, remaining);
        else next.run();
    }

    void stop() {
        Session previous = session;
        if (previous == null) return;
        session = null;
        timer.removeCallbacksAndMessages(null);
        app.unregisterReceiver(previous);
    }

    // A receiver per walk keeps queued broadcasts from crossing floors or sessions.
    private final class Session extends BroadcastReceiver implements Runnable {
        private final long started = SystemClock.elapsedRealtimeNanos() / 1000;
        private final Map<String, Long> lastSeen = new HashMap<>();
        private final String salt;
        private final Consumer<List<FreshScan.Point>> receive;
        private final Consumer<String> status;
        private final Runnable timeout;

        Session(String salt, Consumer<List<FreshScan.Point>> receive, Consumer<String> status) {
            this.salt = salt;
            this.receive = receive;
            this.status = status;
            timeout = () -> {
                if (session == this) status.accept("No fresh nearby scan yet. Retrying automatically.");
            };
        }

        @Override @SuppressWarnings("deprecation") public void run() {
            if (session != this) return;
            timer.postDelayed(this, INTERVAL_MS);
            // Keep listening even if Android throttles or rejects the active request.
            boolean accepted;
            try {
                if (!FreshScan.permitted(app) || !wifi.isWifiEnabled()) {
                    status.accept(SETTINGS);
                    return;
                }
                nextRequestMs = SystemClock.elapsedRealtime() + INTERVAL_MS;
                accepted = wifi.startScan();
            } catch (SecurityException denied) { status.accept(SETTINGS); return; }
            if (accepted) timer.postDelayed(timeout, 15_000);
            else status.accept("Nearby scan declined or throttled. Retrying automatically.");
        }

        @Override public void onReceive(Context context, Intent intent) {
            if (session != this || !WifiManager.SCAN_RESULTS_AVAILABLE_ACTION.equals(intent.getAction())) return;
            if (!intent.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false)) {
                timer.removeCallbacks(timeout);
                status.accept("Nearby scan failed or throttled. Retrying automatically.");
                return;
            }
            List<FreshScan.Point> points;
            try {
                if (!FreshScan.permitted(app)) { status.accept(SETTINGS); return; }
                points = FreshScan.collect(salt, started, lastSeen, wifi.getScanResults());
            } catch (SecurityException denied) { status.accept(SETTINGS); return; }
            if (!points.isEmpty()) {
                timer.removeCallbacks(timeout);
                receive.accept(points);
            }
        }
    }
}
