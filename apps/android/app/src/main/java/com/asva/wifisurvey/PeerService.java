package com.asva.wifisurvey;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;

/** Bounded, self-reported DNS-SD data for the current search. Do not retain arbitrary TXT fields. */
final class PeerService {
    final String type, instance, friendly, model, maker;
    final int port;

    PeerService(String rawType, String instance, int port, Map<String, byte[]> attributes) {
        this.type = normalType(rawType);
        this.instance = plain(instance);
        this.port = port > 0 && port <= 65535 ? port : 0;
        friendly = attribute(attributes, "fn", "friendlyname");
        model = attribute(attributes, "model", "usb_mdl", "ty", "md", "am");
        maker = attribute(attributes, "manufacturer", "usb_mfg", "mfg");
    }

    private static String plain(String value) {
        return value == null || value.length() > 80 || value.matches("(?s).*[\\p{Cntrl}\\p{Cf}\\uFFFD].*")
            ? "" : value.trim();
    }

    private static String attribute(Map<String, byte[]> data, String... names) {
        if (data == null) return "";
        for (String name : names) {
            for (Map.Entry<String, byte[]> entry : data.entrySet()) {
                byte[] bytes = entry.getValue();
                if (name.equalsIgnoreCase(entry.getKey()) && bytes != null && bytes.length <= 160) {
                    String value = plain(new String(bytes, StandardCharsets.UTF_8));
                    if (!value.isEmpty()) return value;
                }
            }
        }
        return "";
    }

    private static String normalType(String value) {
        if (value == null) return "";
        String raw = value.toLowerCase(Locale.ROOT).replaceFirst("^\\.", "").replaceFirst("\\.$", "");
        return raw.matches("_[a-z0-9-]{1,32}\\._(tcp|udp)") ? raw : "";
    }

    String label() {
        if (!friendly.isEmpty()) return friendly;
        return ServiceDiscovery.label(instance);
    }

    String kind() {
        switch (type) {
            case "_googlecast._tcp": return "Google Cast";
            case "_airplay._tcp": return "AirPlay";
            case "_raop._tcp": return "AirPlay audio";
            case "_smb._tcp": return "File sharing";
            case "_ipp._tcp": case "_ipps._tcp": case "_pdl-datastream._tcp":
            case "_printer._tcp": return "Printing";
            case "_scanner._tcp": return "Scanner";
            case "_http._tcp": case "_https._tcp": return "Web service";
            case "_hap._tcp": return "HomeKit";
            case "_companion-link._tcp": return "Companion Link";
            case "_spotify-connect._tcp": return "Spotify Connect";
            case "_androidtvremote2._tcp": return "Android TV remote";
            case "_smartview._tcp": return "Smart View";
            case "_home-assistant._tcp": return "Home Assistant";
            case "_esphomelib._tcp": return "ESPHome";
            case "_workstation._tcp": return "Workstation";
            case "_device-info._tcp": return "Device info";
            default: return "Local service";
        }
    }

    String description() {
        String suffix = port == 0 ? "" : " · " + (type.endsWith("._tcp") ? "TCP "
            : type.endsWith("._udp") ? "UDP " : "Port ") + port;
        return kind() + suffix + (instance.isEmpty() ? "" : "\n" + instance);
    }
}
