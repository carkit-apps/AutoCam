package com.kooo.evcam.ui.media;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;

import com.kooo.evcam.straight.StraightView;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Function;

/** Reads a photo off the main thread. */
public final class Photo {
    private static final ExecutorService READER = Executors.newFixedThreadPool(2);
    private static final Handler UI = new Handler(Looper.getMainLooper());

    private Photo() {}

    /** straight: the grid of StraightView to show it with, or null = as it was taken. */
    public static void load(File f, int width, Function<Bitmap, float[]> straight, Consumer<Bitmap> show) {
        READER.execute(() -> {
            Bitmap b = Thumbs.photo(f, width);
            float[] grid = b == null || straight == null ? null : straight.apply(b);
            if (grid != null) b = straighten(b, grid);
            Bitmap done = b;
            UI.post(() -> show.accept(done));
        });
    }

    /** AutoCam 1.3.0: the same grid the graphics chip gets for the live pictures, drawn once. */
    static Bitmap straighten(Bitmap from, float[] grid) {
        int w = from.getWidth(), h = from.getHeight(), n = grid.length / StraightView.FLOATS;
        float[] at = new float[2 * n], in = new float[2 * n];
        for (int i = 0; i < n; i++) {
            at[2 * i] = (grid[4 * i] + 1) / 2 * w;
            at[2 * i + 1] = (1 - grid[4 * i + 1]) / 2 * h;
            in[2 * i] = grid[4 * i + 2] * w;
            in[2 * i + 1] = grid[4 * i + 3] * h;
        }
        short[] t = StraightView.triangles();
        // black beyond the picture: a frame of black around it
        Bitmap framed = Bitmap.createBitmap(w + 2, h + 2, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(framed);
        c.drawColor(0xFF000000);
        c.drawBitmap(from, 1, 1, null);
        for (int i = 0; i < in.length; i++) in[i] += 1;
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
        p.setShader(new BitmapShader(framed, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        new Canvas(out).drawVertices(Canvas.VertexMode.TRIANGLES, at.length, at, 0, in, 0, null, 0, t, 0, t.length, p);
        framed.recycle();
        return out;
    }
}
