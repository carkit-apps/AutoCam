package com.kooo.evcam.storage;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.util.Arrays;

/** AutoCam 1.2.0: what is left of a video when the power goes. */
public class VideoJournalTest {
    @Rule public final TemporaryFolder tmp = new TemporaryFolder();

    /** A file as MediaMuxer leaves it when it is cut off: ftyp, free, an mdat without its size. */
    private File video(boolean finished, int cut, byte[]... units) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        DataOutputStream o = new DataOutputStream(b);
        o.writeInt(24); o.writeBytes("ftyp"); o.write(new byte[16]);
        o.writeInt(100); o.writeBytes("free"); o.write(new byte[92]);
        int size = 16;
        for (byte[] u : units) size += 4 + u.length;
        o.writeInt(1); o.writeBytes("mdat");
        if (finished) o.writeLong(size); else o.writeBytes("????????");
        for (byte[] u : units) { o.writeInt(u.length); o.write(u); }
        if (finished) { o.writeInt(16); o.writeBytes("moov"); o.write(new byte[8]); }
        byte[] all = b.toByteArray();
        File f = tmp.newFile();
        Files.write(f.toPath(), Arrays.copyOf(all, all.length - cut));
        return f;
    }

    private static byte[] unit(int n, int... start) {
        byte[] b = new byte[n];
        for (int i = 0; i < start.length; i++) b[i] = (byte) start[i];
        return b;
    }

    @Test public void hevcPicturesAreFoundAgain() throws IOException {
        byte[] key = unit(500, 19 << 1, 1, 0x80), p = unit(90, 1 << 1, 1, 0x80), second = unit(40, 1 << 1, 1, 0x00), sei = unit(20, 39 << 1, 1, 5);
        Mp4Samples s = Mp4Samples.read(video(false, 0, key, p, p, second, sei, p), true);
        assertFalse(s.finished);
        assertEquals(4, s.samples.size());
        assertTrue(s.samples.get(0).key);
        assertFalse(s.samples.get(1).key);
        assertEquals(124 + 16, s.samples.get(0).offset);
        assertEquals(504, s.samples.get(0).size);
        assertEquals("two parts, one picture", 94 + 44, s.samples.get(2).size);
        assertEquals("what comes before a picture belongs to it", 24 + 94, s.samples.get(3).size);
    }

    @Test public void h264AndACutPicture() throws IOException {
        byte[] key = unit(300, 0x65, 0x88), p = unit(80, 0x41, 0x9a);
        assertEquals(3, Mp4Samples.read(video(false, 0, key, p, p), false).samples.size());
        assertEquals("the last one is not whole", 2, Mp4Samples.read(video(false, 10, key, p, p), false).samples.size());
        File zeros = video(false, 0, key, p, p);
        try (RandomAccessFile r = new RandomAccessFile(zeros, "rw")) { r.setLength(r.length() + 5000); }
        assertEquals("zeros at the end after a power cut", 3, Mp4Samples.read(zeros, false).samples.size());
    }

    @Test public void aFinishedVideoIsLeftAlone() throws IOException {
        assertTrue(Mp4Samples.read(video(true, 0, unit(300, 0x65, 0x88)), false).finished);
        assertEquals(0, Mp4Samples.read(tmp.newFile(), false).samples.size());
    }

    @Test public void startCodes() {
        byte[] b = {0, 0, 0, 2, 9, 8, 0, 0, 0, 1, 7, 55};
        Mp4Samples.toStartCodes(b, 11);
        assertArrayEquals(new byte[]{0, 0, 0, 1, 9, 8, 0, 0, 0, 1, 7, 55}, b);
    }

    @Test public void theJournalLivesAsLongAsTheVideoIsUnfinished() throws Exception {
        File dir = new File(tmp.getRoot(), "unfinished"), v = tmp.newFile("20261222_140000_front.mp4");
        VideoJournal.folder(dir);
        VideoJournal j = VideoJournal.open(v.getPath());
        assertNotNull(j);
        assertTrue(VideoJournal.isActive(v.getPath()));
        VideoJournal.Format f = new VideoJournal.Format();
        f.mime = "video/hevc"; f.width = 1280; f.height = 800; f.csd0 = new byte[]{1, 2, 3}; f.colour[1] = 4;
        j.format(f);
        for (int i = 0; i < 30; i++) j.picture(i * 45_000L);
        Thread.sleep(1600);                       // on the disk without being closed
        assertTrue(VideoJournal.isPending(v.getName()));
        File file = new File(dir, v.getName() + VideoJournal.SUFFIX);
        VideoJournal.Left l = VideoJournal.read(file);
        assertEquals(v.getPath(), l.video);
        assertEquals(1280, l.format.width);
        assertArrayEquals(f.csd0, l.format.csd0);
        assertEquals(4, l.format.colour[1]);
        assertEquals(-1, l.format.colour[0]);
        assertEquals(30, l.times.size());
        assertEquals(29 * 45_000L, (long) l.times.get(29));
        // a power cut leaves half a number, or zeros
        try (RandomAccessFile r = new RandomAccessFile(file, "rw")) { r.setLength(r.length() + 21); }
        assertEquals(30, VideoJournal.read(file).times.size());
        l.fill(28);
        assertEquals("never fewer", 30, l.times.size());
        l.fill(33);
        assertEquals("pictures without a note", 32 * 45_000L, (long) l.times.get(32));
        j.end(true);
        for (int i = 0; i < 50 && file.exists(); i++) Thread.sleep(20);
        assertFalse(VideoJournal.isPending(v.getName()));
        Thread.sleep(50);
        assertFalse(VideoJournal.isActive(v.getPath()));
    }

    @Test public void notAJournal() throws IOException {
        File f = tmp.newFile();
        assertNull(VideoJournal.read(f));
        Files.write(f.toPath(), new byte[400]);
        assertNull(VideoJournal.read(f));
    }
}
