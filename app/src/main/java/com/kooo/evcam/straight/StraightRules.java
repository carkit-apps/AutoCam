package com.kooo.evcam.straight;

/**
 * AutoCam 1.3.0: what the straightened picture of each camera shows. No Android in here.
 *
 * The EX5's lens is the one its own 360 view is set up with, the same for its four cameras. Checked on pictures of
 * straight things (walls, gates, tiles, 73 lines): off a straight line by up to 34.6 pixels in the camera's picture and
 * by up to 1.9 pixels with this lens. How the cameras are mounted was measured from upright things in the same pictures.
 */
public final class StraightRules {
    /**
     * How much the picture shows: like an ordinary camera, more, as much as fills the screen, all there is without the own
     * car (EX5 only: in another car nobody knows where that begins), or everything (both 1.4.0, with a backdrop around it).
     */
    public static final int NATURAL = 0, WIDE = 1, EXTRA = 2, WIDEST = 3, EVERYTHING = 4;
    private static final int[] HERE = {NATURAL, WIDE, EXTRA, WIDEST, EVERYTHING}, ELSEWHERE = {NATURAL, WIDE, EXTRA, EVERYTHING};
    /** What the picture is for: watching (live, videos, photos), or the window at the turn signal. */
    public static final int WATCH = 0, MIRROR = 1;

    private static final Lens EX5 = Lens.calibrated(1280, 800, 321.0, 642.45, 397.91, 0.070102, 0.024829, -0.016408, 0.002489);

    private StraightRules() {}

    /** What there is to choose from, from the closest to the widest. */
    public static int[] amounts(boolean ex5) { return (ex5 ? HERE : ELSEWHERE).clone(); }

    /** A saved choice, or one made in another car, as it counts here. */
    public static int amount(boolean ex5, int a) { a = Math.max(NATURAL, Math.min(EVERYTHING, a)); return !ex5 && a == WIDEST ? EVERYTHING : a; }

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
        int shows = amount(ex5, amount);
        boolean every = shows == EVERYTHING && purpose == WATCH;
        amount = Math.min(shows, EXTRA);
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
        if (ex5 && purpose == WATCH) {
            shifted(v, camera, shows);
            v.down = 0;
        } else if (every) {
            // a camera nobody measured: its whole picture, whatever the outline
            v.every = true;
            v.right = v.down = 0;
        }
        v.down -= v.every ? 0.3 * f.up : f.up;       // nothing gets out of sight in "every": it only leans the picture
        v.level = -f.level;         // the picture turns the other way than the camera
        v.zoom = f.zoom / 100.0;
        return v;
    }

    /**
     * 1.4.0: what each of the EX5's cameras shows, chosen on recordings.
     * Natural sees 100 degrees from left to right, Wide 136, Extra wide 164 in front and 174 behind (at the sides 96, 133, 147: there the car itself begins). In these three
     * nothing of the car is seen: its bumper and its side come out as straight lines in this view, and the picture ends there.
     * "Widest": as much as there is without the car, 171 degrees in front, 180 behind, 150 at the sides, and further down and
     * up than the others; a backdrop fills the arc above, where the camera has no picture. "With car" (in other cars
     * "Everything", which is the whole picture): 196 degrees, the car itself included. What is straight below the camera
     * stays out, also there: a level picture would need no end downwards.
     * No flat picture of more than about 120 degrees keeps all lines straight: from Wide on, those that run away from the
     * camera curve a little near the left and right edge. Upright lines stay straight, and lines across within 1/38 of their length.
     */
    private static void shifted(StraightView v, String camera, int amount) {
        double[][] p;
        switch (camera == null ? "" : camera) {
            case "back": p = new double[][]{{-1.19, 1.19, -0.36, 1.13}, {-1.6, 1.6, -0.43, 1.6}, {-1.9, 1.9, -0.42, 1.5}, {-2.0, 2.0, -0.8, 1.78}, {-2.3, 2.3, -1.0, 1.87}}; break;
            case "left": p = new double[][]{{-1.13, 1.13, -0.38, 1.03}, {-1.2, 1.95, -0.4, 1.5}, {-1.08, 2.0, -0.39, 1.45}, {-1.15, 2.05, -0.62, 1.55}, {-2.3, 2.3, -0.98, 1.89}}; break;
            case "right": p = new double[][]{{-1.13, 1.13, -0.38, 1.03}, {-1.95, 1.2, -0.4, 1.5}, {-2.0, 1.08, -0.39, 1.45}, {-2.05, 1.13, -0.62, 1.55}, {-2.3, 2.3, -0.98, 1.89}}; break;
            default: p = new double[][]{{-1.19, 1.19, -0.45, 1.04}, {-1.6, 1.6, -0.72, 1.34}, {-1.75, 1.75, -0.72, 1.22}, {-1.85, 1.85, -1.0, 0.95}, {-2.3, 2.3, -1.15, 1.72}}; break;
        }
        v.part = p[amount];
        v.ease = new double[]{0, 0.5, 1, 1, 1}[amount];
        v.cross = new double[]{0, 0.7, 0.75, 0.65, 0.65}[amount];
        v.calm = new double[]{0, 0.8, 1, 1.6, 1.6}[amount];
        v.right = amount != NATURAL ? 0 : "left".equals(camera) ? -9 : "right".equals(camera) ? 9 : 0;
    }
}
