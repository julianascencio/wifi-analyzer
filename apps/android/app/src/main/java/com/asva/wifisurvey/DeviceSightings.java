package com.asva.wifisurvey;

import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.StringJoiner;

/** One transient view of a single Wi-Fi link. IP matches are not identity or association evidence. */
final class DeviceSightings {
    enum Source {
        MDNS("mDNS"), SSDP("SSDP"), PING("Ping");
        final String label;
        Source(String label) { this.label = label; }
    }

    static final class Seen {
        private final EnumSet<Source> sources = EnumSet.noneOf(Source.class);
        private int priority;
        DeviceInventory.Client client;

        boolean include(DeviceInventory.Client next, Source source) {
            boolean changed = sources.add(source);
            int rank = source == Source.PING ? 1 : source == Source.SSDP ? 3
                : next.label.equals("Unnamed service") ? 2 : 4;
            if (rank <= priority) return changed;
            priority = rank;
            client = next;
            return true;
        }

        String evidence() {
            StringJoiner names = new StringJoiner(" · ");
            for (Source source : sources) names.add(source.label);
            return names.toString();
        }
    }

    private final Map<String, Seen> peers = new LinkedHashMap<>();
    private Seen router;

    boolean add(DeviceInventory.Client client, Source source, String gateway) {
        if (client.ip.equals(gateway)) {
            if (router == null) router = new Seen();
            return router.include(client, source);
        }
        if (size() >= DeviceInventory.LIMIT && !peers.containsKey(client.ip)) return false;
        return peers.computeIfAbsent(client.ip, ip -> new Seen()).include(client, source);
    }

    Seen get(String ip) { return peers.get(ip); }
    int size() { return peers.size(); }
    boolean isEmpty() { return peers.isEmpty() && router == null; }
    Collection<Seen> values() { return peers.values(); }
    String gatewayEvidence() { return router == null ? "" : router.evidence(); }

    void clear() {
        peers.clear();
        router = null;
    }
}
