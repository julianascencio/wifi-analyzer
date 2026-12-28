package com.asva.wifisurvey;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.widget.EditText;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** User-reviewed router labels for one search session. No clipboard access or automatic saving. */
final class RouterNameDialog {
    static final int PICK = 23;
    private final Activity host;
    private final Consumer<Map<String, String>> apply;
    private final Handler main = new Handler(Looper.getMainLooper());
    private AlertDialog dialog;
    private Set<String> addresses;
    private int generation;
    private long pickerDeadline;

    RouterNameDialog(Activity host, Consumer<Map<String, String>> apply) {
        this.host = host;
        this.apply = apply;
    }

    boolean picking() { return pickerDeadline > SystemClock.elapsedRealtime(); }

    void reset() {
        generation++;
        pickerDeadline = 0;
        addresses = null;
        if (dialog != null) dialog.dismiss();
        dialog = null;
    }

    void begin(Set<String> current) {
        reset();
        if (current.isEmpty()) return;
        addresses = current;
        input("", "");
    }

    private void input(String value, String error) {
        EditText text = new EditText(host);
        text.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
            | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        text.setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO);
        text.setSaveEnabled(false);
        text.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        text.setMinLines(3);
        text.setMaxLines(6);
        text.setTextSize(15);
        text.setHint("Paste device names and IP addresses");
        text.setText(value);
        int inset = (int) (20 * host.getResources().getDisplayMetrics().density);
        text.setPadding(inset, inset / 2, inset, inset / 2);
        dialog = new AlertDialog.Builder(host).setTitle("Match router names")
            .setMessage(error + "Paste your modem or extender’s client list, or choose a cropped screenshot. "
                + "Exclude passwords. Check the names and addresses before applying.\n\n"
                + "Screenshot text is read on this phone. ML Kit sends usage and performance metrics to Google.")
            .setView(text)
            .setNeutralButton("Screenshot", (d, w) -> choose())
            .setNegativeButton("Cancel", (d, w) -> reset())
            .setPositiveButton("Preview", (d, w) -> parse(text.getText().toString()))
            .setOnCancelListener(d -> reset()).show();
    }

    private void choose() {
        try {
            pickerDeadline = SystemClock.elapsedRealtime() + 120_000;
            host.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), PICK);
        } catch (ActivityNotFoundException unavailable) {
            pickerDeadline = 0;
            input("", "No image picker available. ");
        }
    }

    void selected(Uri uri) {
        if (!picking() || uri == null) { reset(); return; }
        pickerDeadline = 0;
        int token = generation;
        pending("Reading screenshot…");
        RouterImage.read(host.getContentResolver(), uri, text -> {
            if (token != generation) return;
            dialog.dismiss();
            if (text.isEmpty() || text.length() > RouterNames.MAX_CHARS) {
                input("", "Couldn’t read this image. Try a smaller crop.\n\n");
            } else input(text, "Check the extracted rows. You can edit them here.\n\n");
        });
    }

    private void pending(String message) {
        dialog = new AlertDialog.Builder(host).setMessage(message).setNegativeButton("Cancel", (d,w) -> reset())
            .setOnCancelListener(d -> reset()).show();
    }

    private void parse(String text) {
        if (text.length() > RouterNames.MAX_CHARS) {
            input("", "List too long. Use fewer rows.\n\n");
            return;
        }
        int token = generation;
        Set<String> ips = addresses;
        pending("Matching names…");
        new Thread(() -> {
            Map<String, String> matches = RouterNames.match(text, ips);
            main.post(() -> {
                if (token != generation) return;
                dialog.dismiss();
                if (matches.isEmpty()) input(text, "No clear matches. Use one name and IP per row.\n\n");
                else preview(text, matches);
            });
        }, "router-name-matching").start();
    }

    private void preview(String text, Map<String, String> matches) {
        StringBuilder message = new StringBuilder("Verify these IPs. Addresses can change hands. "
            + "Labels last for this Devices session. Saved entries stay unchanged.\n");
        for (Map.Entry<String, String> entry : matches.entrySet())
            message.append("\n").append(entry.getKey()).append("   ").append(entry.getValue()).append("\n");
        dialog = new AlertDialog.Builder(host).setTitle("Review router names").setMessage(message)
            .setNegativeButton("Edit", (d, w) -> input(text, ""))
            .setPositiveButton("Apply names", (d, w) -> {
                reset();
                apply.accept(matches);
            }).setOnCancelListener(d -> reset()).show();
    }
}
