package com.asva.wifisurvey;

import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.RouteInfo;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.Inet4Address;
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
import java.util.Collections;
import java.util.function.BiConsumer;

/** Foreground reverse names for addresses already observed on this Wi-Fi connection. */
final class LocalNames {
    private static final int LIMIT = 64, WAIT_MS = 1800;
    private final Network network;
    private final InetAddress local;
    private final Set<InetAddress> servers;
    private final HomeLink link;
    private final BiConsumer<String, String> result;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Set<String> requested = new HashSet<>();
    private final LinkedBlockingQueue<InetAddress> queue = new LinkedBlockingQueue<>(LIMIT);
    private volatile MulticastSocket socket, listener;
    private volatile boolean sent;
    private volatile boolean stopped;
    private Thread worker;

    LocalNames(Network network, LinkAddress phone, LinkProperties properties,
               BiConsumer<String, String> result) {
        this.network = network;
        this.local = phone.getAddress();
        this.link = new HomeLink(local, phone.getPrefixLength());
        InetAddress gateway = null;
        if (properties != null) {
            for (RouteInfo route : properties.getRoutes()) {
                if (route.isDefaultRoute() && route.getGateway() instanceof Inet4Address) {
                    gateway = route.getGateway();
                    break;
                }
            }
        }
        servers = ReverseDns.destinations(link,
            properties == null ? Collections.emptyList() : properties.getDnsServers(), gateway);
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

    boolean unavailable() { return !requested.isEmpty() && !sent; }

    void stop() {
        stopped = true;
        main.removeCallbacksAndMessages(null);
        MulticastSocket active = socket;
        if (active != null) active.close();
        active = listener;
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
            udp.setSoTimeout(25);
            InetAddress group = null;
            try {
                NetworkInterface nic = NetworkInterface.getByInetAddress(local);
                if (nic != null) {
                    udp.setNetworkInterface(nic);
                    udp.setTimeToLive(255);
                    group = InetAddress.getByAddress(new byte[]{(byte) 224, 0, 0, (byte) 251});
                    listener = join(nic, group);
                }
            } catch (IOException | RuntimeException unavailable) {
                // A local DNS server can still be used.
            }
            if (!servers.isEmpty() || group != null) listen(udp, group);
        } catch (IOException | RuntimeException unavailable) {
            // Wi-Fi gone, local socket unavailable or explicitly closed by stop().
        } catch (InterruptedException stoppedDuringWait) {
            Thread.currentThread().interrupt();
        } finally {
            if (listener != null) listener.close();
            listener = socket = null;
        }
    }

    /** Share mDNS with Android when possible. Otherwise use a one-shot question on the main socket. */
    private MulticastSocket join(NetworkInterface nic, InetAddress group) throws IOException {
        MulticastSocket shared = new MulticastSocket(null);
        try {
            shared.setReuseAddress(true);
            shared.bind(new InetSocketAddress(ReverseDns.MDNS));
            network.bindSocket(shared);
            shared.setNetworkInterface(nic);
            shared.setTimeToLive(255);
            shared.joinGroup(new InetSocketAddress(group, ReverseDns.MDNS), nic);
            shared.setSoTimeout(35);
            return shared;
        } catch (IOException | RuntimeException failure) {
            shared.close();
            throw failure;
        }
    }

    private void listen(MulticastSocket udp, InetAddress group) throws IOException, InterruptedException {
        SecureRandom random = new SecureRandom();
        Map<Integer, Pending> waiting = new HashMap<>();
        Set<InetAddress> eligible = new HashSet<>(), named = new HashSet<>();
        long end = SystemClock.elapsedRealtime() + 27_000;
        byte[] bytes = new byte[MdnsName.MAX_BYTES + 1];
        DatagramPacket packet = new DatagramPacket(bytes, bytes.length);
        int received = 0;
        while (!stopped && SystemClock.elapsedRealtime() < end && received < 2048) {
            long now = SystemClock.elapsedRealtime();
            waiting.values().removeIf(item -> now >= item.expires);
            InetAddress peer = queue.poll();
            if (peer != null) {
                eligible.add(peer);
                int id;
                do { id = 1 + random.nextInt(65535); } while (waiting.containsKey(id));
                ReverseDns query = new ReverseDns(id, peer);
                waiting.put(id, new Pending(query, now));
                byte[] request = query.question();
                for (InetAddress server : servers) send(udp, request, server, ReverseDns.DNS);
                if (listener == null || !send(listener, new ReverseDns(0, peer).question(), group, ReverseDns.MDNS)) {
                    send(udp, request, group, ReverseDns.MDNS);
                }
            }
            if (listener != null && receive(listener, packet)) {
                received++;
                InetAddress sender = packet.getAddress();
                if (eligible.contains(sender) && !named.contains(sender)) {
                    publish(sender, MdnsName.read(packet), named);
                }
            }
            if (waiting.isEmpty()) {
                if (listener == null) Thread.sleep(60);
                continue;
            }
            if (!receive(udp, packet)) continue;
            received++;
            if (packet.getLength() < 12) continue;
            if (packet.getPort() == ReverseDns.MDNS && eligible.contains(packet.getAddress())) {
                // Some legacy responders return regular mDNS answers on the ephemeral socket.
                publish(packet.getAddress(), MdnsName.read(packet), named);
            }
            int id = ((bytes[0] & 255) << 8) | (bytes[1] & 255);
            Pending item = waiting.get(id);
            if (item == null || SystemClock.elapsedRealtime() >= item.expires) continue;
            InetAddress server = servers.contains(packet.getAddress()) ? packet.getAddress() : null;
            String name = item.query.reply(packet, server);
            if (name != null) {
                waiting.remove(id);
                publish(item.query.peer, name, named);
            }
        }
    }

    private void publish(InetAddress peer, String name, Set<InetAddress> named) {
        if (stopped || name == null || !named.add(peer)) return;
        String ip = peer.getHostAddress();
        main.post(() -> { if (!stopped) result.accept(ip, name); });
    }

    private boolean receive(MulticastSocket udp, DatagramPacket packet) throws IOException {
        packet.setLength(packet.getData().length);
        try {
            udp.receive(packet);
            return true;
        } catch (SocketTimeoutException pending) { return false; }
    }

    private boolean send(MulticastSocket udp, byte[] request, InetAddress destination, int port) {
        if (destination == null || stopped) return false;
        try {
            udp.send(new DatagramPacket(request, request.length, destination, port));
            sent = true;
            return true;
        } catch (IOException | RuntimeException unavailable) {
            return false;
        }
    }
}
