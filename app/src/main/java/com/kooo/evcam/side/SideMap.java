package com.kooo.evcam.side;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import com.kooo.evcam.R;
import com.kooo.evcam.ui.kit.Kit;

/**
 * AutoCam 1.1.0: a small drawing of the car's screen with a map on it, that shows what the side cameras do: an arrow
 * blinks left and the left window comes, then the same on the right. The two windows can be dragged to their place.
 */
@SuppressLint("ViewConstructor")
public final class SideMap extends View {
    private static final long TURN_MS = 3200, BLINK_MS = 400;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Kit k;
    private final SideSettings set;
    private final int screenW, screenH;
    private final Runnable moved;
    private int dragging;
    private float grabX, grabY;
    private int[] at = {0, 0};

    public SideMap(Context c, Kit k, SideSettings set, int screenW, int screenH, Runnable moved) {
        super(c);
        this.k = k;
        this.set = set;
        this.screenW = screenW;
        this.screenH = screenH;
        this.moved = moved;
        setContentDescription("Drawing of the car's screen with the two side camera windows");
    }

    @Override protected void onMeasure(int w, int h) {
        int width = MeasureSpec.getSize(w);
        setMeasuredDimension(width, Math.round(width * (float) screenH / screenW));
    }

    private float scale() { return getWidth() / (float) screenW; }

    @Override protected void onDraw(Canvas c) {
        boolean night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        float w = getWidth(), h = getHeight(), round = k.dp(24);
        Path clip = new Path();
        r.set(0, 0, w, h);
        clip.addRoundRect(r, round, round, Path.Direction.CW);
        c.save();
        c.clipPath(clip);
        map(c, w, h, night);

        long t = SystemClock.uptimeMillis();
        boolean on = set.on(), always = set.always(), both = set.both();
        int turning = (t / TURN_MS) % 2 == 0 ? SideRules.LEFT : SideRules.RIGHT;
        int lit = dragging != 0 ? dragging : always || both ? SideRules.BOTH : turning;
        if (!always && dragging == 0) arrow(c, turning, (t / BLINK_MS) % 2 == 0, w, h);
        window(c, SideRules.LEFT, (lit & SideRules.LEFT) != 0);
        window(c, SideRules.RIGHT, (lit & SideRules.RIGHT) != 0);
        c.restore();
        if (isShown() && !(always && on)) postInvalidateDelayed(BLINK_MS / 2);
    }

    private void map(Canvas c, float w, float h, boolean night) {
        c.drawColor(night ? 0xFF1D242C : 0xFFE8ECE6);
        p.setStyle(Paint.Style.FILL);
        p.setColor(night ? 0xFF22332A : 0xFFD0E4C8);
        r.set(w * 0.60f, -h * 0.1f, w * 0.90f, h * 0.30f);
        c.drawRoundRect(r, k.dp(40), k.dp(40), p);
        p.setColor(night ? 0xFF1B2F43 : 0xFFBEDCF0);
        r.set(-w * 0.1f, h * 0.06f, w * 0.22f, h * 0.26f);
        c.drawRoundRect(r, k.dp(50), k.dp(50), p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setColor(night ? 0xFF39434E : 0xFFFFFFFF);
        p.setStrokeWidth(k.dp(12));
        c.drawLine(-20, h * 0.40f, w + 20, h * 0.30f, p);
        c.drawLine(w * 0.28f, -20, w * 0.36f, h + 20, p);
        c.drawLine(w * 0.70f, -20, w * 0.64f, h + 20, p);
        c.drawLine(-20, h * 0.86f, w + 20, h * 0.80f, p);
        // the route
        Path route = new Path();
        route.moveTo(w * 0.50f, h * 0.70f);
        route.lineTo(w * 0.50f, h * 0.35f);
        route.lineTo(w * 0.68f, h * 0.333f);
        route.lineTo(w * 0.70f, -20);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setColor(0xFF4C8DF5);
        p.setStrokeWidth(k.dp(12));
        c.drawPath(route, p);
        // the car
        float s = k.dp(20);
        Path car = new Path();
        car.moveTo(w * 0.50f, h * 0.70f - s);
        car.lineTo(w * 0.50f + s * 0.8f, h * 0.70f + s);
        car.lineTo(w * 0.50f, h * 0.70f + s * 0.55f);
        car.lineTo(w * 0.50f - s * 0.8f, h * 0.70f + s);
        car.close();
        p.setStyle(Paint.Style.FILL);
        p.setColor(night ? 0xFFFFFFFF : 0xFF1F5FC4);
        c.drawPath(car, p);
    }

    /** The turn signal's arrow at the top, on the side that is indicated. */
    private void arrow(Canvas c, int side, boolean lamp, float w, float h) {
        float cx = side == SideRules.LEFT ? w * 0.43f : w * 0.57f, cy = h * 0.11f, a = k.dp(26);
        float d = side == SideRules.LEFT ? -1 : 1;
        Path q = new Path();
        q.moveTo(cx + d * a, cy);
        q.lineTo(cx, cy - a);
        q.lineTo(cx, cy - a * 0.45f);
        q.lineTo(cx - d * a, cy - a * 0.45f);
        q.lineTo(cx - d * a, cy + a * 0.45f);
        q.lineTo(cx, cy + a * 0.45f);
        q.lineTo(cx, cy + a);
        q.close();
        p.setStyle(Paint.Style.FILL);
        p.setColor(lamp ? 0xFF23B45B : 0x5523B45B);
        c.drawPath(q, p);
    }

    private void place(int side, RectF out) {
        float s = scale();
        int[] xy = dragging == side ? at : set.place(side, screenW, screenH);
        out.set(xy[0] * s, xy[1] * s, (xy[0] + set.width()) * s, (xy[1] + set.height()) * s);
    }

    private void window(Canvas c, int side, boolean lit) {
        place(side, r);
        float round = k.dp(10);
        if (lit) {
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFF20262D);
            c.drawRoundRect(r, round, round, p);
            // a road with a lane line, as the camera sees it
            c.save();
            c.clipRect(r);
            p.setColor(0xFF7FA6C8);
            c.drawRect(r.left, r.top, r.right, r.top + r.height() * 0.36f, p);
            p.setColor(0xFF4A5560);
            c.drawRect(r.left, r.top + r.height() * 0.36f, r.right, r.bottom, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(k.dp(4));
            p.setColor(0xFFFFFFFF);
            boolean l = side == SideRules.LEFT;
            float far = l ? r.left + r.width() * 0.40f : r.right - r.width() * 0.40f;
            c.drawLine(far, r.top + r.height() * 0.36f, l ? r.left + r.width() * 0.62f : r.right - r.width() * 0.62f, r.bottom, p);
            // a car coming from behind
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFFD8463C);
            float cw = r.width() * 0.17f, cx = l ? r.left + r.width() * 0.26f : r.right - r.width() * 0.26f, cy = r.top + r.height() * 0.50f;
            c.drawRoundRect(cx - cw / 2, cy - cw * 0.34f, cx + cw / 2, cy + cw * 0.34f, k.dp(5), k.dp(5), p);
            p.setColor(0xFFFFE9A8);
            c.drawCircle(cx - cw * 0.32f, cy + cw * 0.10f, Math.max(2, cw * 0.09f), p);
            c.drawCircle(cx + cw * 0.32f, cy + cw * 0.10f, Math.max(2, cw * 0.09f), p);
            c.restore();
        } else {
            p.setStyle(Paint.Style.FILL);
            p.setColor((k.c(R.color.kit_tile) & 0xFFFFFF) | 0xA0000000);
            c.drawRoundRect(r, round, round, p);
        }
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(k.dp(3));
        p.setColor(k.c(lit ? R.color.kit_accent : R.color.kit_faint));
        c.drawRoundRect(r, round, round, p);
        p.setStyle(Paint.Style.FILL);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        p.setTextSize(k.dp(22));
        p.setColor(lit ? 0xFFFFFFFF : k.c(R.color.kit_text));
        String name = side == SideRules.LEFT ? "Left" : "Right";
        if (!lit) { c.drawText(name, r.centerX(), r.centerY() + k.dp(8), p); return; }
        // on the picture: a dark plate at the outer lower corner, as the window itself has it
        float tw = p.measureText(name) + k.dp(24), th = k.dp(36), x = side == SideRules.LEFT ? r.left + k.dp(10) : r.right - k.dp(10) - tw, y = r.bottom - k.dp(10) - th;
        p.setColor(0xB3000000);
        c.drawRoundRect(x, y, x + tw, y + th, k.dp(8), k.dp(8), p);
        p.setColor(0xFFFFFFFF);
        c.drawText(name, x + tw / 2, y + k.dp(26), p);
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override public boolean onTouchEvent(MotionEvent e) {
        if (!isEnabled()) return false;
        float s = scale();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                for (int side : new int[]{SideRules.LEFT, SideRules.RIGHT}) {
                    place(side, r);
                    r.inset(-k.dp(16), -k.dp(16));
                    if (!r.contains(e.getX(), e.getY())) continue;
                    int[] xy = set.place(side, screenW, screenH);
                    at = new int[]{xy[0], xy[1]};
                    grabX = e.getX() / s - xy[0];
                    grabY = e.getY() / s - xy[1];
                    dragging = side;
                    getParent().requestDisallowInterceptTouchEvent(true);
                    invalidate();
                    return true;
                }
                return false;
            case MotionEvent.ACTION_MOVE:
                if (dragging == 0) return false;
                at = SideRules.keepOnScreen(Math.round(e.getX() / s - grabX), Math.round(e.getY() / s - grabY), screenW, screenH, set.width(), set.height());
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (dragging == 0) return false;
                if (e.getActionMasked() == MotionEvent.ACTION_UP) set.setPlace(dragging, at[0], at[1]);
                dragging = 0;
                invalidate();
                moved.run();
                return true;
            default:
                return super.onTouchEvent(e);
        }
    }
}
