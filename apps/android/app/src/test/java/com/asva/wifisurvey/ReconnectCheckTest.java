package com.asva.wifisurvey;

import static org.junit.Assert.*;
import java.util.LinkedHashSet;
import java.util.Set;
import org.junit.Test;

/** Documentation addresses stand in for responses from three completed searches. */
public class ReconnectCheckTest {
    private static final String A = "192.0.2.10", B = "192.0.2.11", C = "192.0.2.12";

    @Test public void onlyOneAddressDisappearedAndReturned() {
        ReconnectCheck check = new ReconnectCheck(Set.of(A, B));
        assertEquals(1, check.disconnected(Set.of(A, C)));
        assertEquals(Set.of(B), check.returned(Set.of(A, B, C)));
    }

    @Test public void reportsEveryReturningCandidateWithoutChoosingOne() {
        ReconnectCheck check = new ReconnectCheck(Set.of(A, B, C));
        assertEquals(3, check.disconnected(Set.of()));
        assertEquals(Set.of(A, C), check.returned(Set.of(A, C)));
    }

    @Test public void neverAttributesASteadyOrNewAddress() {
        ReconnectCheck check = new ReconnectCheck(Set.of(A, B));
        assertTrue(check.returned(Set.of(A, B)).isEmpty());
        assertEquals(0, check.disconnected(Set.of(A, B)));
        assertTrue(check.returned(Set.of(A, B, C)).isEmpty());
        assertEquals(1, check.disconnected(Set.of(A)));
        assertTrue(check.returned(Set.of(A, C)).isEmpty());
    }

    @Test public void takesSnapshotsAndResetsBetweenChecks() {
        Set<String> mutable = new LinkedHashSet<>(Set.of(A, B));
        ReconnectCheck check = new ReconnectCheck(mutable);
        mutable.remove(B);
        assertEquals(1, check.disconnected(mutable));
        mutable.add(B);
        assertEquals(Set.of(B), check.returned(mutable));
        assertEquals(0, check.disconnected(mutable));
        assertTrue(check.returned(mutable).isEmpty());
    }
}
