package com.kooo.evcam.setup;

import android.content.Context;

import com.kooo.evcam.AppLog;

import java.io.Closeable;
import java.io.IOException;

/**
 * AutoCam 1.3.0: starts the EX5's camera service again through the car's own ADB, for a camera that the car's own software
 * holds (camera.BlockedCamera says when). Two fixed commands, only on this device. It never opens ADB.
 */
public final class CameraService implements Closeable {
    private static final String TAG = "CameraService";
    static final String NAME = "vendor.camera-provider-2-4";
    static final String PID = "ps -A -o PID,NAME | grep -i camera.provider | grep -v grep";
    /** Only root may. The car's ADB is root by itself; elsewhere (the emulator) "su" is tried. */
    static final String RESTART = "if [ \"$(id -u)\" = 0 ]; then setprop ctl.restart " + NAME + "; else su 0 setprop ctl.restart " + NAME + "; fi";

    private final CarAdb adb;

    private CameraService(CarAdb adb) { this.adb = adb; }

    /** null: no ADB that would do it. */
    public static CameraService reach(Context c) {
        for (String[] at : AllowAll.places(c)) {
            try {
                return new CameraService(new CarAdb(at[0], Integer.parseInt(at[1]), 5000));
            } catch (CarAdb.WantsKey e) {
                AppLog.i(TAG, "The car's ADB on port " + at[1] + " only answers computers it knows");
            } catch (IOException | RuntimeException e) {
                AppLog.i(TAG, "The car's ADB on port " + at[1] + " is closed");
            }
        }
        return null;
    }

    /** True if the service really is another process afterwards. */
    public boolean restart() throws IOException {
        String before = adb.shell(PID, 5_000);
        String said = adb.shell(RESTART + " 2>&1", 10_000);
        String after = before;
        for (int i = 0; i < 20 && (after.equals(before) || after.isEmpty()); i++) after = adb.shell("sleep 0.5; " + PID, 10_000);
        AppLog.i(TAG, "Camera service: process " + before + ", now " + after + (said.isEmpty() ? "" : " (" + said + ")"));
        return !after.isEmpty() && !after.equals(before);
    }

    @Override public void close() { adb.close(); }
}
