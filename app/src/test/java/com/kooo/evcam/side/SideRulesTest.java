package com.kooo.evcam.side;

import static com.kooo.evcam.side.SideRules.BOTH;
import static com.kooo.evcam.side.SideRules.LEFT;
import static com.kooo.evcam.side.SideRules.NONE;
import static com.kooo.evcam.side.SideRules.RIGHT;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** AutoCam 1.1.0: when which side camera is on the screen. */
public class SideRulesTest {
    private final SideRules.Settings s = new SideRules.Settings();
    private final SideRules.Now n = new SideRules.Now();

    private int at(long t) { return SideRules.want(s, n, t); }

    @Test public void offMeansNothing() {
        SideRules.onTurn(n, SideRules.TURN_LEFT, 1000);
        assertEquals(NONE, at(1000));
    }

    @Test public void oneWindowForAWholeIndicatingAsTheCarSendsIt() {
        s.on = true;
        s.stayS = 3;
        long t = 10_000;
        for (int i = 0; i < 12; i++) {                    // on, off, on, off ... every 0.4 s
            SideRules.onTurn(n, i % 2 == 0 ? SideRules.TURN_RIGHT : SideRules.TURN_OFF, t);
            assertEquals("at " + t, RIGHT, at(t));
            assertEquals(RIGHT, at(t + 399));
            t += 400;
        }
        long off = t - 400;                                 // the last "off"
        assertEquals(RIGHT, at(off + 2_999));
        assertEquals(NONE, at(off + 3_000));
    }

    @Test public void changingSidesShowsTheNewSideAtOnce() {
        s.on = true;
        SideRules.onTurn(n, SideRules.TURN_LEFT, 1000);
        assertEquals(LEFT, at(1000));
        SideRules.onTurn(n, SideRules.TURN_OFF, 1400);
        SideRules.onTurn(n, SideRules.TURN_RIGHT, 1600);
        assertEquals(RIGHT, at(1600));
    }

    @Test public void bothSidesWhenChosen() {
        s.on = true;
        s.both = true;
        assertEquals(NONE, at(500));
        SideRules.onTurn(n, SideRules.TURN_LEFT, 1000);
        assertEquals(BOTH, at(1000));
    }

    @Test public void allTheTime() {
        s.on = true;
        s.always = true;
        assertEquals(BOTH, at(1));
        n.inReverse = true;
        assertEquals(NONE, at(1));
    }

    @Test public void neverInReverseNorOverThe360ViewNotEvenATry() {
        s.on = true;
        s.always = true;
        n.trySides = BOTH;
        n.tryUntil = 9_999;
        SideRules.onTurn(n, SideRules.TURN_LEFT, 1000);
        n.inReverse = true;
        assertEquals(NONE, at(1000));
        n.inReverse = false;
        n.view360 = true;
        assertEquals(NONE, at(1000));
        n.view360 = false;
        assertEquals(BOTH, at(1000));
    }

    @Test public void notOverAutoCamItselfExceptATry() {
        s.on = true;
        n.appInFront = true;
        SideRules.onTurn(n, SideRules.TURN_LEFT, 1000);
        assertEquals(NONE, at(1000));
        n.trySides = RIGHT;
        n.tryUntil = 6000;
        assertEquals(RIGHT, at(5999));
        assertEquals(NONE, at(6000));
    }

    @Test public void doorsOnlyInParkAndOnlyWhenChosen() {
        s.on = true;
        n.inPark = true;
        SideRules.onDoors(n, true, false, 1000);
        assertEquals(NONE, at(1000));
        s.doors = true;
        assertEquals(LEFT, at(1000));
        n.inPark = false;
        assertEquals(NONE, at(1000));
        n.inPark = true;
        SideRules.onDoors(n, true, true, 2000);
        assertEquals(BOTH, at(2000));
        SideRules.onDoors(n, false, false, 3000);
        assertEquals(BOTH, at(5999));
        assertEquals(NONE, at(6000));
    }

    @Test public void aLostLinkEndsItAfterTheUsualTime() {
        s.on = true;
        SideRules.onTurn(n, SideRules.TURN_LEFT, 1000);
        SideRules.onLinkLost(n, 60_000);
        assertEquals(LEFT, at(60_500));
        assertEquals(NONE, at(63_000));
    }

    @Test public void placesStayOnTheScreen() {
        int[] l = SideRules.defaultPlace(LEFT, 2560, 1600, 800, 600), r = SideRules.defaultPlace(RIGHT, 2560, 1600, 800, 600);
        assertEquals(32, l[0]);
        assertEquals(2560 - 800 - 32, r[0]);
        assertEquals(l[1], r[1]);
        assertArrayEquals(new int[]{0, 1000}, SideRules.keepOnScreen(-50, 1500, 2560, 1600, 800, 600));
    }

    @Test public void thePictureFillsTheWindow() {
        assertEquals(1f, SideRules.fill(800, 600, 800, 600, 0), 1e-4);
        assertEquals(800f / 600f, SideRules.fill(800, 600, 800, 600, 90), 1e-4);
        assertTrue(SideRules.fill(800, 600, 800, 600, 10) > 1f);
    }

    /** The car's own view: full, nothing of ours; at the left with the turn signal, our left window goes next to it. */
    @Test public void neverOnTheCarsOwnView() {
        s.on = true;
        SideRules.onTurn(n, SideRules.TURN_LEFT, 1000);
        n.carView = CarView.HALF;
        assertEquals(LEFT, at(1000));
        n.carView = CarView.FULL;
        assertEquals(NONE, at(1000));

        int[] left = {32, 940, 800, 500}, right = {1728, 940, 800, 500};
        assertArrayEquals(new int[]{828, 940, 800, 500}, SideRules.beside(left, null, 2560, 480));
        assertArrayEquals(right, SideRules.beside(right, null, 2560, 480));
        // large windows, both of them: the left one gets smaller, its lower edge stays
        assertArrayEquals(new int[]{828, 910, 720, 450}, SideRules.beside(new int[]{32, 860, 800, 500}, new int[]{1568, 860, 960, 600}, 2560, 480));
        // no room left
        assertEquals(null, SideRules.beside(new int[]{32, 640, 1280, 800}, new int[]{1248, 640, 1280, 800}, 2560, 480));
        // out of its way already
        int[] middle = {900, 100, 800, 500};
        assertArrayEquals(middle, SideRules.beside(middle, null, 2560, 480));
    }

    // ---- 1.5.0: the car's own view when indicating

    private static SideRules.Settings closed() { SideRules.Settings s = new SideRules.Settings(); s.on = true; s.closedWithCar = true; return s; }

    @Test public void nothingWhileTheCarShowsItsView() {
        SideRules.Now n = new SideRules.Now();
        SideRules.onTurn(n, SideRules.TURN_LEFT, 10_000);
        n.carView = CarView.HALF;
        assertEquals(SideRules.NONE, SideRules.want(closed(), n, 10_900));
        n.carView = CarView.HIDDEN;      // faster than the car allows: its view goes, ours comes
        assertEquals(SideRules.LEFT, SideRules.want(closed(), n, 11_300));
        SideRules.Settings s = closed(); s.closedWithCar = false; n.carView = CarView.HALF;
        assertEquals(SideRules.LEFT, SideRules.want(s, n, 11_300));
        s = closed(); s.always = true;   // both, all the time: next to it, as before
        assertEquals(SideRules.BOTH, SideRules.want(s, n, 11_300));
    }

    @Test public void waitsForTheCarsViewOnlyWhereItMayCome() {
        SideRules.Now n = new SideRules.Now();
        n.carViewExpected = true;
        SideRules.onTurn(n, SideRules.TURN_RIGHT, 10_000);
        assertEquals(SideRules.NONE, SideRules.want(closed(), n, 10_399));
        assertEquals(SideRules.RIGHT, SideRules.want(closed(), n, 10_400));
        SideRules.onTurn(n, SideRules.TURN_OFF, 10_450);     // blinking on does not start the wait again
        SideRules.onTurn(n, SideRules.TURN_RIGHT, 10_850);
        assertEquals(SideRules.RIGHT, SideRules.want(closed(), n, 10_851));
        SideRules.onTurn(n, SideRules.TURN_LEFT, 11_000);    // the other side does
        assertEquals(SideRules.NONE, SideRules.want(closed(), n, 11_100));
        n.carViewExpected = false;       // fast, switched off, or a car that does not tell
        assertEquals(SideRules.LEFT, SideRules.want(closed(), n, 11_100));
    }
}
