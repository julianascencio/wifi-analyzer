package com.asva.wifisurvey;

import java.net.InetAddress;
import java.nio.ByteBuffer;

/** ICMP echo only. Match the current check, source and sequence before showing a peer. */
final class LocalEcho {
    private final HomeLink link;
    private final long token;
    private final boolean[] waiting = new boolean[256];
    private static final int SIZE = 16;

    LocalEcho(HomeLink link, long token) {
        this.link = link;
        this.token = token;
    }

    byte[] request(int sequence) {
        if (link.peer(sequence) == null) throw new IllegalArgumentException("Outside this link");
        // The unprivileged datagram ping socket supplies the identifier and checksum.
        return ByteBuffer.allocate(SIZE).put((byte) 8).put(new byte[5])
            .putShort((short) sequence).putLong(token).array();
    }

    void sent(int sequence) { waiting[sequence] = true; }

    boolean reply(InetAddress source, byte[] bytes, int length) {
        if (length != SIZE || bytes.length < SIZE || bytes[0] != 0 || bytes[1] != 0) return false;
        ByteBuffer data = ByteBuffer.wrap(bytes);
        int sequence = data.getShort(6) & 0xffff;
        if (sequence >= waiting.length || !waiting[sequence] || data.getLong(8) != token
                || source == null || !source.equals(link.peer(sequence))) return false;
        waiting[sequence] = false;
        return true;
    }
}
