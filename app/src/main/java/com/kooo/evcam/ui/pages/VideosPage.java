package com.kooo.evcam.ui.pages;

import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import com.kooo.evcam.MainActivity;
import com.kooo.evcam.R;
import com.kooo.evcam.StorageHelper;
import com.kooo.evcam.ui.kit.Kit;
import com.kooo.evcam.ui.media.MediaGroup;
import com.kooo.evcam.ui.media.MediaList;
import com.kooo.evcam.ui.media.Player;

import java.io.File;

/** The recordings: watch the four cameras together or one of them, copy them to a phone, delete them. */
public final class VideosPage extends MediaPage {
    private Player player;
    private SeekBar seek;
    private TextView at, length;
    private FrameLayout play;
    private android.widget.Button speed;
    private LinearLayout controls;

    public VideosPage(MainActivity act, Kit k) { super("videos", R.drawable.kit_videos, "Videos", act, k, true); }

    @Override File folder() { return StorageHelper.getVideoDir(act); }
    @Override boolean isMine(String n) { return n.endsWith(".mp4"); }
    @Override String emptyText() { return "AutoCam records when you shift out of Park, or when you press Record on Live cameras. Your videos appear here."; }

    private Player player() {
        if (player == null) player = new Player(act, new Player.Screen() {
            @Override public void onLength(int ms) { seek.setMax(Math.max(1, ms)); length.setText(ms <= 0 ? "" : MediaList.length(ms)); }
            @Override public void onAt(int ms) { seek.setProgress(ms); Kit.put(at, MediaList.length(ms)); }
            @Override public void onPlaying(boolean p) {
                ((ImageView) play.getChildAt(0)).setImageResource(p ? R.drawable.kit_pause : R.drawable.kit_play);
                play.setContentDescription(p ? "Pause" : "Play");
            }
            @Override public void onEnded() { playOn(seek.getMax()); }
            @Override public void onWord(String camera, String word) { if (stage != null) stage.tiles.get(camera).say(word); }
        });
        return player;
    }

    @Override View picture(String camera) { return player().view(camera); }

    @Override View bar() {
        LinearLayout c = k.vertical();
        LinearLayout line = k.horizontal();
        at = k.text("0:00", 26, R.color.kit_text);
        length = k.text("", 26, R.color.kit_dim);
        length.setGravity(Gravity.END);
        seek = new SeekBar(act);
        seek.setProgressTintList(ColorStateList.valueOf(k.c(R.color.kit_accent)));
        seek.setProgressBackgroundTintList(ColorStateList.valueOf(k.c(R.color.kit_faint)));
        GradientDrawable thumb = k.oval(R.color.kit_accent);
        thumb.setSize(k.dp(44), k.dp(44));
        seek.setThumb(thumb);
        seek.setSplitTrack(false);
        seek.setMinimumHeight(k.dp(80));
        seek.setPadding(k.dp(32), 0, k.dp(32), 0);
        seek.setContentDescription("Place in the video");
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int v, boolean user) { if (user) Kit.put(at, MediaList.length(v)); }
            @Override public void onStartTrackingTouch(SeekBar s) { player().drag(true); }
            @Override public void onStopTrackingTouch(SeekBar s) { player().drag(false); player().seek(s.getProgress()); }
        });
        line.addView(at, new LinearLayout.LayoutParams(k.dp(84), Kit.WRAP));
        line.addView(seek, new LinearLayout.LayoutParams(0, k.dp(80), 1f));
        line.addView(length, new LinearLayout.LayoutParams(k.dp(84), Kit.WRAP));
        c.addView(line);

        controls = k.horizontal();
        controls.setPadding(0, k.dp(8), 0, 0);
        controls.addView(k.iconButton(R.drawable.kit_previous, "The recording before", 88, R.color.kit_tile, v -> step(false)));
        play = k.iconButton(R.drawable.kit_play, "Play", 104, R.color.kit_accent, v -> player().toggle());
        ((ImageView) play.getChildAt(0)).setImageTintList(ColorStateList.valueOf(k.c(R.color.kit_on_accent)));
        margin(play, 20);
        controls.addView(play);
        View next = k.iconButton(R.drawable.kit_next, "The recording after", 88, R.color.kit_tile, v -> step(true));
        margin(next, 20);
        controls.addView(next);
        c.addView(controls);
        return c;
    }

    @Override void placeTabs(LinearLayout below, View tabs) {
        View space = new View(act);
        controls.addView(space, new LinearLayout.LayoutParams(0, 1, 1f));
        controls.addView(tabs, new LinearLayout.LayoutParams(k.dp(700), Kit.WRAP));
        speed = k.button("1×", false, v -> nextSpeed());
        speed.setContentDescription("Speed");
        speed.setMinWidth(k.dp(120));
        speed.setMinimumWidth(k.dp(120));
        speed.setPadding(0, 0, 0, 0);
        margin(speed, 24);
        controls.addView(speed);
    }

    private void margin(View v, int start) { ((LinearLayout.LayoutParams) v.getLayoutParams()).setMarginStart(k.dp(start)); }

    private void nextSpeed() {
        int n = 0;
        for (int i = 0; i < Player.SPEEDS.length; i++) if (Player.SPEEDS[i] == player().speed()) n = (i + 1) % Player.SPEEDS.length;
        float s = Player.SPEEDS[n];
        player().speed(s);
        speed.setText(s == 0.5f ? "½×" : (int) s + "×");
    }

    @Override void showGroup(MediaGroup g) { player().open(g); player().show(stage.only()); }
    @Override void straightChanged() { player().straightChanged(); }

    @Override void showCamera(String only) { player().show(only); }
    @Override void stopShowing() { if (player != null) player.close(); }
    @Override void pauseForDialog() { player().pause(); }
}
