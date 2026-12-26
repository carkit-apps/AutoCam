package com.kooo.evcam.storage;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * AutoCam: what happens to the segments written to the car first ("write through the car first") and not yet copied
 * to their drive, as plain Java (desk-tested).
 *
 * - A segment is never deleted for its age. It stays until a copy to its drive has been checked, whatever happens to
 *   the stick meanwhile.
 * - Only an empty leftover (under {@link #EMPTY_BYTES}) that nobody writes any more is removed.
 * - A segment still being written (changed in the last {@link #SETTLE_MS}) is not copied yet.
 * - At the app's start and whenever a stick mounts, every settled segment not already queued is queued again.
 */
public final class TransferRules {
    private TransferRules() {}

    /** Not changed for this long: nobody writes it any more. */
    public static final long SETTLE_MS = 10_000;
    /** Under this, a file holds no video (an MP4 header at most). */
    public static final long EMPTY_BYTES = 1024;

    public static boolean isSettled(long modifiedMs, long nowMs) {
        return nowMs - modifiedMs >= SETTLE_MS;
    }

    /** Deleted from the car's temporary folder only when empty and settled; never for its age. */
    public static boolean mayDelete(StorageRules.FileInfo f, long nowMs) {
        return f.size < EMPTY_BYTES && isSettled(f.modified, nowMs);
    }

    /** The segments to queue again: settled, not empty, not already queued (by name). */
    public static List<StorageRules.FileInfo> toRequeue(Collection<StorageRules.FileInfo> temp, Collection<String> queuedNames, long nowMs) {
        List<StorageRules.FileInfo> out = new ArrayList<>();
        if (temp == null) return out;
        for (StorageRules.FileInfo f : temp) {
            if (f == null || !f.name.endsWith(".mp4")) continue;
            if (f.size < EMPTY_BYTES) continue;
            if (!isSettled(f.modified, nowMs)) continue;
            if (queuedNames != null && queuedNames.contains(f.name)) continue;
            out.add(f);
        }
        return out;
    }

    /**
     * After a copy: the source may be deleted only if the copy has the source's size and the source did not change
     * during the copy (size and time before and after the same).
     */
    public static boolean mayDeleteSourceAfterCopy(long srcSizeBefore, long srcModifiedBefore, long srcSizeAfter,
                                                   long srcModifiedAfter, long targetSize) {
        return srcSizeBefore > 0 && srcSizeBefore == srcSizeAfter && srcModifiedBefore == srcModifiedAfter
                && targetSize == srcSizeBefore;
    }
}
