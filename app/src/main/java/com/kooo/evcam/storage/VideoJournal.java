package com.kooo.evcam.storage;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * AutoCam 1.2.0: what a video needs to be rescued if its recording is cut off (the power goes, the app ends): its
 * format and the time of each picture, in a small file of its own (about 10 KB a minute) while the video is being
 * written. Once a second both are put on the disk for real: otherwise the car's file system may go back up to a minute.
 * When the video is finished its journal is deleted, so a journal that is found at the start means an unfinished video
 * (camera.VideoRescue). The video itself is written exactly as without it. No Android (VideoJournalTest).
 */
public final class VideoJournal {
    private static final int MAGIC = 0x41434a31;      // "ACJ1"
    public static final String SUFFIX = ".journal";
    /** Added after a rescue that failed: it is tried once more. */
    public static final String SECOND = ".second";
    private static final long SYNC_MS = 1000;

    /** What MediaMuxer has to know about the track. */
    public static final class Format {
        public String mime = "";
        public int width, height;
        public byte[] csd0 = {}, csd1 = {};
        /** Colour range, standard, transfer; -1 = not said. */
        public int[] colour = {-1, -1, -1};
    }

    private static volatile File dir;
    private static final Set<String> active = ConcurrentHashMap.newKeySet();
    private static ScheduledExecutorService disk, notes;

    public static void folder(File d) { dir = d; }
    public static File folder() { return dir; }
    /** Being written, or waiting to be rescued: by file name. It stays where it is until then. */
    public static boolean isPending(String name) {
        File d = dir;
        return d != null && (new File(d, name + SUFFIX).exists() || new File(d, name + SUFFIX + SECOND).exists());
    }
    /** This video is being written now. */
    public static boolean isActive(String video) { return active.contains(video); }

    private static synchronized ScheduledExecutorService disk() { return disk != null ? disk : (disk = thread("VideoJournalDisk")); }
    /** Its own thread: a slow drive must not keep the notes in the app. */
    private static synchronized ScheduledExecutorService notes() { return notes != null ? notes : (notes = thread("VideoJournalNotes")); }

    private static ScheduledExecutorService thread(String name) {
        return Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, name);
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            return t;
        });
    }

    private final String video;
    private final File file;
    private final FileOutputStream raw;
    /** Not written yet. In memory, so that the recorder never waits for the disk. */
    private final ByteArrayOutputStream buffer = new ByteArrayOutputStream(1024);
    private final DataOutputStream out = new DataOutputStream(buffer);
    private boolean started, ended;
    private RandomAccessFile videoFile;       // disk thread only

    private VideoJournal(String video, File file) throws IOException {
        this.video = video;
        this.file = file;
        raw = new FileOutputStream(file);
    }

    /** Null if it can't be written: the video is recorded all the same. */
    public static VideoJournal open(String video) {
        File d = dir;
        if (d == null || video == null) return null;
        try {
            if (!d.isDirectory() && !d.mkdirs()) return null;
            VideoJournal j = new VideoJournal(video, new File(d, new File(video).getName() + SUFFIX));
            active.add(video);
            return j;
        } catch (IOException e) {
            return null;
        }
    }

    /** Before the first picture. */
    public synchronized void format(Format f) {
        if (started || ended) return;
        try {
            out.writeInt(MAGIC);
            out.writeUTF(video);
            out.writeUTF(f.mime);
            out.writeInt(f.width);
            out.writeInt(f.height);
            for (byte[] b : new byte[][]{f.csd0, f.csd1}) { out.writeInt(b.length); out.write(b); }
            for (int c : f.colour) out.writeInt(c);
            started = true;
            notes().schedule(this::keep, SYNC_MS, TimeUnit.MILLISECONDS);
            disk().schedule(this::sync, SYNC_MS, TimeUnit.MILLISECONDS);
        } catch (IOException ignored) { }
    }

    /** One picture was handed to the video, at this time from its start. */
    public synchronized void picture(long us) {
        if (!started || ended) return;
        try { out.writeLong(us); } catch (IOException ignored) { }
    }

    /** Notes thread, every second: what was noted leaves the app. That is enough if only the app ends. */
    private void keep() {
        try { if (!flush()) return; } catch (IOException ignored) { }
        notes().schedule(this::keep, SYNC_MS, TimeUnit.MILLISECONDS);
    }

    /** False: the video is finished. */
    private boolean flush() throws IOException {
        synchronized (raw) {
            byte[] b;
            synchronized (this) {
                if (ended) return false;
                b = buffer.toByteArray();
                buffer.reset();
            }
            raw.write(b);
        }
        return true;
    }

    /**
     * Disk thread, every second: for a power cut. The video first, so that the journal knows every picture that is in
     * it. A slow drive (a USB stick) gets longer pauses: at most a fifth of the time is spent on this.
     */
    private void sync() {
        long t = System.nanoTime();
        try {
            synchronized (this) { if (ended) return; }
            syncVideo();
            if (!flush()) return;
            raw.getFD().sync();
        } catch (IOException ignored) { }
        long took = (System.nanoTime() - t) / 1_000_000;
        disk().schedule(this::sync, Math.max(SYNC_MS, Math.min(took * 4, 10_000)), TimeUnit.MILLISECONDS);
    }

    private void syncVideo() throws IOException {
        if (videoFile == null) videoFile = new RandomAccessFile(video, "r");
        videoFile.getFD().sync();
    }

    /** The video was closed. whole: with its table, so there is nothing to rescue any more. */
    public void end(boolean whole) {
        synchronized (this) {
            if (ended) return;
            ended = true;
        }
        disk().execute(() -> {
            synchronized (raw) {
                try { buffer.writeTo(raw); } catch (IOException ignored) { }
                try { raw.close(); } catch (IOException ignored) { }
            }
            // the finished video is on the disk before its journal goes
            if (whole) try { syncVideo(); } catch (IOException ignored) { }
            if (videoFile != null) try { videoFile.close(); } catch (IOException ignored) { }
            if (whole || !started) file.delete();
            active.remove(video);
        });
    }

    // ---- reading one that was left behind

    public static final class Left {
        public String video;
        public Format format = new Format();
        /** The time of each picture, in microseconds. */
        public List<Long> times = new ArrayList<>();

        /**
         * The video can be a second ahead of its notes: those pictures get the usual distance of the last ones before
         * them, rather than being thrown away. They are the last moment before the cut.
         */
        public void fill(int pictures) {
            int n = times.size(), of = Math.min(n - 1, 40);
            if (of < 1) return;
            long step = Math.max(1, (times.get(n - 1) - times.get(n - 1 - of)) / of);
            while (times.size() < pictures) times.add(times.get(times.size() - 1) + step);
        }
    }

    /** What the journal says, up to where it was cut off; null if not even the format is there. */
    public static Left read(File f) {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(f)))) {
            Left l = new Left();
            if (in.readInt() != MAGIC) return null;
            l.video = in.readUTF();
            l.format.mime = in.readUTF();
            l.format.width = in.readInt();
            l.format.height = in.readInt();
            l.format.csd0 = bytes(in);
            l.format.csd1 = bytes(in);
            for (int i = 0; i < 3; i++) l.format.colour[i] = in.readInt();
            long last = -1;
            try {
                while (true) {
                    long t = in.readLong();
                    if (t <= last) break;             // zeros after a power cut
                    l.times.add(t);
                    last = t;
                }
            } catch (EOFException end) { /* that was all */ }
            return l;
        } catch (IOException e) {
            return null;
        }
    }

    private static byte[] bytes(DataInputStream in) throws IOException {
        int n = in.readInt();
        if (n < 0 || n > 65536) throw new IOException("not a journal");
        byte[] b = new byte[n];
        in.readFully(b);
        return b;
    }
}
