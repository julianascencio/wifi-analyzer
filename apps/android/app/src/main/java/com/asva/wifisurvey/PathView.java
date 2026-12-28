package com.asva.wifisurvey;

import static com.asva.wifisurvey.PathHistory.*;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** The live radio, last transfer and location medians have separate labels. */
final class PathView {
    private static final int PAPER = 0xfff3f6f8, INK = 0xff102d43, MUTED = 0xff506576;
    private static final int GREEN = 0xff006c5a, MINT = 0xff79ecc8, PALE = 0xffe6f8f2;
    private static final int WHITE = Color.WHITE, LIGHT = 0xffc7dae3;
    private static final DateTimeFormatter CLOCK =
        DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT).withZone(ZoneId.systemDefault());
    private final PathActivity owner;
    private final ScrollView scroll;
    private final LinearLayout stops;
    private final TextView label, download, last, live, metrics, advice, status, warning;
    private final Button test, survey, add, save, reset, settings, map, devices, person;
    private final ProgressBar busy;
    private final CheckBox triple;

    PathView(PathActivity owner) {
        this.owner = owner;
        scroll = new ScrollView(owner);
        scroll.setBackgroundColor(PAPER);
        scroll.setClipToPadding(false);
        scroll.setOnApplyWindowInsetsListener((v, i) -> {
            v.setPadding(i.getSystemWindowInsetLeft(), i.getSystemWindowInsetTop(),
                i.getSystemWindowInsetRight(), i.getSystemWindowInsetBottom());
            return i;
        });
        LinearLayout page = column();
        scroll.addView(page);
        page.setPadding(dp(18), dp(10), dp(18), dp(24));

        LinearLayout header = row(page);
        ImageView logo = new ImageView(owner);
        logo.setImageResource(owner.getApplicationInfo().icon);
        header.addView(logo, dp(32), dp(32));
        TextView title = text(header, owner.getString(R.string.app_name), 20, INK, true);
        title.setPadding(dp(9), 0, 0, 0);
        expand(title);
        survey = button(header, "Signal survey", v -> owner.openSurvey());

        LinearLayout tools = row(page);
        map = button(tools, "Signal map", v -> owner.openMap());
        devices = button(tools, "Devices", v -> owner.openDevices());
        for (Button tool : new Button[]{map, devices}) {
            expand(tool);
            tool.setBackground(ripple(WHITE, 14, 0xffc7dae3));
            tool.setTextSize(16);
        }
        ((LinearLayout.LayoutParams) devices.getLayoutParams()).setMarginStart(dp(10));
        spacing(tools, 8);
        person = button(page, "Person view  ·  Camera + depth", v -> owner.openPerson());
        person.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        person.setBackground(ripple(PALE, 14, 0xffb3decc));
        person.setTextSize(15);
        spacing(person, 8);

        LinearLayout hero = column();
        page.addView(hero);
        spacing(hero, 12);
        hero.setPadding(dp(18), dp(18), dp(18), dp(18));
        hero.setBackground(shape(INK, 22, 0));
        label = text(hero, "", 13, MINT, true);
        label.setLetterSpacing(0.06f);
        download = text(hero, "", 38, WHITE, true);
        last = text(hero, "", 14, LIGHT, false);
        View divider = new View(owner);
        hero.addView(divider, -1, dp(1));
        divider.setBackgroundColor(0xff355164);
        spacing(divider, 15);
        live = text(hero, "", 15, WHITE, true);
        spacing(live, 13);
        metrics = text(hero, "", 14, LIGHT, false);
        spacing(metrics, 4);
        warning = text(page, "", 14, 0xff8a460c, true);
        spacing(warning, 12);
        advice = text(page, "", 15, INK, false);
        spacing(advice, 14);
        busy = new ProgressBar(owner, null, android.R.attr.progressBarStyleHorizontal);
        busy.setIndeterminate(true);
        busy.setIndeterminateTintList(ColorStateList.valueOf(GREEN));
        page.addView(busy, -1, dp(6));
        spacing(busy, 8);
        status = text(page, "", 14, INK, true);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        spacing(status, 10);
        message("");
        test = button(page, "", v -> owner.primary());
        test.setTextSize(17);
        test.setMinHeight(dp(54));
        spacing(test, 14);
        LinearLayout options = row(page);
        options.setGravity(Gravity.CENTER);
        triple = new CheckBox(owner);
        triple.setTextColor(INK);
        triple.setTextSize(14);
        triple.setButtonTintList(ColorStateList.valueOf(GREEN));
        triple.setMinHeight(dp(48));
        triple.setChecked(true);
        options.addView(triple);
        TextView privacy = text(options, "", 13, MUTED, false);
        privacy.setGravity(Gravity.CENTER);
        triple.setOnCheckedChangeListener((box, checked) -> budget(privacy));
        budget(privacy);

        LinearLayout heading = row(page);
        spacing(heading, 14);
        expand(text(heading, "Compare stops", 19, INK, true));
        add = button(heading, "+ Apartment", v -> owner.addApartment());
        text(page, "Select a stop. Bars show median speed.", 14, MUTED, false);
        stops = column();
        page.addView(stops);
        LinearLayout controls = row(page);
        spacing(controls, 12);
        save = button(controls, "Export CSV", v -> owner.export());
        expand(save);
        reset = button(controls, "Reset tests", v -> owner.reset());
        expand(reset);
        settings = button(page, "Open Wi-Fi settings", v -> owner.wifiSettings());
        text(page, "AP IDs are private labels for Wi-Fi radios. The phone link rate is local. "
            + "Downloads measure the full Internet path. Cloudflare sees your public IP. "
            + "Results stay on this phone until you export or clear them.", 13, MUTED, false);
        owner.setContentView(scroll);
    }

    private void budget(TextView privacy) {
        triple.setText(R.string.three_runs);
        privacy.setText(owner.getString(R.string.download_budget, triple.isChecked() ? 61 : 21));
    }

    int runs() { return triple.isChecked() ? 3 : 1; }

    void render(PathHistory history, int selected, int points, boolean running, boolean readable) {
        long now = System.currentTimeMillis();
        Summary[] data = new Summary[points];
        double best = 0;
        for (int i = 0; i < points; i++) {
            data[i] = history.summary(i, now);
            if (data[i] != null) best = Math.max(best, data[i].median);
        }
        Summary result = data[selected];
        label.setText(owner.getString(R.string.last_download, name(selected).toUpperCase(Locale.ROOT)));
        download.setText(owner.getString(R.string.download_rate, result == null ? "—" : speed(result.last.mbps)));
        last.setText(result == null ? "No test yet" : Math.round(result.last.latency)
            + " ms HTTPS   ·   " + shortId(result.last.ap) + "   ·   " + time(result));
        int parent = DevicesActivity.parentFor(owner, selected);
        String guidance = PathAdvice.describe(history, selected, now, parent);
        if (parent == DeviceInventory.ASSUMED) guidance += " Assumes a Wavlink uplink.";
        advice.setText(guidance);
        busy.setVisibility(running ? View.VISIBLE : View.GONE);
        scroll.setKeepScreenOn(running);
        survey.setEnabled(!running);
        devices.setEnabled(!running);
        person.setEnabled(!running);
        map.setEnabled(!running);
        triple.setEnabled(!running);
        add.setEnabled(!running && readable);
        save.setEnabled(!running && !history.isEmpty());
        reset.setEnabled(!running);
        settings.setEnabled(!running);
        for (View control : new View[]{save, reset, settings, add, survey, triple, devices, map, person}) {
            control.setAlpha(control.isEnabled() ? 1f : 0.45f);
        }
        test.setEnabled(readable);
        test.setTextColor(WHITE);
        test.setBackground(ripple(running ? 0xff934524 : GREEN, 15, 0));
        stops.removeAllViews();
        for (int i = 0; i < points; i++) stop(i, i == selected, data[i], best, !running && readable);
    }

    void connection(WifiMonitor.Link link, String action, String caution) {
        live.setText(link == null ? "Waiting for Wi-Fi" : "Live Wi-Fi    ·    "
            + (link.apId == null ? "AP hidden" : shortId(link.apId)));
        metrics.setText(link == null ? "Connect to Wi-Fi without a VPN to test."
            : band(link.frequencyMhz) + "   ·   " + (link.rssiDbm == 0 ? "—" : link.rssiDbm + " dBm")
                + "   ·   Link " + (link.linkMbps == 0 ? "—" : link.linkMbps + " Mbps"));
        warning.setText(caution);
        warning.setVisibility(caution.isEmpty() ? View.GONE : View.VISIBLE);
        settings.setVisibility(link == null ? View.GONE : View.VISIBLE);
        test.setText(action);
    }

    void message(String value) {
        status.setVisibility(value.isEmpty() ? View.GONE : View.VISIBLE);
        status.setText(value);
    }

    void top() { scroll.smoothScrollTo(0, 0); }

    private void stop(int index, boolean selected, Summary data, double best, boolean enabled) {
        LinearLayout card = column();
        stops.addView(card);
        card.setMinimumHeight(dp(48));
        spacing(card, 9);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        card.setBackground(ripple(selected ? PALE : WHITE, 15, selected ? GREEN : 0xffdde6eb));
        card.setSelected(selected);
        card.setOnClickListener(v -> owner.select(index));
        card.setEnabled(enabled);
        LinearLayout head = row(card);
        expand(text(head, name(index), 16, selected ? GREEN : INK, true));
        text(head, data == null ? "Untested" : speed(data.median) + " Mbps", 15,
            data == null ? MUTED : INK, data != null);
        if (data == null) return;
        Reading r = data.last;
        ProgressBar bar = new ProgressBar(owner, null, android.R.attr.progressBarStyleHorizontal);
        bar.setProgressTintList(ColorStateList.valueOf(data.fresh ? GREEN : MUTED));
        bar.setMax(1000);
        bar.setProgress((int) Math.round(1000 * data.median / best));
        bar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        card.addView(bar, -1, dp(9));
        spacing(bar, 5);
        text(card, shortId(r.ap) + "  ·  " + band(r.mhz) + "  ·  " + data.count + "/3  ·  " + time(data),
            13, MUTED, false);
    }

    private static String time(Summary data) {
        return data.fresh ? CLOCK.format(Instant.ofEpochMilli(data.last.time)) : "Refresh";
    }

    private static String shortId(String id) { return "AP " + id.substring(3, 9).toUpperCase(Locale.ROOT); }

    private LinearLayout column() {
        LinearLayout group = new LinearLayout(owner);
        group.setOrientation(LinearLayout.VERTICAL);
        return group;
    }

    private LinearLayout row(LinearLayout group) {
        LinearLayout line = new LinearLayout(owner);
        line.setGravity(Gravity.CENTER_VERTICAL);
        group.addView(line);
        return line;
    }

    private TextView text(LinearLayout group, String value, int size, int color, boolean bold) {
        TextView view = new TextView(owner);
        view.setText(value);
        view.setTextColor(color);
        view.setTextSize(size);
        if (bold) view.setTypeface(Typeface.DEFAULT_BOLD);
        group.addView(view);
        return view;
    }

    private Button button(LinearLayout group, String title, View.OnClickListener tap) {
        Button b = new Button(owner, null, android.R.attr.borderlessButtonStyle);
        b.setAllCaps(false);
        b.setText(title);
        b.setTextColor(GREEN);
        b.setTextSize(14);
        b.setPadding(dp(8), dp(6), dp(8), dp(6));
        b.setMinHeight(dp(48));
        b.setOnClickListener(tap);
        group.addView(b);
        return b;
    }

    private static void expand(View view) {
        view.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
    }

    private void spacing(View view, int top) {
        LinearLayout.LayoutParams p = (LinearLayout.LayoutParams) view.getLayoutParams();
        p.topMargin = dp(top);
    }

    private GradientDrawable shape(int color, int radius, int stroke) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(radius));
        if (stroke != 0) bg.setStroke(dp(1), stroke);
        return bg;
    }

    private RippleDrawable ripple(int color, int radius, int stroke) {
        return new RippleDrawable(ColorStateList.valueOf(0x2243cba4), shape(color, radius, stroke), null);
    }

    private int dp(int value) { return Math.round(value * owner.getResources().getDisplayMetrics().density); }
}
