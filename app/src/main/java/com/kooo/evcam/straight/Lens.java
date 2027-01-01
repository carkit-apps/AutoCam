package com.kooo.evcam.straight;

/**
 * AutoCam 1.3.0: how a wide-angle camera bends the world. A ray that comes in at an angle t from the camera's axis lands
 * at a distance f * d(t) from the picture's centre, with d(t) = t * (1 + k1 t^2 + k2 t^4 + k3 t^6 + k4 t^8): the usual
 * model for lenses of more than 120 degrees. (A lens without any bend would have d(t) = tan t, which goes to infinity
 * at 90 degrees: that is why these cameras can't draw straight lines themselves.)
 *
 * All lengths are in parts of the picture's width, so the numbers hold for every picture size of the same shape.
 */
public final class Lens {
    /** Beyond this the model is not used: no view looks that far to the side. */
    static final double MAX_ANGLE = 2.2;

    final double f, cx, cy;            // cx from the left, cy from the top, both in parts of the width
    final double shape;                // height : width
    private final double k1, k2, k3, k4;

    private Lens(double f, double cx, double cy, double shape, double k1, double k2, double k3, double k4) {
        this.f = f; this.cx = cx; this.cy = cy; this.shape = shape;
        this.k1 = k1; this.k2 = k2; this.k3 = k3; this.k4 = k4;
    }

    /** From a calibration, everything in pixels of a picture of w by h. */
    public static Lens calibrated(int w, int h, double f, double cx, double cy, double k1, double k2, double k3, double k4) {
        return new Lens(f / w, cx / w, cy / w, h / (double) w, k1, k2, k3, k4);
    }

    /** A starting point for a camera nobody measured: the plainest wide-angle lens (d(t) = t), centred, that sees this wide. */
    public static Lens guess(double seesDegrees, double shape) {
        return new Lens(1 / Math.toRadians(seesDegrees), 0.5, shape / 2, shape, 0, 0, 0, 0);
    }

    double bend(double t) {
        double t2 = t * t;
        return t * (1 + t2 * (k1 + t2 * (k2 + t2 * (k3 + t2 * k4))));
    }

    /** The way back: the ray that lands here (length 1). Beyond MAX_ANGLE: the ray at MAX_ANGLE in that direction. */
    void ray(double u, double v, double[] xyz) {
        double x = u - cx, y = v * shape - cy, r = Math.hypot(x, y), low = 0, high = MAX_ANGLE;
        for (int i = 0; i < 40; i++) { double t = (low + high) / 2; if (f * bend(t) < r) low = t; else high = t; }
        double s = r < 1e-9 ? 0 : Math.sin(low) / r;
        xyz[0] = s * x;
        xyz[1] = s * y;
        xyz[2] = Math.cos(low);
    }

    /** Where a ray (x right, y down, z ahead) lands: 0..1 from the left and from the top; outside that, it isn't in the picture. */
    void project(double x, double y, double z, double[] uv) {
        double r = Math.hypot(x, y);
        double t = Math.min(MAX_ANGLE, Math.atan2(r, z));
        double s = r < 1e-9 ? 0 : f * bend(t) / r;
        uv[0] = cx + s * x;
        uv[1] = (cy + s * y) / shape;
    }
}
