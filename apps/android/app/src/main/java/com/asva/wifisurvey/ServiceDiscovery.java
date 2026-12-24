package com.asva.wifisurvey;

import android.net.LinkAddress;
import android.net.Network;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import androidx.annotation.RequiresApi;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

/** Foreground list of locally advertised services. Never contacts a service's port. */
final class ServiceDiscovery {
    // Limit outstanding NSD requests. Leave slots for resolution while browsing a batch.
    private static final String[][] TYPES = {
        {"_googlecast._tcp", "_airplay._tcp", "_ipp._tcp", "_http._tcp", "_hap._tcp", "_smb._tcp",
            "_workstation._tcp"},
        {"_raop._tcp", "_ipps._tcp", "_https._tcp", "_androidtvremote2._tcp",
            "_spotify-connect._tcp", "_companion-link._tcp", "_device-info._tcp"},
        {"_printer._tcp", "_pdl-datastream._tcp", "_scanner._tcp", "_smartview._tcp",
            "_home-assistant._tcp", "_esphomelib._tcp"}
    };
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Listener> listeners = new ArrayList<>();
    private final ArrayDeque<NsdServiceInfo> pending = new ArrayDeque<>();
    private final List<Lookup> active = new ArrayList<>();
    private final Set<String> requested = new HashSet<>(), reported = new HashSet<>();
    private final NsdManager nsd;
    private final Network network;
    private final HomeLink link;
    private final Consumer<DeviceInventory.Client> result;
    private final Consumer<String> done;
    private boolean started, closed, incomplete;

    ServiceDiscovery(NsdManager nsd, Network network, LinkAddress phone,
                     Consumer<DeviceInventory.Client> result, Consumer<String> done) {
        this.nsd = nsd;
        this.network = network;
        link = phone != null && phone.getAddress() instanceof Inet4Address
            ? new HomeLink(phone.getAddress(), phone.getPrefixLength()) : null;
        this.result = result;
        this.done = done;
    }

    void start() {
        if (closed || started) return;
        started = true;
        if (Build.VERSION.SDK_INT < 33 || nsd == null || network == null || link == null) {
            finish("mDNS unavailable.");
            return;
        }
        main.postDelayed(() -> {
            boolean partial = incomplete || !active.isEmpty() || !pending.isEmpty();
            finish(partial ? "Some mDNS services could not be resolved." : "");
        }, 25_000);
        main.postDelayed(() -> browse(TYPES[1]), 8_000);
        main.postDelayed(() -> browse(TYPES[2]), 16_000);
        browse(TYPES[0]);
    }

    @RequiresApi(33) private void browse(String[] types) {
        if (closed) return;
        stopBrowsing();
        for (String type : types) {
            Listener listener = new Listener(type);
            listeners.add(listener);
            try {
                nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, network, main::post, listener);
            } catch (SecurityException denied) {
                listeners.remove(listener);
                finish("mDNS needs local network access.");
                return;
            } catch (RuntimeException unavailable) {
                listeners.remove(listener);
                incomplete = true;
            }
        }
    }

    private final class Listener implements NsdManager.DiscoveryListener {
        private final String type;
        Listener(String type) { this.type = type; }

        @Override public void onDiscoveryStarted(String type) { }
        @Override public void onDiscoveryStopped(String type) { listeners.remove(this); }
        @Override public void onStopDiscoveryFailed(String type, int code) { }
        @Override public void onStartDiscoveryFailed(String type, int code) {
            if (listeners.remove(this)) incomplete = true;
        }
        @Override public void onServiceLost(NsdServiceInfo info) { /* Observations are snapshots. */ }
        @Override public void onServiceFound(NsdServiceInfo info) {
            if (Build.VERSION.SDK_INT < 33 || closed || !listeners.contains(this) || !onWifi(info)) return;
            // Some implementations include addresses in the discovery event itself.
            // A discovery event can contain an address but lack the resolved TXT metadata.
            if (info.getServiceType() == null) info.setServiceType(type);
            boolean direct = accept(info, false);
            if (!reserve(requested, type, info.getServiceName()) || (direct && info.getPort() > 0
                    && !info.getAttributes().isEmpty())) return;
            // A null network in a resolution request would search *all* connected networks.
            if (info.getNetwork() == null) info.setNetwork(network);
            pending.add(info);
            resolveNext();
        }
    }

    static boolean reserve(Set<String> seen, String type, String name) {
        return name != null && !name.trim().isEmpty() && seen.size() < DeviceInventory.LIMIT
            && seen.add(type + "/" + name.toLowerCase(Locale.ROOT));
    }

    @RequiresApi(33) private boolean onWifi(NsdServiceInfo info) {
        return info != null && (info.getNetwork() == null || network.equals(info.getNetwork()));
    }

    private void resolveNext() {
        if (closed || Build.VERSION.SDK_INT < 33) return;
        // API 33's resolver may only service one request at a time.
        int limit = Build.VERSION.SDK_INT >= 34 ? 3 : 1;
        while (!pending.isEmpty() && active.size() < limit) {
            Lookup lookup = Build.VERSION.SDK_INT >= 34 ? new Updates() : new Single();
            active.add(lookup);
            main.postDelayed(lookup, 3_000);
            try {
                lookup.start(pending.remove());
            } catch (RuntimeException unavailable) {
                lookup.complete(false);
            }
        }
    }

    /** All events use the main executor. A stalled or late callback cannot own the queue. */
    private abstract class Lookup implements Runnable {
        abstract void start(NsdServiceInfo info);
        abstract void cancel();
        @Override public void run() { complete(false); }
        void complete(boolean success) {
            if (!active.remove(this)) return;
            main.removeCallbacks(this);
            cancel();
            if (!success) incomplete = true;
            main.post(ServiceDiscovery.this::resolveNext);
        }
    }

    @RequiresApi(34)
    private final class Updates extends Lookup implements NsdManager.ServiceInfoCallback {
        @Override void start(NsdServiceInfo info) {
            nsd.registerServiceInfoCallback(info, main::post, this);
        }
        @Override public void onServiceUpdated(NsdServiceInfo info) {
            // An IPv6-only update can precede the IPv4 result. Wait within the deadline.
            if (active.contains(this) && onWifi(info) && accept(info, true)) complete(true);
        }
        @Override public void onServiceLost() { complete(false); }
        @Override public void onServiceInfoCallbackRegistrationFailed(int code) { complete(false); }
        @Override public void onServiceInfoCallbackUnregistered() { complete(false); }
        @Override void cancel() {
            try { nsd.unregisterServiceInfoCallback(this); }
            catch (RuntimeException ignored) { /* Registration failed or already stopped. */ }
        }
    }

    @RequiresApi(33)
    private final class Single extends Lookup implements NsdManager.ResolveListener {
        @Override @SuppressWarnings("deprecation") void start(NsdServiceInfo info) {
            nsd.resolveService(info, main::post, this);
        }
        @Override public void onResolveFailed(NsdServiceInfo info, int code) { complete(false); }
        @Override public void onServiceResolved(NsdServiceInfo info) {
            if (active.contains(this)) complete(onWifi(info) && accept(info, true));
        }
        @Override void cancel() { /* Android 13 has no baseline cancellation API. Ignore late replies. */ }
    }

    @SuppressWarnings("deprecation") private boolean accept(NsdServiceInfo info, boolean resolved) {
        boolean found = false;
        PeerService record = new PeerService(info.getServiceType(), info.getServiceName(), info.getPort(),
            resolved || info.getPort() > 0 ? info.getAttributes() : null);
        if (Build.VERSION.SDK_INT >= 34) {
            for (InetAddress host : info.getHostAddresses()) found |= report(record, host);
        } else found = report(record, info.getHost());
        return found;
    }

    private boolean report(PeerService record, InetAddress host) {
        if (!link.containsPeer(host)) return false;
        String ip = host.getHostAddress();
        String key = ip + "/" + record.type + "/" + record.instance + "/" + record.port
            + "/" + record.friendly + "/" + record.model + "/" + record.maker;
        if (reported.size() < DeviceInventory.LIMIT * 3 && reported.add(key)) {
            result.accept(DeviceInventory.Client.advertised(ip, record));
        }
        return true;
    }

    static String label(String name) {
        if (name == null || name.trim().isEmpty() || name.length() > 80
                || name.matches("(?s).*[\\p{Cntrl}\\p{Cf}].*")) return "Unnamed service";
        return name.trim();
    }

    private void finish(String message) {
        if (closed) return;
        stop();
        done.accept(message);
    }

    private void stopBrowsing() {
        for (Listener listener : new ArrayList<>(listeners)) {
            try { nsd.stopServiceDiscovery(listener); }
            catch (RuntimeException ignored) { /* Listener already stopped. */ }
        }
        listeners.clear();
    }

    void stop() {
        if (closed) return;
        closed = true;
        main.removeCallbacksAndMessages(null);
        stopBrowsing();
        for (Lookup lookup : new ArrayList<>(active)) lookup.cancel();
        active.clear();
        pending.clear();
    }
}
