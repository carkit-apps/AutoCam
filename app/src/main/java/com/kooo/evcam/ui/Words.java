package com.kooo.evcam.ui;

import java.util.Locale;

/** AutoCam: numbers and times as the screen says them. */
public final class Words {
    private Words() {}

    /** "10 s", "2 min", "1 min 30 s". */
    public static String duration(int seconds) {
        if (seconds < 60) return seconds + " s";
        int m = seconds / 60, s = seconds % 60;
        return s == 0 ? m + " min" : m + " min " + s + " s";
    }

    /** "850 MB", "9.4 GB", "120 GB". */
    public static String size(long bytes) {
        if (bytes < 0) return "–";
        double mb = bytes / (1024.0 * 1024.0);
        if (mb < 1) return bytes == 0 ? "0\u00A0MB" : Math.max(1, Math.round(bytes / 1024.0)) + "\u00A0KB";
        if (mb < 1000) return String.format(Locale.ROOT, "%.0f\u00A0MB", mb);
        double g = mb / 1024.0;
        return g >= 10 ? String.format(Locale.ROOT, "%.0f\u00A0GB", g) : String.format(Locale.ROOT, "%.1f\u00A0GB", g);
    }

    /** What goes under a photo or video that is sent to a chat: "Front camera, 1 of 4". */
    public static String caption(String fileName, int index, int count) {
        String cam = fileName.contains("_front") ? "Front camera" : fileName.contains("_back") ? "Rear camera"
                : fileName.contains("_left") ? "Left camera" : fileName.contains("_right") ? "Right camera" : "Camera";
        return count == 1 ? cam : cam + ", " + (index + 1) + " of " + count;
    }
}
