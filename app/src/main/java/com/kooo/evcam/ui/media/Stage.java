package com.kooo.evcam.ui.media;

import android.annotation.SuppressLint;
import android.graphics.Outline;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.kooo.evcam.R;
import com.kooo.evcam.ui.kit.Kit;

import java.util.LinkedHashMap;
import java.util.Map;

/** The black area with one or four pictures, two by two, each with its camera's name. */
@SuppressLint("ViewConstructor")
public final class Stage extends ViewGroup {
    /** One camera's place: what is put into it, its name, and a word when there is no picture. */
    public static final class Tile {
        public final String camera;
        public final FrameLayout view;
        public final TextView name, word;
        Tile(String c, FrameLayout v, TextView n, TextView w) { camera = c; view = v; name = n; word = w; }

        public void say(String text) { Kit.put(word, text); Kit.shown(word, !text.isEmpty()); }
    }

    public final Map<String, Tile> tiles = new LinkedHashMap<>();
    private final int gap;
    private String only;      // one camera, or null for all
    private final java.util.Set<String> there = new java.util.HashSet<>();

    public Stage(Kit k, java.util.function.Function<String, View> content, java.util.function.Consumer<String> tap) {
        super(k.ctx);
        gap = k.dp(6);
        setBackgroundColor(0xFF0B0D10);
        setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), k.dp(24)); }
        });
        setClipToOutline(true);
        for (String cam : MediaGroup.CAMERAS) {
            FrameLayout f = new FrameLayout(k.ctx);
            f.setBackgroundColor(0xFF161A20);
            f.addView(content.apply(cam), new FrameLayout.LayoutParams(Kit.MATCH, Kit.MATCH, Gravity.CENTER));
            TextView w = k.text("", 26, R.color.autocam_large_text);
            w.setGravity(Gravity.CENTER);
            w.setAlpha(0.8f);
            w.setPadding(k.dp(40), 0, k.dp(40), 0);
            Kit.shown(w, false);
            f.addView(w, new FrameLayout.LayoutParams(Kit.MATCH, Kit.MATCH));
            TextView n = k.title(MediaGroup.cameraName(cam), 24);
            n.setTextColor(k.c(R.color.autocam_large_text));
            n.setBackground(k.round(R.color.autocam_large_button, 12));
            n.setPadding(k.dp(16), k.dp(6), k.dp(16), k.dp(6));
            FrameLayout.LayoutParams np = new FrameLayout.LayoutParams(Kit.WRAP, Kit.WRAP, Gravity.BOTTOM | Gravity.START);
            np.setMargins(k.dp(16), 0, 0, k.dp(16));
            f.addView(n, np);
            f.setContentDescription(MediaGroup.cameraName(cam) + " camera");
            f.setOnClickListener(v -> tap.accept(cam));
            tiles.put(cam, new Tile(cam, f, n, w));
            addView(f);
        }
    }

    public String only() { return only; }

    /** Which cameras there is something of: the others get no place. */
    public void cameras(java.util.Set<String> have) {
        there.clear();
        there.addAll(have);
        show(only);
    }

    /** One camera at full size, or null: all of them. */
    public void show(String camera) {
        only = camera;
        for (Tile t : tiles.values()) Kit.shown(t.view, camera == null ? there.isEmpty() || there.contains(t.camera) : camera.equals(t.camera));
        requestLayout();
    }

    private int count() {
        int n = 0;
        for (Tile t : tiles.values()) if (t.view.getVisibility() != GONE) n++;
        return Math.max(1, n);
    }

    @Override protected void onMeasure(int w, int h) {
        int W = MeasureSpec.getSize(w), H = MeasureSpec.getSize(h), n = count();
        setMeasuredDimension(W, H);
        int cw = n == 1 ? W : (W - gap) / 2, ch = n <= 2 ? H : (H - gap) / 2;
        for (Tile t : tiles.values()) if (t.view.getVisibility() != GONE)
            t.view.measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(ch, MeasureSpec.EXACTLY));
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int i = 0;
        for (Tile x : tiles.values()) {
            if (x.view.getVisibility() == GONE) continue;
            int w = x.view.getMeasuredWidth(), h = x.view.getMeasuredHeight();
            int left = (i % 2) * (w + gap), top = (i / 2) * (h + gap);
            i++;
            x.view.layout(left, top, left + w, top + h);
        }
    }
}
