package com.asva.wifisurvey;

import static org.junit.Assert.*;
import java.nio.ByteBuffer;
import org.junit.Test;

public class PersonFrameTest {
    private static final float[] ID = PersonFrame.IDENTITY;

    @Test public void allRotationsReturnTheSamePhysicalPixel() {
        // Original (160,96) in a 640 x 480 sensor. ML Kit receives a rotated image.
        int[][] cases = {{0,160,96}, {90,384,160}, {180,480,384}, {270,96,480}};
        for (int[] row : cases) {
            var p = new PersonFrame.Projection(640, 480, row[0],
                new float[]{1, 0, 1, 1, 0, 0}, new float[]{.1f, 0, .9f, 0, .1f, 1});
            PersonFrame result = new PersonFrame(0);
            p.add(result, 11, row[1], row[2], .99f);
            assertEquals(.80, result.body[22], .0001);
            assertEquals(.25, result.body[23], .0001);
            assertEquals(.30, result.torso[0], .0001);
            assertEquals(.20, result.torso[1], .0001);
        }
    }

    @Test public void rejectWeakPartialOrCroppedPoseAndNeverUsePoseZAsDepth() {
        var p = new PersonFrame.Projection(100, 100, 0, new float[]{-.5f,0,1.5f,0,-.5f,1}, ID);
        PersonFrame result = new PersonFrame(123);
        p.add(result, 11, 40, 35, .72f);
        p.add(result, 12, 85, 35, .99f);
        p.add(result, 23, 45, 70, .2f);
        p.add(result, 24, 55, 70, Float.NaN);
        assertTrue(result.has(11));
        assertTrue(Float.isNaN(result.torso[0]));
        assertFalse(result.has(12));
        assertFalse(result.has(23));
        assertFalse(result.has(24));
        result.resolve(null, new float[]{0,1,0}, true);
        assertNull(result.location);
        result = new PersonFrame(123);
        for (int i : PersonFrame.TORSO) p.add(result, i, 50, 50, 1);
        result.resolve(null, new float[]{0,1,0}, false);
        assertNull(result.location);
        assertTrue(result.hint.contains("Pose only"));
    }

    @Test public void topViewProjectsToGravityPlaneEvenInPortrait() {
        var a = PersonFrame.horizontal(1, .2f, -3, new float[]{0,1,0});
        var b = PersonFrame.horizontal(.2f, -1, -3, new float[]{1,0,0});
        assertEquals(1, a.right, .0001);
        assertEquals(3, a.ahead, .0001);
        assertEquals(a.distance(), b.distance(), .0001);
        assertEquals(a.right, b.right, .0001);
        var c = PersonFrame.horizontal(-.5f, .6f, -2, new float[]{0,.8f,.6f});
        assertEquals(1.96, c.ahead, .0001);
        assertEquals(-.5, c.right, .0001);
        assertNull(PersonFrame.horizontal(2, 1, -3, new float[]{0,0,1}));
        assertNull(PersonFrame.horizontal(2, 1, 3, new float[]{0,1,0}));
    }

    @Test public void rejectStaleAndFutureDisplayFrames() {
        PersonFrame result = new PersonFrame(3000);
        assertFalse(result.fresh(2999));
        assertTrue(result.fresh(3000));
        assertTrue(result.fresh(3599));
        assertFalse(result.fresh(3600));
    }

    @Test public void stridedChromaAndDepthRespectBufferOffsetsAndPadding() {
        var bytes = ByteBuffer.wrap(new byte[]{0,1,2,3,4,0,0,5,6,7,8});
        byte[] output = new byte[8];
        bytes.position(1);
        PersonPixels.copy(bytes, 6, 2, 2, 2, output, 0, 2);
        bytes.position(2);
        PersonPixels.copy(bytes, 6, 2, 2, 2, output, 1, 2);
        assertArrayEquals(new byte[]{1,2,3,4,5,6,7,8}, output);
        bytes.position(1);
        assertArrayEquals(new short[]{513,1027,1541,2055}, PersonPixels.depth(bytes,6,2,2,2));
        PersonPixels.copy(bytes, 6, 1, 4, 2, output, 0, 1);
        assertArrayEquals(new byte[]{1,2,3,4,5,6,7,8}, output);
    }

    @Test public void syntheticLoopReachesBothSidesAtKnownMetricDistances() {
        for (float aspect : new float[]{.64f, 1, 1.6f, 2.4f}) {
            for (int t = 0; t <= PersonDemo.PERIOD; t += 250) {
                PersonFrame demo = PersonDemo.at(t, aspect);
                assertNotNull(demo.location);
                double phase = t * Math.PI / 4000;
                assertEquals(.78 * Math.sin(phase), demo.location.right, .002);
                assertEquals(2.45 + .62 * (1 - Math.cos(phase)), demo.location.ahead, .002);
                assertTrue(demo.points.length > 1000);
            }
        }
    }
}
