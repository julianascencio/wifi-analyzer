package com.asva.wifisurvey;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.nio.ByteBuffer;

/** A single phone link. Local checks never expand into the rest of a large network. */
final class HomeLink {
    private final int local, mask, prefix;
    private final int block;

    HomeLink(InetAddress phone, int prefixLength) {
        if (!(phone instanceof Inet4Address) || prefixLength < 0 || prefixLength > 32) {
            throw new IllegalArgumentException("Expected an IPv4 link");
        }
        local = address(phone);
        prefix = prefixLength;
        mask = prefix == 0 ? 0 : -1 << (32 - prefix);
        block = local & (mask | 0xffffff00);
    }

    private static int address(InetAddress ip) { return ByteBuffer.wrap(ip.getAddress()).getInt(); }

    boolean containsPeer(InetAddress candidate) {
        if (!(candidate instanceof Inet4Address) || candidate.isLoopbackAddress()
                || candidate.isMulticastAddress() || candidate.isAnyLocalAddress()) return false;
        int ip = address(candidate);
        if (prefix == 0 || ip == local || (ip & mask) != (local & mask)
                || (ip >>> 24) == 0 || (ip >>> 24) >= 224) return false;
        return prefix >= 31 || (ip != (local & mask) && ip != (local | ~mask));
    }

    boolean canPing() {
        if (prefix > 30 || local == (local & mask) || local == (local | ~mask)) return false;
        // Only a private LAN wholly inside one of the three RFC 1918 ranges.
        return (prefix >= 8 && (local >>> 24) == 10)
            || (prefix >= 12 && (local & 0xfff00000) == 0xac100000)
            || (prefix >= 16 && (local & 0xffff0000) == 0xc0a80000);
    }

    /** At most 254 other hosts in the phone's own /24 or narrower link. */
    InetAddress peer(int lastOctet) {
        if (!canPing() || lastOctet <= 0 || lastOctet >= 255) return null;
        int ip = (local & 0xffffff00) | lastOctet;
        if ((ip & mask) != (local & mask) || ip == local || ip == block || ip == (local | ~mask)) return null;
        try {
            return InetAddress.getByAddress(ByteBuffer.allocate(4).putInt(ip).array());
        } catch (java.net.UnknownHostException invalid) {
            throw new AssertionError(invalid);
        }
    }

    int count() {
        if (!canPing()) return 0;
        int last = local & 255;
        boolean includesPhone = last != 0 && last != 255;
        return (1 << (32 - Math.max(24, prefix))) - 2 - (includesPhone ? 1 : 0);
    }
}
