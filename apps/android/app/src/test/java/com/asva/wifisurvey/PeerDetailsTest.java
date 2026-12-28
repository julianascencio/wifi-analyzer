package com.asva.wifisurvey;

import static com.asva.wifisurvey.DeviceSightings.Source.*;
import static org.junit.Assert.*;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.Test;

/** Invented hostnames and TEST-NET addresses. No sockets or DNS are used. */
public class PeerDetailsTest {
    private static final String IP = "192.0.2.27", GATEWAY = "192.0.2.1";

    private DeviceInventory.Client named(String name) {
        return new DeviceInventory.Client(name, IP, DeviceInventory.UNKNOWN, "", -1, false);
    }

    private byte[] bytes(String text) { return text.getBytes(StandardCharsets.UTF_8); }

    @Test public void pingOnlyGivesADistinctAddressLabelAndOneLatency() {
        DeviceSightings list = new DeviceSightings();
        list.add(DeviceInventory.Client.ping(IP, 4631), PING, GATEWAY);
        DeviceSightings.Seen peer = list.get(IP);
        assertFalse(peer.named());
        assertEquals("Device 27", peer.title(null));
        assertEquals("No name shared", peer.subtitle(null));
        assertEquals("4.6 ms", peer.latency());
        assertTrue(peer.facts().get("Ping round trip").contains("one reply"));
        assertFalse(peer.facts().containsKey("Local name"));
        list.add(DeviceInventory.Client.ping(GATEWAY, 60), PING, GATEWAY);
        assertEquals("<0.1 ms", list.gateway().latency());
        assertEquals(1, list.size());
    }

    @Test public void ptrCannotCreatePeersOrMakeAStaleResponseAppearCurrent() {
        DeviceSightings list = new DeviceSightings();
        DeviceInventory.Client host = named("kitchen.home.arpa");
        assertFalse(list.add(host, PTR, GATEWAY));
        list.add(DeviceInventory.Client.ping(IP, 3200), PING, GATEWAY);
        DeviceSightings.Seen peer = list.get(IP);
        long observed = peer.lastSeen;
        assertTrue(list.add(host, PTR, GATEWAY));
        assertEquals("kitchen.home.arpa", peer.title(null));
        assertEquals("Ping", peer.evidence());
        assertEquals(observed, peer.lastSeen);
        assertEquals("3.2 ms", peer.latency());
        list.clear();
        assertFalse(list.add(host, PTR, GATEWAY));
        assertTrue(list.isEmpty());
    }

    @Test public void aliasesAreAttributedByIpAndNeverOverwriteLiveNames() {
        DeviceSightings list = new DeviceSightings();
        list.add(DeviceInventory.Client.ping(IP, 12000), PING, GATEWAY);
        DeviceSightings.Seen peer = list.get(IP);
        DeviceInventory.Client saved = named("Old phone");
        assertEquals("Old phone", peer.title(saved));
        assertTrue(peer.subtitle(saved).contains("verify"));
        list.add(named("speaker.local"), PTR, GATEWAY);
        assertEquals("speaker.local", peer.title(saved));
        assertEquals("Old phone", saved.label);
        assertEquals("speaker.local", peer.facts().get("Local name"));
    }

    @Test public void combinesAdvertisedServicesWithNameAndAllowlistedFields() {
        DeviceSightings list = new DeviceSightings();
        PeerService cast = new PeerService("._googlecast._tcp.", "Screen", 8009, Map.of(
            "FN", bytes("Example TV"), "md", bytes("Panel"), "manufacturer", bytes("Example Inc."),
            "id", bytes("ignored-id"), "url", bytes("ignored-url")));
        PeerService audio = new PeerService("_airplay._tcp.", "Screen", 7000, Map.of());
        list.add(DeviceInventory.Client.advertised(IP, cast), MDNS, GATEWAY);
        assertTrue(list.add(DeviceInventory.Client.advertised(IP, audio), MDNS, GATEWAY));
        list.add(named("room.local"), PTR, GATEWAY);
        list.add(named("Media renderer"), SSDP, GATEWAY);
        list.add(DeviceInventory.Client.ping(IP, 11200), PING, GATEWAY);
        DeviceSightings.Seen peer = list.get(IP);
        assertEquals(1, list.size());
        assertEquals("Example TV", peer.title(null));
        assertEquals("Panel", peer.facts().get("Reported model"));
        assertEquals("Example Inc.", peer.facts().get("Reported maker"));
        assertEquals("room.local", peer.facts().get("Local name"));
        assertTrue(peer.facts().get("Advertised services").contains("Google Cast · TCP 8009"));
        assertTrue(peer.facts().get("Advertised services").contains("AirPlay · TCP 7000"));
        assertFalse(peer.facts().toString().contains("ignored"));
        assertEquals("mDNS · SSDP · Ping", peer.evidence());
    }

    @Test public void replacesProvisionalServiceWhileKeepingDistinctPorts() {
        DeviceSightings list = new DeviceSightings();
        for (int port : new int[]{0, 8009, 0, 8009, 8010}) {
            PeerService service = new PeerService("_googlecast._tcp", "Display", port, Map.of());
            list.add(DeviceInventory.Client.advertised(IP, service), MDNS, GATEWAY);
        }
        assertEquals("Google Cast · TCP 8009\nDisplay\n\nGoogle Cast · TCP 8010\nDisplay",
            list.get(IP).facts().get("Advertised services"));
    }

    @Test public void rejectsUntrustedLabelsPortAndMalformedText() {
        PeerService service = new PeerService("bad\nname", "hide\u202e", 90000, Map.of(
            "fn", bytes("bad\nlabel"), "md", new byte[]{(byte) 0xff}, "manufacturer", new byte[1000]));
        assertEquals("Unnamed service", service.label());
        assertEquals("Local service", service.description());
        assertEquals("", service.model);
        assertEquals("", service.maker);
    }

    @Test public void commonRouterHeadingsRemainSnapshotEvidence() {
        var client = DeviceInventory.readCsv("Hostname,IP Address,Manufacturer\n"
            + "Reader,192.0.2.28,Example").get(0);
        assertEquals("Reader", client.label);
        assertEquals("Example", client.vendor);
        assertTrue(client.imported);
        assertNull(client.service);
        assertEquals(-1, client.pingMicros);
        assertThrows(IllegalArgumentException.class, () -> DeviceInventory.readCsv(
            "Hostname,Hostname,IP Address\nA,B,192.0.2.28"));
    }
}
