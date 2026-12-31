package com.kooo.evcam.straight;

/**
 * AutoCam 1.3.0: a level, ordinary camera set in the place of the wide-angle one. It says for every point of the picture
 * on the screen where in the camera's own picture it is found. All angles in degrees.
 */
public final class StraightView {
    /** How the camera is mounted: how far it looks down, and how far it leans over (seen from behind it). */
    public double mountDown, mountLean;
    /** Where the ordinary camera looks: to the right (+) or left (-), and down. */
    public double right, down;
    /** How much it sees from left to right. */
    public double sees = 100;
    /** 0 = every straight line stays straight (stretches the edges above 100 degrees). 1 = upright lines and lines to
     *  the horizon stay straight and the edges keep their size (Pannini). In between: a bit of both. */
    public double ease;
    /**
     * 1.4.0: the camera's whole picture, whatever its outline becomes, as large as it fits; "sees" and "ease" don't count.
     * Straightened as on a sphere's map: upright things stay upright, the horizon stays level. bendAcross and bendUp say
     * how much the map gives in to the plain wide-angle picture (0 = distances are angles, 1 = a flat picture).
     */
    public boolean every;
    static final double BEND_ACROSS = 0.1, BEND_UP = 0.5, AIR = 1.02;
    /**
     * 1.4.0: a level camera with a shifted picture, as architects photograph: it never looks down, so everything upright
     * stays upright; what is lower or higher comes from taking another part of its picture. The part, in units of the
     * distance: left, rightEdge, top, bottom (y down). null = the older way, with "sees" and "down".
     * cross (0..1): how much lines across the view are kept straight, at the price of the lines that run away from the camera.
     * calm: takes the stretch out of what is far up or down. Both leave upright lines, and lines across, straight.
     */
    public double[] part;
    public double cross, calm;
    /** Fine adjustment by the driver: level, and enlargement (1 = none). */
    public double level, zoom = 1;

    /** A grid over the picture: for each corner x, y (-1..1, y up) and u, v (0..1 from the left and the top of the camera's picture). */
    public static final int COLS = 128, ROWS = 80, FLOATS = 4;

    public float[] grid(Lens lens) {
        float[] g = new float[(COLS + 1) * (ROWS + 1) * FLOATS];
        Eye e = new Eye(lens);
        double[] uv = new double[2];
        int n = 0;
        for (int j = 0; j <= ROWS; j++) for (int i = 0; i <= COLS; i++) {
            double px = 2.0 * i / COLS - 1, py = 1 - 2.0 * j / ROWS;
            e.find(px, py, uv);
            g[n++] = (float) px;
            g[n++] = (float) py;
            g[n++] = (float) uv[0];
            g[n++] = (float) uv[1];
        }
        return g;
    }

    /** True if some of the screen lies outside the camera's picture: it needs a backdrop there. */
    public static boolean leaves(float[] grid) {
        for (int n = 0; n < grid.length; n += FLOATS) if (grid[n + 2] < 0 || grid[n + 2] > 1 || grid[n + 3] < 0 || grid[n + 3] > 1) return true;
        return false;
    }

    /** The camera's own picture, untouched, in the same form. */
    public static float[] plainGrid() {
        float[] g = new float[(COLS + 1) * (ROWS + 1) * FLOATS];
        int n = 0;
        for (int j = 0; j <= ROWS; j++) for (int i = 0; i <= COLS; i++) {
            g[n++] = 2f * i / COLS - 1;
            g[n++] = 1 - 2f * j / ROWS;
            g[n++] = i / (float) COLS;
            g[n++] = j / (float) ROWS;
        }
        return g;
    }

    /** Two triangles for each field of the grid. */
    public static short[] triangles() {
        short[] t = new short[COLS * ROWS * 6];
        int n = 0;
        for (int j = 0; j < ROWS; j++) for (int i = 0; i < COLS; i++) {
            int a = j * (COLS + 1) + i, b = a + 1, c = a + COLS + 1, d = c + 1;
            t[n++] = (short) a; t[n++] = (short) c; t[n++] = (short) b;
            t[n++] = (short) b; t[n++] = (short) c; t[n++] = (short) d;
        }
        return t;
    }

    void find(Lens lens, double px, double py, double[] uv) { new Eye(lens).find(px, py, uv); }

    /** The sums that are the same for every point. */
    final class Eye {
        final Lens lens;
        final double half;                                   // half the picture's width at distance 1
        final double[] m;                                    // the level world as the mounted camera sees it, 3 x 3
        final double cd, sd, cl, sl;
        double midX, midY, fit;                              // every: the middle of the outline, and half the width it needs
        double higher;                                       // part: the picture taken higher by this much

        Eye(Lens lens) {
            this.lens = lens;
            double a = Math.toRadians(Math.min(sees, 179) / 2);
            half = (ease + 1) / (ease + Math.cos(a)) * Math.sin(a) / Math.max(0.1, zoom);
            double p = Math.toRadians(mountDown), y = Math.toRadians(right), r = Math.toRadians(-mountLean);
            m = times(aroundZ(r), times(aroundX(p), aroundY(y)));
            cl = Math.cos(Math.toRadians(level)); sl = Math.sin(Math.toRadians(level));
            double dip = part != null ? 0 : Math.toRadians(down);          // a level camera: "down" only moves the picture
            higher = Math.toRadians(-down);
            cd = Math.cos(dip); sd = Math.sin(dip);
            if (every) fitAll();
        }

        /** Follows the edge of the camera's picture: how much room its outline takes. */
        private void fitAll() {
            double x0 = 1e9, x1 = -1e9, y0 = 1e9, y1 = -1e9;
            double[] d = new double[3];
            for (int side = 0; side < 4; side++) for (int i = 0; i <= 48; i++) {
                double a = i / 48.0;
                lens.ray(side == 0 ? 0 : side == 1 ? 1 : a, side == 2 ? 0 : side == 3 ? 1 : a, d);
                double rx = m[0] * d[0] + m[3] * d[1] + m[6] * d[2], wy = m[1] * d[0] + m[4] * d[1] + m[7] * d[2], wz = m[2] * d[0] + m[5] * d[1] + m[8] * d[2];
                double ry = cd * wy - sd * wz, rz = sd * wy + cd * wz;
                double x = Math.tan(BEND_ACROSS * Math.atan2(rx, rz)) / BEND_ACROSS, y = Math.tan(BEND_UP * Math.asin(Math.max(-1, Math.min(1, ry)))) / BEND_UP;
                double qx = cl * x + sl * y, qy = -sl * x + cl * y;
                x0 = Math.min(x0, qx); x1 = Math.max(x1, qx); y0 = Math.min(y0, qy); y1 = Math.max(y1, qy);
            }
            midX = (x0 + x1) / 2;
            midY = (y0 + y1) / 2;
            fit = Math.max(x1 - x0, (y1 - y0) / lens.shape) / 2 * AIR / Math.max(0.1, zoom);
        }

        void find(double px, double py, double[] uv) {
            if (part != null) { shifted(px, py, uv); return; }
            double qx = every ? midX + px * fit : px * half, qy = every ? midY - py * fit * lens.shape : -py * half * lens.shape;     // y down from here on
            double x = cl * qx - sl * qy, y = sl * qx + cl * qy;
            if (every) {
                double turn = Math.atan(BEND_ACROSS * x) / BEND_ACROSS, dive = Math.max(-1.55, Math.min(1.55, Math.atan(BEND_UP * y) / BEND_UP));
                look(Math.sin(turn) * Math.cos(dive), Math.sin(dive), Math.cos(turn) * Math.cos(dive), uv);
                return;
            }
            // back from the flat picture to a direction (Pannini, general form)
            double d = ease, k = x * x / ((d + 1) * (d + 1));
            double c = (-k * d + Math.sqrt(Math.max(0, k * k * d * d - (k + 1) * (k * d * d - 1)))) / (k + 1);
            double s = (d + 1) / (d + c);
            double turn = Math.atan2(x, s * c);
            look(Math.sin(turn), y / s, Math.cos(turn), uv);
        }

        private void shifted(double px, double py, double[] uv) {
            double z = Math.max(0.1, zoom), d = ease;
            double x = (part[0] + part[1]) / 2 + px * (part[1] - part[0]) / 2 / z;
            double y = (part[2] + part[3]) / 2 - py * (part[3] - part[2]) / 2 / z - higher;
            double k = x * x / ((d + 1) * (d + 1)), c = (-k * d + Math.sqrt(Math.max(0, k * k * d * d - (k + 1) * (k * d * d - 1)))) / (k + 1);
            double turn = Math.atan2(x * (d + c) / (d + 1), c), ahead = Math.max(0, Math.cos(turn));
            double tall = (1 - cross) * (1 + d) / (d + Math.cos(turn)) + cross / Math.sqrt(ahead * ahead + 0.004);
            double dive = Math.atan((calm == 0 ? y : Math.sinh(calm * y) / calm) / tall);
            double rx = Math.sin(turn) * Math.cos(dive), ry = Math.sin(dive);
            look(cl * rx - sl * ry, sl * rx + cl * ry, Math.cos(turn) * Math.cos(dive), uv);
        }

        private void look(double rx, double ry, double rz, double[] uv) {
            // the ordinary camera looks down a little, then the mounted camera's own position
            double wy = cd * ry + sd * rz, wz = -sd * ry + cd * rz;
            lens.project(m[0] * rx + m[1] * wy + m[2] * wz, m[3] * rx + m[4] * wy + m[5] * wz, m[6] * rx + m[7] * wy + m[8] * wz, uv);
        }
    }

    private static double[] aroundX(double a) { double c = Math.cos(a), s = Math.sin(a); return new double[]{1, 0, 0, 0, c, -s, 0, s, c}; }
    private static double[] aroundY(double a) { double c = Math.cos(a), s = Math.sin(a); return new double[]{c, 0, s, 0, 1, 0, -s, 0, c}; }
    private static double[] aroundZ(double a) { double c = Math.cos(a), s = Math.sin(a); return new double[]{c, -s, 0, s, c, 0, 0, 0, 1}; }

    private static double[] times(double[] a, double[] b) {
        double[] o = new double[9];
        for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) o[3 * i + j] = a[3 * i] * b[j] + a[3 * i + 1] * b[3 + j] + a[3 * i + 2] * b[6 + j];
        return o;
    }
}
