package com.kooo.evcam.ui;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/** A little car seen from above with the view of one camera (or of all four) filled in: which camera a button means. */
public final class CamGlyph extends Drawable {
    private final String camera;
    private final int sizePx;
    private final Paint car = new Paint(Paint.ANTI_ALIAS_FLAG), view = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    /** camera: "front", "back", "left", "right" or "all". */
    public CamGlyph(String camera, int sizePx, int carColor, int viewColor) {
        this.camera = camera;
        this.sizePx = sizePx;
        car.setStyle(Paint.Style.STROKE);
        car.setStrokeWidth(sizePx * 0.055f);
        car.setStrokeJoin(Paint.Join.ROUND);
        car.setColor(carColor);
        view.setColor(viewColor);
    }

    @Override public void draw(Canvas c) {
        RectF b = new RectF(getBounds());
        float s = Math.min(b.width(), b.height()), cx = b.centerX(), cy = b.centerY();
        float hw = s * 0.13f, hh = s * 0.235f;
        for (String side : new String[]{"front", "back", "left", "right"}) {
            if (!camera.equals("all") && !camera.equals(side)) continue;
            path.reset();
            float reach = s * 0.48f, wide = s * 0.30f;
            switch (side) {
                case "front": wedge(cx - hw * 0.6f, cy - hh - s * 0.05f, cx + hw * 0.6f, cy - hh - s * 0.05f, cx + wide, cy - reach, cx - wide, cy - reach); break;
                case "back": wedge(cx - hw * 0.6f, cy + hh + s * 0.05f, cx + hw * 0.6f, cy + hh + s * 0.05f, cx + wide, cy + reach, cx - wide, cy + reach); break;
                case "left": wedge(cx - hw - s * 0.05f, cy - hw * 0.6f, cx - hw - s * 0.05f, cy + hw * 0.6f, cx - reach, cy + wide, cx - reach, cy - wide); break;
                default: wedge(cx + hw + s * 0.05f, cy - hw * 0.6f, cx + hw + s * 0.05f, cy + hw * 0.6f, cx + reach, cy + wide, cx + reach, cy - wide);
            }
            c.drawPath(path, view);
        }
        c.drawRoundRect(cx - hw, cy - hh, cx + hw, cy + hh, hw * 0.7f, hw * 0.7f, car);
        c.drawLine(cx - hw * 0.6f, cy - hh * 0.42f, cx + hw * 0.6f, cy - hh * 0.42f, car);   // the windscreen: which end is the front
    }

    private void wedge(float... p) {
        path.moveTo(p[0], p[1]);
        for (int i = 2; i < p.length; i += 2) path.lineTo(p[i], p[i + 1]);
        path.close();
    }

    @Override public int getIntrinsicWidth() { return sizePx; }
    @Override public int getIntrinsicHeight() { return sizePx; }
    @Override public void setAlpha(int alpha) { car.setAlpha(alpha); view.setAlpha(alpha); }
    @Override public void setColorFilter(ColorFilter f) { car.setColorFilter(f); view.setColorFilter(f); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
