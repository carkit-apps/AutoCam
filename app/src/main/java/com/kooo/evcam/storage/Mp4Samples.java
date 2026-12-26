package com.kooo.evcam.storage;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.List;

/**
 * AutoCam 1.2.0: the pictures in a video whose recording was cut off. Android's MediaMuxer writes the pictures one after
 * the other into the "mdat" box and the table that says where each one is ("moov") only at the end; without it no
 * player opens the file. Each picture is one or more units with their length in front (4 bytes), so they can be found
 * again without the table. Pure, no Android (Mp4SamplesTest).
 */
public final class Mp4Samples {
    public static final class Sample {
        public final long offset;
        public final int size;
        public final boolean key;
        Sample(long offset, int size, boolean key) { this.offset = offset; this.size = size; this.key = key; }
    }

    /** The table is there: nothing to rescue. */
    public final boolean finished;
    /** In the order they were recorded; a last one that is not whole is left out. */
    public final List<Sample> samples;

    private Mp4Samples(boolean finished, List<Sample> samples) { this.finished = finished; this.samples = samples; }

    public static Mp4Samples read(File f, boolean hevc) throws IOException {
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            long length = r.length(), at = 0, data = -1, dataEnd = 0;
            byte[] head = new byte[16];
            while (at + 8 <= length) {
                r.seek(at);
                r.readFully(head, 0, 8);
                long size = u32(head, 0);
                String type = new String(head, 4, 4, java.nio.charset.StandardCharsets.ISO_8859_1);
                int header = 8;
                if (size == 1 && at + 16 <= length) {
                    r.readFully(head, 8, 8);
                    size = u32(head, 8) << 32 | u32(head, 12);
                    header = 16;
                }
                if (type.equals("moov") && size >= 8 && at + size <= length) return new Mp4Samples(true, new ArrayList<>());
                boolean whole = size >= header && size <= length - at;
                if (type.equals("mdat")) { data = at + header; dataEnd = whole ? at + size : length; }
                if (!whole) break;                  // the size of an unfinished mdat is not filled in
                at += size;
            }
            return new Mp4Samples(false, data < 0 ? new ArrayList<>() : walk(r, data, dataEnd, hevc));
        }
    }

    private static List<Sample> walk(RandomAccessFile r, long at, long end, boolean hevc) throws IOException {
        List<Sample> out = new ArrayList<>();
        byte[] b = new byte[7];
        long start = at;
        boolean picture = false, key = false;
        while (at + 7 <= end) {
            r.seek(at);
            r.readFully(b);
            long n = u32(b, 0);
            if (n < 2 || n > end - at - 4) break;
            int type = hevc ? b[4] >> 1 & 63 : b[4] & 31;
            boolean slice = hevc ? type < 32 : type >= 1 && type <= 5;
            boolean first = slice && (b[hevc ? 6 : 5] & 0x80) != 0;     // the first part of a picture
            if (picture && (first || !slice)) {
                out.add(new Sample(start, (int) (at - start), key));
                start = at;
                picture = false;
            }
            if (slice) { picture = true; key = hevc ? type >= 16 && type <= 23 : type == 5; }
            at += 4 + n;
        }
        if (picture) out.add(new Sample(start, (int) (at - start), key));
        return out;
    }

    /** The lengths in front of the units become start codes, as MediaMuxer wants them. */
    public static void toStartCodes(byte[] b, int size) {
        int at = 0;
        while (at + 4 <= size) {
            long n = u32(b, at);
            b[at] = b[at + 1] = b[at + 2] = 0;
            b[at + 3] = 1;
            if (n > size - at - 4) return;
            at += 4 + (int) n;
        }
    }

    private static long u32(byte[] b, int at) { return (b[at] & 255L) << 24 | (b[at + 1] & 255) << 16 | (b[at + 2] & 255) << 8 | b[at + 3] & 255; }
}
