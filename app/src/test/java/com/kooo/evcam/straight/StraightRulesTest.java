package com.kooo.evcam.straight;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class StraightRulesTest {
    private static final double SHAPE = 800 / 1280.0;
    private static final String[] CAMERAS = {"front", "back", "left", "right"};

    private static final int MIRROR = 5;            // in the lists below: the window at the turn signal

    private static StraightView view(String camera, int i) {
        return StraightRules.view(true, camera, i == MIRROR ? StraightRules.MIRROR : StraightRules.WATCH, i == MIRROR ? 2 : i, new StraightRules.Fine());
    }

    private static Lens lens() { return StraightRules.lens(true, new StraightRules.Fine(), SHAPE); }

    /** The same points worked out by a second program: camera, view, place on the screen, pixel in the camera's picture. */
    @Test public void pointsAreWhereASecondProgramPutsThem() {
        Object[][] points = {
            {"front", 0, 0, 0, 642.94, 377.94},
            {"front", 0, -1, 1, 333.96, 188.80},
            {"front", 0, 0.7, -0.9, 823.63, 527.43},
            {"front", 1, 0, 0, 642.80, 383.42},
            {"front", 1, -1, 1, 202.89, 182.53},
            {"front", 1, 0.7, -0.9, 871.89, 591.05},
            {"front", 2, 0, 0, 643.24, 365.39},
            {"front", 2, -1, 1, 97.27, 286.02},
            {"front", 2, 0.7, -0.9, 938.97, 573.09},
            {"back", 0, 0, 0, 641.70, 326.27},
            {"back", 0, -1, 1, 303.61, 159.67},
            {"back", 0, 0.7, -0.9, 815.48, 462.47},
            {"back", 1, 0, 0, 642.30, 383.77},
            {"back", 1, -1, 1, 173.53, 222.05},
            {"back", 1, 0.7, -0.9, 837.06, 550.88},
            {"back", 2, 0, 0, 642.20, 374.23},
            {"back", 2, -1, 1, 61.28, 365.84},
            {"back", 2, 0.7, -0.9, 924.17, 541.96},
            {"left", 0, 0, 0, 601.89, 260.60},
            {"left", 0, -1, 1, 249.97, 102.63},
            {"left", 0, 0.7, -0.9, 773.28, 400.63},
            {"left", 1, 0, 0, 751.95, 338.75},
            {"left", 1, -1, 1, 255.68, 106.62},
            {"left", 1, 0.7, -0.9, 905.98, 511.38},
            {"left", 2, 0, 0, 778.32, 339.51},
            {"left", 2, -1, 1, 256.70, 106.84},
            {"left", 2, 0.7, -0.9, 992.68, 513.38},
            {"right", 0, 0, 0, 686.67, 267.49},
            {"right", 0, -1, 1, 353.02, 107.52},
            {"right", 0, 0.7, -0.9, 852.25, 423.76},
            {"right", 1, 0, 0, 534.96, 341.39},
            {"right", 1, -1, 1, 111.02, 283.99},
            {"right", 1, 0.7, -0.9, 771.18, 498.53},
            {"right", 2, 0, 0, 508.61, 341.37},
            {"right", 2, -1, 1, 43.25, 409.42},
            {"right", 2, 0.7, -0.9, 751.52, 507.75},
            {"front", 3, 0, 0, 645.41, 276.63},
            {"front", 3, -1, 0.7, 74.18, 303.30},
            {"front", 3, 0.7, -0.9, 975.96, 546.31},
            {"back", 3, 0, 0, 642.14, 368.08},
            {"back", 3, -1, 0.7, 42.74, 384.05},
            {"back", 3, 0.7, -0.9, 822.04, 646.11},
            {"left", 3, 0, 0, 778.88, 328.78},
            {"left", 3, -1, 0.7, 238.51, 141.96},
            {"left", 3, 0.7, -0.9, 909.71, 577.91},
            {"right", 3, 0, 0, 505.46, 331.03},
            {"right", 3, -1, 0.7, 36.63, 421.46},
            {"right", 3, 0.7, -0.9, 724.04, 574.64},
            {"left", MIRROR, 0, 0, 385.56, 302.51},
            {"left", MIRROR, -1, 1, 16.50, 252.93},
            {"left", MIRROR, 0.7, -0.9, 627.19, 381.44},
            {"right", MIRROR, 0, 0, 901.43, 313.98},
            {"right", MIRROR, -1, 1, 662.81, 85.12},
            {"right", MIRROR, 0.7, -0.9, 997.21, 596.34},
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
        for (String c : CAMERAS) for (int i : c.equals("left") || c.equals("right") ? new int[]{0, 1, 2, MIRROR} : new int[]{0, 1, 2}) {
            float[] g = view(c, i).grid(lens());
            for (int n = 0; n < g.length; n += StraightView.FLOATS)
                assertTrue(c + " " + i + ": " + g[n + 2] + ", " + g[n + 3], g[n + 2] >= 0 && g[n + 2] <= 1 && g[n + 3] >= 0 && g[n + 3] <= 1);
        }
    }

    /** Between the grid's corners the graphics chip draws straight on: a third of a pixel off at most, half a one in Extra wide; Widest one and a half, With car two, on the car's own body at the very edge. */
    @Test public void theGridIsFineEnough() {
        double[] a = new double[2], b = new double[2], mid = new double[2];
        double[] limit = {0.34, 0.34, 0.5, 1.5, 2, 0.34};
        for (String c : CAMERAS) for (int i = 0; i < 6; i++) {
            StraightView v = view(c, i);
            double worst = 0;
            for (int y = 0; y < StraightView.ROWS; y++) for (int x = 0; x < StraightView.COLS; x++) {
                double x0 = 2.0 * x / StraightView.COLS - 1, y0 = 1 - 2.0 * y / StraightView.ROWS, dx = 2.0 / StraightView.COLS, dy = -2.0 / StraightView.ROWS;
                v.find(lens(), x0 + dx, y0, a);
                v.find(lens(), x0, y0 + dy, b);
                v.find(lens(), x0 + dx / 2, y0 + dy / 2, mid);
                if (mid[0] < 0 || mid[0] > 1 || mid[1] < 0 || mid[1] > 1) continue;      // not drawn
                worst = Math.max(worst, Math.hypot(((a[0] + b[0]) / 2 - mid[0]) * 1280, ((a[1] + b[1]) / 2 - mid[1]) * 800));
            }
            assertTrue(c + " " + i + " off by " + worst, worst < limit[i]);
        }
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
        assertTrue(view("left", 0).right < 0 && view("right", 0).right > 0);
        assertTrue(view("left", MIRROR).right < view("left", 0).right && view("right", MIRROR).right > view("right", 0).right);
    }

    @Test public void theDriversOwnChangesCount() {
        StraightRules.Fine f = new StraightRules.Fine();
        assertTrue(f.plain());
        f.up = 5; f.level = -2; f.zoom = 150;
        assertTrue(!f.plain());
        StraightView v = StraightRules.view(true, "front", StraightRules.WATCH, 1, f);
        assertEquals(-5, v.down, 1e-9);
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

    private static StraightView every(boolean ex5, String camera, StraightRules.Fine f) { return StraightRules.view(ex5, camera, StraightRules.WATCH, StraightRules.EVERYTHING, f); }

    @Test public void theWayBackThroughTheLens() {
        double[] d = new double[3], uv = new double[2];
        for (double u = 0; u <= 1; u += 0.1) for (double v = 0; v <= 1; v += 0.1) {
            lens().ray(u, v, d);
            assertEquals(1, Math.sqrt(d[0] * d[0] + d[1] * d[1] + d[2] * d[2]), 1e-9);
            lens().project(d[0], d[1], d[2], uv);
            assertEquals(u, uv[0], 1e-6);
            assertEquals(v, uv[1], 1e-6);
        }
    }

    /** Everything, for a camera nobody measured: no part of the camera's picture is missing, whatever is fine-tuned, and it fills most of the screen. */
    @Test public void everythingIsAllThere() {
        for (String c : CAMERAS) for (int up = -20; up <= 20; up += 20) for (int level = -10; level <= 10; level += 10) {
            boolean ex5 = false;
            StraightRules.Fine f = new StraightRules.Fine();
            f.up = up; f.level = level;
            boolean[] seen = new boolean[32 * 20];
            StraightView.Eye v = every(ex5, c, f).new Eye(StraightRules.lens(ex5, f, SHAPE));
            double[] uv = new double[2];
            int in = 0, all = 0;
            String what = c + " " + up + " " + level + " " + ex5;
            for (int j = 0; j < 200; j++) for (int i = 0; i < 320; i++) {
                double x = (i + 0.5) / 160 - 1, y = 1 - (j + 0.5) / 100;
                v.find(x, y, uv);
                boolean here = uv[0] >= 0 && uv[0] < 1 && uv[1] >= 0 && uv[1] < 1;
                all++;
                if (!here) continue;
                in++;
                seen[(int) (uv[1] * 20) * 32 + (int) (uv[0] * 32)] = true;
                assertTrue(what + ": touches the edge", i > 0 && j > 0 && i < 319 && j < 199);
            }
            for (int n = 0; n < seen.length; n++) assertTrue(what + ": missing " + n % 32 + ", " + n / 32, seen[n]);
            assertTrue(what + ": fills " + in * 100 / all + " %", in > all * (level == 0 ? 0.6 : 0.5));
        }
    }

    private static final StraightRules.Fine NONE = new StraightRules.Fine();

    /** A straight line in the world, seen in a view: how far it is off a straight line on the screen, as a part of its length. */
    private static double bend(String camera, int amount, double[] from, double[] to) {
        StraightView v = StraightRules.view(true, camera, StraightRules.WATCH, amount, NONE);
        java.util.List<double[]> on = new java.util.ArrayList<>();
        StraightView.Eye eye = v.new Eye(lens());
        // the screen place of a point is searched: the view only knows the way from the screen to the camera
        for (int i = 0; i <= 10; i++) {
            double[] p = new double[3], want = new double[2], uv = new double[2];
            for (int k = 0; k < 3; k++) p[k] = from[k] + (to[k] - from[k]) * i / 10;
            double[] m = eye.m;
            lens().project(m[0] * p[0] + m[1] * p[1] + m[2] * p[2], m[3] * p[0] + m[4] * p[1] + m[5] * p[2], m[6] * p[0] + m[7] * p[1] + m[8] * p[2], want);
            double x = 0, y = 0, step = 0.5;
            for (int n = 0; n < 4000 && step > 1e-9; n++) {
                eye.find(x, y, uv);
                double best = Math.hypot(uv[0] - want[0], uv[1] - want[1]), bx = x, by = y;
                for (int q = 0; q < 8; q++) {
                    double tx = x + step * Math.cos(q * Math.PI / 4), ty = y + step * Math.sin(q * Math.PI / 4);
                    eye.find(tx, ty, uv);
                    double d = Math.hypot(uv[0] - want[0], uv[1] - want[1]);
                    if (d < best) { best = d; bx = tx; by = ty; }
                }
                if (bx == x && by == y) step /= 2;
                x = bx; y = by;
            }
            on.add(new double[]{x, y * SHAPE});
        }
        double[] a = on.get(0), b = on.get(10);
        double length = Math.hypot(b[0] - a[0], b[1] - a[1]), worst = 0;
        for (double[] p : on) worst = Math.max(worst, Math.abs((b[0] - a[0]) * (p[1] - a[1]) - (b[1] - a[1]) * (p[0] - a[0])) / length);
        return worst / length;
    }

    /** The point of it all: a post stays upright and straight, a kerb across stays straight, in every view of the EX5. */
    @Test public void postsAndKerbsAreStraight() {
        for (String c : new String[]{"front", "back"}) for (int i = 0; i < 5; i++) {
            double x = i == 0 ? 0.8 : 1.4;
            assertTrue(c + " " + i + " post " + bend(c, i, new double[]{x, -0.3, 1}, new double[]{x, 0.6, 1}), bend(c, i, new double[]{x, -0.3, 1}, new double[]{x, 0.6, 1}) < 0.001);
            double kerb = bend(c, i, new double[]{-x, 0.7, 1}, new double[]{x, 0.7, 1});
            assertTrue(c + " " + i + " kerb " + kerb, kerb < (i < 3 ? 0.025 : 0.0265));
        }
    }

    /** The upper edge of the bumper and of the plate, read off the camera's picture: every view but With car ends above it. */
    @Test public void theOwnCarIsLeftOut() {
        double[][] bumper = {{0, 330}, {85, 440}, {200, 545}, {400, 625}, {640, 655}, {850, 630}, {1050, 560}, {1200, 455}, {1280, 360}};
        for (int i = 0; i < 4; i++) {
            float[] g = view("front", i).grid(lens());
            for (int n = StraightView.ROWS * (StraightView.COLS + 1) * StraightView.FLOATS; n < g.length; n += StraightView.FLOATS) {
                double x = g[n + 2] * 1280, y = g[n + 3] * 800;
                for (int k = 1; k < bumper.length; k++) if (x >= bumper[k - 1][0] && x <= bumper[k][0]) {
                    double edge = bumper[k - 1][1] + (x - bumper[k - 1][0]) / (bumper[k][0] - bumper[k - 1][0]) * (bumper[k][1] - bumper[k - 1][1]);
                    assertTrue(i + ": at " + x + " the bumper begins at " + edge + ", shown until " + y, y < edge + 12);
                }
            }
        }
    }

    /** Everything, in an EX5: nine tenths of the screen show something, and only the four corners and the arc above don't. */
    @Test public void everythingFillsTheScreen() {
        for (String c : CAMERAS) {
            float[] g = every(true, c, NONE).grid(lens());
            assertTrue(StraightView.leaves(g));
            int in = 0;
            for (int n = 0; n < g.length; n += StraightView.FLOATS) if (g[n + 2] >= 0 && g[n + 2] <= 1 && g[n + 3] >= 0 && g[n + 3] <= 1) in++;
            assertTrue(c + " " + in, in > 0.86 * g.length / StraightView.FLOATS);
        }
    }

    /** What the graphics chip makes of the grid is the same outline: nothing of the picture turns up a second time in the backdrop. */
    @Test public void everythingIsThereOnce() {
        double[] uv = new double[2];
        for (String c : CAMERAS) for (int up = -20; up <= 20; up += 20) {
            StraightRules.Fine f = new StraightRules.Fine();
            f.up = up;
            StraightView v = every(true, c, f);
            StraightView.Eye eye = v.new Eye(lens());
            float[] g = v.grid(lens());
            double worst = 0;
            for (int j = 0; j < StraightView.ROWS; j++) for (int i = 0; i < StraightView.COLS; i++) for (int k = 1; k < 4; k++) {
                int a = (j * (StraightView.COLS + 1) + i) * StraightView.FLOATS, b = a + (StraightView.COLS + 2) * StraightView.FLOATS;
                double t = k / 4.0, u1 = g[a + 2] + t * (g[b + 2] - g[a + 2]), v1 = g[a + 3] + t * (g[b + 3] - g[a + 3]);
                eye.find(g[a] + t * (g[b] - g[a]), g[a + 1] + t * (g[b + 1] - g[a + 1]), uv);
                boolean drawn = u1 >= 0 && u1 <= 1 && v1 >= 0 && v1 <= 1, there = uv[0] >= 0 && uv[0] <= 1 && uv[1] >= 0 && uv[1] <= 1;
                if (drawn || there) worst = Math.max(worst, Math.hypot((u1 - uv[0]) * 1280, (v1 - uv[1]) * 800));
            }
            assertTrue(c + " " + up + " is off by " + worst + " pixels", worst < 2.5);
        }
    }

    /** Widest, in an EX5: more than nine tenths of the screen show something; the rest is the arc above. */
    @Test public void widestFillsTheScreen() {
        for (String c : CAMERAS) {
            float[] g = view(c, StraightRules.WIDEST).grid(lens());
            assertTrue(StraightView.leaves(g));
            int in = 0, n = 0;
            for (int j = 0; j <= StraightView.ROWS; j++) for (int i = 0; i <= StraightView.COLS; i++, n += StraightView.FLOATS) {
                boolean there = g[n + 2] >= 0 && g[n + 2] <= 1 && g[n + 3] >= 0 && g[n + 3] <= 1;
                if (there) in++;
                else assertTrue(c + ": a hole at " + i + ", " + j, j < StraightView.ROWS / 7);
            }
            assertTrue(c + " " + in, in > 0.93 * g.length / StraightView.FLOATS);
        }
    }

    /** Another car has no "Widest": nobody knows where its body begins in the picture. */
    @Test public void whatThereIsToChoose() {
        assertEquals(5, StraightRules.amounts(true).length);
        org.junit.Assert.assertArrayEquals(new int[]{0, 1, 2, 4}, StraightRules.amounts(false));
        assertEquals(StraightRules.EVERYTHING, StraightRules.amount(false, StraightRules.WIDEST));
        assertEquals(StraightRules.WIDEST, StraightRules.amount(true, StraightRules.WIDEST));
        assertEquals(StraightRules.EVERYTHING, StraightRules.amount(true, 99));
    }

    @Test public void theTurnSignalWindowStaysAsItIs() {
        for (String c : new String[]{"left", "right"}) {
            float[] a = StraightRules.view(true, c, StraightRules.MIRROR, StraightRules.WIDEST, new StraightRules.Fine()).grid(lens());
            org.junit.Assert.assertArrayEquals(a, StraightRules.view(true, c, StraightRules.MIRROR, StraightRules.EVERYTHING, new StraightRules.Fine()).grid(lens()), 0);
        }
    }

    @Test public void theBackdropIsCalmAndDark() {
        int[] px = new int[32 * 20];
        for (int i = 0; i < px.length; i++) px[i] = i % 32 < 16 ? 0xFFFFFFFF : 0xFF2060C0;
        int[] b = Backdrop.colours(px, 32, 20);
        for (int i = 0; i < b.length; i++) {
            assertEquals(255, b[i] >>> 24);
            assertTrue((b[i] >> 8 & 255) < 165);
            if (i % 32 > 0) assertTrue(Math.abs((b[i] >> 8 & 255) - (b[i - 1] >> 8 & 255)) < 20);
        }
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
