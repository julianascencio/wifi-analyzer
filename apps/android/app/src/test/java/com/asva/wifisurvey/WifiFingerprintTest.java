package com.asva.wifisurvey;

import static org.junit.Assert.*;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

/** Synthetic signals only. The first test is a runnable three-stop example. */
public class WifiFingerprintTest {
    private static final String A = SurveyRow.apId("example", "alpha");
    private static final String B = SurveyRow.apId("example", "bravo");
    private static final String C = SurveyRow.apId("example", "charlie");

    private static WalkStore map() {
        return new WalkStore(new File("example.walk"), "Example", false, 1L);
    }

    private static FreshScan.Point radio(String ap, int mhz, int dbm) {
        return new FreshScan.Point(ap, mhz, dbm, 1L);
    }

    private static List<FreshScan.Point> scan(int a, int b, int c) {
        return new ArrayList<>(Arrays.asList(radio(A, 2412, a), radio(B, 5180, b), radio(C, 2437, c)));
    }

    private static void add(WalkStore m, double x, double y, List<FreshScan.Point> points) {
        for (var p : points) m.scan(x, y, p.ap, p.mhz, p.dbm, p.time);
    }

    private static WalkStore floor() {
        WalkStore m = map();
        add(m, 0, 0, scan(-42, -65, -81));
        add(m, 4, 2, scan(-65, -43, -63));
        add(m, 9, 2, scan(-84, -64, -41));
        return m;
    }

    private static void unknown(WifiFingerprint.Result r) {
        assertNotNull(r);
        assertFalse(r.found);
        assertTrue(Double.isNaN(r.x) && Double.isNaN(r.y));
        assertEquals(0, r.matched);
        assertFalse(r.message.isEmpty());
        assertFalse(r.message.contains("ap-"));
    }

    @Test public void strongestMatchIsASavedSpotAndQueryStaysOutOfSurvey() {
        WalkStore m = floor();
        WifiFingerprint locator = new WifiFingerprint(m);
        assertEquals(3, locator.count());
        WifiFingerprint.Result result = locator.match(scan(-63, -45, -63));
        assertTrue(result.found);
        assertEquals(4, result.x, 0);
        assertEquals(2, result.y, 0);
        assertEquals(3, result.matched);
        assertFalse(result.message.contains("ap-"));
        assertEquals(9, m.sampleCount());
        unknown(locator.match(null));
        assertEquals(9, locator.match(scan(-83, -65, -40)).x, 0);
    }

    @Test public void excludeLinkReadingsAndCameraMaps() {
        WalkStore m = map();
        WalkStore camera = new WalkStore(new File("example.walk"), "Example", true, 1L);
        for (int i = 0; i < 3; i++) {
            for (int j = 1; j <= 3; j++) {
                var link = new WifiMonitor.Link(null, "sample", "02:00:00:00:00:0" + j, 2412, -54, 72);
                m.sample(i, 0, 0, link);
                camera.sample(i, 0, 0, link);
            }
        }
        assertEquals(9, m.sampleCount());
        assertEquals(9, camera.sampleCount());
        assertEquals(0, new WifiFingerprint(m).count());
        assertEquals(0, new WifiFingerprint(camera).count());
        unknown(new WifiFingerprint(null).match(scan(-43, -64, -80)));
    }

    @Test public void repeatedScansAndChannelChangesDoNotInventAdditionalSpotsOrRadios() {
        WalkStore m = map();
        for (int i = 0; i < 3; i++) {
            m.scan(i, 0, A, 2412, -45, 1L);
            m.scan(i, 0, A, 2437, -46, 1L);
            m.scan(i, 0, B, 5180, -55, 1L);
        }
        assertEquals(0, new WifiFingerprint(m).count());
        m.scan(0, -0.0, C, 2437, -60, 2L);
        add(m, -0.0, 0, scan(-44, -54, -61));
        add(m, 4, 0, scan(-70, -47, -38));
        WifiFingerprint locator = new WifiFingerprint(m);
        assertEquals(2, locator.count());
        unknown(locator.match(scan(-44, -54, -61)));
    }

    @Test public void mediansRejectOutliersAndUseOnlyTheMatchingFrequency() {
        WalkStore m = floor();
        add(m, 4, 2, scan(-65, -43, -63));
        add(m, 4, 2, scan(-100, -90, -100));
        for (int i = 0; i < 6; i++) m.scan(4, 2, A, 2437, -99, 2L);
        var now = scan(-65, -43, -63);
        now.add(radio(A, 2412, -64));
        now.add(radio(A, 2412, -20));
        var result = new WifiFingerprint(m).match(now);
        assertEquals(4, result.x, 0);
        assertEquals(3, result.matched);
    }

    @Test public void invalidAmbiguousOrUnrelatedRadiosCannotVote() {
        WifiFingerprint locator = new WifiFingerprint(floor());
        var now = scan(-65, -43, -63);
        now.add(radio(C, 2462, -63));
        unknown(locator.match(now));
        now.remove(2);
        unknown(locator.match(now)); // same BSSID, different channel
        now.addAll(Arrays.asList(null, radio(null, 2437, -63), radio("unhashed", 2437, -63),
            radio(C, 2437, 0), radio(C, 2437, -127), radio(C, 0, -63),
            radio(SurveyRow.apId("different", "charlie"), 2437, -63)));
        unknown(locator.match(now));
    }

    @Test public void requireTwoSeparatedComparableAlternatives() {
        WalkStore m = map();
        add(m, 0, 0, scan(-44, -65, -74));
        add(m, 1, 0, scan(-74, -46, -54));
        add(m, 1.5, 0, scan(-73, -55, -65));
        var now = scan(-44, -65, -74);
        unknown(new WifiFingerprint(m).match(now));
        add(m, 2, 0, scan(-73, -55, -65));
        assertTrue(new WifiFingerprint(m).match(now).found);
    }

    @Test public void rejectTiesSmallGapsAndDistantPatterns() {
        var now = scan(-65, -43, -63);
        WalkStore m = floor();
        unknown(new WifiFingerprint(m).match(scan(-24, -23, -22)));
        add(m, -4, 3, scan(-67, -45, -65));
        unknown(new WifiFingerprint(m).match(now));
        add(m, -8, 3, now);
        unknown(new WifiFingerprint(m).match(now));
    }

    @Test public void missingRadioIsNeverComparedAsZeroPower() {
        WalkStore m = floor();
        m.scan(4, 2, SurveyRow.apId("example", "extra"), 2412, -62, 1L);
        var now = scan(-65, -43, -63);
        // One very different shared radio rules out an otherwise perfect match.
        now.add(radio(SurveyRow.apId("example", "extra"), 2412, -39));
        unknown(new WifiFingerprint(m).match(now));
        now.remove(3);
        assertTrue(new WifiFingerprint(m).match(now).found);
    }
}
