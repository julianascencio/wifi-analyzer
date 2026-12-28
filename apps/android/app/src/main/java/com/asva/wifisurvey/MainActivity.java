package com.asva.wifisurvey;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;

/** Foreground, user-triggered survey. Never labels cached scans as new samples. */
public class MainActivity extends Activity {
    private FreshScan capture;
    private TextView status;
    private EditText floor, x, y;
    private Button scan;
    private File survey;
    private SharedPreferences prefs;

    private void save(java.util.List<FreshScan.Point> results, String zone, double xpos, double ypos) {
        StringBuilder rows = new StringBuilder();
        for (FreshScan.Point p : results) {
            rows.append(SurveyRow.csv(Instant.ofEpochMilli(p.time).toString(), zone,
                xpos, ypos, p.ap, p.mhz, p.dbm));
        }
        boolean header = !survey.exists() || survey.length() == 0;
        try (FileOutputStream out = new FileOutputStream(survey, true)) {
            if (header) out.write(SurveyRow.HEADER.getBytes(StandardCharsets.UTF_8));
            out.write(rows.toString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            finishScan("Could not save survey.");
            return;
        }
        finishScan("Saved " + results.size() + " fresh AP observations at (" + xpos + ", " + ypos
            + "). Move to the next point. Export CSV when finished.");
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        capture = new FreshScan(this);
        survey = new File(getFilesDir(), "survey.csv");
        prefs = getSharedPreferences("survey", MODE_PRIVATE);
        if (!prefs.contains("salt")) prefs.edit().putString("salt", UUID.randomUUID().toString()).apply();
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(32, 40, 32, 32);
        layout.setOnApplyWindowInsetsListener((v, insets) -> {
            v.setPadding(32, 32 + insets.getSystemWindowInsetTop(), 32, 32 + insets.getSystemWindowInsetBottom());
            return insets;
        });
        TextView heading = new TextView(this);
        heading.setText(R.string.signal_intro);
        layout.addView(heading);
        floor = field(layout, "Floor / zone", prefs.getString("floor", "ground"), false);
        x = field(layout, "X (metres)", prefs.getString("x", "0"), true);
        y = field(layout, "Y (metres)", prefs.getString("y", "0"), true);
        scan = button(layout, "Record this position", v -> requestScan());
        button(layout, "Export CSV", v -> {
            if (!survey.exists()) { status.setText(R.string.survey_first); return; }
            Intent save = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            save.addCategory(Intent.CATEGORY_OPENABLE);
            save.setType("text/csv");
            save.putExtra(Intent.EXTRA_TITLE, "wifi-survey.csv");
            startActivityForResult(save, 2);
        });
        button(layout, "New survey / clear stored data", v -> new AlertDialog.Builder(this)
            .setMessage("Delete stored measurements and reset AP pseudonyms? Export first to keep them.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Clear", (dialog, which) -> {
                finishScan("Starting a new survey.");
                if (survey.exists() && !survey.delete()) { status.setText(R.string.survey_delete_failed); return; }
                prefs.edit().putString("salt", UUID.randomUUID().toString()).apply();
                status.setText(R.string.survey_deleted);
            }).show());
        status = new TextView(this);
        status.setText(R.string.survey_ready);
        layout.addView(status);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(layout);
        setContentView(scroll);
    }

    private EditText field(LinearLayout layout, String label, String value, boolean numeric) {
        TextView name = new TextView(this); name.setText(label); layout.addView(name);
        EditText input = new EditText(this); input.setText(value); input.setContentDescription(label);
        input.setSingleLine(true);
        if (numeric) input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
        layout.addView(input); return input;
    }
    private Button button(LinearLayout layout, String title, View.OnClickListener listener) {
        Button b = new Button(this); b.setText(title); b.setOnClickListener(listener); layout.addView(b); return b;
    }
    @Override protected void onStop() {
        finishScan("Paused. Any pending scan was cancelled; recorded data remains saved.");
        prefs.edit().putString("floor", floor.getText().toString()).putString("x", x.getText().toString())
            .putString("y", y.getText().toString()).apply();
        super.onStop();
    }
    private void finishScan(String message) {
        capture.cancel(); scan.setEnabled(true); status.setText(message);
    }
    private void requestScan() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, 1);
            status.setText(R.string.survey_permissions);
            return;
        }
        double scanX, scanY;
        String scanFloor;
        try {
            scanX = Double.parseDouble(x.getText().toString());
            scanY = Double.parseDouble(y.getText().toString());
            scanFloor = floor.getText().toString().trim();
            if (!Double.isFinite(scanX) || !Double.isFinite(scanY) || scanFloor.isEmpty()) throw new NumberFormatException();
        } catch (NumberFormatException e) { status.setText(R.string.survey_coordinates); return; }
        scan.setEnabled(false);
        status.setText(R.string.survey_scanning);
        capture.request(prefs.getString("salt", ""), points -> save(points, scanFloor, scanX, scanY),
            this::finishScan);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != 2 || result != RESULT_OK || data == null || data.getData() == null) return;
        try (FileInputStream input = new FileInputStream(survey);
             OutputStream output = getContentResolver().openOutputStream(data.getData())) {
            if (output == null) throw new IOException("No output stream");
            byte[] buffer = new byte[8192]; int n;
            while ((n = input.read(buffer)) != -1) output.write(buffer, 0, n);
            status.setText(R.string.survey_saved);
        } catch (IOException | SecurityException e) { status.setText(R.string.survey_export_failed); }
    }
}
