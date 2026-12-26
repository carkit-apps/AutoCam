package com.kooo.evcam.ui;

import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.kooo.evcam.MainActivity;
import com.kooo.evcam.R;
import com.kooo.evcam.ui.kit.Kit;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * AutoCam 1.1.0: Live cameras for use while driving: one camera over the whole screen (the rear one first) or all four,
 * with a bar of big buttons at the left. The camera tiles are only scaled up in place (CameraGridLayout), nothing about
 * the cameras or the recording changes. It stays until it is closed: by its button, by the steering-wheel key, or by R
 * and the car's own 360 view (MainActivity watches those).
 */
public final class LargeView {
    public static final String ALL = "all", FIRST = "back";
    private static final String[][] CHOICES = {{"back", "Rear"}, {"front", "Front"}, {"left", "Left"}, {"right", "Right"}, {ALL, "All four"}};

    private final MainActivity act;
    private final Kit k;
    private final View root, rail, top, bottom, touch;
    private final LinearLayout bar;
    private final CameraGridLayout grid;
    private final Map<String, View[]> rows = new LinkedHashMap<>();   // { row, picture, label }
    private TextView state;
    private String camera;          // null = closed
    private boolean byKey;
    private float downX, downY;

    public LargeView(MainActivity act) {
        this.act = act;
        k = new Kit(act);
        root = act.findViewById(R.id.app_root);
        rail = act.findViewById(R.id.rail);
        top = act.findViewById(R.id.live_top);
        bottom = act.findViewById(R.id.live_bottom);
        touch = act.findViewById(R.id.large_touch);
        bar = act.findViewById(R.id.large_bar);
        grid = act.findViewById(R.id.autocam_grid);
        build();
        touch.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) { downX = e.getX(); downY = e.getY(); }
            if (e.getActionMasked() == MotionEvent.ACTION_UP) v.performClick();
            return true;
        });
        touch.setOnClickListener(v -> tapped());
        root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (camera != null && (r - l != or - ol || b - t != ob - ot)) root.post(this::place);
        });
    }

    private void build() {
        bar.removeAllViews();
        bar.addView(barButton(k.ctx.getDrawable(R.drawable.kit_close), "Close", () -> act.closeLargeView(), null), new LinearLayout.LayoutParams(Kit.MATCH, k.dp(128)));
        bar.addView(k.space(1, 28));
        for (String[] c : CHOICES) {
            View row = barButton(null, ALL.equals(c[0]) && !there("left") ? "Both" : c[1], () -> pick(c[0]), c[0]);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(Kit.MATCH, k.dp(136));
            p.bottomMargin = k.dp(16);
            bar.addView(row, p);
        }
        bar.addView(new View(act), new LinearLayout.LayoutParams(1, 0, 1f));
        state = k.text("", 26, R.color.kit_on_accent);
        state.setGravity(Gravity.CENTER);
        state.setTextColor(0xFFC4CBD3);
        bar.addView(state, new LinearLayout.LayoutParams(Kit.MATCH, Kit.WRAP));
    }

    private View barButton(Drawable icon, String text, Runnable run, String id) {
        LinearLayout row = k.horizontal();
        row.setPadding(k.dp(22), 0, k.dp(12), 0);
        ImageView i = new ImageView(act);
        if (icon != null) { i.setImageDrawable(icon.mutate()); i.setColorFilter(0xFFFFFFFF); }
        row.addView(i, new LinearLayout.LayoutParams(k.dp(id == null ? 52 : 84), k.dp(id == null ? 52 : 84)));
        TextView t = k.title(text, 30);
        t.setTextColor(0xFFFFFFFF);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, Kit.WRAP, 1f);
        tp.setMarginStart(k.dp(id == null ? 34 : 18));
        row.addView(t, tp);
        row.setContentDescription(text);
        row.setOnClickListener(v -> run.run());
        row.setBackground(k.pressable(R.color.autocam_large_button, 28));
        if (id != null) rows.put(id, new View[]{row, i, t});
        return row;
    }

    // ==================== open, close ====================

    public boolean isOpen() { return camera != null; }

    /** Opened by the steering-wheel key: closing goes back to what was in front before. */
    public boolean byKey() { return byKey; }

    public void open(String cam, boolean key) {
        byKey = key;
        root.setBackgroundColor(k.c(R.color.autocam_large_bg));
        rail.setVisibility(View.INVISIBLE);
        top.setVisibility(View.INVISIBLE);
        bottom.setVisibility(View.INVISIBLE);
        bar.setVisibility(View.VISIBLE);
        touch.setVisibility(View.VISIBLE);
        pick(cam == null || !there(cam) ? firstThere() : cam);
        act.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    public void close() {
        if (camera == null) return;
        camera = null;
        byKey = false;
        root.setBackgroundColor(k.c(R.color.kit_bg));
        bar.setVisibility(View.GONE);
        touch.setVisibility(View.GONE);
        rail.setVisibility(View.VISIBLE);
        top.setVisibility(View.VISIBLE);
        bottom.setVisibility(View.VISIBLE);
        grid.setLarge(null, null);
        act.getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private boolean there(String cam) {
        if (ALL.equals(cam)) return there("back") || there("left");     // more than one camera (AutoCam 1.2.3)
        View t = grid.findViewWithTag(cam);
        return t != null && t.getVisibility() != View.GONE;
    }

    private String firstThere() { return there(FIRST) ? FIRST : "front"; }

    private void pick(String cam) {
        camera = cam;
        for (Map.Entry<String, View[]> e : rows.entrySet()) {
            boolean on = e.getKey().equals(cam);
            View[] r = e.getValue();
            Kit.shown(r[0], there(e.getKey()));
            r[0].setBackground(k.pressable(on ? R.color.autocam_large_chosen : R.color.autocam_large_button, 28));
            ((ImageView) r[1]).setImageDrawable(new CamGlyph(e.getKey(), k.dp(84), on ? 0xFFFFFFFF : 0xFFAEB7C1, on ? 0xFFFFFFFF : 0xFF6E93D6));
        }
        place();
    }

    /** The picture area: everything right of the bar. */
    private void place() {
        if (camera == null || root.getWidth() == 0) return;
        int[] a = new int[2], b = new int[2];
        root.getLocationInWindow(a);
        grid.getLocationInWindow(b);
        float left = a[0] - b[0] + bar.getLayoutParams().width, topY = a[1] - b[1];
        float m = k.dp(16);
        grid.setLarge(camera, new RectF(left + m, topY + m, a[0] - b[0] + root.getWidth() - m, topY + root.getHeight() - m));
    }

    /** A tap on the picture: from all four to the one touched, from one camera to the next. */
    private void tapped() {
        if (ALL.equals(camera)) {
            int[] a = new int[2], b = new int[2];
            touch.getLocationInWindow(a);
            grid.getLocationInWindow(b);
            String cam = grid.cameraAt(downX + a[0] - b[0], downY + a[1] - b[1]);
            if (cam != null) pick(cam);
            return;
        }
        int at = 0;
        for (int i = 0; i < 4; i++) if (CHOICES[i][0].equals(camera)) at = i;
        for (int n = 1; n <= 4; n++) {
            String next = CHOICES[(at + n) % 4][0];
            if (there(next)) { pick(next); return; }
        }
    }

    /** The line at the foot of the bar: recording or not. */
    void state(String text, boolean recording) {
        Kit.put(state, text);
        state.setTextColor(recording ? 0xFFFF7A70 : 0xFFC4CBD3);
    }
}
