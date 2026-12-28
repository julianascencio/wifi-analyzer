package com.asva.wifisurvey;

import static com.asva.wifisurvey.PathHistory.*;
import static org.junit.Assert.*;
import org.junit.Test;

/** All readings in these tests are synthetic inputs to the phone's comparison rules. */
public class PathHistoryTest {
    private static final long NOW = 1_800_000_000_000L;
    private final PathHistory history = new PathHistory();

    private static Reading sample(long time, int point, int ap, int mhz, int dbm, double mbps) {
        return new Reading(time, point, SurveyRow.apId("example", "radio-" + ap), mhz, dbm,
            0, mbps, 24.3, 10_000_000);
    }

    private void three(int point, double median) {
        for (double value : new double[]{median * 1.1, median, median * 0.9}) {
            history.add(sample(NOW, point, point, 5180, -55, value));
        }
    }

    @Test public void keepsOnlyLatestThreeForMedianButExportsAll() {
        history.add(sample(NOW, 0, 0, 5180, -50, 900));
        history.add(sample(NOW, 0, 0, 5180, -52, 200));
        assertEquals(550, history.summary(0, NOW).median, 0.001);
        three(0, 100);
        history.add(sample(NOW, 3, 3, 2412, 0, 13));
        assertEquals(3, history.summary(0, NOW).count);
        assertEquals(100, history.summary(0, NOW).median, 0.001);
        assertEquals(7, history.csv().split("\n").length);
        assertTrue(history.csv().contains(",Apartment 2,"));
        assertTrue(history.csv().contains(",2412,,,13.0,"));
        assertFalse(history.csv().contains("radio-"));
        assertEquals(history.csv(), PathHistory.restore(history.csv()).csv());
        assertTrue(PathHistory.restore(HEADER).isEmpty());
    }

    @Test public void changingApChannelOrTimeStartsNewSet() {
        three(1, 150);
        history.add(sample(NOW, 1, 1, 5200, -60, 120));
        assertEquals(1, history.summary(1, NOW).count);
        history.add(sample(NOW, 1, 2, 5200, -61, 110));
        assertEquals(1, history.summary(1, NOW).count);
        long later = NOW + WINDOW_MS + 1;
        assertFalse(history.summary(1, later).fresh);
        history.add(sample(later, 1, 2, 5200, -61, 100));
        assertEquals(1, history.summary(1, later).count);
        assertFalse(history.summary(1, NOW).fresh);
    }

    @Test public void separatesApartmentsAndPointsToFirstSlowStep() {
        three(0, 400);
        three(1, 120);
        three(2, 60);
        three(3, 100);
        assertEquals(60, history.summary(2, NOW).median, 0.001);
        assertEquals(100, history.summary(3, NOW).median, 0.001);
        assertTrue(PathAdvice.describe(history, 1, NOW).contains("70% slower"));
        String detail = PathAdvice.describe(history, 2, NOW);
        assertTrue(detail.contains("50% slower than the Wavlink"));
        assertTrue(detail.contains("85% slower than the modem"));
        assertTrue(detail.contains("already down at the Wavlink"));
    }

    @Test public void suggestsCheckingApartmentOnlyWhenUpstreamIsComparable() {
        three(0, 400);
        three(1, 360);
        three(2, 60);
        assertTrue(PathAdvice.describe(history, 2, NOW).contains("moving this extender"));
        three(3, 390);
        assertTrue(PathAdvice.describe(history, 3, NOW).contains("No large drop"));
    }

    @Test public void sameApOrMissingBaselineCannotIsolateRepeater() {
        three(2, 20);
        assertTrue(PathAdvice.describe(history, 2, NOW).contains("main modem"));
        three(0, 150);
        assertTrue(PathAdvice.describe(history, 2, NOW).contains("Test the Wavlink"));
        history.add(sample(NOW, 1, 0, 5180, -50, 20));
        assertTrue(PathAdvice.describe(history, 1, NOW).contains("Same AP"));
        assertTrue(PathAdvice.describe(history, 2, NOW).contains("same AP"));
        three(1, 80);
        history.add(sample(NOW, 2, 1, 5180, -50, 20));
        assertTrue(PathAdvice.describe(history, 2, NOW).contains("Same AP as the Wavlink"));
    }

    @Test public void warnsAboutWeakSignalBandAndStaleResults() {
        three(0, 200);
        history.add(sample(NOW, 1, 1, 2412, -60, 40));
        assertTrue(PathAdvice.describe(history, 1, NOW).contains("bands differ"));
        history.add(sample(NOW, 1, 1, 5180, -76, 80));
        assertTrue(PathAdvice.describe(history, 1, NOW).contains("Weak phone signal"));
        assertTrue(PathAdvice.describe(history, 1, NOW + WINDOW_MS + 1).contains("Refresh"));
    }

    @Test public void explicitApartmentUplinkAppliesToAdvice() {
        three(0, 400);
        three(2, 60);
        String direct = PathAdvice.describe(history, 2, NOW, MODEM);
        assertTrue(direct.contains("85% slower than the modem"));
        assertTrue(direct.contains("moving this extender closer to the modem"));
        assertFalse(direct.contains("Wavlink"));
        String unknown = PathAdvice.describe(history, 2, NOW, DeviceInventory.UNKNOWN);
        assertTrue(unknown.contains("Set the apartment uplink"));
        assertFalse(unknown.contains("Wavlink"));
    }

    @Test public void rejectsUnknownFormatUnsafeIdentifiersAndInvalidRates() {
        assertThrows(IllegalArgumentException.class, () -> PathHistory.restore(SurveyRow.HEADER));
        assertThrows(IllegalArgumentException.class,
            () -> new Reading(NOW, 0, "=BAD", 5180, -60, 100, 40, 15, 500));
        assertThrows(IllegalArgumentException.class, () -> sample(NOW, 1, 1, 5180, -60, Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> sample(NOW, 1, 1, 5180, -60, 0));
    }
}
