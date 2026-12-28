package com.asva.wifisurvey;

import static org.junit.Assert.*;
import org.junit.Test;

public final class CloudSamplingTest {
    @Test public void cameraProjectionUsesTextureAspectRatioAndUpAxis() {
        float[] p = new float[3];
        int[] dimensions = {1200, 900};
        float[] center = {600, 450}, focal = {600, 600};
        assertTrue(CloudSampling.unproject(p, 100, 50, 201, 101, 2000, 255, dimensions, focal, center));
        assertArrayEquals(new float[]{0, 0, -2}, p, .00001f);
        assertTrue(CloudSampling.unproject(p, 2, 0, 4, 3, 2000, 128, dimensions, focal, center));
        assertArrayEquals(new float[]{.5f, 1, -2}, p, .00001f);
        assertFalse(CloudSampling.unproject(p, 2, 0, 4, 3, 2000, 127, dimensions, focal, center));
        assertFalse(CloudSampling.unproject(p, 2, 0, 4, 3, 0, 255, dimensions, focal, center));
        assertFalse(CloudSampling.unproject(p, 2, 0, 4, 3, 6001, 255, dimensions, focal, center));
    }

    @Test public void densityAndCapacityAreBounded() {
        CloudSampling grid = new CloudSampling();
        assertTrue(grid.addPoint(.01f, 0, 0));
        assertFalse(grid.addPoint(.05f, 0, 0));
        assertTrue(grid.addPoint(-.01f, 0, 0));
        assertTrue(grid.addPoint(-.01f, 0, .13f));
        assertFalse(grid.addPoint(Float.NaN, 0, 0));
        for (int i = 3; i < 15000; i++) assertTrue(grid.addPoint(i % 200, i / 200, 1));
        assertFalse(grid.addPoint(0, 0, 5));
    }

    @Test public void walkingOrRoamingGatesRadioReadings() {
        CloudSampling grid = new CloudSampling();
        assertFalse(grid.sampleAt(0, 0, 0, null, 0));
        assertTrue(grid.sampleAt(0, 0, 0, "A", 5180));
        assertFalse(grid.sampleAt(2, 0, 500, "A", 5180));
        assertFalse(grid.sampleAt(.2f, .1f, 1000, "A", 5180));
        assertTrue(grid.sampleAt(.75f, 0, 1100, "A", 5180));
        assertTrue(grid.sampleAt(.75f, 0, 2100, "B", 5180));
        assertTrue(grid.sampleAt(.75f, 0, 3100, "B", 2412));
    }
}
