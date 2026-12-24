package com.kooo.evcam.storage;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * AutoCam: the free-space rule, as plain Java (desk-tested).
 *
 * Before each recording and each new segment, the drive written to must keep "Keep free on the drive" (the reserve)
 * free after the next segment: {@code usable >= reserve + next segment}. If it does not, the oldest finished
 * recordings of AutoCam's own video folder on that drive are deleted, oldest first, until two segments fit above the
 * reserve (so it is not done again at the very next segment). Files written in the last {@link #IN_USE_MS} are never
 * picked (they are being recorded), nor anything outside the video folder. If deleting all that may be deleted is
 * still not enough, the drive counts as full.
 */
public final class StorageRules {
    private StorageRules() {}

    public static final long GB = 1024L * 1024L * 1024L;
    /** A file changed this recently is being written: never deleted, never moved. */
    public static final long IN_USE_MS = 30_000;

    /** One recording file as the rules see it. */
    public static final class FileInfo {
        public final String name;
        public final long size;
        public final long modified;

        public FileInfo(String name, long size, long modified) {
            this.name = name;
            this.size = size;
            this.modified = modified;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    /** What to do. */
    public static final class Plan {
        public final List<FileInfo> delete;
        /** After deleting those, the next segment still does not fit above the reserve. */
        public final boolean full;
        public final long freedBytes;

        Plan(List<FileInfo> delete, boolean full, long freedBytes) {
            this.delete = delete;
            this.full = full;
            this.freedBytes = freedBytes;
        }
    }

    /** Bytes one segment of all cameras takes: the bit rates for the segment length, plus 10 % for the container. */
    public static long segmentEstimateBytes(long totalBitrateBps, long segmentMs) {
        if (totalBitrateBps <= 0 || segmentMs <= 0) return 0;
        double bytes = totalBitrateBps / 8.0 * (segmentMs / 1000.0) * 1.10;
        return (long) Math.ceil(bytes);
    }

    /** Enough room now for the next segment above the reserve. A drive whose free space can't be read counts as fine. */
    public static boolean fits(long usableBytes, long reserveBytes, long segmentBytes) {
        if (usableBytes < 0) return true;
        return usableBytes >= reserveBytes + segmentBytes;
    }

    /**
     * The files to delete so that the next segment fits above the reserve (aiming at two segments), oldest first.
     * Candidates are the finished recordings of the video folder; files changed in the last {@link #IN_USE_MS} are
     * left alone. Nothing to delete when it already fits.
     */
    public static Plan plan(List<FileInfo> candidates, long usableBytes, long reserveBytes, long segmentBytes, long nowMs) {
        List<FileInfo> out = new ArrayList<>();
        if (fits(usableBytes, reserveBytes, segmentBytes)) return new Plan(out, false, 0);
        long target = reserveBytes + 2 * segmentBytes;
        List<FileInfo> sorted = new ArrayList<>();
        if (candidates != null) {
            for (FileInfo f : candidates) {
                if (f == null) continue;
                if (nowMs - f.modified < IN_USE_MS) continue;
                sorted.add(f);
            }
        }
        Collections.sort(sorted, Comparator.comparingLong((FileInfo f) -> f.modified).thenComparing(f -> f.name));
        long usable = usableBytes;
        long freed = 0;
        for (FileInfo f : sorted) {
            if (usable >= target) break;
            out.add(f);
            usable += f.size;
            freed += f.size;
        }
        boolean full = !fits(usable, reserveBytes, segmentBytes);
        return new Plan(out, full, freed);
    }

    /** The reserve setting in GB, kept within 1 and 20. */
    public static int clampReserveGb(int gb) {
        return Math.max(1, Math.min(20, gb));
    }
}
