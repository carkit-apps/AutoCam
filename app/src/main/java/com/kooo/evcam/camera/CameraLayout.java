package com.kooo.evcam.camera;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Size;

import androidx.annotation.NonNull;

import com.kooo.evcam.AppConfig;
import com.kooo.evcam.AppLog;
import com.kooo.evcam.drive.ThisCar;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * AutoCam 1.5.1: which of the cameras Android lists is the front, rear, left and right one.
 *
 * The numbers are not fixed. The head unit has one video channel per picture: four for apps (18, 19, 20, 21: right, rear,
 * front, left) and four for the car's own 360 view (6, 7, 8, 16). When the head unit starts, the camera service lists
 * every channel nobody holds, sorted as text. Usually the 360 view already has its four, and the apps' four are numbers
 * 0 to 3. If the 360 view program is late, or crashed at that moment, its channels are listed too: 16, 18, 19, 20, 21, 6,
 * 7, 8. Then the apps' four are numbers 1 to 4; number 0 belongs to the 360 view, which takes it back: a black picture,
 * and the other three under the wrong names. Measured in a car: with eight cameras listed, 1, 2 and 3 were 18, 19 and 20.
 *
 * So the four are a block of neighbours, and what has to be found is where it starts. Somebody whose car is different
 * chooses by hand (page "Which camera is which"). That choice counts for as long as the car lists as many cameras as then.
 */
public final class CameraLayout {
    private static final String TAG = "CameraLayout";
    public static final String[] POSITIONS = {"front", "back", "left", "right"};
    /** Where front, rear, left and right are in the block of four. */
    private static final int[] PLACE = {2, 1, 3, 0};
    private static final long SETTLE_MS = 2_000, BUSY_MS = 5_000, REOPEN_MS = 600;
    /** For the emulator tests only: "settings put global autocam_emulator_lists 8" pretends a list of that many cameras, "5:0" one whose four start at number 0. */
    private static final String EMULATOR_SETTING = "autocam_emulator_lists";

    @SuppressLint("StaticFieldLeak")      // the application, not a screen
    private static CameraLayout instance;

    public static synchronized CameraLayout get(Context c) {
        if (instance == null) instance = new CameraLayout(c.getApplicationContext());
        return instance;
    }

    private final Context context;
    private final SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Set<String> refused = new HashSet<>();     // guarded by this
    private String known = "", logged = "";                  // the list as it was last seen; what was last logged
    private String[] alike = {};

    private CameraLayout(Context c) {
        context = c;
        prefs = c.getSharedPreferences("camera_layout", Context.MODE_PRIVATE);
        main.post(this::watch);
    }

    // ==================== the rules (no Android in here: tried at the desk) ====================

    /** Where the block of four can start, the likeliest first. */
    static int[] starts(int listed) {
        if (listed < 4) return new int[0];
        if (listed == 4) return new int[]{0};
        if (listed == 8) return new int[]{1};       // all eight channels: known for certain
        int[] s = new int[listed - 3];
        s[0] = 1;                                   // the 360 view opens 16 last, so that one is the likeliest to be free
        for (int i = 2; i < s.length; i++) s[i] = i;
        return s;                                   // 1, 0, 2, 3...
    }

    /** The numbers of front, rear, left and right; null = fewer than four cameras. */
    static String[] automatic(String[] ids, Set<String> refused) {
        int[] starts = starts(ids.length);
        if (starts.length == 0) return null;
        for (int s : starts) {
            boolean good = true;
            for (int i = 0; i < 4; i++) good &= !refused.contains(ids[s + i]);
            if (good) return block(ids, s);
        }
        return block(ids, starts[0]);
    }

    private static String[] block(String[] ids, int start) {
        String[] r = new String[4];
        for (int i = 0; i < 4; i++) r[i] = ids[start + PLACE[i]];
        return r;
    }

    /**
     * Whether a refused camera means that the block starts elsewhere. Only at an end of the block: a refused one in the
     * middle is one of the four that is held, and moving would give the other three wrong names.
     */
    static boolean moves(String[] ids, Set<String> refused, String id) {
        String[] now = automatic(ids, refused);
        if (now == null || !(id.equals(now[3]) || id.equals(now[2]))) return false;       // right is the first of the block, left the last
        Set<String> more = new HashSet<>(refused);
        more.add(id);
        return !Arrays.equals(now, automatic(ids, more));
    }

    /** The largest group with the same picture sizes, if it has four or more: a cabin camera is left out. */
    static String[] sameKind(String[] ids, String[] sizes) {
        Map<String, List<String>> groups = new LinkedHashMap<>();
        for (int i = 0; i < ids.length; i++) groups.computeIfAbsent(sizes[i], k -> new ArrayList<>()).add(ids[i]);
        List<String> best = new ArrayList<>();
        for (List<String> g : groups.values()) if (g.size() > best.size()) best = g;
        return best.size() >= 4 ? best.toArray(new String[0]) : ids;
    }

    /** A choice by hand: the position gets this camera, and whoever had it gets the other one. */
    static String[] swapped(String[] now, int position, String id) {
        String[] r = now.clone();
        for (int i = 0; i < r.length; i++) if (r[i].equals(id)) r[i] = now[position];
        r[position] = id;
        return r;
    }

    /** What was saved, if it is four different cameras of this list. */
    static String[] saved(String text, String[] ids) {
        if (text == null) return null;
        String[] r = text.split(",");
        List<String> all = Arrays.asList(ids);
        return r.length == 4 && new HashSet<>(Arrays.asList(r)).size() == 4 && all.containsAll(Arrays.asList(r)) ? r : null;
    }

    // ==================== asked by the others ====================

    /** The numbers Android lists. */
    public static String[] list(Context c) throws CameraAccessException {
        int pretend = pretended(c);
        if (pretend > 0) {
            String[] r = new String[pretend];
            for (int i = 0; i < pretend; i++) r[i] = String.valueOf(i);
            return r;
        }
        return ((CameraManager) c.getSystemService(Context.CAMERA_SERVICE)).getCameraIdList();
    }

    /** The numbers of front, rear, left and right now; null = this car has fewer than four cameras. */
    public synchronized String[] now() {
        if (new AppConfig(context).getCameraCount() < 4) return null;
        String[] ids = look();
        if (ids == null || ids.length < 4) return null;
        String[] hand = saved(prefs.getString(key(ids), null), ids);
        String[] r = hand != null ? hand : automatic(alike, refused);
        String t = "Cameras listed: " + ids.length + " (" + String.join(" ", ids) + "), used: front " + r[0] + ", rear " + r[1] + ", left " + r[2] + ", right " + r[3]
                + (hand != null ? ", chosen by hand" : ", found by itself") + (refused.isEmpty() ? "" : ", refused: " + refused);
        if (!t.equals(logged)) AppLog.i(TAG, t);
        logged = t;
        return r;
    }

    /** All that can be chosen, or an empty list. */
    public synchronized String[] all() { String[] ids = look(); return ids == null ? new String[0] : ids.clone(); }

    public synchronized boolean byHand() { String[] ids = look(); return ids != null && saved(prefs.getString(key(ids), null), ids) != null; }

    /** The position gets this camera. False: something records, it comes afterwards. */
    public boolean choose(int position, String id) {
        synchronized (this) {
            String[] ids = look(), now = now();
            if (ids == null || now == null) return true;
            prefs.edit().putString(key(ids), String.join(",", swapped(now, position, id))).apply();
        }
        return follow();
    }

    /** Every choice by hand is forgotten. */
    public boolean automaticAgain() {
        synchronized (this) { prefs.edit().clear().apply(); refused.clear(); }
        return follow();
    }

    /** From BlockedCamera: this camera was refused again and again while others are open. True: another block is tried. */
    boolean refusedMoves(String id) {
        synchronized (this) {
            String[] ids = look();
            if (ids == null || byHand() || !moves(alike, refused, id)) return false;
            refused.add(id);
        }
        AppLog.w(TAG, "Camera " + id + " is refused: the four cameras are looked for elsewhere in the list");
        main.post(this::follow);
        return true;
    }

    // ==================== the list ====================

    private static String key(String[] ids) { return "of_" + ids.length; }

    /** Reads the list; a new one starts from nothing. */
    private String[] look() {
        String[] ids;
        try { ids = list(context); } catch (Exception | AssertionError e) { AppLog.w(TAG, "The cameras could not be listed: " + e); return null; }
        String t = String.join(" ", ids);
        if (!t.equals(known)) {
            known = t;
            refused.clear();
            alike = ids;
            if (ids.length > 4 && pretended(context) == 0) {
                String[] sizes = new String[ids.length];
                for (int i = 0; i < ids.length; i++) sizes[i] = sizes(ids[i]);
                alike = sameKind(ids, sizes);
            }
        }
        return ids;
    }

    private String sizes(String id) {
        try {
            StreamConfigurationMap m = manager().getCameraCharacteristics(id).get(android.hardware.camera2.CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            Size[] s = m == null ? null : m.getOutputSizes(SurfaceTexture.class);
            return Arrays.toString(s);
        } catch (Exception | AssertionError e) { return "?"; }
    }

    private CameraManager manager() { return (CameraManager) context.getSystemService(Context.CAMERA_SERVICE); }

    /** The camera service started again, or was late: the list changes while AutoCam runs. */
    private void watch() {
        try {
            manager().registerAvailabilityCallback(new CameraManager.AvailabilityCallback() {
                @Override public void onCameraAvailable(@NonNull String id) { changed(); }
                @Override public void onCameraUnavailable(@NonNull String id) { changed(); }
            }, main);
        } catch (RuntimeException | AssertionError e) { AppLog.w(TAG, "The list of cameras is not watched: " + e); }
    }

    private final Runnable following = this::follow;

    private void changed() { main.removeCallbacks(following); main.postDelayed(following, SETTLE_MS); }

    /** Main thread: the cameras are made anew if others are to be used. False: not now, something needs them; it is done afterwards. */
    boolean follow() {
        main.removeCallbacks(following);
        MultiCameraManager m = CameraManagerHolder.getInstance().getCameraManager();
        if (m == null || !m.usesOthers(now())) return true;
        if (BlockedCamera.busy() || com.kooo.evcam.side.SideCameras.showing() || !m.remake(true)) { main.postDelayed(following, BUSY_MS); return false; }
        main.postDelayed(() -> BlockedCamera.get(context).reopen(), REOPEN_MS);
        return true;
    }

    // ==================== the emulator ====================

    private static String[] pretend(Context c) {
        String s = ThisCar.isEmulator(Build.HARDWARE) ? Settings.Global.getString(c.getContentResolver(), EMULATOR_SETTING) : null;
        return s == null || s.isEmpty() ? null : s.split(":");
    }

    private static int pretended(Context c) { String[] p = pretend(c); return p == null ? 0 : Integer.parseInt(p[0]); }

    /** Where in the pretended block of four this one is; outside of 0 to 3 it is none of them. */
    private static int place(Context c, String id) {
        String[] p = pretend(c);
        return Integer.parseInt(id) - (p.length > 1 ? Integer.parseInt(p[1]) : Integer.parseInt(p[0]) > 4 ? 1 : 0);
    }

    /** The emulator's own camera behind a pretended one: it has two, right and rear. */
    static String real(Context c, String id) { return pretended(c) == 0 ? id : place(c, id) == 1 ? "1" : "0"; }

    /** 0 = open it, 1 = refuse it as a channel of the 360 view, 2 = one of the four, but the emulator has no picture for it. */
    static int pretends(Context c, String id) {
        if (pretended(c) == 0) return 0;
        int i = place(c, id);
        return i < 0 || i > 3 ? 1 : i > 1 ? 2 : 0;
    }
}
