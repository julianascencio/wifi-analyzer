package com.asva.wifisurvey;

import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;

/** One transient view of a single Wi-Fi link. IP matches are not identity or association evidence. */
final class DeviceSightings {
    enum Source {
        MDNS("mDNS"), SSDP("SSDP"), PING("Ping"), PTR("Local name");
        final String label;
        Source(String label) { this.label = label; }
    }

    static final class Seen {
        private final EnumSet<Source> sources = EnumSet.noneOf(Source.class);
        private final Set<String> services = new LinkedHashSet<>();
        private final Map<String, String> descriptions = new LinkedHashMap<>();
        private final Set<String> models = new LinkedHashSet<>();
        private final Set<String> makers = new LinkedHashSet<>();
        private final Set<String> aliases = new LinkedHashSet<>();
        private int priority;
        private long pingMicros = -1;
        private String hostname = "", upnp = "";
        final long firstSeen = System.currentTimeMillis();
        long lastSeen = firstSeen;
        DeviceInventory.Client client;

        private static boolean collect(Set<String> values, String value) {
            return !value.isEmpty() && values.size() < 24 && values.add(value);
        }

        // DNS-SD can report an address first and resolve the same instance's port later.
        private boolean describe(PeerService service) {
            String key = service.type + "/" + service.instance + "/";
            if (service.port == 0) {
                for (String known : descriptions.keySet()) if (known.startsWith(key)) return false;
            } else {
                descriptions.remove(key + "0");
            }
            return descriptions.size() < 24
                && descriptions.putIfAbsent(key + service.port, service.description()) == null;
        }

        boolean include(DeviceInventory.Client next, Source source) {
            boolean changed = sources.add(source);
            int rank;
            if (source == Source.PING) {
                rank = 1;
                if (next.pingMicros >= 0 && next.pingMicros != pingMicros) {
                    pingMicros = next.pingMicros;
                    changed = true;
                }
            } else if (source == Source.PTR) {
                rank = 4;
                hostname = next.label;
            } else if (source == Source.SSDP) {
                rank = 3;
                upnp = next.label;
            } else {
                PeerService service = next.service;
                rank = next.label.equals("Unnamed service") ? 2 : 5;
                if (rank == 5 && (service != null || aliases.isEmpty())) changed |= collect(aliases, next.label);
                if (service != null) {
                    changed |= collect(services, service.kind());
                    changed |= describe(service);
                    changed |= collect(models, service.model);
                    changed |= collect(makers, service.maker);
                    if (!service.friendly.isEmpty()) rank = 6;
                }
            }
            // Looking up a cached name does not constitute a fresh device response.
            if (source != Source.PTR) lastSeen = System.currentTimeMillis();
            if (rank <= priority) return changed;
            priority = rank;
            client = next;
            return true;
        }

        String evidence() {
            StringJoiner names = new StringJoiner(" · ");
            for (Source source : sources) if (source != Source.PTR) names.add(source.label);
            return names.toString();
        }

        String latency() {
            if (pingMicros < 0) return "";
            return pingMicros < 100 ? "<0.1 ms" : String.format(Locale.ROOT, "%.1f ms", pingMicros / 1000.0);
        }

        boolean named() { return priority >= 4; }
        boolean pinged() { return sources.contains(Source.PING); }

        String title(DeviceInventory.Client saved) {
            if (named()) return client.label;
            if (saved != null && !saved.label.equals("Unnamed device")) return saved.label;
            if (!upnp.isEmpty()) return upnp;
            if (!models.isEmpty()) return models.iterator().next();
            return "Device " + client.ip.substring(client.ip.lastIndexOf('.') + 1);
        }

        String subtitle(DeviceInventory.Client saved) {
            if (!named() && saved != null && !saved.label.equals("Unnamed device"))
                return (saved.imported ? "Router name" : "Saved name") + " for this IP · verify";
            if (!models.isEmpty()) return String.join(" · ", models);
            if (!services.isEmpty()) return String.join(" · ", services);
            if (!hostname.isEmpty()) return "Local name";
            if (!upnp.isEmpty()) return "Advertised device type";
            return named() ? "Advertised name" : "No name shared";
        }

        Map<String, String> facts() {
            Map<String, String> values = new LinkedHashMap<>();
            values.put("IPv4 address", client.ip);
            values.put("Detected by", evidence());
            if (!latency().isEmpty()) values.put("Ping round trip", latency() + " · one reply");
            if (!hostname.isEmpty()) values.put("Local name", hostname);
            if (!aliases.isEmpty()) values.put("Advertised names", String.join("\n", aliases));
            if (!upnp.isEmpty()) values.put("UPnP device type", upnp);
            if (!makers.isEmpty()) values.put("Reported maker", String.join(" · ", makers));
            if (!models.isEmpty()) values.put("Reported model", String.join(" · ", models));
            if (!descriptions.isEmpty()) values.put("Advertised services", String.join("\n\n", descriptions.values()));
            return values;
        }
    }

    private final Map<String, Seen> peers = new LinkedHashMap<>();
    private Seen router;

    boolean add(DeviceInventory.Client client, Source source, String gateway) {
        if (source == Source.PTR) {
            // A name can only enrich an address already observed in this session.
            Seen existing = client.ip.equals(gateway) ? router : get(client.ip);
            return existing != null && existing.include(client, source);
        }
        if (client.ip.equals(gateway)) {
            if (router == null) router = new Seen();
            return router.include(client, source);
        }
        if (size() >= DeviceInventory.LIMIT && !peers.containsKey(client.ip)) return false;
        return peers.computeIfAbsent(client.ip, ip -> new Seen()).include(client, source);
    }

    Seen get(String ip) { return peers.get(ip); }
    Seen gateway() { return router; }
    int size() { return peers.size(); }
    boolean isEmpty() { return peers.isEmpty() && router == null; }
    Collection<Seen> values() { return peers.values(); }
    String gatewayEvidence() { return router == null ? "" : router.evidence(); }

    void clear() {
        peers.clear();
        router = null;
    }
}
