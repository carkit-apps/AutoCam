package com.kooo.evcam.ui.pages;

import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.RadioGroup;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.kooo.evcam.MainActivity;
import com.kooo.evcam.R;
import com.kooo.evcam.transfer.PhoneCopy;
import com.kooo.evcam.ui.Words;
import com.kooo.evcam.straight.StraightSettings;
import com.kooo.evcam.ui.kit.Kit;
import com.kooo.evcam.ui.kit.Section;
import com.kooo.evcam.ui.media.MediaGroup;
import com.kooo.evcam.ui.media.MediaList;
import com.kooo.evcam.ui.media.Stage;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Videos and Photos have one shape: the list by day on the left, what is open on the right with its actions. */
abstract class MediaPage extends Section {
    private static final int FIRST_TAB = 0x7ab0;
    private final boolean video;
    Stage stage;
    MediaList list;
    MediaGroup open;
    private RecyclerView recycler;
    private LinearLayoutManager lines;
    private View left, empty, right, actions, chooseBar, nothingOpen, foot;
    private TextView count, title, sub, chosen;
    private Button select, all, copyChosen, deleteChosen;
    private RadioGroup tabs;
    private FrameLayout wide;
    private boolean isWide;
    private long readStamp = -1;
    private boolean reading;


    MediaPage(String id, int icon, String label, MainActivity act, Kit k, boolean video) { super(id, icon, label, act, k); this.video = video; }

    abstract File folder();
    abstract boolean isMine(String lowerCaseName);
    /** The view that shows one camera. */
    abstract View picture(String camera);
    abstract void showGroup(MediaGroup g);
    abstract void showCamera(String only);
    /** The player's bar, or null. */
    abstract View bar();
    abstract String emptyText();

    @Override public boolean fillsHeight() { return true; }

    @Override protected View build() {
        LinearLayout root = k.horizontal();
        root.setGravity(Gravity.TOP);
        root.setPadding(k.dp(32), k.dp(20), k.dp(32), k.dp(28));

        // ---- the list
        LinearLayout l = k.vertical();
        LinearLayout head = k.horizontal();
        head.setPadding(k.dp(8), 0, 0, k.dp(16));
        LinearLayout ht = k.vertical();
        ht.addView(k.title(label, Kit.TITLE + 4));
        count = k.text("", Kit.SMALL + 1, R.color.kit_dim);
        ht.addView(count);
        head.addView(ht, new LinearLayout.LayoutParams(0, Kit.WRAP, 1f));
        select = k.button("Select", false, v -> list.select(!list.selecting()));
        head.addView(select);
        l.addView(head);
        recycler = new RecyclerView(act);
        lines = new LinearLayoutManager(act);
        recycler.setLayoutManager(lines);
        recycler.setItemAnimator(null);
        recycler.setVerticalScrollBarEnabled(true);
        list = new MediaList(k, video, this::tapped, this::selectionChanged);
        recycler.setAdapter(list);
        recycler.setPadding(k.dp(10), k.dp(10), k.dp(10), k.dp(10));
        recycler.setClipToPadding(false);
        FrameLayout box = new FrameLayout(act);
        k.raised(box, Kit.RADIUS);
        box.setClipToOutline(true);
        box.addView(recycler, new FrameLayout.LayoutParams(Kit.MATCH, Kit.MATCH));
        l.addView(box, new LinearLayout.LayoutParams(Kit.MATCH, 0, 1f));
        left = l;
        root.addView(l, new LinearLayout.LayoutParams(k.dp(560), Kit.MATCH));

        // ---- what is open
        LinearLayout r = k.vertical();
        LinearLayout top = k.horizontal();
        top.setPadding(0, 0, 0, k.dp(16));
        top.setMinimumHeight(k.dp(104));
        LinearLayout tt = k.vertical();
        title = k.title("", 34);
        title.setSingleLine(true);
        sub = k.text("", Kit.SMALL + 2, R.color.kit_dim);
        sub.setSingleLine(true);
        tt.addView(title);
        tt.addView(sub);
        top.addView(tt, new LinearLayout.LayoutParams(0, Kit.WRAP, 1f));
        LinearLayout acts = k.horizontal();
        acts.addView(k.button("Copy to phone", false, v -> { if (open != null) copy(java.util.Collections.singletonList(open)); }));
        acts.addView(gap(k.button("Delete", false, v -> { if (open != null) delete(java.util.Collections.singletonList(open)); })));
        wide = k.iconButton(R.drawable.kit_enlarge, "Larger picture", 88, R.color.kit_badge, v -> setWide(!isWide));
        acts.addView(gap(wide));
        actions = acts;
        top.addView(acts);

        LinearLayout ch = k.horizontal();
        chosen = k.title("", 30);
        ch.addView(chosen);
        all = k.button("All", false, v -> list.selectAll());
        copyChosen = k.button("Copy to phone", false, v -> copy(list.chosen()));
        deleteChosen = k.button("Delete", false, v -> delete(list.chosen()));
        deleteChosen.setTextColor(k.c(R.color.kit_bad));
        ch.addView(gap(all));
        ch.addView(gap(copyChosen));
        ch.addView(gap(deleteChosen));
        chooseBar = ch;
        top.addView(ch);
        r.addView(top);

        stage = new Stage(k, this::picture, this::tapTile);
        FrameLayout sf = new FrameLayout(act);
        sf.addView(stage, new FrameLayout.LayoutParams(Kit.MATCH, Kit.MATCH));
        LinearLayout no = k.vertical();
        no.setGravity(Gravity.CENTER);
        no.setBackground(k.round(R.color.kit_tile, Kit.RADIUS));
        no.addView(k.icon(icon, 88, R.color.kit_faint));
        TextView nt = k.text(video ? "Choose a recording on the left" : "Choose a photo on the left", 30, R.color.kit_dim);
        nt.setPadding(0, k.dp(24), 0, 0);
        nt.setGravity(Gravity.CENTER);
        no.addView(nt);
        nothingOpen = no;
        sf.addView(no, new FrameLayout.LayoutParams(Kit.MATCH, Kit.MATCH));
        r.addView(sf, new LinearLayout.LayoutParams(Kit.MATCH, 0, 1f));

        LinearLayout below = k.vertical();
        View b = bar();
        if (b != null) below.addView(b);
        String[] names = {"All", "Front", "Rear", "Left", "Right"};
        int[] ids = {FIRST_TAB, FIRST_TAB + 1, FIRST_TAB + 2, FIRST_TAB + 3, FIRST_TAB + 4};
        tabs = k.segments(names, ids);
        k.onSegment(tabs, id -> camera(id == FIRST_TAB ? null : MediaGroup.CAMERAS[id - FIRST_TAB - 1]));
        placeTabs(below, tabs);
        below.addView(straightLine());
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(Kit.MATCH, Kit.WRAP);
        bp.topMargin = k.dp(16);
        r.addView(below, bp);
        foot = below;
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0, Kit.MATCH, 1f);
        rp.setMarginStart(k.dp(32));
        right = r;
        root.addView(r, rp);

        LinearLayout e = k.vertical();
        e.setGravity(Gravity.CENTER);
        e.addView(k.badge(icon, 128).view);
        TextView et = k.title(video ? "No videos yet" : "No photos yet", 38);
        et.setPadding(0, k.dp(32), 0, k.dp(12));
        et.setGravity(Gravity.CENTER);
        e.addView(et);
        TextView es = k.text(emptyText(), 28, R.color.kit_dim);
        es.setGravity(Gravity.CENTER);
        e.addView(es, new LinearLayout.LayoutParams(k.dp(1100), Kit.WRAP));
        empty = e;
        FrameLayout all = new FrameLayout(act);
        all.addView(root, new FrameLayout.LayoutParams(Kit.MATCH, Kit.MATCH));
        all.addView(e, new FrameLayout.LayoutParams(Kit.MATCH, Kit.MATCH));
        Kit.shown(e, false);
        k.checkRadio(tabs, FIRST_TAB);
        close();
        selectionChanged();
        return all;
    }

    /** Where the camera choice goes: a page with a bar of its own may put it there. */
    void placeTabs(LinearLayout below, View tabs) { below.addView(tabs, new LinearLayout.LayoutParams(k.dp(820), Kit.WRAP)); }

    // ---- AutoCam 1.3.0: straightened, or as it was recorded (the file is never changed)

    private static final int STRAIGHT = 0x9131, RECORDED = 0x9132;
    private RadioGroup straight;
    private View straightLine;

    private View straightLine() {
        LinearLayout line = k.horizontal();
        TextView say = k.text(video ? "Straightened only for watching. The recording itself stays as it was, with the date and time in it." : "Straightened only for looking at. The photo itself stays as it was.", Kit.SMALL + 2, R.color.kit_dim);
        line.addView(say, new LinearLayout.LayoutParams(0, Kit.WRAP, 1f));
        straight = k.segments(new String[]{"Straightened", "As recorded"}, new int[]{STRAIGHT, RECORDED});
        k.onSegment(straight, id -> { new StraightSettings(act).setPlayback(id == STRAIGHT); straightChanged(); });
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(k.dp(500), Kit.WRAP);
        p.setMarginStart(k.dp(24));
        line.addView(straight, p);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Kit.MATCH, Kit.WRAP);
        lp.topMargin = k.dp(16);
        line.setLayoutParams(lp);
        straightLine = line;
        return line;
    }

    /** Not in the larger view: there every line is the picture's. */
    private void showStraightLine() { Kit.shown(straightLine, !isWide && new StraightSettings(act).on()); }

    /** What is open is shown the other way from now on. */
    abstract void straightChanged();

    private View gap(View v) {
        LinearLayout.LayoutParams p = v.getLayoutParams() instanceof LinearLayout.LayoutParams ? (LinearLayout.LayoutParams) v.getLayoutParams() : new LinearLayout.LayoutParams(Kit.WRAP, k.dp(88));
        p.setMarginStart(k.dp(20));
        v.setLayoutParams(p);
        return v;
    }

    // ---- opening

    private void tapped(MediaGroup g) {
        if (g == null) { k.snackbar("This one is still being recorded. It can be played when it is finished."); return; }
        openGroup(g);
    }

    void openGroup(MediaGroup g) {
        open = g;
        String only = stage.only();
        if (only != null && g.file(only) == null) camera(null);
        stage.cameras(g.files.keySet());
        Kit.shown(stage, true);
        Kit.shown(foot, true);
        Kit.shown(nothingOpen, false);
        title.setText(MediaGroup.dayName(g.at, System.currentTimeMillis()) + ", " + MediaGroup.clock(g.at));
        sub.setText((g.count() == 1 ? "1 camera · " : g.count() + " cameras · ") + Words.size(g.bytes));
        for (int i = 0; i < 4; i++) Kit.usable(tabs.getChildAt(i + 1), g.file(MediaGroup.CAMERAS[i]) != null);
        int at = list.mark(g.key);
        if (at >= 0 && (at < lines.findFirstCompletelyVisibleItemPosition() || at > lines.findLastCompletelyVisibleItemPosition())) recycler.scrollToPosition(at);
        selectionChanged();
        showStraightLine();
        k.checkRadio(straight, new StraightSettings(act).playback() ? STRAIGHT : RECORDED);
        showGroup(g);
    }

    void close() {
        open = null;
        Kit.shown(stage, false);
        Kit.shown(foot, false);
        Kit.shown(nothingOpen, true);
        title.setText("");
        sub.setText("");
        setWide(false);
        selectionChanged();
    }

    private void tapTile(String cam) { if (open != null) camera(stage.only() == null && open.file(cam) != null ? cam : null); }

    void camera(String only) {
        stage.show(only);
        showCamera(only);
        int i = 0;
        for (int n = 0; n < 4; n++) if (MediaGroup.CAMERAS[n].equals(only)) i = n + 1;
        k.checkRadio(tabs, FIRST_TAB + i);
    }

    void step(boolean newer) {
        if (open == null) return;
        MediaGroup g = list.next(open.key, newer);
        if (g == null) k.snackbar(newer ? "This is the latest one." : "This is the oldest one.");
        else openGroup(g);
    }

    /** The recording after this one, if the same drive goes on in it. Nothing is said when it doesn't. */
    void playOn(int lengthMs) {
        MediaGroup g = open == null ? null : list.next(open.key, true);
        if (g != null && g.follows(open, lengthMs)) openGroup(g);
    }

    private void setWide(boolean on) {
        isWide = on;
        showStraightLine();
        Kit.shown(left, !on);
        ((LinearLayout.LayoutParams) right.getLayoutParams()).setMarginStart(on ? 0 : k.dp(32));
        ((android.widget.ImageView) wide.getChildAt(0)).setImageResource(on ? R.drawable.kit_close : R.drawable.kit_enlarge);
        wide.setContentDescription(on ? "Back to the list" : "Larger picture");
        right.requestLayout();
    }

    // ---- choosing several

    private void selectionChanged() {
        boolean s = list != null && list.selecting();
        Kit.shown(chooseBar, s);
        Kit.shown(actions, !s && open != null);
        Kit.shown((View) title.getParent(), !s);
        select.setText(s ? "Done" : "Select");
        if (!s) return;
        List<MediaGroup> c = list.chosen();
        long bytes = 0;
        for (MediaGroup g : c) bytes += g.bytes;
        chosen.setText(c.isEmpty() ? "Nothing selected" : c.size() + " selected · " + Words.size(bytes));
        all.setText(list.everythingChosen() ? "None" : "All");
        Kit.usable(copyChosen, !c.isEmpty());
        Kit.usable(deleteChosen, !c.isEmpty());
    }

    // ---- actions

    private void copy(List<MediaGroup> groups) {
        List<File> files = new ArrayList<>();
        for (MediaGroup g : groups) for (File f : g.inOrder()) if (f.length() > 0) files.add(f);
        if (files.isEmpty()) { k.snackbar("There is nothing to copy in it."); return; }
        pauseForDialog();
        new PhoneCopy(act, k, files, video).show();
    }

    void pauseForDialog() { }

    private void delete(List<MediaGroup> groups) {
        if (groups.isEmpty()) return;
        int files = 0;
        for (MediaGroup g : groups) files += g.count();
        String what = video ? (files == 1 ? "1 video" : files + " videos") : (files == 1 ? "1 photo" : files + " photos");
        String when = groups.size() == 1 ? MediaGroup.dayName(groups.get(0).at, System.currentTimeMillis()).toLowerCase(Locale.ENGLISH).equals("today")
                ? "from today, " + MediaGroup.clock(groups.get(0).at) : "from " + MediaGroup.dayName(groups.get(0).at, System.currentTimeMillis()) + ", " + MediaGroup.clock(groups.get(0).at) : "from " + groups.size() + " moments";
        k.confirm("Delete " + what + "?", false, "Delete", 2, () -> {
            int wanted = 0, gone = 0;
            boolean openGone = false;
            for (MediaGroup g : groups) {
                wanted += g.count();
                if (open != null && g.key.equals(open.key)) { openGone = true; stopShowing(); }
                gone += g.delete();
            }
            if (openGone) close();
            if (list.selecting()) list.select(false);
            readStamp = -1;
            read();
            if (gone < wanted) k.snackbar((wanted - gone) + " of " + wanted + " files couldn't be deleted.");
            else k.snackbar(gone == 1 ? "1 file deleted." : gone + " files deleted.");
        }, "The " + (files == 1 ? "file" : "files") + " " + when + " will be gone for good.");
    }

    abstract void stopShowing();

    // ---- reading the folder

    private static final ExecutorService READER = Executors.newSingleThreadExecutor();

    private void read() {
        File dir = folder();
        long changed = dir == null ? 0 : dir.lastModified();
        long stamp = dir == null ? 0 : changed ^ (long) dir.getAbsolutePath().hashCode() << 20;
        if (reading || stamp == readStamp) return;
        // the folder's time counts in seconds: what changes in the same second would never be seen, so it is read again
        boolean settled = Math.abs(System.currentTimeMillis() - changed) > 3000;
        reading = true;
        boolean rec = video && act.isRecordingNow();
        READER.execute(() -> {
            File[] fs = dir == null ? null : dir.listFiles((d, n) -> isMine(n.toLowerCase(Locale.ROOT)));
            List<MediaGroup> g = MediaGroup.group(fs);
            String growing = rec && !g.isEmpty() && System.currentTimeMillis() - g.get(0).lastModified < 6000 ? g.get(0).key : "";
            act.runOnUiThread(() -> {
                reading = false;
                readStamp = settled ? stamp : -1;
                fill(g, growing);
            });
        });
    }

    private void fill(List<MediaGroup> g, String growing) {
        long bytes = 0;
        for (MediaGroup x : g) bytes += x.bytes;
        list.set(g, growing);
        int photos = 0;
        for (MediaGroup x : g) photos += x.count();
        count.setText((video ? g.size() + (g.size() == 1 ? " recording · " : " recordings · ") : photos + (photos == 1 ? " photo · " : " photos · ")) + Words.size(bytes));
        Kit.shown(empty, g.isEmpty());
        Kit.shown((View) left.getParent(), !g.isEmpty());
        if (open != null && list.find(open.key) == null) { stopShowing(); close(); }
        selectionChanged();
    }

    @Override public void onShow() { com.kooo.evcam.camera.VideoRescue.prepare(act); readStamp = -1; read(); }

    @Override public void onLeave() {
        stopShowing();
        if (list != null) {
            if (list.selecting()) list.select(false);
            list.clearMemory();
        }
        if (stage != null && open != null) close();
    }

    @Override public void refresh() { read(); }

    @Override public boolean onBack() {
        if (list.selecting()) { list.select(false); return true; }
        if (isWide) { setWide(false); return true; }
        if (stage.only() != null && open != null) { camera(null); return true; }
        return false;
    }
}
