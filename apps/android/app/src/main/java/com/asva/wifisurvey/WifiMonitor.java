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

/** Main-thread observations of the app's default Wi-Fi connection. */
final class WifiMonitor {
    // Reject Android's redaction placeholder, all-zero and non-unicast addresses.
    static boolean validBssid(String bssid) {
        return bssid != null && bssid.matches("(?i)[0-9a-f][02468ace](:[0-9a-f]{2}){5}")
            && !bssid.equals("02:00:00:00:00:00") && !bssid.equals("00:00:00:00:00:00");
    }

    static final class Link {
        final Network network;
        final String apId;
        final int frequencyMhz, rssiDbm, linkMbps;
        // Only the foreground Devices screen requests a transient Wi-Fi snapshot.
        final WifiInfo details;
        final ApAdvertisement cache;

        Link(Network network, String salt, String bssid, int frequency, int rssi, int speed) {
            this(network, salt, bssid, frequency, rssi, speed, null, null);
        }

        private Link(Network network, String salt, String bssid, int frequency, int rssi, int speed,
                     WifiInfo details, ApAdvertisement cache) {
            this.details = details;
            this.cache = cache;
            this.network = network;
            apId = validBssid(bssid) ? SurveyRow.apId(salt, bssid.toLowerCase(Locale.ROOT)) : null;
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
        start(false, false);
    }

    void startContinuous() {
        if (listener != null && !listener.continuous) stop();
        start(true, false);
    }

    void startDetails() {
        if (listener != null && listener.cache == null) stop();
        start(true, true);
    }

    private void start(boolean continuous, boolean details) {
        if (listener != null || connectivity == null) return;
        listener = Build.VERSION.SDK_INT >= 31 && precise()
                ? new Listener(ConnectivityManager.NetworkCallback.FLAG_INCLUDE_LOCATION_INFO)
                : new Listener();
        listener.continuous = continuous;
        if (details) listener.cache = new ApAdvertisement();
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
        private boolean blocked, continuous;
        private ApAdvertisement cache;

        Listener() { super(); }
        @RequiresApi(31) Listener(int flags) { super(flags); }

        @Override public void onAvailable(Network network) {
            if (listener != this) return;
            // Default changes need not deliver onLost for the old network.
            active = network;
            blocked = false;
            main.removeCallbacks(this);
            update(null);
        }

        @Override public void onLost(Network network) {
            if (listener != this || !network.equals(active)) return;
            active = null;
            main.removeCallbacks(this);
            update(null);
        }

        @Override public void onBlockedStatusChanged(Network network, boolean isBlocked) {
            if (listener != this || !network.equals(active) || blocked == isBlocked) return;
            blocked = isBlocked;
            onChange.run();
        }

        @Override public void onCapabilitiesChanged(Network network, NetworkCapabilities caps) {
            if (listener != this || !network.equals(active)) return;
            main.removeCallbacks(this);
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                    || caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                    || (cache == null && (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        || caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)))) {
                update(null);
            } else if (Build.VERSION.SDK_INT >= 31) {
                if (continuous) main.postDelayed(this, 1000);
                read(caps.getTransportInfo() instanceof WifiInfo info ? info : null);
            } else if (continuous) {
                // Never synchronously query ConnectivityManager inside its callbacks.
                main.post(this);
            } else {
                run();
            }
        }

        // Android can report identical values across polls. These are checks of the
        // associated radio, not new scans. Use a single WifiInfo for identity AND RSSI.
        // getConnectionInfo still supplies the Internet connection on concurrent-STA
        // devices because this app never requests a secondary local-only connection.
        @Override @SuppressWarnings("deprecation") public void run() {
            if (listener != this || active == null) return;
            main.removeCallbacks(this);
            main.postDelayed(this, continuous ? 1000 : 2000);
            WifiManager wifi = app.getSystemService(WifiManager.class);
            try {
                WifiInfo info = wifi == null ? null : wifi.getConnectionInfo();
                if (continuous && !active.equals(connectivity.getActiveNetwork())) {
                    // Lost the default route before the associated callback arrived.
                    update(null);
                    return;
                }
                read(info);
            } catch (SecurityException denied) {
                read(null);
            }
        }

        private void read(WifiInfo info) {
            update(info == null ? new Link(active, salt, null, 0, 0, 0)
                    : new Link(active, salt, precise() ? info.getBSSID() : null,
                            info.getFrequency(), info.getRssi(), info.getLinkSpeed(),
                            cache == null ? null : info, cache));
        }

        private void update(Link next) {
            // Observed PHY rates and security may change with the same RSSI.
            if (link == next) return;
            if (link != null && link.sameReading(next)) {
                if (cache != null) link = next;
                return;
            }
            link = next;
            onChange.run();
        }
    }
}
