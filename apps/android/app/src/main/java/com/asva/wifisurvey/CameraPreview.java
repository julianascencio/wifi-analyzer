package com.asva.wifisurvey;

import static android.opengl.GLES20.*;
import static android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES;

import com.google.ar.core.Coordinates2d;
import com.google.ar.core.Frame;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/** Draw the ARCore external camera texture directly. No image is copied to storage. */
final class CameraPreview {
    private final FloatBuffer quad = buffer(), uv = buffer();
    final int texture;
    private final int shader, vertex, tex;
    private boolean mapped;

    CameraPreview() {
        quad.put(new float[]{-1, -1, 1, -1, -1, 1, 1, 1}).rewind();
        int[] id = new int[1];
        glGenTextures(1, id, 0);
        texture = id[0];
        glBindTexture(GL_TEXTURE_EXTERNAL_OES, texture);
        glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        shader = glCreateProgram();
        attach(GL_VERTEX_SHADER, "attribute vec2 pos, tex; varying mediump vec2 uv;"
            + "void main(){ gl_Position = vec4(pos, 0., 1.); uv=tex; }");
        attach(GL_FRAGMENT_SHADER, "#extension GL_OES_EGL_image_external : require\n"
            + "precision mediump float; varying mediump vec2 uv; uniform samplerExternalOES camera_tex;"
            + "void main(){ gl_FragColor = texture2D(camera_tex, uv); }");
        glLinkProgram(shader);
        glGetProgramiv(shader, GL_LINK_STATUS, id, 0);
        if (id[0] == 0) throw new IllegalStateException("Camera texture unavailable");
        vertex = glGetAttribLocation(shader, "pos");
        tex = glGetAttribLocation(shader, "tex");
        glUseProgram(shader);
        glUniform1i(glGetUniformLocation(shader, "camera_tex"), 0);
    }

    private static FloatBuffer buffer() {
        return ByteBuffer.allocateDirect(8 * Float.BYTES).order(ByteOrder.nativeOrder()).asFloatBuffer();
    }

    private void attach(int type, String source) {
        int stage = glCreateShader(type);
        glShaderSource(stage, source);
        glCompileShader(stage);
        glAttachShader(shader, stage);
        glDeleteShader(stage);
    }

    void draw(Frame frame) {
        if (frame.getTimestamp() == 0) return;
        if (!mapped || frame.hasDisplayGeometryChanged()) {
            frame.transformCoordinates2d(Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES,
                quad, Coordinates2d.TEXTURE_NORMALIZED, uv);
            mapped = true;
        }
        glUseProgram(shader);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_EXTERNAL_OES, texture);
        glVertexAttribPointer(vertex, 2, GL_FLOAT, false, 0, quad);
        glVertexAttribPointer(tex, 2, GL_FLOAT, false, 0, uv);
        glEnableVertexAttribArray(vertex);
        glEnableVertexAttribArray(tex);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
        glDisableVertexAttribArray(vertex);
        glDisableVertexAttribArray(tex);
    }
}
