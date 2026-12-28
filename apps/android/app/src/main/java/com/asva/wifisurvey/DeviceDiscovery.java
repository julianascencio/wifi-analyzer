package com.asva.wifisurvey;

import static com.asva.wifisurvey.DeviceSightings.Source;
import android.content.Context;
import android.net.LinkAddress;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.os.SystemClock;
import android.net.Network;
import android.net.nsd.NsdManager;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** Own all discovery callbacks and the temporary multicast lock for one foreground search. */
final class DeviceDiscovery {
    private final Handler timer = new Handler(Looper.getMainLooper());
    private final Context app;
    private final BiConsumer<DeviceInventory.Client, Source> result;
    private final Consumer<String> done;
    private final ServiceDiscovery mdns;
    private final SsdpDiscovery ssdp;
    private final PingDiscovery ping;
    private final LocalNames names;
    private long drainUntil;
    private final EnumSet<Source> pending = EnumSet.of(Source.SSDP);
    private final List<String> notices = new ArrayList<>();
    private WifiManager.MulticastLock lock;
    private boolean started, closed, pingComplete;

    DeviceDiscovery(Context context, Network network, LinkAddress phone, boolean includePing,
                    BiConsumer<DeviceInventory.Client, Source> result, Consumer<String> done) {
        this.app = context.getApplicationContext();
        this.result = result;
        this.done = done;
        ConnectivityManager manager = app.getSystemService(ConnectivityManager.class);
        LinkProperties properties = manager == null ? null : manager.getLinkProperties(network);
        names = new LocalNames(network, phone, properties, (ip, name) -> {
            if (closed) return;
            try {
                DeviceInventory.Client client = new DeviceInventory.Client(name, ip,
                    DeviceInventory.UNKNOWN, "", -1, false);
                result.accept(client, Source.PTR);
            } catch (IllegalArgumentException ignored) { /* Unusable remote label. */ }
        });
        mdns = Build.VERSION.SDK_INT < 33 ? null : new ServiceDiscovery(app.getSystemService(NsdManager.class),
            network, phone, relay(Source.MDNS), notice -> complete(Source.MDNS, notice));
        ssdp = new SsdpDiscovery(network, phone, relay(Source.SSDP), notice -> complete(Source.SSDP, notice));
        ping = Build.VERSION.SDK_INT >= 29 && includePing
                && new HomeLink(phone.getAddress(), phone.getPrefixLength()).canPing()
            ? new PingDiscovery(network, phone, relay(Source.PING), notice -> complete(Source.PING, notice))
            : null;
        if (mdns != null) pending.add(Source.MDNS);
        if (ping != null) pending.add(Source.PING);
    }

    private Consumer<DeviceInventory.Client> relay(Source source) {
        return client -> {
            if (closed || !pending.contains(source)) return;
            result.accept(client, source);
            if (!closed) {
                names.lookup(client.ip);
                drainUntil = SystemClock.elapsedRealtime() + 1900;
            }
        };
    }

    void start() {
        if (started || closed) return;
        started = true;
        try {
            WifiManager wifi = app.getSystemService(WifiManager.class);
            if (wifi != null) {
                lock = wifi.createMulticastLock("asva:device-discovery");
                lock.setReferenceCounted(false);
                lock.acquire();
            }
        } catch (RuntimeException unavailable) {
            notices.add("Wi-Fi may filter service announcements.");
        }
        timer.postDelayed(() -> {
            notices.add("Some checks timed out.");
            finish();
        }, 27_000);
        if (mdns != null) mdns.start();
        ssdp.start();
        if (ping != null) ping.start();
    }

    boolean pingComplete() { return pingComplete; }

    private void complete(Source source, String notice) {
        if (closed || !pending.remove(source)) return;
        if (source == Source.PING && notice.isEmpty()) pingComplete = true;
        if (!notice.isEmpty()) notices.add(notice);
        if (pending.isEmpty()) {
            long drain = drainUntil - SystemClock.elapsedRealtime();
            if (drain > 0) timer.postDelayed(this::finish, drain);
            else finish();
        }
    }

    private void finish() {
        if (closed) return;
        if (names.unavailable()) notices.add("Local name lookup unavailable.");
        stop();
        done.accept(String.join(" ", notices));
    }

    void stop() {
        if (closed) return;
        closed = true;
        timer.removeCallbacksAndMessages(null);
        names.stop();
        if (mdns != null) mdns.stop();
        ssdp.stop();
        if (ping != null) ping.stop();
        if (lock != null) {
            try { if (lock.isHeld()) lock.release(); }
            catch (RuntimeException ignored) { /* Already released by the system. */ }
            lock = null;
        }
    }
}
