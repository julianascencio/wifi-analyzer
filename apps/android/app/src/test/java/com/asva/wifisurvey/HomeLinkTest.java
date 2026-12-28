package com.asva.wifisurvey;

import static org.junit.Assert.*;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

/** Synthetic numeric addresses only. No sockets or device traffic. */
public class HomeLinkTest {
    private static HomeLink home(String local, int prefix) throws Exception {
        return new HomeLink(InetAddress.getByName(local), prefix);
    }

    private static List<String> peers(HomeLink link) {
        List<String> addresses = new ArrayList<>();
        for (int i = 0; i <= 255; i++) {
            InetAddress peer = link.peer(i);
            if (peer != null) {
                assertTrue(link.containsPeer(peer));
                addresses.add(peer.getHostAddress());
            }
        }
        assertEquals(link.count(), addresses.size());
        return addresses;
    }

    @Test public void restrictsToPrivateHomeLink() throws Exception {
        for (HomeLink link : new HomeLink[]{home("192.0.2.7", 24), home("192.168.3.8", 15),
                home("172.15.0.3", 24), home("172.32.0.3", 24), home("10.2.2.1", 0),
                home("127.0.0.1", 24), home("169.254.5.1", 24), home("10.2.0.1", 31),
                home("10.2.0.1", 32), home("10.2.2.0", 24), home("10.2.2.255", 24)}) {
            assertFalse(link.canPing());
            assertTrue(peers(link).isEmpty());
        }
    }

    @Test public void respectsSmallSubnetsAndSkipsPhoneNetworkBroadcast() throws Exception {
        HomeLink link = home("192.168.3.71", 26);
        List<String> peers = peers(link);
        assertEquals(61, peers.size());
        assertEquals("192.168.3.65", peers.get(0));
        assertEquals("192.168.3.126", peers.get(60));
        assertFalse(peers.contains("192.168.3.71"));
        assertNull(link.peer(-1));
        assertNull(link.peer(256));
        assertEquals(List.of("172.31.9.5"), peers(home("172.31.9.6", 30)));
    }

    @Test public void capsLargePrivateNetworksButStillAcceptsOnLinkAnnouncements() throws Exception {
        HomeLink link = home("10.47.8.88", 8);
        List<String> peers = peers(link);
        assertEquals(253, peers.size());
        for (String ip : peers) assertTrue(ip.startsWith("10.47.8."));
        assertTrue(link.containsPeer(InetAddress.getByName("10.47.9.10")));
        assertFalse(link.containsPeer(InetAddress.getByName("10.47.8.88")));
        assertFalse(link.containsPeer(InetAddress.getByName("192.168.2.1")));
        assertFalse(link.containsPeer(InetAddress.getByName("224.0.0.1")));
        assertFalse(link.containsPeer(InetAddress.getByName("::1")));
        assertEquals(254, peers(home("172.16.3.255", 16)).size());
        assertEquals(254, peers(home("192.168.1.0", 22)).size());
    }

    @Test public void acceptsOnlyCurrentMatchingEchoReplyOnce() throws Exception {
        HomeLink link = home("192.168.3.71", 26);
        LocalEcho echo = new LocalEcho(link, 0x1234abcdL);
        byte[] response = echo.request(81);
        assertEquals(8, response[0]);
        assertFalse(echo.reply(link.peer(81), response, response.length));
        response[0] = 0;
        assertFalse(echo.reply(link.peer(81), response, response.length));
        echo.sent(81);
        assertFalse(echo.reply(link.peer(82), response, response.length));
        assertFalse(echo.reply(InetAddress.getByName("192.168.4.81"), response, response.length));
        assertFalse(echo.reply(link.peer(81), response, response.length - 1));
        response[1] = 1;
        assertFalse(echo.reply(link.peer(81), response, response.length));
        response[1] = 0;
        response[8] ^= 1;
        assertFalse(echo.reply(link.peer(81), response, response.length));
        response[8] ^= 1;
        ByteBuffer.wrap(response).putShort(6, (short) 900);
        assertFalse(echo.reply(link.peer(81), response, response.length));
        ByteBuffer.wrap(response).putShort(6, (short) 81);
        assertTrue(echo.reply(link.peer(81), response, response.length));
        assertFalse(echo.reply(link.peer(81), response, response.length));
    }

    @Test(expected = IllegalArgumentException.class)
    public void neverCreatesOffLinkRequest() throws Exception {
        new LocalEcho(home("192.168.3.71", 26), 5).request(11);
    }
}
