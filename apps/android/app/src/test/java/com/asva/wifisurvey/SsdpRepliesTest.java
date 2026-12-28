package com.asva.wifisurvey;

import static org.junit.Assert.*;
import java.net.DatagramPacket;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.Test;

/** Synthetic datagrams only. No sockets or DNS are required. */
public class SsdpRepliesTest {
    private static final String STATUS = "HTTP/1.1 200 OK\r\n";
    private static final String USN = "Usn: uuid:synthetic\r\n";
    private static final String ROOT = STATUS + USN + "ST: upnp:rootdevice\r\n\r\n";

    private static InetAddress ip(int last) throws Exception {
        return InetAddress.getByAddress(new byte[]{(byte) 192, 0, 2, (byte) last});
    }

    private static DatagramPacket packet(InetAddress source, String value) {
        byte[] raw = ("XX" + value + "garbage").getBytes(StandardCharsets.US_ASCII);
        return new DatagramPacket(raw, 2, value.length(), source, 1900);
    }

    @Test public void onlySourceIPAndSafeAdvertisedTypeAreUsed() throws Exception {
        SsdpReplies replies = new SsdpReplies(ip(11), 24);
        String media = STATUS + "Location: http://192.0.2.90/ignore\r\n" + USN
            + "sT: urn:schemas-upnp-org:device:MediaRenderer:2\r\n"
            + "Server: arbitrary-bogus-label\r\n\r\n";
        replies.offer(packet(ip(12), ROOT));
        replies.offer(packet(ip(12), media));
        replies.offer(packet(ip(12), ROOT));
        List<DeviceInventory.Client> clients = replies.drain();
        assertEquals(1, clients.size());
        DeviceInventory.Client client = clients.get(0);
        assertEquals("192.0.2.12", client.ip);
        assertEquals("Media renderer", client.label);
        assertEquals("", client.vendor);
        assertEquals(-1, client.mbps, 0);
        assertEquals(DeviceInventory.UNKNOWN, client.via);
        assertFalse(client.imported);
        replies.offer(packet(ip(12), media));
        assertTrue(replies.drain().isEmpty());
        replies.offer(packet(ip(13), ROOT));
        assertEquals("UPnP device", replies.drain().get(0).label);
    }

    @Test public void rejectsSelfOffLinkAndDirectedBroadcastsForNonOctetPrefix() throws Exception {
        SsdpReplies replies = new SsdpReplies(ip(66), 26);
        for (int host : new int[]{0, 63, 64, 66, 127, 128, 200, 255}) {
            replies.offer(packet(ip(host), ROOT));
        }
        replies.offer(packet(InetAddress.getByAddress(new byte[16]), ROOT));
        assertTrue(replies.drain().isEmpty());
        replies.offer(packet(ip(65), ROOT));
        replies.offer(packet(ip(126), ROOT.replace("\r\n", "\n")));
        assertEquals(2, replies.drain().size());
    }

    @Test public void rejectsSpecialUseSendersEvenIfInsideAnUnusuallyBroadPrefix() throws Exception {
        SsdpReplies replies = new SsdpReplies(ip(66), 1);
        for (int first : new int[]{224, 239, 240, 255}) {
            InetAddress src = InetAddress.getByAddress(new byte[]{(byte) first, 0, 1, 4});
            replies.offer(packet(src, ROOT));
        }
        assertTrue(replies.drain().isEmpty());
    }

    @Test public void rejectsOtherTrafficMalformedTruncatedAndDuplicateHeaders() throws Exception {
        SsdpReplies replies = new SsdpReplies(ip(10), 24);
        for (String invalid : new String[]{"", ROOT.replace("200", "404"), ROOT + "extra",
                ROOT.replace(STATUS, "NOTIFY * HTTP/1.1\r\n"), ROOT.trim(),
                ROOT.replace(USN, ""), ROOT.replace(USN, USN + USN),
                ROOT.replace("upnp:", "abc\0:"), ROOT.replace("ST:", "NT:"),
                ROOT.replace("ST:", "ST: upnp:rootdevice\r\nST:"),
                ROOT.replace(USN, USN + "Server: " + new String(new char[4096]).replace('\0', 'a') + "\r\n")}) {
            replies.offer(packet(ip(11), invalid));
            assertTrue(replies.drain().isEmpty());
        }
    }

    @Test public void capacityAndRoundDeduplicationAreBounded() throws Exception {
        // Reserved benchmarking address range, used exclusively as in-memory test data.
        SsdpReplies replies = new SsdpReplies(InetAddress.getByAddress(
            new byte[]{(byte) 198, 18, 1, 1}), 16);
        for (int i = 0; i < 300; i++) {
            InetAddress source = InetAddress.getByAddress(
                new byte[]{(byte) 198, 18, (byte) (i / 200 + 2), (byte) (1 + i % 200)});
            replies.offer(packet(source, ROOT));
        }
        assertTrue(replies.full());
        assertEquals(DeviceInventory.LIMIT, replies.drain().size());
        assertTrue(replies.drain().isEmpty());
    }

    @Test(expected = IllegalArgumentException.class)
    public void missingPrefixNeverMakesEveryAddressLocal() throws Exception {
        new SsdpReplies(ip(10), 0);
    }
}
