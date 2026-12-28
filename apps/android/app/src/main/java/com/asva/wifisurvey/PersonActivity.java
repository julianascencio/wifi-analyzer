package com.asva.wifisurvey;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.net.Uri;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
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
import java.util.Locale;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/** Foreground-only single-person view. Separate from surveys, saved room scans and their exports. */
public final class PersonActivity extends Activity {
    private static final int REQUEST = 70;
    private static final int INK = 0xff071624, MINT = 0xff62efd0, GOLD = 0xffffc65e;
    private static final int WHITE = 0xffedfbff, MUTED = 0xffb1ccd9;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private FrameLayout stage;
    private PersonView pose, plan;
    private TextView status, state, distance, ahead, side;
    private Button primary, toggle;
    private GLSurfaceView surface;
    private boolean resumed, pending, installRequested, pausedDemo, showCamera;
    private long demoStart, pausedAt;
    private PersonFrame shown;
    private volatile Live live;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(INK);
        page.setOnApplyWindowInsetsListener((view, i) -> {
            view.setPadding(i.getSystemWindowInsetLeft(), i.getSystemWindowInsetTop(),
                i.getSystemWindowInsetRight(), i.getSystemWindowInsetBottom());
            return i;
        });
        LinearLayout header = row(page);
        header.setPadding(dp(14), 0, dp(6), 0);
        expand(label(header, "Person view", 20, WHITE));
        state = label(header, "", 12, MINT);
        button(header, "Done", false, this::finish);
        LinearLayout panels = row(page);
        panels.setLayoutParams(new LinearLayout.LayoutParams(-1, 0, 1));
        boolean wide = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        panels.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        stage = new FrameLayout(this);
        pose = new PersonView(this, false);
        plan = new PersonView(this, true);
        stage.addView(pose);
        panels.addView(stage, new LinearLayout.LayoutParams(wide ? 0 : -1, wide ? -1 : 0, 1.65f));
        panels.addView(plan, new LinearLayout.LayoutParams(wide ? 0 : -1, wide ? -1 : 0, 1));
        LinearLayout metrics = row(page);
        metrics.setPadding(dp(8), dp(10), dp(8), 0);
        distance = metric(metrics, "Distance", GOLD);
        ahead = metric(metrics, "Ahead", WHITE);
        side = metric(metrics, "Left / right", WHITE);
        status = label(page, "", 13, MUTED);
        status.setGravity(Gravity.CENTER);
        status.setMinLines(wide ? 1 : 2);
        status.setPadding(dp(14), dp(4), dp(14), dp(4));
        status.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        LinearLayout actions = row(page);
        actions.setPadding(dp(12), dp(4), dp(12), dp(12));
        toggle = button(actions, "", false, this::toggle);
        expand(toggle);
        primary = button(actions, "", true, this::primary);
        expand(primary);
        ((LinearLayout.LayoutParams) primary.getLayoutParams()).setMarginStart(dp(10));
        setContentView(page);
        demoStart = SystemClock.elapsedRealtime();
        demo("");
    }

    private void demo(String message) {
        pending = false;
        showCamera = false;
        state.setText(R.string.person_demo);
        toggle.setText(pausedDemo ? R.string.person_resume : R.string.person_pause);
        primary.setEnabled(true);
        primary.setText(R.string.person_start);
        status.setText(message.isEmpty() ? getString(R.string.person_intro) : message);
        clear(null);
        ui.removeCallbacks(animate);
        if (resumed) ui.post(animate);
    }

    private final Runnable animate = new Runnable() {
        @Override public void run() {
            if (!resumed || live != null || pending) return;
            if (pose.getWidth() > 0 && pose.getHeight() > 0) {
                long time = pausedDemo ? pausedAt : SystemClock.elapsedRealtime() - demoStart;
                display(PersonDemo.at(time, (float) pose.getWidth() / pose.getHeight()));
                if (pausedDemo) return;
            }
            ui.postDelayed(this, 50);
        }
    };

    private void toggle() {
        if (live != null) {
            showCamera = !showCamera;
            toggle.setText(showCamera ? R.string.person_depth : R.string.person_video);
            pose.show(shown, showCamera);
        } else if (!pending) {
            long now = SystemClock.elapsedRealtime();
            if (pausedDemo) demoStart = now - pausedAt;
            else pausedAt = now - demoStart;
            pausedDemo = !pausedDemo;
            toggle.setText(pausedDemo ? R.string.person_resume : R.string.person_pause);
            ui.removeCallbacks(animate);
            if (!pausedDemo) ui.post(animate);
        }
    }

    private void primary() {
        if (live != null) { stopLive(); demo(""); return; }
        ScrollView scroll = new ScrollView(this);
        TextView info = new TextView(this);
        info.setPadding(dp(22), dp(12), dp(22), dp(12));
        info.setTextSize(15);
        info.setTextColor(INK);
        info.setMovementMethod(LinkMovementMethod.getInstance());
        info.setText(Html.fromHtml(getString(R.string.person_notice), Html.FROM_HTML_MODE_COMPACT));
        scroll.addView(info);
        new AlertDialog.Builder(this).setTitle("Live camera and depth").setView(scroll)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Start live", (dialog, which) -> {
                ui.removeCallbacks(animate);
                clear("Opening camera…");
                pending = true;
                primary.setEnabled(false);
                installRequested = false;
                if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) start();
                else requestPermissions(new String[]{Manifest.permission.CAMERA}, REQUEST);
            }).show();
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code != REQUEST || !pending) return;
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            demo("Camera permission is off. The demo still works.");
            if (!shouldShowRequestPermissionRationale(Manifest.permission.CAMERA))
                new AlertDialog.Builder(this).setMessage("Allow camera access in Settings to use live mode.")
                    .setPositiveButton("Settings", (d, w) -> startActivity(new Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null))))
                    .setNegativeButton("Cancel", null).show();
        } else if (resumed) start();
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (pending) {
            if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) start();
        } else if (live == null) ui.post(animate);
    }

    @Override protected void onPause() {
        resumed = false;
        ui.removeCallbacks(animate);
        if (live != null) {
            stopLive();
            demo("Live view stopped. Start camera to try again.");
        }
        super.onPause();
    }

    private void start() {
        if (!pending || !resumed || live != null) return;
        Session session = null;
        try {
            ArCoreApk ar = ArCoreApk.getInstance();
            if (ar.checkAvailability(this) == ArCoreApk.Availability.UNSUPPORTED_DEVICE_NOT_CAPABLE) {
                demo("ARCore is unavailable on this device. Showing the demo.");
                return;
            }
            if (ar.requestInstall(this, !installRequested) == ArCoreApk.InstallStatus.INSTALL_REQUESTED) {
                installRequested = true;
                return;
            }
            session = new Session(this);
            CameraManager manager = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
            Integer sensor = manager.getCameraCharacteristics(session.getCameraConfig().getCameraId())
                .get(CameraCharacteristics.SENSOR_ORIENTATION);
            if (sensor == null) throw new IllegalStateException("Unknown camera rotation");
            boolean depth = session.isDepthModeSupported(Config.DepthMode.AUTOMATIC);
            Config config = session.getConfig();
            if (depth) config.setDepthMode(Config.DepthMode.AUTOMATIC);
            config.setPlaneFindingMode(Config.PlaneFindingMode.DISABLED);
            session.configure(config);
            session.resume();
            Live running = new Live(session, sensor, depth);
            live = running;
            pending = false;
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            state.setText(depth ? R.string.person_live : R.string.person_pose);
            primary.setEnabled(true);
            primary.setText(R.string.person_stop);
            toggle.setText(R.string.person_depth);
            showCamera = true;
            clear("Move slowly sideways in good light. Keep one person in view.");
            surface = new GLSurfaceView(this);
            surface.setEGLContextClientVersion(2);
            surface.setRenderer(running);
            surface.setKeepScreenOn(true);
            stage.addView(surface, 0);
            surface.onResume();
        } catch (UnavailableException | CameraNotAvailableException | CameraAccessException
                | RuntimeException | LinkageError unavailable) {
            if (live != null) stopLive();
            else if (session != null) new Thread(session::close, "close-person-session").start();
            demo("Camera unavailable. Check Google Play Services for AR and camera access.");
        }
    }

    private void stopLive() {
        Live running = live;
        live = null;
        if (running == null) return;
        if (surface != null) {
            surface.setKeepScreenOn(false);
            surface.onPause();
            stage.removeView(surface);
            surface = null;
        }
        running.scan.close();
        running.session.pause();
        new Thread(running.session::close, "close-person-session").start();
        showCamera = false;
        clear(null);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }

    private final class Live implements GLSurfaceView.Renderer, PersonScan.Listener {
        final Session session;
        final PersonScan scan;
        final int sensor;
        private CameraPreview preview;
        private int rotation = -1, width, height;

        Live(Session session, int sensor, boolean depth) {
            this.session = session;
            this.sensor = sensor;
            scan = new PersonScan(depth, this);
        }

        @Override public void onSurfaceCreated(GL10 gl, EGLConfig config) {
            try {
                preview = new CameraPreview();
                session.setCameraTextureName(preview.texture);
            } catch (RuntimeException error) { fail(); }
        }

        @Override public void onSurfaceChanged(GL10 gl, int w, int h) {
            GLES20.glViewport(0, 0, w, h);
            width = w;
            height = h;
            rotation = -1;
        }

        @Override public void onDrawFrame(GL10 gl) {
            if (live != this || preview == null || width <= 0 || height <= 0) return;
            try {
                int next = getWindowManager().getDefaultDisplay().getRotation();
                if (next != rotation) {
                    rotation = next;
                    session.setDisplayGeometry(rotation, width, height);
                    scan.reset();
                    clear("Aligning the camera…", -1);
                }
                Frame frame = session.update();
                preview.draw(frame);
                scan.observe(frame, (sensor - rotation * 90 + 360) % 360);
            } catch (CameraNotAvailableException | RuntimeException | LinkageError problem) { fail(); }
        }

        private void fail() {
            preview = null;
            ui.post(() -> {
                if (live != this) return;
                stopLive();
                demo("Tracking stopped. Check the camera and try again.");
            });
        }

        @Override public void observation(PersonFrame result, int generation) {
            ui.post(() -> {
                if (live != this || !scan.current(generation)) return;
                long now = SystemClock.elapsedRealtime();
                if (!result.fresh(now)) { PersonActivity.this.clear("Waiting for a fresh frame…"); return; }
                display(result);
                status.setText(result.hint);
                ui.removeCallbacks(expire);
                ui.postDelayed(expire, PersonFrame.MAX_AGE_MS - (now - result.captured));
            });
        }

        @Override public void clear(String reason, int generation) {
            ui.post(() -> {
                if (live == this && (generation == -1 || scan.current(generation))) PersonActivity.this.clear(reason);
            });
        }
    }

    private final Runnable expire = () -> clear("Waiting for a fresh frame…");

    private void clear(String message) {
        ui.removeCallbacks(expire);
        display(null);
        if (message != null) status.setText(message);
    }

    private void display(PersonFrame frame) {
        shown = frame;
        pose.show(frame, showCamera);
        plan.show(frame, false);
        PersonFrame.Location fix = frame == null ? null : frame.location;
        distance.setText(fix == null ? "—" : metres(fix.distance()));
        ahead.setText(fix == null ? "—" : metres(fix.ahead));
        side.setText(fix == null ? "—" : Math.abs(fix.right) < .05f ? "Centre"
            : metres(Math.abs(fix.right)) + (fix.right < 0 ? " L" : " R"));
    }

    private static String metres(float value) { return String.format(Locale.ROOT, "%.1f m", value); }

    private TextView metric(LinearLayout parent, String name, int colour) {
        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);
        block.setGravity(Gravity.CENTER);
        parent.addView(block);
        expand(block);
        label(block, name, 12, MUTED);
        return label(block, "—", 19, colour);
    }

    private LinearLayout row(LinearLayout parent) {
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        parent.addView(bar);
        return bar;
    }

    private TextView label(LinearLayout parent, String text, int sp, int color) {
        TextView label = new TextView(this);
        label.setText(text);
        label.setTextColor(color);
        label.setTypeface(Typeface.DEFAULT_BOLD);
        label.setTextSize(sp);
        parent.addView(label);
        return label;
    }

    private Button button(LinearLayout parent, String title, boolean fill, Runnable action) {
        Button button = new Button(this, null, android.R.attr.borderlessButtonStyle);
        button.setText(title);
        button.setTextSize(15);
        button.setTextColor(fill ? INK : MINT);
        button.setAllCaps(false);
        button.setMinHeight(dp(48));
        button.setMinWidth(dp(60));
        button.setPadding(dp(8), dp(4), dp(8), dp(4));
        if (fill) {
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(MINT);
            bg.setCornerRadius(dp(14));
            button.setBackground(bg);
        }
        button.setOnClickListener(v -> action.run());
        parent.addView(button);
        return button;
    }

    private void expand(View child) { child.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1)); }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
