package com.asva.wifisurvey;

import static org.junit.Assert.*;
import org.junit.Test;

public class WifiMonitorTest {
    // Synthetic local addresses. No Android framework calls are needed for normalization.
    private static WifiMonitor.Link link(String address, int mhz, int rssi, int mbps) {
        return new WifiMonitor.Link(null, "test", address, mhz, rssi, mbps);
    }

    @Test public void hiddenIdentityIsNeverAPseudonym() {
        for (String address : new String[]{null, "", "02:00:00:00:00:00", "00:00:00:00:00:00",
                "ff:ff:ff:ff:ff:ff", "01:00:00:00:00:01", "redacted"}) {
            assertNull(link(address, 2412, -60, 120).apId);
        }
    }

    @Test public void unavailableMetricsAreZero() {
        WifiMonitor.Link missing = link(null, -1, -127, -1);
        assertEquals(0, missing.frequencyMhz);
        assertEquals(0, missing.rssiDbm);
        assertEquals(0, missing.linkMbps);
        assertEquals(0, link(null, 0, 100, 0).rssiDbm);
    }

    @Test public void routeGuardRejectsRoamsButAllowsSignalChanges() {
        String a = "02:00:00:00:00:ab";
        WifiMonitor.Link first = link(a, 5180, -60, 300);
        assertTrue(first.sameRoute(link(a, 5180, -74, 120)));
        assertFalse(first.sameRoute(link("02:00:00:00:00:ac", 5180, -60, 300)));
        assertFalse(first.sameRoute(link(a, 5200, -60, 300)));
        assertFalse(first.sameRoute(link(null, 5180, -60, 300)));
        assertFalse(first.sameRoute(null));
        assertFalse(link(null, 5180, -60, 300).sameRoute(link(null, 5180, -60, 300)));
    }

    @Test public void roamingAndRadioUpdatesAreObservable() {
        String a = "02:00:00:00:00:ab";
        WifiMonitor.Link first = link(a, 5180, -60, 300);
        assertEquals(SurveyRow.apId("test", a), first.apId);
        assertTrue(first.sameReading(link("02:00:00:00:00:AB", 5180, -60, 300)));
        assertFalse(first.sameReading(link("02:00:00:00:00:ac", 5180, -60, 300)));
        assertFalse(first.sameReading(link(null, 5180, -60, 300)));
        assertFalse(first.sameReading(link(a, 2412, -60, 300)));
        assertFalse(first.sameReading(link(a, 5180, -62, 300)));
        assertFalse(first.sameReading(link(a, 5180, -60, 144)));
        assertFalse(first.sameReading(null));
    }
}
