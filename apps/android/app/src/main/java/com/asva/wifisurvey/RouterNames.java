package com.asva.wifisurvey;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Local router hints only. Never join arbitrary adjacent lines or infer identity from a vendor. */
final class RouterNames {
    static final int MAX_CHARS = 256 * 1024;
    private static final int NAME = 1, IP = 2, META = 3;
    private static final Pattern ADDRESS = Pattern.compile("(?<![\\w.])(?:[0-9]{1,3}\\.){3}[0-9]{1,3}(?![\\w.])");
    private static final Pattern MAC = Pattern.compile("(?i)(?:[0-9a-f]{2}[:-]){5}[0-9a-f]{2}"
        + "|[0-9a-f]{12}|[0-9a-f]{4}\\.[0-9a-f]{4}\\.[0-9a-f]{4}");
    private static final Pattern MARKS = Pattern.compile("\\p{M}+"), SPACES = Pattern.compile("[ _-]+");
    private static final Pattern NAME_KEY = Pattern.compile("name|device|client|host|alias|friendly name"
        + "|(?:host|client|device|station) ?name|nombre|dispositivo|cliente|equipo"
        + "|nombre (?:de |del )?(?:dispositivo|cliente|host|equipo)");
    private static final Pattern IP_KEY = Pattern.compile("(?:client |device )?ip(?:v?4)?(?: ?address)?|direccion ip(?:v?4)?");
    private static final Pattern OTHER_KEY = Pattern.compile("mac(?: address)?|direccion mac|status|estado|type|tipo"
        + "|connection|conexion|fabricante|vendor|manufacturer|interface|interfaz|lease(?: time)?|tiempo de concesion"
        + "|id|no|number|signal|senal|band|banda|speed|velocidad|ssid|network|red");
    private static final Pattern PLACEHOLDER = Pattern.compile("unknown(?: (?:host|device|client))?|unnamed(?: device)?"
        + "|(?:dispositivo )?sin (?:nombre|identificar)|(?:dispositivo )?desconocid[oa]|no name|not available|null|none|n/?a"
        + "|(?:device|client|host|dispositivo|cliente) ?[0-9]*|unidentified|not set");
    private static final Pattern METRIC = Pattern.compile("(?i)online|offline|active|inactive|connected|disconnected"
        + "|(?:des)?conectad[oa]|(?:in)?activ[oa]|dynamic|static|dhcp|infinite|permanent|infinito|wps|wpa[23]?"
        + "|(?:w?lan|wi-?fi|wireless|ethernet)(?: ?[0-9.]+(?: ?g(?:hz)?)?)?"
        + "|[0-9]+(?:\\.[0-9]+)? ?(?:g(?:hz)?|[mgk]?bps|[dhms])?|[0-9:.-]+|mbps|ghz");
    private final Set<String> observed;
    private final Map<String, String> matches = new LinkedHashMap<>();
    private final Set<String> conflicts = new HashSet<>();
    private int nameColumn = -1, ipColumn = -1, width;
    private int pending;
    private String value;

    private RouterNames(Set<String> observed) { this.observed = observed; }

    static Map<String, String> match(String text, Set<String> observedIps) {
        if (text == null || text.length() > MAX_CHARS || observedIps == null || observedIps.isEmpty()) {
            return new LinkedHashMap<>();
        }
        RouterNames parser = new RouterNames(observedIps);
        String[] lines = text.replaceFirst("^\uFEFF", "").replace('\u00a0', ' ').split("\\r\\n?|\\n", 8193);
        if (lines.length > 8192) return parser.matches;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line.length() > 2048) return new LinkedHashMap<>();
            if (line.trim().isEmpty()) {
                parser.pending = parser.width = 0;
                continue;
            }
            List<String> row = fields(line);
            if (row.isEmpty()) { parser.pending = 0; continue; }
            if (row.size() > 64) { parser.pending = 0; continue; }
            if (row.size() > 1 && !ADDRESS.matcher(line).find() && parser.header(row)) continue;
            // A labeled card may put each value below its label or beside it.
            int separator = row.size() == 1 ? line.indexOf(':') : -1;
            if (row.size() == 1 && separator < 0) separator = line.indexOf('=');
            int kind = key(separator < 0 ? row.get(0) : line.substring(0, separator));
            if (kind != 0 && row.size() <= 2 && (parser.width == 0 || separator >= 0)) {
                String field = separator >= 0 ? line.substring(separator + 1).trim()
                    : row.size() == 2 ? row.get(1) : "";
                if (field.isEmpty() && i + 1 < lines.length && lines[i + 1].length() <= 2048
                        && key(lines[i + 1]) == 0 && lines[i + 1].indexOf('\t') < 0) {
                    field = lines[++i].trim();
                }
                parser.width = 0;
                parser.field(kind, field);
            } else {
                parser.pending = 0;
                parser.row(line, row);
            }
        }
        return parser.matches;
    }

    private static String normalize(String s) {
        String plain = MARKS.matcher(Normalizer.normalize(s, Normalizer.Form.NFD)).replaceAll("");
        return SPACES.matcher(plain.trim().toLowerCase(Locale.ROOT)).replaceAll(" ");
    }

    private static int key(String s) {
        if (s.isEmpty() || s.length() > 64) return 0;
        String k = normalize(s);
        if (NAME_KEY.matcher(k).matches()) return NAME;
        if (IP_KEY.matcher(k).matches()) return IP;
        return OTHER_KEY.matcher(k).matches() ? META : 0;
    }

    private boolean header(List<String> cells) {
        int name = -1, address = -1;
        boolean duplicate = false;
        for (int i = 0; i < cells.size(); i++) {
            int column = key(cells.get(i));
            if (column == NAME) { duplicate |= name >= 0; name = i; }
            if (column == IP) { duplicate |= address >= 0; address = i; }
        }
        if (address < 0) return false;
        pending = 0;
        nameColumn = duplicate ? -1 : name;
        ipColumn = address;
        width = cells.size();
        return true;
    }

    private void field(int kind, String field) {
        if (kind == META) return;
        if (pending == 0 || pending == kind) {
            pending = kind;
            value = field;
        } else {
            if (kind == NAME) add(value, field);
            else add(field, value);
            pending = 0;
        }
    }

    private void row(String line, List<String> cells) {
        Matcher address = ADDRESS.matcher(line);
        if (!address.find()) return;
        String ip = address.group();
        if (!observed.contains(ip) || address.find()) return;
        if (width > 0) {
            if (nameColumn >= 0 && cells.size() == width && cells.get(ipColumn).equals(ip)) {
                add(ip, cells.get(nameColumn));
            }
            return;
        }
        // dnsmasq leases contain expiration, MAC, IP, hostname and an optional client ID.
        String[] lease = line.trim().split("\\s+", 6);
        if ((lease.length == 4 || (lease.length == 5 && lease[4].matches("[0-9A-Fa-f:*]+")))
                && lease[0].matches("[0-9]+")
                && MAC.matcher(lease[1]).matches() && ip.equals(lease[2])) {
            add(ip, lease[3]);
            return;
        }
        // No header: require exactly one plausible text field, never pick between two names.
        String candidate = null;
        boolean found = false;
        for (String cell : cells) {
            if (cells.size() > 1) {
                int colon = cell.indexOf(':');
                if (colon > 0) {
                    int kind = key(cell.substring(0, colon));
                    if (kind == META) continue;
                    if (kind != 0) cell = cell.substring(colon + 1).trim();
                    if (kind == IP && !cell.equals(ip)) return;
                }
                if (cell.equals(ip)) { found = true; continue; }
                // A missing hostname beside an unlabelled vendor is ambiguous.
                if (cell.isEmpty() || PLACEHOLDER.matcher(normalize(cell)).matches()) return;
                if (!usable(cell)) continue;
                if (candidate != null) return;
                candidate = cell;
                continue;
            }
            StringBuilder name = new StringBuilder();
            for (String word : cell.split("\\s+")) {
                if (word.equals(ip)) found = true;
                else if (!MAC.matcher(word).matches() && (!METRIC.matcher(word).matches()
                        || (name.length() != 0 && word.matches("[0-9]{1,3}")))) {
                    if (word.contains(":") || word.contains("=")) return;
                    if (name.length() != 0) name.append(' ');
                    name.append(word);
                    continue;
                }
                if (name.length() > 0) {
                    if (candidate != null) return;
                    candidate = name.toString();
                    name.setLength(0);
                }
            }
            if (name.length() > 0) {
                if (candidate != null) return;
                candidate = name.toString();
            }
        }
        if (found && candidate != null) add(ip, candidate);
    }

    private void add(String ip, String label) {
        if (!observed.contains(ip) || !ADDRESS.matcher(ip).matches() || conflicts.contains(ip)
                || !usable(label)) return;
        for (String part : ip.split("\\.")) {
            if ((part.length() > 1 && part.charAt(0) == '0') || Integer.parseInt(part) > 255) return;
        }
        String old = matches.get(ip);
        if (old != null && !old.equalsIgnoreCase(label)) {
            conflicts.add(ip);
            matches.remove(ip);
        } else if (old == null && matches.size() < 256) matches.put(ip, label);
    }

    private static boolean usable(String s) {
        return !s.isEmpty() && s.length() <= 80 && key(s) == 0 && !PLACEHOLDER.matcher(normalize(s)).matches()
            && !METRIC.matcher(s).matches() && !MAC.matcher(s).matches() && !ADDRESS.matcher(s).find()
            && s.matches("[\\p{L}\\p{N}][\\p{L}\\p{N}\\p{M} _.,&'’()+-]*") && s.matches(".*\\p{L}.*");
    }

    // One row per line. Keep empty fields and quoted commas so missing cells cannot shift the name.
    private static List<String> fields(String line) {
        char delimiter = line.indexOf('\t') >= 0 ? '\t' : line.indexOf('|') >= 0 ? '|'
            : line.indexOf(';') >= 0 ? ';' : line.indexOf(',') >= 0 ? ',' : 0;
        List<String> cells = new ArrayList<>();
        if (delimiter == 0) {
            for (String s : line.trim().split(" {2,}")) cells.add(s);
            return cells;
        }
        StringBuilder field = new StringBuilder();
        boolean quoted = false, closed = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (quoted) {
                if (c != '"') field.append(c);
                else if (i + 1 < line.length() && line.charAt(i + 1) == '"') { field.append('"'); i++; }
                else { quoted = false; closed = true; }
            } else if (c == delimiter) {
                cells.add(field.toString().trim());
                field.setLength(0);
                closed = false;
            } else if (c == '"' && field.length() == 0 && !closed) quoted = true;
            else if (closed && c != ' ') return java.util.Collections.emptyList();
            else field.append(c);
        }
        if (quoted) return java.util.Collections.emptyList();
        cells.add(field.toString().trim());
        return cells;
    }
}
