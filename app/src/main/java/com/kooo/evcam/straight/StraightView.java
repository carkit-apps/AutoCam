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
    /** Fine adjustment by the driver: level, and enlargement (1 = none). */
    public double level, zoom = 1;

    /** A grid over the picture: for each corner x, y (-1..1, y up) and u, v (0..1 from the left and the top of the camera's picture). */
    public static final int COLS = 64, ROWS = 40, FLOATS = 4;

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
    private final class Eye {
        final Lens lens;
        final double half;                                   // half the picture's width at distance 1
        final double[] m;                                    // the level world as the mounted camera sees it, 3 x 3
        final double cd, sd, cl, sl;

        Eye(Lens lens) {
            this.lens = lens;
            double a = Math.toRadians(Math.min(sees, 179) / 2);
            half = (ease + 1) / (ease + Math.cos(a)) * Math.sin(a) / Math.max(0.1, zoom);
            double p = Math.toRadians(mountDown), y = Math.toRadians(right), r = Math.toRadians(-mountLean);
            m = times(aroundZ(r), times(aroundX(p), aroundY(y)));
            cd = Math.cos(Math.toRadians(down)); sd = Math.sin(Math.toRadians(down));
            cl = Math.cos(Math.toRadians(level)); sl = Math.sin(Math.toRadians(level));
        }

        void find(double px, double py, double[] uv) {
            double qx = px * half, qy = -py * half * lens.shape;     // y down from here on
            double x = cl * qx - sl * qy, y = sl * qx + cl * qy;
            // back from the flat picture to a direction (Pannini, general form)
            double d = ease, k = x * x / ((d + 1) * (d + 1));
            double c = (-k * d + Math.sqrt(Math.max(0, k * k * d * d - (k + 1) * (k * d * d - 1)))) / (k + 1);
            double s = (d + 1) / (d + c);
            double turn = Math.atan2(x, s * c);
            double rx = Math.sin(turn), ry = y / s, rz = Math.cos(turn);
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
