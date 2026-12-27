package com.kooo.evcam.storage;

import android.content.Context;

import com.kooo.evcam.AppConfig;
import com.kooo.evcam.AppLog;
import com.kooo.evcam.StorageHelper;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * AutoCam: applies {@link StorageRules} on the device. Called at each recording start ({@link #ensureForStart}, before
 * the folder is chosen) and at each new segment (in the background).
 *
 * Only AutoCam's own video folder on the drive concerned is ever thinned out, oldest finished recording first; the
 * segments waiting in the car's temporary folder for the stick are never touched. When even that is not enough, the
 * drive is "full": {@link #spaceWarning()} says so, and a recording that would start on a full stick starts on the car
 * instead.
 */
public final class StorageGuard {
    private static final String TAG = "StorageGuard";
    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "AutoCamStorageGuard");
        t.setPriority(Thread.MIN_PRIORITY + 1);
        return t;
    });

    private static volatile String stickWarning;      // "USB stick full"
    private static volatile String internalWarning;   // "car storage full"

    private StorageGuard() {}

    /** A short warning for the main screen, or null: "USB stick full", "car storage full". */
    public static String spaceWarning() {
        String s = stickWarning;
        return s != null ? s : internalWarning;
    }

    /** The stick was taken out or another one put in: the last verdict about it no longer holds. */
    public static void forgetStickVerdict() {
        stickWarning = null;
    }

    /**
     * Makes room for the next segment on the drive of {@code videoDir} (AutoCam's video folder there), deleting its
     * oldest finished recordings if needed. Synchronous: only lists and deletes when the free space is short.
     * @return false if the next segment still does not fit above the reserve (the drive is full)
     */
    public static boolean ensure(Context context, File videoDir, long segmentBytes, boolean isStick) {
        if (context == null || videoDir == null) return true;
        long reserve = new AppConfig(context).getStorageReserveBytes();
        long usable = usable(videoDir);
        boolean ok;
        if (StorageRules.fits(usable, reserve, segmentBytes)) {
            ok = true;
        } else {
            List<StorageRules.FileInfo> candidates = new ArrayList<>();
            File[] files = videoDir.listFiles(f -> f.isFile() && f.getName().endsWith(".mp4"));
            if (files != null) {
                for (File f : files) candidates.add(new StorageRules.FileInfo(f.getName(), f.length(), f.lastModified()));
            }
            StorageRules.Plan plan = StorageRules.plan(candidates, usable, reserve, segmentBytes, System.currentTimeMillis());
            int deleted = 0;
            long freed = 0;
            for (StorageRules.FileInfo i : plan.delete) {
                File f = new File(videoDir, i.name);
                long len = f.length();
                if (f.delete()) {
                    deleted++;
                    freed += len;
                }
            }
            long after = usable(videoDir);
            ok = StorageRules.fits(after, reserve, segmentBytes);
            AppLog.w(TAG, (isStick ? "USB stick" : "car storage") + ": short of space (keep " + StorageHelper.formatSize(reserve)
                    + " free): deleted the " + deleted + " oldest recording(s), " + StorageHelper.formatSize(freed)
                    + (ok ? "" : "; still full"));
        }
        if (isStick) stickWarning = ok ? null : "USB stick full";
        else internalWarning = ok ? null : "car storage full";
        return ok;
    }

    /**
     * For a recording start (on the main thread): only reads the free space. When the drive is merely below the
     * reserve but the first segments still fit, the start goes ahead and the room is made in the background; only a
     * drive with no room at all for them is thinned out at once (rare: listing a big folder takes a moment).
     * @return false if the drive is full even after that
     */
    public static boolean ensureForStart(Context context, File videoDir, long segmentBytes, boolean isStick) {
        if (context == null || videoDir == null) return true;
        long reserve = new AppConfig(context).getStorageReserveBytes();
        long usable = usable(videoDir);
        if (StorageRules.fits(usable, reserve, segmentBytes)) {
            if (isStick) stickWarning = null;
            else internalWarning = null;
            return true;
        }
        if (usable > 2 * segmentBytes) {
            ensureAsync(context, videoDir, segmentBytes, isStick);
            return true;
        }
        return ensure(context, videoDir, segmentBytes, isStick);
    }

    /** The same, in the background (at a segment switch). */
    public static void ensureAsync(Context context, File videoDir, long segmentBytes, boolean isStick) {
        if (context == null || videoDir == null) return;
        final Context app = context.getApplicationContext();
        EXEC.execute(() -> {
            try {
                ensure(app, videoDir, segmentBytes, isStick);
            } catch (Exception e) {
                AppLog.e(TAG, "space check failed: " + e.getMessage());
            }
        });
    }

    private static long usable(File dir) {
        try {
            File d = dir;
            while (d != null && !d.exists()) d = d.getParentFile();
            return d == null ? -1 : d.getUsableSpace();
        } catch (Exception e) {
            return -1;
        }
    }
}
