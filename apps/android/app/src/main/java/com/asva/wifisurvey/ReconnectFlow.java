package com.asva.wifisurvey;

import android.app.Activity;
import android.app.AlertDialog;
import java.util.Set;
import java.util.function.Consumer;

/** Guided comparison using only completed, user-initiated home Wi-Fi ping checks. */
final class ReconnectFlow {
    private final Activity host;
    private final Runnable scan;
    private final Consumer<String> review;
    private AlertDialog prompt;
    private ReconnectCheck check;
    private boolean reconnecting;

    ReconnectFlow(Activity host, Runnable scan, Consumer<String> review) {
        this.host = host;
        this.scan = scan;
        this.review = review;
    }

    void reset() {
        if (prompt != null) prompt.dismiss();
        prompt = null;
        check = null;
    }

    void begin(Set<String> before) {
        if (before.isEmpty()) return;
        reset();
        prompt = new AlertDialog.Builder(host).setTitle("Disconnect one device")
            .setMessage("Turn Wi-Fi off on one device you own. Leave this phone, the modem and extenders connected. "
                + "Wait a few seconds, then scan.\n\nWe’ll compare which addresses disappear and return. "
                + "A sleeping device or missed reply can affect the result.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Scan while off", (d, w) -> {
                check = new ReconnectCheck(before);
                reconnecting = false;
                scan.run();
            }).show();
    }

    void finish(Set<String> replies, boolean complete) {
        if (check == null) return;
        ReconnectCheck current = check;
        check = null;
        if (!complete) {
            explain("Comparison interrupted", "The ping check did not finish. Reconnect your device and try again.");
        } else if (!reconnecting) {
            int missing = current.disconnected(replies);
            if (missing == 0) {
                explain("No change detected", "All original addresses still replied. Reconnect the device. "
                    + "Check that it was on this Wi-Fi and awake during the first scan.");
                return;
            }
            prompt = new AlertDialog.Builder(host).setTitle("Reconnect the device")
                .setMessage((missing == 1 ? "One address disappeared." : missing + " addresses disappeared.")
                    + "\n\nTurn Wi-Fi back on for that device. Wait for it to reconnect and keep it awake.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Scan again", (d, w) -> {
                    check = current;
                    reconnecting = true;
                    scan.run();
                }).show();
        } else {
            Set<String> returned = current.returned(replies);
            if (returned.size() != 1) {
                explain("No unique match", returned.isEmpty()
                    ? "No missing address returned. The device may have a new IP or may not reply to ping."
                    : returned.size() + " addresses returned. Keep the others awake and try again.");
                return;
            }
            String ip = returned.iterator().next();
            prompt = new AlertDialog.Builder(host).setTitle("Possible match")
                .setMessage(ip + " stopped replying and returned.\n\nConfirm this IP in the device’s Wi-Fi settings "
                    + "before naming it. Other devices can also miss a ping.")
                .setNegativeButton("Close", null)
                .setPositiveButton("Name & save", (d, w) -> review.accept(ip)).show();
        }
    }

    private void explain(String title, String message) {
        prompt = new AlertDialog.Builder(host).setTitle(title).setMessage(message).setPositiveButton("Done", null).show();
    }
}
