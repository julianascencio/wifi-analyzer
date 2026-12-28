package com.asva.wifisurvey;

import java.util.LinkedHashSet;
import java.util.Set;

/** Compare completed ping responses on the same link. A returning IP is a candidate, never proof of identity. */
final class ReconnectCheck {
    private final Set<String> before;
    private final Set<String> missing = new LinkedHashSet<>();

    ReconnectCheck(Set<String> before) {
        this.before = new LinkedHashSet<>(before);
    }

    int disconnected(Set<String> whileOff) {
        missing.clear();
        missing.addAll(before);
        missing.removeAll(whileOff);
        return missing.size();
    }

    Set<String> returned(Set<String> after) {
        Set<String> candidates = new LinkedHashSet<>(missing);
        candidates.retainAll(after);
        return candidates;
    }
}
