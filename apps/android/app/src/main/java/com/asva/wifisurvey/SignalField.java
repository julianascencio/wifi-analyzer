package com.asva.wifisurvey;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** A single walk, AP and centre frequency. Coordinates are local metres, +Y up the map. */
final class SignalField {
    static final class Sample {
        final double x, y, height;
        final int dbm;

        Sample(double x, double y, double height, int dbm) {
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(height)
                    || dbm >= 0 || dbm < -127) throw new IllegalArgumentException("Invalid signal point");
            this.x = x;
            this.y = y;
            this.height = height;
            this.dbm = dbm;
        }
    }

    /** Plan-view median for repeated horizontal positions. The 3D view keeps each height. */
    static final class Spot {
        final double x, y, power;

        Spot(Sample a, Sample b) {
            x = a.x;
            y = a.y;
            power = (a.dbm + b.dbm) / 2.0;
        }
    }

    final List<Sample> samples;
    final List<Spot> spots;
    final Sample last;
    final double angle, minX, maxX, minY, maxY;
    private final List<Spot> hull;
    private String guidance;

    SignalField(List<Sample> readings) {
        samples = Collections.unmodifiableList(new ArrayList<>(readings));
        last = samples.isEmpty() ? null : samples.get(samples.size() - 1);
        List<Sample> sorted = new ArrayList<>(samples);
        sorted.sort(Comparator.comparingDouble((Sample p) -> p.x)
            .thenComparingDouble(p -> p.y).thenComparingInt(p -> p.dbm));
        List<Spot> unique = new ArrayList<>();
        for (int i = 0; i < sorted.size();) {
            Sample a = sorted.get(i);
            int end = i + 1;
            while (end < sorted.size() && sorted.get(end).x == a.x && sorted.get(end).y == a.y) end++;
            unique.add(new Spot(sorted.get((i + end - 1) / 2), sorted.get((i + end) / 2)));
            i = end;
        }
        minX = sorted.isEmpty() ? 0 : sorted.get(0).x;
        maxX = sorted.isEmpty() ? 0 : sorted.get(sorted.size() - 1).x;
        double bottom = Double.POSITIVE_INFINITY, top = Double.NEGATIVE_INFINITY;
        for (Spot p : unique) {
            bottom = Math.min(bottom, p.y);
            top = Math.max(top, p.y);
        }
        minY = sorted.isEmpty() ? 0 : bottom;
        maxY = sorted.isEmpty() ? 0 : top;
        spots = Collections.unmodifiableList(unique);
        hull = boundary(unique);
        angle = gradient();
    }

    String direction() { return guidance; }

    private static double cross(Spot a, Spot b, double x, double y) {
        return (b.x - a.x) * (y - a.y) - (b.y - a.y) * (x - a.x);
    }

    // Monotone chain. Interpolation stays within the surveyed convex hull.
    private static List<Spot> boundary(List<Spot> sorted) {
        List<Spot> outline = new ArrayList<>();
        for (int pass = 0; pass < 2; pass++) {
            int start = outline.size();
            for (int i = 0; i < sorted.size(); i++) {
                Spot c = sorted.get(pass == 0 ? i : sorted.size() - i - 1);
                int n = outline.size();
                while (n >= start + 2 && cross(outline.get(n - 2), outline.get(n - 1), c.x, c.y) <= 0) {
                    outline.remove(--n);
                }
                outline.add(c);
            }
            if (!outline.isEmpty()) outline.remove(outline.size() - 1);
        }
        return outline;
    }

    boolean hasArea() { return hull.size() >= 3; }

    /** Bounded IDW over median power in dBm. Unknown cells return NaN. */
    double estimate(double x, double y) {
        double total = 0, weight = 0;
        int nearby = 0;
        for (int i = 0; i < spots.size(); i++) {
            Spot p = spots.get(i);
            double dx = x - p.x, dy = y - p.y, d2 = dx * dx + dy * dy;
            if (d2 == 0) return p.power;
            if (d2 > 16) continue;
            total += p.power / d2;
            weight += 1 / d2;
            nearby++;
        }
        if (!hasArea() || nearby < 3) return Double.NaN;
        for (int i = 0; i < hull.size(); i++) {
            if (cross(hull.get(i), hull.get((i + 1) % hull.size()), x, y) < 0) return Double.NaN;
        }
        return total / weight;
    }

    private double unavailable(String message) {
        guidance = message;
        return Double.NaN;
    }

    /** Local plane slope. Screening thresholds are heuristics, not radio bearings. */
    private double gradient() {
        List<Spot> local = new ArrayList<>();
        double x = 0, y = 0, z = 0, low = 0, high = -128, current = 0;
        for (Spot p : spots) {
            double distance = Math.hypot(p.x - last.x, p.y - last.y);
            if (distance > 6) continue;
            if (distance == 0) current = p.power;
            local.add(p);
            x += p.x;
            y += p.y;
            z += p.power;
            low = Math.min(low, p.power);
            high = Math.max(high, p.power);
        }
        int n = local.size();
        if (n < 5) return unavailable("For direction, sample five nearby spots in a broad loop.");
        x /= n;
        y /= n;
        z /= n;
        double xx = 0, yy = 0, xy = 0, xz = 0, yz = 0, zz = 0;
        for (Spot p : local) {
            double a = p.x - x, b = p.y - y, c = p.power - z;
            xx += a * a;
            yy += b * b;
            xy += a * b;
            xz += a * c;
            yz += b * c;
            zz += c * c;
        }
        double det = xx * yy - xy * xy, trace = xx + yy;
        if (trace < 0.25 * n || det < 0.04 * trace * trace) {
            return unavailable("Spread out across the map. Add a point off the line.");
        }
        if (high - low < 6) return unavailable("Similar signal nearby. No clear direction.");
        double dx = (yy * xz - xy * yz) / det;
        double dy = (xx * yz - xy * xz) / det;
        double rSquared = (dx * xz + dy * yz) / zz;
        if (rSquared < 0.65) return unavailable("Readings vary. Repeat the loop for a clearer trend.");
        if (high - current < 3) return unavailable("Near the strongest nearby reading. No arrow needed.");
        int support = 0;
        for (Spot p : local) {
            double a = p.x - last.x, b = p.y - last.y;
            if (p.power >= current + 3 && a * dx + b * dy >= 0.5 * Math.hypot(a, b) * Math.hypot(dx, dy)) {
                support++;
            }
        }
        if (support < 2) return unavailable("More readings toward stronger signal are needed.");
        double bearing = Math.atan2(dy, dx);
        String[] names = {"right", "upper right", "up", "upper left", "left", "lower left", "down", "lower right"};
        guidance = "Stronger signal trends " + names[(int) Math.round(bearing * 4 / Math.PI) & 7]
            + " on the map from the last reading.";
        return bearing;
    }
}
