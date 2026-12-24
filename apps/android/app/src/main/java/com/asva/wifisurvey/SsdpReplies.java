package com.asva.wifisurvey;

import java.net.DatagramPacket;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Bounded, per-search collection of advertised IPv4 peers. All payloads are untrusted. */
final class SsdpReplies {
    static final int MAX_BYTES = 4096;
    private static final String GENERIC = "UPnP device";
    private final HomeLink link;
    private final Map<String, String> candidates = new LinkedHashMap<>();
    private final Set<String> sent = new HashSet<>();

    SsdpReplies(InetAddress phone, int prefix) {
        if (prefix < 1 || prefix > 31) throw new IllegalArgumentException("Expected a link with peers");
        link = new HomeLink(phone, prefix);
    }

    boolean full() { return candidates.size() == DeviceInventory.LIMIT; }

    void offer(DatagramPacket packet) {
        InetAddress sender = packet.getAddress();
        if (!link.containsPeer(sender) || packet.getLength() > MAX_BYTES) return;
        String host = sender.getHostAddress();
        if (sent.contains(host) || (full() && !candidates.containsKey(host))) return;
        String label = parse(new String(packet.getData(), packet.getOffset(),
            packet.getLength(), StandardCharsets.US_ASCII));
        if (label == null) return;
        // Devices often advertise a root, a UUID and many types in arbitrary order.
        if (!candidates.containsKey(host) || GENERIC.equals(candidates.get(host))) {
            candidates.put(host, label);
        }
    }

    List<DeviceInventory.Client> drain() {
        List<DeviceInventory.Client> fresh = new ArrayList<>();
        for (Map.Entry<String, String> peer : candidates.entrySet()) {
            if (sent.add(peer.getKey())) fresh.add(new DeviceInventory.Client(peer.getValue(),
                peer.getKey(), DeviceInventory.UNKNOWN, "", -1, false));
        }
        return fresh;
    }

    // Only the packet source establishes an address. Never trust LOCATION, SERVER or UUID as identity.
    private static String parse(String payload) {
        if (payload.indexOf('\0') >= 0) return null;
        String message = payload.replace("\r\n", "\n");
        if (message.indexOf('\r') >= 0 || !message.endsWith("\n\n")
                || message.indexOf("\n\n") != message.length() - 2) return null;
        String[] lines = message.split("\n", 66);
        if (!lines[0].matches("(?i)HTTP/1\\.[01] +200 +OK *")) return null;
        String target = null;
        boolean usn = false;
        for (int i = 1; i < lines.length; i++) {
            if (lines[i].isEmpty()) {
                return i == lines.length - 2 && target != null && usn ? label(target) : null;
            }
            int colon = lines[i].indexOf(':');
            if (colon < 1) return null;
            String name = lines[i].substring(0, colon);
            String value = lines[i].substring(colon + 1).trim();
            if (name.equalsIgnoreCase("ST")) {
                if (target != null || !value.matches("[!-~]+:[!-~]+")) return null;
                target = value.toLowerCase(Locale.ROOT);
            } else if (name.equalsIgnoreCase("USN")) {
                if (usn || !value.matches("(?i)uuid:[!-~]+")) return null;
                usn = true;
            }
        }
        return null;
    }

    private static String label(String type) {
        if (type.equals("roku:ecp")) return "Roku player";
        if (!type.startsWith("urn:")) return GENERIC;
        if (type.contains(":device:internetgatewaydevice:")) return "UPnP gateway";
        if (type.contains(":device:mediarenderer:")) return "Media renderer";
        if (type.contains(":device:mediaserver:")) return "Media server";
        if (type.contains(":device:printer:")) return "UPnP printer";
        if (type.contains(":device:zoneplayer:")) return "Network speaker";
        if (type.contains(":service:dial:")) return "Casting device";
        return GENERIC;
    }
}
