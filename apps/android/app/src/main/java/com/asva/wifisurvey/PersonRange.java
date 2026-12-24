package com.asva.wifisurvey;

import java.util.Arrays;

/** One visible torso in one matched frame. No state persists across observations. */
final class PersonRange {
    private PersonRange() { }

    static final class Result {
        /** Camera metres, right, up and backwards respectively. */
        final float x, y, z;
        /** Median absolute deviation of the sampled optical depths in metres. */
        final float spread;

        private Result(float x, float y, float z, float spread) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.spread = spread;
        }
    }

    private static final int GRID = 5, SUPPORT = 19;
    private static final int[] OUTLINE = {0, 2, 6, 4};

    /**
     * Packed unsigned optical depths and normalized unrotated texture intrinsics.
     * Input UV pairs are left shoulder, right shoulder, left hip, right hip, with V down.
     * The caller validates pose visibility, coordinate transforms and frame freshness.
     * Returns null on insufficient support. A coherent background can still pass these gates.
     */
    static Result estimate(short[] mm, int width, int height, float[] torsoUv,
                           float fx, float fy, float cx, float cy) {
        if (mm == null || width <= 0 || height <= 0 || (long) width * height != mm.length
                || !Float.isFinite(fx) || !Float.isFinite(fy) || fx <= 0 || fy <= 0
                || !(cx >= 0 && cx <= 1 && cy >= 0 && cy <= 1) || !convex(torsoUv)) return null;

        // Stay in the central 60% along both axes. Multiple taps on one depth
        // texel provide only one observation, especially for a distant subject.
        int[] pixels = new int[GRID * GRID];
        float[] depths = new float[pixels.length];
        float[] core = new float[9];
        int n = 0, central = 0;
        for (int j = 0; j < GRID; j++) {
            for (int i = 0; i < GRID; i++) {
                float across = .2f + .15f * i, down = .2f + .15f * j;
                int col = (int) (sample(torsoUv, 0, across, down) * width);
                int row = (int) (sample(torsoUv, 1, across, down) * height);
                if (col < 0 || row < 0 || col >= width || row >= height) continue;
                int index = row * width + col;
                int value = mm[index] & 0xffff;
                if (value < 500 || value > 6000) continue;
                int prior = 0;
                while (prior < n && pixels[prior] != index) prior++;
                if (prior < n) continue;
                pixels[n] = index;
                depths[n++] = value / 1000f;
                if (i >= 1 && i <= 3 && j >= 1 && j <= 3) core[central++] = depths[n - 1];
            }
        }
        if (n < SUPPORT) return null;
        float d = median(depths, n);
        for (int i = 0; i < n; i++) depths[i] = Math.abs(depths[i] - d);
        float spread = median(depths, n);
        float tolerance = Math.min(.25f, Math.max(.12f, .07f * d));
        if (depths[SUPPORT - 1] > tolerance) return null;
        // The outer taps alone must not overrule a hole or occluder at the centre.
        int agree = 0;
        for (int i = 0; i < central; i++) if (Math.abs(core[i] - d) <= tolerance) agree++;
        if (agree < 5) return null;

        // Reject extreme projected dimensions, e.g. a nearby pose on a distant wall.
        // These broad screening limits never supply a missing distance.
        double shoulders = d * Math.hypot((torsoUv[0] - torsoUv[2]) / fx,
            (torsoUv[1] - torsoUv[3]) / fy);
        double length = d * Math.hypot((sample(torsoUv, 0, .5f, 0) - sample(torsoUv, 0, .5f, 1)) / fx,
            (sample(torsoUv, 1, .5f, 0) - sample(torsoUv, 1, .5f, 1)) / fy);
        if (shoulders < .08 || shoulders > .85 || length < .12 || length > .90) return null;
        float u = sample(torsoUv, 0, .5f, .5f), v = sample(torsoUv, 1, .5f, .5f);
        return new Result((u - cx) * d / fx, (cy - v) * d / fy, -d, spread);
    }

    private static float sample(float[] uv, int axis, float across, float down) {
        float top = uv[axis] * (1 - across) + uv[axis + 2] * across;
        float bottom = uv[axis + 4] * (1 - across) + uv[axis + 6] * across;
        return top * (1 - down) + bottom * down;
    }

    private static boolean convex(float[] uv) {
        if (uv == null || uv.length != 8) return false;
        for (float value : uv) if (!(value >= 0 && value <= 1)) return false;
        float winding = 0;
        for (int i = 0; i < 4; i++) {
            int a = OUTLINE[i], b = OUTLINE[(i + 1) % 4], c = OUTLINE[(i + 2) % 4];
            float cross = (uv[b] - uv[a]) * (uv[c + 1] - uv[b + 1])
                - (uv[b + 1] - uv[a + 1]) * (uv[c] - uv[b]);
            if (cross == 0 || cross * winding < 0) return false;
            winding = cross;
        }
        return true;
    }

    private static float median(float[] values, int n) {
        Arrays.sort(values, 0, n);
        return (values[(n - 1) / 2] + values[n / 2]) * .5f;
    }
}
