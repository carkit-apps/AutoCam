package com.kooo.evcam.camera;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;

import com.kooo.evcam.AppLog;
import com.kooo.evcam.storage.Mp4Samples;
import com.kooo.evcam.storage.VideoJournal;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.util.List;

/**
 * AutoCam 1.2.0: videos whose recording was cut off (the power went, the app was ended) are made playable at the next
 * start: their pictures are copied into a new file, with the times from the journal, and that takes the old one's place
 * once it has been read back whole. Nothing else is ever touched.
 */
public final class VideoRescue {
    private static final String TAG = "VideoRescue";
    /** After the start: a drive's recording comes first. */
    private static final long WAIT_MS = 15_000;
    private static final int MIN_PICTURES = 5;
    private static final long KEEP_MS = 30L * 24 * 3600 * 1000;       // for a USB stick that is not plugged in
    private static boolean planned;

    private VideoRescue() {}

    public static void prepare(Context c) { VideoJournal.folder(new File(c.getApplicationContext().getFilesDir(), "unfinished")); }

    /** Once per process. */
    public static synchronized void later(Context c) {
        prepare(c);
        if (planned) return;
        planned = true;
        new Handler(Looper.getMainLooper()).postDelayed(() -> new Thread(() -> {
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
            run();
        }, TAG).start(), WAIT_MS);
    }

    private static void run() {
        File[] left = VideoJournal.folder().listFiles();
        if (left == null) return;
        for (File j : left) {
            VideoJournal.Left l = VideoJournal.read(j);
            if (l == null) { if (!isNew(j)) j.delete(); continue; }
            if (VideoJournal.isActive(l.video)) continue;
            try {
                if (one(l, j)) j.delete();
            } catch (Exception e) {
                AppLog.e(TAG, "Not rescued: " + new File(l.video).getName(), e);
                new File(temporary(l.video)).delete();
                if (j.getName().endsWith(VideoJournal.SECOND) || !j.renameTo(new File(j.getPath() + VideoJournal.SECOND))) j.delete();
            }
        }
    }

    /** A recording that has just begun has not written its format yet. */
    private static boolean isNew(File j) { return System.currentTimeMillis() - j.lastModified() < 60_000; }

    private static String temporary(String video) { return video + ".rescue"; }

    /** True: done with, the journal can go. */
    private static boolean one(VideoJournal.Left l, File journal) throws IOException {
        File video = new File(l.video), tmp = new File(temporary(l.video));
        String name = video.getName();
        tmp.delete();
        if (!video.exists()) {
            // deleted meanwhile, or on a stick that is not there
            boolean folder = video.getParentFile() != null && video.getParentFile().isDirectory();
            return folder || System.currentTimeMillis() - journal.lastModified() > KEEP_MS;
        }
        boolean hevc = MediaFormat.MIMETYPE_VIDEO_HEVC.equals(l.format.mime);
        Mp4Samples found = Mp4Samples.read(video, hevc);
        if (found.finished) return true;
        int noted = l.times.size(), n = noted < MIN_PICTURES ? 0 : found.samples.size();
        l.fill(n);
        if (n < MIN_PICTURES) { AppLog.w(TAG, name + ": only " + n + " pictures in it, left as it is"); return true; }
        if (video.getParentFile().getUsableSpace() < 2 * video.length() + (50L << 20)) { AppLog.w(TAG, name + ": no room to rescue it now"); return false; }
        long modified = video.lastModified();
        copy(video, found.samples, l, n, tmp);
        int back = count(tmp);
        if (back != n) throw new IOException(back + " of " + n + " pictures in the new file");
        if (!tmp.renameTo(video)) throw new IOException("the new file could not take the old one's place");
        video.setLastModified(modified);
        AppLog.i(TAG, "Rescued " + name + ": " + n + " pictures, " + l.times.get(n - 1) / 1000 + " ms (found " + found.samples.size() + ", noted " + noted + ")");
        return true;
    }

    private static void copy(File from, List<Mp4Samples.Sample> samples, VideoJournal.Left l, int n, File to) throws IOException {
        MediaFormat f = MediaFormat.createVideoFormat(l.format.mime, l.format.width, l.format.height);
        if (l.format.csd0.length > 0) f.setByteBuffer("csd-0", ByteBuffer.wrap(l.format.csd0));
        if (l.format.csd1.length > 0) f.setByteBuffer("csd-1", ByteBuffer.wrap(l.format.csd1));
        String[] keys = {MediaFormat.KEY_COLOR_RANGE, MediaFormat.KEY_COLOR_STANDARD, MediaFormat.KEY_COLOR_TRANSFER};
        for (int i = 0; i < 3; i++) if (l.format.colour[i] >= 0) f.setInteger(keys[i], l.format.colour[i]);
        MediaMuxer m = new MediaMuxer(to.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        try (RandomAccessFile r = new RandomAccessFile(from, "r")) {
            int track = m.addTrack(f);
            m.start();
            byte[] b = new byte[0];
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            for (int i = 0; i < n; i++) {
                Mp4Samples.Sample s = samples.get(i);
                if (b.length < s.size) b = new byte[s.size * 3 / 2];
                r.seek(s.offset);
                r.readFully(b, 0, s.size);
                Mp4Samples.toStartCodes(b, s.size);
                info.set(0, s.size, l.times.get(i), s.key ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
                m.writeSampleData(track, ByteBuffer.wrap(b, 0, s.size), info);
            }
            m.stop();
        } finally {
            m.release();
        }
        try (RandomAccessFile r = new RandomAccessFile(to, "r")) { r.getFD().sync(); }
    }

    private static int count(File f) throws IOException {
        MediaExtractor x = new MediaExtractor();
        try {
            x.setDataSource(f.getAbsolutePath());
            if (x.getTrackCount() != 1) return 0;
            x.selectTrack(0);
            int n = 0;
            while (x.getSampleTime() >= 0) { n++; if (!x.advance()) break; }
            return n;
        } finally {
            x.release();
        }
    }
}
