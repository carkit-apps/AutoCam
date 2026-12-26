package com.kooo.evcam.ui.kit;

import android.content.Intent;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;

import com.kooo.evcam.AppConfig;
import com.kooo.evcam.MainActivity;
import com.kooo.evcam.R;

/** One page of the app, opened from the left rail. Built once; refreshed every second while it is in front. */
public abstract class Section {
    public final String id;
    public final int icon;
    public final String label;
    protected final MainActivity act;
    protected final Kit k;
    protected final AppConfig cfg;
    private View view;

    protected Section(String id, int icon, String label, MainActivity act, Kit k) {
        this.id = id; this.icon = icon; this.label = label; this.act = act; this.k = k;
        this.cfg = new AppConfig(act);
    }

    public final View view() {
        if (view == null) view = build();
        return view;
    }

    public boolean built() { return view != null; }

    protected abstract View build();

    /** Shows the values as they are now. */
    public void refresh() { }

    /** The rail row stays marked on this page's parent (a page behind a button of another page). */
    public String parent() { return null; }

    /** The page brings its own scrolling and wants the whole area. */
    public boolean fillsHeight() { return false; }

    /** The page shows live pictures. On the others the cameras go off after a few seconds, unless they record. */
    public boolean livePictures() { return false; }

    /** A part of the page another page can link to, or null. */
    public View anchor(String name) { return null; }

    /** The page comes in front (also when the app comes back to it). */
    public void onShow() { }

    /** The page goes out of sight: another page was opened, or the app was left. */
    public void onLeave() { }

    /** Back inside the page (a folder, a selection): true when the page used it. */
    public boolean onBack() { return false; }

    public void onActivityResult(int request, int result, Intent data) { }

    /** A page: a vertical column with the standard gaps. */
    protected LinearLayout page() {
        LinearLayout l = k.vertical();
        l.setPadding(0, 0, 0, k.dp(48));
        return l;
    }

    /** The top of a page behind another page: a back button and the page's name. */
    protected LinearLayout backHead(String title) {
        LinearLayout h = k.horizontal();
        h.setPadding(0, 0, 0, k.dp(4));
        android.widget.ImageView back = k.icon(R.drawable.kit_back, 44, R.color.kit_icon);
        android.widget.FrameLayout hit = new android.widget.FrameLayout(act);
        hit.addView(back, new android.widget.FrameLayout.LayoutParams(k.dp(44), k.dp(44), Gravity.CENTER));
        hit.setBackground(k.pressableOval(R.color.kit_tile));
        hit.setContentDescription("Back");
        hit.setOnClickListener(v -> act.shell().onBack());
        h.addView(hit, new LinearLayout.LayoutParams(k.dp(84), k.dp(84)));
        android.widget.TextView t = k.title(title, Kit.TITLE + 4);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, Kit.WRAP, 1f);
        p.setMarginStart(k.dp(28));
        h.addView(t, p);
        return h;
    }

    protected LinearLayout.LayoutParams gapTop() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(Kit.MATCH, Kit.WRAP);
        p.topMargin = k.dp(Kit.GAP);
        return p;
    }

    /** Two cards side by side, the same height. */
    protected LinearLayout columns(View left, View right) {
        LinearLayout row = k.horizontal();
        row.setGravity(Gravity.TOP);
        LinearLayout.LayoutParams a = new LinearLayout.LayoutParams(0, Kit.MATCH, 1f);
        LinearLayout.LayoutParams b = new LinearLayout.LayoutParams(0, Kit.MATCH, 1f);
        b.setMarginStart(k.dp(Kit.GAP));
        row.addView(left, a);
        row.addView(right, b);
        return row;
    }
}
