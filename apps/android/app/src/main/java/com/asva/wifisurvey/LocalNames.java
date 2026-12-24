package com.asva.wifisurvey;

import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

/** Foreground reverse names for addresses already observed on this Wi-Fi connection. */
final class LocalNames {
    private static final int LIMIT = 64, WAIT_MS = 1200;
    private final Network network;
    private final InetAddress local, server;
    private final HomeLink link;
    private final BiConsumer<String, String> result;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Set<String> requested = new HashSet<>();
    private final LinkedBlockingQueue<InetAddress> queue = new LinkedBlockingQueue<>(LIMIT);
    private volatile MulticastSocket socket;
    private volatile boolean stopped;
    private Thread worker;

    LocalNames(Network network, LinkAddress phone, LinkProperties properties,
               BiConsumer<String, String> result) {
        this.network = network;
        this.local = phone.getAddress();
        this.link = new HomeLink(local, phone.getPrefixLength());
        this.server = properties == null ? null : ReverseDns.localServer(link, properties.getDnsServers());
        this.result = result;
    }

    /** Called on the main thread only. No address enumeration and no public resolver fallback. */
    void lookup(String ip) {
        if (stopped || requested.size() >= LIMIT || requested.contains(ip)) return;
        InetAddress peer = ReverseDns.peer(link, ip);
        if (peer == null) return;
        requested.add(ip);
        queue.offer(peer);
        if (worker == null) {
            worker = new Thread(this::run, "wifi-local-names");
            worker.start();
        }
    }

    void stop() {
        stopped = true;
        main.removeCallbacksAndMessages(null);
        MulticastSocket active = socket;
        if (active != null) active.close();
        if (worker != null) worker.interrupt();
        queue.clear();
        requested.clear();
    }

    private static final class Pending {
        final ReverseDns query;
        final long expires;
        Pending(ReverseDns query, long now) {
            this.query = query;
            expires = now + WAIT_MS;
        }
    }

    private void run() {
        try (MulticastSocket udp = new MulticastSocket(new InetSocketAddress(local, 0))) {
            socket = udp;
            if (stopped) return;
            network.bindSocket(udp);
            InetAddress group = null;
            // A one-shot mDNS question uses an ephemeral port. No group listener or subscriptions.
            try {
                NetworkInterface nic = NetworkInterface.getByInetAddress(local);
                if (nic != null && udp.getLocalPort() != ReverseDns.MDNS) {
                    udp.setNetworkInterface(nic);
                    udp.setTimeToLive(1);
                    group = InetAddress.getByAddress(new byte[]{(byte) 224, 0, 0, (byte) 251});
                }
            } catch (IOException | SecurityException multicastUnavailable) {
                // A configured on-link DNS server can still be used.
            }
            if (server != null || group != null) listen(udp, group);
        } catch (IOException | SecurityException unavailable) {
            // Wi-Fi gone, local socket unavailable or explicitly closed by stop().
        } catch (InterruptedException stoppedDuringWait) {
            Thread.currentThread().interrupt();
        } finally {
            socket = null;
        }
    }

    private void listen(MulticastSocket udp, InetAddress group) throws IOException, InterruptedException {
        SecureRandom random = new SecureRandom();
        Map<Integer, Pending> waiting = new HashMap<>();
        long end = SystemClock.elapsedRealtime() + 27_000;
        byte[] bytes = new byte[ReverseDns.MAX_BYTES + 1];
        DatagramPacket packet = new DatagramPacket(bytes, bytes.length);
        udp.setSoTimeout(35);
        int received = 0;
        while (!stopped && SystemClock.elapsedRealtime() < end && received < 2048) {
            long now = SystemClock.elapsedRealtime();
            waiting.values().removeIf(item -> now >= item.expires);
            InetAddress peer = waiting.isEmpty() ? queue.poll(500, TimeUnit.MILLISECONDS) : queue.poll();
            if (peer != null) {
                int id;
                do { id = 1 + random.nextInt(65535); } while (waiting.containsKey(id));
                ReverseDns query = new ReverseDns(id, peer);
                waiting.put(id, new Pending(query, SystemClock.elapsedRealtime()));
                byte[] request = query.question();
                send(udp, request, server, ReverseDns.DNS);
                send(udp, request, group, ReverseDns.MDNS);
            }
            if (waiting.isEmpty()) continue;
            packet.setLength(bytes.length);
            try {
                udp.receive(packet);
            } catch (SocketTimeoutException pending) { continue; }
            received++;
            if (packet.getLength() < 12) continue;
            int id = ((bytes[0] & 255) << 8) | (bytes[1] & 255);
            Pending item = waiting.get(id);
            if (item == null || SystemClock.elapsedRealtime() >= item.expires) continue;
            String name = item.query.reply(packet, server);
            if (name == null) continue;
            waiting.remove(id);
            String ip = item.query.peer.getHostAddress();
            if (!stopped) main.post(() -> { if (!stopped) result.accept(ip, name); });
        }
    }

    private void send(MulticastSocket udp, byte[] request, InetAddress destination, int port) {
        if (destination == null || stopped) return;
        try {
            udp.send(new DatagramPacket(request, request.length, destination, port));
        } catch (IOException | SecurityException unavailable) {
            // No retries or alternate network. Other discovery evidence remains usable.
        }
    }
}
