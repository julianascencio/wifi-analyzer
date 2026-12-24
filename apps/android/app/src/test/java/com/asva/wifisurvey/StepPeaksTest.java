package com.asva.wifisurvey;

import static org.junit.Assert.*;
import org.junit.Test;

public final class StepPeaksTest {
    @Test public void requiresARearmAndSpacingBetweenPeaks() {
        StepPeaks detector = new StepPeaks();
        assertFalse(detector.observe(0, 0, 0, 9.8f));
        assertTrue(detector.observe(50, 0, 0, 12));
        assertFalse(detector.observe(75, 0, 0, 13));
        assertFalse(detector.observe(100, 8, 0, 0));
        assertFalse(detector.observe(150, 12, 0, 0));
        assertFalse(detector.observe(305, 8, 0, 0));
        assertTrue(detector.observe(400, 12, 0, 0));
    }

    @Test public void ignoresRotationNoiseBadEventsAndSensorRestart() {
        StepPeaks detector = new StepPeaks();
        assertFalse(detector.observe(0, 9.8f, 0, 0));
        assertFalse(detector.observe(100, 0, 0, 9.9f));
        assertFalse(detector.observe(200, 0, 9.7f, 0));
        assertFalse(detector.observe(190, 0, 15, 0));
        assertFalse(detector.observe(250, Float.NaN, 0, 0));
        assertFalse(detector.observe(900, 0, 16, 0));
    }
}
