package com.kooo.evcam.ui;

import android.content.Context;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

/**
 * AutoCam: the main screen's four camera tiles, each at its camera's true shape, as large as the space allows, all
 * centred (no crop pinned to a corner). Front and rear (landscape, 16:10) are stacked on the left; the side cameras,
 * which the car mounts turned and AutoCam shows upright (portrait, 10:16), stand side by side on the right. With the
 * pictures straightened (AutoCam 1.3.0) all four are landscape, two by two.
 *
 * Children are the tiles, told apart by android:tag ("front", "back", "left", "right"). For the large view
 * ({@link #setLarge}) one tile, or all four together, are scaled up in place into an area that may reach beyond this
 * layout: each camera surface keeps its size, so the picture transform and the recording are untouched. A tile's
 * overlays (name, health badge) are scaled back so they keep their size; tag them "overlay_bottom_start" or
 * "overlay_top_end".
 */
public class CameraGridLayout extends ViewGroup {
    private static final float LANDSCAPE = 16f / 10f;
    private static final float PORTRAIT = 10f / 16f;

    private final int gap;
    private String large;                 // null: the normal grid; "all", or one camera's tag
    private final RectF target = new RectF();   // where the large view goes, in this layout's coordinates

    public CameraGridLayout(Context c) { this(c, null); }

    public CameraGridLayout(Context c, AttributeSet a) {
        super(c, a);
        gap = Math.round(12 * c.getResources().getDisplayMetrics().density);
        setClipChildren(false);
    }

    /** The large view: one camera ("front"...) or "all", filling the area given in this layout's coordinates; null = off. */
    public void setLarge(String camera, RectF area) {
        large = camera;
        if (area != null) target.set(area);
        requestLayout();
    }

    /** The tile under a point of the large view ("all" only), or null. */
    public String cameraAt(float x, float y) {
        for (int i = 0; i < getChildCount() && i < rects.length; i++) {
            View v = getChildAt(i);
            if (v.getVisibility() != VISIBLE) continue;
            float w = rects[i][2] * v.getScaleX(), h = rects[i][3] * v.getScaleY();
            float l = rects[i][0] + v.getTranslationX(), t = rects[i][1] + v.getTranslationY();
            if (x >= l && x < l + w && y >= t && y < t + h) return String.valueOf(v.getTag());
        }
        return null;
    }

    private boolean sidesWide;

    /** AutoCam 1.3.0: straightened side pictures are wide ones: two by two, front and rear above, left and right below. */
    public void setSidesWide(boolean wide) {
        if (sidesWide == wide) return;
        sidesWide = wide;
        requestLayout();
    }

    private View tile(String tag) {
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            if (tag.equals(v.getTag()) && v.getVisibility() != GONE) return v;
        }
        return null;
    }

    private final int[][] rects = new int[4][4];   // l, t, w, h per child index (up to 4)

    private void compute(int W, int H) {
        View f = tile("front"), b = tile("back"), l = tile("left"), r = tile("right");
        for (int[] rr : rects) { rr[0] = rr[1] = rr[2] = rr[3] = 0; }
        if (f != null && b != null && l != null && r != null && sidesWide) {
            float h = Math.min((H - gap) / 2f, (W - gap) / 2f / LANDSCAPE), w = h * LANDSCAPE;
            float x0 = (W - 2 * w - gap) / 2f, y0 = (H - 2 * h - gap) / 2f;
            set(f, x0, y0, w, h);
            set(b, x0 + w + gap, y0, w, h);
            set(l, x0, y0 + h + gap, w, h);
            set(r, x0 + w + gap, y0 + h + gap, w, h);
            return;
        }
        if (f != null && b != null && l != null && r != null) {
            float hL = (H - gap) / 2f;           // a landscape tile's height
            float hS = H;                         // a portrait tile's height
            float wL = hL * LANDSCAPE;
            float sidesRoom = W - wL - 2 * gap;
            if (2 * hS * PORTRAIT > sidesRoom) hS = sidesRoom / (2 * PORTRAIT);
            if (hS < hL * 1.2f) {                 // very narrow: scale everything down together
                float total = hL * LANDSCAPE + 2 * H * PORTRAIT + 2 * gap;
                float k = Math.max(0.1f, (W - 2 * gap) / (total - 2 * gap));
                hL *= k; hS = Math.min(H, H * k); wL = hL * LANDSCAPE;
            }
            float wS = hS * PORTRAIT;
            float used = wL + 2 * wS + 2 * gap;
            float x0 = Math.max(0, (W - used) / 2f);
            float colH = 2 * hL + gap;
            float yL = (H - colH) / 2f;
            set(f, x0, yL, wL, hL);
            set(b, x0, yL + hL + gap, wL, hL);
            float yS = (H - hS) / 2f;
            set(l, x0 + wL + gap, yS, wS, hS);
            set(r, x0 + wL + gap + wS + gap, yS, wS, hS);
            return;
        }
        // other camera counts: the tiles there in one row, equal widths
        int n = 0;
        for (int i = 0; i < getChildCount(); i++) if (getChildAt(i).getVisibility() != GONE) n++;
        if (n == 0) return;
        float w = (W - (n - 1) * gap) / (float) n;
        int k = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            if (v.getVisibility() == GONE) continue;
            set(v, k * (w + gap), 0, w, H);
            k++;
        }
    }

    private void set(View v, float x, float y, float w, float h) {
        int i = indexOfChild(v);
        if (i < 0 || i >= rects.length) return;
        rects[i][0] = Math.round(x); rects[i][1] = Math.round(y);
        rects[i][2] = Math.max(1, Math.round(w)); rects[i][3] = Math.max(1, Math.round(h));
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int W = MeasureSpec.getSize(wSpec), H = MeasureSpec.getSize(hSpec);
        setMeasuredDimension(W, H);
        compute(W, H);
        for (int i = 0; i < getChildCount() && i < rects.length; i++) {
            View v = getChildAt(i);
            if (v.getVisibility() == GONE) continue;
            v.measure(MeasureSpec.makeMeasureSpec(rects[i][2], MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(rects[i][3], MeasureSpec.EXACTLY));
        }
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int W = r - l, H = b - t;
        for (int i = 0; i < getChildCount() && i < rects.length; i++) {
            View v = getChildAt(i);
            if (v.getVisibility() == GONE) continue;
            v.layout(rects[i][0], rects[i][1], rects[i][0] + rects[i][2], rects[i][1] + rects[i][3]);
        }
        applyLarge();
    }

    private void applyLarge() {
        // the box around all tiles, to scale them together
        float bl = Float.MAX_VALUE, bt = Float.MAX_VALUE, br = 0, bb = 0;
        for (int i = 0; i < getChildCount() && i < rects.length; i++) {
            if (getChildAt(i).getVisibility() == GONE) continue;
            bl = Math.min(bl, rects[i][0]); bt = Math.min(bt, rects[i][1]);
            br = Math.max(br, rects[i][0] + rects[i][2]); bb = Math.max(bb, rects[i][1] + rects[i][3]);
        }
        for (int i = 0; i < getChildCount() && i < rects.length; i++) {
            View v = getChildAt(i);
            if (v.getVisibility() == GONE) continue;
            boolean all = "all".equals(large), mine = large != null && large.equals(v.getTag());
            v.setPivotX(0f); v.setPivotY(0f);
            if (large == null || (!all && !mine)) {
                v.setScaleX(1f); v.setScaleY(1f);
                v.setTranslationX(0f); v.setTranslationY(0f);
                v.setVisibility(large == null ? VISIBLE : INVISIBLE);
                scaleOverlays(v, 1f);
                continue;
            }
            float ox = all ? bl : rects[i][0], oy = all ? bt : rects[i][1];
            float ow = all ? br - bl : rects[i][2], oh = all ? bb - bt : rects[i][3];
            float s = Math.max(0.1f, Math.min(target.width() / ow, target.height() / oh));
            float x0 = target.centerX() - ow * s / 2f, y0 = target.centerY() - oh * s / 2f;
            v.setVisibility(VISIBLE);
            v.setScaleX(s); v.setScaleY(s);
            v.setTranslationX(x0 + (rects[i][0] - ox) * s - rects[i][0]);
            v.setTranslationY(y0 + (rects[i][1] - oy) * s - rects[i][1]);
            scaleOverlays(v, s);
        }
    }

    private static void scaleOverlays(View tile, float s) {
        if (!(tile instanceof ViewGroup)) return;
        ViewGroup g = (ViewGroup) tile;
        for (int i = 0; i < g.getChildCount(); i++) {
            View o = g.getChildAt(i);
            Object tag = o.getTag();
            if (!(tag instanceof String) || !((String) tag).startsWith("overlay")) continue;
            if ("overlay_center".equals(tag)) {
                o.setPivotX(o.getWidth() / 2f);
                o.setPivotY(o.getHeight() / 2f);
                o.setScaleX(1f / s);
                o.setScaleY(1f / s);
                o.setTranslationX(0);
                o.setTranslationY(0);
                continue;
            }
            boolean topEnd = "overlay_top_end".equals(tag);
            o.setPivotX(topEnd ? o.getWidth() : 0);
            o.setPivotY(topEnd ? 0 : o.getHeight());
            o.setScaleX(1f / s);
            o.setScaleY(1f / s);
            // keep the overlay's margin to the tile's edge the same on screen as in the grid
            FrameLayout.LayoutParams lp = o.getLayoutParams() instanceof FrameLayout.LayoutParams ? (FrameLayout.LayoutParams) o.getLayoutParams() : null;
            if (lp == null || s == 1f) { o.setTranslationX(0); o.setTranslationY(0); continue; }
            float k = 1f / s - 1f;   // negative: a margin m in the tile shows as m * s; move the overlay by m * k
            o.setTranslationX(topEnd ? -lp.rightMargin * k : lp.leftMargin * k);
            o.setTranslationY(topEnd ? lp.topMargin * k : -lp.bottomMargin * k);
        }
    }
}
