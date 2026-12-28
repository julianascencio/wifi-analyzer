package com.asva.wifisurvey;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Match this phone's fresh foreground scan to one saved spot on one Wi-Fi map. */
final class WifiFingerprint {
    private static final Pattern ID = Pattern.compile("ap-[0-9a-f]{64}");
    private static final int MIN_RADIOS = 3;
    private static final double MAX_ERROR_DB = 8, MIN_GAP_DB = 3, MIN_SPACING_M = 1;
    private final List<Spot> spots = new ArrayList<>();

    static final class Result {
        final boolean found;
        final double x, y;
        final int matched;
        final String message;

        private Result(String message) {
            this.message = message;
            found = false;
            matched = 0;
            x = y = Double.NaN;
        }

        private Result(Candidate best) {
            found = true;
            x = best.spot.x;
            y = best.spot.y;
            matched = best.matched;
            message = "Closest saved spot · " + matched + " radios";
        }
    }

    /** One vote per salted BSSID. Never average across frequencies. */
    private static final class Spot {
        final double x, y;
        final Map<String, Map<Integer, List<Integer>>> radios = new HashMap<>();

        Spot(double x, double y) { this.x = x; this.y = y; }

        void add(String ap, int mhz, int dbm) {
            if (ap == null || !ID.matcher(ap).matches() || mhz < 2300 || mhz > 7125
                    || dbm <= -127 || dbm >= 0) return;
            radios.computeIfAbsent(ap, k -> new HashMap<>())
                .computeIfAbsent(mhz, k -> new ArrayList<>()).add(dbm);
        }

        boolean apart(Spot other) { return Math.hypot(x - other.x, y - other.y) >= MIN_SPACING_M; }
    }

    private static final class Candidate {
        final Spot spot;
        final int matched;
        final double error;

        Candidate(Spot spot, int matched, double sumSquares) {
            this.spot = spot;
            this.matched = matched;
            error = Math.sqrt(sumSquares / matched);
        }
    }

    WifiFingerprint(WalkStore walk) {
        if (walk == null || walk.camera) return;
        Map<String, Spot> grouped = new HashMap<>();
        for (List<WalkStore.Reading> layer : walk.layers().values()) {
            for (WalkStore.Reading r : layer) {
                // Estimated walk positions must never become known reference locations.
                if (!r.nearby || r.placement != WalkStore.DIRECT) continue;
                double x = r.point.x + 0.0, y = r.point.y + 0.0; // Canonicalize signed zero.
                grouped.computeIfAbsent(x + "/" + y, key -> new Spot(x, y)).add(r.ap, r.mhz, r.point.dbm);
            }
        }
        for (Spot spot : grouped.values()) if (spot.radios.size() >= MIN_RADIOS) spots.add(spot);
    }

    int count() { return spots.size(); }

    private static double median(List<Integer> values) {
        Collections.sort(values);
        int n = values.size();
        return (values.get((n - 1) / 2) + values.get(n / 2)) / 2.0;
    }

    /** Only the scan callback establishes freshness. Query observations never update the survey. */
    Result match(List<FreshScan.Point> now) {
        if (count() < 3) return new Result("Scan at three spots at least 1 m apart, with three radios each.");
        Spot scan = new Spot(0, 0);
        if (now != null) {
            for (FreshScan.Point p : now) if (p != null) scan.add(p.ap, p.mhz, p.dbm);
        }
        // A BSSID on multiple channels in this one query is ambiguous.
        scan.radios.values().removeIf(channels -> channels.size() != 1);
        if (scan.radios.size() < MIN_RADIOS) return new Result("Too few radios visible. Try another scan.");

        List<Candidate> ranked = new ArrayList<>();
        for (Spot spot : spots) {
            int matched = 0;
            double sumSquares = 0;
            for (var entry : spot.radios.entrySet()) {
                var observed = scan.radios.get(entry.getKey());
                if (observed == null) continue;
                var channel = observed.entrySet().iterator().next();
                var saved = entry.getValue().get(channel.getKey());
                if (saved == null) continue;
                double delta = median(saved) - median(channel.getValue());
                sumSquares += delta * delta;
                matched++;
            }
            if (matched >= MIN_RADIOS) ranked.add(new Candidate(spot, matched, sumSquares));
        }
        if (ranked.size() < 3) return new Result("Need three saved spots each matching at least three current radios.");
        ranked.sort(Comparator.comparingDouble(c -> c.error));
        Candidate best = ranked.get(0);
        if (!separated(ranked)) return new Result("Add more scan spots at least 1 m apart.");
        if (best.error > MAX_ERROR_DB) return new Result("No close match. Check the floor or add nearby spots.");
        if (ranked.get(1).error - best.error < MIN_GAP_DB)
            return new Result("Several spots look alike. Move a little and scan again.");
        return new Result(best);
    }

    // Narrow corridors are valid. The best spot still needs two spatially distinct alternatives.
    private static boolean separated(List<Candidate> ranked) {
        Spot best = ranked.get(0).spot;
        for (int i = 1; i < ranked.size(); i++) {
            Spot a = ranked.get(i).spot;
            if (!a.apart(best)) continue;
            for (int j = i + 1; j < ranked.size(); j++) {
                Spot b = ranked.get(j).spot;
                if (b.apart(best) && b.apart(a)) return true;
            }
        }
        return false;
    }
}
