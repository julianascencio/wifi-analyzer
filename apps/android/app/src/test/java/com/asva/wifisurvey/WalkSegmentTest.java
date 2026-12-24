package com.asva.wifisurvey;

import static org.junit.Assert.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

public class WalkSegmentTest {
    private static final String AP = SurveyRow.apId("example", "02:00:00:00:00:ab");
    private static final String OTHER = SurveyRow.apId("example", "other");

    private static WifiMonitor.Link link(int mhz, int dbm) {
        return new WifiMonitor.Link(null, "example", "02:00:00:00:00:ab", mhz, dbm, 100);
    }

    @Test public void capturesChangesAndReconnectionsWithoutRepeatingCachedPower() {
        WalkSegment leg = new WalkSegment(1, 2, 1000);
        leg.link(link(2412, -60), 999, 9999);
        leg.link(link(2412, -60), 1000, 10000);
        leg.link(link(2412, -60), 1100, 10100);
        leg.link(new WifiMonitor.Link(null, "example", "02:00:00:00:00:ab", 2412, -60, 200),
            1200, 10200);
        leg.link(link(2412, -127), 1300, 10300);
        leg.link(link(2412, -60), 1400, 10400);
        assertEquals(1, leg.size());
        leg.link(link(2412, -58), 1500, 10500);
        leg.link(link(5180, -58), 1600, 10600);
        leg.link(new WifiMonitor.Link(null, "example", "02:00:00:00:00:cd", 5180, -58, 100),
            1700, 10700);
        leg.link(link(5180, -58), 1800, 10800);
        leg.link(null, 1900, 10900);
        leg.link(link(5180, -58), 2000, 11000);
        List<WalkSegment.Placed> rows = leg.place(5, -4, 2000);
        assertEquals(6, rows.size());
        assertEquals(AP, rows.get(0).ap);
        assertFalse(rows.get(0).nearby);
        assertEquals(10000, rows.get(0).time);
        assertEquals(1, rows.get(0).x, 0);
        assertEquals(-58, rows.get(1).dbm);
        assertEquals(5180, rows.get(2).mhz);
        assertNotEquals(AP, rows.get(3).ap);
        assertEquals(-4, rows.get(5).y, 0);
    }

    @Test public void delayedScansUseEachMeasurementTimeAndKeepAcquisitionTypesSeparate() {
        WalkSegment leg = new WalkSegment(-2, 3, 1000);
        leg.link(link(2412, -60), 1500, 10500);
        List<FreshScan.Point> results = Arrays.asList(
            new FreshScan.Point(AP, 2412, -60, 10750),
            new FreshScan.Point(AP, 2412, -60, 10500),
            new FreshScan.Point(OTHER, 5180, -70, 10500),
            new FreshScan.Point(AP, 2412, -61, 10250));
        leg.scan(results, 1800, 10800);
        leg.scan(results, 1900, 10900);
        List<WalkSegment.Placed> rows = leg.place(6, -1, 2000);
        assertEquals(5, rows.size());
        assertEquals(10250, rows.get(0).time);
        assertTrue(rows.get(0).nearby);
        assertEquals(0, rows.get(0).x, 0);
        assertEquals(2, rows.get(0).y, 0);
        assertFalse(rows.get(1).nearby);
        assertTrue(rows.get(2).nearby);
        assertEquals(OTHER, rows.get(3).ap);
        assertEquals(4, rows.get(4).x, 0);
        assertEquals(10750, rows.get(4).time);
    }

    @Test public void sameTimeKeepsDistinctChannelsAndExactFinalAnchor() {
        WalkSegment leg = new WalkSegment(-4.3, 5.2, 1000);
        leg.scan(Arrays.asList(new FreshScan.Point(AP, 2412, -48, 10100),
            new FreshScan.Point(AP, 5180, -53, 10100),
            new FreshScan.Point(AP, 5180, -53, 10100)), 1100, 10100);
        List<WalkSegment.Placed> rows = leg.place(0.1, -0.3, 1100);
        assertEquals(2, rows.size());
        assertEquals(0.1, rows.get(0).x, 0);
        assertEquals(-0.3, rows.get(1).y, 0);
    }

    @Test public void rejectsOldFuturePreStartAndInvalidScans() {
        WalkSegment leg = new WalkSegment(0, 0, 1000);
        leg.scan(Arrays.asList(new FreshScan.Point(AP, 2412, -41, 9999)), 1100, 10100);
        leg.scan(Arrays.asList(null,
            new FreshScan.Point(null, 2412, -41, 30000),
            new FreshScan.Point("unhashed", 2412, -41, 30000),
            new FreshScan.Point(AP, 9000, -41, 30000),
            new FreshScan.Point(AP, 2412, -127, 30000),
            new FreshScan.Point(AP, 2412, 0, 30000),
            new FreshScan.Point(AP, 2412, -41, 30001),
            new FreshScan.Point(AP, 2412, -41, 14999),
            new FreshScan.Point(AP, 2412, -41, 15000)), 21000, 30000);
        assertEquals(1, leg.size());
        assertEquals(15000, leg.place(0, 8, 21000).get(0).time);
    }

    @Test public void equalStridesHoldLocationThroughPauses() {
        WalkSegment leg = new WalkSegment(2, 0, 1000);
        leg.step(999);
        leg.step(1000);
        leg.step(2000);
        leg.step(2000);
        leg.step(1900);
        leg.step(8000);
        leg.step(9000);
        assertEquals(3, leg.steps());
        assertTrue(leg.usesSteps(11000));
        leg.link(link(2412, -60), 1500, 11500);
        leg.link(link(2412, -61), 2000, 12000);
        leg.link(link(2412, -62), 9900, 19900);
        leg.scan(Arrays.asList(new FreshScan.Point(AP, 2412, -56, 17999)), 10000, 20000);
        List<WalkSegment.Placed> rows = leg.place(8, 9, 11000);
        assertEquals(2, rows.get(0).x, 0);
        assertEquals(4, rows.get(1).x, 0);
        assertTrue(rows.get(2).bySteps);
        assertEquals(4, rows.get(2).x, 0);
        assertEquals(3, rows.get(2).y, 0);
        assertEquals(9, rows.get(3).y, 0);
    }

    @Test public void incompleteStepsUseElapsedTimeEvenIfWallClockMovesBackwards() {
        WalkSegment leg = new WalkSegment(0, 4, 1000);
        leg.step(1100);
        leg.step(1600);
        leg.link(link(2412, -60), 1250, 10000);
        leg.link(link(2412, -61), 1750, 9900);
        leg.link(link(2412, -58), 2001, 10001);
        List<WalkSegment.Placed> rows = leg.place(10, -2, 2000);
        assertEquals(2, rows.size());
        assertFalse(rows.get(0).bySteps);
        assertEquals(2.5, rows.get(0).x, 0);
        assertEquals(-0.5, rows.get(1).y, 0);
        assertEquals(9900, rows.get(1).time);
        assertEquals(3, leg.size());
    }

    @Test public void noSyntheticReadingsOrInvalidLocations() {
        WalkSegment leg = new WalkSegment(0, 0, 1000);
        assertTrue(leg.place(5, 5, 2000).isEmpty());
        leg.link(link(2412, -60), 1000, 10000);
        assertTrue(leg.place(0, 0, 1000).isEmpty());
        assertTrue(leg.place(Double.NaN, 0, 2000).isEmpty());
        assertTrue(leg.place(0, 10001, 2000).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> new WalkSegment(Double.NaN, 0, 0));
    }

    @Test public void boundsBothScanAndStepBuffersAndAvoidsUsingTruncatedSteps() {
        WalkSegment leg = new WalkSegment(0, 0, 0);
        List<FreshScan.Point> batch = new ArrayList<>();
        for (int i = 1; i <= WalkStore.MAX_SAMPLES + 1; i++) {
            batch.add(new FreshScan.Point(AP, 2412, -60, i));
            leg.step(i * 500L);
        }
        leg.scan(batch, 5000, 5000);
        assertTrue(leg.full());
        leg.link(link(2412, -60), 6000, 6000);
        assertEquals(WalkStore.MAX_SAMPLES, leg.size());
        assertEquals(WalkStore.MAX_SAMPLES, leg.steps());
        assertFalse(leg.usesSteps(1_000_000));
    }

    @Test public void pendingMeasurementsShareRemainingMapCapacity() {
        assertTrue(new WalkSegment(0, 0, 0, 0).full());
        WalkSegment leg = new WalkSegment(0, 0, 1000, 2);
        leg.link(link(2412, -60), 1000, 10000);
        assertFalse(leg.full());
        leg.scan(Arrays.asList(new FreshScan.Point(AP, 2412, -56, 11000),
            new FreshScan.Point(OTHER, 5180, -70, 11000)), 2000, 11000);
        assertTrue(leg.full());
        assertEquals(2, leg.place(0, 5, 2500).size());
    }
}
