package com.kooo.evcam.drive;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;

import com.kooo.evcam.AppConfig;
import com.kooo.evcam.AppLog;
import com.kooo.evcam.CameraForegroundService;
import com.kooo.evcam.FloatingWindowService;
import com.kooo.evcam.StorageHelper;
import com.kooo.evcam.WakeUpHelper;
import com.kooo.evcam.camera.CameraManagerHolder;
import com.kooo.evcam.camera.MultiCameraManager;
import com.kooo.evcam.side.SideCameras;

import java.util.Set;

/**
 * AutoCam 1.5.0: records without AutoCam's screen. For one case: the car was just started and put into R at once. AutoCam's
 * screen, which normally owns the cameras, does not exist yet, and starting it would make the car hide its reverse picture.
 * Before, recording then began only once that picture was gone.
 *
 * Android 11 lets a service use the cameras only if it was started while something of the app was on the screen. So one
 * transparent point (1 x 1 pixel, not touchable, never in front as an app, so the car's view does not notice it) is there while
 * the service is started, and goes once pictures are written.
 *
 * When AutoCam's screen is opened later, it takes the running recording over ({@link #handOver}). Main thread only.
 */
public final class ScreenlessRecorder {
    private static final String TAG = "ScreenlessRecorder";
    private static final long STEP_MS = 100, SERVICE_MS = 400, SLOW_CAMERA_MS = 1_500, GIVE_UP_MS = 28_000;

    public interface Failed { void why(String why); }

    /** What a screen that takes over needs to know. */
    public static final class Left {
        public boolean recording, written;
        public long since;            // wall clock, of the first data
    }

    private static ScreenlessRecorder running;

    private final Context context;
    private final Failed failed;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final long began = SystemClock.uptimeMillis();
    private final Left state = new Left();
    private MultiCameraManager cameras;
    private View point;
    private long firstUp;
    private boolean opened;

    private ScreenlessRecorder(Context c, Failed f) { context = c.getApplicationContext(); failed = f; }

    /** It records, or is on its way to. */
    public static boolean active() { return running != null; }

    public static boolean recording() { ScreenlessRecorder r = running; return r != null && r.state.recording; }

    /** False: not possible here, nothing was started. */
    static boolean start(Context c, Failed failed) {
        if (running != null) return true;
        if (c.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return false;
        if (!WakeUpHelper.hasOverlayPermission(c)) return false;
        AppConfig config = new AppConfig(c);
        if (config.getEnabledRecordingCameras().isEmpty()) return false;
        if (config.isRecordOnlyWhenUsbDetected() && !StorageHelper.hasExternalSdCard(c)) return false;
        ScreenlessRecorder r = new ScreenlessRecorder(c, failed);
        if (!r.showPoint()) return false;
        running = r;
        // the point must be on the screen before the service is started
        r.main.postDelayed(() -> { if (running == r) r.startService(); }, 150);
        return true;
    }

    /** The recording ends and its files are closed; or a start that is under way is called off. */
    static void stop(boolean keepCamerasOpen, String why) {
        ScreenlessRecorder r = running;
        if (r != null) r.end(keepCamerasOpen, why);
    }

    /** AutoCam's screen is there and has the same cameras: from now on they are its own. Null: nothing was under way. */
    public static Left handOver() {
        ScreenlessRecorder r = running;
        if (r == null) return null;
        running = null;
        r.main.removeCallbacksAndMessages(null);
        r.hidePoint();
        AppLog.d(TAG, "Handed over to AutoCam's screen, " + (r.state.recording ? "recording" : "not recording yet"));
        return r.state;
    }

    private void startService() {
        CameraForegroundService.start(context, "AutoCam", "Recording");
        main.postDelayed(this::step, SERVICE_MS);
    }

    private void step() {
        if (running != this || state.recording) return;
        long now = SystemClock.uptimeMillis();
        if (!opened) {
            opened = true;
            cameras = CameraManagerHolder.getInstance().getOrInit(context);
            cameras.setStatusCallback((id, status) -> AppLog.d(TAG, "Camera " + id + ": " + status));
            cameras.setRecordingStatusCallback((ok, bad) -> { if (ok.isEmpty()) main.post(() -> fail("no camera started recording")); });
            cameras.setFirstDataWrittenCallback(() -> main.post(this::written));
            cameras.openAllCameras();
            CameraForegroundService.kickRepairLoop();
        }
        int up = cameras.getConnectedCameraCount();
        if (up > 0) {
            if (firstUp == 0) firstUp = now;
            if (up >= new AppConfig(context).getCameraCount() || now - firstUp >= SLOW_CAMERA_MS) { record(up, now - began); return; }
        }
        if (now - began > GIVE_UP_MS) { fail("cameras did not open"); return; }
        main.postDelayed(this::step, STEP_MS);
    }

    private void record(int up, long ms) {
        Set<String> which = new AppConfig(context).getEnabledRecordingCameras();
        String stamp = new java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.getDefault()).format(new java.util.Date());
        AppLog.d(TAG, up + " cameras up after " + ms + " ms, recording");
        if (!cameras.startRecording(stamp, which)) { fail("recording did not start"); return; }
        state.recording = true;
        state.since = System.currentTimeMillis();
        FloatingWindowService.sendRecordingStateChanged(context, true);
    }

    private void written() {
        if (running != this) return;
        state.written = true;
        state.since = System.currentTimeMillis();
        hidePoint();
        DriveRecordingManager m = DriveRecordingManager.peek();
        if (m != null) m.onRecorderRunning();
    }

    private void fail(String why) {
        if (running != this) return;
        end(false, why);
        failed.why(why);
    }

    private void end(boolean keepCamerasOpen, String why) {
        running = null;
        main.removeCallbacksAndMessages(null);
        hidePoint();
        AppLog.d(TAG, "Ends: " + why);
        if (cameras != null && cameras.isRecording()) cameras.stopRecording();
        if (state.recording) FloatingWindowService.sendRecordingStateChanged(context, false);
        CameraForegroundService.start(context, "AutoCam", "Running in the background");
        if (cameras != null && !keepCamerasOpen && !SideCameras.showing()) cameras.closeAllCameras();
    }

    private boolean showPoint() {
        try {
            WindowManager.LayoutParams at = new WindowManager.LayoutParams(1, 1, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            at.gravity = Gravity.TOP | Gravity.START;
            at.setTitle("AutoCam start");
            View v = new View(context);
            ((WindowManager) context.getSystemService(Context.WINDOW_SERVICE)).addView(v, at);
            point = v;
            return true;
        } catch (RuntimeException e) {
            AppLog.w(TAG, "No window for the start: " + e);
            return false;
        }
    }

    private void hidePoint() {
        View v = point;
        point = null;
        if (v != null) try { ((WindowManager) context.getSystemService(Context.WINDOW_SERVICE)).removeViewImmediate(v); } catch (RuntimeException ignored) { }
    }
}
