package com.asva.wifisurvey;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.LinkedHashMap;
import java.util.Map;

/** An in-memory sheet. Reuse visible rows when an RSSI value or a late local name changes. */
final class DeviceInspector {
    private final Activity host;
    private final LinearLayout table;
    private final AlertDialog dialog;
    private final Map<String, TextView> values = new LinkedHashMap<>();
    private Map<String, Map<String, String>> previous;
    private String previousNote;
    final String ip; // null for this phone

    DeviceInspector(Activity host, String title, String ip, String close, String extra, Runnable action) {
        this.host = host;
        this.ip = ip;
        ScrollView scroll = new ScrollView(host);
        table = new LinearLayout(host);
        table.setOrientation(LinearLayout.VERTICAL);
        table.setPadding(dp(20), dp(6), dp(20), dp(8));
        scroll.addView(table);
        AlertDialog.Builder builder = new AlertDialog.Builder(host).setTitle(title).setView(scroll);
        if (extra != null) {
            builder.setNegativeButton(close, null);
            builder.setPositiveButton(extra, (d, w) -> action.run());
        } else builder.setPositiveButton(close, null);
        dialog = builder.create();
    }

    void open() { dialog.show(); }
    void close() { dialog.dismiss(); }
    boolean visible() { return dialog.isShowing(); }

    void update(Map<String, Map<String, String>> groups, String note) {
        if (groups.equals(previous) && note.equals(previousNote)) return;
        boolean rebuild = previous == null || !note.equals(previousNote)
            || !previous.keySet().equals(groups.keySet());
        if (!rebuild) {
            for (String section : groups.keySet()) {
                if (!groups.get(section).keySet().equals(previous.get(section).keySet())) rebuild = true;
            }
        }
        if (rebuild) {
            table.removeAllViews();
            values.clear();
        }
        for (Map.Entry<String, Map<String, String>> group : groups.entrySet()) {
            String section = group.getKey();
            if (rebuild) label(table, section, 0xff006c5a, true, 15).setPadding(0, dp(12), 0, dp(4));
            for (Map.Entry<String, String> row : group.getValue().entrySet()) {
                String key = section + "/" + row.getKey();
                if (rebuild) {
                    LinearLayout line = new LinearLayout(host);
                    line.setGravity(Gravity.TOP);
                    line.setPadding(0, dp(6), 0, dp(6));
                    table.addView(line);
                    label(line, row.getKey(), 0xff506576, false, 14)
                        .setLayoutParams(new LinearLayout.LayoutParams(0, -2, 0.41f));
                    TextView value = label(line, "", 0xff102d43, true, 14);
                    value.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 0.59f));
                    value.setPadding(dp(8), 0, 0, 0);
                    value.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG_LTR);
                    values.put(key, value);
                }
                TextView value = values.get(key);
                if (!row.getValue().contentEquals(value.getText())) value.setText(row.getValue());
            }
        }
        if (rebuild) label(table, note, 0xff506576, false, 13).setPadding(0, dp(12), 0, dp(6));
        previous = groups;
        previousNote = note;
    }

    private TextView label(LinearLayout parent, String value, int color, boolean bold, int size) {
        TextView text = new TextView(host);
        text.setTextColor(color);
        text.setTextSize(size);
        text.setText(value);
        if (bold) text.setTypeface(Typeface.DEFAULT_BOLD);
        parent.addView(text);
        return text;
    }

    private int dp(int size) { return Math.round(size * host.getResources().getDisplayMetrics().density); }
}
