package com.asva.wifisurvey;

import java.net.DatagramPacket;
import java.net.Inet4Address;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.regex.Pattern;

/** A peer's own advertised hostname, never proof of identity. No questions or follow-up requests. */
final class MdnsName {
    static final int MAX_BYTES = 9000;
    private static final int A = 1, NS = 2, CNAME = 5, PTR = 12, SRV = 33, IN = 1;
    private static final Pattern HOST = Pattern.compile("[\\p{L}\\p{Nd}][\\p{L}\\p{Nd}\\p{M}_-]*");
    private final ByteBuffer wire;
    private final BitSet labels = new BitSet();

    private MdnsName(DatagramPacket packet) {
        wire = ByteBuffer.wrap(packet.getData(), packet.getOffset(), packet.getLength()).slice();
    }

    /** Caller separately requires a private, on-link, already observed sender. */
    static String read(DatagramPacket packet) {
        if (packet == null || packet.getPort() != 5353 || !(packet.getAddress() instanceof Inet4Address)
                || packet.getLength() < 12 || packet.getLength() > MAX_BYTES) return null;
        try {
            return new MdnsName(packet).response(packet.getAddress().getAddress());
        } catch (IllegalArgumentException | BufferUnderflowException malformed) {
            return null;
        }
    }

    private String response(byte[] sender) {
        wire.getShort(); // Unsolicited mDNS announcements normally have ID zero and no questions.
        if ((wire.getShort() & 0xfa0f) != 0x8000) return null; // Response, standard opcode, complete, no error.
        int questions = unsigned(), answers = unsigned(), authority = unsigned(), extra = unsigned();
        int records = answers + authority + extra;
        if (questions > 64 || records > 256 || answers + extra == 0) return null;
        for (int i = 0; i < questions; i++) {
            name();
            wire.getInt(); // QTYPE + QCLASS
        }
        String addressName = null, reverseName = null;
        for (int i = 0; i < records; i++) {
            List<String> owner = name();
            int type = unsigned(), kind = unsigned() & 0x7fff; // mDNS cache-flush bit
            int ttl = wire.getInt(), length = unsigned();
            if (length > wire.remaining()) return null;
            int end = wire.position() + length;
            boolean usable = kind == IN && ttl != 0 && (i < answers || i >= answers + authority);
            if (type == A && kind == IN) {
                if (length != 4) return null;
                if (usable && addressName == null && wire.getInt() == ByteBuffer.wrap(sender).getInt())
                    addressName = hostname(owner);
            } else if (type == PTR || type == SRV || type == CNAME || type == NS) {
                // A later A record may compress its owner against an earlier SRV target.
                if (type == SRV) wire.position(wire.position() + 6);
                List<String> target = name();
                if (wire.position() != end) return null;
                if (usable && type == PTR && reverseName == null && reverse(owner, sender))
                    reverseName = hostname(target);
            }
            wire.position(end);
        }
        if (wire.hasRemaining()) return null;
        return reverseName == null ? addressName : reverseName;
    }

    private int unsigned() { return wire.getShort() & 0xffff; }

    private static String hostname(List<String> labels) {
        if (labels.size() != 2 || !labels.get(1).equalsIgnoreCase("local")) return null;
        String host = Normalizer.normalize(labels.get(0), Normalizer.Form.NFC);
        if (!HOST.matcher(host).matches() || host.endsWith("-") || host.equalsIgnoreCase("localhost"))
            return null;
        return host + ".local";
    }

    private static boolean reverse(List<String> owner, byte[] sender) {
        if (owner.size() != 6 || !owner.get(4).equalsIgnoreCase("in-addr")
                || !owner.get(5).equalsIgnoreCase("arpa")) return false;
        for (int i = 0; i < 4; i++) {
            if (!owner.get(i).equals(Integer.toString(sender[3 - i] & 255))) return false;
        }
        return true;
    }

    /** Preserve label boundaries even for service instances containing spaces or literal dots. */
    private List<String> name() {
        List<String> parts = new ArrayList<>();
        int start = wire.position(), resume = -1, jumps = 0, size = 1;
        while (true) {
            labels.set(wire.position());
            int length = wire.get() & 255;
            if (length == 0) break;
            if ((length & 0xc0) == 0xc0) {
                int offset = ((length & 63) << 8) | (wire.get() & 255);
                if (offset >= start || !labels.get(offset) || ++jumps > 32)
                    throw new IllegalArgumentException();
                if (resume < 0) resume = wire.position();
                wire.position(offset);
                continue;
            }
            size += 1 + length;
            if (length > 63 || size > 255) throw new IllegalArgumentException();
            byte[] data = new byte[length];
            wire.get(data);
            // Invalid UTF-8 produces replacement characters, which the hostname whitelist excludes.
            parts.add(new String(data, StandardCharsets.UTF_8));
        }
        if (resume >= 0) wire.position(resume);
        return parts;
    }
}
