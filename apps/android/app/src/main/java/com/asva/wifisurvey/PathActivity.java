package com.asva.wifisurvey;

import static com.asva.wifisurvey.PathHistory.*;
import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Foreground test of a manually selected stop. No service, periodic downloads or scans. */
public final class PathActivity extends Activity {
    private static final int PERMISSION = 11, EXPORT = 12;
    private static final String FINE = Manifest.permission.ACCESS_FINE_LOCATION;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private PathView ui;
    private WifiMonitor radio;
    private SharedPreferences prefs;
    private PathHistory history;
    private int selected, points, remaining;
    private boolean readable = true, started;
    private WifiProbe probe;
    private WifiMonitor.Link startLink;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("path-v1", MODE_PRIVATE);
        if (!prefs.contains("salt")) newSession();
        points = prefs.getInt("points", 3);
        selected = prefs.getInt("selected", MODEM);
        try {
            history = PathHistory.restore(prefs.getString("results", HEADER));
        } catch (RuntimeException corrupt) {
            history = new PathHistory();
            readable = false; // Do not overwrite or append to unknown data.
        }
        radio = monitor();
        ui = new PathView(this);
        if (!readable) ui.message("Saved results could not be read. Reset tests to start again.");
        render();
    }

    private WifiMonitor monitor() {
        return new WifiMonitor(this, prefs.getString("salt", ""), this::connectionChanged);
    }

    private void newSession() {
        history = new PathHistory();
        selected = MODEM;
        points = 3;
        readable = true;
        prefs.edit().remove("results").remove("selected").remove("points")
            .putString("salt", UUID.randomUUID().toString()).apply();
    }

    @Override protected void onStart() {
        super.onStart();
        started = true;
        radio.start();
        render();
    }

    @Override protected void onStop() {
        started = false;
        cancel("Test stopped when the app left the screen. Current run discarded.");
        radio.stop();
        super.onStop();
    }

    @Override protected void onDestroy() {
        worker.shutdownNow();
        super.onDestroy();
    }

    private boolean precise() {
        return checkSelfPermission(FINE) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean needsSettings() {
        return prefs.getBoolean("asked", false) && !shouldShowRequestPermissionRationale(FINE);
    }

    private void render() {
        ui.render(history, selected, points, probe != null, readable);
        connectionChanged();
    }

    private void connectionChanged() {
        WifiMonitor.Link link = radio.current();
        String action, caution = "";
        if (probe != null) {
            if (!precise() || !startLink.sameRoute(link)) {
                cancel("Wi-Fi, AP or channel changed. Stay still and repeat the test.");
                return;
            }
            action = "Cancel test";
        } else if (!precise()) {
            action = needsSettings() ? "Open app permissions" : "Allow Wi-Fi details";
            caution = "Android needs precise location to identify the Wi-Fi access point. No GPS is recorded.";
        } else if (link == null) {
            action = "Open Wi-Fi settings";
        } else if (link.apId == null || link.frequencyMhz <= 0) {
            action = "Check Location settings";
            caution = "Wi-Fi details hidden. Turn on system Location and reconnect to Wi-Fi.";
        } else {
            action = "Test " + name(selected);
            long now = System.currentTimeMillis();
            for (int i = 0; i < points; i++) {
                Summary known = history.summary(i, now);
                if (known == null || !known.fresh) continue;
                if (i != selected && known.last.ap.equals(link.apId)) {
                    caution = "Still on the AP used at " + name(i)
                        + ". Check your connection before testing a different device.";
                    break;
                }
                if (i == selected && (!known.last.ap.equals(link.apId)
                        || known.last.mhz != link.frequencyMhz)) {
                    caution = "AP or channel changed. Your next test starts a new median.";
                }
            }
        }
        ui.connection(link, action, caution);
    }

    void select(int point) {
        if (probe != null || !readable) return;
        selected = point;
        prefs.edit().putInt("selected", point).putInt("points", points).apply();
        ui.message("");
        render();
        ui.top();
    }

    void addApartment() {
        if (probe != null || !readable) return;
        points++;
        select(points - 1);
    }

    void primary() {
        if (probe != null) {
            cancel("Cancelled. Current run discarded.");
            return;
        }
        if (!readable) return;
        if (!precise()) {
            if (needsSettings()) {
                settings(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", getPackageName(), null)));
            } else {
                prefs.edit().putBoolean("asked", true).apply();
                requestPermissions(new String[]{FINE, Manifest.permission.ACCESS_COARSE_LOCATION}, PERMISSION);
            }
            return;
        }
        WifiMonitor.Link link = radio.current();
        if (link == null) { wifiSettings(); return; }
        if (link.apId == null || link.frequencyMhz <= 0) {
            settings(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS));
            return;
        }
        if (!active(link)) {
            ui.message("Wi-Fi is changing. Wait for it to reconnect and retry.");
            return;
        }
        remaining = ui.runs();
        launch(link);
    }

    private void launch(WifiMonitor.Link link) {
        startLink = link;
        WifiProbe run = new WifiProbe(link.network);
        probe = run;
        ui.message("Testing " + name(selected) + " · " + (ui.runs() - remaining + 1)
            + "/" + ui.runs() + ". Stay here and keep the app open.");
        render();
        worker.execute(() -> {
            try {
                WifiProbe.Result result = run.run();
                runOnUiThread(() -> complete(run, result));
            } catch (IOException | RuntimeException e) {
                runOnUiThread(() -> {
                    if (probe == run) cancel("Download failed. Check Internet access and retry. Current run discarded.");
                });
            }
        });
    }

    private boolean active(WifiMonitor.Link link) {
        ConnectivityManager manager = getSystemService(ConnectivityManager.class);
        return manager != null && link.network.equals(manager.getActiveNetwork());
    }

    private void complete(WifiProbe run, WifiProbe.Result result) {
        if (run != probe || !started) return;
        if (!precise() || !startLink.sameRoute(radio.current()) || !active(startLink)) {
            cancel("Wi-Fi changed during this test. Current run discarded.");
            return;
        }
        probe = null;
        history.add(new Reading(System.currentTimeMillis(), selected, startLink.apId,
            startLink.frequencyMhz, startLink.rssiDbm, startLink.linkMbps,
            result.mbps, result.latencyMs, result.bytes));
        startLink = null;
        prefs.edit().putString("results", history.csv()).apply();
        if (--remaining > 0) {
            launch(radio.current());
            return;
        }
        ui.message(ui.runs() == 1 ? "Test saved." : "Three tests saved. Compare medians below.");
        render();
    }

    private void cancel(String reason) {
        if (probe == null) return;
        probe.cancel();
        probe = null;
        startLink = null;
        ui.message(reason + (remaining < ui.runs() ? " Earlier completed runs are saved." : ""));
        render();
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(code, permissions, grants);
        if (code != PERMISSION) return;
        radio.stop();
        if (started) radio.start();
        ui.message(precise() ? "" : "Choose precise location while using the app to enable tests.");
        render();
    }

    void openPerson() { startActivity(new Intent(this, PersonActivity.class)); }
    void openMap() {
        startActivity(new Intent(this, WalkActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
    }
    void openDevices() { startActivity(new Intent(this, DevicesActivity.class)); }
    void openSurvey() { startActivity(new Intent(this, MainActivity.class)); }
    void wifiSettings() { settings(new Intent(Settings.ACTION_WIFI_SETTINGS)); }

    private void settings(Intent intent) {
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException unavailable) {
            ui.message("Open Settings on your phone to change this option.");
        }
    }

    void reset() {
        new AlertDialog.Builder(this).setTitle("Reset speed tests?")
            .setMessage("Remove all speed results, added apartments and test AP labels from this phone? "
                + "Signal surveys, maps, devices and exported files will stay intact.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Reset", (dialog, which) -> {
                radio.stop();
                newSession();
                radio = monitor();
                if (started) radio.start();
                ui.message("");
                render();
                ui.top();
            }).show();
    }

    void export() {
        Intent output = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("text/csv").putExtra(Intent.EXTRA_TITLE, "wifi-path.csv");
        try {
            startActivityForResult(output, EXPORT);
        } catch (ActivityNotFoundException missing) {
            ui.message("No document picker is available.");
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != EXPORT || result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        byte[] bytes = history.csv().getBytes(StandardCharsets.UTF_8);
        worker.execute(() -> {
            try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                if (out == null) throw new IOException("No output stream");
                out.write(bytes);
            } catch (IOException | SecurityException error) {
                runOnUiThread(() -> ui.message("Export failed. Try another location."));
                return;
            }
            runOnUiThread(() -> ui.message("Speed tests exported. Review AP labels before sharing."));
        });
        ui.top();
    }
}
