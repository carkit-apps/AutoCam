package com.kooo.evcam.ui.media;

import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Reads a photo off the main thread. */
public final class Photo {
    private static final ExecutorService READER = Executors.newFixedThreadPool(2);
    private static final Handler UI = new Handler(Looper.getMainLooper());

    private Photo() {}

    public static void load(File f, int width, Consumer<Bitmap> show) {
        READER.execute(() -> {
            Bitmap b = Thumbs.photo(f, width);
            UI.post(() -> show.accept(b));
        });
    }
}
