package com.asva.wifisurvey;

import android.Manifest;
import androidx.annotation.RequiresApi;
import android.content.Context;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import java.util.Locale;
import java.util.Objects;

/** Main-thread, foreground snapshots of the app's default Internet Wi-Fi connection. */
final class WifiMonitor {
    static final class Link {
        final Network network;
        final String apId;
        final int frequencyMhz, rssiDbm, linkMbps;

        Link(Network network, String salt, String bssid, int frequency, int rssi, int speed) {
            this.network = network;
            // Reject Android's redaction placeholder, all-zero and non-unicast addresses.
            apId = bssid != null && bssid.matches("(?i)[0-9a-f][02468ace](:[0-9a-f]{2}){5}")
                    && !bssid.equals("02:00:00:00:00:00") && !bssid.equals("00:00:00:00:00:00")
                    ? SurveyRow.apId(salt, bssid.toLowerCase(Locale.ROOT)) : null;
            frequencyMhz = frequency > 0 ? frequency : 0;
            rssiDbm = rssi > -127 && rssi < 0 ? rssi : 0;
            linkMbps = Math.max(0, speed);
        }

        boolean sameRoute(Link other) {
            return other != null && apId != null && apId.equals(other.apId)
                && Objects.equals(network, other.network)
                && frequencyMhz > 0 && frequencyMhz == other.frequencyMhz;
        }

        boolean sameReading(Link other) {
            return other != null && Objects.equals(network, other.network)
                && Objects.equals(apId, other.apId) && frequencyMhz == other.frequencyMhz
                && rssiDbm == other.rssiDbm && linkMbps == other.linkMbps;
        }
    }

    private final Context app;
    private final ConnectivityManager connectivity;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final String salt;
    private final Runnable onChange;
    private Listener listener;

    WifiMonitor(Context context, String salt, Runnable onChange) {
        app = context.getApplicationContext();
        connectivity = app.getSystemService(ConnectivityManager.class);
        this.salt = salt;
        this.onChange = onChange;
    }

    private boolean precise() {
        return app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    void start() {
        if (listener != null || connectivity == null) return;
        listener = Build.VERSION.SDK_INT >= 31 && precise()
                ? new Listener(ConnectivityManager.NetworkCallback.FLAG_INCLUDE_LOCATION_INFO)
                : new Listener();
        try {
            connectivity.registerDefaultNetworkCallback(listener, main);
        } catch (RuntimeException unavailable) {
            // Missing access or Android's per-app callback limit. Never guess a route.
            listener = null;
            onChange.run();
        }
    }

    void stop() {
        Listener previous = listener;
        if (previous == null) return;
        listener = null;
        main.removeCallbacks(previous);
        connectivity.unregisterNetworkCallback(previous);
    }

    Link current() {
        return listener == null || listener.blocked ? null : listener.link;
    }

    private final class Listener extends ConnectivityManager.NetworkCallback implements Runnable {
        private Network active;
        private Link link;
        private boolean blocked;

        Listener() { super(); }
        @RequiresApi(31) Listener(int flags) { super(flags); }

        @Override public void onAvailable(Network network) {
            if (listener != this) return;
            // Default changes need not deliver onLost for the old network.
            active = network;
            blocked = false;
            update(null);
        }

        @Override public void onLost(Network network) {
            if (listener != this || !network.equals(active)) return;
            active = null;
            update(null);
        }

        @Override public void onBlockedStatusChanged(Network network, boolean isBlocked) {
            if (listener != this || !network.equals(active) || blocked == isBlocked) return;
            blocked = isBlocked;
            onChange.run();
        }

        @Override public void onCapabilitiesChanged(Network network, NetworkCapabilities caps) {
            if (listener != this || !network.equals(active)) return;
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                    || caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                    || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    || caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)) {
                update(null);
            } else if (Build.VERSION.SDK_INT >= 31) {
                // Only callback data can include a permission-gated BSSID on Android 12+.
                read(caps.getTransportInfo() instanceof WifiInfo info ? info : null);
            } else {
                run();
            }
        }

        // On older versions roaming may not change NetworkCapabilities. Sample the
        // associated radio while this Wi-Fi route is active, without issuing scans.
        @Override @SuppressWarnings("deprecation") public void run() {
            if (listener != this || active == null) return;
            main.removeCallbacks(this);
            main.postDelayed(this, 2000);
            WifiManager wifi = app.getSystemService(WifiManager.class);
            try {
                read(wifi == null ? null : wifi.getConnectionInfo());
            } catch (SecurityException denied) {
                read(null);
            }
        }

        private void read(WifiInfo info) {
            update(info == null ? new Link(active, salt, null, 0, 0, 0)
                    : new Link(active, salt, precise() ? info.getBSSID() : null,
                            info.getFrequency(), info.getRssi(), info.getLinkSpeed()));
        }

        private void update(Link next) {
            if (next == null) main.removeCallbacks(this);
            if (link == next || (link != null && link.sameReading(next))) return;
            link = next;
            onChange.run();
        }
    }
}
