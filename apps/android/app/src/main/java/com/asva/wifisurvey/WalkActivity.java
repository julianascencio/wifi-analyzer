package com.asva.wifisurvey;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** One level per map. A camera walk owns its own origin and cannot be extended manually. */
public final class WalkActivity extends Activity {
    private static final int ROOM = 21, LOCATION = 22, CSV = 23, PLY = 24;
    private static final int INK = 0xff102d43, GREEN = 0xff006c5a, MUTED = 0xff506576;
    private static final String FINE = Manifest.permission.ACCESS_FINE_LOCATION;
    private static final DateTimeFormatter DATE =
        DateTimeFormatter.ofPattern("dd MMM HH:mm").withZone(ZoneId.systemDefault());
    private final Map<String, String> labels = new HashMap<>();
    private SharedPreferences prefs;
    private String salt, layer;
    private WalkStore walk;
    private WifiMonitor radio;
    private FreshScan scan;
    private boolean started, spatial;
    private double x, y;
    private SignalMapView map;
    private SignalField field;
    private TextView guidance, details, status, live;
    private Button maps, layers, camera, mode, xy, mark, nearby, export;
    private LinearLayout manual;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("walk-prefs", MODE_PRIVATE);
        SharedPreferences path = getSharedPreferences("path-v1", MODE_PRIVATE);
        salt = path.getString("salt", "");
        readStopLabels(path);
        radio = new WifiMonitor(this, salt, this::connection);
        scan = new FreshScan(this);
        layout();
        String id = prefs.getString("walk", null);
        if (id == null || !open(id)) newMap("Manual map");
        if (state != null && walk.id().equals(state.getString("id"))) {
            x = state.getDouble("x");
            y = state.getDouble("y");
            spatial = state.getBoolean("3d");
            layer = state.getString("layer");
            render(true);
        }
    }

    private void readStopLabels(SharedPreferences path) {
        try {
            PathHistory history = PathHistory.restore(path.getString("results", PathHistory.HEADER));
            for (int i = 0; i < path.getInt("points", 3); i++) {
                PathHistory.Summary test = history.summary(i, System.currentTimeMillis());
                if (test == null || !test.fresh) continue;
                String key = test.last.ap;
                labels.put(key, labels.containsKey(key) ? "Multiple stops" : PathHistory.name(i));
            }
        } catch (RuntimeException invalid) { labels.clear(); }
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("id", walk.id());
        out.putString("layer", layer);
        out.putBoolean("3d", spatial);
        out.putDouble("x", x);
        out.putDouble("y", y);
    }

    @Override protected void onStart() {
        super.onStart();
        started = true;
        radio.start();
        connection();
    }

    @Override protected void onStop() {
        started = false;
        if (scan.pending()) {
            scan.cancel();
            message("Scan interrupted. No nearby readings added.");
        }
        radio.stop();
        super.onStop();
    }

    private void layout() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xfff3f6f8);
        scroll.setOnApplyWindowInsetsListener((v, i) -> {
            v.setPadding(i.getSystemWindowInsetLeft(), i.getSystemWindowInsetTop(),
                i.getSystemWindowInsetRight(), i.getSystemWindowInsetBottom());
            return i;
        });
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(14), dp(6), dp(14), dp(20));
        scroll.addView(page);
        LinearLayout header = row(page);
        expand(text(header, "Signal map", 23, INK, true));
        button(header, "Done", this::finish);
        LinearLayout actions = row(page);
        maps = button(actions, "", this::chooseMap);
        expand(maps);
        camera = button(actions, "Scan room", () -> nameMap(true));
        primary(camera);
        LinearLayout view = row(page);
        layers = button(view, "Radios", this::chooseLayer);
        expand(layers);
        button(view, "Fit", () -> map.fit());
        mode = button(view, "3D", () -> { spatial = !spatial; render(true); });
        map = new SignalMapView(this);
        page.addView(map, -1, dp(318));
        map.setPickListener((xx, yy) -> {
            if (walk.camera || scan.pending()) return;
            pick(Math.round(xx * 10) / 10.0, Math.round(yy * 10) / 10.0);
        });
        details = text(page, "", 13, MUTED, false);
        guidance = text(page, "", 15, INK, true);
        live = text(page, "", 14, GREEN, true);
        manual = row(page);
        xy = button(manual, "", this::coordinates);
        expand(xy);
        mark = button(manual, "Mark signal", () -> record(false));
        primary(mark);
        status = text(page, "", 14, INK, false);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        message("");
        LinearLayout controls = row(page);
        nearby = button(controls, "Scan nearby APs", () -> record(true));
        expand(nearby);
        export = button(controls, "Export", this::exportOptions);
        expand(export);
        text(page, "Use a separate map per floor. Hold a point to inspect it. Pinch to zoom. In 2D, drag to pan and tap to set a position. "
            + "In 3D, drag to rotate. Gray dots come from camera tracking. An arrow shows a local trend "
            + "toward stronger readings. It cannot locate a transmitter.", 13, MUTED, false);
        text(page, "Mark signal uses Android’s latest connected reading, which may lag. Scan nearby APs "
            + "requires a fresh scan. Each radio, frequency and measurement method has a separate layer.",
            13, MUTED, false);
        button(page, "Delete this map", this::delete);
        setContentView(scroll);
    }

    private void newMap(String name) {
        walk = WalkStore.create(this, name, false);
        x = y = 0;
        layer = null;
        spatial = false;
        prefs.edit().remove("walk").apply();
        render(true);
    }

    private boolean open(String id) {
        try {
            walk = WalkStore.load(this, id);
            prefs.edit().putString("walk", walk.id()).apply();
            WalkStore.Reading r = walk.last();
            x = r == null ? 0 : r.point.x;
            y = r == null ? 0 : r.point.y;
            layer = r == null ? null : r.key();
            spatial = walk.camera && walk.depthCount() > 0;
            render(true);
            return true;
        } catch (IOException | IllegalArgumentException error) {
            message("Could not read that map. Other saved maps are still available.");
            return false;
        }
    }

    private void nameMap(boolean cameraMode) {
        if (scan.pending()) return;
        EditText name = new EditText(this);
        name.setSingleLine(true);
        name.setFilters(new InputFilter[]{new InputFilter.LengthFilter(48)});
        name.setHint("Apartment 1 · Living room");
        new AlertDialog.Builder(this).setTitle(cameraMode ? "New room scan" : "New manual map")
            .setMessage(cameraMode ? "Use the camera to estimate your path and room points. Your existing maps stay separate."
                : "Pick a fixed origin for this floor. Each reading saves the map automatically.")
            .setView(name).setNegativeButton("Cancel", null)
            .setPositiveButton(cameraMode ? "Continue" : "Create", (dialog, which) -> {
                String label = name.getText().toString();
                if (cameraMode) {
                    startActivityForResult(new Intent(this, DepthActivity.class).putExtra("label", label), ROOM);
                } else {
                    message("");
                    newMap(label);
                    persist(0);
                }
            }).show();
    }

    private void chooseMap() {
        if (scan.pending()) return;
        List<WalkStore> index = WalkStore.index(this);
        List<String> options = new ArrayList<>();
        options.add("+ New manual map");
        for (WalkStore saved : index) {
            options.add(saved.name + "  ·  " + (saved.camera ? "Room scan" : "Manual")
                + "\n" + DATE.format(Instant.ofEpochMilli(saved.created)));
        }
        new AlertDialog.Builder(this).setTitle("Your maps")
            .setItems(options.toArray(new String[0]), (d, i) -> {
                if (i == 0) nameMap(false);
                else { message(""); open(index.get(i - 1).id()); }
            }).show();
    }

    private static String tag(String ap) { return "AP " + ap.substring(3, 9).toUpperCase(Locale.ROOT); }

    private String describe(WalkStore.Reading r) {
        String known = labels.get(r.ap);
        return (known == null ? "" : known + " · ") + tag(r.ap) + " · " + r.mhz + " MHz"
            + (r.nearby ? " · scan" : " · link");
    }

    private void chooseLayer() {
        List<List<WalkStore.Reading>> all = new ArrayList<>(walk.layers().values());
        if (all.isEmpty()) { message("Record Wi-Fi readings to select a radio."); return; }
        all.sort((a, b) -> Integer.compare(b.size(), a.size()));
        String[] options = new String[all.size()];
        for (int i = 0; i < all.size(); i++) {
            List<WalkStore.Reading> group = all.get(i);
            WalkStore.Reading r = group.get(group.size() - 1);
            options[i] = describe(r) + "\n" + group.size() + " readings · Last " + r.point.dbm + " dBm";
        }
        new AlertDialog.Builder(this).setTitle("Radio layers")
            .setItems(options, (d, i) -> { layer = all.get(i).get(0).key(); message(""); render(true); })
            .show();
    }

    private void render(boolean fit) {
        Map<String, List<WalkStore.Reading>> groups = walk.layers();
        if (!groups.containsKey(layer)) layer = walk.last() == null ? null : walk.last().key();
        List<WalkStore.Reading> rows = groups.getOrDefault(layer, Collections.emptyList());
        List<SignalField.Sample> points = new ArrayList<>();
        for (WalkStore.Reading r : rows) points.add(r.point);
        field = new SignalField(points);
        maps.setText(getString(R.string.walk_menu, walk.name));
        mode.setText(spatial ? R.string.show_plan : R.string.show_cloud);
        layers.setText(rows.isEmpty() ? getString(R.string.empty_layers)
            : getString(R.string.radio_layer, tag(rows.get(0).ap), groups.size()));
        layers.setEnabled(!rows.isEmpty());
        String detail = rows.isEmpty() ? "No signal samples yet" : describe(rows.get(0))
            + " · " + rows.size() + (rows.size() == 1 ? " reading" : " readings");
        if (walk.camera) detail += " · " + walk.depthCount() + " room points";
        details.setText(detail);
        manual.setVisibility(walk.camera || spatial ? View.GONE : View.VISIBLE);
        nearby.setVisibility(walk.camera || spatial ? View.GONE : View.VISIBLE);
        export.setEnabled(!rows.isEmpty() || walk.depthCount() > 0);
        if (spatial) guidance.setText(R.string.cloud_help);
        else if (!walk.camera && rows.isEmpty()) guidance.setText(R.string.manual_help);
        else if (rows.isEmpty()) guidance.setText(R.string.geometry_only);
        else guidance.setText(field.direction());
        map.setThreeD(spatial);
        draw();
        if (fit) map.fit();
        connection();
    }

    private void draw() {
        map.show(field, walk.geometry, walk.camera ? Double.NaN : x, walk.camera ? Double.NaN : y);
        xy.setText(String.format(Locale.ROOT, "X %.1f   Y %.1f m", x, y));
    }

    private void pick(double xx, double yy) {
        if (!Double.isFinite(xx) || !Double.isFinite(yy) || Math.max(Math.abs(xx), Math.abs(yy)) > 10000) {
            message("Use finite coordinates within 10 km of the origin.");
            return;
        }
        x = xx;
        y = yy;
        message("");
        draw();
    }

    private void coordinates() {
        LinearLayout form = new LinearLayout(this);
        EditText first = coordinate(form, "X in metres", x);
        EditText second = coordinate(form, "Y in metres", y);
        new AlertDialog.Builder(this).setTitle("Position in metres").setView(form)
            .setNegativeButton("Cancel", null).setPositiveButton("Set", (d, i) -> {
                try {
                    pick(Double.parseDouble(first.getText().toString().replace(',', '.')),
                        Double.parseDouble(second.getText().toString().replace(',', '.')));
                    map.fit();
                } catch (NumberFormatException invalid) { message("Enter X and Y in metres."); }
            }).show();
    }

    private EditText coordinate(LinearLayout parent, String label, double value) {
        EditText input = new EditText(this);
        input.setContentDescription(label);
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL
            | InputType.TYPE_NUMBER_FLAG_SIGNED);
        input.setText(String.format(Locale.getDefault(), "%.1f", value));
        parent.addView(input);
        expand(input);
        return input;
    }

    private void connection() {
        WifiMonitor.Link link = radio.current();
        String description = WalkStore.valid(link)
            ? "Live  ·  " + tag(link.apId) + "  ·  " + link.rssiDbm + " dBm  ·  " + PathHistory.band(link.frequencyMhz)
            : "For Wi-Fi readings, enable Wi-Fi and precise location.";
        live.setText(description);
        live.setVisibility(walk.camera ? View.GONE : View.VISIBLE);
        boolean available = !scan.pending();
        for (View v : new View[]{camera, mark, nearby, xy, maps, mode}) {
            v.setEnabled(available);
            v.setAlpha(available ? 1f : .45f);
        }
    }

    private void record(boolean all) {
        if (walk.camera || spatial || scan.pending()) return;
        if (checkSelfPermission(FINE) != PackageManager.PERMISSION_GRANTED) {
            if (prefs.getBoolean("requested", false) && !shouldShowRequestPermissionRationale(FINE)) {
                openSettings(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", getPackageName(), null)));
            } else {
                prefs.edit().putBoolean("requested", true).apply();
                requestPermissions(new String[]{FINE, Manifest.permission.ACCESS_COARSE_LOCATION}, LOCATION);
            }
            return;
        }
        int before = walk.sampleCount();
        if (before == WalkStore.MAX_SAMPLES) { message("Map full. Start another map."); return; }
        WifiMonitor.Link link = radio.current();
        if (!all) {
            if (!WalkStore.valid(link)) {
                message("Check system Location and connect to Wi-Fi without VPN. Tap again when the live AP appears.");
                openSettings(new Intent(link == null ? Settings.ACTION_WIFI_SETTINGS : Settings.ACTION_LOCATION_SOURCE_SETTINGS));
                return;
            }
            walk.sample(x, y, 0, link);
            if (persist(before)) {
                layer = walk.last().key();
                message("Saved " + link.rssiDbm + " dBm. Move to the next position and tap the grid.");
            }
            render(false);
            return;
        }
        message("Scanning nearby radios. Stay at this position…");
        scan.request(salt, results -> {
            if (before + results.size() > WalkStore.MAX_SAMPLES) {
                message("Not enough space in this map for all readings. Start another map.");
            } else {
                String current = null, strongest = null;
                int best = -128;
                for (FreshScan.Point p : results) {
                    walk.scan(x, y, p.ap, p.mhz, p.dbm, p.time);
                    if (p.dbm > best) { strongest = walk.last().key(); best = p.dbm; }
                    if (link != null && p.ap.equals(link.apId)) current = walk.last().key();
                }
                if (persist(before)) {
                    if (layer == null || !layer.endsWith("/scan")) layer = current == null ? strongest : current;
                    message("Saved " + results.size() + " fresh readings. Tap the AP above to switch radios.");
                }
            }
            render(false);
        }, reason -> { message(reason); connection(); });
        connection();
    }

    private void openSettings(Intent intent) {
        try { startActivity(intent); }
        catch (ActivityNotFoundException missing) { message("Check Wi-Fi and Location in Settings."); }
    }

    private boolean persist(int before) {
        try {
            walk.save();
            prefs.edit().putString("walk", walk.id()).apply();
            return true;
        } catch (IOException error) {
            walk.truncate(before);
            message("Map could not be saved. Check free space and retry.");
            return false;
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code != LOCATION) return;
        radio.stop();
        if (started) radio.start();
        message("Precise location and system Location are needed. Tap the measurement again when ready.");
        connection();
    }

    private void delete() {
        if (scan.pending()) return;
        new AlertDialog.Builder(this).setTitle("Delete this map?")
            .setMessage("Remove its Wi-Fi and camera points from the phone? Exported files remain.")
            .setNegativeButton("Cancel", null).setPositiveButton("Delete", (d, i) -> {
                if (!walk.delete()) { message("Could not delete this map."); return; }
                newMap("Manual map");
                message("Map deleted. Tap the map name to open a saved map.");
            }).show();
    }

    private void exportOptions() {
        List<String> formats = new ArrayList<>();
        if (layer != null) formats.add("Wi-Fi CSV · selected layer");
        formats.add("3D PLY · room and selected layer");
        new AlertDialog.Builder(this).setTitle("Export private coordinates")
            .setItems(formats.toArray(new String[0]), (d, i) -> {
                boolean csv = layer != null && i == 0;
                Intent save = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType(csv ? "text/csv" : "application/octet-stream")
                    .putExtra(Intent.EXTRA_TITLE, csv ? "wifi-map.csv" : "room.ply");
                try { startActivityForResult(save, csv ? CSV : PLY); }
                catch (ActivityNotFoundException missing) { message("No file picker available."); }
            }).show();
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null) return;
        if (request == ROOM) {
            String id = data.getStringExtra("walk");
            if (id != null && open(id)) message("Room scan saved on this phone.");
            return;
        }
        Uri uri = data.getData();
        if ((request != CSV && request != PLY) || uri == null) return;
        WalkStore source = walk.snapshot();
        String selected = layer;
        new Thread(() -> {
            try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                if (out == null) throw new IOException("Missing stream");
                String content = request == CSV ? source.csv(selected) : source.ply(selected);
                out.write(content.getBytes(StandardCharsets.UTF_8));
            } catch (IOException | RuntimeException error) {
                runOnUiThread(() -> message("Export failed. Try another location."));
                return;
            }
            runOnUiThread(() -> message("Export complete. Review private coordinates before sharing."));
        }, "export-map").start();
    }

    private void message(String value) {
        status.setText(value);
        status.setVisibility(value.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private LinearLayout row(LinearLayout parent) {
        LinearLayout group = new LinearLayout(this);
        group.setGravity(Gravity.CENTER_VERTICAL);
        parent.addView(group);
        return group;
    }

    private TextView text(LinearLayout parent, String value, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setPadding(dp(3), dp(4), dp(3), dp(4));
        if (bold) view.setTypeface(Typeface.DEFAULT_BOLD);
        parent.addView(view);
        return view;
    }

    private Button button(LinearLayout parent, String label, Runnable tap) {
        Button b = new Button(this, null, android.R.attr.borderlessButtonStyle);
        b.setAllCaps(false);
        b.setText(label);
        b.setTextSize(15);
        b.setTextColor(GREEN);
        b.setMinWidth(dp(52));
        b.setMinHeight(dp(48));
        b.setPadding(dp(8), dp(4), dp(8), dp(4));
        b.setOnClickListener(v -> tap.run());
        parent.addView(b);
        return b;
    }

    private void primary(Button b) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(GREEN);
        bg.setCornerRadius(dp(14));
        b.setBackground(bg);
        b.setPadding(dp(16), dp(5), dp(16), dp(5));
        b.setTextColor(0xffffffff);
    }

    private static void expand(View v) { v.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1)); }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
