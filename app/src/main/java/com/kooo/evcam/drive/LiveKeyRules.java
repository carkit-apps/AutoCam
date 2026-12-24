package com.kooo.evcam.drive;

/**
 * AutoCam 1.1.0: what a press of the steering-wheel custom key does (setting "Open Live cameras with the custom key").
 * The car's own 360 view refuses to show above about 30 km/h; from there on AutoCam's large camera view takes over.
 * Pure rules, no Android, so they can be tested at the desk. Whatever the settings: in R and while the car's 360 view
 * is in front nothing is opened, closed or moved.
 */
public final class LiveKeyRules {
    private LiveKeyRules() {}

    public enum Action { OPEN, CLOSE, NOTHING }

    /** The car's 360 view closes at about this speed: the default of "Only above". */
    public static final int DEFAULT_MIN_KMH = 30;
    /** The speeds the slider offers; 0 = at any speed. */
    public static final int[] MIN_KMH = {0, 10, 20, 30, 40, 50, 60, 70, 80};

    /** The values of the custom key: 0 normal, 1 press, 2 release, 3 click, 4 long click. */
    public static final int KEY_PRESS = 1, KEY_CLICK = 3;

    /**
     * Turns the values of the key into presses: one per push of the key, whether the car tells a press, a click or both.
     * What the car sends in the first moments of a new link is the state it was in, not a press.
     */
    public static final class Presses {
        static final long SETTLE_MS = 1500, SAME_PUSH_MS = 1500;
        private long linkAt, pressAt = Long.MIN_VALUE / 2;
        private int last = -1;

        public void onLink(long now) { linkAt = now; last = -1; }

        /** @param now when the value arrived, not when it was looked at: opening or closing the cameras takes a while */
        public boolean onValue(int value, long now) {
            int was = last;
            last = value;
            if (value == was || (was == -1 && now - linkAt < SETTLE_MS)) return false;
            if (value == KEY_PRESS) { pressAt = now; return true; }
            return value == KEY_CLICK && was != KEY_PRESS && now - pressAt > SAME_PUSH_MS;      // a click without a press before it
        }
    }

    /**
     * @param onScreen   Live cameras is on the screen now, as the driver sees it (never a remembered flag)
     * @param gear       the gear now (DriveSignalSource.GEAR_*), 0 or less when not known: then nothing happens
     * @param view360    the car's 360 view is in front
     * @param speedKmh   the speed now, NaN when the car has not reported it
     * @param minKmh     the setting "Only above", 0 = at any speed
     */
    public static Action onKey(boolean onScreen, int gear, boolean view360, float speedKmh, int minKmh) {
        if (gear <= 0) return Action.NOTHING;           // not known: it could be R
        if (!mayTouchWindows(gear, view360)) return Action.NOTHING;
        if (onScreen) return Action.CLOSE;
        if (minKmh <= 0) return Action.OPEN;
        if (Float.isNaN(speedKmh)) return Action.NOTHING;
        return speedKmh >= minKmh ? Action.OPEN : Action.NOTHING;
    }

    /** Windows are left alone in R and while the 360 view is in front, whatever asked for it. */
    public static boolean mayTouchWindows(int gear, boolean view360) {
        return gear != DriveSignalSource.GEAR_REVERSE && !view360;
    }

    /** The large view closes by itself for the car's own reverse view. */
    public static boolean largeViewMustClose(int gear, boolean view360) {
        return !mayTouchWindows(gear, view360);
    }

    /** The setting is kept in m/s (as EVCam does); the screen speaks km/h, rounded to the slider's stops. */
    public static int toKmh(float metresPerSecond) {
        if (metresPerSecond <= 0) return 0;
        float kmh = metresPerSecond * 3.6f;
        int best = MIN_KMH[1];
        for (int stop : MIN_KMH) if (stop > 0 && Math.abs(stop - kmh) < Math.abs(best - kmh)) best = stop;
        return best;
    }

    public static float toMetresPerSecond(int kmh) { return kmh <= 0 ? 0f : kmh / 3.6f; }
}
