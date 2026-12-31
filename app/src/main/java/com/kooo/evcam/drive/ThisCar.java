package com.kooo.evcam.drive;

import android.content.Context;
import android.hardware.camera2.CameraManager;
import android.os.Build;
import android.provider.Settings;

import com.kooo.evcam.AppLog;

import java.util.Locale;

/**
 * AutoCam 1.2.3: whether this is the car AutoCam was made for, a Geely EX5 (project name E245).
 *
 * Everything AutoCam writes to a car (the request to stay awake, the headlamp switch, the power-off) uses numbers that
 * were read from and tried on an EX5 only. In another car the same numbers can mean anything, so there nothing is ever
 * written: DriveSignalSource and DriveRecordingManager both ask here. Values that are only read (the gear, the turn
 * signal, the doors) are used wherever a car sends them.
 */
public final class ThisCar {
    private static final String TAG = "ThisCar";
    /** For the emulator tests only: "settings put global autocam_emulator_is_ex5 1" makes an emulator count as an EX5. */
    private static final String EMULATOR_SETTING = "autocam_emulator_is_ex5";

    private static volatile Boolean ex5;
    private static volatile int cameras = -1;

    private ThisCar() {}

    public static boolean isEx5(Context c) {
        Boolean known = ex5;
        if (known != null) return known;
        boolean yes = isEx5(Build.DEVICE, Build.PRODUCT);
        if (!yes && isEmulator(Build.HARDWARE)) {
            try {
                yes = Settings.Global.getInt(c.getContentResolver(), EMULATOR_SETTING, 0) == 1;
            } catch (RuntimeException ignored) { }
        }
        AppLog.i(TAG, yes ? "This is a Geely EX5" : "Not a Geely EX5 (" + Build.MANUFACTURER + " " + Build.MODEL + ", " + Build.DEVICE + "): nothing is ever written to the car");
        ex5 = yes;
        return yes;
    }

    /** By the head unit's own names, for example "antora1000_e245_plus". The model name alone is not
     *  enough: other cars are sold as "EX5" too. */
    static boolean isEx5(String device, String product) {
        return has(device) || has(product);
    }

    public static boolean isEmulator(String hardware) {
        return "ranchu".equals(hardware) || "goldfish".equals(hardware);
    }

    private static boolean has(String s) { return s != null && s.toLowerCase(Locale.ROOT).contains("e245"); }

    /**
     * How many of its four pictures AutoCam can fill: the EX5 always has four cameras; elsewhere it is what Android
     * lists (0, 1, 2 or 4). None is asked again each time: cameras can appear a moment after the start.
     */
    public static int cameras(Context c) {
        if (isEx5(c)) return 4;
        if (cameras > 0) return cameras;
        int n = 0;
        try {
            CameraManager m = (CameraManager) c.getSystemService(Context.CAMERA_SERVICE);
            if (m != null) n = usable(com.kooo.evcam.camera.CameraLayout.list(c).length);
        } catch (Exception | AssertionError e) {
            AppLog.w(TAG, "The cameras could not be listed: " + e.getMessage());
        }
        if (n != cameras) AppLog.i(TAG, "Cameras used here: " + n);
        cameras = n;
        return n;
    }

    /** 4 or more: front, rear, left, right. 2 or 3: front and rear. 1: front. */
    static int usable(int listed) { return listed >= 4 ? 4 : listed >= 2 ? 2 : Math.max(0, listed); }
}
