package com.asva.wifisurvey;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.os.Bundle;
import android.text.Html;
import android.text.method.LinkMovementMethod;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import com.google.ar.core.ArCoreApk;
import com.google.ar.core.Config;
import com.google.ar.core.Frame;
import com.google.ar.core.Session;
import com.google.ar.core.exceptions.CameraNotAvailableException;
import com.google.ar.core.exceptions.UnavailableException;
import java.io.IOException;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/** Optional on-device spatial scan. Only point coordinates and Wi-Fi observations are saved. */
public final class DepthActivity extends Activity implements GLSurfaceView.Renderer {
    private static final int REQUEST_CAMERA = 41;
    private static final String CAMERA = Manifest.permission.CAMERA;
    private FrameLayout content;
    private TextView status, counts;
    private Button start, save, cancel;
    private WifiMonitor radio;
    private volatile WifiMonitor.Link link;
    private GLSurfaceView surface;
    private Session session;
    private RoomScan scan;
    private WalkInset inset;
    private WalkStore store;
    private CameraPreview preview;
    private boolean installRequested, requested, resumed, saving, failed;
    private volatile boolean active;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        radio = new WifiMonitor(this, getSharedPreferences("path-v1", MODE_PRIVATE)
            .getString("salt", ""), () -> link = radio.current());
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(0xff102d43);
        page.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        counts = paragraph("Room scan", 18, 0xff79ecc8);
        counts.setTypeface(Typeface.DEFAULT_BOLD);
        page.addView(counts);
        content = new FrameLayout(this);
        page.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        ScrollView intro = new ScrollView(this);
        intro.setBackgroundColor(0xfff3f6f8);
        TextView details = paragraph("", 16, 0xff102d43);
        details.setText(Html.fromHtml("<b>Walk one room at a time</b><p>Point the camera at textured surfaces. "
            + "Walk in a broad loop, moving slowly and keeping your path clear. Avoid filming people.</p>"
            + "<p>The camera estimates 3D points and your path. Wi-Fi adds signal readings along it. "
            + "The white arrow follows the camera. Grey dots show surfaces. Coloured dots show the current "
            + "radio, from red (weak) to green (strong). Gaps and drift are possible.</p>"
            + "<p>Use precise location and enable system Location for Wi-Fi details. "
            + "The app saves coordinates and signal data locally when you finish. It saves no photos.</p>"
            + "<p>Camera tracking uses <a href=\"https://play.google.com/store/apps/details?id=com.google.ar.core\">"
            + "Google Play Services for AR (ARCore)</a>, provided by Google under the "
            + "<a href=\"https://policies.google.com/privacy\">Google Privacy Policy</a>. "
            + "<a href=\"https://support.google.com/ar?p=how-google-play-services-for-ar-handles-your-data\">"
            + "How Google handles data</a></p>", Html.FROM_HTML_MODE_COMPACT));
        details.setMovementMethod(LinkMovementMethod.getInstance());
        details.setLinkTextColor(0xff006c5a);
        intro.addView(details);
        content.addView(intro);
        status = paragraph("Scan only spaces you have permission to map.", 15, 0xffffffff);
        page.addView(status);
        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.CENTER);
        page.addView(actions);
        cancel = button(actions, "Cancel", v -> {
            if (store == null || !save.isEnabled()) { finish(); return; }
            pauseWalk();
            requested = false;
            new AlertDialog.Builder(this).setTitle("Discard this walk?")
                .setMessage("The current scan has not been saved.")
                .setNegativeButton("Keep scan", (dialog, which) -> continueWalk())
                .setPositiveButton("Discard", (dialog, which) -> finish())
                .setOnCancelListener(dialog -> continueWalk()).show();
        });
        start = button(actions, "Start walk", v -> requestStart());
        save = button(actions, "Save map", v -> saveMap());
        save.setEnabled(false);
        save.setVisibility(View.GONE);
        setContentView(page);
    }

    private Button button(LinearLayout parent, String label, View.OnClickListener tap) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setOnClickListener(tap);
        parent.addView(b, new LinearLayout.LayoutParams(0, -2, 1));
        return b;
    }

    private TextView paragraph(String label, int size, int color) {
        TextView text = new TextView(this);
        int p = Math.round(14 * getResources().getDisplayMetrics().density);
        text.setPadding(p, p, p, p);
        text.setText(label);
        text.setTextColor(color);
        text.setTextSize(size);
        text.setLineSpacing(0, 1.1f);
        return text;
    }

    private void requestStart() {
        start.setEnabled(false);
        requested = true;
        if (checkSelfPermission(CAMERA) != PackageManager.PERMISSION_GRANTED ||
                checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{CAMERA, Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.ACCESS_FINE_LOCATION}, REQUEST_CAMERA);
        } else resumeWalk();
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(code, permissions, grants);
        if (code != REQUEST_CAMERA) return;
        if (checkSelfPermission(CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requested = false;
            start.setEnabled(true);
            showStatus("Camera permission is needed for spatial tracking. Enable it in Settings or use the manual map.");
        } else if (resumed) resumeWalk();
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (requested) resumeWalk();
    }

    private void resumeWalk() {
        if (active || !resumed || saving || failed || !requested) return;
        if (checkSelfPermission(CAMERA) != PackageManager.PERMISSION_GRANTED) return;
        try {
            if (session == null) {
                ArCoreApk ar = ArCoreApk.getInstance();
                if (ar.checkAvailability(this) == ArCoreApk.Availability.UNSUPPORTED_DEVICE_NOT_CAPABLE) {
                    fail("This phone does not support ARCore. Use manual mapping instead.");
                    return;
                }
                if (ar.requestInstall(this, !installRequested) == ArCoreApk.InstallStatus.INSTALL_REQUESTED) {
                    installRequested = true;
                    return;
                }
                session = new Session(this);
                Config config = session.getConfig();
                boolean raw = session.isDepthModeSupported(Config.DepthMode.RAW_DEPTH_ONLY);
                if (raw) config.setDepthMode(Config.DepthMode.RAW_DEPTH_ONLY);
                config.setPlaneFindingMode(Config.PlaneFindingMode.DISABLED);
                session.configure(config);
                store = WalkStore.begin(this, getIntent().getStringExtra("label"));
                scan = new RoomScan(store, raw);
            }
            session.resume();
            active = true;
            radio.start();
            showStatus("Move slowly sideways to start tracking.");
            if (surface == null) {
                start.setVisibility(View.GONE);
                save.setVisibility(View.VISIBLE);
                save.setEnabled(false);
                surface = new GLSurfaceView(this);
                surface.setEGLContextClientVersion(2);
                surface.setRenderer(this);
                content.removeAllViews();
                content.addView(surface);
                inset = new WalkInset(this);
                float d = getResources().getDisplayMetrics().density;
                FrameLayout.LayoutParams overlay = new FrameLayout.LayoutParams(
                    Math.round(132 * d), Math.round(153 * d), Gravity.END | Gravity.BOTTOM);
                overlay.setMarginEnd(Math.round(12 * d));
                overlay.bottomMargin = Math.round(12 * d);
                inset.setVisibility(View.INVISIBLE);
                content.addView(inset, overlay);
            }
            surface.setKeepScreenOn(true);
            surface.onResume();
        } catch (UnavailableException | CameraNotAvailableException | RuntimeException | LinkageError error) {
            fail("Camera tracking unavailable. Check camera access and Google Play Services for AR, or use manual mapping.");
        }
    }

    private void pauseWalk() {
        if (!active) return;
        active = false;
        if (surface != null) {
            surface.setKeepScreenOn(false);
            surface.onPause(); // Wait for the GL thread before pausing AR or reading the walk.
        }
        radio.stop();
        link = null;
        session.pause();
    }

    @Override protected void onPause() {
        resumed = false;
        pauseWalk();
        super.onPause();
    }

    @Override protected void onDestroy() {
        if (session != null) new Thread(session::close, "close-room-camera").start();
        super.onDestroy();
    }

    private void showStatus(String message) {
        if (!message.contentEquals(status.getText())) status.setText(message);
    }

    private void fail(String message) {
        failed = true;
        pauseWalk();
        start.setEnabled(false);
        showStatus(message);
    }

    @Override public void onSurfaceCreated(GL10 gl, EGLConfig config) {
        try {
            preview = new CameraPreview();
            session.setCameraTextureName(preview.texture);
        } catch (RuntimeException error) {
            preview = null;
            runOnUiThread(() -> fail("Camera preview unsupported. Use the manual map."));
        }
    }

    @Override public void onSurfaceChanged(GL10 gl, int width, int height) {
        GLES20.glViewport(0, 0, width, height);
        if (width > 0 && height > 0) session.setDisplayGeometry(
            getWindowManager().getDefaultDisplay().getRotation(), width, height);
    }

    @Override public void onDrawFrame(GL10 gl) {
        if (!active || preview == null) return;
        try {
            Frame frame = session.update();
            preview.draw(frame);
            WifiMonitor.Link current = link;
            String message = scan.observe(session, frame, current);
            if (message == null) return;
            int samples = store.sampleCount(), points = store.depthCount();
            float[] cloud = scan.lastPose == null ? null :
                WalkInset.nearby(store.geometry, scan.lastPose.tx(), -scan.lastPose.tz());
            float[] trail = scan.lastPose == null ? null :
                store.trail(current, scan.lastPose.tx(), -scan.lastPose.tz(), WalkInset.HALF_SPAN);
            float[] back = scan.lastPose == null ? null : scan.lastPose.getZAxis();
            float yaw = back == null || Math.hypot(back[0], back[2]) < .2 ? Float.NaN :
                (float) Math.toDegrees(Math.atan2(-back[0], back[2]));
            runOnUiThread(() -> {
                if (!active) return;
                inset.setVisibility(cloud == null ? View.INVISIBLE : View.VISIBLE);
                if (cloud != null) inset.show(cloud, trail, yaw);
                showStatus(message);
                String summary = points + " points    ·    " + samples + " Wi-Fi samples";
                counts.setText(summary);
                save.setEnabled(samples > 0 || points > 0);
            });
        } catch (CameraNotAvailableException | RuntimeException problem) {
            preview = null;
            runOnUiThread(() -> fail("Tracking stopped. Save the captured points or start a new walk."));
        }
    }

    private void saveMap() {
        pauseWalk();
        requested = false;
        if (store.sampleCount() == 0) {
            new AlertDialog.Builder(this).setTitle("Save camera points only?")
                .setMessage("No Wi-Fi readings were available. This map will contain geometry only.")
                .setPositiveButton("Save", (d, w) -> writeMap())
                .setNegativeButton("Cancel", (d, w) -> continueWalk())
                .setOnCancelListener(d -> continueWalk()).show();
        } else writeMap();
    }

    private void continueWalk() {
        requested = true;
        resumeWalk();
    }

    private void writeMap() {
        saving = true;
        cancel.setEnabled(false);
        save.setEnabled(false);
        showStatus("Saving map on this phone…");
        new Thread(() -> {
            try {
                store.save();
                runOnUiThread(() -> {
                    setResult(RESULT_OK, new Intent().putExtra("walk", store.id()));
                    finish();
                });
            } catch (IOException error) {
                runOnUiThread(() -> {
                    saving = false;
                    cancel.setEnabled(true);
                    save.setEnabled(true);
                    showStatus("Save failed. Free some space and try again.");
                });
            }
        }, "save-room-map").start();
    }
}
