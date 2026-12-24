package com.asva.wifisurvey;

import android.graphics.ImageFormat;
import android.media.Image;
import android.os.SystemClock;
import com.google.android.gms.tasks.Tasks;
import com.google.ar.core.Camera;
import com.google.ar.core.CameraIntrinsics;
import com.google.ar.core.Coordinates2d;
import com.google.ar.core.Frame;
import com.google.ar.core.TrackingState;
import com.google.ar.core.exceptions.NotYetAvailableException;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.pose.PoseDetection;
import com.google.mlkit.vision.pose.PoseDetector;
import com.google.mlkit.vision.pose.PoseLandmark;
import com.google.mlkit.vision.pose.defaults.PoseDetectorOptions;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** One inference at a time. All ARCore objects stay on the GL thread. */
final class PersonScan {
    interface Listener {
        void observation(PersonFrame result, int generation);
        void clear(String reason, int generation);
    }

    private final Listener listener;
    private final boolean depthSupported;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private PoseDetector detector;
    private volatile boolean busy;
    private volatile int generation;
    private long previousDepth = Long.MIN_VALUE, lastAttempt;
    private boolean tracking;
    private String previousReason;

    PersonScan(boolean depthSupported, Listener listener) {
        this.depthSupported = depthSupported;
        this.listener = listener;
    }

    boolean current(int token) { return generation == token; }

    void reset() {
        generation++;
        tracking = false;
        previousReason = null;
    }

    // Called after the GL thread is paused. Release the detector after any in-flight use.
    void close() {
        reset();
        worker.execute(() -> { if (detector != null) detector.close(); });
        worker.shutdown();
    }

    private void lost(String reason) {
        if (tracking) reset();
        if (!reason.equals(previousReason)) listener.clear(reason, generation);
        previousReason = reason;
    }

    void observe(Frame frame, int degrees) {
        Camera camera = frame.getCamera();
        if (frame.getTimestamp() == 0 || camera.getTrackingState() != TrackingState.TRACKING) {
            lost("Move slowly sideways in good light to establish tracking.");
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (busy || now - lastAttempt < 83) return;
        lastAttempt = now;
        try (Image image = frame.acquireCameraImage()) {
            int w = image.getWidth(), h = image.getHeight();
            if (image.getFormat() != ImageFormat.YUV_420_888 || (w | h) % 2 != 0) {
                lost("Unsupported camera image. Stop and use the demo.");
                return;
            }
            float[] corners = {0, 0, w, 0, 0, h};
            PersonFrame.Projection projection = new PersonFrame.Projection(w, h, degrees,
                transform(frame, Coordinates2d.IMAGE_PIXELS, corners, Coordinates2d.VIEW_NORMALIZED),
                transform(frame, Coordinates2d.IMAGE_PIXELS, corners, Coordinates2d.TEXTURE_NORMALIZED));
            float[] up = camera.getPose().inverse().rotateVector(new float[]{0, 1, 0});
            PersonFrame.Depth depth = depthSupported ? depth(frame, camera) : null;
            // Do not retain a camera Image or an AR frame across an asynchronous task.
            byte[] nv21 = new byte[w * h * 3 / 2];
            Image.Plane[] planes = image.getPlanes();
            for (int i = 0; i < 3; i++) {
                Image.Plane plane = planes[i];
                int scale = i == 0 ? 1 : 2;
                PersonPixels.copy(plane.getBuffer(), plane.getRowStride(), plane.getPixelStride(),
                    w / scale, h / scale, nv21, i == 0 ? 0 : w * h + (2 - i), scale);
            }
            int token = generation;
            tracking = true;
            previousReason = null;
            busy = true;
            worker.execute(() -> {
                try {
                    if (!current(token)) return;
                    if (detector == null) {
                        detector = PoseDetection.getClient(new PoseDetectorOptions.Builder()
                            .setDetectorMode(PoseDetectorOptions.STREAM_MODE).build());
                    }
                    InputImage input = InputImage.fromByteArray(nv21, w, h, degrees, InputImage.IMAGE_FORMAT_NV21);
                    var pose = Tasks.await(detector.process(input));
                    PersonFrame result = new PersonFrame(now);
                    if (!current(token)) return;
                    if (!result.fresh(SystemClock.elapsedRealtime())) {
                        listener.clear("Waiting for a fresh camera frame…", token);
                        return;
                    }
                    for (PoseLandmark point : pose.getAllPoseLandmarks()) {
                        projection.add(result, point.getLandmarkType(), point.getPosition().x,
                            point.getPosition().y, point.getInFrameLikelihood());
                    }
                    result.resolve(depth, up, depthSupported);
                    listener.observation(result, token);
                } catch (InterruptedException stopped) {
                    Thread.currentThread().interrupt();
                } catch (RuntimeException | ExecutionException | LinkageError error) {
                    listener.clear("Pose detection unavailable. Stop and try again.", token);
                } finally {
                    busy = false;
                }
            });
        } catch (NotYetAvailableException missing) {
            // Expected on startup. The independent UI timeout clears any stale position.
        }
    }

    private static float[] transform(Frame frame, Coordinates2d from, float[] corners, Coordinates2d to) {
        float[] output = new float[6];
        frame.transformCoordinates2d(from, corners, to, output);
        return output;
    }

    private PersonFrame.Depth depth(Frame frame, Camera camera) {
        try (Image image = frame.acquireDepthImage16Bits()) {
            // An earlier estimate can be returned under load. Never reuse it for another pose.
            if (image.getTimestamp() == previousDepth) return null;
            previousDepth = image.getTimestamp();
            int w = image.getWidth(), h = image.getHeight();
            Image.Plane p = image.getPlanes()[0];
            short[] values = PersonPixels.depth(p.getBuffer(), p.getRowStride(), p.getPixelStride(), w, h);
            CameraIntrinsics calibration = camera.getTextureIntrinsics();
            int[] size = calibration.getImageDimensions();
            float[] focal = calibration.getFocalLength(), center = calibration.getPrincipalPoint();
            return new PersonFrame.Depth(values, w, h, focal[0] / size[0], focal[1] / size[1],
                center[0] / size[0], center[1] / size[1], transform(frame, Coordinates2d.TEXTURE_NORMALIZED,
                    PersonFrame.IDENTITY, Coordinates2d.VIEW_NORMALIZED));
        } catch (NotYetAvailableException missing) {
            return null;
        }
    }
}
