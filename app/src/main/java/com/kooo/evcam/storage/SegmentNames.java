package com.kooo.evcam.storage;

import java.io.File;

/**
 * AutoCam: recording file names that never overwrite an existing recording.
 *
 * Names are {@code yyyyMMdd_HHmmss_<camera>.mp4}; the playback screen takes everything before the last '_' as the
 * group (the moment) and what follows as the camera. When the clock goes back (a GPS or network time correction, a
 * head unit that starts with an old clock), the same moment can come again: the new files then get "-2", "-3", ...
 * after the time ({@code 20261219_101500-2_front.mp4}), so the old ones stay and the four cameras of one moment still
 * share one group. Pure Java, desk-tested.
 */
public final class SegmentNames {
    private SegmentNames() {}

    /** Whether a moment (timestamp) is already used by a recording. */
    public interface Taken {
        boolean taken(String timestamp);
    }

    public static String fileName(String timestamp, String camera) {
        return timestamp + "_" + camera + ".mp4";
    }

    /** The timestamp itself if free, else the first free of timestamp-2, timestamp-3, ... */
    public static String uniqueTimestamp(String timestamp, Taken taken) {
        if (timestamp == null) return null;
        if (taken == null || !taken.taken(timestamp)) return timestamp;
        for (int n = 2; n < 10_000; n++) {
            String t = timestamp + "-" + n;
            if (!taken.taken(t)) return t;
        }
        return timestamp + "-" + System.nanoTime();
    }

    /** "Taken" = a file of that moment exists for any of the cameras in any of the folders. */
    public static Taken takenIn(final File[] dirs, final String[] cameras) {
        return ts -> {
            if (dirs == null) return false;
            for (File d : dirs) {
                if (d == null) continue;
                for (String c : cameras) {
                    if (new File(d, fileName(ts, c)).exists()) return true;
                }
            }
            return false;
        };
    }

    /** A file in dir for that moment and camera that does not exist yet (the last guard before writing). */
    public static File uniqueFile(File dir, String timestamp, String camera) {
        File f = new File(dir, fileName(timestamp, camera));
        if (!f.exists()) return f;
        String ts = uniqueTimestamp(timestamp, t -> new File(dir, fileName(t, camera)).exists());
        return new File(dir, fileName(ts, camera));
    }

    /**
     * A target for copying a finished recording named {@code name} into dir: the same name if free, else the moment
     * gets a suffix ("20261219_101500_front.mp4" becomes "20261219_101500-2_front.mp4"). Never an existing file.
     */
    public static File uniqueTarget(File dir, String name) {
        File f = new File(dir, name);
        if (!f.exists()) return f;
        String base = name;
        String ext = "";
        int dot = name.lastIndexOf('.');
        if (dot > 0) {
            base = name.substring(0, dot);
            ext = name.substring(dot);
        }
        int us = base.lastIndexOf('_');
        String head = us > 0 ? base.substring(0, us) : base;
        String tail = us > 0 ? base.substring(us) : "";
        for (int n = 2; n < 10_000; n++) {
            File c = new File(dir, head + "-" + n + tail + ext);
            if (!c.exists()) return c;
        }
        return new File(dir, head + "-" + System.nanoTime() + tail + ext);
    }
}
