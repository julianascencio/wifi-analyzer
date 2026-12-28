package com.asva.wifisurvey;

import android.net.LinkAddress;
import android.net.Network;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;
import java.io.FileDescriptor;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;

/** Optional one-shot home LAN presence check. No TCP, raw sockets or service requests. */
final class PingDiscovery {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Network network;
    private final LinkAddress phone;
    private final Consumer<DeviceInventory.Client> result;
    private final Consumer<String> done;
    private boolean started;
    private volatile boolean stopped;

    PingDiscovery(Network network, LinkAddress phone, Consumer<DeviceInventory.Client> result,
                  Consumer<String> done) {
        this.network = network;
        this.phone = phone;
        this.result = result;
        this.done = done;
    }

    void start() {
        if (stopped || started) return;
        if (Build.VERSION.SDK_INT < 29) {
            done.accept("Local ping requires Android 10 or later.");
            return;
        }
        started = true;
        new Thread(this::check, "wifi-presence").start();
    }

    void stop() {
        stopped = true;
        main.removeCallbacksAndMessages(null);
    }

    @androidx.annotation.RequiresApi(29) private void check() {
        FileDescriptor socket = null;
        String error = "";
        try {
            HomeLink link = new HomeLink(phone.getAddress(), phone.getPrefixLength());
            if (!link.canPing()) throw new IOException("No private home link");
            // Bind both the Android network and source IP. Never use a default-route fallback.
            socket = Os.socket(OsConstants.AF_INET, OsConstants.SOCK_DGRAM | OsConstants.SOCK_NONBLOCK,
                OsConstants.IPPROTO_ICMP);
            network.bindSocket(socket);
            Os.bind(socket, phone.getAddress(), 0);
            Os.setsockoptInt(socket, OsConstants.IPPROTO_IP, OsConstants.IP_TTL, 1);
            listen(link, socket);
        } catch (ErrnoException | IOException | RuntimeException unavailable) {
            error = "Local ping unavailable on this connection.";
        } finally {
            if (socket != null) {
                try { Os.close(socket); } catch (ErrnoException ignored) { }
            }
        }
        String outcome = error;
        if (!stopped) main.post(() -> { if (!stopped) done.accept(outcome); });
    }

    private void listen(HomeLink link, FileDescriptor socket) throws IOException, ErrnoException {
        LocalEcho echo = new LocalEcho(link, ThreadLocalRandom.current().nextLong());
        StructPollfd descriptor = new StructPollfd();
        descriptor.fd = socket;
        descriptor.events = (short) OsConstants.POLLIN;
        StructPollfd[] fds = {descriptor};
        byte[] buffer = new byte[128];
        long[] sentAt = new long[256];
        int next = 1;
        long sendAt = 0, end = Long.MAX_VALUE;
        boolean sent = false;
        while (!stopped) {
            long now = SystemClock.elapsedRealtime();
            if (now >= end) break;
            if (now >= sendAt && next < 255) {
                InetAddress peer = link.peer(next);
                if (peer != null) {
                    byte[] request = echo.request(next);
                    try {
                        sentAt[next] = SystemClock.elapsedRealtimeNanos();
                        if (Os.sendto(socket, request, 0, request.length, 0, peer, 0) == request.length) {
                            echo.sent(next);
                            sent = true;
                        }
                    } catch (ErrnoException error) {
                        if (!unanswered(error)) throw error;
                    }
                    sendAt = now + 50;
                }
                next++;
                if (next == 255) end = now + 1500;
                if (peer == null) continue;
            }
            // Short polls keep cancellation responsive, including while waiting for late replies.
            int wait = next < 255 ? (int) Math.min(50, Math.max(0, sendAt - now)) : 50;
            if (Os.poll(fds, wait) == 0 || stopped) continue;
            InetSocketAddress source = new InetSocketAddress(0);
            int length;
            try {
                length = Os.recvfrom(socket, buffer, 0, buffer.length, 0, source);
            } catch (ErrnoException error) {
                if (unanswered(error)) continue;
                throw error;
            }
            long receivedAt = SystemClock.elapsedRealtimeNanos();
            if (!echo.reply(source.getAddress(), buffer, length)) continue;
            // Each validated sequence is the last octet of the responding address.
            int seq = source.getAddress().getAddress()[3] & 255;
            DeviceInventory.Client client = DeviceInventory.Client.ping(source.getAddress().getHostAddress(),
                Math.max(0, receivedAt - sentAt[seq]) / 1000);
            main.post(() -> { if (!stopped) result.accept(client); });
        }
        if (!sent && !stopped) throw new IOException("No echo requests sent");
    }

    private static boolean unanswered(ErrnoException error) {
        return error.errno == OsConstants.EAGAIN || error.errno == OsConstants.EHOSTUNREACH
            || error.errno == OsConstants.ECONNREFUSED;
    }
}
