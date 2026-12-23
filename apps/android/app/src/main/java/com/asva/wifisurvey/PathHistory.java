package com.asva.wifisurvey;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Positions are user labels, never an inferred network topology. */
final class PathHistory {
    static final int MODEM = 0, WAVLINK = 1, FIRST_APARTMENT = 2;
    static final long WINDOW_MS = 60 * 60 * 1000L;
    static final String HEADER = "schema_version,timestamp_utc,point,ap_id,frequency_mhz,"
        + "rssi_dbm,link_mbps,download_mbps,https_ms,timed_bytes,evidence,source\n";
    private final List<Reading> rows = new ArrayList<>();

    static String name(int point) {
        if (point == MODEM) return "Main modem";
        if (point == WAVLINK) return "Wavlink";
        return "Apartment " + (point - 1);
    }

    static String band(int mhz) {
        if (mhz >= 2400 && mhz <= 2500) return "2.4 GHz";
        if (mhz >= 4900 && mhz < 5925) return "5 GHz";
        if (mhz >= 5925 && mhz <= 7125) return "6 GHz";
        return mhz > 0 ? mhz + " MHz" : "—";
    }

    static final class Reading {
        final long time;
        final int point, mhz, dbm, link;
        final String ap;
        final double mbps, latency;
        final long bytes;

        Reading(long time, int point, String ap, int mhz, int dbm, int link,
                double mbps, double latency, long bytes) {
            if (point < 0 || ap == null || !ap.matches("ap-[0-9a-f]{64}")
                    || mhz <= 0 || dbm > 0 || dbm < -126 || link < 0
                    || !Double.isFinite(mbps) || mbps <= 0
                    || !Double.isFinite(latency) || latency < 0 || bytes <= 0) {
                throw new IllegalArgumentException("Invalid path test");
            }
            this.time = time;
            this.point = point;
            this.ap = ap;
            this.mhz = mhz;
            this.dbm = dbm;
            this.link = link;
            this.mbps = mbps;
            this.latency = latency;
            this.bytes = bytes;
        }

        String csv() {
            return "1," + Instant.ofEpochMilli(time) + "," + name(point) + "," + ap + "," + mhz
                + "," + (dbm == 0 ? "" : dbm) + "," + (link == 0 ? "" : link)
                + "," + mbps + "," + latency + "," + bytes + ",measured,android-https-v1\n";
        }

        static Reading parse(String line) {
            String[] parts = line.split(",", -1);
            if (parts.length != 12 || !parts[0].equals("1")) {
                throw new IllegalArgumentException("Unknown path format");
            }
            int point = parts[2].equals(name(MODEM)) ? MODEM : parts[2].equals(name(WAVLINK))
                ? WAVLINK : 1 + Integer.parseInt(parts[2].substring("Apartment ".length()));
            return new Reading(Instant.parse(parts[1]).toEpochMilli(), point, parts[3],
                Integer.parseInt(parts[4]), parts[5].isEmpty() ? 0 : Integer.parseInt(parts[5]),
                parts[6].isEmpty() ? 0 : Integer.parseInt(parts[6]), Double.parseDouble(parts[7]),
                Double.parseDouble(parts[8]), Long.parseLong(parts[9]));
        }
    }

    static final class Summary {
        final Reading last;
        final int count;
        final double median;
        final boolean fresh;

        Summary(Reading last, double[] speeds, int count, boolean fresh) {
            this.last = last;
            this.count = count;
            Arrays.sort(speeds, 0, count);
            median = (speeds[(count - 1) / 2] + speeds[count / 2]) / 2;
            this.fresh = fresh;
        }
    }

    void add(Reading row) { rows.add(row); }
    boolean isEmpty() { return rows.isEmpty(); }

    // Only the most recent uninterrupted set at this point, on one AP and channel.
    Summary summary(int point, long now) {
        double[] speeds = new double[3];
        int n = 0;
        Reading last = null;
        for (int i = rows.size() - 1; i >= 0 && n < speeds.length; i--) {
            Reading row = rows.get(i);
            if (row.point != point) continue;
            if (last == null) last = row;
            else if (!row.ap.equals(last.ap) || row.mhz != last.mhz
                    || row.time > now || now - row.time > WINDOW_MS) break;
            speeds[n++] = row.mbps;
        }
        if (last == null) return null;
        return new Summary(last, speeds, n, now >= last.time && now - last.time <= WINDOW_MS);
    }

    String csv() {
        StringBuilder text = new StringBuilder(HEADER);
        for (Reading row : rows) text.append(row.csv());
        return text.toString();
    }

    static PathHistory restore(String saved) {
        PathHistory history = new PathHistory();
        if (!saved.startsWith(HEADER)) throw new IllegalArgumentException("Unknown path format");
        for (String line : saved.substring(HEADER.length()).split("\n")) {
            if (!line.isEmpty()) history.add(Reading.parse(line));
        }
        return history;
    }

    static String speed(double mbps) {
        if (mbps < 0.1) return "<0.1";
        return String.format(Locale.ROOT, mbps < 100 ? "%.1f" : "%.0f", mbps);
    }
}
