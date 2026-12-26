package com.kooo.evcam.ui.pages;

import android.view.View;
import android.widget.LinearLayout;
import android.widget.Switch;

import com.kooo.evcam.AppConfig;
import com.kooo.evcam.MainActivity;
import com.kooo.evcam.R;
import com.kooo.evcam.drive.DriveRecordingManager;
import com.kooo.evcam.drive.ThisCar;
import com.kooo.evcam.ui.SentrySwitch;
import com.kooo.evcam.ui.Words;
import com.kooo.evcam.ui.kit.Kit;
import com.kooo.evcam.ui.kit.Section;
import com.kooo.evcam.ui.kit.State;

/** When AutoCam records, with which cameras, and how long each video is. */
public final class RecordingPage extends Section {
    /** "Stop after parking": the last stop is sentry mode. */
    static final int NEVER = 7200;
    static final int[] STOP_AFTER_S = {0, 5, 10, 15, 20, 30, 45, 60, 90, 120, 180, 300, 600, 900, 1800, 3600, NEVER};
    private static final int[] MINUTES = {AppConfig.SEGMENT_DURATION_1_MIN, AppConfig.SEGMENT_DURATION_3_MIN, AppConfig.SEGMENT_DURATION_5_MIN};
    private static final String[] CAMERAS = {"front", "back", "left", "right"};

    private Kit.Hero head;
    private Switch drive;
    private Kit.SubGroup when, noGear;      // noGear: another car that doesn't tell its gear (AutoCam 1.2.3)
    private Switch withScreen;
    private Kit.Row withScreenRow;
    private LinearLayout camerasCard;
    private Kit.SliderRow stop, start;
    private Kit.Chips cameras;
    private Kit.Options length;
    private Kit.Row lengthRow;

    public RecordingPage(MainActivity act, Kit k) { super("recording", R.drawable.kit_record, "Recording", act, k); }

    @Override protected View build() {
        LinearLayout p = page();

        // ---- while driving
        LinearLayout c = k.card();
        drive = k.toggle(on -> { cfg.setDriveRecordingEnabled(on); changed(); });
        head = k.featureHead(R.drawable.kit_record, "Record while driving", drive);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(k.dp(80), k.dp(80));
        head.view.addView(k.tipButton("Recording", "AutoCam starts when you shift out of Park and stops after you park. You don't have to open it.",
                "You can also record by hand with the Record button on Live cameras. Stop it there too: a recording you stopped by hand starts again at the next gear change.",
                "Turned off, AutoCam records only by hand."), 2, tp);
        c.addView(head.view);
        when = k.subGroup();
        stop = k.slider("Stop after parking", "", true, k.bar().steps(STOP_AFTER_S, null), v -> v >= NEVER ? "Never (Sentry mode)" : v == 0 ? "At once" : Words.duration(v), this::setStop);
        start = k.slider("Start after leaving Park", "A short wait avoids a video each time you move the car a few metres.", true,
                k.bar().range(0, AppConfig.MAX_DRIVE_START_DELAY_SECONDS, 1, null), v -> v == 0 ? "At once" : Words.duration(v), v -> cfg.setDriveStartDelaySeconds(v));
        k.children(when, stop.view, start.view);
        c.addView(when.view);
        noGear = k.subGroup();
        withScreen = k.toggle(on -> { cfg.setRecordWithScreenEnabled(on); changed(); });
        withScreenRow = k.child("Record the whole time the screen is on", "", withScreen);
        k.children(noGear, withScreenRow.view);
        c.addView(noGear.view);
        p.addView(c);

        // ---- cameras
        LinearLayout cams = k.card();
        cameras = k.chips(new String[]{"Front", "Rear", "Left", "Right"}, this::pickCamera);
        cams.addView(k.stacked("Cameras to record", "Each camera makes its own video. Fewer cameras save space.", cameras.view).view);
        camerasCard = cams;
        p.addView(cams, gapTop());

        // ---- length
        LinearLayout len = k.card();
        Kit.Row lr = k.row("Length of each video", "", null);
        lengthRow = lr;
        k.tip(lr, "Length of each video", "A drive is saved as a row of videos, one after the other. The page \"Videos\" plays them on, from one to the next, until the drive ends.",
                "If the power is cut in the middle of a drive, for example in a crash, AutoCam repairs the video it was writing at the next start. Only the last few seconds are missing. All earlier videos are safe.",
                "Between two videos about 0.1 seconds are missing. The sizes are for one camera, at the quality chosen on the page \"Picture\".");
        len.addView(lr.view);
        Kit.SubGroup lg = k.subGroup();
        length = k.options(new String[]{"1 minute", "3 minutes", "5 minutes"}, new String[]{"", "", ""}, i -> { cfg.setSegmentDurationMinutes(MINUTES[i]); refresh(); });
        k.mark(length.rows[0], "Recommended");
        lg.body.addView(length.view);
        len.addView(lg.view);
        p.addView(len, gapTop());
        return p;
    }

    private void changed() {
        DriveRecordingManager.get(act).onSettingsChanged();
        refresh();
    }

    /** The slider's last stop is sentry mode itself: there switched on, anywhere else off. */
    private void setStop(int seconds) {
        boolean sentry = cfg.isSentryModeEnabled();
        if (seconds >= NEVER) {
            if (!sentry) SentrySwitch.confirmOn(k, cfg, () -> { SentrySwitch.set(act, true); refresh(); }, this::refresh);
            return;
        }
        cfg.setDriveParkStopDelaySeconds(seconds);
        if (sentry) {
            SentrySwitch.set(act, false);
            k.snackbar("Sentry mode is off. In Park, recording stops " + (seconds == 0 ? "at once." : "after " + Words.duration(seconds) + "."));
        }
        refresh();
    }

    private void pickCamera(int i, boolean on) {
        int n = 0, here = ThisCar.cameras(act);
        for (int c = 0; c < here; c++) if (cfg.isRecordingCameraEnabled(CAMERAS[c])) n++;
        if (!on && n <= 1) { k.snackbar("At least one camera has to record."); return; }
        cfg.setRecordingCameraEnabled(CAMERAS[i], on);
        refresh();
    }

    @Override public void refresh() {
        boolean on = cfg.isDriveRecordingEnabled(), sentry = cfg.isSentryModeEnabled();
        DriveRecordingManager m = DriveRecordingManager.peek();
        k.check(drive, on);
        k.hero(head, State.of(on, m == null ? (on ? "Starting…" : "Off: record by hand with the button on Live cameras") : m.headline(), Kit.NEUTRAL));
        boolean silent = m != null && m.isCarSilent();
        k.showGroup(when, on && !silent);
        k.showGroup(noGear, on && silent);
        k.check(withScreen, cfg.isRecordWithScreenEnabled());
        int stopS = cfg.getDriveParkStopDelaySeconds();
        Kit.put(withScreenRow.sub, cfg.isRecordWithScreenEnabled() ? "Recording starts when the screen comes on and stops " + (stopS == 0 ? "at once" : Words.duration(stopS)) + (stopS == 0 ? " when it goes off." : " after it goes off.")
                : "Off: record by hand with the button on Live cameras.");
        k.slide(stop, sentry ? NEVER : cfg.getDriveParkStopDelaySeconds());
        Kit.put(stop.row.sub, sentry ? "Recording goes on in Park. What it does there is on the page \"Sentry mode\"." : "Drag to the end to keep recording in Park.");
        k.slide(start, cfg.getDriveStartDelaySeconds());
        int here = ThisCar.cameras(act);
        Kit.shown(camerasCard, here > 1);      // with one camera (another car) there is nothing to choose
        for (int i = 0; i < 4; i++) {
            Kit.shown(cameras.chips[i], i < here);
            k.chip(cameras, i, cfg.isRecordingCameraEnabled(CAMERAS[i]));
        }
        int min = cfg.getSegmentDurationMinutes();
        k.choose(length, min == 5 ? 2 : min == 3 ? 1 : 0);
        // Android's recorder (page "If recordings fail") writes its files itself: there an unfinished one stays lost
        boolean own = cfg.shouldUseCodecRecording();
        Kit.put(lengthRow.sub, own ? "Same quality and same space in total, whichever you choose. If the power is cut, only the last few seconds are lost."
                : "Same quality and same space in total, whichever you choose. Shorter is safer if the power is cut while recording, for example in a crash.");
        String[] pro = own ? new String[]{"Easiest for finding a moment, and quick to send.", "Shorter list: 20 videos an hour instead of 60.", "Shortest list: 12 videos an hour."}
                : new String[]{"Safest: a power cut loses at most the last minute. Quick to send.",
                "Shorter list: 20 videos an hour instead of 60. A power cut can lose the last 3 minutes.",
                "Shortest list: 12 videos an hour. A power cut can lose the last 5 minutes."};
        for (int i = 0; i < 3; i++) Kit.put(length.rows[i].sub, pro[i] + " About " + VideoSize.perCamera(cfg, MINUTES[i]) + " per camera.");
    }

    @Override public View anchor(String name) { return "length".equals(name) ? length.view : null; }
}
