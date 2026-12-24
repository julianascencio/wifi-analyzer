package com.asva.wifisurvey;

import static org.junit.Assert.*;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class WalkStoreTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    private WalkStore newWalk(boolean camera) throws IOException {
        return new WalkStore(temp.newFile("85ce94d0-5824-48b0-8fcc-0986575aa8b7.walk"),
            "Sample, \"A\"", camera, 1_780_000_000_000L);
    }

    private static WifiMonitor.Link link(int mhz, int dbm) {
        return new WifiMonitor.Link(null, "sample", "02:00:00:00:00:ab", mhz, dbm, 100);
    }

    @Test public void coldLaunchAvoidsCameraMapsAndRestoresTheSelectedFloor() throws Exception {
        WalkStore camera = newWalk(true);
        WalkStore first = new WalkStore(new File("first.walk"), "First", false, 4000);
        WalkStore second = new WalkStore(new File("second.walk"), "Second", false, 2000);
        java.util.List<WalkStore> maps = java.util.Arrays.asList(camera, first, second);
        assertEquals(first.id(), WalkStore.wifiHome(maps, null));
        assertEquals(first.id(), WalkStore.wifiHome(maps, camera.id()));
        assertEquals(first.id(), WalkStore.wifiHome(maps, "removed"));
        assertEquals(second.id(), WalkStore.wifiHome(maps, second.id()));
        assertNull(WalkStore.wifiHome(java.util.Collections.singletonList(camera), camera.id()));
    }

    @Test public void wifiFloorPrefersNearbyScanEvenAfterConnectedQuickMark() throws Exception {
        WalkStore map = newWalk(false);
        assertNull(map.wifiLayer());
        map.sample(0, 0, 0, link(5180, -70));
        assertSame(map.last(), map.wifiLayer());
        map.scan(0, 1, SurveyRow.apId("example", "other"), 2412, -48, 1234L);
        var scan = map.last();
        map.sample(0, 2, 0, link(5180, -65));
        assertSame(scan, map.wifiLayer());
        assertTrue(map.wifiLayer().nearby);
    }

    @Test public void manualScanIsolatedByRadioChannelAndMethod() throws Exception {
        WalkStore map = newWalk(false);
        WifiMonitor.Link a = link(2412, -60);
        map.sample(0, 0, 0, a);
        String manual = map.last().key();
        map.sample(0, 1, 0, link(2437, -70));
        map.scan(0, 0, a.apId, 2412, -65, 1234L);
        map.scan(0, 0, SurveyRow.apId("example", "other"), 2412, -80, 1234L);
        map.save();
        map.sample(2, 0, 0, a);
        map.save();
        WalkStore restored = WalkStore.read(new File(temp.getRoot(), map.id() + ".walk"), false);
        assertEquals(5, restored.sampleCount());
        assertEquals(4, restored.layers().size());
        assertEquals(2, restored.layers().get(manual).size());
        String csv = restored.csv(manual);
        assertEquals(3, csv.split("\n").length);
        assertTrue(csv.contains("android-manual-link-v1"));
        assertTrue(csv.contains("Map Sample, \"\"A\"\""));
        assertFalse(csv.contains("02:00:00"));
        assertFalse(csv.contains("-65"));
        assertTrue(restored.csv(a.apId + "/2412/scan").contains("android-wifi-scan-v1"));
        assertTrue(map.delete());
    }

    @Test public void liveTrailFollowsOnlyTheConnectedRadioWithinView() throws Exception {
        WalkStore map = newWalk(true);
        WifiMonitor.Link first = link(2412, -60);
        WifiMonitor.Link other = new WifiMonitor.Link(null, "sample", "02:00:00:00:00:cc", 2412, -50, 100);
        map.sample(0, 3, 0, first);
        map.sample(1, 0, 0, other);
        map.sample(2, 0, 0, link(5180, -70));
        map.sample(10, 0, 0, first);
        assertArrayEquals(new float[]{-1, 2, -60}, map.trail(first, 1, 1, 5), .001f);
        assertArrayEquals(new float[]{0, -1, -50}, map.trail(other, 1, 1, 5), .001f);
        assertEquals(0, map.trail(null, 1, 1, 5).length);
    }

    @Test public void exportSnapshotIgnoresLaterChanges() throws Exception {
        WalkStore map = newWalk(true);
        map.depth(1, 2, 0);
        map.sample(0, 0, 0, link(2412, -60));
        WalkStore export = map.snapshot();
        String key = export.last().key();
        map.sample(5, 5, 0, link(2412, -71));
        map.depth(1, 2, 1);
        assertEquals(2, export.csv(key).split("\n").length);
        assertTrue(export.ply(key).contains("element vertex 2\n"));
        assertTrue(map.ply(key).contains("element vertex 4\n"));
    }

    @Test public void spatialExportSeparatesGeometryAndSelectedRadio() throws Exception {
        WalkStore map = newWalk(true);
        map.depth(1, 2, -.5);
        assertTrue(map.ply(null).contains("element vertex 1\n"));
        map.sample(2, 0, 1, link(5180, -55));
        String first = map.last().key();
        map.sample(2, 0, 1, link(2412, -65));
        map.save();
        WalkStore restored = WalkStore.read(new File(temp.getRoot(), map.id() + ".walk"), false);
        String ply = restored.ply(first);
        assertEquals(1, restored.depthCount());
        assertTrue(restored.camera);
        assertTrue(ply.contains("element vertex 2\n"));
        assertTrue(ply.contains("1.0 2.0 -0.5 158 177 191 0 0\n"));
        assertTrue(ply.endsWith(" 1 -55\n"));
        assertTrue(restored.csv(first).contains("android-ar-pose-v1"));
    }

    @Test public void invalidEntriesAndTruncationDoNotBecomeReadings() throws Exception {
        WalkStore map = newWalk(true);
        map.sample(0, 0, 0, null);
        map.sample(1, 1, 1, link(5180, -127));
        map.sample(0, 1, 1, link(0, -40));
        map.sample(Double.NaN, 0, 1, link(5180, -40));
        map.depth(Double.POSITIVE_INFINITY, 0, 0);
        map.depth(0, 0, Double.NaN);
        assertEquals(0, map.sampleCount());
        assertEquals(0, map.depthCount());
        File broken = temp.newFile("broken.walk");
        Files.write(broken.toPath(), new byte[]{0, 0, 0, 1, 0});
        assertThrows(IOException.class, () -> WalkStore.read(broken, false));
    }

    @Test public void cameraPointCountIsBounded() throws Exception {
        WalkStore map = newWalk(true);
        for (int i = 0; i < 16000; i++) map.depth(1, i / 100.0, 0);
        assertEquals(WalkStore.MAX_CLOUD, map.depthCount());
        assertFalse(WalkStore.valid(link(2422, 0)));
    }

    @Test public void freshScanRejectsStaleFutureAndRedactedData() {
        String example = "02:00:00:00:00:ab";
        assertTrue(FreshScan.usable(10, 11, 12, example, 2437, -60));
        assertFalse(FreshScan.usable(10, 9, 12, example, 2437, -60));
        assertFalse(FreshScan.usable(10, 13, 12, example, 2437, -60));
        assertFalse(FreshScan.usable(10, 10, 12, "02:00:00:00:00:00", 2437, -60));
        assertFalse(FreshScan.usable(10, 10, 12, example, 2437, 0));
        assertFalse(FreshScan.usable(10, 10, 12, example, 0, -60));
    }
}
