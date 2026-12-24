package com.asva.wifisurvey;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Pending measurements on one straight walk between two user-marked positions.
 * The radio values are observed. Only their positions are estimated. Keep this
 * buffer separate from the survey until the user supplies the second anchor.
 */
final class WalkSegment {
    private static final Pattern ID = Pattern.compile("ap-[0-9a-f]{64}");
    private static final long MAX_SCAN_AGE_MS = 15_000;
    private final double startX, startY;
    private final long startElapsed;
    private final int capacity;
    private final List<Observation> readings = new ArrayList<>();
    private final Set<String> seenScans = new HashSet<>();
    private final List<Long> stepTimes = new ArrayList<>();
    private boolean stepOverflow;
    private FreshScan.Point lastLink;

    private static final class Observation {
        final FreshScan.Point point;
        final long elapsed;
        final boolean nearby;

        Observation(FreshScan.Point point, long elapsed, boolean nearby) {
            this.point = point;
            this.elapsed = elapsed;
            this.nearby = nearby;
        }
    }

    static final class Placed {
        final double x, y;
        final String ap;
        final int mhz, dbm;
        final long time;
        final boolean nearby, bySteps;

        private Placed(Observation observation, double x, double y, boolean bySteps) {
            this.x = x;
            this.y = y;
            ap = observation.point.ap;
            mhz = observation.point.mhz;
            dbm = observation.point.dbm;
            time = observation.point.time;
            nearby = observation.nearby;
            this.bySteps = bySteps;
        }
    }

    WalkSegment(double x, double y, long startElapsed) {
        this(x, y, startElapsed, WalkStore.MAX_SAMPLES);
    }

    WalkSegment(double x, double y, long startElapsed, int capacity) {
        if (!validAnchor(x, y) || startElapsed < 0) throw new IllegalArgumentException("Invalid start");
        startX = x;
        startY = y;
        this.startElapsed = startElapsed;
        this.capacity = Math.max(0, Math.min(capacity, WalkStore.MAX_SAMPLES));
    }

    private static boolean validAnchor(double x, double y) {
        return Math.abs(x) <= 10_000 && Math.abs(y) <= 10_000;
    }

    int size() { return readings.size(); }
    int steps() { return stepTimes.size(); }
    boolean full() { return size() >= capacity; }

    void step(long elapsedMs) {
        if (elapsedMs <= startElapsed || (steps() > 0 && elapsedMs <= stepTimes.get(steps() - 1))) return;
        if (steps() == WalkStore.MAX_SAMPLES) stepOverflow = true;
        else stepTimes.add(elapsedMs);
    }

    /** Link polls have no observation timestamp. A speed-only change can still be cached RSSI. */
    void link(WifiMonitor.Link radio, long elapsedMs, long wallMs) {
        if (full() || elapsedMs < startElapsed || wallMs < 0) return;
        if (radio == null) {
            lastLink = null;
            return;
        }
        if (!WalkStore.valid(radio)) return;
        if (lastLink != null && lastLink.ap.equals(radio.apId) && lastLink.mhz == radio.frequencyMhz
                && lastLink.dbm == radio.rssiDbm) return;
        lastLink = new FreshScan.Point(radio.apId, radio.frequencyMhz, radio.rssiDbm, wallMs);
        readings.add(new Observation(lastLink, elapsedMs, false));
    }

    /** Restore each AP's measurement time on the elapsed clock, independent of delivery order. */
    void scan(List<FreshScan.Point> results, long elapsedMs, long wallMs) {
        if (results == null || elapsedMs < startElapsed) return;
        for (FreshScan.Point p : results) {
            if (full()) break;
            if (p == null || p.time < 0 || p.time > wallMs || p.ap == null || !ID.matcher(p.ap).matches()
                    || p.mhz < 2300 || p.mhz > 7125 || p.dbm <= -127 || p.dbm >= 0) continue;
            long age = wallMs - p.time;
            if (age > MAX_SCAN_AGE_MS || age > elapsedMs - startElapsed) continue;
            if (seenScans.add(p.ap + "/" + p.mhz + "/" + p.time)) readings.add(new Observation(p, elapsedMs - age, true));
        }
    }

    boolean usesSteps(long endElapsed) {
        return !stepOverflow && steps() >= 3 && stepTimes.get(steps() - 1) <= endElapsed;
    }

    /**
     * Assume equal strides, holding position during pauses. With fewer than three
     * detections or an incomplete step history, assume constant speed instead.
     * Return only recorded signals, in measurement order, without adding endpoints.
     */
    List<Placed> place(double endX, double endY, long endElapsed) {
        if (!validAnchor(endX, endY) || endElapsed <= startElapsed) return Collections.emptyList();
        boolean bySteps = usesSteps(endElapsed);
        List<Observation> ordered = new ArrayList<>(readings);
        ordered.sort(Comparator.comparingLong(r -> r.elapsed));
        List<Placed> placed = new ArrayList<>();
        int completed = 0;
        for (Observation r : ordered) {
            if (r.elapsed > endElapsed) break;
            while (bySteps && completed < steps() && stepTimes.get(completed) <= r.elapsed) completed++;
            double progress = bySteps ? (double) completed / steps()
                : (double) (r.elapsed - startElapsed) / (endElapsed - startElapsed);
            // Keep shared anchors identical even across a sign change and fractional metres.
            double x = progress == 1 ? endX : startX + progress * (endX - startX);
            double y = progress == 1 ? endY : startY + progress * (endY - startY);
            placed.add(new Placed(r, x, y, bySteps));
        }
        return placed;
    }
}
