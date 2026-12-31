package com.kooo.evcam.ui;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.kooo.evcam.AppLog;
import com.kooo.evcam.MainActivity;
import com.kooo.evcam.R;
import com.kooo.evcam.drive.DriveRecordingManager;
import com.kooo.evcam.ui.kit.Kit;
import com.kooo.evcam.ui.kit.Section;
import com.kooo.evcam.ui.pages.AboutPage;
import com.kooo.evcam.ui.pages.AppPage;
import com.kooo.evcam.ui.pages.ColourPage;
import com.kooo.evcam.ui.pages.LivePage;
import com.kooo.evcam.ui.pages.PermissionsPage;
import com.kooo.evcam.ui.pages.PhonePage;
import com.kooo.evcam.ui.pages.PhotosPage;
import com.kooo.evcam.ui.pages.PicturePage;
import com.kooo.evcam.ui.pages.RecordingPage;
import com.kooo.evcam.ui.pages.ScreenPage;
import com.kooo.evcam.ui.pages.SentryPage;
import com.kooo.evcam.ui.pages.SideAdjustPage;
import com.kooo.evcam.ui.pages.SidePage;
import com.kooo.evcam.ui.pages.StoragePage;
import com.kooo.evcam.ui.pages.StraightPage;
import com.kooo.evcam.ui.pages.ViewsPage;
import com.kooo.evcam.ui.pages.WhichPage;
import com.kooo.evcam.ui.pages.TroublePage;
import com.kooo.evcam.ui.pages.VideosPage;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * AutoCam 1.1.0: the app's one frame: the rail on the left (as Carkit's) and the page next to it. "Live cameras" is the
 * layout's own part (MainScreen); every other page is a {@link Section}. The pages are built when first opened and
 * refreshed once a second while they are in front.
 */
public final class AppShell {
    public static final String LIVE = "live";
    private static final String[][] GROUPS = {
            {LIVE, "videos", "photos"},
            {"recording", "sentry", "side"},
            {"picture", "storage", "screen", "phone"},
            {"app"}};

    private final MainActivity act;
    private final Kit k;
    private final Map<String, Section> pages = new LinkedHashMap<>();
    private final Map<String, View[]> railItems = new HashMap<>();   // { row, bar, icon, label }
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final View live;
    private final ScrollView scroll;
    private final FrameLayout page, full;
    private final TextView railCar;
    private final View railDot;
    private Section current;          // null = Live cameras
    private boolean visible;
    private String lastError;

    public AppShell(MainActivity act) {
        this.act = act;
        this.k = new Kit(act);
        live = act.findViewById(R.id.main);
        scroll = act.findViewById(R.id.page_scroll);
        page = act.findViewById(R.id.page);
        full = act.findViewById(R.id.page_full);
        railCar = act.findViewById(R.id.rail_car);
        railDot = act.findViewById(R.id.rail_dot);
        add(new LivePage(act, k));
        add(new VideosPage(act, k));
        add(new PhotosPage(act, k));
        add(new RecordingPage(act, k));
        add(new SentryPage(act, k));
        add(new SidePage(act, k));
        add(new SideAdjustPage(act, k));
        add(new PicturePage(act, k));
        add(new ColourPage(act, k));
        add(new ViewsPage(act, k));
        add(new StraightPage(act, k));
        add(new WhichPage(act, k));
        add(new StoragePage(act, k));
        add(new ScreenPage(act, k));
        add(new PhonePage(act, k));
        add(new AppPage(act, k));
        add(new PermissionsPage(act, k));
        add(new TroublePage(act, k));
        add(new AboutPage(act, k));
        buildRail();
        showLive();
    }

    private void add(Section s) { pages.put(s.id, s); }

    public Kit kit() { return k; }

    // ==================== the rail ====================

    private void buildRail() {
        LinearLayout nav = act.findViewById(R.id.nav);
        nav.removeAllViews();
        railItems.clear();
        boolean first = true;
        for (String[] group : GROUPS) {
            if (!first) {
                View d = new View(act);
                d.setBackgroundColor(k.c(R.color.kit_line));
                LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(Kit.MATCH, Math.max(1, k.dp(1)));
                dp.setMargins(k.dp(40), k.dp(12), k.dp(40), k.dp(12));
                nav.addView(d, dp);
            }
            first = false;
            for (String id : group) nav.addView(railRow(id), new LinearLayout.LayoutParams(Kit.MATCH, k.dp(88)));
        }
    }

    private View railRow(String id) {
        Section s = pages.get(id);
        int iconRes = s != null ? s.icon : R.drawable.kit_live;
        String text = s != null ? s.label : "Live cameras";
        FrameLayout row = new FrameLayout(act);
        View bar = new View(act);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(k.c(R.color.kit_accent));
        bg.setCornerRadii(new float[]{0, 0, k.dp(6), k.dp(6), k.dp(6), k.dp(6), 0, 0});
        bar.setBackground(bg);
        row.addView(bar, new FrameLayout.LayoutParams(k.dp(8), k.dp(60), Gravity.START | Gravity.CENTER_VERTICAL));
        LinearLayout inner = k.horizontal();
        inner.setPadding(k.dp(64), 0, k.dp(24), 0);
        ImageView icon = k.icon(iconRes, 48, R.color.kit_icon);
        inner.addView(icon);
        TextView label = k.text(text, 30, R.color.kit_text);
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Kit.WRAP, 1f);
        lp.setMarginStart(k.dp(36));
        inner.addView(label, lp);
        row.addView(inner, new FrameLayout.LayoutParams(Kit.MATCH, k.dp(88), Gravity.CENTER_VERTICAL));
        row.setOnClickListener(v -> show(id));
        row.setContentDescription(text);
        railItems.put(id, new View[]{row, bar, icon, label});
        return row;
    }

    private void markRail() {
        String mark = current == null ? LIVE : current.parent() != null ? current.parent() : current.id;
        for (Map.Entry<String, View[]> e : railItems.entrySet()) {
            boolean on = mark.equals(e.getKey());
            View[] r = e.getValue();
            int fill = k.c(R.color.kit_rail_selected);
            GradientDrawable sel = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{fill, fill, fill & 0x00FFFFFF});
            r[0].setBackground(new RippleDrawable(ColorStateList.valueOf(0x30808080), on ? sel : null, new ColorDrawable(0xFF000000)));
            r[1].setVisibility(on ? View.VISIBLE : View.INVISIBLE);
            ((ImageView) r[2]).setImageTintList(ColorStateList.valueOf(k.c(on ? R.color.kit_accent : R.color.kit_icon)));
            TextView label = (TextView) r[3];
            label.setTextColor(k.c(on ? R.color.kit_accent : R.color.kit_text));
            label.setTypeface(Typeface.create(on ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        }
    }

    // ==================== the pages ====================

    public String current() { return current == null ? LIVE : current.id; }

    public boolean isLive() { return current == null; }

    /** What is in front shows live pictures: Live cameras, or a page that adjusts a picture. */
    public boolean livePictures() { return current == null || current.livePictures(); }

    public void show(String id) { show(id, null); }

    public void show(String id, String anchor) {
        Section next = pages.get(id);
        if ("live_settings".equals(id) && !com.kooo.evcam.drive.ThisCar.isEx5(act)) next = null;    // the EX5's own key
        if (next == null) { showLive(); return; }
        if (next == current) { scrollTo(anchor); return; }
        leave();
        current = next;
        View v = next.view();
        if (v.getParent() != null) ((ViewGroup) v.getParent()).removeView(v);
        boolean own = next.fillsHeight();
        (own ? full : page).addView(v, new FrameLayout.LayoutParams(Kit.MATCH, own ? Kit.MATCH : Kit.WRAP));
        Kit.shown(full, own);
        Kit.shown(scroll, !own);
        hideLive();
        scroll.scrollTo(0, 0);
        markRail();
        act.onPageShown();
        next.onShow();
        refreshNow();
        if (anchor != null) scroll.post(() -> scrollTo(anchor));
    }

    public void showLive() {
        leave();
        current = null;
        Kit.shown(full, false);
        Kit.shown(scroll, false);
        ui.removeCallbacks(hideLive);
        live.setAlpha(1f);
        live.setVisibility(View.VISIBLE);
        markRail();
        act.onPageShown();
        refreshNow();
    }

    /**
     * Live cameras goes out of sight. INVISIBLE, not GONE: the pictures' surfaces must stay alive for the running
     * cameras. A picture gets its surface only once it is drawn, and no camera opens before all have one: when AutoCam
     * starts with a page in front (day turns to night on a page, or another app opens one), the pictures are first
     * drawn fully transparent behind the page.
     */
    private void hideLive() {
        ui.removeCallbacks(hideLive);
        boolean ready = surfacesReady(live);
        live.setAlpha(ready ? 1f : 0f);
        live.setVisibility(ready ? View.INVISIBLE : View.VISIBLE);
        if (!ready && visible) ui.postDelayed(hideLive, 100);     // not drawn while AutoCam is out of sight: setVisible asks again
    }

    private final Runnable hideLive = () -> { if (current != null) hideLive(); };

    private static boolean surfacesReady(View v) {
        if (v.getVisibility() == View.GONE) return true;
        if (v instanceof TextureView) return ((TextureView) v).isAvailable();
        if (v instanceof ViewGroup) {
            for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) if (!surfacesReady(((ViewGroup) v).getChildAt(i))) return false;
        }
        return true;
    }

    private void leave() {
        if (current != null) current.onLeave();
        page.removeAllViews();
        full.removeAllViews();
    }

    private void scrollTo(String anchor) {
        View a = anchor == null || current == null ? null : current.anchor(anchor);
        if (a == null) { scroll.smoothScrollTo(0, 0); return; }
        int y = 0;
        for (View v = a; v != null && v != page && v.getParent() instanceof View; v = (View) v.getParent()) y += v.getTop();
        scroll.smoothScrollTo(0, Math.max(0, y - k.dp(24)));
    }

    /** Back: inside the page, then to the page it belongs to, then to Live cameras. False on Live cameras itself. */
    public boolean onBack() {
        if (current == null) return false;
        if (current.onBack()) return true;
        String parent = current.parent();
        if (parent != null) show(parent); else showLive();
        return true;
    }

    // ==================== life ====================

    public void setVisible(boolean on) {
        if (visible == on) return;
        visible = on;
        ui.removeCallbacks(tick);
        if (on) {
            if (current != null) { hideLive(); current.onShow(); }
            ui.post(tick);
        } else if (current != null) current.onLeave();
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!visible) return;
            refreshNow();
            act.restIdleCameras();
            ui.postDelayed(this, 1000);
        }
    };

    public void refreshNow() {
        if (current != null) {
            try {
                current.refresh();
            } catch (RuntimeException e) {
                String why = current.id + ": " + e;
                if (!why.equals(lastError)) AppLog.e("AppShell", "The page could not be refreshed: " + why, e);
                lastError = why;
            }
        }
        DriveRecordingManager m = DriveRecordingManager.peek();
        boolean car = m != null && m.isConnected();
        boolean silent = m != null && m.isCarSilent();     // another car that tells AutoCam nothing: no fault, so no warning
        Kit.put(railCar, silent ? "No data from this car" : car ? "Connected to the car" : "Not connected to the car");
        int colour = silent ? R.color.kit_dim : car ? R.color.kit_good : R.color.kit_warn;
        if (!Integer.valueOf(colour).equals(railDot.getTag())) {   // only on a change: this runs every second
            railDot.setTag(colour);
            railDot.setBackground(k.oval(colour));
        }
    }

    public void onActivityResult(int request, int result, Intent data) {
        for (Section s : pages.values()) if (s.built()) s.onActivityResult(request, result, data);
    }

    public void destroy() {
        visible = false;
        ui.removeCallbacksAndMessages(null);
        if (current != null) current.onLeave();
    }
}
