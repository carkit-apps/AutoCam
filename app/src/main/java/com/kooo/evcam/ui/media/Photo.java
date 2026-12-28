package com.kooo.evcam.ui.media;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;

import com.kooo.evcam.straight.Backdrop;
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
            if (grid != null) b = straighten(b, grid, StraightView.leaves(grid));
            Bitmap done = b;
            UI.post(() -> show.accept(done));
        });
    }

    /** Off the main thread, with the photos. */
    public static void later(Runnable r) { READER.execute(r); }

    /** AutoCam 1.3.0: the same grid the graphics chip gets for the live pictures, drawn once. */
    public static Bitmap straighten(Bitmap from, float[] grid, boolean backdrop) {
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
        if (backdrop) {
            // nothing beyond it, round corners and a thin light edge
            Paint round = new Paint(Paint.ANTI_ALIAS_FLAG);
            BitmapShader s = new BitmapShader(from, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            Matrix by1 = new Matrix();
            by1.setTranslate(1, 1);
            s.setLocalMatrix(by1);
            round.setShader(s);
            float r = 0.02f * w, edge = 0.004f * w;
            c.drawRoundRect(2, 2, w, h, r, r, round);
            round.setShader(null);
            round.setStyle(Paint.Style.STROKE);
            round.setStrokeWidth(0.004f * w);
            round.setColor(0x2EFFFFFF);
            c.drawRoundRect(1 + edge, 1 + edge, 1 + w - edge, 1 + h - edge, r - edge, r - edge, round);
        } else {
            c.drawColor(0xFF000000);
            c.drawBitmap(from, 1, 1, null);
        }
        for (int i = 0; i < in.length; i++) in[i] += 1;
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
        p.setShader(new BitmapShader(framed, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        Canvas to = new Canvas(out);
        if (backdrop) backdrop(to, from, at, in, t, p);
        to.drawVertices(Canvas.VertexMode.TRIANGLES, at.length, at, 0, in, 0, null, 0, t, 0, t.length, p);
        framed.recycle();
        return out;
    }

    /** What Straightener draws around the picture, for a photo: its own colours out of focus, darker towards the corners, and the picture's shadow. */
    private static void backdrop(Canvas to, Bitmap from, float[] at, float[] in, short[] t, Paint picture) {
        int w = from.getWidth(), h = from.getHeight(), sw = 32, sh = 20;
        Bitmap half = Bitmap.createScaledBitmap(from, w / 4, h / 4, true), eighth = Bitmap.createScaledBitmap(half, 4 * sw, 4 * sh, true), small = Bitmap.createScaledBitmap(eighth, sw, sh, true);
        int[] px = new int[sw * sh];
        small.getPixels(px, 0, sw, 0, 0, sw, sh);
        px = Backdrop.colours(px, sw, sh);
        Bitmap soft = Bitmap.createBitmap(px, sw, sh, Bitmap.Config.ARGB_8888);
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
        to.drawBitmap(soft, null, new Rect(0, 0, w, h), p);
        // the shadow: the outline, drawn small and blurred
        Bitmap outline = Bitmap.createBitmap(w / 4, h / 4, Bitmap.Config.ARGB_8888);
        Canvas o = new Canvas(outline);
        o.scale(0.25f, 0.25f);
        o.drawVertices(Canvas.VertexMode.TRIANGLES, at.length, at, 0, in, 0, null, 0, t, 0, t.length, picture);
        Paint blur = new Paint();
        blur.setMaskFilter(new BlurMaskFilter(Math.max(1, 0.012f * w), BlurMaskFilter.Blur.NORMAL));
        int[] offset = new int[2];
        Bitmap shadow = outline.extractAlpha(blur, offset);
        p.setColor(0x80000000);
        to.save();
        to.scale(4, 4);
        to.drawBitmap(shadow, offset[0], offset[1], p);
        to.restore();
        for (Bitmap b : new Bitmap[]{half, eighth, small, soft, outline, shadow}) if (b != from) b.recycle();
    }
}
