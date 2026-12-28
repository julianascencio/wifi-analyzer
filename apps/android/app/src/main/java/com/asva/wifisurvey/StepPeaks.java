package com.asva.wifisurvey;

/** Approximate footfalls for progress between two anchors. Never estimates direction or distance. */
final class StepPeaks {
    private double baseline;
    private long previous = -1, lastPeak = -1;
    private boolean armed;

    boolean observe(long ms, float x, float y, float z) {
        double g = Math.sqrt((double) x * x + (double) y * y + (double) z * z);
        if (!Double.isFinite(g) || ms <= previous) return false;
        long dt = ms - previous;
        if (previous < 0 || dt > 500) {
            previous = ms;
            baseline = g;
            armed = true;
            return false;
        }
        previous = ms;
        // Smooth the magnitude (independent of handset orientation) over roughly 0.6 s.
        baseline += (g - baseline) * dt / (600.0 + dt);
        if (g < baseline - 0.25) armed = true;
        if (!armed || g < baseline + 1.15) return false;
        armed = false;
        if (lastPeak >= 0 && ms - lastPeak < 300) return false;
        lastPeak = ms;
        return true;
    }
}
