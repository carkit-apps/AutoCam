package com.kooo.evcam.side;

/**
 * AutoCam 1.1.0: which side cameras are on the screen now. Pure rules, no Android (SideRulesTest).
 *
 * The turn signal: TURN_SIGNAL_STATE (0x11400408) from the car's vehicle service: 0 off, 1 right, 2 left. It follows
 * the lamp, so while indicating it goes 1, 0, 1, 0, ... about every 0.4 s (seen in the car's logs);
 * the hazard lights are not told as such. That is why a window stays for at least one second after each "off".
 */
public final class SideRules {
    private SideRules() {}

    public static final int NONE = 0, LEFT = 1, RIGHT = 2, BOTH = 3;
    public static final int TURN_OFF = 0, TURN_RIGHT = 1, TURN_LEFT = 2;

    /** How long a window stays after the signal goes off or the door closes. */
    public static final int[] STAY_S = {1, 2, 3, 4, 5, 6, 8, 10, 15, 20};
    public static final int DEFAULT_STAY_S = 3;

    /** 1.5.0: how long to wait for the car's own view (seen 165 ms after the signal), and the speed above which it never comes (it ends at about 30 km/h). */
    public static final long CAR_VIEW_COMES_MS = 400;
    public static final float CAR_VIEW_MAX_SPEED = 10f;      // m/s
    private static final long BLINK_GAP_MS = 1_500;

    public static final class Settings {
        public boolean on;             // the feature
        public boolean always;         // both sides, all the time
        public boolean both;           // both sides when one is asked for
        public boolean doors;          // also when a door opens in P
        public int stayS = DEFAULT_STAY_S;
        public boolean closedWithCar;  // 1.5.0: no window while the car shows its own view because of the turn signal
    }

    /** What the car and the screen say. Times are of one steady clock, 0 = never. */
    public static final class Now {
        public int turn = TURN_OFF;      // the last value
        public int turnSide = NONE;      // the side indicated last
        public long turnOffAt;           // when it went off
        public long turnOnAt;            // when the driver began to indicate this side (not each blink)
        public boolean carViewExpected;  // 1.5.0: the car tells when it shows its view, may do so at this speed, and AutoCam did not switch it off
        public boolean leftDoor, rightDoor;      // open now: rear left; front passenger or rear right
        public long leftDoorAt, rightDoorAt;     // when it closed
        public boolean inPark, inReverse;
        public boolean view360;          // the car's own camera view is in front
        public int carView;              // the same from that program itself: CarView.HIDDEN, FULL, or HALF = at the left, with the turn signal
        public boolean appInFront;       // AutoCam itself is in front: its own pictures are there
        public int trySides;             // "Try it"
        public long tryUntil;
    }

    public static int want(Settings s, Now n, long t) {
        // never over the car's own camera view and never in R, whatever asks for it
        if (n.inReverse || n.view360 || n.carView == CarView.FULL) return NONE;
        if (n.tryUntil > t) return n.trySides;
        if (!s.on || n.appInFront) return NONE;
        if (s.always) return BOTH;
        if (s.closedWithCar) {
            if (n.carView == CarView.HALF) return NONE;
            // the car's view comes up about 0.2 s after the first blink: wait for it, so that no window flashes up before it
            if (n.carViewExpected && n.turn != TURN_OFF && t - n.turnOnAt < CAR_VIEW_COMES_MS) return NONE;
        }
        int m = NONE;
        long stay = Math.max(1, s.stayS) * 1000L;
        if (n.turn != TURN_OFF || (n.turnOffAt != 0 && t - n.turnOffAt < stay)) m = n.turnSide;
        if (m == NONE && s.doors && n.inPark) {
            if (n.leftDoor || (n.leftDoorAt != 0 && t - n.leftDoorAt < stay)) m |= LEFT;
            if (n.rightDoor || (n.rightDoorAt != 0 && t - n.rightDoorAt < stay)) m |= RIGHT;
        }
        return m != NONE && s.both ? BOTH : m;
    }

    /** The side a value of the car's signal stands for. */
    public static int side(int turn) { return turn == TURN_LEFT ? LEFT : turn == TURN_RIGHT ? RIGHT : NONE; }

    /** One new value of the turn signal. */
    public static void onTurn(Now n, int value, long t) {
        int side = side(value);
        if (side == NONE) {
            if (n.turn != TURN_OFF) n.turnOffAt = t;
            n.turn = TURN_OFF;
        } else {
            if (n.turnSide != side || n.turnOnAt == 0 || (n.turn == TURN_OFF && t - n.turnOffAt > BLINK_GAP_MS)) n.turnOnAt = t;
            n.turn = value;
            n.turnSide = side;
        }
    }

    public static void onDoors(Now n, boolean leftOpen, boolean rightOpen, long t) {
        if (n.leftDoor && !leftOpen) n.leftDoorAt = t;
        if (n.rightDoor && !rightOpen) n.rightDoorAt = t;
        n.leftDoor = leftOpen;
        n.rightDoor = rightOpen;
    }

    /** The link to the car went: nothing is indicated any more as far as anybody can tell. */
    public static void onLinkLost(Now n, long t) {
        onTurn(n, TURN_OFF, t);
        onDoors(n, false, false, t);
    }

    /** Where the left and the right window sit without a choice of one's own: low, at the outer edges. */
    public static int[] defaultPlace(int side, int screenW, int screenH, int w, int h) {
        int gap = Math.round(screenW * 0.0125f), bottom = Math.round(screenH * 0.10f);
        return new int[]{side == LEFT ? gap : screenW - w - gap, screenH - h - bottom};
    }

    /**
     * 1.4.0: below about 30 km/h the car's own view comes up at the left when you indicate, always in the same place
     * (left, top, right, bottom). A window that would lie on it goes next to it, up to the other window (or null), and
     * gets smaller if it must. All as x, y, width, height; null = no room, not shown.
     */
    static final int[] CAR_VIEW = {80, 96, 808, 1392};
    private static final int BESIDE = 20;

    public static int[] beside(int[] at, int[] other, int screenW, int minWidth) {
        if (!meet(at, CAR_VIEW[0], CAR_VIEW[1], CAR_VIEW[2] - CAR_VIEW[0], CAR_VIEW[3] - CAR_VIEW[1])) return at;
        int x = CAR_VIEW[2] + BESIDE, end = screenW;
        if (other != null && other[0] > x && at[1] < other[1] + other[3] && other[1] < at[1] + at[3]) end = other[0] - BESIDE;
        int w = Math.min(at[2], end - x), h = w * 10 / 16;
        return w < minWidth ? null : new int[]{x, at[1] + at[3] - h, w, h};
    }

    private static boolean meet(int[] a, int x, int y, int w, int h) { return a[0] < x + w && x < a[0] + a[2] && a[1] < y + h && y < a[1] + a[3]; }

    public static int[] keepOnScreen(int x, int y, int screenW, int screenH, int w, int h) {
        return new int[]{Math.max(0, Math.min(x, screenW - w)), Math.max(0, Math.min(y, screenH - h))};
    }

    /** The one scale that just fills the window with the picture at that turn (no black corners). */
    public static float fill(float viewW, float viewH, float pictureW, float pictureH, float turnDeg) {
        double a = Math.toRadians(turnDeg);
        double cos = Math.abs(Math.cos(a)), sin = Math.abs(Math.sin(a));
        double needW = viewW * cos + viewH * sin, needH = viewW * sin + viewH * cos;
        return (float) Math.max(needW / pictureW, needH / pictureH);
    }
}
