package com.asva.wifisurvey;

import static com.asva.wifisurvey.PathHistory.*;
import java.util.Locale;

/** Compare user-selected stations. Do not assign a rate to a repeater's upstream radio. */
final class PathAdvice {
    private PathAdvice() { }

    static String describe(PathHistory history, int point, long now) {
        return describe(history, point, now, DeviceInventory.ASSUMED);
    }

    static String describe(PathHistory history, int point, long now, int uplink) {
        Summary here = history.summary(point, now);
        if (here == null) {
            if (point == MODEM) return "Start beside the fiber modem. Connect directly to its Wi-Fi.";
            if (point == WAVLINK) return "Stand beside the Wavlink. Check that the access point (AP) changed.";
            return "Stand beside this extender. Check that the access point (AP) changed.";
        }
        if (!here.fresh) return "Refresh this result. Compare all stops within an hour.";
        String repeat = here.count < 3 ? " Run three tests per stop for a steadier comparison." : "";
        if (point == MODEM) {
            return (weak(here) ? "Weak signal at the modem. Check the phone joined the right Wi-Fi."
                : "This is your reference. Next, connect to the Wavlink and select it below.") + repeat;
        }
        Summary modem = history.summary(MODEM, now);
        if (modem == null || !modem.fresh) return "Test the main modem now for a fresh reference.";
        if (here.last.ap.equals(modem.last.ap)) {
            return "Same AP as the main modem. Reconnect beside the repeater and check the AP ID before comparing.";
        }
        if (point > WAVLINK && uplink == DeviceInventory.UNKNOWN) {
            return compare(here.median, modem.median, "modem")
                + " Set the apartment uplink in Devices to compare the next step.";
        }
        boolean direct = point == WAVLINK || uplink == MODEM;
        Summary parent = direct ? modem : history.summary(WAVLINK, now);
        if (parent == null || !parent.fresh) return "Test the Wavlink before comparing this extender.";
        if (!direct && parent.last.ap.equals(modem.last.ap)) {
            return "The modem and Wavlink used the same AP. Reconnect and retest the Wavlink.";
        }
        if (here.last.ap.equals(parent.last.ap)) {
            return "Same AP as the Wavlink. Check that the phone joined the apartment extender.";
        }
        String from = direct ? "modem" : "Wavlink";
        String change = compare(here.median, parent.median, from);
        if (!direct) change += " " + compare(here.median, modem.median, "modem");
        if (!band(here.last.mhz).equals(band(parent.last.mhz))
                || !band(here.last.mhz).equals(band(modem.last.mhz))) {
            return change + " The Wi-Fi bands differ. Repeat on the same band if possible.";
        }
        if (weak(here)) return change + " Weak phone signal. Move closer and test again." + repeat;
        if (here.count < 3 || parent.count < 3 || modem.count < 3) {
            return change + " Run three tests at each stop before deciding what to move.";
        }
        if (!direct && parent.median <= 0.7 * modem.median) {
            return change + " Speed was already down at the Wavlink. Check its link to the modem first.";
        }
        if (here.median <= 0.7 * parent.median) {
            if (point == WAVLINK) return change + " Try the Wavlink closer to the modem, or test a wired uplink.";
            return change + " Try moving this extender closer to the " + from + ", or test a wired access point.";
        }
        return change + " No large drop at this step. Retest when the slowdown occurs.";
    }

    private static boolean weak(Summary here) {
        return here.last.dbm != 0 && here.last.dbm <= -70;
    }

    private static String compare(double value, double baseline, String label) {
        double pct = 100 * (value / baseline - 1);
        if (Math.abs(pct) < 1) return "Within 1% of the " + label + ".";
        return String.format(Locale.ROOT, "%.0f%% %s than the %s.",
            Math.abs(pct), pct < 0 ? "slower" : "faster", label);
    }
}
