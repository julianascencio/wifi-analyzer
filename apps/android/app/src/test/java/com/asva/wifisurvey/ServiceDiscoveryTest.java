package com.asva.wifisurvey;

import static org.junit.Assert.*;
import java.util.HashSet;
import java.util.Set;
import org.junit.Test;

/** Synthetic DNS-SD callbacks and documentation addresses. No sockets or DNS queries. */
public class ServiceDiscoveryTest {
    @Test public void duplicateAnnouncementsDoNotStarveOtherServicesOrTypes() {
        Set<String> seen = new HashSet<>();
        assertFalse(ServiceDiscovery.reserve(seen, "_ipp._tcp", null));
        assertFalse(ServiceDiscovery.reserve(seen, "_ipp._tcp", " "));
        assertTrue(ServiceDiscovery.reserve(seen, "_ipp._tcp", "My printer"));
        for (int i = 0; i < 500; i++)
            assertFalse(ServiceDiscovery.reserve(seen, "_ipp._tcp", "my PRINTER"));
        assertTrue(ServiceDiscovery.reserve(seen, "_ipps._tcp", "My printer"));
        for (int i = seen.size(); i < DeviceInventory.LIMIT; i++)
            assertTrue(ServiceDiscovery.reserve(seen, "_http._tcp", "Client " + i));
        assertFalse(ServiceDiscovery.reserve(seen, "_http._tcp", "Too many"));
        assertEquals(DeviceInventory.LIMIT, seen.size());
    }

    @Test public void unusableNamesDoNotDiscardValidPeers() {
        assertEquals("Cámara", ServiceDiscovery.label(" Cámara "));
        for (String name : new String[]{null, " ", "name\ntext", "hidden\u202econtrol",
                new String(new char[81]).replace('\0', 'a')}) {
            String safe = ServiceDiscovery.label(name);
            assertEquals("Unnamed service", safe);
            new DeviceInventory.Client(safe, "192.0.2.4", DeviceInventory.UNKNOWN, "", -1, false);
        }
    }
}
