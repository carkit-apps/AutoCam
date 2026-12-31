package com.kooo.evcam.ui.pages;

import android.graphics.Outline;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.RadioGroup;
import android.widget.TextView;

import com.kooo.evcam.MainActivity;
import com.kooo.evcam.R;
import com.kooo.evcam.side.CameraPicture;
import com.kooo.evcam.ui.kit.Kit;
import com.kooo.evcam.ui.kit.Section;

import java.util.Locale;

/** A page that changes a picture: the camera to look at, its live picture on the left, the sliders on the right. */
abstract class AdjustPage extends Section {
    private static final int FIRST_ID = 0x5ad0;
    private final String[] cameras, names;
    private RadioGroup which;
    private FrameLayout frame;
    CameraPicture picture;
    int at;

    AdjustPage(String id, int icon, String label, MainActivity act, Kit k, String[] cameras, String[] names) {
        super(id, icon, label, act, k);
        this.cameras = cameras;
        this.names = names;
    }

    String camera() { return cameras[at]; }

    /** AutoCam 1.2.3: the first of these, as many as this car has cameras (at least one). */
    static String[] here(MainActivity act, String... all) {
        return java.util.Arrays.copyOf(all, Math.max(1, Math.min(all.length, com.kooo.evcam.drive.ThisCar.cameras(act))));
    }

    private String cameraName() { String n = names[at].toLowerCase(Locale.ROOT); return n.endsWith("camera") ? n : n + " camera"; }

    /** What the picture on the left stands for, in one line. */
    abstract String note();
    /** Which straightened picture it is, with "Straighten the pictures" on. */
    int purpose() { return com.kooo.evcam.straight.StraightRules.WATCH; }
    /** The controls on the right. */
    abstract void controls(LinearLayout into);
    /** The picture as the settings say, for a new or another camera. */
    void look(CameraPicture p) { }

    @Override protected View build() {
        LinearLayout p = page();
        p.addView(backHead(label));
        LinearLayout c = k.card();
        int[] ids = new int[names.length];
        for (int i = 0; i < ids.length; i++) ids[i] = FIRST_ID + i;
        which = k.segments(names, ids);
        k.onSegment(which, id -> { at = Math.max(0, Math.min(names.length - 1, id - FIRST_ID)); show(); refresh(); });
        LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(k.dp(960), Kit.WRAP);
        wp.bottomMargin = k.dp(28);
        wp.topMargin = k.dp(8);

        LinearLayout both = k.horizontal();
        both.setGravity(Gravity.TOP);
        LinearLayout l = k.vertical();
        l.addView(which, wp);
        frame = new FrameLayout(act);
        frame.setBackgroundColor(0xFF000000);
        frame.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), k.dp(24)); }
        });
        frame.setClipToOutline(true);
        l.addView(frame, new LinearLayout.LayoutParams(k.dp(960), k.dp(600)));
        l.addView(k.note(note()).view, new LinearLayout.LayoutParams(k.dp(960), Kit.WRAP));
        both.addView(l);
        LinearLayout r = k.vertical();
        controls(r);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0, Kit.WRAP, 1f);
        rp.setMarginStart(k.dp(56));
        both.addView(r, rp);
        c.addView(both);
        p.addView(c, gapTop());
        return p;
    }

    View resetButton(LinearLayout into, Runnable reset) { return resetButton(into, "Back to the original picture", reset); }

    View resetButton(LinearLayout into, String label, Runnable reset) {
        View b = k.button(label, false, v -> reset.run());
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(Kit.WRAP, k.dp(88));
        p.topMargin = k.dp(24);
        into.addView(b, p);
        return b;
    }

    void show() {
        if (frame == null) return;
        frame.removeAllViews();
        picture = new CameraPicture(act, camera(), purpose());
        look(picture);
        frame.addView(picture, new FrameLayout.LayoutParams(Kit.MATCH, Kit.MATCH));
        TextView wait = k.text("Waiting for the " + cameraName() + "…", 28, R.color.autocam_large_text);
        wait.setGravity(Gravity.CENTER);
        frame.addView(wait, new FrameLayout.LayoutParams(Kit.MATCH, Kit.MATCH));
        picture.whenShown(() -> Kit.shown(wait, false));
        frame.postDelayed(() -> { if (wait.getParent() == frame && wait.isShown()) Kit.put(wait, "No picture from the " + cameraName() + ". Another app may be using it."); }, 8000);
    }

    @Override public boolean livePictures() { return true; }

    @Override public void onShow() { show(); }

    /** The camera is let go of as soon as the page is out of sight. */
    @Override public void onLeave() { clear(); }

    void clear() { if (frame != null) frame.removeAllViews(); picture = null; }

    @Override public void refresh() { k.checkRadio(which, FIRST_ID + at); }
}
