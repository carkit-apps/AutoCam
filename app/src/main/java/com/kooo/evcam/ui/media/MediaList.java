package com.kooo.evcam.ui.media;

import android.annotation.SuppressLint;
import android.graphics.Outline;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.kooo.evcam.R;
import com.kooo.evcam.ui.Words;
import com.kooo.evcam.ui.kit.Kit;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/** AutoCam 1.1.0: the list of recordings or photos: one foldable part for each day, a row for each moment. */
@SuppressLint("NotifyDataSetChanged")
public final class MediaList extends RecyclerView.Adapter<MediaList.Holder> {
    private static final int DAY = 0, ITEM = 1;

    private static final class Day {
        String key, name;
        final List<MediaGroup> groups = new ArrayList<>();
        long bytes;
    }

    private final Kit k;
    private final boolean video;
    private final Consumer<MediaGroup> open;
    private final Runnable selectionChanged;
    private final Thumbs thumbs = new Thumbs();
    private final List<Day> days = new ArrayList<>();
    private final List<Object> lines = new ArrayList<>();
    private final Set<String> folded = new HashSet<>();
    private final Set<String> seenDays = new HashSet<>();
    private final Set<String> chosen = new HashSet<>();
    private List<MediaGroup> all = new ArrayList<>();
    private boolean selecting;
    private String current = "";
    private String growing = "";

    public MediaList(Kit k, boolean video, Consumer<MediaGroup> open, Runnable selectionChanged) {
        this.k = k;
        this.video = video;
        this.open = open;
        this.selectionChanged = selectionChanged;
    }

    // ---- what is in it

    /** growing: the recording that is being written now, or "". */
    public void set(List<MediaGroup> groups, String growing) {
        all = groups;
        this.growing = growing;
        days.clear();
        long now = System.currentTimeMillis();
        Set<String> keys = new HashSet<>();
        for (MediaGroup g : groups) {
            keys.add(g.key);
            String dk = MediaGroup.dayKey(g.at);
            Day d = days.isEmpty() ? null : days.get(days.size() - 1);
            if (d == null || !d.key.equals(dk)) {
                d = new Day();
                d.key = dk;
                d.name = MediaGroup.dayName(g.at, now);
                days.add(d);
                // only the latest day is open at first; what the driver opens or folds stays so
                if (seenDays.add(dk) && days.size() > 1) folded.add(dk);
            }
            d.groups.add(g);
            d.bytes += g.bytes;
        }
        chosen.retainAll(keys);
        flatten();
    }

    private void flatten() {
        lines.clear();
        for (Day d : days) {
            lines.add(d);
            if (!folded.contains(d.key)) lines.addAll(d.groups);
        }
        notifyDataSetChanged();
    }

    public List<MediaGroup> all() { return all; }

    public MediaGroup find(String key) { for (MediaGroup g : all) if (g.key.equals(key)) return g; return null; }

    /** The recording before (older) or after (newer) this one, or null. */
    public MediaGroup next(String key, boolean newer) {
        for (int i = 0; i < all.size(); i++) if (all.get(i).key.equals(key)) {
            int n = newer ? i - 1 : i + 1;
            MediaGroup g = n >= 0 && n < all.size() ? all.get(n) : null;
            return g != null && g.key.equals(growing) ? null : g;
        }
        return null;
    }

    /** Marks the row that is open on the right, and unfolds its day. Returns its place in the list. */
    public int mark(String key) {
        current = key;
        MediaGroup g = find(key);
        if (g != null && folded.remove(MediaGroup.dayKey(g.at))) flatten();
        else notifyDataSetChanged();
        for (int i = 0; i < lines.size(); i++) if (lines.get(i) instanceof MediaGroup && ((MediaGroup) lines.get(i)).key.equals(key)) return i;
        return -1;
    }

    // ---- choosing several

    public boolean selecting() { return selecting; }

    public void select(boolean on) {
        selecting = on;
        chosen.clear();
        notifyDataSetChanged();
        selectionChanged.run();
    }

    public void selectAll() {
        boolean every = chosen.size() == selectable();
        chosen.clear();
        if (!every) for (MediaGroup g : all) if (!g.key.equals(growing)) chosen.add(g.key);
        notifyDataSetChanged();
        selectionChanged.run();
    }

    private int selectable() { return all.size() - (find(growing) != null ? 1 : 0); }

    public boolean everythingChosen() { return !chosen.isEmpty() && chosen.size() == selectable(); }

    public List<MediaGroup> chosen() {
        List<MediaGroup> l = new ArrayList<>();
        for (MediaGroup g : all) if (chosen.contains(g.key)) l.add(g);
        return l;
    }

    private void toggle(MediaGroup g) {
        if (!chosen.remove(g.key)) chosen.add(g.key);
        notifyDataSetChanged();
        selectionChanged.run();
    }

    public void clearMemory() { thumbs.clear(); }

    // ---- the rows

    static final class Holder extends RecyclerView.ViewHolder {
        TextView title, sub;
        ImageView picture, sign;
        FrameLayout check;
        Holder(View v) { super(v); }
    }

    @Override public int getItemCount() { return lines.size(); }

    @Override public int getItemViewType(int i) { return lines.get(i) instanceof Day ? DAY : ITEM; }

    @NonNull @Override public Holder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
        LinearLayout l = k.horizontal();
        l.setLayoutParams(new RecyclerView.LayoutParams(Kit.MATCH, k.dp(type == DAY ? 92 : 136)));
        Holder h = new Holder(l);
        LinearLayout texts = k.vertical();
        if (type == DAY) {
            l.setPadding(k.dp(28), 0, k.dp(24), 0);
            h.title = k.title("", 29);
            h.title.setSingleLine(true);
            h.sub = k.text("", Kit.SMALL + 1, R.color.kit_dim);
            texts.addView(h.title);
            texts.addView(h.sub);
            l.addView(texts, new LinearLayout.LayoutParams(0, Kit.WRAP, 1f));
            h.sign = k.icon(R.drawable.kit_chevron_down, 34, R.color.kit_dim);
            l.addView(h.sign);
        } else {
            l.setPadding(k.dp(16), 0, k.dp(20), 0);
            FrameLayout p = new FrameLayout(k.ctx);
            p.setBackgroundColor(k.c(R.color.kit_field));
            p.setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), k.dp(14)); }
            });
            p.setClipToOutline(true);
            h.picture = new ImageView(k.ctx);
            h.picture.setScaleType(ImageView.ScaleType.CENTER_CROP);
            p.addView(h.picture, new FrameLayout.LayoutParams(Kit.MATCH, Kit.MATCH));
            l.addView(p, new LinearLayout.LayoutParams(k.dp(176), k.dp(110)));
            h.title = k.text("", 30, R.color.kit_text);
            h.sub = k.text("", Kit.SMALL + 1, R.color.kit_dim);
            h.sub.setPadding(0, k.dp(4), 0, 0);
            texts.addView(h.title);
            texts.addView(h.sub);
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, Kit.WRAP, 1f);
            tp.setMarginStart(k.dp(24));
            l.addView(texts, tp);
            h.check = new FrameLayout(k.ctx);
            h.sign = k.icon(R.drawable.kit_check, 30, R.color.kit_on_accent);
            h.check.addView(h.sign, new FrameLayout.LayoutParams(k.dp(30), k.dp(30), Gravity.CENTER));
            l.addView(h.check, new LinearLayout.LayoutParams(k.dp(52), k.dp(52)));
        }
        return h;
    }

    @Override public void onBindViewHolder(@NonNull Holder h, int i) {
        Object line = lines.get(i);
        if (line instanceof Day) {
            Day d = (Day) line;
            h.title.setText(d.name);
            int n = d.groups.size();
            if (!video) { n = 0; for (MediaGroup x : d.groups) n += x.count(); }
            h.sub.setText(n + (video ? n == 1 ? " recording · " : " recordings · " : n == 1 ? " photo · " : " photos · ") + Words.size(d.bytes));
            h.sign.setRotation(folded.contains(d.key) ? 0 : 180);
            h.itemView.setBackground(k.pressable(R.color.kit_tile, 24));
            h.itemView.setContentDescription(d.name);
            h.itemView.setOnClickListener(v -> { if (!folded.remove(d.key)) folded.add(d.key); flatten(); });
            return;
        }
        MediaGroup g = (MediaGroup) line;
        boolean now = g.key.equals(growing), on = chosen.contains(g.key);
        h.title.setText(MediaGroup.clock(g.at));
        String rest = (g.count() == 1 ? "1 camera" : g.count() + " cameras") + (selecting ? "" : " · " + Words.size(g.bytes));     // beside the circle there is no room; the bar shows the size of what is chosen
        h.sub.setText(now ? "Being recorded now" : rest);
        k.tint(h.sub, now ? R.color.kit_bad : R.color.kit_dim);
        if (now) { h.picture.setTag(null); h.picture.setImageBitmap(null); }
        else if (g.cover() != null) thumbs.show(g.cover(), video, h.picture, ms -> {
            if (video) h.sub.setText((ms >= 0 ? length(ms) : com.kooo.evcam.storage.VideoJournal.isPending(g.cover().getName()) ? "Being repaired" : "Not finished") + " · " + rest);
        });
        h.itemView.setBackground(k.pressable(!selecting && g.key.equals(current) || selecting && on ? R.color.kit_accent_soft : R.color.kit_tile, 24));
        h.itemView.setContentDescription(MediaGroup.clock(g.at));
        Kit.shown(h.check, selecting && !now);
        h.check.setBackground(on ? k.oval(R.color.kit_accent) : ring());
        h.sign.setVisibility(on ? View.VISIBLE : View.INVISIBLE);
        h.itemView.setOnClickListener(v -> { if (now) { if (!selecting) open.accept(null); } else if (selecting) toggle(g); else open.accept(g); });
        h.itemView.setOnLongClickListener(v -> { if (now || selecting) return false; select(true); toggle(g); return true; });
    }

    private android.graphics.drawable.Drawable ring() {
        android.graphics.drawable.GradientDrawable d = new android.graphics.drawable.GradientDrawable();
        d.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        d.setStroke(k.dp(4), k.c(R.color.kit_faint));
        return d;
    }

    /** "0:58", "12:04". */
    public static String length(int ms) {
        int s = Math.round(ms / 1000f);
        return s / 60 + ":" + (s % 60 < 10 ? "0" : "") + s % 60;
    }
}
