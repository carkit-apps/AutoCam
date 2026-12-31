package com.kooo.evcam.drive;

import android.os.SystemClock;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * AutoCam: the recorders' heartbeat. Each recorder calls {@link #frame} when it has written encoded data for a camera
 * (any thread, cheap), so the drive logic and the keep-awake can tell "really recording" (data written in the last few
 * seconds) from "a recording was asked for" (a start pending, a camera that never delivered).
 */
public final class RecorderPulse {
    private static final Map<String, Long> LAST = new ConcurrentHashMap<>();

    private RecorderPulse() {}

    /** Encoded data was written for this camera ("front", "back", "left", "right"). */
    public static void frame(String cameraKey) {
        if (cameraKey == null) cameraKey = "?";
        Long before = LAST.put(cameraKey, SystemClock.elapsedRealtime());
        if (before == null) {
            // once per camera and recording: shows on the car how long a start took (gear change -> first data)
            com.kooo.evcam.AppLog.d("RecorderPulse", "first data written: " + cameraKey);
        }
    }

    /** elapsedRealtime of the newest data written by any camera, 0 if none since {@link #reset}. */
    public static long lastFrameAt() {
        long max = 0;
        for (Long v : LAST.values()) if (v != null && v > max) max = v;
        return max;
    }

    /** Whether any camera wrote data in the last {@code withinMs}. */
    public static boolean writingWithin(long withinMs) {
        long last = lastFrameAt();
        return last != 0 && SystemClock.elapsedRealtime() - last <= withinMs;
    }

    /** How many cameras wrote data in the last {@code withinMs}. */
    public static int camerasWritingWithin(long withinMs) {
        long now = SystemClock.elapsedRealtime();
        int n = 0;
        for (Long v : LAST.values()) if (v != null && now - v <= withinMs) n++;
        return n;
    }

    /** Whether this camera wrote data in the last {@code withinMs}. */
    public static boolean cameraWritingWithin(String cameraKey, long withinMs) {
        Long v = LAST.get(cameraKey);
        return v != null && SystemClock.elapsedRealtime() - v <= withinMs;
    }

    /** A recording stopped: forget the old heartbeats. */
    public static void reset() {
        LAST.clear();
    }
}
