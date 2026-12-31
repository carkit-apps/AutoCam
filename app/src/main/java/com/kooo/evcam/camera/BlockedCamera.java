package com.kooo.evcam.camera;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.hardware.camera2.CameraManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import androidx.annotation.NonNull;

import com.kooo.evcam.AppLog;
import com.kooo.evcam.MainActivity;
import com.kooo.evcam.drive.DriveRecordingManager;
import com.kooo.evcam.drive.ThisCar;
import com.kooo.evcam.setup.CameraService;
import com.kooo.evcam.side.SideCameras;

import java.util.Locale;

/**
 * AutoCam 1.3.0: a camera the car's own software holds. It can happen when the 360 view program stops while the head unit
 * starts: the car's camera service, which starts at the same moment, is then given a video channel that the 360 view
 * program takes back a moment later. From then on every app is refused that one camera ("device error" when opening it),
 * until the head unit starts again or the camera service does.
 *
 * What AutoCam does about it, on an EX5 only:
 * - It recognises it: the same camera refused REFUSALS times in a row while another one is open.
 * - It leaves that camera alone from then on. Asking again every few seconds never helped, and could catch the channel in
 *   a moment when the car's own 360 view needs it.
 * - It says which camera it is and what helps.
 * - Once per start of the head unit, in Park, with nothing recording and no camera window open, it closes its own cameras
 *   and starts the car's camera service again, through the car's own ADB if that is open (setup.CameraService). Never
 *   while driving. Without ADB nothing is tried, and the words say to restart the head unit.
 */
public final class BlockedCamera {
    private static final String TAG = "BlockedCamera";
    static final int REFUSALS = 3;
    private static final long LOOK_EVERY_MS = 5_000, CLOSE_MS = 1_500, BACK_MS = 6_000;
    /** For the emulator tests only: "settings put global autocam_emulator_refuses left" makes that camera refuse. */
    private static final String EMULATOR_SETTING = "autocam_emulator_refuses";

    @SuppressLint("StaticFieldLeak")      // the application, not a screen
    private static BlockedCamera instance;

    public static synchronized BlockedCamera get(Context c) {
        if (instance == null) instance = new BlockedCamera(c.getApplicationContext());
        return instance;
    }

    private enum Way { WAITING, FREEING, CANT }

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile String position, id;      // the camera that is held, null = none
    private volatile Way way = Way.WAITING;
    private boolean triedInThisPark;
    private CameraManager.AvailabilityCallback watch;

    private BlockedCamera(Context c) { context = c; }

    /** Which refusals mean this fault. No Android in here: tried at the desk. */
    static boolean means(boolean ex5, int refusedInARow, int otherCamerasOpen) { return ex5 && refusedInARow >= REFUSALS && otherCamerasOpen >= 1; }

    /** When the camera service may be started again. */
    static boolean may(boolean park, boolean recordingOrAboutTo, boolean cameraWindow, boolean doneSinceStart, boolean triedInThisPark) {
        return park && !recordingOrAboutTo && !cameraWindow && !doneSinceStart && !triedInThisPark;
    }

    // ==================== from the cameras (any thread) ====================

    /** A camera was refused when it was opened, for the nth time in a row. True: it is held by the car, don't ask again. */
    boolean refused(String position, String id, int times) {
        if (isBlocked(position)) return true;
        MultiCameraManager m = CameraManagerHolder.getInstance().getCameraManager();
        // AutoCam 1.5.1: first of all, are these the right four?
        if (times >= REFUSALS && m != null && m.getConnectedCameraCount() > 0 && CameraLayout.get(context).refusedMoves(id)) return true;
        if (this.position != null || m == null || !means(ThisCar.isEx5(context), times, m.getConnectedCameraCount())) return false;
        this.id = id;
        this.position = position;
        way = Way.WAITING;
        AppLog.w(TAG, "The " + name() + " camera (" + id + ") was refused " + times + " times while others are open: held by the car's own software. Cameras listed: " + listed() + ". Left alone from now on.");
        main.post(() -> {
            watchService();
            main.removeCallbacks(look);
            main.post(look);
        });
        return true;
    }

    public boolean isBlocked(String position) { return position != null && position.equals(this.position); }

    static boolean refusesInTest(Context c, String position) {
        return ThisCar.isEmulator(Build.HARDWARE) && position != null && position.equals(Settings.Global.getString(c.getContentResolver(), EMULATOR_SETTING));
    }

    // ==================== for the screen ====================

    /** One sentence for Live cameras, or null. */
    public String words() {
        if (position == null) return null;
        if (way == Way.FREEING) return "Getting the " + name() + " camera back…";
        return "No " + name() + " camera: the car's own software is holding it. "
                + (way == Way.CANT ? "Restart the head unit to get it back." : "AutoCam tries to get it back in Park. Restarting the head unit always helps.");
    }

    private String name() { return "back".equals(position) ? "rear" : String.valueOf(position).toLowerCase(Locale.ROOT); }

    // ==================== getting it back (main thread) ====================

    private final Runnable look = new Runnable() {
        @Override public void run() {
            if (position == null) return;
            main.postDelayed(this, LOOK_EVERY_MS);
            if (way == Way.FREEING) return;
            DriveRecordingManager d = DriveRecordingManager.peek();
            boolean park = d != null && d.isInPark();
            if (!park) triedInThisPark = false;
            if (!may(park, busy(d), SideCameras.showing(), doneSinceStart(), triedInThisPark)) {
                if (doneSinceStart()) way = Way.CANT;
                return;
            }
            triedInThisPark = true;
            free();
        }
    };

    static boolean busy() {
        DriveRecordingManager d = DriveRecordingManager.peek();
        MultiCameraManager m = CameraManagerHolder.getInstance().getCameraManager();
        return d != null ? busy(d) : m != null && m.isRecording();
    }

    private static boolean busy(DriveRecordingManager d) {
        MultiCameraManager m = CameraManagerHolder.getInstance().getCameraManager();
        MainActivity a = MainActivity.getInstance();
        return com.kooo.evcam.drive.ScreenlessRecorder.active() || d.isRecordingWanted() || d.isStopPending() || m != null && m.isRecording() || a != null && (a.isRecordingNow() || a.isDriveStartPendingNow());
    }

    private void free() {
        way = Way.FREEING;
        new Thread(() -> {
            try (CameraService s = CameraService.reach(context)) {
                if (s == null) { main.post(() -> { way = Way.CANT; }); return; }
                // only now, with a way to do it, our own cameras are closed: the live pictures stop for a few seconds
                main.post(() -> { MultiCameraManager m = CameraManagerHolder.getInstance().getCameraManager(); if (m != null) m.closeAllCameras(); });
                Thread.sleep(CLOSE_MS);
                DriveRecordingManager d = DriveRecordingManager.peek();
                if (d == null || !d.isInPark() || busy(d)) {
                    AppLog.i(TAG, "Not now after all: the car is leaving Park or something records");
                    main.post(() -> { way = Way.WAITING; reopen(); });
                    return;
                }
                context.getSharedPreferences("camera_service", Context.MODE_PRIVATE).edit().putInt("restarted_in_boot", bootCount()).commit();
                boolean ok = s.restart();
                Thread.sleep(BACK_MS);
                AppLog.i(TAG, "The car's camera service " + (ok ? "started again" : "did not start again") + ". Cameras listed: " + listed());
                main.post(() -> {
                    if (ok) forget("the camera service started again");
                    else way = Way.CANT;
                    reopen();
                });
            } catch (Exception e) {
                AppLog.w(TAG, "Getting the camera back failed: " + e);
                main.post(() -> { way = Way.CANT; reopen(); });
            }
        }, "AutoCamCameraService").start();
    }

    /** The cameras come back only if somebody looks at them or something needs them. */
    void reopen() {
        MainActivity a = MainActivity.getInstance();
        DriveRecordingManager d = DriveRecordingManager.peek();
        if (a != null) a.onPageShown();
        MultiCameraManager m = CameraManagerHolder.getInstance().getCameraManager();
        if (m != null && d != null && (d.isRecordingWanted() || d.keepCamerasOpen())) m.openAllCameras();
    }

    /** Other cameras are used now: what was held is none of them, or shows itself again. */
    void remade() { main.post(() -> { if (way != Way.FREEING) forget("other cameras are used now"); }); }

    private void forget(String why) {
        if (position == null) return;
        AppLog.i(TAG, "The " + name() + " camera is no longer left alone: " + why);
        position = id = null;
        way = Way.WAITING;
        main.removeCallbacks(look);
        if (watch != null) try { manager().unregisterAvailabilityCallback(watch); } catch (RuntimeException ignored) { }
        watch = null;
    }

    /** Somebody else started the camera service again: this camera goes and comes back, though AutoCam never opened it. */
    private void watchService() {
        if (watch != null || position == null) return;
        watch = new CameraManager.AvailabilityCallback() {
            private boolean gone;
            @Override public void onCameraUnavailable(@NonNull String i) { if (i.equals(id)) gone = true; }
            @Override public void onCameraAvailable(@NonNull String i) {
                if (!i.equals(id) || !gone || way == Way.FREEING) return;
                forget("it went and came back");
                reopen();
            }
        };
        try { manager().registerAvailabilityCallback(watch, main); } catch (RuntimeException e) { watch = null; }
    }

    private CameraManager manager() { return (CameraManager) context.getSystemService(Context.CAMERA_SERVICE); }

    private String listed() { try { return String.valueOf(manager().getCameraIdList().length); } catch (Exception | AssertionError e) { return "?"; } }

    private int bootCount() { try { return Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, -1); } catch (RuntimeException e) { return -1; } }

    private boolean doneSinceStart() {
        SharedPreferences p = context.getSharedPreferences("camera_service", Context.MODE_PRIVATE);
        return p.contains("restarted_in_boot") && p.getInt("restarted_in_boot", -2) == bootCount();
    }
}
