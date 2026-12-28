package com.kooo.evcam.ui.pages;

import android.graphics.Bitmap;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import com.kooo.evcam.MainActivity;
import com.kooo.evcam.R;
import com.kooo.evcam.camera.CameraManagerHolder;
import com.kooo.evcam.camera.MultiCameraManager;
import com.kooo.evcam.camera.SingleCamera;
import com.kooo.evcam.straight.StraightRules;
import com.kooo.evcam.straight.StraightSettings;
import com.kooo.evcam.straight.StraightView;
import com.kooo.evcam.ui.kit.Kit;
import com.kooo.evcam.ui.kit.Section;
import com.kooo.evcam.ui.media.Photo;

import java.util.Locale;

/**
 * AutoCam 1.4.0: "How much you see": what each camera sees right now in every view, next to each other. A touch picks a
 * view, for all cameras or for that one. Still pictures: one of each camera, taken when the page opens.
 */
public final class ViewsPage extends Section {
    private static final int SIDE = 110;                  // the cameras' names
    private static final int PICTURE_W = 640;            // wide enough for a sharp picture at a fifth of the page
    private static final String[] CAMERAS = {"front", "back", "left", "right"}, NAMES = {"Front", "Rear", "Left", "Right"};

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final StraightSettings set;
    private final String[] cameras;
    private final int[] amounts;
    private final FrameLayout[][] cells;                  // camera, view
    private final ImageView[][] pictures;
    private final TextView[][] waits;
    private final TextView[] heads;
    private Switch same;
    private volatile int round;                                    // pictures of an earlier visit are not shown any more

    public ViewsPage(MainActivity act, Kit k) {
        super("picture_views", R.drawable.kit_picture, "How much you see", act, k);
        set = new StraightSettings(act);
        cameras = AdjustPage.here(act, CAMERAS);
        amounts = StraightRules.amounts(set.ex5);
        cells = new FrameLayout[cameras.length][amounts.length];
        pictures = new ImageView[cameras.length][amounts.length];
        waits = new TextView[cameras.length][amounts.length];
        heads = new TextView[amounts.length];
    }

    @Override public String parent() { return "picture"; }

    static String name(boolean ex5, int amount) {
        return amount == StraightRules.NATURAL ? "Natural" : amount == StraightRules.WIDE ? "Wide" : amount == StraightRules.EXTRA ? "Extra wide"
                : amount == StraightRules.WIDEST ? "Widest" : ex5 ? "With car" : "Everything";
    }

    private String hint(int amount) {
        return amount == StraightRules.NATURAL ? "Things look closest" : amount == StraightRules.WIDE ? "More to the left and right" : amount == StraightRules.EXTRA ? "Far to the left and right"
                : amount == StraightRules.WIDEST ? "All but your own car" : set.ex5 ? "Your own car too" : "All the camera sees";
    }

    /** The choice in one line, for the page Picture. */
    static String words(MainActivity act, StraightSettings set) {
        String[] here = AdjustPage.here(act, CAMERAS);
        if (here.length == 1) return name(set.ex5, set.amount(here[0])) + ".";
        if (set.same()) return name(set.ex5, set.amount()) + ", for all cameras.";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < here.length; i++) b.append(i == 0 ? "" : "  ·  ").append(NAMES[i]).append(": ").append(name(set.ex5, set.amount(here[i])).toLowerCase(Locale.ROOT));
        return b.append(".").toString();
    }

    /** As wide as its share of the row, in the shape of the cameras' picture. */
    private static final class Cell extends FrameLayout {
        Cell(android.content.Context c) { super(c); }
        @Override protected void onMeasure(int w, int h) {
            int inner = MeasureSpec.getSize(w) - getPaddingLeft() - getPaddingRight();
            super.onMeasure(w, MeasureSpec.makeMeasureSpec(inner * 10 / 16 + getPaddingTop() + getPaddingBottom(), MeasureSpec.EXACTLY));
        }
    }

    @Override protected View build() {
        LinearLayout p = page();
        p.addView(backHead(label));

        LinearLayout c = k.card();
        if (cameras.length > 1) {
            same = k.toggle(on -> { set.setSame(on); act.straightenChanged(); refresh(); });
            c.addView(k.row("The same view for all cameras", "Touch the view you like best. Switch this off to pick one for each camera.", same).view);
            c.addView(k.divider());
        }

        LinearLayout top = k.horizontal();
        top.setGravity(Gravity.TOP);
        top.setPadding(0, k.dp(20), 0, k.dp(8));
        top.addView(new View(act), new LinearLayout.LayoutParams(k.dp(SIDE), 1));
        for (int a = 0; a < amounts.length; a++) {
            LinearLayout h = k.vertical();
            h.setPadding(k.dp(10), 0, k.dp(6), 0);
            heads[a] = k.title(name(set.ex5, amounts[a]), Kit.CHILD_TITLE);
            h.addView(heads[a]);
            h.addView(k.text(hint(amounts[a]), 22, R.color.kit_dim));
            top.addView(h, k.lpw(1));
        }
        c.addView(top);

        for (int i = 0; i < cameras.length; i++) {
            LinearLayout row = k.horizontal();
            row.addView(k.text(NAMES[i], Kit.CHILD_TITLE, R.color.kit_text), new LinearLayout.LayoutParams(k.dp(SIDE), Kit.WRAP));
            for (int a = 0; a < amounts.length; a++) row.addView(cell(i, a), k.lpw(1));
            c.addView(row);
        }

        LinearLayout under = k.horizontal();
        under.addView(k.note("Still pictures, taken when you opened this page. Live cameras, videos and photos use the view you pick; the files stay as the camera recorded them. The windows at the turn signal have a view of their own.").view, k.lpw(1));
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(Kit.WRAP, k.dp(88));
        bp.setMarginStart(k.dp(40));
        under.addView(k.button("New pictures", false, v -> take()), bp);
        under.setPadding(0, k.dp(12), 0, 0);
        c.addView(under);
        p.addView(c, gapTop());
        return p;
    }

    private View cell(int i, int a) {
        Cell f = new Cell(act);
        f.setPadding(k.dp(10), k.dp(10), k.dp(10), k.dp(10));
        FrameLayout in = new FrameLayout(act);
        in.setBackgroundColor(0xFF14181E);
        in.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), k.dp(14)); }
        });
        in.setClipToOutline(true);
        TextView wait = k.text("…", 22, R.color.autocam_large_text);
        wait.setGravity(Gravity.CENTER);
        in.addView(wait, new FrameLayout.LayoutParams(Kit.MATCH, Kit.MATCH));
        ImageView v = new ImageView(act);
        v.setScaleType(ImageView.ScaleType.FIT_XY);
        if ("back".equals(cameras[i])) v.setScaleX(-1);       // as in the inside mirror, like on Live cameras
        in.addView(v, new FrameLayout.LayoutParams(Kit.MATCH, Kit.MATCH));
        f.addView(in, new FrameLayout.LayoutParams(Kit.MATCH, Kit.MATCH));
        f.setContentDescription(NAMES[i] + ", " + name(set.ex5, amounts[a]));
        f.setClickable(true);
        f.setFocusable(true);
        f.setOnClickListener(x -> pick(i, amounts[a]));
        cells[i][a] = f;
        pictures[i][a] = v;
        waits[i][a] = wait;
        return f;
    }

    private void pick(int camera, int amount) {
        if (set.same()) set.setAmount(amount); else set.setAmount(cameras[camera], amount);
        act.straightenChanged();
        refresh();
    }

    // ==================== the pictures ====================

    @Override public boolean livePictures() { return true; }

    @Override public void onShow() { take(); }

    @Override public void onLeave() { round++; ui.removeCallbacksAndMessages(null); }

    private void take() {
        round++;
        ui.removeCallbacksAndMessages(null);
        for (int i = 0; i < cameras.length; i++) take(i, round, 0);
    }

    /** A camera that has only just been switched on is still finding its brightness: its first picture is followed by another one. */
    private void take(int i, int r, int tries) {
        if (r != round) return;
        MultiCameraManager m = CameraManagerHolder.getInstance().getCameraManager();
        SingleCamera c = m == null ? null : m.getCamera(cameras[i]);
        Photo.later(() -> {
            Bitmap now = c == null ? null : c.pictureNow();
            if (now != null) show(i, r, now);
            ui.post(() -> {
                if (r != round) return;
                if (now == null) {
                    if (tries == 16) for (TextView w : waits[i]) Kit.put(w, "No picture");
                    if (tries < 60) ui.postDelayed(() -> take(i, r, tries + 1), 500);
                } else if (tries > 0) ui.postDelayed(() -> take(i, r, 0), 1500);
            });
        });
    }

    private void show(int i, int r, Bitmap now) {
        int h = Math.max(1, PICTURE_W * now.getHeight() / now.getWidth());
        Bitmap from = Bitmap.createScaledBitmap(now, PICTURE_W, h, true);
        for (int a = 0; a < amounts.length; a++) {
            if (r != round) return;
            float[] g = set.grid(cameras[i], StraightRules.WATCH, amounts[a], h / (double) PICTURE_W);
            Bitmap b = Photo.straighten(from, g, StraightView.leaves(g));
            ImageView v = pictures[i][a];
            ui.post(() -> { if (r == round) v.setImageBitmap(b); });
        }
    }

    // ==================== the choice ====================

    @Override public void refresh() {
        if (same != null) k.check(same, set.same());
        for (int a = 0; a < amounts.length; a++) {
            boolean all = true;
            for (int i = 0; i < cameras.length; i++) {
                boolean on = set.amount(cameras[i]) == amounts[a];
                all &= on;
                mark(cells[i][a], on);
            }
            heads[a].setTextColor(k.c(all ? R.color.kit_accent : R.color.kit_text));
        }
    }

    private void mark(FrameLayout cell, boolean on) {
        if (cell.getTag() != null && cell.getTag().equals(on)) return;
        cell.setTag(on);
        cell.setSelected(on);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(k.dp(22));
        if (on) { g.setColor(k.c(R.color.kit_accent_soft)); g.setStroke(k.dp(5), k.c(R.color.kit_accent)); }
        cell.setBackground(g);
    }
}
