package com.asva.wifisurvey;

import static org.junit.Assert.*;
import java.net.DatagramPacket;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import org.junit.Test;

/** Synthetic PTR fixtures only. No sockets or name lookups. */
public class ReverseDnsTest {
    private static InetAddress ip(int a, int b, int c, int d) {
        try {
            return InetAddress.getByAddress(new byte[]{(byte) a, (byte) b, (byte) c, (byte) d});
        } catch (UnknownHostException impossible) { throw new AssertionError(impossible); }
    }

    private final InetAddress router = ip(10, 4, 6, 65), peer = ip(10, 4, 6, 81);
    private final HomeLink link = new HomeLink(ip(10, 4, 6, 90), 26);
    private final ReverseDns dns = new ReverseDns(0x9371, peer);

    private static byte[] encoded(String host) {
        ByteBuffer name = ByteBuffer.allocate(512);
        for (String part : host.split("\\.")) {
            byte[] bytes = part.getBytes(StandardCharsets.US_ASCII);
            name.put((byte) bytes.length).put(bytes);
        }
        name.put((byte) 0);
        return Arrays.copyOf(name.array(), name.position());
    }

    private byte[] answer(String name) {
        byte[] question = dns.question(), target = encoded(name);
        ByteBuffer answer = ByteBuffer.allocate(question.length + 12 + target.length);
        answer.put(question).putShort((short) 0xc00c).putShort((short) 12).putShort((short) 1)
            .putInt(120).putShort((short) target.length).put(target);
        answer.putShort(2, (short) 0x8400).putShort(6, (short) 1);
        return answer.array();
    }

    private String read(byte[] payload) {
        return dns.reply(new DatagramPacket(payload, payload.length, router, ReverseDns.DNS), router);
    }

    @Test public void acceptsOnlyLocalPrivateAddressesForLookups() {
        assertEquals(peer, ReverseDns.peer(link, "10.4.6.81"));
        for (String bad : Arrays.asList(null, "10.4.6.90", "10.4.6.64", "10.4.6.127", "10.4.6.1",
                "10.4.6.256", "10.4.6.081", "name.home", "10.4.6.81.home", "::1", "192.0.2.1")) {
            assertNull(ReverseDns.peer(link, bad));
        }
        HomeLink outside = new HomeLink(ip(192, 0, 2, 10), 24);
        assertNull(ReverseDns.peer(outside, "192.0.2.11"));
        assertTrue(ReverseDns.destinations(outside, Collections.emptyList(), ip(192, 0, 2, 1)).isEmpty());
        assertTrue(ReverseDns.destinations(link, Collections.emptyList(), null).isEmpty());
        assertTrue(ReverseDns.destinations(link, Arrays.asList(ip(10, 4, 6, 63), ip(192, 0, 2, 1)), null).isEmpty());
    }

    @Test public void localLeaseFallbackIsOnLinkBoundedAndDeduplicated() {
        InetAddress one = ip(10, 4, 6, 72), two = ip(10, 4, 6, 73);
        InetAddress outside = ip(192, 0, 2, 11);
        assertEquals(java.util.Set.of(router), ReverseDns.destinations(link, Arrays.asList(outside), router));
        assertEquals(java.util.Set.of(router, one), ReverseDns.destinations(link, Arrays.asList(one, router), router));
        assertEquals(java.util.Set.of(router, one, two),
            ReverseDns.destinations(link, Arrays.asList(outside, one, one, two, peer), router));
        assertTrue(ReverseDns.destinations(link, Collections.emptyList(), outside).isEmpty());
        assertTrue(ReverseDns.destinations(link, Collections.emptyList(), ip(10, 4, 6, 63)).isEmpty());
    }

    @Test public void nonRecursiveQuestionAndSourceBoundReplies() {
        ByteBuffer q = ByteBuffer.wrap(dns.question());
        assertEquals(0x9371, q.getShort() & 65535);
        assertEquals(0, q.getShort());
        assertEquals(1, q.getShort());
        q.position(12);
        byte[] name = encoded("81.6.4.10.in-addr.arpa");
        byte[] actual = new byte[name.length];
        q.get(actual);
        assertArrayEquals(name, actual);
        assertEquals(12, q.getShort());
        assertEquals(1, q.getShort());
        assertFalse(q.hasRemaining());
        byte[] answer = answer("Living-TV.home.arpa");
        // home.arpa is a residential hostname suffix, not an address reverse tree.
        assertEquals("Living-TV.home.arpa", read(answer));
        byte[] mdns = answer("Speaker.local");
        DatagramPacket fromPeer = new DatagramPacket(mdns, mdns.length, peer, 5353);
        assertEquals("Speaker.local", dns.reply(fromPeer, null));
        assertNull(dns.reply(new DatagramPacket(mdns, mdns.length, router, 5353), router));
        assertNull(dns.reply(new DatagramPacket(mdns, mdns.length, peer, 53), router));
        assertNull(dns.reply(new DatagramPacket(mdns, mdns.length, router, 53), null));
        assertNull(dns.reply(new DatagramPacket(mdns, mdns.length, peer, 9000), router));
    }

    @Test public void acceptsFreshNonCacheableRouterLeaseButIgnoresMulticastGoodbye() {
        byte[] response = answer("family-printer.lan");
        ByteBuffer.wrap(response).putInt(dns.question().length + 6, 0);
        assertEquals("family-printer.lan", read(response));
        assertNull(dns.reply(new DatagramPacket(response, response.length, peer, ReverseDns.MDNS), null));
        assertNull(dns.reply(new DatagramPacket(response, response.length, peer, ReverseDns.DNS), router));
        assertNull(new ReverseDns(5678, peer).reply(
            new DatagramPacket(response, response.length, router, ReverseDns.DNS), router));
    }

    @Test public void ignoresStaleMismatchedAndTruncatedAnswers() {
        byte[] response = answer("laptop.home");
        int start = dns.question().length;
        for (int i = 0; i < response.length; i++) assertNull(read(Arrays.copyOf(response, i)));
        for (int i : new int[]{0, 13, start - 1, start + 3, start + 5, start + 11}) {
            byte[] changed = response.clone();
            changed[i] = 0;
            assertNull(read(changed));
        }
        for (int flags : new int[]{0, 0x8200, 0x8003, 0x8800}) {
            byte[] changed = response.clone();
            ByteBuffer.wrap(changed).putShort(2, (short) flags);
            assertNull(read(changed));
        }
        byte[] wrong = response.clone();
        wrong[13] = '9';
        assertNull(read(wrong));
        byte[] padded = new byte[response.length + 6];
        System.arraycopy(response, 0, padded, 3, response.length);
        assertEquals("laptop.home", dns.reply(new DatagramPacket(padded, 3, response.length, router, 53), router));
    }

    @Test public void rejectsLoopsOversizedAndUnsuitableLabels() {
        int start = dns.question().length;
        byte[] loop = answer("screen");
        ByteBuffer.wrap(loop).putShort(start, (short) (0xc000 | start));
        assertNull(read(loop));
        byte[] corrupt = answer("printer");
        ByteBuffer.wrap(corrupt).putShort(start + 12, (short) 0xc001);
        assertNull(read(corrupt));
        for (String name : new String[]{"localhost", "81.6.4.10.in-addr.arpa", "10.4.6.81",
                "AB\nCD", "<invalid>", "host.local\0", "a".repeat(64), "a".repeat(60) + "." + "b".repeat(30)})
            assertNull(name, read(answer(name)));
    }
}
