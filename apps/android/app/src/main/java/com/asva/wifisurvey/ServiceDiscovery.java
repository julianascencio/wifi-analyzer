package com.asva.wifisurvey;

import android.net.IpPrefix;
import android.net.LinkAddress;
import android.net.Network;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Foreground list of locally advertised services. Never contacts a service's port. */
final class ServiceDiscovery {
    private static final String[] TYPES = {"_googlecast._tcp", "_airplay._tcp", "_ipp._tcp",
        "_http._tcp", "_hap._tcp"};
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Listener> listeners = new ArrayList<>();
    private final ArrayDeque<NsdServiceInfo> pending = new ArrayDeque<>();
    private final NsdManager nsd;
    private final Network network;
    private final LinkAddress phone;
    private final Consumer<DeviceInventory.Client> result;
    private final Consumer<String> done;
    private NsdManager.ResolveListener resolving;
    private boolean closed;
    private int failures, requests;

    ServiceDiscovery(NsdManager nsd, Network network, LinkAddress phone,
                     Consumer<DeviceInventory.Client> result, Consumer<String> done) {
        this.nsd = nsd;
        this.network = network;
        this.phone = phone;
        this.result = result;
        this.done = done;
    }

    void start() {
        if (Build.VERSION.SDK_INT < 33 || nsd == null) {
            finish("Wi-Fi discovery requires Android 13 or later. Try CSV import.");
            return;
        }
        main.postDelayed(() -> finish(failures > 0
            ? "Some services could not be resolved. Results may be incomplete."
            : "Discovery finished. Results show advertised addresses only."), 20_000);
        for (String type : TYPES) {
            Listener listener = new Listener();
            try {
                nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, network, main::post, listener);
                listeners.add(listener);
            } catch (RuntimeException unavailable) {
                failures++;
            }
        }
        if (listeners.isEmpty()) finish("Discovery unavailable. Try CSV import.");
    }

    private final class Listener implements NsdManager.DiscoveryListener {
        @Override public void onDiscoveryStarted(String type) { }
        @Override public void onDiscoveryStopped(String type) { }
        @Override public void onStopDiscoveryFailed(String type, int code) { }
        @Override public void onStartDiscoveryFailed(String type, int code) {
            failures++;
            listeners.remove(this);
            if (listeners.isEmpty()) finish("Discovery unavailable. Check local network access.");
        }
        @Override public void onServiceLost(NsdServiceInfo info) { /* Observations are snapshots. */ }
        @Override public void onServiceFound(NsdServiceInfo info) {
            if (closed || requests >= DeviceInventory.LIMIT) return;
            requests++;
            pending.add(info);
            resolveNext();
        }
    }

    // One resolution at a time for compatibility with older NSD implementations.
    @SuppressWarnings("deprecation") private void resolveNext() {
        if (closed || resolving != null || pending.isEmpty()) return;
        resolving = new NsdManager.ResolveListener() {
            @Override public void onResolveFailed(NsdServiceInfo info, int code) {
                main.post(() -> {
                    if (closed || resolving != this) return;
                    failures++;
                    resolving = null;
                    resolveNext();
                });
            }
            @Override public void onServiceResolved(NsdServiceInfo info) {
                main.post(() -> {
                    if (closed || resolving != this) return;
                    resolving = null;
                    if (Build.VERSION.SDK_INT >= 34) {
                        for (InetAddress host : info.getHostAddresses()) accept(info, host);
                    } else accept(info, info.getHost());
                    resolveNext();
                });
            }
        };
        try {
            nsd.resolveService(pending.remove(), resolving);
        } catch (RuntimeException unsupported) {
            failures++;
            resolving = null;
            main.post(this::resolveNext);
        }
    }

    private void accept(NsdServiceInfo info, InetAddress host) {
        if (Build.VERSION.SDK_INT < 33 || !(host instanceof Inet4Address)
                || (info.getNetwork() != null && !info.getNetwork().equals(network))
                || phone.getAddress().equals(host)
                || !new IpPrefix(phone.getAddress(), phone.getPrefixLength()).contains(host)) return;
        String label = info.getServiceName();
        if (label == null || label.trim().isEmpty()) label = "Unnamed service";
        try {
            result.accept(new DeviceInventory.Client(label, host.getHostAddress(),
                DeviceInventory.UNKNOWN, "", -1, false));
        } catch (IllegalArgumentException malformed) {
            failures++;
        }
    }

    private void finish(String message) {
        if (closed) return;
        stop();
        done.accept(message);
    }

    void stop() {
        closed = true;
        main.removeCallbacksAndMessages(null);
        for (Listener listener : listeners) {
            try { nsd.stopServiceDiscovery(listener); }
            catch (RuntimeException ignored) { /* Listener already stopped. */ }
        }
        if (Build.VERSION.SDK_INT >= 34 && resolving != null) {
            try { nsd.stopServiceResolution(resolving); }
            catch (RuntimeException ignored) { /* Resolution finished concurrently. */ }
        }
        listeners.clear();
        pending.clear();
    }
}
