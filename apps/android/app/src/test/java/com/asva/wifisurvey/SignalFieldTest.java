package com.asva.wifisurvey;

import static org.junit.Assert.*;
import com.asva.wifisurvey.SignalField.Sample;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

/** Synthetic local coordinates only. These tests do not establish RF accuracy. */
public class SignalFieldTest {
    private static Sample spot(double x, double y, int dbm) {
        return new Sample(x, y, 0, dbm);
    }

    private static SignalField field(Sample... samples) {
        return new SignalField(Arrays.asList(samples));
    }

    @Test public void keepsIndividualHeightsAndCollapsesPlanRepeatsByMedian() {
        SignalField f = field(spot(0, 0, -40), new Sample(0, 0, 1, -60),
            spot(0, 0, -70), spot(2, 0, -70), spot(2, 0, -60));
        assertEquals(2, f.spots.size());
        assertEquals(5, f.samples.size());
        assertEquals(1, f.samples.get(1).height, 0);
        assertEquals(-60, f.estimate(0, 0), 0);
        assertEquals(-65, f.estimate(2, 0), 0);
    }

    @Test public void estimatesOnlyInsideSurveyWithThreeLocalNeighbours() {
        SignalField f = field(spot(0, 0, -50), spot(2, 0, -60), spot(0, 2, -70));
        assertEquals(-60, f.estimate(1, 1), 0.001);
        assertEquals((-50 * 5 - 60 - 70) / 7.0, f.estimate(0.5, 0.5), 0.001);
        assertTrue(Double.isNaN(f.estimate(1.5, 1.5)));
        SignalField sparse = field(spot(0, 0, -60), spot(2, 0, -70), spot(0, 9, -45));
        assertTrue(Double.isNaN(sparse.estimate(0.5, 1)));
    }

    @Test public void blankAndLinearWalksDoNotInventDirectionOrShading() {
        assertFalse(field().hasArea());
        assertTrue(Double.isNaN(field().angle));
        SignalField f = field(spot(0, 0, -50), spot(1, 1, -55), spot(2, 2, -60),
            spot(3, 3, -65), spot(4, 4, -70));
        assertTrue(Double.isNaN(f.angle));
        assertFalse(f.hasArea());
        assertTrue(Double.isNaN(f.estimate(1.5, 1.5)));
    }

    @Test public void arrowPointsUpAndLeftFromLastPositionOnPlanarField() {
        List<Sample> walk = new ArrayList<>();
        for (int x = -2; x <= 2; x += 2) {
            for (int y = -2; y <= 2; y += 2) walk.add(spot(x, y, -65 - 4 * x + 3 * y));
        }
        walk.add(spot(0, 0, -65));
        SignalField f = new SignalField(walk);
        assertEquals(Math.atan2(3, -4), f.angle, 0.001);
        assertTrue(f.direction().contains("upper left"));
        walk.add(spot(-2, 2, -51));
        assertTrue(Double.isNaN(new SignalField(walk).angle));
    }

    @Test public void suppressesWeakNoisyOrUnsupportedTrends() {
        Sample last = spot(0, 0, -70);
        SignalField flat = field(spot(-1,-1,-69), spot(1,-1,-70), spot(1,1,-71), spot(-1,1,-69), last);
        SignalField noisy = field(spot(-1,-1,-40), spot(1,-1,-80), spot(1,1,-40), spot(-1,1,-80), last);
        SignalField isolated = field(spot(0,1,-70), spot(0,-1,-70), spot(0,2,-70), spot(4,0,-45), last);
        for (SignalField f : Arrays.asList(flat, noisy, isolated)) {
            assertTrue(Double.isNaN(f.angle));
            assertFalse(f.direction().isEmpty());
        }
    }

    @Test public void rejectsInvalidReadings() {
        assertThrows(IllegalArgumentException.class, () -> spot(0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> spot(Double.NaN, 0, -62));
        assertThrows(IllegalArgumentException.class, () -> new Sample(0, 0, Double.POSITIVE_INFINITY, -54));
    }
}
