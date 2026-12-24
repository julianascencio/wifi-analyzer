package com.asva.wifisurvey;

import android.content.Context;
import java.io.*;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** One local frame per walk. Private, bounded and written with atomic replacement. */
final class WalkStore {
    static final int MAX_SAMPLES = 1500, MAX_CLOUD = 15000;
    // Version 2 appends a placement byte after each nearby flag. Version 1
    // contains only directly marked or camera-tracked positions.
    static final int DIRECT = 0, WALK_TIME = 1, WALK_STEPS = 2;
    private static final int VERSION = 2;
    private final File file;
    final String name;
    final boolean camera;
    final long created;
    final List<float[]> geometry = new ArrayList<>();
    private final List<Reading> rows = new ArrayList<>();

    static final class Reading {
        final String ap;
        final int mhz;
        final long time;
        final boolean nearby;
        final int placement;
        final SignalField.Sample point;

        Reading(String ap, int mhz, long time, boolean nearby, SignalField.Sample point) {
            this(ap, mhz, time, nearby, DIRECT, point);
        }

        private Reading(String ap, int mhz, long time, boolean nearby, int placement,
                        SignalField.Sample point) {
            if (ap == null || !ap.matches("ap-[0-9a-f]{64}") || mhz < 2300 || mhz > 7125
                    || !position(point.x, point.y, point.height)) {
                throw new IllegalArgumentException("Invalid Wi-Fi position");
            }
            if (placement != DIRECT && ((placement != WALK_TIME && placement != WALK_STEPS)
                    || point.height != 0 || time < 0 || point.dbm <= -127)) {
                throw new IllegalArgumentException("Invalid walk placement");
            }
            this.ap = ap;
            this.mhz = mhz;
            this.time = time;
            this.nearby = nearby;
            this.placement = placement;
            this.point = point;
        }

        String key() {
            return ap + "/" + mhz + (placement == DIRECT ? "/" : "/walk-") + (nearby ? "scan" : "link");
        }

        private String source(boolean camera) {
            if (placement != DIRECT) {
                return "android-walk-" + (placement == WALK_STEPS ? "steps" : "time")
                    + (nearby ? "-scan-v1" : "-link-v1");
            }
            if (nearby) return "android-wifi-scan-v1";
            return camera ? "android-ar-pose-v1" : "android-manual-link-v1";
        }
    }

    private static File directory(Context context) { return new File(context.getFilesDir(), "walks"); }

    private static File path(Context context, String id) {
        return new File(directory(context), UUID.fromString(id) + ".walk");
    }

    static WalkStore begin(Context context, String label) { return create(context, label, true); }

    static WalkStore create(Context context, String label, boolean camera) {
        return new WalkStore(path(context, UUID.randomUUID().toString()), label, camera,
            System.currentTimeMillis());
    }

    WalkStore(File file, String label, boolean camera, long created) {
        this.file = file;
        String cleaned = label == null ? "" : label.replaceAll("[\\p{Cntrl}]+", " ").trim();
        if (cleaned.isEmpty()) cleaned = camera ? "Room scan" : "Manual map";
        name = cleaned.substring(0, Math.min(48, cleaned.length()));
        this.camera = camera;
        this.created = created;
    }

    String id() { return file.getName().replace(".walk", ""); }
    int sampleCount() { return rows.size(); }
    int depthCount() { return geometry.size(); }

    static boolean valid(WifiMonitor.Link link) {
        return link != null && link.apId != null && link.rssiDbm < 0 && link.rssiDbm > -127
            && link.frequencyMhz >= 2300 && link.frequencyMhz <= 7125;
    }

    private static boolean position(double x, double y, double h) {
        return Math.abs(x) <= 10000 && Math.abs(y) <= 10000 && Math.abs(h) <= 10000;
    }

    void sample(double x, double y, double height, WifiMonitor.Link link) {
        if (!valid(link) || rows.size() >= MAX_SAMPLES || !position(x, y, height)) return;
        rows.add(new Reading(link.apId, link.frequencyMhz, System.currentTimeMillis(), false,
            new SignalField.Sample(x, y, height, link.rssiDbm)));
    }

    void scan(double x, double y, String ap, int mhz, int dbm, long timestamp) {
        if (!camera && rows.size() < MAX_SAMPLES) {
            rows.add(new Reading(ap, mhz, timestamp, true, new SignalField.Sample(x, y, 0, dbm)));
        }
    }

    /** Validate the entire anchored segment before appending any measured signals. */
    void addLeg(List<WalkSegment.Placed> readings) {
        if (camera || readings == null || readings.isEmpty() || readings.size() > MAX_SAMPLES - rows.size()) {
            throw new IllegalArgumentException("Cannot add this walk to the map");
        }
        List<Reading> pending = new ArrayList<>(readings.size());
        for (WalkSegment.Placed p : readings) {
            if (p == null) throw new IllegalArgumentException("Missing walk reading");
            pending.add(new Reading(p.ap, p.mhz, p.time, p.nearby, p.bySteps ? WALK_STEPS : WALK_TIME,
                new SignalField.Sample(p.x, p.y, 0, p.dbm)));
        }
        rows.addAll(pending);
    }

    void depth(double x, double y, double height) {
        if (camera && geometry.size() < MAX_CLOUD && position(x, y, height)) {
            geometry.add(new float[]{(float) x, (float) y, (float) height});
        }
    }

    Reading last() { return rows.isEmpty() ? null : rows.get(rows.size() - 1); }
    // Triples of map offsets and dBm in the active radio layer. Used by the live inset.
    float[] trail(WifiMonitor.Link radio, double x, double y, float halfSpan) {
        if (!camera || !valid(radio)) return new float[0];
        float[] data = new float[3 * rows.size()];
        int next = 0;
        for (Reading r : rows) {
            if (r.nearby || !r.ap.equals(radio.apId) || r.mhz != radio.frequencyMhz) continue;
            double dx = r.point.x - x, dy = r.point.y - y;
            if (Math.abs(dx) > halfSpan || Math.abs(dy) > halfSpan) continue;
            data[next++] = (float) dx;
            data[next++] = (float) dy;
            data[next++] = r.point.dbm;
        }
        return java.util.Arrays.copyOf(data, next);
    }

    void truncate(int count) { rows.subList(count, rows.size()).clear(); }

    Map<String, List<Reading>> layers() {
        Map<String, List<Reading>> layers = new LinkedHashMap<>();
        for (Reading r : rows) layers.computeIfAbsent(r.key(), key -> new ArrayList<>()).add(r);
        return layers;
    }

    // Readings and stored XYZ triples are immutable. Freeze both lists before background export.
    WalkStore snapshot() {
        WalkStore copy = new WalkStore(file, name, camera, created);
        copy.rows.addAll(rows);
        copy.geometry.addAll(geometry);
        return copy;
    }

    String csv(String layer) {
        StringBuilder values = new StringBuilder(SurveyRow.HEADER);
        String zone = "Map " + name + " " + id().substring(0, 8);
        for (Reading row : rows) {
            if (!row.key().equals(layer)) continue;
            SignalField.Sample p = row.point;
            values.append(SurveyRow.csv(Instant.ofEpochMilli(row.time).toString(), zone,
                p.x, p.y, row.ap, row.mhz, p.dbm, row.source(camera)));
        }
        return values.toString();
    }

    /** Neutral scene points have is_signal=0, with 0 dBm reserved for unavailable. */
    String ply(String layer) {
        List<Reading> selected = layers().getOrDefault(layer, Collections.emptyList());
        boolean walked = !selected.isEmpty() && selected.get(0).placement != DIRECT;
        StringBuilder out = new StringBuilder("ply\nformat ascii 1.0\n"
            + "comment Local metres. Z is relative height. Grey points are AR estimates.\n"
            + (walked ? "comment Walk positions are estimated from steps or elapsed time. RSSI is measured.\n" : "")
            + "element vertex " + (selected.size() + geometry.size()) + "\n"
            + "property float x\nproperty float y\nproperty float z\n"
            + "property uchar red\nproperty uchar green\nproperty uchar blue\n"
            + "property uchar is_signal\nproperty short rssi_dbm\nend_header\n");
        for (float[] p : geometry) {
            out.append(p[0]).append(' ').append(p[1]).append(' ').append(p[2])
                .append(" 158 177 191 0 0\n");
        }
        for (Reading row : selected) {
            SignalField.Sample p = row.point;
            String rgb = p.dbm >= -60 ? " 37 215 160" : p.dbm >= -75 ? " 255 185 72" : " 240 86 82";
            out.append(p.x).append(' ').append(p.y).append(' ').append(p.height)
                .append(rgb).append(" 1 ").append(p.dbm).append('\n');
        }
        return out.toString();
    }

    void save() throws IOException {
        File parent = file.getParentFile();
        if (parent == null || (!parent.isDirectory() && !parent.mkdirs())) {
            throw new IOException("Map storage unavailable");
        }
        File tmp = File.createTempFile("map", ".tmp", parent);
        try {
            try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(tmp)))) {
                out.writeInt(VERSION);
                out.writeUTF(name);
                out.writeBoolean(camera);
                out.writeLong(created);
                out.writeInt(rows.size());
                for (Reading r : rows) {
                    out.writeUTF(r.ap);
                    out.writeInt(r.mhz);
                    out.writeLong(r.time);
                    out.writeBoolean(r.nearby);
                    out.writeByte(r.placement);
                    out.writeDouble(r.point.x);
                    out.writeDouble(r.point.y);
                    out.writeDouble(r.point.height);
                    out.writeInt(r.point.dbm);
                }
                out.writeInt(geometry.size());
                for (float[] point : geometry) for (float v : point) out.writeFloat(v);
            }
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmp.toPath());
        }
    }

    boolean delete() { return !file.exists() || file.delete(); }

    static List<WalkStore> index(Context context) {
        List<WalkStore> result = new ArrayList<>();
        File[] files = directory(context).listFiles((dir, n) -> n.endsWith(".walk"));
        if (files != null) {
            for (File f : files) {
                try { result.add(read(f, true)); }
                catch (IOException bad) { /* A damaged file must not erase the other walks. */ }
            }
        }
        result.sort(Comparator.comparingLong((WalkStore s) -> s.created).reversed());
        return result;
    }

    /** Migrate the previous single map preference without opening a room scan on cold start. */
    static String wifiHome(List<WalkStore> maps, String selected) {
        String fallback = null;
        for (WalkStore map : maps) {
            if (map.camera) continue;
            if (map.id().equals(selected)) return selected;
            if (fallback == null) fallback = map.id();
        }
        return fallback;
    }

    /** Prefer a nearby scan on launch over a one-off connected reading. */
    Reading wifiLayer() {
        Reading mostRecent = last();
        if (camera) return mostRecent;
        for (int i = rows.size() - 1; i >= 0; i--) {
            Reading r = rows.get(i);
            if (r.nearby) return r;
        }
        return mostRecent;
    }

    static WalkStore load(Context context, String id) throws IOException {
        return read(path(context, id), false);
    }

    static WalkStore read(File file, boolean indexOnly) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(file)))) {
            int version = in.readInt();
            if (version != 1 && version != VERSION) throw new IOException("Unsupported map version");
            WalkStore walk = new WalkStore(file, in.readUTF(), in.readBoolean(), in.readLong());
            if (indexOnly) return walk;
            int samples = in.readInt();
            if (samples < 0 || samples > MAX_SAMPLES) throw new IOException("Invalid signal count");
            for (int i = 0; i < samples; i++) {
                Reading row = new Reading(in.readUTF(), in.readInt(), in.readLong(), in.readBoolean(),
                    version == 1 ? DIRECT : in.readUnsignedByte(),
                    new SignalField.Sample(in.readDouble(), in.readDouble(), in.readDouble(), in.readInt()));
                if (walk.camera && row.placement != DIRECT) throw new IOException("Invalid camera placement");
                walk.rows.add(row);
            }
            int cloud = in.readInt();
            if (cloud < 0 || cloud > MAX_CLOUD) throw new IOException("Invalid room point count");
            for (int i = 0; i < cloud; i++) walk.depth(in.readFloat(), in.readFloat(), in.readFloat());
            if (walk.depthCount() != cloud || in.read() != -1) throw new IOException("Invalid room geometry");
            return walk;
        } catch (IllegalArgumentException corrupt) {
            throw new IOException("Invalid map data", corrupt);
        }
    }
}
