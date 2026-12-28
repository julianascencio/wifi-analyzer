package com.asva.wifisurvey;

import android.media.Image;
import com.google.ar.core.Anchor;
import com.google.ar.core.Camera;
import com.google.ar.core.CameraIntrinsics;
import com.google.ar.core.Frame;
import com.google.ar.core.PointCloud;
import com.google.ar.core.Pose;
import com.google.ar.core.Session;
import com.google.ar.core.TrackingState;
import com.google.ar.core.exceptions.NotYetAvailableException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.Locale;

/** Owned by the render thread until the preview is paused. One local origin per walk. */
final class RoomScan {
    private final CloudSampling grid = new CloudSampling();
    private final WalkStore store;
    private final boolean depth;
    private Anchor origin;
    Pose lastPose;
    private long previousFrame, previousDepth;

    RoomScan(WalkStore store, boolean depth) {
        this.store = store;
        this.depth = depth;
    }

    String observe(Session session, Frame frame, WifiMonitor.Link link) {
        long time = frame.getTimestamp();
        if (time == 0 || time - previousFrame < 200_000_000L) return null;
        previousFrame = time;
        lastPose = null;
        Camera camera = frame.getCamera();
        if (camera.getTrackingState() != TrackingState.TRACKING) {
            return switch (camera.getTrackingFailureReason()) {
                case INSUFFICIENT_LIGHT -> "Tracking paused. Find brighter light.";
                case EXCESSIVE_MOTION -> "Tracking paused. Slow down and hold steady.";
                case CAMERA_UNAVAILABLE -> "Camera unavailable. Close other camera apps.";
                default -> "Move slowly sideways near a textured surface to establish tracking.";
            };
        }
        // Keep gravity aligned. The anchor follows ARCore's evolving world coordinate frame.
        if (origin == null) origin = session.createAnchor(camera.getPose().extractTranslation());
        if (origin.getTrackingState() != TrackingState.TRACKING) {
            return "Tracking paused. Return to the last area you scanned.";
        }
        Pose local = origin.getPose().inverse();
        Pose pose = local.compose(camera.getPose());
        lastPose = pose;
        float x = pose.tx(), y = -pose.tz(), height = pose.ty();
        boolean valid = WalkStore.valid(link);
        if (valid && store.sampleCount() < WalkStore.MAX_SAMPLES
                && grid.sampleAt(x, y, time / 1_000_000L, link.apId, link.frequencyMhz)) {
            store.sample(x, y, height, link);
        }
        if (store.depthCount() < WalkStore.MAX_CLOUD) {
            if (depth) collectDepth(frame, camera, pose);
            else collectFeatures(frame, local, pose);
        }
        String wifi = valid ? link.rssiDbm + " dBm · AP " + link.apId.substring(3, 9) + " · " + link.frequencyMhz + " MHz"
            : "No Wi-Fi sample. Check connection and Location.";
        if (store.sampleCount() >= WalkStore.MAX_SAMPLES) wifi = "Wi-Fi sample limit reached. Finish this walk.";
        if (store.depthCount() >= WalkStore.MAX_CLOUD) return "3D point limit reached. Finish this walk.\n" + wifi;
        return String.format(Locale.ROOT, "%s · X %.1f m   Y %.1f m\n%s",
            depth ? "Camera depth" : "Camera features", x, y, wifi);
    }

    private void collectDepth(Frame frame, Camera camera, Pose pose) {
        try (Image image = frame.acquireRawDepthImage16Bits();
             Image confidence = frame.acquireRawDepthConfidenceImage()) {
            if (image.getTimestamp() == previousDepth || image.getWidth() != confidence.getWidth()
                    || image.getHeight() != confidence.getHeight()) return;
            previousDepth = image.getTimestamp();
            CameraIntrinsics calibration = camera.getTextureIntrinsics();
            int[] size = calibration.getImageDimensions();
            float[] focal = calibration.getFocalLength(), center = calibration.getPrincipalPoint();
            Image.Plane z = image.getPlanes()[0], c = confidence.getPlanes()[0];
            ByteBuffer mm = z.getBuffer().order(ByteOrder.LITTLE_ENDIAN), quality = c.getBuffer();
            float[] sensor = new float[3], local = new float[3];
            int width = image.getWidth(), height = image.getHeight();
            int stride = Math.max(2, width / 48);
            for (int v = 0; v < height; v += stride) {
                for (int u = 0; u < width; u += stride) {
                    int value = mm.getShort(v * z.getRowStride() + u * z.getPixelStride()) & 0xffff;
                    int score = quality.get(v * c.getRowStride() + u * c.getPixelStride()) & 0xff;
                    if (CloudSampling.unproject(sensor, u, v, width, height, value, score, size, focal, center)) {
                        pose.transformPoint(sensor, 0, local, 0);
                        add(local);
                    }
                }
            }
        } catch (NotYetAvailableException pending) {
            // Missing depth is expected during warm-up and in scenes with little texture.
        }
    }

    private void collectFeatures(Frame frame, Pose local, Pose pose) {
        try (PointCloud cloud = frame.acquirePointCloud()) {
            FloatBuffer points = cloud.getPoints();
            float[] world = new float[3], p = new float[3];
            while (points.remaining() >= 4) {
                points.get(world);
                if (points.get() < .5f) continue;
                local.transformPoint(world, 0, p, 0);
                float dx = p[0] - pose.tx(), dy = p[1] - pose.ty(), dz = p[2] - pose.tz();
                if (dx * dx + dy * dy + dz * dz <= 36) add(p);
            }
        }
    }

    private void add(float[] p) {
        if (grid.addPoint(p[0], -p[2], p[1])) store.depth(p[0], -p[2], p[1]);
    }
}
