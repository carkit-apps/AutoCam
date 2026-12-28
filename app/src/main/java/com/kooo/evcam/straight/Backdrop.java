package com.kooo.evcam.straight;

/**
 * AutoCam 1.4.0: the colours behind a photo that shows everything the camera sees: the photo itself, made very small, out
 * of focus, calmer and darker towards the corners. The same sums as the graphics chip's (Straightener). No Android in here.
 */
public final class Backdrop {
    private Backdrop() {}

    /** From a very small picture (0xAARRGGBB, row by row) to the backdrop's colours, in the same size. */
    public static int[] colours(int[] px, int w, int h) {
        float[] a = new float[3 * w * h];
        for (int i = 0; i < w * h; i++) { a[3 * i] = px[i] >> 16 & 255; a[3 * i + 1] = px[i] >> 8 & 255; a[3 * i + 2] = px[i] & 255; }
        a = soft(soft(a, w, h, 1, 0), w, h, 0, 1);
        int[] out = new int[w * h];
        float[] add = {14, 18, 26};
        for (int j = 0; j < h; j++) for (int i = 0; i < w; i++) {
            int n = 3 * (j * w + i), colour = 0xFF;
            float x = 2f * (i + 0.5f) / w - 1, y = 2f * (j + 0.5f) / h - 1;
            float grey = (a[n] + a[n + 1] + a[n + 2]) / 3, light = 1.08f - 0.38f * (0.45f * x * x + 0.55f * y * y);
            for (int c = 0; c < 3; c++) colour = colour << 8 | Math.max(0, Math.min(255, Math.round(((grey + (a[n + c] - grey) * 1.7f) * 0.5f + add[c]) * light)));
            out[j * w + i] = colour;
        }
        return out;
    }

    private static float[] soft(float[] a, int w, int h, int dx, int dy) {
        float[] out = new float[a.length];
        for (int j = 0; j < h; j++) for (int i = 0; i < w; i++) {
            float all = 0;
            for (int k = -7; k <= 7; k++) {
                float g = (float) Math.exp(-k * k / 14.0);
                int from = 3 * (Math.max(0, Math.min(h - 1, j + k * dy)) * w + Math.max(0, Math.min(w - 1, i + k * dx)));
                for (int c = 0; c < 3; c++) out[3 * (j * w + i) + c] += g * a[from + c];
                all += g;
            }
            for (int c = 0; c < 3; c++) out[3 * (j * w + i) + c] /= all;
        }
        return out;
    }
}
