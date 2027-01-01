package com.kooo.evcam.ui.media;

import java.io.File;
import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * AutoCam 1.1.0: what the cameras recorded (or photographed) at one moment: up to four files, named
 * 20261221_180350_front.mp4 (or 20261221_180350-2_front.mp4). Pure, no Android (MediaGroupTest).
 */
public final class MediaGroup {
    public static final String[] CAMERAS = {"front", "back", "left", "right"};
    public static final String[] NAMES = {"Front", "Rear", "Left", "Right"};

    public final String key;                 // the moment, as in the file names
    public final long at;                    // the same as a time; the file's own time when the name says nothing
    public final Map<String, File> files = new LinkedHashMap<>();
    public long bytes;
    public long lastModified;

    private MediaGroup(String key, long at) { this.key = key; this.at = at; }

    public File file(String camera) { return files.get(camera); }

    public int count() { return files.size(); }

    /** The same drive goes on in this one: it began where the other ended, or after a stop of at most a minute. */
    public boolean follows(MediaGroup before, int lengthMs) {
        long gap = at - before.at - lengthMs;
        return at > before.at && gap <= SAME_DRIVE_MS;
    }

    private static final long SAME_DRIVE_MS = 60_000;

    /** The file whose picture stands for the group. */
    public File cover() {
        for (String c : CAMERAS) if (files.get(c) != null) return files.get(c);
        return files.isEmpty() ? null : files.values().iterator().next();
    }

    /** The front camera first, then rear, left, right. */
    public List<File> inOrder() {
        List<File> l = new ArrayList<>();
        for (String c : CAMERAS) if (files.get(c) != null) l.add(files.get(c));
        for (File f : files.values()) if (!l.contains(f)) l.add(f);
        return l;
    }

    public int delete() {
        int n = 0;
        for (File f : files.values()) if (f.delete()) n++;
        return n;
    }

    public static String cameraName(String camera) {
        for (int i = 0; i < CAMERAS.length; i++) if (CAMERAS[i].equals(camera)) return NAMES[i];
        return camera;
    }

    /** {moment, camera} of a file name; the camera is "" when the name has none. */
    static String[] parts(String name) {
        int dot = name.lastIndexOf('.');
        String n = dot > 0 ? name.substring(0, dot) : name;
        int us = n.lastIndexOf('_');
        String cam = us > 0 ? n.substring(us + 1).toLowerCase(Locale.ROOT) : "";
        for (String c : CAMERAS) if (c.equals(cam)) return new String[]{n.substring(0, us), c};
        return new String[]{n, ""};
    }

    static long time(String moment, long otherwise) {
        SimpleDateFormat f = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT);
        f.setLenient(false);
        Date d = f.parse(moment, new ParsePosition(0));
        return d == null ? otherwise : d.getTime();
    }

    /** "20261221_142545-2" is a second piece of 20261221_142545: the moment it belongs to; anything else as it is. */
    static String moment(String key) {
        int dash = key.lastIndexOf('-');
        if (dash <= 0 || dash == key.length() - 1) return key;
        for (int i = dash + 1; i < key.length(); i++) if (!Character.isDigit(key.charAt(i))) return key;
        return key.substring(0, dash);
    }

    /**
     * The groups, the newest first. A camera that began again in a second piece ("-2") goes with the other cameras of
     * that moment, unless it has a file there already.
     */
    public static List<MediaGroup> group(File[] all) {
        Map<String, MediaGroup> m = new HashMap<>();
        List<File> files = new ArrayList<>();
        if (all != null) for (File f : all) files.add(f);
        files.sort((a, b) -> {                      // the first pieces first
            String x = parts(a.getName())[0], y = parts(b.getName())[0];
            boolean xs = !moment(x).equals(x), ys = !moment(y).equals(y);
            return xs != ys ? (xs ? 1 : -1) : a.getName().compareTo(b.getName());
        });
        for (File f : files) {
            String[] p = parts(f.getName());
            MediaGroup first = m.get(moment(p[0]));
            if (first != null && !p[1].isEmpty() && !first.files.containsKey(p[1])) p[0] = moment(p[0]);
            long mod = f.lastModified();
            MediaGroup g = m.get(p[0]);
            if (g == null) { g = new MediaGroup(p[0], time(p[0], mod)); m.put(p[0], g); }
            g.files.put(p[1].isEmpty() ? f.getName() : p[1], f);
            g.bytes += f.length();
            g.lastModified = Math.max(g.lastModified, mod);
        }
        List<MediaGroup> l = new ArrayList<>(m.values());
        l.sort((a, b) -> a.at != b.at ? Long.compare(b.at, a.at) : b.key.compareTo(a.key));
        return l;
    }

    // ---- days

    private static long dayStart(long t) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(t);
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    public static String dayKey(long t) { return new SimpleDateFormat("yyyyMMdd", Locale.ROOT).format(new Date(t)); }

    /** "Today", "Yesterday", "Sunday 20 December", "Tuesday 30 December 2025". */
    public static String dayName(long t, long now) {
        long d = dayStart(t), today = dayStart(now);
        if (d == today) return "Today";
        if (d == dayStart(today - 1)) return "Yesterday";
        Calendar a = Calendar.getInstance(), b = Calendar.getInstance();
        a.setTimeInMillis(t);
        b.setTimeInMillis(now);
        return new SimpleDateFormat(a.get(Calendar.YEAR) == b.get(Calendar.YEAR) ? "EEEE d MMMM" : "EEEE d MMMM yyyy", Locale.ENGLISH).format(new Date(t));
    }

    public static String clock(long t) { return new SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(new Date(t)); }
}
