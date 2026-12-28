package com.asva.wifisurvey;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Read the planes before releasing the corresponding Android Images. */
final class PersonPixels {
    private PersonPixels() { }

    static void copy(ByteBuffer source, int stride, int pixel, int w, int h,
                     byte[] output, int offset, int step) {
        ByteBuffer data = source.slice();
        for (int row = 0; row < h; row++) {
            int start = row * stride;
            if (step == 1 && pixel == 1) {
                data.position(start);
                data.get(output, offset, w);
                offset += w;
            } else {
                for (int x = 0; x < w; x++, offset += step) output[offset] = data.get(start + x * pixel);
            }
        }
    }

    static short[] depth(ByteBuffer source, int stride, int pixel, int w, int h) {
        ByteBuffer data = source.slice().order(ByteOrder.LITTLE_ENDIAN);
        short[] output = new short[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) output[y * w + x] = data.getShort(y * stride + x * pixel);
        }
        return output;
    }
}
