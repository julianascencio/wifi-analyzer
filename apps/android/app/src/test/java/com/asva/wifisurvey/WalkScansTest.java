package com.asva.wifisurvey;

import static org.junit.Assert.*;
import java.util.HashMap;
import java.util.Map;
import org.junit.Test;

public class WalkScansTest {
    // Synthetic observations. Timestamps are microseconds since boot, except wall time in ms.
    private static final String AP = "02:00:00:00:00:ab";
    private final Map<String, Long> seen = new HashMap<>();

    @Test public void rejectsOldFutureRedactedAndInvalidObservations() {
        FreshScan.Batch start = new FreshScan.Batch("demo", 20_000_000, 21_000_000, 50_000, seen);
        start.add(19_999_999, AP, 2412, -60);
        start.add(21_000_001, AP, 2412, -60);
        start.add(20_500_000, "02:00:00:00:00:00", 2412, -60);
        start.add(20_500_000, AP, 2412, -127);
        assertTrue(start.points().isEmpty());
        assertTrue(seen.isEmpty());
        FreshScan.Batch later = new FreshScan.Batch("demo", 20_000_000, 40_000_000, 69_000, seen);
        later.add(24_999_999, AP, 2412, -60);
        assertTrue(later.points().isEmpty());
    }

    @Test public void returnsNewestObservationPerRadioAndKeepsFrequenciesSeparate() {
        FreshScan.Batch batch = new FreshScan.Batch("demo", 1, 2_000_000, 10_000, seen);
        batch.add(1_000_000, AP, 2412, -45);
        batch.add(1_250_000, "02:00:00:00:00:AB", 2412, -70);
        batch.add(1_050_000, AP, 2412, -60);
        batch.add(1_100_000, AP, 5180, -50);
        assertEquals(2, batch.points().size());
        FreshScan.Point latest = batch.points().get(0);
        assertEquals(SurveyRow.apId("demo", AP), latest.ap);
        assertEquals(2412, latest.mhz);
        assertEquals(-70, latest.dbm);
        assertEquals(9_250, latest.time);
        assertEquals(5180, batch.points().get(1).mhz);
        assertFalse(seen.toString().contains(AP));
    }

    @Test public void ignoresReplaysAfterWallClockChangesButAllowsNewIdenticalSignal() {
        FreshScan.Batch first = new FreshScan.Batch("demo", 1, 2_000_000, 10_000, seen);
        first.add(1_000_000, AP, 2412, -45);
        FreshScan.Batch second = new FreshScan.Batch("demo", 1, 3_000_000, 2_000, seen);
        second.add(1_000_000, AP, 2412, -45);
        second.add(900_000, AP, 2412, -58);
        assertTrue(second.points().isEmpty());
        second.add(2_900_000, AP, 2412, -45);
        assertEquals(1, second.points().size());
        assertEquals(1_900, second.points().get(0).time);
        FreshScan.Batch later = new FreshScan.Batch("demo", 1, 18_000_000, 17_000, seen);
        later.add(2_900_000, AP, 2412, -45);
        assertTrue(later.points().isEmpty());
        assertTrue(seen.isEmpty());
    }
}
