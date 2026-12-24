package com.asva.wifisurvey;

import static org.junit.Assert.*;
import java.util.Arrays;
import org.junit.Test;

/** Synthetic depth frames only. The tests exercise geometry, not model accuracy. */
public final class PersonRangeTest {
    private static final int W = 200, H = 160;
    private static final float[] UV = {.4f, .35f, .6f, .35f, .4f, .65f, .6f, .65f};
    private static final float EPS = .00001f;

    private static short[] frame(int mm) {
        short[] pixels = new short[W * H];
        Arrays.fill(pixels, (short) mm);
        return pixels;
    }

    private static PersonRange.Result estimate(short[] mm) {
        return PersonRange.estimate(mm, W, H, UV, 1, 1.25f, .42f, .6f);
    }

    @Test public void projectsOpticalDepthAndReportsMedianAbsoluteDeviation() {
        short[] mm = frame(5500);
        for (int y = 62; y < 98; y++) {
            for (int x = 86; x < 115; x++) {
                mm[y * W + x] = (short) (x < 91 ? 1960 : x < 97 ? 1980
                    : x < 103 ? 2000 : x < 109 ? 2020 : 2040);
            }
        }
        PersonRange.Result r = estimate(mm);
        assertNotNull(r);
        assertEquals(.16f, r.x, EPS);
        assertEquals(.16f, r.y, EPS);
        assertEquals(-2, r.z, EPS);
        assertEquals(.02f, r.spread, EPS);
    }

    @Test public void rotatedMirroredAndTaperedTorsosKeepTheirCameraCoordinates() {
        float[] sideways = {.65f, .35f, .65f, .65f, .35f, .4f, .35f, .6f};
        float[] flipped = {.65f, .65f, .65f, .35f, .35f, .6f, .35f, .4f};
        for (float[] pose : new float[][]{sideways, flipped}) {
            PersonRange.Result r = PersonRange.estimate(frame(1500), W, H, pose, 1, 1, .6f, .3f);
            assertNotNull(r);
            assertEquals(-.15f, r.x, EPS);
            assertEquals(-.3f, r.y, EPS);
            assertEquals(-1.5f, r.z, EPS);
        }
    }

    @Test public void toleratesMinorGapsButRejectsSplitDepthAndMissingData() {
        for (int mm : new int[]{0, 900, 3300, 65535}) {
            short[] split = frame(2000);
            for (int row = 0; row < H; row++) {
                Arrays.fill(split, row * W, row * W + 91, (short) mm);
            }
            assertEquals(-2, estimate(split).z, EPS);
            for (int row = 0; row < H; row++) {
                Arrays.fill(split, row * W, row * W + 97, (short) mm);
            }
            assertNull(estimate(split));
        }
    }

    @Test public void oneDepthPixelCannotCountAsManyMeasurements() {
        short[] tiny = new short[16];
        Arrays.fill(tiny, (short) 2000);
        assertNull(PersonRange.estimate(tiny, 4, 4, UV, 1, 1, .5f, .5f));
    }

    @Test public void outsideConsensusAloneCannotOverruleCentralOcclusion() {
        short[] frame = frame(2000);
        // Six central taps are occluded. Nineteen outer samples still agree.
        for (int y = 71; y <= 82; y++) Arrays.fill(frame, y * W + 92, y * W + 109, (short) 900);
        assertNull(estimate(frame));
    }

    @Test public void requiresConsistentVisibleLandmarksAndValidCalibration() {
        short[] mm = frame(2000);
        float[] crossed = {.4f, .35f, .6f, .35f, .6f, .65f, .4f, .65f};
        float[] cropped = UV.clone(), missing = UV.clone();
        cropped[4] = -.01f;
        missing[3] = Float.NaN;
        for (float[] pose : new float[][]{null, new float[4], new float[8], crossed, cropped, missing}) {
            assertNull(PersonRange.estimate(mm, W, H, pose, 1, 1, .5f, .5f));
        }
        assertNull(estimate(null));
        assertNull(PersonRange.estimate(mm, W, H - 1, UV, 1, 1, .5f, .5f));
        assertNull(PersonRange.estimate(mm, W, H, UV, 0, 1, .5f, .5f));
        assertNull(PersonRange.estimate(mm, W, H, UV, 1, Float.NaN, .5f, .5f));
        assertNull(PersonRange.estimate(mm, W, H, UV, 1, 1, .5f, Float.POSITIVE_INFINITY));
    }

    @Test public void rejectsOutOfRangeDepthAndImplausibleWallOrForegroundDimensions() {
        for (int mm : new int[]{0, 499, 6001, 65535}) {
            assertNull(PersonRange.estimate(frame(mm), W, H, UV, 2, 2, .5f, .5f));
        }
        assertNull(estimate(frame(5000)));
        assertNull(PersonRange.estimate(frame(1000), W, H, UV, 3, 3, .5f, .5f));
        assertNotNull(PersonRange.estimate(frame(6000), W, H, UV, 2, 2.5f, .5f, .5f));
    }
}
