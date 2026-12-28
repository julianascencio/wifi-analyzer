package com.asva.wifisurvey;

import android.net.LinkAddress;
import android.net.Network;
import android.os.Handler;
import android.os.Looper;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

/** Foreground UPnP discovery. Send only to the local group. Never open a device's URLs. */
final class SsdpDiscovery {
    private static final String GROUP = "239.255.255.250";
    private static final int PORT = 1900;
    private static final byte[] SEARCH = ("M-SEARCH * HTTP/1.1\r\n"
        + "HOST: " + GROUP + ":" + PORT + "\r\n"
        + "MAN: \"ssdp:discover\"\r\nMX: 2\r\nST: ssdp:all\r\n\r\n")
        .getBytes(StandardCharsets.US_ASCII);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Network network;
    private final LinkAddress phone;
    private final Consumer<DeviceInventory.Client> result;
    private final Consumer<String> done;
    private volatile MulticastSocket socket;
    private volatile boolean stopped;
    private boolean started;

    SsdpDiscovery(Network network, LinkAddress phone, Consumer<DeviceInventory.Client> result,
                  Consumer<String> done) {
        this.network = network;
        this.phone = phone;
        this.result = result;
        this.done = done;
    }

    void start() {
        if (stopped || started) return;
        started = true;
        new Thread(this::discover, "wifi-upnp").start();
    }

    void stop() {
        stopped = true;
        main.removeCallbacksAndMessages(null);
        MulticastSocket active = socket;
        if (active != null) active.close(); // Interrupt receive immediately.
    }

    private void discover() {
        String status = "";
        try {
            InetAddress local = phone.getAddress();
            SsdpReplies replies = new SsdpReplies(local, phone.getPrefixLength());
            NetworkInterface nic = NetworkInterface.getByInetAddress(local);
            if (nic == null) throw new IOException("Wi-Fi interface unavailable");
            // Replies are unicast to our ephemeral port. No persistent group membership.
            try (MulticastSocket udp = new MulticastSocket(new InetSocketAddress(local, 0))) {
                socket = udp;
                if (stopped) return;
                network.bindSocket(udp);
                udp.setNetworkInterface(nic);
                udp.setTimeToLive(1);
                DatagramPacket request = new DatagramPacket(SEARCH, SEARCH.length,
                    InetAddress.getByName(GROUP), PORT);
                for (int round = 0; round < 2 && !stopped && !replies.full(); round++) {
                    udp.send(request);
                    listen(udp, replies);
                    for (DeviceInventory.Client client : replies.drain()) {
                        main.post(() -> { if (!stopped) result.accept(client); });
                    }
                }
            }
        } catch (IOException | RuntimeException unavailable) {
            status = "UPnP discovery unavailable. Check local network access.";
        } finally {
            socket = null;
        }
        String message = status;
        if (!stopped) main.post(() -> { if (!stopped) done.accept(message); });
    }

    private void listen(MulticastSocket udp, SsdpReplies replies) throws IOException {
        // Leave half a second beyond MX. Bound both elapsed time and datagram processing.
        long until = System.nanoTime() + 2_500_000_000L;
        byte[] bytes = new byte[SsdpReplies.MAX_BYTES + 1];
        DatagramPacket packet = new DatagramPacket(bytes, bytes.length);
        for (int i = 0; i < 2048 && !stopped; i++) {
            long remaining = until - System.nanoTime();
            if (remaining <= 0) return;
            udp.setSoTimeout((int) (remaining / 1_000_000) + 1);
            packet.setLength(bytes.length);
            try {
                udp.receive(packet);
            } catch (SocketTimeoutException elapsed) {
                return;
            }
            replies.offer(packet);
        }
    }
}
