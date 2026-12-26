package com.kooo.evcam.straight;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class StraightRulesTest {
    private static final double SHAPE = 800 / 1280.0;
    private static final String[] CAMERAS = {"front", "back", "left", "right"};

    private static StraightView view(String camera, int i) {
        return StraightRules.view(true, camera, i == 3 ? StraightRules.MIRROR : StraightRules.WATCH, Math.min(2, i), new StraightRules.Fine());
    }

    private static Lens lens() { return StraightRules.lens(true, new StraightRules.Fine(), SHAPE); }

    /** The same points worked out by a second program: camera, view, place on the screen, pixel in the camera's picture. */
    @Test public void pointsAreWhereASecondProgramPutsThem() {
        Object[][] points = {
            {"front", 0, 0, 0, 644.51, 313.48},
            {"front", 0, -1, 1, 362.72, 150.78},
            {"front", 0, 0.7, -0.9, 833.86, 487.26},
            {"front", 1, 0, 0, 644.51, 313.48},
            {"front", 1, -1, 1, 268.89, 107.69},
            {"front", 1, 0.7, -0.9, 882.99, 537.44},
            {"front", 2, 0, 0, 644.51, 313.48},
            {"front", 2, -1, 1, 205.94, 82.82},
            {"front", 2, 0.7, -0.9, 907.17, 563.08},
            {"back", 0, 0, 0, 641.28, 286.02},
            {"back", 0, -1, 1, 345.26, 136.47},
            {"back", 0, 0.7, -0.9, 834.83, 455.85},
            {"back", 1, 0, 0, 641.34, 291.77},
            {"back", 1, -1, 1, 248.99, 105.55},
            {"back", 1, 0.7, -0.9, 884.51, 510.13},
            {"back", 2, 0, 0, 641.40, 297.49},
            {"back", 2, -1, 1, 186.42, 89.59},
            {"back", 2, 0.7, -0.9, 909.68, 540.14},
            {"left", 0, 0, 0, 429.81, 300.38},
            {"left", 0, -1, 1, 81.89, 228.31},
            {"left", 0, 0.7, -0.9, 656.39, 389.98},
            {"left", 1, 0, 0, 487.19, 291.31},
            {"left", 1, -1, 1, 86.30, 174.47},
            {"left", 1, 0.7, -0.9, 739.84, 422.92},
            {"left", 2, 0, 0, 597.08, 295.48},
            {"left", 2, -1, 1, 116.11, 76.34},
            {"left", 2, 0.7, -0.9, 877.99, 531.04},
            {"left", 3, 0, 0, 385.56, 302.51},
            {"left", 3, -1, 1, 16.50, 252.93},
            {"left", 3, 0.7, -0.9, 627.19, 381.44},
            {"right", 0, 0, 0, 857.32, 311.01},
            {"right", 0, -1, 1, 623.26, 100.31},
            {"right", 0, 0.7, -0.9, 970.93, 565.75},
            {"right", 1, 0, 0, 800.28, 300.76},
            {"right", 1, -1, 1, 499.48, 78.63},
            {"right", 1, 0.7, -0.9, 959.46, 579.72},
            {"right", 2, 0, 0, 690.60, 302.38},
            {"right", 2, -1, 1, 238.36, 74.71},
            {"right", 2, 0.7, -0.9, 951.79, 585.96},
            {"right", 3, 0, 0, 901.43, 313.98},
            {"right", 3, -1, 1, 662.81, 85.12},
            {"right", 3, 0.7, -0.9, 997.21, 596.34},
        };
        double[] uv = new double[2];
        for (Object[] p : points) {
            view((String) p[0], (Integer) p[1]).find(lens(), ((Number) p[2]).doubleValue(), ((Number) p[3]).doubleValue(), uv);
            assertEquals(p[0] + " " + p[1], (Double) p[4], uv[0] * 1280, 0.02);
            assertEquals(p[0] + " " + p[1], (Double) p[5], uv[1] * 800, 0.02);
        }
    }

    /** No black corners in any view of the EX5 as it is shipped. */
    @Test public void everyViewIsFilled() {
        for (String c : CAMERAS) for (int i = 0; i < (c.equals("left") || c.equals("right") ? 4 : 3); i++) {
            float[] g = view(c, i).grid(lens());
            for (int n = 0; n < g.length; n += StraightView.FLOATS)
                assertTrue(c + " " + i + ": " + g[n + 2] + ", " + g[n + 3], g[n + 2] >= 0 && g[n + 2] <= 1 && g[n + 3] >= 0 && g[n + 3] <= 1);
        }
    }

    /** Between the grid's corners the graphics chip draws straight on: never more than a third of a pixel off. */
    @Test public void theGridIsFineEnough() {
        double[] a = new double[2], b = new double[2], mid = new double[2];
        double worst = 0;
        for (String c : CAMERAS) for (int i = 0; i < 4; i++) {
            StraightView v = view(c, i);
            for (int y = 0; y < StraightView.ROWS; y++) for (int x = 0; x < StraightView.COLS; x++) {
                double x0 = 2.0 * x / StraightView.COLS - 1, y0 = 1 - 2.0 * y / StraightView.ROWS, dx = 2.0 / StraightView.COLS, dy = -2.0 / StraightView.ROWS;
                v.find(lens(), x0 + dx, y0, a);
                v.find(lens(), x0, y0 + dy, b);
                v.find(lens(), x0 + dx / 2, y0 + dy / 2, mid);
                worst = Math.max(worst, Math.hypot(((a[0] + b[0]) / 2 - mid[0]) * 1280, ((a[1] + b[1]) / 2 - mid[1]) * 800));
            }
        }
        assertTrue("off by " + worst, worst < 0.34);
    }

    /**
     * What it is all for: a straight edge in the world. In the camera's picture it is bent by many pixels, on the screen
     * (Natural) it is straight. Points on the screen's straight line are traced to the camera's picture, where they must
     * NOT be on a line; and the old formula (further out towards the edge) must be recognised as the wrong way round.
     */
    @Test public void bentInTheCameraStraightOnTheScreen() {
        StraightView v = view("front", 0);
        double[] l = new double[2], m = new double[2], r = new double[2];
        v.find(lens(), -1, 0.9, l);
        v.find(lens(), 0, 0.9, m);
        v.find(lens(), 1, 0.9, r);
        double bent = ((l[1] + r[1]) / 2 - m[1]) * 800;
        assertTrue("bent by " + bent, bent > 20);                   // the ends hang down: a barrel
        // towards the edge the camera's picture is read less far out than a plain enlargement would
        double[] mid = new double[2], half = new double[2], edge = new double[2];
        StraightView flat = new StraightView();
        flat.find(lens(), 0, 0, mid);
        flat.find(lens(), 0.5, 0, half);
        flat.find(lens(), 1, 0, edge);
        assertTrue(edge[0] - mid[0] < 1.9 * (half[0] - mid[0]));
    }

    /** Upright things stay upright and straight in every view, also in the wide ones. */
    @Test public void uprightStaysStraightInTheWideViews() {
        StraightView v = new StraightView();
        v.sees = 150;
        v.ease = 1;
        Lens lens = Lens.guess(200, SHAPE);
        // a post at 50 degrees to the right: one column of the screen for every height
        double t = Math.toRadians(50), x = 2 / (1 + Math.cos(t)) * Math.sin(t), half = 2 / (1 + Math.cos(Math.toRadians(75))) * Math.sin(Math.toRadians(75));
        double[] uv = new double[2], want = new double[2];
        for (double h = -0.5; h <= 0.5; h += 0.25) {
            lens.project(Math.sin(t), h, Math.cos(t), want);
            v.find(lens, x / half, -h * 2 / (1 + Math.cos(t)) / half / SHAPE, uv);
            assertEquals(want[0], uv[0], 1e-6);
            assertEquals(want[1], uv[1], 1e-6);
        }
    }

    @Test public void theSidesLookBackAlongTheCar() {
        assertTrue(view("left", 1).right < 0 && view("right", 1).right > 0);
        assertTrue(view("left", 3).right < view("left", 0).right && view("right", 3).right > view("right", 0).right);
    }

    @Test public void theDriversOwnChangesCount() {
        StraightRules.Fine f = new StraightRules.Fine();
        assertTrue(f.plain());
        f.up = 5; f.level = -2; f.zoom = 150;
        assertTrue(!f.plain());
        StraightView v = StraightRules.view(true, "front", StraightRules.WATCH, 1, f);
        assertEquals(0, v.down, 1e-9);
        assertEquals(2, v.level, 1e-9);
        assertEquals(1.5, v.zoom, 1e-9);
        double[] plain = new double[2], up = new double[2];
        view("front", 1).find(lens(), 0, 0, plain);
        v.find(lens(), 0, 0, up);
        assertTrue(up[1] < plain[1]);              // looks higher
    }

    /** Another car: nothing of the EX5's numbers, and never wider than its camera sees. */
    @Test public void otherCarsGetAPlainStart() {
        StraightRules.Fine f = new StraightRules.Fine();
        f.sees = 100;
        StraightView v = StraightRules.view(false, "back", StraightRules.WATCH, 2, f);
        assertEquals(0, v.mountDown, 0);
        assertEquals(92, v.sees, 1e-9);
        double[] uv = new double[2];
        v.find(StraightRules.lens(false, f, SHAPE), 0, 0, uv);
        assertEquals(0.5, uv[0], 1e-9);
        assertEquals(0.5, uv[1], 1e-9);
    }

    @Test public void theOriginalIsUntouched() {
        float[] g = StraightView.plainGrid();
        for (int n = 0; n < g.length; n += StraightView.FLOATS) {
            assertEquals((g[n] + 1) / 2, g[n + 2], 1e-6);
            assertEquals((1 - g[n + 1]) / 2, g[n + 3], 1e-6);
        }
        for (short s : StraightView.triangles()) assertTrue(s >= 0 && s < g.length / StraightView.FLOATS);
    }
}
