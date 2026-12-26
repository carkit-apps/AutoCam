package com.kooo.evcam.ui.media;

import android.content.Context;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;

import com.kooo.evcam.AppLog;
import com.kooo.evcam.straight.StraightRules;
import com.kooo.evcam.straight.StraightSettings;
import com.kooo.evcam.straight.Straightener;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

/**
 * AutoCam 1.1.0: plays the videos of one moment together. Only the cameras on the screen are decoded; no sound (there
 * is none in the videos) and no claim on the car's audio, so music goes on.
 */
public final class Player {
    private static final String TAG = "Player";
    public static final float[] SPEEDS = {0.5f, 1f, 2f, 4f};

    /** What the page shows. */
    public interface Screen {
        void onLength(int ms);
        void onAt(int ms);
        void onPlaying(boolean playing);
        /** Played to its end (not when it was moved there by hand). */
        void onEnded();
        /** A camera's word in place of a picture, "" = there is a picture. */
        void onWord(String camera, String word);
    }

    private final class Track implements TextureView.SurfaceTextureListener {
        final String camera;
        final TextureView view;
        Surface surface, target;       // the place on the screen; where the player puts its pictures
        Straightener straight;         // AutoCam 1.3.0: between the two, null = the player draws on the screen itself
        MediaPlayer mp;
        File file;
        boolean ready, broken, done;
        int w, h, length;

        Track(Context c, String camera) {
            this.camera = camera;
            view = new TextureView(c);
            view.setSurfaceTextureListener(this);
            view.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> fit());
        }

        boolean shown() { return only == null || only.equals(camera); }

        void open(File f) {
            close();
            file = f;
            if (f == null) { screen.onWord(camera, "No video from this camera"); return; }
            screen.onWord(camera, "");
            if (surface != null) arrange();
        }

        /** With "Straighten the pictures" on, a straightener goes in between, also for "as recorded": so the choice works at once. */
        void arrange() {
            boolean wanted = settings.on();
            if (target != null && wanted == (straight != null)) {
                if (straight != null) { straight.reload(); straight.plain(!settings.playback()); }
                prepare();
                return;
            }
            loose();
            if (!wanted) { target = surface; prepare(); return; }
            Straightener s = new Straightener(view.getContext(), camera, 1280, 800);
            Surface at = surface;
            straight = s;
            s.plain(!settings.playback());
            s.start(in -> ui.post(() -> {
                if (straight != s) return;
                if (in == null) { loose(); target = at; }
                else { s.show("video", at, StraightRules.WATCH, null); target = in; }
                prepare();
            }));
        }

        void loose() {
            Straightener s = straight;
            straight = null;
            target = null;
            if (s != null) s.release();
        }

        void prepare() {
            if (file == null || mp != null || broken || target == null) return;
            MediaPlayer m = new MediaPlayer();
            mp = m;
            try {
                m.setDataSource(file.getAbsolutePath());
                m.setSurface(target);
                m.setVolume(0f, 0f);
                m.setOnVideoSizeChangedListener((x, vw, vh) -> { w = vw; h = vh; if (straight != null) straight.size(vw, vh); fit(); });
                m.setOnPreparedListener(x -> {
                    if (mp != x) return;
                    ready = true;
                    length = Math.max(0, x.getDuration());
                    ready();
                });
                m.setOnCompletionListener(x -> { if (mp == x) { done = true; ended(); } });
                m.setOnErrorListener((x, what, extra) -> { if (mp == x) fail("error " + what + "/" + extra); return true; });
                m.prepareAsync();
            } catch (Exception e) {
                fail(e.toString());
            }
        }

        void fail(String why) {
            AppLog.w(TAG, "Can't play " + (file == null ? "?" : file.getName()) + ": " + why);
            broken = true;
            free();
            screen.onWord(camera, "This video can't be played. It was not finished, for example because the power went off.");
            ready();
        }

        /** The picture at its own shape, as large as fits. */
        void fit() {
            int vw = view.getWidth(), vh = view.getHeight();
            if (vw <= 0 || vh <= 0 || w <= 0 || h <= 0) return;
            float s = Math.min(vw / (float) w, vh / (float) h);
            Matrix m = new Matrix();
            m.setScale(w * s / vw, h * s / vh, vw / 2f, vh / 2f);
            view.setTransform(m);
        }

        void free() {
            MediaPlayer m = mp;
            mp = null;
            ready = false;
            if (m != null) try { m.release(); } catch (RuntimeException ignored) { }
        }

        void close() { free(); broken = done = false; length = 0; file = null; }

        void go() {
            if (!ready || done) return;
            try {
                mp.setPlaybackParams(mp.getPlaybackParams().setSpeed(speed));
                mp.start();
            } catch (RuntimeException e) { AppLog.w(TAG, "start: " + e); }
        }

        void halt() { if (ready) try { if (mp.isPlaying()) mp.pause(); } catch (RuntimeException ignored) { } }

        void seek(int ms) {
            if (!ready) return;
            done = ms >= length;
            try { mp.seekTo(Math.min(ms, Math.max(0, length - 1)), MediaPlayer.SEEK_CLOSEST); } catch (RuntimeException ignored) { }
        }

        int at() { if (!ready) return -1; try { return done ? length : mp.getCurrentPosition(); } catch (RuntimeException e) { return -1; } }

        @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int a, int b) { surface = new Surface(st); arrange(); }
        @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int a, int b) { fit(); if (straight != null) straight.again(); }
        @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
            free();
            loose();
            if (surface != null) { surface.release(); surface = null; }
            return true;
        }
        @Override public void onSurfaceTextureUpdated(SurfaceTexture st) { }
    }

    private final StraightSettings settings;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Map<String, Track> tracks = new HashMap<>();
    private final Screen screen;
    private String only;
    private boolean playing, wanted, dragging;
    private float speed = 1f;
    private int length, position;

    public Player(Context c, Screen screen) {
        this.screen = screen;
        settings = new StraightSettings(c);
        for (String cam : MediaGroup.CAMERAS) tracks.put(cam, new Track(c, cam));
    }

    /** Straightened, or as the camera recorded it: the setting has changed. */
    public void straightChanged() { for (Track t : tracks.values()) if (t.straight != null) t.straight.plain(!settings.playback()); }

    public View view(String camera) { return tracks.get(camera).view; }

    public void open(MediaGroup g) {
        ui.removeCallbacks(tick);
        playing = false;
        wanted = true;
        length = position = 0;
        for (Track t : tracks.values()) t.open(g == null ? null : g.file(t.camera));
        screen.onLength(0);
        screen.onAt(0);
        screen.onPlaying(false);
    }

    /** All that are on the screen can play or never will: they start together. */
    private void ready() {
        int len = 0;
        for (Track t : tracks.values()) {
            if (t.file == null || t.broken) continue;
            if (t.surface != null && !t.ready) return;
            len = Math.max(len, t.length);
        }
        if (len != length) { length = len; screen.onLength(len); }
        if (length > 0 && wanted && !playing) play();
    }

    public void play() {
        if (length <= 0) return;
        wanted = playing = true;
        if (position >= length - 50) seek(0);
        for (Track t : tracks.values()) if (t.shown()) t.go();
        screen.onPlaying(true);
        ui.removeCallbacks(tick);
        ui.post(tick);
    }

    public void pause() {
        wanted = playing = false;
        for (Track t : tracks.values()) t.halt();
        ui.removeCallbacks(tick);
        screen.onPlaying(false);
    }

    public void toggle() { if (playing) pause(); else play(); }

    private void ended() {
        for (Track t : tracks.values()) if (t.shown() && t.ready && !t.done) return;
        boolean played = playing && !dragging;
        position = length;
        screen.onAt(position);
        pause();
        if (played) screen.onEnded();
    }

    public void drag(boolean on) { dragging = on; }

    public void seek(int ms) {
        position = Math.max(0, Math.min(ms, length));
        for (Track t : tracks.values()) if (t.shown()) { t.seek(position); if (playing) t.go(); }
        screen.onAt(position);
    }

    public float speed() { return speed; }

    public void speed(float s) {
        speed = s;
        if (playing) for (Track t : tracks.values()) if (t.shown()) t.go();
    }

    /** One camera, or null for all. The others stop; when they come back they join at the same moment. */
    public void show(String camera) {
        int at = now();
        only = camera;
        for (Track t : tracks.values()) if (!t.shown()) t.halt(); else if (Math.abs(t.at() - at) > 150) t.seek(at);
        if (playing) for (Track t : tracks.values()) if (t.shown()) t.go();
    }

    private int now() {
        int best = -1;
        for (Track t : tracks.values()) if (t.shown() && t.ready && !t.done) best = Math.max(best, t.at());
        return best < 0 ? position : best;
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!playing) return;
            position = now();
            if (!dragging) screen.onAt(position);
            ui.postDelayed(this, 200);
        }
    };

    public void close() {
        ui.removeCallbacksAndMessages(null);
        playing = wanted = false;
        for (Track t : tracks.values()) t.close();
        length = position = 0;
    }
}
