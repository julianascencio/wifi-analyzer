package com.asva.wifisurvey;

import static org.junit.Assert.*;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** Synthetic measurements and independently written fixtures for both map formats. */
public class WalkStorageTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private static final WifiMonitor.Link RADIO =
        new WifiMonitor.Link(null, "sample", "02:00:00:00:00:ab", 2412, -60, 100);
    private static final String AP = RADIO.apId;
    private static final String PREFIX = AP + "/2412/";

    private File file() throws IOException {
        return temp.newFile("85ce94d0-5824-48b0-8fcc-0986575aa8b7.walk");
    }

    private static void writeFixture(File file, int version, boolean camera, int placement) throws IOException {
        try (DataOutputStream out = new DataOutputStream(Files.newOutputStream(file.toPath()))) {
            out.writeInt(version);
            out.writeUTF("Example");
            out.writeBoolean(camera);
            out.writeLong(10000);
            out.writeInt(1);
            out.writeUTF(AP);
            out.writeInt(2412);
            out.writeLong(10100);
            out.writeBoolean(!camera);
            if (version >= 2) out.writeByte(placement);
            out.writeDouble(1.5);
            out.writeDouble(2.5);
            out.writeDouble(0);
            out.writeInt(-58);
            out.writeInt(camera ? 1 : 0);
            if (camera) {
                out.writeFloat(1);
                out.writeFloat(2);
                out.writeFloat(-0.5f);
            }
        }
    }

    private static List<WalkSegment.Placed> leg(boolean steps) {
        WalkSegment leg = new WalkSegment(0, 0, 1000);
        leg.link(RADIO, 2000, 11000);
        leg.scan(Collections.singletonList(new FreshScan.Point(AP, 2412, -56, 12000)), 3500, 12500);
        if (steps) {
            leg.step(1600);
            leg.step(2800);
            leg.step(4000);
        }
        return leg.place(12, -6, 5000);
    }

    @Test public void v1FloorUpgradesOnSaveWithoutRelabelingOriginalReadings() throws Exception {
        File file = file();
        writeFixture(file, 1, false, 0);
        assertEquals("Example", WalkStore.read(file, true).name);
        WalkStore map = WalkStore.read(file, false);
        assertEquals(PREFIX + "scan", map.last().key());
        assertEquals(0, map.last().placement);
        assertEquals(1.5, map.last().point.x, 0);
        map.addLeg(leg(true));
        map.save();
        try (DataInputStream in = new DataInputStream(Files.newInputStream(file.toPath()))) {
            assertEquals(2, in.readInt());
        }
        WalkStore saved = WalkStore.read(file, false);
        assertEquals(3, saved.sampleCount());
        assertTrue(saved.csv(PREFIX + "scan").contains("android-wifi-scan-v1"));
        assertEquals(2, saved.last().placement);
    }

    @Test public void v1CameraRetainsGeometryAndOriginalSource() throws Exception {
        File file = file();
        writeFixture(file, 1, true, 0);
        WalkStore legacy = WalkStore.read(file, false);
        legacy.save();
        WalkStore map = WalkStore.read(file, false);
        assertEquals(PREFIX + "link", map.last().key());
        assertEquals(0, map.last().placement);
        assertEquals(1, map.depthCount());
        assertTrue(map.csv(map.last().key()).contains("android-ar-pose-v1"));
        assertTrue(map.ply(map.last().key()).contains("1.0 2.0 -0.5 158 177 191 0 0"));
    }

    @Test public void roundTripSeparatesWalksAndMarksEachPlacementMethod() throws Exception {
        File file = file();
        WalkStore map = new WalkStore(file, "Example", false, 10000);
        map.scan(0, 0, AP, 2412, -50, 10200);
        map.addLeg(leg(false));
        map.addLeg(leg(true));
        map.sample(0, 0, 0, RADIO);
        map.save();
        WalkStore saved = WalkStore.read(file, false);
        assertEquals(4, saved.layers().size());
        assertEquals(PREFIX + "link", saved.last().key());
        assertEquals(PREFIX + "walk-scan", saved.wifiLayer().key());
        List<WalkStore.Reading> scans = saved.layers().get(PREFIX + "walk-scan");
        assertEquals(2, scans.size());
        assertEquals(1, scans.get(0).placement);
        assertEquals(6, scans.get(0).point.x, 0);
        assertEquals(2, scans.get(1).placement);
        assertEquals(8, scans.get(1).point.x, 0);
        assertEquals(-4, scans.get(1).point.y, 0);
        assertEquals(12000, scans.get(1).time);
        String scan = saved.csv(PREFIX + "walk-scan");
        assertTrue(scan.contains("android-walk-time-scan-v1"));
        assertTrue(scan.contains("android-walk-steps-scan-v1"));
        assertFalse(scan.contains("android-wifi-scan-v1"));
        String link = saved.snapshot().csv(PREFIX + "walk-link");
        assertTrue(link.contains("android-walk-time-link-v1"));
        assertTrue(link.contains("android-walk-steps-link-v1"));
        assertFalse(link.contains("android-manual-link-v1"));
        assertTrue(saved.ply(PREFIX + "walk-link").contains("Walk positions are estimated"));
        assertFalse(saved.ply(PREFIX + "scan").contains("Walk positions are estimated"));
    }

    @Test public void walkedScansCannotCompleteOrCreateFingerprintSpots() throws Exception {
        WalkStore map = new WalkStore(file(), "Example", false, 10000);
        List<FreshScan.Point> radios = Arrays.asList(new FreshScan.Point(AP, 2412, -61, 11000),
            new FreshScan.Point(SurveyRow.apId("example", "other"), 5180, -70, 11000),
            new FreshScan.Point(SurveyRow.apId("example", "third"), 2437, -50, 11000));
        WalkSegment leg = new WalkSegment(0, 0, 1000);
        leg.scan(radios, 2000, 11000);
        map.addLeg(leg.place(4, 0, 3000));
        assertEquals(0, new WifiFingerprint(map).count());
        for (FreshScan.Point p : radios) {
            assertEquals(0, new WifiFingerprint(map).count());
            map.scan(2, 0, p.ap, p.mhz, p.dbm, p.time);
        }
        assertEquals(1, new WifiFingerprint(map).count());
    }

    @Test public void failedAppendNeverLeavesAPartialLeg() throws Exception {
        WalkStore map = new WalkStore(file(), "Example", false, 10000);
        WalkStore camera = new WalkStore(temp.newFile("camera.walk"), "Camera", true, 10000);
        List<WalkSegment.Placed> leg = leg(false);
        map.sample(0, 0, 0, RADIO);
        assertThrows(IllegalArgumentException.class, () -> camera.addLeg(leg));
        assertThrows(IllegalArgumentException.class, () -> map.addLeg(Collections.emptyList()));
        assertThrows(IllegalArgumentException.class, () -> map.addLeg(Arrays.asList(leg.get(0), null)));
        assertThrows(IllegalArgumentException.class, () ->
            map.addLeg(Collections.nCopies(WalkStore.MAX_SAMPLES, leg.get(0))));
        assertEquals(0, camera.sampleCount());
        assertEquals(1, map.sampleCount());
        assertEquals(0, map.last().placement);
    }

    @Test public void rejectsUnknownOrIncompatiblePlacementBytes() throws Exception {
        File file = file();
        writeFixture(file, 2, false, 255);
        assertThrows(IOException.class, () -> WalkStore.read(file, false));
        writeFixture(file, 2, true, 1);
        assertThrows(IOException.class, () -> WalkStore.read(file, false));
        writeFixture(file, 3, false, 0);
        assertThrows(IOException.class, () -> WalkStore.read(file, true));
    }
}
