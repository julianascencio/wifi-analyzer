package com.asva.wifisurvey;

import java.util.HashSet;
import java.util.Set;

/** Pure local sampling rules. The camera, never received Wi-Fi power, supplies depth. */
final class CloudSampling {
    private static final float VOXEL = 0.12f;
    private final Set<Long> cells = new HashSet<>();
    private float lastX, lastY;
    private long lastTime;
    private String previousAp;
    private int previousMhz;

    // Intrinsics correspond to the unrotated camera texture at textureWidth x textureHeight.
    // The depth value is optical-axis distance in mm. ARCore's camera faces negative Z.
    static boolean unproject(float[] xyz, int col, int row, int width, int height,
            int millimeters, int confidence, int[] textureSize, float[] focal, float[] center) {
        if (millimeters < 250 || millimeters > 6000 || confidence < 128
                || width <= 0 || height <= 0 || focal[0] <= 0 || focal[1] <= 0) return false;
        float z = millimeters / 1000f;
        xyz[0] = ((col + .5f) * textureSize[0] / width - center[0]) * z / focal[0];
        xyz[1] = (center[1] - (row + .5f) * textureSize[1] / height) * z / focal[1];
        xyz[2] = -z;
        return true;
    }

    boolean addPoint(float x, float y, float height) {
        if (cells.size() >= 15000 || !Float.isFinite(x) || !Float.isFinite(y)
                || !Float.isFinite(height) || Math.max(Math.abs(x), Math.abs(y)) > 2000
                || Math.abs(height) > 2000) return false;
        return cells.add((key(x) << 42) | (key(y) << 21) | key(height));
    }

    private static long key(float v) { return ((long) Math.floor(v / VOXEL)) & 0x1fffffL; }

    /** At most one observation per second, after 0.75 m of travel or a radio change. */
    boolean sampleAt(float x, float y, long timeMs, String ap, int mhz) {
        if (ap == null || mhz <= 0 || !Float.isFinite(x) || !Float.isFinite(y)) return false;
        if (previousAp != null && (timeMs - lastTime < 1000 || (previousAp.equals(ap)
            && previousMhz == mhz && Math.hypot(x - lastX, y - lastY) < .75))) return false;
        lastTime = timeMs;
        previousAp = ap;
        previousMhz = mhz;
        lastX = x;
        lastY = y;
        return true;
    }
}
