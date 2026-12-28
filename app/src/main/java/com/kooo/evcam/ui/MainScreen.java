package com.kooo.evcam.ui;

import com.kooo.evcam.ui.kit.Kit;
import android.app.Activity;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

import com.kooo.evcam.AppConfig;
import com.kooo.evcam.R;
import com.kooo.evcam.StorageHelper;
import com.kooo.evcam.camera.MultiCameraManager;
import com.kooo.evcam.camera.SingleCamera;
import com.kooo.evcam.drive.DriveRecordingManager;
import com.kooo.evcam.drive.DriveSignalSource;
import com.kooo.evcam.drive.KeepAwake;
import com.kooo.evcam.drive.RecorderPulse;
import com.kooo.evcam.drive.ThisCar;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * AutoCam: Live cameras (activity_main, the part "main"): the status pill (red while recording, grey otherwise) with a
 * warning next to it when something is wrong, the storage line, the record button (grey ring "Record"; red square
 * "Stop · 12:31"; no blinking), sentry mode, a health badge on each camera, and the large view by tapping a camera.
 * Only works while the screen is visible: one tick a second, the storage every 30 s off the main thread; nothing runs in
 * the background.
 */
public final class MainScreen {

    /** What the screen needs from MainActivity. */
    public interface Host {
        boolean isRecording();
        boolean isPreparing();
        /** wall-clock ms when the current recording's first data was written, 0 if not yet */
        long recordingStartedAt();
        MultiCameraManager cameras();
        /** the screen is shown (not in the background, not a hidden start) */
        boolean isOnScreen();
        /** opens a page of the app ("recording", "sentry", "storage") */
        void openPage(String id);
        /** a camera over the whole screen */
        void openLarge(String camera);
    }

    public static final int REC_IDLE = 0, REC_PREPARING = 1, REC_RECORDING = 2;

    private static final String[] KEYS = {"front", "back", "left", "right"};
    private static final long TICK_MS = 1_000;
    private static final long STORAGE_EVERY_MS = 30_000;
    private static final long WRITING_WINDOW_MS = 3_000;
    private static final long CAMERA_GRACE_MS = 8_000;          // a recording's first seconds: cameras still starting
    private static final long LOW_SPACE_BYTES = 2L * 1024 * 1024 * 1024;

    private final Activity activity;
    private final Host host;
    private final AppConfig config;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor(r -> new Thread(r, "AutoCamScreenStorage"));

    private final TextView pill, warning, storage, chip, recordLabel;
    private final android.widget.ImageView chipIcon;
    private final Button recordButton;
    private final Kit kit;
    private LargeView large;
    private final View[] tiles = new View[4];
    private final TextView[] badges = new TextView[4];

    private boolean visible;
    private int recState = -1;
    private long lastStorageAt;
    private volatile Storage storageNow;

    /** What the storage line says, read off the main thread. */
    private static final class Storage {
        boolean wantsStick, stickThere;
        long freeBytes = -1;
        String oldest;          // "18 Dec", or null if no recording
    }

    private final DriveRecordingManager.StateListener driveListener = () -> new Handler(Looper.getMainLooper()).post(this::refresh);

    private static final long NO_PICTURE_AFTER_MS = 6_000;
    private final long[] missingSince = new long[4];      // since when a camera is not open, 0 = it is

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (!visible) return;
            refresh();
            if (System.currentTimeMillis() - lastStorageAt >= STORAGE_EVERY_MS) readStorage();
            main.postDelayed(this, TICK_MS);
        }
    };

    public MainScreen(Activity a, Host host) {
        this.activity = a;
        this.host = host;
        this.config = new AppConfig(a);
        this.kit = new Kit(a);
        pill = a.findViewById(R.id.autocam_pill);
        warning = a.findViewById(R.id.autocam_warning);
        storage = a.findViewById(R.id.autocam_storage);
        chip = a.findViewById(R.id.autocam_sentry_chip);
        chipIcon = a.findViewById(R.id.live_sentry_icon);
        recordButton = a.findViewById(R.id.btn_start_record);
        recordLabel = a.findViewById(R.id.autocam_label_record);
        int[] tileIds = {R.id.autocam_tile_front, R.id.autocam_tile_back, R.id.autocam_tile_left, R.id.autocam_tile_right};
        int[] badgeIds = {R.id.autocam_badge_front, R.id.autocam_badge_back, R.id.autocam_badge_left, R.id.autocam_badge_right};
        for (int i = 0; i < 4; i++) {
            final String key = KEYS[i];
            tiles[i] = a.findViewById(tileIds[i]);
            badges[i] = a.findViewById(badgeIds[i]);
            tiles[i].setOnClickListener(v -> host.openLarge(key));
        }
        a.findViewById(R.id.live_record).setOnClickListener(v -> recordButton.performClick());
        a.findViewById(R.id.live_large).setOnClickListener(v -> host.openLarge(LargeView.FIRST));
        a.findViewById(R.id.live_key).setOnClickListener(v -> host.openPage("live_settings"));
        if (!ThisCar.isEx5(a)) a.findViewById(R.id.live_key).setVisibility(View.GONE);   // AutoCam 1.2.3: the key's number is the EX5's
        a.findViewById(R.id.live_sentry).setOnClickListener(v -> onSentryChip());
        storage.setOnClickListener(v -> host.openPage("storage"));
        DriveRecordingManager.get(a).addListener(driveListener);
        setRecordState(REC_IDLE);
        refresh();
    }

    // ==================== life ====================

    /** The activity is shown (onResume) or not (onPause). The ticker runs only while shown. */
    public void setVisible(boolean on) {
        if (visible == on) return;
        visible = on;
        main.removeCallbacks(ticker);
        if (on) {
            java.util.Arrays.fill(missingSince, 0);
            lastStorageAt = 0;
            main.post(ticker);
        }
    }

    public void destroy() {
        visible = false;
        main.removeCallbacks(ticker);
        DriveRecordingManager m = DriveRecordingManager.peek();
        if (m != null) m.removeListener(driveListener);
        io.shutdownNow();
    }

    /** The large view, which shows the recording time too. */
    public void setLargeView(LargeView l) { large = l; }

    private int cameraCount = 4;

    /** Hides the tiles of cameras that are not there (another car, the emulator); without any camera, says so. */
    public void setCameraCount(int n) {
        cameraCount = n;
        activity.findViewById(R.id.autocam_no_camera).setVisibility(n == 0 ? View.VISIBLE : View.GONE);
        activity.findViewById(R.id.autocam_grid).setVisibility(n == 0 ? View.GONE : View.VISIBLE);
        for (int i = 0; i < 4; i++) {
            if (tiles[i] != null) tiles[i].setVisibility(i < n ? View.VISIBLE : View.GONE);
        }
    }

    // ==================== the record button ====================

    /** Idle (grey ring, red dot, "Record"), starting, or recording (red square, "Stop · 12:31"). Never blinks. */
    public void setRecordState(int state) {
        if (state != recState) {
            recState = state;
            recordButton.setBackgroundResource(state == REC_RECORDING ? R.drawable.autocam_rec_on
                    : state == REC_PREPARING ? R.drawable.autocam_rec_preparing : R.drawable.autocam_rec_idle);
            recordButton.setContentDescription(state == REC_IDLE ? "Record" : "Stop recording");
        }
        updateRecordLabel();
    }

    private void updateRecordLabel() {
        if (recState == REC_RECORDING) {
            long at = host.recordingStartedAt();
            Kit.put(recordLabel, at > 0 ? "Stop · " + clock(System.currentTimeMillis() - at, false) : "Stop");
        } else {
            Kit.put(recordLabel, recState == REC_PREPARING ? "Starting…" : "Record");
        }
        if (large != null && large.isOpen()) {
            long at = host.recordingStartedAt();
            boolean rec = host.isRecording();
            large.state(rec ? "● Recording" + (at > 0 ? "\n" + clock(System.currentTimeMillis() - at, false) : "") : "Not recording", rec);
        }
    }

    // ==================== the sentry button (#16: a separate switch, with a confirmation) ====================

    private void onSentryChip() {
        if (!config.isDriveRecordingEnabled()) {
            Kit.Box b = kit.box("Sentry mode needs automatic recording", false);
            b.paragraph("Sentry mode is automatic recording that goes on in Park. \"Record while driving\" is off, so there is nothing to go on with.");
            b.button("Close", 0, b.dialog::dismiss);
            b.button("Open Recording", 1, () -> { b.dialog.dismiss(); host.openPage("recording"); });
            b.show();
            return;
        }
        if (config.isSentryModeEnabled()) {
            SentrySwitch.set(activity, false);
            kit.snackbar("Sentry mode is off. In Park, recording stops after " + Words.duration(config.getDriveParkStopDelaySeconds()) + ".");
            refresh();
            return;
        }
        SentrySwitch.confirmOn(kit, config, () -> {
            SentrySwitch.set(activity, true);
            kit.snackbar("Sentry mode is on. AutoCam keeps recording in Park.");
            refresh();
        });
    }

    // ==================== the words ====================

    /** Everything on the screen from the current state. Cheap: no file access (storage comes from readStorage). */
    public void refresh() {
        if (pill == null) return;
        DriveRecordingManager m = DriveRecordingManager.peek();
        boolean rec = host.isRecording();
        Storage st = storageNow;

        // the status pill
        String text;
        boolean red = rec;
        String gear = gearWords(m);
        if (rec) {
            long at = host.recordingStartedAt();
            String time = at > 0 ? " " + clock(System.currentTimeMillis() - at, true) : "";
            boolean sentry = m != null && m.isInPark() && m.isSentryActive() && config.isDriveRecordingEnabled();
            StringBuilder sb = new StringBuilder(sentry ? "● Sentry mode" + time : "● Recording" + time);
            if (!gear.isEmpty()) sb.append(" · ").append(gear);
            if (m != null && m.isStopPending()) sb.append(" · stops in ").append(m.stopInSeconds()).append(" s");
            KeepAwake k = m != null ? m.keepAwake() : null;
            if (sentry && k != null && k.owned()) {
                sb.append(" · ").append(k.screenWords());
            } else if (k != null && k.campingByDriver()) {
                sb.append(" · Camping mode keeps the car awake");
            }
            text = sb.toString();
        } else if (cameraCount == 0) {
            text = "Not recording · no camera found";
        } else if (!config.isDriveRecordingEnabled()) {
            text = "Not recording · \"Record while driving\" is off";
        } else if (m != null && m.isCarSilent()) {
            // AutoCam 1.2.3: another car that tells nothing: nothing to wait for
            text = m.isRecordingWanted() && m.isPausedByUser() ? m.stoppedByHandWords()
                    : m.isRecordingWanted() || host.isPreparing() ? "Starting…" : "Not recording · press Record to start";
        } else if (m == null || (!m.isConnected() && "none".equals(m.drivingSource()))) {
            text = "Not recording · waiting for the car";
        } else if (m.startInSeconds() > 0) {
            text = "Recording starts in " + m.startInSeconds() + " s" + (gear.isEmpty() ? "" : " · " + gear);
        } else if (m.isRecordingWanted() && m.isPausedByUser()) {
            text = m.stoppedByHandWords();
        } else if (m.isRecordingWanted() || host.isPreparing()) {
            text = "Starting…" + (gear.isEmpty() ? "" : " · " + gear);
        } else {
            text = "Not recording" + (gear.isEmpty() ? "" : " · " + gear) + (config.isSentryModeEnabled() ? " · Sentry mode " + m.sentryScreenWords() : "");
        }
        Kit.put(pill, text);
        pill.setBackgroundResource(red ? R.drawable.autocam_pill_rec : R.drawable.autocam_pill_idle);

        // the warning next to it
        String warn = warningWords(rec, st);
        if (warning != null) {
            warning.setVisibility(warn == null ? View.GONE : View.VISIBLE);
            if (warn != null) Kit.put(warning, warn);
        }

        // the storage line
        if (storage != null && st != null) {
            Kit.put(storage, storageWords(st));
            // day and night colours (values/, values-night/): a fixed light grey was unreadable on the day background
            storage.setTextColor(activity.getColor(st.wantsStick && !st.stickThere ? R.color.kit_warn : R.color.kit_dim));
        }

        // the sentry button
        boolean on = config.isDriveRecordingEnabled() && config.isSentryModeEnabled();
        Kit.put(chip, on ? "Sentry mode: on" : "Sentry mode: off");
        chipIcon.setImageTintList(android.content.res.ColorStateList.valueOf(activity.getColor(on ? R.color.kit_accent : R.color.kit_icon)));

        updateRecordLabel();
        refreshBadges(rec);
    }

    private static String gearWords(DriveRecordingManager m) {
        if (m == null) return "";
        int g = m.gearNow();
        if (g == DriveSignalSource.GEAR_PARK) return "Parked";
        if (g > 0) return DriveRecordingManager.gearName(g);
        if ("speed".equals(m.drivingSource())) return m.isDriving() ? "moving" : "stopped";
        return "";
    }

    /** The warnings, the most important first, or null. A missing camera and a missing stick show together. */
    private String warningWords(boolean rec, Storage st) {
        String cams = null;
        if (rec) {
            long at = host.recordingStartedAt();
            int want = expectedCameras();
            if (at > 0 && System.currentTimeMillis() - at > CAMERA_GRACE_MS && want > 1) {
                int have = writingCameras();
                if (have < want) cams = "Only " + have + " of " + want + " cameras recording";
            }
        }
        String blocked = com.kooo.evcam.camera.BlockedCamera.get(activity).words();     // AutoCam 1.3.0
        if (blocked != null) cams = blocked;
        if (st != null && st.wantsStick && !st.stickThere) {
            if (cams == blocked && blocked != null) return blocked;
            if (rec) return (cams != null ? cams + " · " : "") + "No USB stick: recording to the car";
            if (config.isRecordOnlyWhenUsbDetected()) return "No USB stick: AutoCam will not record";
            return "No USB stick: recordings go to the car";
        }
        if (cams != null) return cams;
        if (rec && st != null && st.freeBytes >= 0 && st.freeBytes < LOW_SPACE_BYTES) return "Storage almost full (" + gb(st.freeBytes) + " free)";
        return null;
    }

    private int expectedCameras() {
        int n = 0;
        for (View t : tiles) if (t != null && t.getVisibility() != View.GONE) n++;
        return n;
    }

    /** Cameras writing now (the recorders' heartbeat); before the heartbeat is wired, the connected cameras. */
    private int writingCameras() {
        if (RecorderPulse.lastFrameAt() != 0) return RecorderPulse.camerasWritingWithin(WRITING_WINDOW_MS);
        MultiCameraManager cm = host.cameras();
        return cm != null ? cm.getConnectedCameraCount() : 0;
    }

    private void refreshBadges(boolean rec) {
        MultiCameraManager cm = host.cameras();
        boolean pulses = RecorderPulse.lastFrameAt() != 0;
        for (int i = 0; i < 4; i++) {
            TextView b = badges[i];
            if (b == null) continue;
            if (tiles[i] == null || tiles[i].getVisibility() == View.GONE || cm == null) {
                b.setVisibility(View.GONE);
                continue;
            }
            SingleCamera c = cm.getCamera(KEYS[i]);
            String t = null;
            int bg = R.drawable.autocam_tile_label;
            if (c != null && c.isConnected()) missingSince[i] = 0;
            if (c == null || !c.isConnected()) {
                // a camera needs a moment to open each time AutoCam comes to the front: only then it is worth a word
                long now = SystemClock.uptimeMillis();
                if (missingSince[i] == 0) missingSince[i] = now;
                long missing = now - missingSince[i];
                t = c != null && c.isReconnectingNow() ? "Reconnecting…" : missing < 900 ? null : missing < NO_PICTURE_AFTER_MS ? "Starting…" : "No picture";
                if (com.kooo.evcam.camera.BlockedCamera.get(activity).isBlocked(KEYS[i])) t = "Held by the car";
            } else if (rec && (!pulses || RecorderPulse.cameraWritingWithin(KEYS[i], WRITING_WINDOW_MS))) {
                t = "● REC";
                bg = R.drawable.autocam_badge_rec;
            } else if (rec && host.recordingStartedAt() > 0 && System.currentTimeMillis() - host.recordingStartedAt() > CAMERA_GRACE_MS) {
                t = "Not recording";
            }
            b.setVisibility(t == null ? View.GONE : View.VISIBLE);
            if (t != null) {
                place(b, bg != R.drawable.autocam_badge_rec && !t.equals("Not recording"));
                Kit.put(b, t);
                b.setBackgroundResource(bg);
            }
        }
    }

    /** No picture: said in the middle of the tile. Everything else in its top right corner. */
    private static void place(TextView b, boolean middle) {
        String tag = middle ? "overlay_center" : "overlay_top_end";
        if (tag.equals(b.getTag())) return;
        b.setTag(tag);
        android.widget.FrameLayout.LayoutParams p = (android.widget.FrameLayout.LayoutParams) b.getLayoutParams();
        p.gravity = middle ? android.view.Gravity.CENTER : android.view.Gravity.TOP | android.view.Gravity.END;
        b.setLayoutParams(p);
    }

    private String storageWords(Storage st) {
        StringBuilder sb = new StringBuilder();
        if (st.wantsStick && !st.stickThere) return "Saving to the car's storage";   // the warning says why
        sb.append(st.wantsStick ? "USB stick" : "Car storage");
        if (st.freeBytes >= 0) sb.append(": ").append(gb(st.freeBytes)).append(" free");
        if (st.oldest != null) sb.append(" · oldest\u00A0video ").append(st.oldest);
        return sb.toString();
    }

    /** Reads the storage off the main thread (stick present, free space, oldest recording), then refreshes. */
    private void readStorage() {
        lastStorageAt = System.currentTimeMillis();
        final Context app = activity.getApplicationContext();
        try {
            io.execute(() -> {
                Storage s = new Storage();
                try {
                    AppConfig c = new AppConfig(app);
                    s.wantsStick = c.isUsingExternalSdCard();
                    s.stickThere = !s.wantsStick || StorageHelper.getExternalSdCardRoot(app) != null;
                    File dir = StorageHelper.getVideoDir(app);
                    s.freeBytes = StorageHelper.getAvailableSpace(dir);
                    long oldest = Long.MAX_VALUE;
                    File[] files = dir != null ? dir.listFiles() : null;
                    if (files != null) {
                        for (File f : files) {
                            if (f.isFile() && f.getName().endsWith(".mp4")) oldest = Math.min(oldest, f.lastModified());
                        }
                    }
                    if (oldest != Long.MAX_VALUE) s.oldest = new SimpleDateFormat("d\u00A0MMM", Locale.ENGLISH).format(new Date(oldest));
                } catch (Exception ignored) {
                }
                storageNow = s;
                main.post(this::refresh);
            });
        } catch (Exception ignored) {
            // shut down
        }
    }

    // ==================== words ====================

    private static String gb(long bytes) {
        double g = bytes / (1024.0 * 1024 * 1024);
        // a no-break space keeps number and unit on one line when the storage line wraps
        return g >= 10 ? String.format(Locale.ROOT, "%.0f\u00A0GB", g) : String.format(Locale.ROOT, "%.1f\u00A0GB", g);
    }

    /** 00:12:31 (with hours) or 12:31. */
    private static String clock(long ms, boolean withHours) {
        long s = Math.max(0, ms / 1000);
        long h = s / 3600, mi = (s / 60) % 60, se = s % 60;
        if (withHours || h > 0) return String.format(Locale.ROOT, "%02d:%02d:%02d", h, mi, se);
        return String.format(Locale.ROOT, "%02d:%02d", mi, se);
    }
}
