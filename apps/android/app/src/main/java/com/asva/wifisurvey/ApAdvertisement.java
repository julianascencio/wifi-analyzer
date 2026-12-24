package com.asva.wifisurvey;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.SystemClock;
import java.util.Map;

/** Last matching Android scan. No active scan, adjacent networks or persistent identifiers. */
final class ApAdvertisement {
    private static final long MAX_AGE_US = 30_000_000L, POLL_US = 10_000_000L;
    private String apId;
    private int frequency, width, centre0, centre1;
    private long seen, refresh;

    void describe(Context context, WifiMonitor.Link link, String bssid, Map<String, String> rows) {
        if (link.apId == null || bssid == null || link.frequencyMhz <= 0
                || context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                    != PackageManager.PERMISSION_GRANTED) return;
        long now = SystemClock.elapsedRealtimeNanos() / 1000;
        if (!link.apId.equals(apId) || link.frequencyMhz != frequency || now >= refresh) {
            apId = link.apId;
            frequency = link.frequencyMhz;
            refresh = now + POLL_US;
            seen = 0;
            WifiManager wifi = context.getApplicationContext().getSystemService(WifiManager.class);
            if (wifi == null) return;
            try {
                for (ScanResult scan : wifi.getScanResults()) {
                    if (scan != null && scan.timestamp > seen && matches(bssid, frequency, scan.BSSID,
                            scan.frequency, scan.timestamp, now)) {
                        seen = scan.timestamp;
                        width = scan.channelWidth;
                        centre0 = scan.centerFreq0;
                        centre1 = scan.centerFreq1;
                    }
                }
            } catch (RuntimeException unavailable) {
                // Location may be revoked while the screen is visible.
                seen = 0;
                return;
            }
        }
        if (!recent(seen, now)) return;
        String bandwidth = width(width);
        if (bandwidth == null) return;
        rows.put("AP channel width", bandwidth + " · scan " + (now - seen) / 1_000_000 + " s ago");
        if (centre0 > 0) rows.put("AP centre frequency", centre0
            + (width == ScanResult.CHANNEL_WIDTH_80MHZ_PLUS_MHZ && centre1 > 0 ? " + " + centre1 : "") + " MHz");
    }

    private static boolean recent(long seen, long now) {
        return seen > 0 && seen <= now && now - seen <= MAX_AGE_US;
    }

    static boolean matches(String current, int frequency, String observed, int observedFrequency,
                           long seen, long now) {
        return current != null && current.equalsIgnoreCase(observed) && frequency > 0
            && frequency == observedFrequency && recent(seen, now);
    }

    static String width(int code) {
        switch (code) {
            case ScanResult.CHANNEL_WIDTH_20MHZ: return "20 MHz";
            case ScanResult.CHANNEL_WIDTH_40MHZ: return "40 MHz";
            case ScanResult.CHANNEL_WIDTH_80MHZ: return "80 MHz";
            case ScanResult.CHANNEL_WIDTH_160MHZ: return "160 MHz";
            case ScanResult.CHANNEL_WIDTH_80MHZ_PLUS_MHZ: return "80 + 80 MHz";
            default:
                return Build.VERSION.SDK_INT >= 33 && code == ScanResult.CHANNEL_WIDTH_320MHZ
                    ? "320 MHz" : null;
        }
    }
}
