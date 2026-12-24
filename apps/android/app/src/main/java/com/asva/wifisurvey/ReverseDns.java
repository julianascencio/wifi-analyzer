package com.asva.wifisurvey;

import java.net.DatagramPacket;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.Locale;

/** One IPv4 reverse question. Treat replies as self-reported local labels only. */
final class ReverseDns {
    static final int DNS = 53, MDNS = 5353, MAX_BYTES = 1500;
    private static final int PTR = 12, IN = 1;
    private final String owner;
    private final int id;
    final InetAddress peer;

    static InetAddress peer(HomeLink link, String ip) {
        if (ip == null || ip.length() > 15 || !link.canPing()) return null;
        String[] parts = ip.split("\\.", -1);
        if (parts.length != 4) return null;
        byte[] address = new byte[4];
        for (int i = 0; i < address.length; i++) {
            if (!parts[i].matches("0|[1-9][0-9]{0,2}")) return null;
            int value = Integer.parseInt(parts[i]);
            if (value > 255) return null;
            address[i] = (byte) value;
        }
        try {
            // Numeric input only. Never invoke the system DNS resolver.
            InetAddress candidate = InetAddress.getByAddress(address);
            return link.containsPeer(candidate) && candidate.isSiteLocalAddress() ? candidate : null;
        } catch (UnknownHostException invalid) { return null; }
    }

    /** Some routers answer for their own DHCP leases even if the phone uses external DNS. */
    static Set<InetAddress> destinations(HomeLink link, List<InetAddress> configured, InetAddress gateway) {
        Set<InetAddress> result = new LinkedHashSet<>();
        if (!link.canPing()) return result;
        for (InetAddress ip : configured) {
            if (link.containsPeer(ip) && ip.isSiteLocalAddress()) result.add(ip);
            if (result.size() == 2) break;
        }
        if (link.containsPeer(gateway) && gateway.isSiteLocalAddress()) result.add(gateway);
        return result;
    }

    ReverseDns(int id, InetAddress peer) {
        this.id = id;
        this.peer = peer;
        byte[] bytes = peer.getAddress();
        StringBuilder reverse = new StringBuilder();
        for (int i = 3; i >= 0; i--) reverse.append(bytes[i] & 255).append('.');
        owner = reverse + "in-addr.arpa";
    }

    byte[] question() {
        ByteBuffer wire = ByteBuffer.allocate(12 + owner.length() + 2 + 4);
        // RD stays clear. Ask for local knowledge only, never request recursion.
        wire.putShort((short) id).putShort((short) 0).putShort((short) 1);
        wire.position(12);
        for (String part : owner.split("\\.")) {
            wire.put((byte) part.length()).put(part.getBytes(StandardCharsets.US_ASCII));
        }
        wire.put((byte) 0).putShort((short) PTR).putShort((short) IN);
        return wire.array();
    }

    String reply(DatagramPacket packet, InetAddress server) {
        // RFC 6762 §6.7 legacy replies return to the ephemeral source port and echo the question.
        boolean fromPeer = packet.getPort() == MDNS && peer.equals(packet.getAddress());
        boolean fromDns = packet.getPort() == DNS && server != null && server.equals(packet.getAddress());
        if ((!fromPeer && !fromDns) || packet.getLength() > MAX_BYTES) return null;
        ByteBuffer wire = ByteBuffer.wrap(packet.getData(), packet.getOffset(), packet.getLength()).slice();
        try {
            if ((wire.getShort() & 65535) != id || (wire.getShort() & 0xfa0f) != 0x8000
                    || wire.getShort() != 1) return null;
            int answers = wire.getShort() & 65535;
            if (answers < 1 || answers > 32 || wire.remaining() < 4) return null;
            wire.position(12);
            if (!owner.equalsIgnoreCase(name(wire)) || wire.getShort() != PTR || wire.getShort() != IN)
                return null;
            for (int i = 0; i < answers; i++) {
                String record = name(wire);
                int type = wire.getShort(), kind = wire.getShort() & 0x7fff;
                int ttl = wire.getInt(), length = wire.getShort() & 65535;
                if (length > wire.remaining()) return null;
                int end = wire.position() + length;
                // dnsmasq's default DHCP reply has TTL zero. Use it for this scan only.
                // A zero-TTL mDNS record instead withdraws the advertised name.
                if (owner.equalsIgnoreCase(record) && type == PTR && kind == IN && (fromDns || ttl != 0)) {
                    String host = name(wire);
                    if (wire.position() != end || host.length() > 80 || host.equalsIgnoreCase("localhost")
                            || host.toLowerCase(Locale.ROOT).endsWith(".in-addr.arpa")
                            || !host.matches(".*[A-Za-z].*")) return null;
                    return host;
                }
                wire.position(end);
            }
        } catch (BufferUnderflowException | IllegalArgumentException malformed) {
            // Ignore truncated or malformed packets. A failed lookup must not discard the device.
        }
        return null;
    }

    /** Decode bounded DNS labels and backwards compression pointers (RFC 1035 §4.1.4). */
    private static String name(ByteBuffer wire) {
        StringBuilder value = new StringBuilder();
        int resume = -1, jumps = 0;
        while (true) {
            int length = wire.get() & 255;
            if (length == 0) break;
            if ((length & 0xc0) == 0xc0) {
                int offset = ((length & 63) << 8) | (wire.get() & 255);
                if (offset < 12 || offset >= wire.position() - 2 || ++jumps > 16)
                    throw new IllegalArgumentException();
                if (resume < 0) resume = wire.position();
                wire.position(offset);
                continue;
            }
            if (value.length() != 0) value.append('.');
            if (length > 63 || length + value.length() > 253) throw new IllegalArgumentException();
            byte[] label = new byte[length];
            wire.get(label);
            String part = new String(label, StandardCharsets.US_ASCII);
            if (!part.matches("[A-Za-z0-9_][A-Za-z0-9_-]*") || part.endsWith("-"))
                throw new IllegalArgumentException();
            value.append(part);
        }
        if (resume >= 0) wire.position(resume);
        return value.toString();
    }
}
