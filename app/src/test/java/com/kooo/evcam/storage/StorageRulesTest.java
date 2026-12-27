package com.kooo.evcam.storage;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** AutoCam: file names, the free-space rule and the car-first segments (desk tests, no device). */
public class StorageRulesTest {
    private static final long MB = 1024L * 1024L;
    private static final long NOW = 1_800_000_000_000L;

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private static StorageRules.FileInfo f(String name, long size, long agoMs) {
        return new StorageRules.FileInfo(name, size, NOW - agoMs);
    }

    private File touch(File dir, String name) throws IOException {
        File f = new File(dir, name);
        assertTrue(f.createNewFile());
        return f;
    }

    // ---------- file names (backward clock jump) ----------

    @Test
    public void freeMomentKeepsItsName() throws IOException {
        File dir = tmp.newFolder("v");
        String ts = SegmentNames.uniqueTimestamp("20261219_101500",
                SegmentNames.takenIn(new File[]{dir}, new String[]{"front", "back"}));
        assertEquals("20261219_101500", ts);
    }

    @Test
    public void clockBackGetsASuffixForAllCameras() throws IOException {
        File dir = tmp.newFolder("v");
        touch(dir, "20261219_101500_front.mp4");
        touch(dir, "20261219_101500_back.mp4");
        SegmentNames.Taken taken = SegmentNames.takenIn(new File[]{dir}, new String[]{"front", "back", "left", "right"});
        String ts = SegmentNames.uniqueTimestamp("20261219_101500", taken);
        assertEquals("20261219_101500-2", ts);
        // the second time back to the same moment
        touch(dir, "20261219_101500-2_left.mp4");
        assertEquals("20261219_101500-3", SegmentNames.uniqueTimestamp("20261219_101500", taken));
    }

    @Test
    public void momentTakenOnTheOtherDriveCountsToo() throws IOException {
        File temp = tmp.newFolder("temp");
        File stick = tmp.newFolder("stick");
        touch(stick, "20261219_101500_right.mp4");
        String ts = SegmentNames.uniqueTimestamp("20261219_101500",
                SegmentNames.takenIn(new File[]{temp, stick}, new String[]{"front", "back", "left", "right"}));
        assertEquals("20261219_101500-2", ts);
    }

    @Test
    public void lastGuardNeverReturnsAnExistingFile() throws IOException {
        File dir = tmp.newFolder("v");
        touch(dir, "20261219_101500_front.mp4");
        File out = SegmentNames.uniqueFile(dir, "20261219_101500", "front");
        assertFalse(out.exists());
        assertEquals("20261219_101500-2_front.mp4", out.getName());
    }

    @Test
    public void copyTargetNeverOverwrites() throws IOException {
        File dir = tmp.newFolder("stick");
        assertEquals("20261219_101500_front.mp4", SegmentNames.uniqueTarget(dir, "20261219_101500_front.mp4").getName());
        touch(dir, "20261219_101500_front.mp4");
        touch(dir, "20261219_101500-2_front.mp4");
        File t = SegmentNames.uniqueTarget(dir, "20261219_101500_front.mp4");
        assertEquals("20261219_101500-3_front.mp4", t.getName());
        assertFalse(t.exists());
    }

    @Test
    public void suffixedNameStillGroupsByMomentAndCamera() {
        // the playback screen: before the last '_' is the group, after it the camera
        String name = "20261219_101500-2_front.mp4";
        String noExt = name.substring(0, name.lastIndexOf('.'));
        assertEquals("20261219_101500-2", noExt.substring(0, noExt.lastIndexOf('_')));
        assertEquals("front", noExt.substring(noExt.lastIndexOf('_') + 1));
    }

    // ---------- the free-space rule ----------

    @Test
    public void segmentEstimate() {
        // 4 cameras x 1.27 Mbit/s for 60 s, +10 %
        long est = StorageRules.segmentEstimateBytes(4 * 1_270_000L, 60_000);
        assertEquals((long) Math.ceil(4 * 1_270_000L / 8.0 * 60 * 1.1), est);
        assertEquals(0, StorageRules.segmentEstimateBytes(0, 60_000));
    }

    @Test
    public void fitsAboveTheReserve() {
        long reserve = 3 * StorageRules.GB;
        assertTrue(StorageRules.fits(reserve + 50 * MB, reserve, 50 * MB));
        assertFalse(StorageRules.fits(reserve + 49 * MB, reserve, 50 * MB));
        assertTrue("free space unknown: do not block", StorageRules.fits(-1, reserve, 50 * MB));
    }

    @Test
    public void nothingDeletedWhenItFits() {
        StorageRules.Plan p = StorageRules.plan(Arrays.asList(f("a.mp4", 100 * MB, 3_600_000)),
                5 * StorageRules.GB, 3 * StorageRules.GB, 50 * MB, NOW);
        assertTrue(p.delete.isEmpty());
        assertFalse(p.full);
    }

    @Test
    public void oldestDeletedFirstUntilTwoSegmentsFit() {
        long reserve = 3 * StorageRules.GB;
        List<StorageRules.FileInfo> files = new ArrayList<>(Arrays.asList(
                f("new.mp4", 40 * MB, 120_000),
                f("old.mp4", 40 * MB, 7_200_000),
                f("mid.mp4", 40 * MB, 3_600_000)));
        Collections.shuffle(files);
        // 10 MB above the reserve, a segment is 50 MB: target reserve + 100 MB, so 90 MB to free: old, mid, new
        StorageRules.Plan p = StorageRules.plan(files, reserve + 10 * MB, reserve, 50 * MB, NOW);
        assertEquals(Arrays.asList("old.mp4", "mid.mp4", "new.mp4"), names(p.delete));
        assertFalse(p.full);
        // 40 MB above: 60 MB to free: old and mid
        p = StorageRules.plan(files, reserve + 40 * MB, reserve, 50 * MB, NOW);
        assertEquals(Arrays.asList("old.mp4", "mid.mp4"), names(p.delete));
    }

    @Test
    public void fileBeingWrittenIsNeverDeleted() {
        long reserve = 3 * StorageRules.GB;
        List<StorageRules.FileInfo> files = Arrays.asList(
                f("writing.mp4", 500 * MB, 2_000),
                f("old.mp4", 10 * MB, 7_200_000));
        StorageRules.Plan p = StorageRules.plan(files, reserve, reserve, 50 * MB, NOW);
        assertEquals(Arrays.asList("old.mp4"), names(p.delete));
        assertTrue("still no room: the drive is full", p.full);
    }

    @Test
    public void fullWhenNothingMayGo() {
        StorageRules.Plan p = StorageRules.plan(Collections.emptyList(), 10 * MB, StorageRules.GB, 50 * MB, NOW);
        assertTrue(p.full);
        assertTrue(p.delete.isEmpty());
    }

    @Test
    public void reserveClamped() {
        assertEquals(1, StorageRules.clampReserveGb(0));
        assertEquals(20, StorageRules.clampReserveGb(99));
        assertEquals(3, StorageRules.clampReserveGb(3));
    }

    // ---------- segments written to the car first ----------

    @Test
    public void untransferredSegmentsAreNeverDeletedForTheirAge() {
        StorageRules.FileInfo weekOld = f("20261212_080000_front.mp4", 40 * MB, 7L * 24 * 3_600_000);
        assertFalse(TransferRules.mayDelete(weekOld, NOW));
        assertTrue(TransferRules.mayDelete(f("empty.mp4", 0, 3_600_000), NOW));
        assertFalse("empty but maybe just created", TransferRules.mayDelete(f("new.mp4", 0, 1_000), NOW));
    }

    @Test
    public void untransferredSegmentsAreQueuedAgain() {
        List<StorageRules.FileInfo> temp = Arrays.asList(
                f("a_front.mp4", 40 * MB, 7_200_000),        // left from an earlier drive: again
                f("b_front.mp4", 40 * MB, 3_000),            // being written: not yet
                f("c_front.mp4", 40 * MB, 60_000),           // already queued: not twice
                f("d_front.mp4", 100, 60_000),               // empty: no
                f("notes.txt", 40 * MB, 60_000));            // not a recording: no
        List<StorageRules.FileInfo> out = TransferRules.toRequeue(temp, Collections.singleton("c_front.mp4"), NOW);
        assertEquals(Arrays.asList("a_front.mp4"), names(out));
    }

    @Test
    public void sourceKeptWhenItChangedDuringTheCopy() {
        assertTrue(TransferRules.mayDeleteSourceAfterCopy(100, 5, 100, 5, 100));
        assertFalse("grew while copying", TransferRules.mayDeleteSourceAfterCopy(100, 5, 120, 6, 100));
        assertFalse("copy short", TransferRules.mayDeleteSourceAfterCopy(100, 5, 100, 5, 99));
        assertFalse("touched", TransferRules.mayDeleteSourceAfterCopy(100, 5, 100, 7, 100));
        assertFalse("empty", TransferRules.mayDeleteSourceAfterCopy(0, 5, 0, 5, 0));
    }

    private static List<String> names(List<StorageRules.FileInfo> l) {
        List<String> out = new ArrayList<>();
        for (StorageRules.FileInfo i : l) out.add(i.name);
        return out;
    }
}
