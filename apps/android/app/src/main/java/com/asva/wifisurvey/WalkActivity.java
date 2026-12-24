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
import android.location.LocationManager;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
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
import java.util.UUID;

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
    private boolean started, spatial, locating;
    private static final long INTERVAL = 35_000;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable repeatScan = this::locateOnce;
    private final Runnable expire = () -> {
        clearPhone();
        message("Estimate expired. Tap Locate phone for a fresh scan.");
    };
    private WifiFingerprint reference;
    private CheckBox repeat;
    private Button locate, resumeSurvey;
    private LinearLayout tracking;
    private TextView progress;
    private boolean fixVisible;
    private long nextScan;
    private Runnable afterGrant;
    private double x, y;
    private SignalMapView map;
    private SignalField field;
    private TextView guidance, details, status, live;
    private Button maps, layers, camera, mode, xy, mark, nearby, export;
    private LinearLayout manual, tabs, recording, controls, options, layerBar;
    private Button startWalk, saveLeg, finishWalk, snapshot, monitor, remove, how, speed, devices;
    private TextView instructions, stats, optional, tips, gestures;
    private LiveTrace trace;
    private WalkRecorder recorder;
    private boolean continuous = true;
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (!started || !continuous || walk.camera) return;
            trace.tick(radio.current());
            if (recorder.active()) showRecording();
            ui.postDelayed(this, 1000);
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("walk-prefs", MODE_PRIVATE);
        loadRadio();
        scan = new FreshScan(this);
        recorder = new WalkRecorder(this);
        continuous = state == null || state.getBoolean("continuous", true);
        layout();
        List<WalkStore> maps = WalkStore.index(this);
        // Existing 0.3/0.4 surveys shared the speed-test salt. Preserve their radio
        // identities even if the user resets speed results after upgrading.
        SharedPreferences.Editor migration = prefs.edit();
        for (WalkStore saved : maps) {
            String key = "salt." + saved.id();
            if (!saved.camera && !prefs.contains(key)) migration.putString(key, salt);
        }
        migration.apply();
        String home = WalkStore.wifiHome(maps, prefs.getString("wifi", prefs.getString("walk", null)));
        String id = state == null ? home : state.getString("id", home);
        if (id == null || !open(id)) newMap("Floor 1");
        if (state != null && walk.id().equals(state.getString("id"))) {
            x = state.getDouble("x");
            y = state.getDouble("y");
            spatial = state.getBoolean("3d");
            layer = state.getString("layer");
            repeat.setChecked(state.getBoolean("repeat", true));
            if (getLastNonConfigurationInstance() instanceof WalkRecorder.Leg pending
                    && walk.id().equals(pending.mapId)) recorder.restore(pending);
            render(true);
        }
    }

    // This screen can be the first entry point on a new install. Initialize the shared
    // pseudonym before a reading, and re-read it after a speed test reset.
    private void loadRadio() {
        SharedPreferences path = getSharedPreferences("path-v1", MODE_PRIVATE);
        String current = path.getString("salt", "");
        if (current.isEmpty()) {
            current = UUID.randomUUID().toString();
            path.edit().putString("salt", current).apply();
        }
        String selectedSalt = walk == null || walk.camera ? current :
            prefs.getString("salt." + walk.id(), current);
        if (!selectedSalt.equals(salt)) {
            if (started && radio != null) radio.stop();
            salt = selectedSalt;
            radio = new WifiMonitor(this, salt, this::connection);
            if (started) startRadio();
        }
        labels.clear();
        if (salt.equals(current)) readStopLabels(path);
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

    @Override public Object onRetainNonConfigurationInstance() {
        recorder.freeze();
        return recorder.pending();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("id", walk.id());
        out.putBoolean("continuous", continuous);
        out.putBoolean("repeat", repeat.isChecked());
        out.putString("layer", layer);
        out.putBoolean("3d", spatial);
        out.putDouble("x", x);
        out.putDouble("y", y);
    }

    @Override protected void onStart() {
        super.onStart();
        started = true;
        loadRadio();
        startRadio();
        render(false);
    }

    private void startRadio() {
        ui.removeCallbacks(ticker);
        if (continuous && !walk.camera) {
            radio.startContinuous();
            ticker.run();
        } else radio.start();
    }

    @Override protected void onStop() {
        started = false;
        recorder.freeze();
        map.setKeepScreenOn(false);
        ui.removeCallbacks(ticker);
        trace.reset();
        if (locating || fixVisible) {
            stopLocating();
            message("Phone estimate cleared when leaving the map.");
        }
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
        expand(text(header, "Wi-Fi map", 22, INK, true));
        speed = button(header, "Speed tests", () -> startActivity(new Intent(this, PathActivity.class)));
        devices = button(header, "Devices", () -> startActivity(new Intent(this, DevicesActivity.class)));
        tabs = row(page);
        monitor = button(tabs, "Continuous", () -> selectMode(true));
        snapshot = button(tabs, "Snapshot", () -> selectMode(false));
        expand(monitor);
        expand(snapshot);
        live = text(page, "", 14, GREEN, true);
        trace = new LiveTrace(this);
        page.addView(trace, -1, dp(79));
        LinearLayout actions = row(page);
        maps = button(actions, "", this::chooseMap);
        expand(maps);
        button(actions, "Fit", () -> map.fit());
        mode = button(actions, "3D", () -> {
            stopLocating();
            message("");
            spatial = !spatial;
            render(true);
        });
        map = new SignalMapView(this);
        page.addView(map, -1, dp(288));
        map.setPickListener((xx, yy) -> {
            if (walk.camera || scan.pending() || locating) return;
            pick(Math.round(xx * 10) / 10.0, Math.round(yy * 10) / 10.0);
        });
        layerBar = row(page);
        layers = button(layerBar, "Radios", this::chooseLayer);
        expand(layers);
        details = text(layerBar, "", 13, MUTED, false);
        expand(details);
        guidance = text(page, "", 14, INK, true);
        instructions = text(page, "", 14, INK, false);
        stats = text(page, "", 14, GREEN, true);
        manual = row(page);
        xy = button(manual, "", this::coordinates);
        expand(xy);
        nearby = button(manual, "Scan here", () -> record(true));
        primary(nearby);
        expand(nearby);
        startWalk = button(manual, "Start walk", this::beginWalk);
        primary(startWalk);
        expand(startWalk);
        finishWalk = button(manual, "Finish walk", () -> save(false));
        expand(finishWalk);
        recording = row(page);
        expand(button(recording, "Discard leg", this::discard));
        saveLeg = button(recording, "Save leg", () -> save(true));
        primary(saveLeg);
        expand(saveLeg);
        status = text(page, "", 14, INK, false);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        message("");
        resumeSurvey = button(page, "Resume mapping", () -> {
            stopLocating();
            message("Tap the grid to set your next survey spot.");
        });
        resumeSurvey.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        progress = text(page, "", 13, MUTED, false);
        tracking = row(page);
        locate = button(tracking, getString(R.string.locate), this::toggleLocation);
        expand(locate);
        repeat = new CheckBox(this);
        repeat.setText(R.string.repeat_scans);
        repeat.setChecked(true);
        repeat.setTextColor(INK);
        repeat.setTextSize(13);
        repeat.setMinHeight(dp(48));
        tracking.addView(repeat);
        controls = row(page);
        mark = button(controls, "Mark signal", () -> record(false));
        expand(mark);
        export = button(controls, "Export", this::exportOptions);
        expand(export);
        tips = text(page, "Scan here saves nearby Wi-Fi levels on this floor. Mark signal saves only your current link. "
            + "Each radio, frequency and method has its own layer. Use a separate map per floor.", 13, MUTED, false);
        how = button(page, "How Wi-Fi location works", this::explainLocation);
        optional = text(page, "Optional camera tools", 15, INK, true);
        options = row(page);
        camera = button(options, "Scan room", () -> nameMap(true));
        expand(camera);
        expand(button(options, "Person view", () -> startActivity(new Intent(this, PersonActivity.class))));
        gestures = text(page, "Pinch to zoom. Hold a point to inspect it. Drag to pan in 2D or rotate in 3D. "
            + "The arrow points toward stronger readings. Gray dots come from camera tracking.", 13, MUTED, false);
        remove = button(page, "Delete this map", this::delete);
        setContentView(scroll);
    }

    private void rememberWifi() {
        if (!walk.camera) prefs.edit().putString("wifi", walk.id())
            .putString("salt." + walk.id(), salt).apply();
    }

    private void newMap(String name) {
        stopLocating();
        walk = WalkStore.create(this, name, false);
        changeRadio();
        x = y = 0;
        layer = null;
        spatial = false;
        render(true);
    }

    private boolean open(String id) {
        try {
            stopLocating();
            walk = WalkStore.load(this, id);
            changeRadio();
            rememberWifi();
            WalkStore.Reading r = walk.wifiLayer();
            x = r == null ? 0 : r.point.x;
            y = r == null ? 0 : r.point.y;
            if (walk.last() != null && walk.last().placement != 0) {
                x = prefs.getFloat("endX." + id, (float) x);
                y = prefs.getFloat("endY." + id, (float) y);
            }
            layer = r == null ? null : prefs.getString("layer." + walk.id(), r.key());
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
        new AlertDialog.Builder(this).setTitle(cameraMode ? "New room scan" : "New Wi-Fi map")
            .setMessage(cameraMode ? "Use the camera to estimate your path and room points. Your existing maps stay separate."
                : "Choose a fixed origin on this floor. Each confirmed leg or snapshot saves locally.")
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
        stopLocating();
        message("");
        List<WalkStore> index = WalkStore.index(this);
        List<String> options = new ArrayList<>();
        options.add("+ New Wi-Fi map");
        for (WalkStore saved : index) {
            options.add(saved.name + "  ·  " + (saved.camera ? "Room scan" : "Wi-Fi")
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
            + (r.placement == 0 ? "" : " · walk") + (r.nearby ? " · scan" : " · link");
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
            .setItems(options, (d, i) -> {
                layer = all.get(i).get(0).key();
                if (!fixVisible && !locating) message("");
                render(true);
            })
            .show();
    }

    private void render(boolean fit) {
        styleTabs();
        reference = new WifiFingerprint(walk);
        Map<String, List<WalkStore.Reading>> groups = walk.layers();
        if (!groups.containsKey(layer)) layer = walk.last() == null ? null : walk.last().key();
        if (layer != null && (layer.endsWith("/scan") || layer.contains("/walk-"))) {
            prefs.edit().putString("layer." + walk.id(), layer).apply();
        }
        List<WalkStore.Reading> rows = groups.getOrDefault(layer, Collections.emptyList());
        List<SignalField.Sample> points = new ArrayList<>();
        for (WalkStore.Reading r : rows) points.add(r.point);
        field = new SignalField(points);
        String mapTitle = recorder.active() ? walk.name + (rows.isEmpty() ? "" : "  ·  " + tag(rows.get(0).ap))
            : getString(R.string.walk_menu, walk.name);
        maps.setText(mapTitle);
        mode.setText(spatial ? R.string.show_plan : R.string.show_cloud);
        layers.setText(rows.isEmpty() ? getString(R.string.empty_layers)
            : getString(R.string.radio_layer, tag(rows.get(0).ap), groups.size()));
        layers.setEnabled(!rows.isEmpty());
        String detail = rows.isEmpty() ? "No signal samples yet" : rows.get(0).mhz + " MHz"
            + (rows.get(0).nearby ? " · scan" : " · link") + "\n"
            + rows.size() + (rows.size() == 1 ? " reading" : " readings");
        if (walk.camera) detail += " · " + walk.depthCount() + " room points";
        boolean estimated = !rows.isEmpty() && rows.get(0).placement != 0;
        map.walked(estimated);
        if (estimated) detail += " · est. XY";
        details.setText(detail);
        int spots = reference.count();
        progress.setText(getString(spots < 3 ? R.string.spot_progress : R.string.spot_ready, spots));
        updateMode();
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
        WalkRecorder.Leg leg = recorder.pending();
        map.origin(leg == null ? Double.NaN : leg.x, leg == null ? Double.NaN : leg.y);
        map.show(field, walk.geometry, walk.camera ? Double.NaN : x, walk.camera ? Double.NaN : y);
        xy.setText(String.format(Locale.ROOT, "X %.1f   Y %.1f m", x, y));
    }

    private void pick(double xx, double yy) {
        if (!Double.isFinite(xx) || !Double.isFinite(yy) || Math.max(Math.abs(xx), Math.abs(yy)) > 10000) {
            message("Use finite coordinates within 10 km of the origin.");
            return;
        }
        clearPhone();
        if (recorder.active()) {
            recorder.freeze();
            recorder.pending().picked = true;
            showRecording();
        }
        x = xx;
        y = yy;
        message("");
        draw();
    }

    private void coordinates() {
        // Time spent typing a coordinate is not time spent moving.
        if (recorder.active()) {
            recorder.freeze();
            showRecording();
        }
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

    private void changeRadio() {
        if (started) radio.stop();
        trace.reset();
        loadRadio();
        if (started) startRadio();
    }

    private void selectMode(boolean value) {
        if (recorder.active() || (scan.pending() && !locating) || value == continuous) return;
        stopLocating();
        continuous = value;
        message("");
        changeRadio();
        render(false);
    }

    private void beginWalk() {
        if (!started || recorder.active() || walk.camera || spatial || !continuous || scan.pending()) return;
        if (walk.sampleCount() >= WalkStore.MAX_SAMPLES) { message("Map full. Start another map."); return; }
        if (!permitted(this::beginWalk)) return;
        WifiManager wifi = getApplicationContext().getSystemService(WifiManager.class);
        if (wifi == null || !wifi.isWifiEnabled()) {
            message("Turn on Wi-Fi, then start again.");
            openSettings(new Intent(Settings.ACTION_WIFI_SETTINGS));
            return;
        }
        LocationManager location = getSystemService(LocationManager.class);
        if (Build.VERSION.SDK_INT >= 28 && (location == null || !location.isLocationEnabled())) {
            message("Turn on system Location for Wi-Fi scans, then start again.");
            openSettings(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS));
            return;
        }
        // Give even an empty map a stable ID before the first rotation.
        if (walk.sampleCount() == 0 && !persist(0)) return;
        message("");
        recorder.begin(walk, x, y, salt, radio.current());
        render(false);
    }

    private void save(boolean more) {
        if (!recorder.active()) return;
        WalkRecorder.Leg leg = recorder.pending();
        if (!leg.picked) {
            message("Tap the end of this leg on the map or enter its X and Y.");
            return;
        }
        List<WalkSegment.Placed> readings = leg.segment.place(x, y, leg.end);
        if (readings.isEmpty()) {
            message("No signal recorded. Discard this leg and check Wi-Fi and Location.");
            return;
        }
        int before = walk.sampleCount();
        walk.addLeg(readings);
        if (!persist(before)) return;
        prefs.edit().putFloat("endX." + walk.id(), (float) x)
            .putFloat("endY." + walk.id(), (float) y).apply();
        // Prefer the connected radio over an arbitrary neighbour in a multi-AP scan.
        WalkSegment.Placed best = readings.get(0);
        for (WalkSegment.Placed p : readings) {
            if (!p.nearby || (best.nearby && p.dbm > best.dbm)) best = p;
        }
        layer = best.ap + "/" + best.mhz + (best.nearby ? "/walk-scan" : "/walk-link");
        recorder.clear();
        boolean full = walk.sampleCount() >= WalkStore.MAX_SAMPLES;
        message("Leg saved  ·  " + readings.size() + " readings  ·  "
            + (best.bySteps ? "Step estimates" : "Time estimates") + (full ? "\nMap full. Start a new map." : ""));
        render(true);
        if (more && !full) {
            beginWalk();
            if (recorder.active()) message("Last leg saved  ·  " + readings.size() + " readings");
        }
    }

    private void discard() {
        if (!recorder.active()) return;
        new AlertDialog.Builder(this).setTitle("Discard this leg?")
            .setMessage("Stop recording and remove the unsaved readings. Earlier legs stay on the map.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Discard", (d, i) -> {
                x = recorder.pending().x;
                y = recorder.pending().y;
                recorder.clear();
                message("Recording stopped. Last leg discarded.");
                render(true);
            }).show();
    }

    private void showRecording() {
        WalkRecorder.Leg pending = recorder.pending();
        map.setKeepScreenOn(!recorder.frozen());
        stats.setText(recorder.summary());
        int hint = !recorder.frozen() ? R.string.walk_active
            : !pending.picked ? R.string.walk_stopped : R.string.walk_confirm;
        instructions.setText(pending.picked && pending.segment.size() == 0 ? R.string.walk_empty : hint);
        for (Button b : new Button[]{saveLeg, finishWalk}) {
            b.setEnabled(pending.picked && pending.segment.size() > 0);
            b.setAlpha(b.isEnabled() ? 1f : .45f);
        }
    }

    private void updateMode() {
        boolean finding = fixVisible || locating;
        boolean active = recorder.active();
        boolean plan = !walk.camera && !spatial;
        boolean survey = plan && continuous;
        boolean fixed = plan && !continuous;
        tabs.setVisibility(plan && !active ? View.VISIBLE : View.GONE);
        trace.setVisibility(continuous && !walk.camera ? View.VISIBLE : View.GONE);
        monitor.setSelected(continuous);
        snapshot.setSelected(!continuous);
        manual.setVisibility(plan && !finding ? View.VISIBLE : View.GONE);
        startWalk.setVisibility(survey && !active ? View.VISIBLE : View.GONE);
        nearby.setVisibility(fixed ? View.VISIBLE : View.GONE);
        tracking.setVisibility(fixed ? View.VISIBLE : View.GONE);
        mark.setVisibility(fixed && !finding ? View.VISIBLE : View.GONE);
        progress.setVisibility(fixed && !finding ? View.VISIBLE : View.GONE);
        guidance.setVisibility(finding || active || (survey && layer == null) ? View.GONE : View.VISIBLE);
        resumeSurvey.setVisibility(fixVisible && !locating ? View.VISIBLE : View.GONE);
        stats.setVisibility(active ? View.VISIBLE : View.GONE);
        instructions.setVisibility(survey ? View.VISIBLE : View.GONE);
        recording.setVisibility(active ? View.VISIBLE : View.GONE);
        finishWalk.setVisibility(active ? View.VISIBLE : View.GONE);
        layerBar.setVisibility(active || (survey && layer == null) ? View.GONE : View.VISIBLE);
        how.setVisibility(fixed ? View.VISIBLE : View.GONE);
        for (View v : new View[]{controls, options, optional, tips, gestures, remove, speed, devices, mode}) {
            v.setVisibility(active ? View.GONE : View.VISIBLE);
        }
        if (active) showRecording();
        else {
            map.setKeepScreenOn(false);
            instructions.setText(walk.sampleCount() == 0 ? R.string.walk_intro : R.string.walk_again);
            tips.setText(continuous ? R.string.walk_tips : R.string.snapshot_tips);
        }
    }

    private void styleTabs() {
        for (Button tab : new Button[]{monitor, snapshot}) {
            GradientDrawable bg = new GradientDrawable();
            boolean selected = (tab == monitor) == continuous;
            bg.setColor(selected ? 0xffd0ede6 : 0x00000000);
            bg.setCornerRadius(dp(14));
            tab.setBackground(bg);
            tab.setTypeface(selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            tab.setTextColor(selected ? GREEN : MUTED);
        }
    }

    private void connection() {
        WifiMonitor.Link link = radio.current();
        recorder.link(link);
        if (started && continuous && !walk.camera) trace.tick(link);
        updateMode();
        String description = WalkStore.valid(link)
            ? "Live  ·  " + link.rssiDbm + " dBm  ·  " + labels.getOrDefault(link.apId, tag(link.apId))
                + "  ·  " + PathHistory.band(link.frequencyMhz)
            : recorder.active() ? "No connected radio. Nearby scans only."
                : "For Wi-Fi readings, enable Wi-Fi and precise location.";
        live.setText(description);
        live.setVisibility(walk.camera ? View.GONE : View.VISIBLE);
        boolean available = !scan.pending() && !locating;
        locate.setText(locating ? R.string.stop_locate : R.string.locate);
        locate.setEnabled(available || locating);
        repeat.setEnabled(available);
        layers.setEnabled(!scan.pending() && layer != null);
        xy.setEnabled(available);
        for (View v : new View[]{camera, mark, nearby, maps, mode, startWalk, monitor, snapshot}) {
            boolean enabled = !recorder.active() && (available || (v == monitor && locating));
            v.setEnabled(enabled);
            v.setAlpha(enabled || (v == maps && recorder.active()) ? 1f : .45f);
        }
    }

    private boolean permitted(Runnable action) {
        if (checkSelfPermission(FINE) != PackageManager.PERMISSION_GRANTED) {
            if (prefs.getBoolean("requested", false) && !shouldShowRequestPermissionRationale(FINE)) {
                openSettings(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", getPackageName(), null)));
            } else {
                afterGrant = action;
                prefs.edit().putBoolean("requested", true).apply();
                requestPermissions(new String[]{FINE, Manifest.permission.ACCESS_COARSE_LOCATION}, LOCATION);
            }
            return false;
        }
        return true;
    }

    private void explainLocation() {
        new AlertDialog.Builder(this).setTitle("Locate this phone by Wi-Fi")
            .setMessage("1. Pick a floor and a fixed origin. Tap a spot on the grid or enter X and Y in metres. Tap Scan here and stay still.\n\n"
                + "2. Repeat at two more spots at least 1 m apart. Use places with at least three common Wi-Fi radios. "
                + "Your modem, Wavlink and extender may work even if they share a Wi-Fi name.\n\n"
                + "3. Move and tap Locate phone. The gold marker is your closest matching spot. "
                + "If readings look alike or too few radios match, no position is shown. "
                + "Only the phone carrying out the scan can be located.\n\n"
                + "Repeat requests a fresh reading every 35 s while this screen is open. "
                + "Estimates expire and are never saved. " + getString(R.string.scan_cooldown))
            .setPositiveButton("Got it", null).show();
    }

    private void clearPhone() {
        ui.removeCallbacks(expire);
        if (!fixVisible) return;
        fixVisible = false;
        map.phone(Double.NaN, Double.NaN);
        updateMode();
    }

    private void stopLocating() {
        ui.removeCallbacks(repeatScan);
        clearPhone();
        if (!locating) return;
        if (scan.pending()) scan.cancel();
        locating = false;
        connection();
    }

    private void toggleLocation() {
        if (locating) {
            stopLocating();
            message("Location updates stopped.");
            return;
        }
        if (walk.camera || spatial || scan.pending()) return;
        if (reference.count() < 3) {
            message("Use Scan here at three different positions before locating the phone.");
            explainLocation();
            return;
        }
        if (!permitted(this::toggleLocation)) return;
        locating = true;
        locateOnce();
    }

    private void locateOnce() {
        if (!started || !locating) return;
        clearPhone();
        nextScan = SystemClock.elapsedRealtime() + INTERVAL;
        message("Matching this phone to saved Wi-Fi signals…");
        scan.request(salt, readings -> {
            WifiFingerprint.Result result = reference.match(readings);
            if (result.found) {
                fixVisible = true;
                map.phone(result.x, result.y);
                map.fit();
                message(getString(R.string.locate_fix, result.message, result.x, result.y));
                ui.postDelayed(expire, INTERVAL);
            } else message(result.message);
            scheduleNext();
        }, reason -> {
            message(reason + " " + getString(R.string.scan_cooldown));
            scheduleNext();
        });
        connection();
    }

    private void scheduleNext() {
        if (started && repeat.isChecked() && checkSelfPermission(FINE) == PackageManager.PERMISSION_GRANTED) {
            ui.postDelayed(repeatScan, Math.max(0, nextScan - SystemClock.elapsedRealtime()));
        } else locating = false;
        connection();
    }

    private void record(boolean all) {
        if (walk.camera || spatial || locating || scan.pending()) return;
        clearPhone();
        if (!permitted(() -> record(all))) return;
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
                    message("Saved " + results.size() + " Wi-Fi readings. Move and tap your next spot on the grid.");
                }
            }
            render(false);
        }, reason -> { message(reason + " " + getString(R.string.scan_cooldown)); connection(); });
        connection();
    }

    private void openSettings(Intent intent) {
        try { startActivity(intent); }
        catch (ActivityNotFoundException missing) { message("Check Wi-Fi and Location in Settings."); }
    }

    private boolean persist(int before) {
        try {
            walk.save();
            rememberWifi();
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
        if (started) startRadio();
        Runnable resume = afterGrant;
        afterGrant = null;
        if (started && resume != null && checkSelfPermission(FINE) == PackageManager.PERMISSION_GRANTED) {
            resume.run();
        } else message("Enable precise location and system Location, then try again.");
        connection();
    }

    private void delete() {
        if (scan.pending()) return;
        stopLocating();
        new AlertDialog.Builder(this).setTitle("Delete this map?")
            .setMessage("Remove its Wi-Fi and camera points from the phone? Exported files remain.")
            .setNegativeButton("Cancel", null).setPositiveButton("Delete", (d, i) -> {
                if (!walk.delete()) { message("Could not delete this map."); return; }
                prefs.edit().remove("salt." + walk.id()).remove("layer." + walk.id())
                    .remove("endX." + walk.id()).remove("endY." + walk.id()).apply();
                String home = WalkStore.wifiHome(WalkStore.index(this), prefs.getString("wifi", null));
                if (home == null || !open(home)) newMap("Floor 1");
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
