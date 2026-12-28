package com.asva.wifisurvey;

import java.util.Arrays;

/** Geometry for one observation. All screen coordinates use a top-left origin. */
final class PersonFrame {
    static final int NOSE = 0, LS = 11, RS = 12, LH = 23, RH = 24;
    static final int[] TORSO = {LS, RS, LH, RH};
    static final int[] BONES = {11,12, 11,13, 13,15, 12,14, 14,16, 11,23, 12,24, 23,24,
        23,25, 25,27, 24,26, 26,28, 27,31, 28,32};
    static final long MAX_AGE_MS = 600;
    static final float[] IDENTITY = {0, 0, 1, 0, 0, 1};

    static final class Location {
        final float right, ahead;
        Location(float right, float ahead) { this.right = right; this.ahead = ahead; }
        float distance() { return (float) Math.hypot(right, ahead); }
    }

    /** The optical axis projected onto the horizontal plane. Works in landscape or portrait. */
    static Location horizontal(float x, float y, float z, float[] up) {
        float magnitude = (float) Math.hypot(up[0], up[1]);
        if (magnitude < .40f) return null;
        float right = (up[1] * x - up[0] * y) / magnitude;
        float ahead = (up[2] * (up[0] * x + up[1] * y) / magnitude) - z * magnitude;
        if (!Float.isFinite(right) || !Float.isFinite(ahead) || ahead <= 0) return null;
        return new Location(right, ahead);
    }

    /** Snapshot of the two affine transforms on the same AR frame as the CPU image. */
    static final class Projection {
        private final int degrees;
        private final float width, height;
        private final float[] screen, texture;
        Projection(int w, int h, int degrees, float[] screen, float[] texture) {
            this.degrees = degrees;
            width = degrees % 180 == 0 ? w : h;
            height = degrees % 180 == 0 ? h : w;
            this.screen = screen;
            this.texture = texture;
        }

        // Landmarks are in ML Kit's upright image. Undo rotation before applying ARCore transforms.
        void add(PersonFrame result, int joint, float x, float y, float likelihood) {
            if (joint < 0 || joint >= 33 || !(likelihood >= .65f)) return;
            float u = x / width, v = y / height;
            if (!inside(u, v)) return;
            float a = switch (degrees) { case 90 -> v; case 180 -> 1 - u; case 270 -> 1 - v; default -> u; };
            float b = switch (degrees) { case 90 -> 1 - u; case 180 -> 1 - v; case 270 -> u; default -> v; };
            float sx = map(screen, 0, a, b), sy = map(screen, 1, a, b);
            if (!inside(sx, sy)) return;
            result.body[2 * joint] = sx;
            result.body[2 * joint + 1] = sy;
            if (likelihood < .8f) return;
            for (int i = 0; i < TORSO.length; i++) {
                if (joint != TORSO[i]) continue;
                float tx = map(texture, 0, a, b), ty = map(texture, 1, a, b);
                if (!inside(tx, ty)) return;
                result.torso[2 * i] = tx;
                result.torso[2 * i + 1] = ty;
            }
        }
    }

    private static boolean inside(float u, float v) { return u >= 0 && u < 1 && v >= 0 && v < 1; }

    private static float map(float[] corners, int offset, float x, float y) {
        float origin = corners[offset];
        return origin + x * (corners[offset + 2] - origin) + y * (corners[offset + 4] - origin);
    }

    static final class Depth {
        final short[] mm;
        final int width, height;
        final float fx, fy, cx, cy;
        private final float[] view;
        Depth(short[] mm, int width, int height, float fx, float fy, float cx, float cy, float[] view) {
            this.mm = mm;
            this.width = width;
            this.height = height;
            this.fx = fx;
            this.fy = fy;
            this.cx = cx;
            this.cy = cy;
            this.view = view;
        }

        // Sparse points for the screen (x,y,depth) and overhead map (right,ahead).
        float[] points(float[] up) {
            int step = Math.max(1, Math.max(width, height) / 135);
            float[] pts = new float[5 * ((width + step - 1) / step) * ((height + step - 1) / step)];
            int used = 0;
            float horizontal = (float) Math.hypot(up[0], up[1]);
            for (int row = 0; row < height; row += step) {
                for (int col = 0; col < width; col += step) {
                    int d = mm[row * width + col] & 0xffff;
                    if (d < 250 || d > 8000) continue;
                    float a = (col + .5f) / width, b = (row + .5f) / height;
                    float u = map(view, 0, a, b), v = map(view, 1, a, b);
                    if (!inside(u, v)) continue;
                    float distance = .001f * d;
                    pts[used++] = u;
                    pts[used++] = v;
                    pts[used++] = distance;
                    float x = distance * (a - cx) / fx, y = distance * (cy - b) / fy;
                    if (horizontal >= .40f && Math.abs(x * up[0] + y * up[1] - distance * up[2]) < .65f) {
                        pts[used++] = (up[1] * x - up[0] * y) / horizontal;
                        pts[used++] = up[2] * (up[0] * x + up[1] * y) / horizontal + distance * horizontal;
                    } else {
                        pts[used++] = Float.NaN;
                        pts[used++] = Float.NaN;
                    }
                }
            }
            return Arrays.copyOf(pts, used);
        }
    }

    final long captured;
    final float[] body = new float[66];
    final float[] torso = new float[8];
    float[] points = new float[0];
    Location location;
    String hint;

    PersonFrame(long time) {
        captured = time;
        Arrays.fill(body, Float.NaN);
        Arrays.fill(torso, Float.NaN);
    }

    boolean has(int joint) { return Float.isFinite(body[2 * joint]); }
    boolean fresh(long now) { return now >= captured && now - captured < MAX_AGE_MS; }

    void resolve(Depth depth, float[] up, boolean depthSupported) {
        if (depth != null) points = depth.points(up);
        for (float v : torso) {
            if (!Float.isFinite(v)) {
                hint = "Keep one person in view, including shoulders and hips.";
                return;
            }
        }
        if (!depthSupported) { hint = "Pose only. Depth is unavailable on this phone."; return; }
        if (depth == null) { hint = "Waiting for depth. Move the phone slowly sideways."; return; }
        PersonRange.Result result = PersonRange.estimate(depth.mm, depth.width, depth.height, torso,
            depth.fx, depth.fy, depth.cx, depth.cy);
        if (result == null) { hint = "Unclear depth. Try better light or move a little closer."; return; }
        location = horizontal(result.x, result.y, result.z, up);
        hint = location == null ? "Point the phone forward and keep it level." : "Estimated position from the phone";
    }
}
