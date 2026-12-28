package com.kooo.evcam.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.view.View;

import com.kooo.evcam.R;

/** The picture of a button that floats over other apps: a dark disc that reads on a light and on a dark map. Opens AutoCam (a camera, with a red dot while it records) or records (a red disc, a square while recording). */
public final class FloatingButton extends View {
    private static final int DISC = 0xF0161B22, EDGE = 0x66FFFFFF, SIGN = 0xFFFFFFFF, RED = 0xFFFF453A;
    private final boolean records;
    private final Drawable sign;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private boolean recording;

    public FloatingButton(Context c, boolean records) {
        super(c);
        this.records = records;
        sign = records ? null : c.getDrawable(R.drawable.kit_live).mutate();
        if (sign != null) sign.setTint(SIGN);
        setRecording(false);
    }

    public void setRecording(boolean on) {
        recording = on;
        setContentDescription(records ? (on ? "Stop recording" : "Start recording") : on ? "Open AutoCam (recording)" : "Open AutoCam");
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        float s = Math.min(getWidth(), getHeight()), x = getWidth() / 2f, y = getHeight() / 2f, r = s / 2f - Math.max(1f, s * 0.02f);
        p.setStyle(Paint.Style.FILL);
        p.setColor(DISC);
        c.drawCircle(x, y, r, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1.5f, s * 0.02f));
        p.setColor(EDGE);
        c.drawCircle(x, y, r - p.getStrokeWidth() / 2, p);
        if (!records) {
            int h = Math.round(s * 0.27f);
            sign.setBounds(Math.round(x) - h, Math.round(y) - h, Math.round(x) + h, Math.round(y) + h);
            sign.draw(c);
            if (!recording) return;
            float d = s * 0.13f, dx = x + r * 0.68f, dy = y - r * 0.68f;
            p.setStyle(Paint.Style.FILL);
            p.setColor(DISC | 0xFF000000);
            c.drawCircle(dx, dy, d + s * 0.03f, p);
            p.setColor(RED);
            c.drawCircle(dx, dy, d, p);
            return;
        }
        p.setStrokeWidth(s * 0.045f);
        p.setColor(SIGN);
        c.drawCircle(x, y, s * 0.31f, p);
        p.setStyle(Paint.Style.FILL);
        p.setColor(RED);
        if (recording) c.drawRoundRect(x - s * 0.13f, y - s * 0.13f, x + s * 0.13f, y + s * 0.13f, s * 0.04f, s * 0.04f, p);
        else c.drawCircle(x, y, s * 0.235f, p);
    }
}
