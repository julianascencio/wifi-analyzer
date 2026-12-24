package com.asva.wifisurvey;

import static com.asva.wifisurvey.DeviceSightings.Source.*;
import static org.junit.Assert.*;
import org.junit.Test;

public class DeviceSightingsTest {
    private static final String ROUTER = "192.0.2.1";
    private static DeviceInventory.Client client(String name, String ip) {
        return new DeviceInventory.Client(name, ip, DeviceInventory.UNKNOWN, "", -1, false);
    }

    @Test public void combinesEvidencePreservingTheBestNameInEitherOrder() {
        for (boolean pingFirst : new boolean[]{true, false}) {
            DeviceSightings list = new DeviceSightings();
            String ip = "192.0.2.20";
            if (pingFirst) assertTrue(list.add(client("Unnamed device", ip), PING, ROUTER));
            assertTrue(list.add(client("Media player", ip), SSDP, ROUTER));
            assertTrue(list.add(client("Unnamed service", ip), MDNS, ROUTER));
            assertEquals("Media player", list.values().iterator().next().client.label);
            assertTrue(list.add(client("Kitchen TV", ip), MDNS, ROUTER));
            assertFalse(list.add(client("Another alias", ip), MDNS, ROUTER));
            if (!pingFirst) assertTrue(list.add(client("Unnamed device", ip), PING, ROUTER));
            assertEquals(1, list.size());
            DeviceSightings.Seen entry = list.values().iterator().next();
            assertEquals("Kitchen TV", entry.client.label);
            assertEquals("mDNS · SSDP · Ping", entry.evidence());
            assertEquals(DeviceInventory.UNKNOWN, entry.client.via);
            assertFalse(entry.client.imported);
        }
    }

    @Test public void keepsGatewayOutOfClientCountAndClearsBoth() {
        DeviceSightings list = new DeviceSightings();
        assertTrue(list.add(client("Router", ROUTER), SSDP, ROUTER));
        assertFalse(list.isEmpty());
        assertEquals(0, list.size());
        list.add(client("Host", ROUTER), PING, ROUTER);
        assertEquals("SSDP · Ping", list.gatewayEvidence());
        assertTrue(list.add(client("Printer", "192.0.2.11"), MDNS, ROUTER));
        assertEquals(1, list.size());
        list.clear();
        assertTrue(list.isEmpty());
        assertEquals("", list.gatewayEvidence());
        assertEquals(0, list.size());
    }

    @Test public void capsNewAddressesWhileStillAcceptingMoreEvidence() {
        DeviceSightings list = new DeviceSightings();
        for (int i = 0; i < DeviceInventory.LIMIT; i++) {
            assertTrue(list.add(client("Device", "10.0." + i + ".5"), PING, null));
        }
        assertFalse(list.add(client("Additional", "192.0.2.20"), PING, null));
        assertTrue(list.add(client("Known TV", "10.0.0.5"), MDNS, null));
        assertEquals(DeviceInventory.LIMIT, list.size());
    }
}
