package com.kooo.evcam.side;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Point;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.WindowManager;
import android.widget.Toast;

import com.kooo.evcam.AppLog;
import com.kooo.evcam.CameraForegroundService;
import com.kooo.evcam.WakeUpHelper;
import com.kooo.evcam.camera.CameraManagerHolder;
import com.kooo.evcam.camera.MultiCameraManager;
import com.kooo.evcam.drive.DriveRecordingManager;
import com.kooo.evcam.drive.DriveSignalSource;
import com.kooo.evcam.drive.ForegroundApp;

/**
 * AutoCam 1.1.0: shows the side cameras in windows when the driver indicates (page "Side cameras"). Replaces EVCam's
 * blind-spot service with its many modes; what to show is decided in {@link SideRules}. The car's values come from
 * DriveRecordingManager, over the link it already has. While nothing is shown nothing runs here.
 */
public final class SideCameras {
    private static final String TAG = "SideCameras";
    private static final long CHECK_MS = 400;
    public static final long TRY_MS = 8_000;

    @SuppressLint("StaticFieldLeak")   // the application's context
    private static SideCameras instance;
    private static volatile boolean appInFront;

    private final Context context;
    private final SideSettings settings;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final SideRules.Now now = new SideRules.Now();
    private SideWindow left, right;
    private int hiddenByHand;        // closed with the cross: until the signal is off again
    private boolean noPermissionLogged;

    public static synchronized SideCameras get(Context c) {
        if (instance == null) instance = new SideCameras(c.getApplicationContext());
        return instance;
    }

    private static final java.util.concurrent.ExecutorService LOOK = java.util.concurrent.Executors.newSingleThreadExecutor(r -> new Thread(r, "SideCameras-look"));
    private boolean looking;
    private final CarView carView;
    private boolean beside;          // the left window went next to the car's own view: it stays there until it closes

    private SideCameras(Context c) { context = c; settings = new SideSettings(c); carView = new CarView(c, this::update); main.post(this::update); }

    /** One of the windows is on the screen: the cameras stay open. */
    public static boolean showing() {
        SideCameras s = instance;
        return s != null && (s.left != null || s.right != null);
    }

    /** AutoCam's own screen came to the front or left it. */
    public static void appInFront(boolean yes) {
        appInFront = yes;
        SideCameras s = instance;
        if (s != null) s.main.post(s::update);
    }

    // ==================== from the car (main thread) ====================

    public void onTurn(int value) {
        int before = now.turn;
        SideRules.onTurn(now, value, clock());
        if (before != now.turn && settings.on()) update();
    }

    public void onDoors(boolean leftOpen, boolean rightOpen) {
        if (now.leftDoor == leftOpen && now.rightDoor == rightOpen) return;
        SideRules.onDoors(now, leftOpen, rightOpen, clock());
        if (settings.on()) update();
    }

    public void onLinkLost() { SideRules.onLinkLost(now, clock()); update(); }

    // ==================== from the app ====================

    public void settingsChanged() {
        hiddenByHand = 0;
        main.post(() -> {
            if (left != null) left.look(settings);
            if (right != null) right.look(settings);
            update();
        });
    }

    /** "Try it": the windows for a few seconds, also over AutoCam itself. */
    public void tryNow(int sides, long ms) {
        now.trySides = sides;
        now.tryUntil = clock() + ms;
        hiddenByHand = 0;
        update();
    }

    public void endTry() { if (now.tryUntil != 0) { now.tryUntil = 0; update(); } }

    public boolean trying() { return now.tryUntil > clock(); }

    /** In R or over the car's own camera view nothing is shown, not even by "Try it". */
    public boolean blockedNow() { look(); return now.inReverse || now.view360 || now.carView == CarView.FULL; }

    // ==================== the windows ====================

    private static long clock() { return SystemClock.elapsedRealtime(); }

    private final Runnable tick = this::update;

    private void look() {
        DriveRecordingManager m = DriveRecordingManager.peek();
        int gear = m == null ? -1 : m.gearNow();
        now.inPark = gear == DriveSignalSource.GEAR_PARK;
        now.inReverse = gear == DriveSignalSource.GEAR_REVERSE;
        now.appInFront = appInFront;
        // 1.4.0: Android's list of what was in front takes long to read, and this comes twice a second on the thread that
        // also puts the pictures on the screen: the car's own word if there is one, else with a window open on another thread
        if (carView.tells()) now.view360 = false;
        else if (!showing()) now.view360 = ForegroundApp.isInFront(context, DriveRecordingManager.AVM_PACKAGE);
        else if (!looking) {
            looking = true;
            LOOK.execute(() -> {
                boolean front = ForegroundApp.isInFront(context, DriveRecordingManager.AVM_PACKAGE);
                main.post(() -> { looking = false; now.view360 = front; });
            });
        }
        now.carView = carView.state();
        float speed = m == null ? Float.NaN : m.speedNow();
        now.carViewExpected = carView.tells() && !settings.carViewOwed() && !(speed > SideRules.CAR_VIEW_MAX_SPEED);
    }

    /**
     * 1.5.0: the car's own view when indicating is off in the car only while AutoCam's window takes its place: the side
     * cameras on, allowed over other apps, and the driver's wish. Otherwise it is switched on again. Said once per change.
     */
    private void settleCarView(boolean on) {
        boolean off = on && settings.carViewOff() && WakeUpHelper.hasOverlayPermission(context), owed = settings.carViewOwed();
        carView.listen(on || owed);
        if (off != owed && carView.tells() && carView.setTurnSignalView(!off)) {
            settings.setCarViewOwed(off);
            carView.listen(on || off);
        }
    }

    /** Something may ask for a window: without asking Android which app is in front (that costs more). */
    private boolean asked(SideRules.Settings s, long t) {
        if (now.tryUntil > t) return true;
        if (!s.on) return false;
        if (s.always) return true;
        long stay = Math.max(1, s.stayS) * 1000L;
        if (now.turn != SideRules.TURN_OFF || (now.turnOffAt != 0 && t - now.turnOffAt < stay)) return true;
        return s.doors && (now.leftDoor || now.rightDoor || (now.leftDoorAt != 0 && t - now.leftDoorAt < stay)
                || (now.rightDoorAt != 0 && t - now.rightDoorAt < stay));
    }

    private void update() {
        main.removeCallbacks(tick);
        long t = clock();
        SideRules.Settings s = settings.rules();
        settleCarView(s.on);
        int want = SideRules.NONE;
        if (asked(s, t)) {
            look();
            want = SideRules.want(s, now, t) & ~hiddenByHand;
            main.postDelayed(tick, CHECK_MS);     // only while something is asked for
        } else {
            hiddenByHand = 0;
        }
        if (want != SideRules.NONE && !WakeUpHelper.hasOverlayPermission(context)) {
            if (!noPermissionLogged) AppLog.w(TAG, "Not allowed over other apps: no side camera window");
            noPermissionLogged = true;
            want = SideRules.NONE;
        }
        boolean had = left != null || right != null;
        Point screen = screen();
        int[] l = where(SideRules.LEFT, screen), r = where(SideRules.RIGHT, screen);
        if (want == SideRules.NONE) beside = false;
        else if (carView.state() == CarView.HALF) beside = true;
        if (beside) {
            int[] l2 = SideRules.beside(l, (want & SideRules.RIGHT) != 0 ? r : null, screen.x, SideSettings.MIN_WIDTH);
            int[] r2 = SideRules.beside(r, (want & SideRules.LEFT) != 0 ? l2 : null, screen.x, SideSettings.MIN_WIDTH);
            if (l2 == null) want &= ~SideRules.LEFT; else l = l2;
            if (r2 == null) want &= ~SideRules.RIGHT; else r = r2;
        }
        left = apply(left, SideRules.LEFT, want, l);
        right = apply(right, SideRules.RIGHT, want, r);
        if (had && left == null && right == null) closeCamerasIfIdle();
    }

    private int[] where(int side, Point screen) {
        int[] p = settings.place(side, screen.x, screen.y);
        return new int[]{p[0], p[1], settings.width(), settings.height()};
    }

    private SideWindow apply(SideWindow w, int side, int want, int[] at) {
        boolean show = (want & side) != 0;
        if (show && w == null) {
            CameraForegroundService.start(context, "AutoCam", "Showing a side camera");
            SideWindow n = new SideWindow(context, settings, side, at, () -> closedByHand(side));
            if (!n.show()) return null;
            AppLog.d(TAG, (side == SideRules.LEFT ? "Left" : "Right") + " camera shown");
            return n;
        }
        if (!show && w != null) {
            w.close();
            AppLog.d(TAG, (side == SideRules.LEFT ? "Left" : "Right") + " camera closed");
            return null;
        }
        if (w != null) w.place(at);
        return w;
    }

    private void closedByHand(int side) {
        if (trying()) { endTry(); return; }
        if (settings.always()) {
            settings.setAlways(false);
            Toast.makeText(context, "Side cameras now only show when you indicate. You can change that in AutoCam, page \"Side cameras\".", Toast.LENGTH_LONG).show();
        }
        hiddenByHand |= side;
        update();
    }

    private Point screen() {
        Point p = new Point();
        ((WindowManager) context.getSystemService(Context.WINDOW_SERVICE)).getDefaultDisplay().getRealSize(p);
        return p;
    }

    /** The cameras are let go when nothing else needs them (recording, a start that is under way, the app itself). */
    private void closeCamerasIfIdle() {
        if (appInFront) return;
        MultiCameraManager m = CameraManagerHolder.getInstance().getCameraManager();
        if (m == null || m.isRecording()) return;
        DriveRecordingManager d = DriveRecordingManager.peek();
        if (d != null && (d.isRecordingWanted() || d.keepCamerasOpen())) return;
        if (com.kooo.evcam.drive.ScreenlessRecorder.active()) return;
        com.kooo.evcam.MainActivity a = com.kooo.evcam.MainActivity.getInstance();
        if (a != null && (a.isRecordingNow() || a.isDriveStartPendingNow())) return;
        AppLog.d(TAG, "Side cameras closed, nothing else needs the cameras: closed too");
        m.closeAllCameras();
    }
}
