package com.asva.wifisurvey;

import static com.asva.wifisurvey.DeviceInventory.*;
import static com.asva.wifisurvey.PathHistory.*;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.RouteInfo;
import android.net.nsd.NsdManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Inet4Address;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.json.JSONArray;
import org.json.JSONException;

/** User-curated inventory for one property. Discovered services remain ephemeral until saved. */
public final class DevicesActivity extends Activity {
    private static final int INK = 0xff102d43, GREEN = 0xff006c5a, MUTED = 0xff506576;
    private static final int WHITE = 0xffffffff, MINT = 0xff79ecc8, AMBER = 0xff91430c;
    private static final int CSV = 21;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, Client> observed = new LinkedHashMap<>();
    private DeviceInventory saved = new DeviceInventory();
    private ServiceDiscovery discovery;
    private Network network;
    private LinkAddress phone;
    private SharedPreferences prefs;
    private LinearLayout results;
    private TextView detail, status, route;
    private WifiMonitor radio;
    private PathHistory history;
    private int stops;
    private Button browse, add, importButton, links;
    private boolean readable = true;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("clients-v1", MODE_PRIVATE);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xfff3f6f8);
        scroll.setOnApplyWindowInsetsListener((v, i) -> {
            v.setPadding(i.getSystemWindowInsetLeft(), i.getSystemWindowInsetTop(),
                i.getSystemWindowInsetRight(), i.getSystemWindowInsetBottom());
            return i;
        });
        LinearLayout page = column();
        scroll.addView(page);
        pad(page, 16);
        LinearLayout header = row(page);
        expand(text(header, "Devices", 25, INK, true));
        action(header, "Done", this::finish);
        LinearLayout hero = panel(page, INK);
        text(hero, "CURRENT WI-FI   /   IPv4", 13, MINT, true);
        detail = text(hero, "", 17, WHITE, true);
        route = text(hero, "", 14, 0xffc7dae3, false);
        SharedPreferences path = getSharedPreferences("path-v1", MODE_PRIVATE);
        String salt = path.getString("salt", "");
        if (!salt.isEmpty()) {
            try {
                history = PathHistory.restore(path.getString("results", HEADER));
                stops = path.getInt("points", 3);
                radio = new WifiMonitor(this, salt, this::phoneRoute);
            } catch (RuntimeException unavailable) {
                history = null;
            }
        }
        browse = action(page, getString(R.string.devices_find), this::toggle);
        browse.setTextColor(WHITE);
        browse.setBackground(round(GREEN));
        text(page, "On your own Wi-Fi, find nearby devices advertising selected services. "
            + "For a fuller list, import clients from the router.", 14, MUTED, false);
        LinearLayout tools = row(page);
        add = action(tools, "+ Device", () -> edit(null, false));
        importButton = action(tools, "Import CSV", this::choose);
        links = action(tools, "Uplinks", this::uplinks);
        for (Button b : new Button[]{add, importButton, links}) expand(b);
        Button graph = action(page, "View network map", this::showTree);
        graph.setBackground(round(0xffdeefe9));
        status = text(page, "", 14, GREEN, true);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        results = column();
        page.addView(results);
        action(page, "Clear inventory", this::clear);
        text(page, "One private list on this phone across networks. Addresses can change hands. "
            + "Verify IP matches and clear the list before surveying a different property.", 13, MUTED, false);
        setContentView(scroll);
        load();
        render();
    }

    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            checkNetwork();
            main.postDelayed(this, 2000);
        }
    };

    @Override protected void onStart() {
        super.onStart();
        if (radio != null) radio.start();
        refresh.run();
    }

    @Override protected void onStop() {
        if (radio != null) radio.stop();
        main.removeCallbacks(refresh);
        if (discovery != null || !observed.isEmpty()) {
            observed.clear();
            stop("Unsaved discovery results cleared.");
        }
        super.onStop();
    }

    private void checkNetwork() {
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        Network active = cm == null ? null : cm.getActiveNetwork();
        NetworkCapabilities caps = active == null ? null : cm.getNetworkCapabilities(active);
        if (caps == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                || caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) active = null;
        LinkProperties lp = active == null ? null : cm.getLinkProperties(active);
        LinkAddress address = null;
        String gateway = "Unknown";
        if (lp != null) {
            for (LinkAddress local : lp.getLinkAddresses()) {
                if (local.getAddress() instanceof Inet4Address) { address = local; break; }
            }
            for (RouteInfo route : lp.getRoutes()) {
                if (route.isDefaultRoute() && route.getGateway() instanceof Inet4Address) {
                    gateway = route.getGateway().getHostAddress();
                    break;
                }
            }
        }
        if (!Objects.equals(network, active) || !Objects.equals(phone, address)) {
            network = active;
            phone = address;
            if (discovery != null || !observed.isEmpty()) {
                observed.clear();
                stop("Network changed. Discover again.");
            }
        }
        phoneRoute();
        String info = phone == null ? "Connect to IPv4 Wi-Fi without VPN"
            : "Phone  " + phone.getAddress().getHostAddress() + "\nGateway  " + gateway;
        if (!info.contentEquals(detail.getText())) detail.setText(info);
        browse.setEnabled(phone != null && Build.VERSION.SDK_INT >= 33);
        browse.setAlpha(browse.isEnabled() ? 1f : 0.5f);
        if (Build.VERSION.SDK_INT < 33) browse.setText(R.string.devices_new_sdk);
    }

    private void phoneRoute() {
        WifiMonitor.Link link = radio == null ? null : radio.current();
        int match = link == null || !link.network.equals(network) ? UNKNOWN
            : DeviceInventory.match(history, stops, link.apId, System.currentTimeMillis());
        String hint = match == UNKNOWN ? "Run speed tests at distinct APs to trace this phone."
            : "Inferred from recent tests · " + saved.trace(match);
        if (!hint.contentEquals(route.getText())) route.setText(hint);
    }

    private void toggle() {
        if (discovery != null) { stop("Stopped. Showing advertisements seen so far."); return; }
        checkNetwork();
        if (network == null || phone == null) return;
        observed.clear();
        render();
        browse.setText(R.string.devices_stop);
        status.setText(R.string.devices_listening);
        discovery = new ServiceDiscovery(getSystemService(NsdManager.class), network, phone, client -> {
            if (observed.size() < LIMIT && observed.putIfAbsent(client.ip, client) == null) render();
        }, this::stop);
        discovery.start();
    }

    private void stop(String message) {
        if (discovery != null) discovery.stop();
        discovery = null;
        browse.setText(R.string.devices_find);
        status.setText(message);
        render();
    }

    private void render() {
        phoneRoute();
        results.removeAllViews();
        for (Button b : new Button[]{add, importButton, links}) b.setEnabled(readable);
        if (!observed.isEmpty()) {
            text(results, "Seen this session  ·  " + observed.size() + " IPs", 18, INK, true);
            text(results, "One advertised name per address. Tap to review and save.", 13, MUTED, false);
            for (Client device : observed.values()) card(device, true);
        }
        text(results, "Saved inventory  ·  " + saved.clients.size(), 18, INK, true);
        if (!saved.clients.isEmpty()) text(results, saved.counts(), 14, GREEN, true);
        text(results, "Routes use saved assignments and the Wavlink → modem layout. "
            + "Tap a device to edit. Entries are snapshots.", 14, MUTED, false);
        if (saved.clients.isEmpty()) {
            text(panel(results, WHITE), "Add your first client or import a router CSV.", 15, INK, true);
        }
        for (Client device : saved.clients.values()) card(device, false);
    }

    private void card(Client device, boolean live) {
        LinearLayout card = panel(results, WHITE);
        text(card, device.label, 17, INK, true);
        String source = live ? "Advertised" : device.imported ? "Router CSV" : "Manual";
        text(card, device.ip + "  ·  " + source, 14, MUTED, false);
        if (live) {
            boolean known = saved.clients.containsKey(device.ip);
            text(card, known ? "Saved IP · verify identity" : "Unlisted IP · review", 14, known ? GREEN : AMBER, true);
        } else {
            text(card, saved.trace(device.via), 15, device.via == UNKNOWN ? AMBER : GREEN, true);
            if (!device.vendor.isEmpty() || device.mbps >= 0) {
                String rate = device.mbps < 0 ? "" : "Reported " + device.mbps + " Mbps";
                text(card, (device.vendor + "   " + rate).trim(), 14, MUTED, false);
            }
        }
        if (readable) card.setOnClickListener(v -> {
            if (live && saved.clients.containsKey(device.ip)) {
                new AlertDialog.Builder(this).setTitle("Address already saved")
                    .setMessage("This address may have been reassigned. Review the saved entry before changing it.")
                    .setPositiveButton("Review", (d, w) -> edit(saved.clients.get(device.ip), true))
                    .setNegativeButton("Cancel", null).show();
            } else edit(device, !live);
        });
    }

    private int mappedApartments() {
        int count = Math.max(1, getSharedPreferences("path-v1", MODE_PRIVATE).getInt("points", 3) - 2);
        for (Client c : saved.clients.values()) count = Math.max(count, c.via - 1);
        for (int stop : saved.uplinks.keySet()) count = Math.max(count, stop - 1);
        return Math.min(99, count);
    }

    private int apartments() { return Math.max(8, mappedApartments()); }

    private void edit(Client old, boolean existing) {
        LinearLayout form = column();
        pad(form, 16);
        EditText name = field(form, "Device name", old == null ? "" : old.label);
        EditText ip = field(form, "IPv4 address", old == null ? "" : old.ip);
        text(form, "Connected to", 14, MUTED, false);
        List<String> options = new ArrayList<>();
        options.add("Unknown");
        int count = apartments();
        for (int i = 0; i <= count + 1; i++) options.add(PathHistory.name(i));
        Spinner via = new Spinner(this);
        via.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, options));
        via.setSelection(old == null ? 0 : old.via + 1);
        form.addView(via);
        if (existing && old.imported)
            text(form, "Editing makes this a manual entry. Old vendor and rate data will be removed.", 13, MUTED, false);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(form);
        AlertDialog.Builder builder = new AlertDialog.Builder(this)
            .setTitle(existing ? "Edit device" : "Add device").setView(scroll)
            .setPositiveButton("Save", null).setNegativeButton("Cancel", null);
        if (existing) builder.setNeutralButton("Remove", (d, w) ->
            new AlertDialog.Builder(this).setMessage("Remove this saved device?")
                .setPositiveButton("Remove", (dialog, which) -> {
                    saved.clients.remove(old.ip);
                    store();
                }).setNegativeButton("Cancel", null).show());
        AlertDialog dialog = builder.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                Client client = new Client(name.getText().toString(), ip.getText().toString(),
                    via.getSelectedItemPosition() - 1, "", -1, false);
                if (saved.clients.containsKey(client.ip) && (!existing || !client.ip.equals(old.ip)))
                    throw new IllegalArgumentException("This IP is already saved.");
                if (existing) saved.clients.remove(old.ip);
                saved.put(client);
                store();
                dialog.dismiss();
            } catch (IllegalArgumentException error) { ip.setError(error.getMessage()); }
        });
    }

    private void showTree() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout page = column();
        scroll.addView(page);
        pad(page, 14);
        text(page, "Your saved layout. Dashed links are assumptions. Speeds are phone tests within the last hour.",
            14, MUTED, false);
        page.addView(new NetworkTree(this, saved, history, mappedApartments()));
        AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle("Network map")
            .setView(scroll).setPositiveButton("Done", null);
        if (readable) dialog.setNeutralButton("Edit uplinks", (d, w) -> uplinks());
        dialog.show();
    }

    private void uplinks() {
        String[] names = new String[apartments()];
        for (int i = 0; i < names.length; i++) {
            int stop = i + FIRST_APARTMENT;
            int direct = 0;
            for (Client c : saved.clients.values()) if (c.via == stop) direct++;
            names[i] = saved.trace(stop) + "\n" + direct + " saved";
        }
        new AlertDialog.Builder(this).setTitle("Choose an apartment")
            .setItems(names, (d, position) -> {
                int stop = position + FIRST_APARTMENT;
                String[] choices = {"Unknown", "Main modem", "Wavlink", "Assume Wavlink"};
                int parent = saved.uplinks.getOrDefault(stop, ASSUMED);
                new AlertDialog.Builder(this).setTitle(PathHistory.name(stop) + " connects to")
                    .setSingleChoiceItems(choices, parent == ASSUMED ? 3 : parent + 1, (dialog, which) -> {
                        if (which == 3) saved.uplinks.remove(stop);
                        else saved.uplinks.put(stop, which - 1);
                        store();
                        dialog.dismiss();
                    }).setNegativeButton("Cancel", null).show();
            }).setNegativeButton("Done", null).show();
    }

    private void choose() {
        new AlertDialog.Builder(this).setTitle("Import router clients")
            .setMessage("Use UTF-8 CSV with a header. Only name and ip are required.\n\n"
                + "name,ip,via,vendor,mbps\nTV,192.0.2.4,Apartment 1,,\n\n"
                + "Use Main modem, Wavlink, Apartment 1–99 or Unknown for via. "
                + "Each IPv4 address must be unique. Maximum 256 rows.")
            .setPositiveButton("Choose file", (d, w) -> {
                try {
                    startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), CSV);
                } catch (ActivityNotFoundException unavailable) { status.setText(R.string.devices_picker); }
            }).setNegativeButton("Cancel", null).show();
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != CSV || result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        new Thread(() -> {
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException();
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] buffer = new byte[4096];
                int n;
                while ((n = in.read(buffer)) != -1) {
                    if (bytes.size() + n > 256 * 1024) throw new IOException();
                    bytes.write(buffer, 0, n);
                }
                List<Client> clients = readCsv(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
                main.post(() -> confirm(clients));
            } catch (IOException | SecurityException error) {
                main.post(() -> status.setText(R.string.devices_size));
            } catch (IllegalArgumentException error) {
                main.post(() -> status.setText(error.getMessage()));
            }
        }, "client-import").start();
    }

    private void confirm(List<Client> clients) {
        if (isFinishing() || isDestroyed()) return;
        try {
            DeviceInventory next = saved.withSnapshot(clients);
            int count = 0;
            for (Client c : next.clients.values()) if (c.imported) count++;
            new AlertDialog.Builder(this).setTitle("Replace the router snapshot?")
                .setMessage("Import " + count + " clients. Keep manual entries and skip "
                    + (clients.size() - count) + " matching IPs. Previous router rows will be removed.")
                .setPositiveButton("Import", (d, w) -> { saved = next; store(); })
                .setNegativeButton("Cancel", null).show();
        } catch (IllegalArgumentException error) { status.setText(error.getMessage()); }
    }

    private void clear() {
        new AlertDialog.Builder(this).setMessage("Delete all saved devices and uplinks from this phone?")
            .setPositiveButton("Clear", (d, w) -> {
                prefs.edit().clear().apply();
                saved = new DeviceInventory();
                readable = true;
                observed.clear();
                stop("Inventory cleared.");
            }).setNegativeButton("Cancel", null).show();
    }

    private void store() {
        JSONArray rows = new JSONArray();
        for (Client c : saved.clients.values()) {
            rows.put(new JSONArray().put(c.label).put(c.ip).put(c.via).put(c.vendor)
                .put(Double.toString(c.mbps)).put(c.imported));
        }
        JSONArray parents = new JSONArray();
        for (Map.Entry<Integer, Integer> entry : saved.uplinks.entrySet())
            parents.put(new JSONArray().put(entry.getKey().intValue()).put(entry.getValue().intValue()));
        prefs.edit().putString("rows", rows.toString()).putString("parents", parents.toString()).apply();
        render();
    }

    static int parentFor(android.content.Context context, int point) {
        if (point < FIRST_APARTMENT) return MODEM;
        SharedPreferences prefs = context.getSharedPreferences("clients-v1", MODE_PRIVATE);
        try {
            JSONArray parents = new JSONArray(prefs.getString("parents", "[]"));
            for (int i = 0; i < parents.length(); i++) {
                JSONArray row = parents.getJSONArray(i);
                if (row.getInt(0) == point) return row.getInt(1);
            }
            return ASSUMED;
        } catch (JSONException invalid) {
            return UNKNOWN;
        }
    }

    private void load() {
        try {
            JSONArray rows = new JSONArray(prefs.getString("rows", "[]"));
            for (int i = 0; i < rows.length(); i++) {
                JSONArray c = rows.getJSONArray(i);
                saved.put(new Client(c.getString(0), c.getString(1), c.getInt(2), c.getString(3),
                    c.getDouble(4), c.getBoolean(5)));
            }
            JSONArray parents = new JSONArray(prefs.getString("parents", "[]"));
            for (int i = 0; i < parents.length(); i++) {
                JSONArray p = parents.getJSONArray(i);
                saved.uplinks.put(p.getInt(0), p.getInt(1));
            }
        } catch (JSONException | IllegalArgumentException malformed) {
            saved = new DeviceInventory();
            readable = false;
            status.setText(R.string.devices_corrupt);
        }
    }

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private void pad(View view, int n) { view.setPadding(dp(n), dp(n), dp(n), dp(n)); }
    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }
    private LinearLayout row(LinearLayout parent) {
        LinearLayout layout = new LinearLayout(this);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        parent.addView(layout);
        return layout;
    }
    private void expand(View v) { v.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1)); }
    private GradientDrawable round(int color) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(15));
        return bg;
    }
    private LinearLayout panel(LinearLayout parent, int color) {
        LinearLayout layout = column();
        pad(layout, 14);
        layout.setBackground(round(color));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(0, dp(6), 0, dp(10));
        parent.addView(layout, params);
        return layout;
    }
    private TextView text(LinearLayout parent, String value, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT_BOLD);
        parent.addView(view);
        return view;
    }
    private EditText field(LinearLayout parent, String hint, String value) {
        EditText v = new EditText(this);
        v.setHint(hint);
        v.setContentDescription(hint);
        v.setSingleLine(true);
        v.setText(value);
        parent.addView(v);
        return v;
    }
    private Button action(LinearLayout parent, String label, Runnable task) {
        Button b = new Button(this, null, android.R.attr.borderlessButtonStyle);
        b.setAllCaps(false);
        b.setText(label);
        b.setTextColor(GREEN);
        b.setMinHeight(dp(48));
        b.setPadding(dp(4), 0, dp(4), 0);
        b.setOnClickListener(v -> task.run());
        parent.addView(b);
        return b;
    }
}
