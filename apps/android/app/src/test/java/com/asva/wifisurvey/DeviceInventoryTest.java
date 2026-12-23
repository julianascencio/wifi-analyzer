package com.asva.wifisurvey;

import static com.asva.wifisurvey.DeviceInventory.*;
import static com.asva.wifisurvey.PathHistory.*;
import static org.junit.Assert.*;
import java.util.List;
import org.junit.Test;

/** Synthetic addresses are documentation examples in TEST-NET-1. */
public class DeviceInventoryTest {
    @Test public void phoneTraceRequiresOneRecentMatchingRadio() {
        String ap = "ap-" + "0".repeat(64);
        PathHistory h = new PathHistory();
        long now = 12345678;
        assertEquals(UNKNOWN, match(h, 3, ap, now));
        h.add(new Reading(now, 2, ap, 5180, -50, 80, 40, 4, 1000));
        assertEquals(2, match(h, 3, ap, now));
        assertEquals(UNKNOWN, match(h, 3, null, now));
        assertEquals(UNKNOWN, match(h, 3, ap, now + WINDOW_MS + 1));
        h.add(new Reading(now, 1, ap, 5180, -65, 80, 30, 8, 1000));
        assertEquals(UNKNOWN, match(h, 3, ap, now));
    }

    @Test public void importedClientPreservesReportedEvidence() {
        List<Client> clients = readCsv("\uFEFFName,IP,Via,Vendor,Mbps\r\n"
            + "\"TV, \"\"A\"\"\",192.0.2.4,Apartment 1,Test,7.25\r\n"
            + "Laptop,192.0.2.5,Main modem,,0\r\n"
            + "Printer,192.0.2.6,Wavlink,,\r\n");
        assertEquals(3, clients.size());
        Client first = clients.get(0);
        assertEquals("TV, \"A\"", first.label);
        assertEquals(FIRST_APARTMENT, first.via);
        assertEquals("Test", first.vendor);
        assertEquals(7.25, first.mbps, 0);
        assertTrue(first.imported);
        assertEquals(MODEM, clients.get(1).via);
        assertEquals(0, clients.get(1).mbps, 0);
        assertEquals(WAVLINK, clients.get(2).via);
        assertEquals(-1, clients.get(2).mbps, 0);
    }

    @Test public void unknownAndAssumedLinksRemainExplicit() {
        DeviceInventory inventory = new DeviceInventory();
        Client missing = readCsv("ip,name\n192.0.2.8,TV").get(0);
        assertEquals(UNKNOWN, missing.via);
        assertEquals("Access point unknown", inventory.trace(missing.via));
        assertEquals("Apartment 1 → Wavlink → Main modem (assumed)", inventory.trace(2));
        inventory.uplinks.put(2, MODEM);
        inventory.uplinks.put(3, WAVLINK);
        inventory.uplinks.put(4, UNKNOWN);
        assertEquals("Apartment 1 → Main modem", inventory.trace(2));
        assertEquals("Apartment 2 → Wavlink → Main modem", inventory.trace(3));
        assertEquals("Apartment 3 → Unknown uplink", inventory.trace(4));
        assertEquals("Wavlink → Main modem", inventory.trace(WAVLINK));
    }

    @Test public void previewPreservesManualRecordsAndReplacesOnlyTheSnapshot() {
        DeviceInventory inventory = new DeviceInventory();
        Client manual = new Client("My TV", "192.0.2.8", 2, "", -1, false);
        inventory.put(manual);
        inventory.put(readCsv("name,ip\nOld,192.0.2.9").get(0));
        inventory.uplinks.put(2, MODEM);
        DeviceInventory next = inventory.withSnapshot(readCsv(
            "name,ip\nOld TV,192.0.2.8\nNew,192.0.2.10"));
        assertTrue(inventory.clients.containsKey("192.0.2.9"));
        assertFalse(next.clients.containsKey("192.0.2.9"));
        assertSame(manual, next.clients.get("192.0.2.8"));
        assertTrue(next.clients.get("192.0.2.10").imported);
        assertEquals("Apartment 1 → Main modem", next.trace(2));
        assertEquals("Unknown  1   ·   Apartment 1  1", next.counts());
    }

    @Test public void rejectsDuplicateHeadersAndDuplicateAddresses() {
        for (String invalid : new String[]{"ip,ip,name\n192.0.2.8,192.0.2.8,TV",
                "name,ip\nTV,192.0.2.8\nTablet,192.0.2.8", "name,ip\n\"Broken,192.0.2.8",
                "name,ip\nTV,192.0.2.8,extra", "name,ip\n", "name,ip\n,192.0.2.8",
                "name,ip,via\nTV,192.0.2.8,Apartment 0", "name,ip,mbps\nTV,192.0.2.8,-1",
                "name,ip,mbps\nTV,192.0.2.8,NaN", "name,ip,mbps\nTV,192.0.2.8,Infinity"}) {
            assertThrows(IllegalArgumentException.class, () -> readCsv(invalid));
        }
    }

    @Test public void rejectsHostnamesLoopbackAndNonUnicastAddresses() {
        for (String ip : new String[]{"localhost", "192.0.2.500", "127.0.0.1", "0.0.0.0",
                "255.255.255.255", "224.0.0.251", "192.0.2.004", "192.0.2"}) {
            assertThrows(IllegalArgumentException.class, () -> readCsv("name,ip\nTV," + ip));
        }
    }

    @Test public void entryLimitIncludesManualAndImportedRecords() {
        DeviceInventory inventory = new DeviceInventory();
        for (int i = 1; i <= 254; i++)
            inventory.put(new Client("Device " + i, "192.0.2." + i, 1, "", -1, false));
        List<Client> rows = readCsv("name,ip\nTV,198.51.100.1\nBox,198.51.100.2\nPC,198.51.100.3");
        assertThrows(IllegalArgumentException.class, () -> inventory.withSnapshot(rows));
        assertEquals(254, inventory.clients.size());
    }
}
