package com.asva.wifisurvey;

import static org.junit.Assert.*;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiInfo;
import org.junit.Test;

/** Offline formatting and provenance checks with synthetic identifiers. */
public class ConnectionDetailsTest {
    @Test public void missingNetworkCannotReportThePreviousRadio() {
        WifiMonitor.Link old = new WifiMonitor.Link(null, "sample", "02:00:00:00:00:01", 5180, -58, 800);
        assertNull(old.details);
        assertNull(old.cache);
        ConnectionDetails details = ConnectionDetails.read(null, null, null, null, old);
        assertTrue(details.radio.isEmpty());
        assertTrue(details.networkInfo.isEmpty());
        assertFalse(details.summary.contains("-58"));
    }

    @Test public void handlesQuotedSsidAndRejectsRedactedNamesAndControlCharacters() {
        assertEquals("Synthetic", ConnectionDetails.name("\"Synthetic\""));
        assertEquals("  Lab  ", ConnectionDetails.name("\"  Lab  \""));
        assertEquals("0xf8ff", ConnectionDetails.name("0xf8ff"));
        for (String invalid : new String[]{null, "", "\"\"", " ", "<unknown ssid>", "\"<unknown SSID>\"",
                "bad\nname", "spoof\u202elabel", "bad\u2028label"}) assertNull(ConnectionDetails.name(invalid));
    }

    @Test public void rejectsRedactedAndNonUnicastAccessPoints() {
        for (String invalid : new String[]{null, "", "02:00:00:00:00:00", "00:00:00:00:00:00",
                "01:00:00:00:00:77", "ff:ff:ff:ff:ff:ff", "00:00:00:00:00"}) {
            assertNull(ConnectionDetails.address(invalid));
        }
        assertEquals("02:00:00:00:00:AB", ConnectionDetails.address("02:00:00:00:00:ab"));
    }

    @Test public void channelsRecognizeSpecialCasesAndKeepUnknownConservative() {
        assertEquals("-58 dBm  ·  5 GHz  ·  Ch 36", ConnectionDetails.signalSummary(5180, -58));
        assertEquals("Radio details unavailable", ConnectionDetails.signalSummary(-1, -127));
        assertEquals(1, ConnectionDetails.channel(2412));
        assertEquals(13, ConnectionDetails.channel(2472));
        assertEquals(14, ConnectionDetails.channel(2484));
        assertEquals(149, ConnectionDetails.channel(5745));
        assertEquals(2, ConnectionDetails.channel(5935));
        assertEquals(1, ConnectionDetails.channel(5955));
        assertEquals(233, ConnectionDetails.channel(7115));
        assertEquals(-1, ConnectionDetails.channel(0));
        assertEquals(-1, ConnectionDetails.channel(2429));
    }

    @Test public void distinguishesGenerationBandAndAuthentication() {
        assertTrue(ConnectionDetails.standard(ScanResult.WIFI_STANDARD_11AX, 6055).contains("Wi-Fi 6E"));
        assertFalse(ConnectionDetails.standard(ScanResult.WIFI_STANDARD_11AX, 5180).contains("6E"));
        assertTrue(ConnectionDetails.standard(ScanResult.WIFI_STANDARD_11BE, 6055).contains("Wi-Fi 7"));
        assertEquals("WPA3 Personal", ConnectionDetails.security(WifiInfo.SECURITY_TYPE_SAE));
        assertEquals("Enhanced Open (OWE)", ConnectionDetails.security(WifiInfo.SECURITY_TYPE_OWE));
        assertEquals("Unavailable", ConnectionDetails.security(-1));
        assertEquals("Unavailable", ConnectionDetails.standard(300, 2400));
    }

    @Test public void acceptsOnlyCurrentRadioOnTheRightFrequencyWithinThirtySeconds() {
        String current = "02:00:00:00:00:ab", other = "02:00:00:00:00:cd";
        assertTrue(ApAdvertisement.matches(current, 5180, "02:00:00:00:00:AB", 5180, 1, 30_000_001));
        assertFalse(ApAdvertisement.matches(current, 5180, current, 5180, 1, 30_000_002));
        assertFalse(ApAdvertisement.matches(current, 5180, current, 5180, 10, 9));
        assertFalse(ApAdvertisement.matches(current, 5180, current, 5180, 0, 1));
        assertFalse(ApAdvertisement.matches(current, 5180, current, 2412, 1, 2));
        assertFalse(ApAdvertisement.matches(current, 5180, other, 5180, 1, 2));
        assertFalse(ApAdvertisement.matches(null, 5180, null, 5180, 1, 2));
        assertEquals("80 + 80 MHz", ApAdvertisement.width(ScanResult.CHANNEL_WIDTH_80MHZ_PLUS_MHZ));
        assertNull(ApAdvertisement.width(-1));
    }

    @Test public void formatsNetworkAndMaskAcrossOctetBoundaries() {
        int address = 0xc00002c2; // Documentation space.
        assertEquals("192.0.2.192", ConnectionDetails.ipv4(address & ConnectionDetails.mask(26)));
        assertEquals("255.255.255.192", ConnectionDetails.ipv4(ConnectionDetails.mask(26)));
        assertEquals("0.0.0.0", ConnectionDetails.ipv4(ConnectionDetails.mask(0)));
        assertEquals("192.0.2.194", ConnectionDetails.ipv4(address & ConnectionDetails.mask(32)));
        assertThrows(IllegalArgumentException.class, () -> ConnectionDetails.mask(33));
    }
}
