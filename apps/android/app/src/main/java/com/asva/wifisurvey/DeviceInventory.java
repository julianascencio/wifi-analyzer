package com.asva.wifisurvey;

import static com.asva.wifisurvey.PathHistory.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** One property list, never an assertion of current association. IP is only a list key. */
final class DeviceInventory {
    static final int UNKNOWN = -1, ASSUMED = -2, LIMIT = 256;
    final Map<String, Client> clients = new LinkedHashMap<>();
    final Map<Integer, Integer> uplinks = new HashMap<>();

    static final class Client {
        final String label, ip, vendor;
        final double mbps; // -1 when no reported rate was supplied
        final int via;
        final boolean imported;
        // Only carried by discovery events. Saved rows never serialize transport data.
        final PeerService service;
        final long pingMicros;

        Client(String label, String ip, int via, String vendor, double mbps, boolean imported) {
            this(label, ip, via, vendor, mbps, imported, null, -1);
        }

        static Client ping(String ip, long micros) {
            return new Client("Unnamed device", ip, UNKNOWN, "", -1, false, null, micros);
        }

        static Client advertised(String ip, PeerService service) {
            return new Client(service.label(), ip, UNKNOWN, "", -1, false, service, -1);
        }

        private Client(String label, String ip, int via, String vendor, double mbps,
                       boolean imported, PeerService service, long pingMicros) {
            this.service = service;
            this.pingMicros = pingMicros;
            this.label = clean(label);
            this.ip = ip.trim();
            this.vendor = clean(vendor);
            this.via = via;
            this.mbps = mbps;
            this.imported = imported;
            if (this.label.isEmpty() || via < UNKNOWN || via > 100)
                throw new IllegalArgumentException("Enter a name and a valid stop.");
            if (!unicast(this.ip)) throw new IllegalArgumentException("Enter a valid IPv4 address.");
            if (!Double.isFinite(mbps) || (mbps < 0 && mbps != -1))
                throw new IllegalArgumentException("Invalid reported rate.");
        }

        private static String clean(String value) {
            String trimmed = value.trim();
            if (trimmed.length() > 80 || trimmed.matches("(?s).*[\\p{Cntrl}\\p{Cf}].*"))
                throw new IllegalArgumentException("Use up to 80 plain characters.");
            return trimmed;
        }
    }

    private static boolean unicast(String ip) {
        String[] parts = ip.split("\\.", -1);
        if (parts.length != 4) return false;
        for (String p : parts) {
            if (!p.matches("0|[1-9][0-9]{0,2}") || Integer.parseInt(p) > 255) return false;
        }
        int first = Integer.parseInt(parts[0]);
        return first > 0 && first != 127 && first < 224;
    }

    String trace(int via) {
        if (via == UNKNOWN) return "Access point unknown";
        if (via == MODEM) return name(MODEM);
        if (via == WAVLINK) return "Wavlink → Main modem";
        int parent = uplinks.getOrDefault(via, ASSUMED);
        String route = name(via) + " → ";
        if (parent == UNKNOWN) return route + "Unknown uplink";
        if (parent == MODEM) return route + name(MODEM);
        return route + trace(WAVLINK) + (parent == ASSUMED ? " (assumed)" : "");
    }

    /** Only label the phone via one unambiguous recent stop, never by IP alone. */
    static int match(PathHistory history, int stops, String apId, long now) {
        if (apId == null) return UNKNOWN;
        int found = UNKNOWN;
        for (int i = 0; i < stops; i++) {
            Summary sample = history.summary(i, now);
            if (sample == null || !sample.fresh || !sample.last.ap.equals(apId)) continue;
            if (found != UNKNOWN) return UNKNOWN;
            found = i;
        }
        return found;
    }

    String counts() {
        Map<Integer, Integer> counts = new java.util.TreeMap<>();
        for (Client device : clients.values()) counts.merge(device.via, 1, Integer::sum);
        StringBuilder text = new StringBuilder();
        for (Map.Entry<Integer, Integer> entry : counts.entrySet()) {
            if (text.length() > 0) text.append("   ·   ");
            text.append(entry.getKey() == UNKNOWN ? "Unknown" : name(entry.getKey()))
                .append("  ").append(entry.getValue());
        }
        return text.toString();
    }

    void put(Client client) {
        if (clients.size() >= LIMIT && !clients.containsKey(client.ip))
            throw new IllegalArgumentException("The saved list holds up to 256 IPs.");
        clients.put(client.ip, client);
    }

    // Replace only imported entries, keeping manual corrections even on address collisions.
    DeviceInventory withSnapshot(List<Client> entries) {
        DeviceInventory next = new DeviceInventory();
        next.uplinks.putAll(uplinks);
        for (Client old : clients.values()) if (!old.imported) next.put(old);
        for (Client entry : entries) if (!next.clients.containsKey(entry.ip)) next.put(entry);
        return next;
    }

    private static int stop(String value) {
        String via = value.trim().toLowerCase(Locale.ROOT);
        if (via.isEmpty() || via.equals("unknown")) return UNKNOWN;
        if (via.equals("main modem") || via.equals("modem")) return MODEM;
        if (via.equals("wavlink")) return WAVLINK;
        if (via.matches("apartment [1-9][0-9]?")) return 1 + Integer.parseInt(via.substring(10));
        throw new IllegalArgumentException("Unknown stop.");
    }

    static List<Client> readCsv(String csv) {
        String[] lines = csv.replaceFirst("^\uFEFF", "").split("\\r?\\n");
        if (lines.length < 2) throw new IllegalArgumentException("A CSV header and clients are required.");
        List<String> header = fields(lines[0].toLowerCase(Locale.ROOT));
        // Common router export headers. Keep explicit name/ip columns authoritative.
        if (new java.util.HashSet<>(header).size() != header.size())
            throw new IllegalArgumentException("Use unique headers including name and ip.");
        alias(header, "name", "device name", "device_name", "hostname", "host name", "nombre");
        alias(header, "ip", "ip address", "ip_address", "ipv4", "ipv4 address", "dirección ip");
        alias(header, "vendor", "manufacturer", "fabricante");
        if (!header.contains("name") || !header.contains("ip"))
            throw new IllegalArgumentException("Use unique headers including name and ip.");
        DeviceInventory snapshot = new DeviceInventory();
        for (int i = 1; i < lines.length; i++) {
            if (lines[i].trim().isEmpty()) continue;
            try {
                List<String> row = fields(lines[i]);
                if (row.size() != header.size()) throw new IllegalArgumentException();
                String rate = get(row, header, "mbps");
                double mbps = rate.isEmpty() ? -1 : Double.parseDouble(rate);
                if (!rate.isEmpty() && mbps < 0) throw new IllegalArgumentException();
                Client item = new Client(get(row, header, "name"), get(row, header, "ip"),
                    stop(get(row, header, "via")), get(row, header, "vendor"), mbps, true);
                if (snapshot.clients.containsKey(item.ip)) throw new IllegalArgumentException();
                snapshot.put(item);
            } catch (IllegalArgumentException error) {
                throw new IllegalArgumentException("Check CSV line " + (i + 1)
                    + ". Use unique IPv4 addresses and valid field values.");
            }
        }
        if (snapshot.clients.isEmpty()) throw new IllegalArgumentException("The list is empty.");
        return new ArrayList<>(snapshot.clients.values());
    }

    private static void alias(List<String> header, String field, String... names) {
        if (header.contains(field)) return;
        for (String name : names) {
            int i = header.indexOf(name);
            if (i >= 0) {
                header.set(i, field);
                return;
            }
        }
    }

    private static String get(List<String> row, List<String> header, String column) {
        int i = header.indexOf(column);
        return i < 0 ? "" : row.get(i);
    }

    // One line per device. Quoted commas and doubled quotes are supported.
    private static List<String> fields(String line) {
        List<String> fields = new ArrayList<>();
        StringBuilder part = new StringBuilder();
        boolean quoted = false, closed = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                if (quoted && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    part.append('"');
                    i++;
                } else if (quoted) {
                    quoted = false;
                    closed = true;
                } else if (part.length() == 0 && !closed) {
                    quoted = true;
                } else throw new IllegalArgumentException("Unexpected quote.");
            } else if (c == ',' && !quoted) {
                fields.add(part.toString().trim());
                part.setLength(0);
                closed = false;
            } else {
                if (closed) throw new IllegalArgumentException("Unexpected quoted value.");
                part.append(c);
            }
        }
        if (quoted) throw new IllegalArgumentException("Unclosed quote.");
        fields.add(part.toString().trim());
        return fields;
    }
}
