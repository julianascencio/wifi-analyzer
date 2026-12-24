package com.asva.wifisurvey;

import static org.junit.Assert.*;
import java.net.DatagramPacket;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.Test;

/** Synthetic wire fixtures, with documentation-only IPs and no network traffic. */
public class MdnsNameTest {
    private static final byte[] PEER = {(byte) 192, 0, 2, (byte) 201};
    private static final byte[] OTHER = {(byte) 192, 0, 2, 20};

    private static ByteBuffer header(int questions, int answers, int authority, int additional) {
        return ByteBuffer.allocate(2048).putShort((short) 0).putShort((short) 0x8400)
            .putShort((short) questions).putShort((short) answers)
            .putShort((short) authority).putShort((short) additional);
    }

    private static byte[] bytes(ByteBuffer b) { return Arrays.copyOf(b.array(), b.position()); }

    private static byte[] name(String... labels) {
        ByteBuffer b = ByteBuffer.allocate(512);
        for (String part : labels) {
            byte[] data = part.getBytes(StandardCharsets.UTF_8);
            b.put((byte) data.length).put(data);
        }
        return bytes(b.put((byte) 0));
    }

    private static byte[] pointer(int at) { return new byte[]{(byte) (0xc0 | (at >> 8)), (byte) at}; }

    private static ByteBuffer record(ByteBuffer packet, byte[] owner, int type, byte[] data) {
        return packet.put(owner).putShort((short) type).putShort((short) 0x8001)
            .putInt(120).putShort((short) data.length).put(data);
    }

    private static byte[] answer(byte[] host, byte[] ip) {
        return bytes(record(header(0, 1, 0, 0), host, 1, ip));
    }

    private static DatagramPacket packet(byte[] payload, byte[] sender, int port) {
        try {
            return new DatagramPacket(payload, payload.length, InetAddress.getByAddress(sender), port);
        } catch (UnknownHostException impossible) { throw new AssertionError(impossible); }
    }

    private static String read(byte[] payload) { return MdnsName.read(packet(payload, PEER, 5353)); }

    @Test public void acceptsOwnAddressWithZeroIdNoQuestionAndNonzeroBufferOffset() {
        byte[] response = answer(name("Media-TV", "LOCAL"), PEER);
        assertEquals("Media-TV.local", read(response));
        byte[] padded = new byte[response.length + 36];
        System.arraycopy(response, 0, padded, 13, response.length);
        DatagramPacket offset = packet(padded, PEER, 5353);
        offset.setData(padded, 13, response.length);
        assertEquals("Media-TV.local", MdnsName.read(offset));
        assertNull(read(answer(name("Media-TV", "local"), OTHER)));
        assertNull(MdnsName.read(packet(response, OTHER, 5353)));
        assertNull(MdnsName.read(packet(response, PEER, 53)));
        assertNull(MdnsName.read(packet(response, new byte[16], 5353)));
        assertNull(MdnsName.read(new DatagramPacket(response, response.length)));
    }

    @Test public void resolvesCompressedOwnerInAdditionalRecordsAfterServiceAdvertisement() {
        ByteBuffer b = header(0, 1, 0, 3);
        byte[] service = name("_ipp", "_tcp", "local");
        byte[] instance = name("Office. East", "_ipp", "_tcp", "local");
        record(b, service, 12, instance);
        int target = b.position() + instance.length + 10 + 6;
        byte[] host = bytes(ByteBuffer.allocate(40).put((byte) 7)
            .put("Printer".getBytes(StandardCharsets.US_ASCII))
            .put(pointer(12 + service.length - 7)));
        record(b, instance, 33, bytes(ByteBuffer.allocate(72).put(new byte[6]).put(host)));
        record(b, instance, 16, new byte[]{4, 'x', '=', '1', '2'});
        record(b, pointer(target), 1, PEER);
        assertEquals("Printer.local", read(bytes(b)));
    }

    @Test public void acceptsOnlyOwnReverseNameAndRejectsServicePointers() {
        ByteBuffer b = header(0, 1, 0, 0);
        byte[] reverse = name("201", "2", "0", "192", "in-addr", "arpa");
        byte[] owner = name("salón", "local");
        assertEquals("salón.local", read(bytes(record(b, reverse, 12, owner))));
        assertNull(read(bytes(record(header(0, 1, 0, 0),
            name("20", "2", "0", "192", "in-addr", "arpa"), 12, owner))));
        assertNull(read(bytes(record(header(0, 1, 0, 0), name("_http", "_tcp", "local"), 12, owner))));
        assertNull(read(bytes(record(header(0, 1, 0, 0), reverse, 12, name("nonlocal", "lan")))));
        assertNull(read(bytes(record(header(0, 0, 1, 0), reverse, 12, owner))));
        b = header(1, 1, 0, 0);
        b.putShort(0, (short) 71);
        b.put(reverse).putShort((short) 12).putShort((short) 1);
        assertEquals("salón.local", read(bytes(record(b, pointer(12), 12, owner))));
    }

    @Test public void ignoresErrorsGoodbyesAndNonAnswerData() {
        byte[] owner = name("Printer", "local");
        for (int flags : new int[]{0, 0x0400, 0x8600, 0x8403, 0x8800}) {
            byte[] wrong = answer(owner, PEER);
            ByteBuffer.wrap(wrong).putShort(2, (short) flags);
            assertNull(read(wrong));
        }
        byte[] expired = answer(owner, PEER);
        ByteBuffer.wrap(expired).putInt(12 + owner.length + 4, 0);
        assertNull(read(expired));
        byte[] badClass = answer(owner, PEER);
        ByteBuffer.wrap(badClass).putShort(12 + owner.length + 2, (short) 3);
        assertNull(read(badClass));
        assertNull(read(bytes(record(header(0, 0, 1, 1), owner, 1, PEER)
            .put(name("other", "local")).putShort((short) 1).putShort((short) 1)
            .putInt(10).putShort((short) 4).put(OTHER))));
        assertNull(read(bytes(record(header(0, 1, 0, 0), owner, 16, PEER))));
    }

    @Test public void acceptsSafeUnicodeAndNeverUsesServiceOrEmbeddedLabelTextAsHost() {
        assertEquals("Café.local", read(answer(name("Cafe\u0301", "local"), PEER)));
        assertEquals("电视-42.local", read(answer(name("电视-42", "local"), PEER)));
        assertNull(read(answer(name("foo", "bar", "local"), PEER)));
        assertNull(read(answer(name("device.local"), PEER)));
        for (String bad : Arrays.asList("_ipp", "-bad", "trailing-", "x\u202e", "x\u200b", "h\u0000st",
                "evil.com", "not a host", "x\n", "a".repeat(64)))
            assertNull(bad, read(answer(name(bad, "local"), PEER)));
        byte[] invalidUtf8 = name("ABC", "local");
        invalidUtf8[1] = (byte) 0xff;
        assertNull(read(answer(invalidUtf8, PEER)));
    }

    @Test public void dropsTruncatedPacketsLoopsAndMisleadingPointers() {
        byte[] answer = answer(name("Kitchen", "local"), PEER);
        for (int i = 0; i < answer.length; i++) assertNull(read(Arrays.copyOf(answer, i)));
        assertNull(read(answer(pointer(12), PEER)));
        assertNull(read(answer(pointer(2), PEER)));
        assertNull(read(answer(pointer(20), PEER)));
        assertNull(read(answer(name("short", "local"), new byte[]{0, 1, 2})));
        assertNull(read(Arrays.copyOf(answer, MdnsName.MAX_BYTES + 1)));
        assertNull(read(bytes(record(header(0, 2, 0, 0), name("Host", "local"), 1, PEER))));
        ByteBuffer packet = header(0, 1, 0, 1);
        byte[] service = name("instance", "_http", "_tcp", "local");
        int text = packet.position() + service.length + 10;
        record(packet, service, 16, name("fake", "local"));
        record(packet, pointer(text), 1, PEER);
        assertNull(read(bytes(packet)));
    }
}
