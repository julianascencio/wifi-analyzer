package com.asva.wifisurvey;

/** A deliberately synthetic eight-second loop. Uses the same depth and location gates as live mode. */
final class PersonDemo {
    static final int PERIOD = 8000;
    private static final int W = 128, H = 112;
    private final PersonFrame frame;
    private final float fx, fy;
    private final short[] mm = new short[W * H];

    static PersonFrame at(long time, float aspect) {
        return new PersonDemo(time, aspect).frame;
    }

    private PersonDemo(long time, float aspect) {
        frame = new PersonFrame(time);
        fy = Math.min(1.02f, .93f * aspect);
        fx = fy / aspect;
        float phase = (float) (2 * Math.PI * (time % PERIOD) / PERIOD);
        float shift = .78f * (float) Math.sin(phase);
        float z = 2.45f + .62f * (1 - (float) Math.cos(phase));
        float step = (float) Math.sin(phase * 7), lift = .03f * step * step;
        // A back wall, two sides and a floor, all in metres in front of a level camera.
        for (int v = 0; v < H; v++) {
            for (int u = 0; u < W; u++) {
                float dx = ((u + .5f) / W - .5f) / fx, dy = ((v + .5f) / H - .5f) / fy;
                float d = Math.min(5.1f, 2.05f / Math.abs(dx));
                if (dy > 0) d = Math.min(d, .94f / dy);
                if (dy < 0) d = Math.min(d, -1.65f / dy);
                mm[v * W + u] = (short) Math.round(1000 * d);
            }
        }
        joint(0, shift, .69f + lift, z);
        for (int i = 0; i < 2; i++) {
            int side = i == 0 ? 1 : -1;
            float foot = Math.max(0, step * side), swing = step * side;
            joint(11 + i, shift + side * .20f, .49f + lift, z);
            joint(13 + i, shift + side * (.29f + .035f * swing), .21f + lift, z + .08f * swing);
            joint(15 + i, shift + side * (.32f + .055f * swing), -.04f + .09f * swing, z + .18f * swing);
            joint(23 + i, shift + side * .14f, -.02f + lift, z);
            joint(25 + i, shift + side * .14f, -.44f + .055f * foot, z - .12f * swing);
            joint(27 + i, shift + side * .155f - step * .09f, -.86f + .12f * foot, z - .16f * swing);
            joint(31 + i, shift + side * .19f - step * .09f, -.93f + .12f * foot, z - .16f * swing - .13f);
        }
        // Project a stylized depth silhouette around the moving joints.
        paint(shift, .70f + lift, .128f, z);
        paint(shift, .56f + lift, .09f, z);
        for (int i = 0; i < PersonFrame.BONES.length; i += 2) {
            int a = 2 * PersonFrame.BONES[i], b = 2 * PersonFrame.BONES[i + 1];
            for (int k = 0; k <= 12; k++) {
                float t = k / 12f;
                paint((frame.body[a] * (1-t) + frame.body[b] * t - .5f) * z / fx,
                    (.5f - frame.body[a+1] * (1-t) - frame.body[b+1] * t) * z / fy,
                    a >= 46 ? .075f : .057f, z);
            }
        }
        for (int k = 0; k < 15; k++)
            paint(shift, .01f + lift + k * .031f, .174f + k * .002f, z);
        frame.resolve(new PersonFrame.Depth(mm, W, H, fx, fy, .5f, .5f, PersonFrame.IDENTITY),
            new float[]{0, 1, 0}, true);
    }

    private void joint(int id, float x, float y, float z) {
        float a = .5f + fx * x / z, b = .5f - fy * y / z;
        frame.body[2 * id] = a;
        frame.body[2 * id + 1] = b;
        for (int i = 0; i < 4; i++) {
            if (PersonFrame.TORSO[i] == id) {
                frame.torso[2 * i] = a;
                frame.torso[2 * i + 1] = b;
            }
        }
    }

    private void paint(float x, float y, float radius, float z) {
        if (!Float.isFinite(x) || !Float.isFinite(y)) return;
        float u = (.5f + fx * x / z) * W, v = (.5f - fy * y / z) * H;
        float rx = radius * fx / z * W, ry = radius * fy / z * H;
        for (int j = Math.max(0, (int) (v - ry)); j <= v + ry && j < H; j++) {
            for (int i = Math.max(0, (int) (u - rx)); i <= u + rx && i < W; i++) {
                float a = (i - u) / rx, b = (j - v) / ry;
                if (a * a + b * b <= 1) mm[j * W + i] = (short) Math.round(z * 1000);
            }
        }
    }
}
