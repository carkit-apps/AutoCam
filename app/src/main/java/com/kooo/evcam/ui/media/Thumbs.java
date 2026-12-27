package com.kooo.evcam.ui.media;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.File;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * AutoCam 1.1.0: the small pictures of a list and how long each video is. Read one after the other, the row asked for
 * last first; kept in memory only while the page is open, nothing is written to storage.
 */
final class Thumbs {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final LruCache<String, Bitmap> pictures = new LruCache<String, Bitmap>(16 * 1024 * 1024) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };
    private final Map<String, Integer> lengths = new HashMap<>();
    private final LinkedBlockingDeque<Runnable> queue = new LinkedBlockingDeque<Runnable>() {
        @Override public Runnable take() throws InterruptedException { return takeLast(); }
        @Override public Runnable poll(long t, TimeUnit u) throws InterruptedException { return pollLast(t, u); }
        @Override public Runnable poll() { return pollLast(); }
    };
    private ThreadPoolExecutor work;

    /** Shows the picture in the view and tells the length in ms (videos; -1 = can't be played), now or later. */
    void show(File f, boolean video, ImageView into, Consumer<Integer> length) {
        String key = f.getAbsolutePath() + "|" + f.lastModified();
        into.setTag(key);
        Bitmap b = pictures.get(key);
        into.setImageBitmap(b);
        Integer ms = lengths.get(key);
        if (ms != null) length.accept(ms);
        if (b != null || ms != null) return;
        if (work == null) {
            work = new ThreadPoolExecutor(1, 1, 5, TimeUnit.SECONDS, queue);
            work.allowCoreThreadTimeOut(true);
        }
        ThreadPoolExecutor w = work;
        w.execute(() -> {
            if (w.isShutdown() || !key.equals(into.getTag())) return;   // scrolled away
            Bitmap got = null;
            int len = -1;
            if (video) {
                MediaMetadataRetriever r = new MediaMetadataRetriever();
                try {
                    r.setDataSource(f.getAbsolutePath());
                    String d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                    len = d == null ? -1 : Integer.parseInt(d);
                    got = r.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 288, 180);
                } catch (RuntimeException ignored) {
                } finally {
                    try { r.release(); } catch (Exception ignored) { }
                }
            } else {
                got = photo(f, 288);
                len = 0;
            }
            Bitmap show = got;
            int l = len;
            ui.post(() -> {
                if (w.isShutdown()) return;
                if (l >= 0) lengths.put(key, l);        // one that can't be played yet is asked again: a repaired video keeps its time and often its size
                if (show != null) pictures.put(key, show);
                if (!key.equals(into.getTag())) return;
                into.setImageBitmap(show);
                length.accept(l);
            });
        });
    }

    /** A photo no wider than about twice what is asked. */
    static Bitmap photo(File f, int width) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getAbsolutePath(), o);
        if (o.outWidth <= 0) return null;
        o.inSampleSize = 1;
        while (o.outWidth / (o.inSampleSize * 2) >= width) o.inSampleSize *= 2;
        o.inJustDecodeBounds = false;
        try { return BitmapFactory.decodeFile(f.getAbsolutePath(), o); } catch (OutOfMemoryError e) { return null; }
    }

    void clear() {
        if (work != null) { queue.clear(); work.shutdownNow(); work = null; }
        pictures.evictAll();
        lengths.clear();
    }
}
