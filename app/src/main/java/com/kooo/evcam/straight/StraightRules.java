package com.kooo.evcam.straight;

/**
 * AutoCam 1.3.0: what the straightened picture of each camera shows. No Android in here.
 *
 * The EX5's lens is the one its own 360 view is set up with, the same for its four cameras. Checked on pictures of
 * straight things (walls, gates, tiles, 73 lines): off a straight line by up to 34.6 pixels in the camera's picture and
 * by up to 1.9 pixels with this lens. How the cameras are mounted was measured from upright things in the same pictures.
 */
public final class StraightRules {
    /** How much the picture shows: like an ordinary camera, more, or as much as there is. */
    public static final int NATURAL = 0, WIDE = 1, WIDEST = 2;
    /** What the picture is for: watching (live, videos, photos), or the window at the turn signal. */
    public static final int WATCH = 0, MIRROR = 1;

    private static final Lens EX5 = Lens.calibrated(1280, 800, 321.0, 642.45, 397.91, 0.070102, 0.024829, -0.016408, 0.002489);

    private StraightRules() {}

    /** The driver's own changes to one camera, and what a car that isn't an EX5 needs. */
    public static final class Fine {
        public static final int LENS = 150;
        public int up, level, zoom = 100;      // degrees, degrees, percent
        public int sees = LENS;                // degrees from left to right: other cars only
        public boolean plain() { return up == 0 && level == 0 && zoom == 100 && sees == LENS; }
    }

    public static Lens lens(boolean ex5, Fine f, double shape) { return ex5 ? EX5 : Lens.guess(Math.max(60, Math.min(220, f.sees)), shape); }

    public static StraightView view(boolean ex5, String camera, int purpose, int amount, Fine f) {
        StraightView v = new StraightView();
        boolean side = "left".equals(camera) || "right".equals(camera);
        int away = "left".equals(camera) ? -1 : 1;                 // the way back along the car, seen by a side camera
        v.sees = amount == NATURAL ? side ? 90 : 95 : amount == WIDE ? side ? 110 : 125 : side ? 150 : 145;
        v.ease = amount == NATURAL ? 0 : amount == WIDE ? side ? 0.3 : 0.5 : 1;
        if (ex5) {
            switch (camera == null ? "" : camera) {
                case "back": v.mountDown = 33.8; v.mountLean = 0.6; v.down = 14 + amount; break;
                case "left": v.mountDown = 42; v.mountLean = -4; break;
                case "right": v.mountDown = 41; v.mountLean = 2.5; break;
                default: v.mountDown = 20; v.mountLean = -1.4; v.down = 5; break;
            }
            if (side) {
                v.down = amount == NATURAL ? 20 : amount == WIDE ? 21 : 24;
                v.right = away * (amount == NATURAL ? 40 : amount == WIDE ? 30 : 10);
                if (purpose == MIRROR) { v.sees = 92; v.ease = 0; v.down = 18; v.right = away * 47; }     // back along the car, as a door mirror
            }
        } else {
            // nobody measured this camera: straightened where it looks, no wider than it sees
            v.sees = Math.min(v.sees, 0.92 * f.sees);
        }
        v.down -= f.up;
        v.level = -f.level;         // the picture turns the other way than the camera
        v.zoom = f.zoom / 100.0;
        return v;
    }
}
