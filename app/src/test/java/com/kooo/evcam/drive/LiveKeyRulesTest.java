package com.kooo.evcam.drive;

import static com.kooo.evcam.drive.LiveKeyRules.Action.CLOSE;
import static com.kooo.evcam.drive.LiveKeyRules.Action.NOTHING;
import static com.kooo.evcam.drive.LiveKeyRules.Action.OPEN;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** AutoCam 1.1.0: the steering-wheel key and the large camera view. */
public class LiveKeyRulesTest {
    private static final int D = DriveSignalSource.GEAR_DRIVE, P = DriveSignalSource.GEAR_PARK, R = DriveSignalSource.GEAR_REVERSE;

    @Test public void opensAboveTheSpeedOnly() {
        assertEquals(NOTHING, LiveKeyRules.onKey(false, D, false, 29.9f, 30));
        assertEquals(OPEN, LiveKeyRules.onKey(false, D, false, 30f, 30));
        assertEquals(OPEN, LiveKeyRules.onKey(false, D, false, 110f, 30));
    }

    @Test public void atAnySpeedNeedsNoSpeed() {
        assertEquals(OPEN, LiveKeyRules.onKey(false, P, false, Float.NaN, 0));
        assertEquals(NOTHING, LiveKeyRules.onKey(false, D, false, Float.NaN, 30));
    }

    @Test public void thePressAfterThatClosesAtAnySpeed() {
        assertEquals(CLOSE, LiveKeyRules.onKey(true, D, false, 5f, 30));
        assertEquals(CLOSE, LiveKeyRules.onKey(true, D, false, Float.NaN, 30));
    }

    @Test public void neverInReverseNorOverThe360View() {
        for (boolean onScreen : new boolean[]{false, true}) for (int min : new int[]{0, 30}) {
            assertEquals(NOTHING, LiveKeyRules.onKey(onScreen, R, false, 60f, min));
            assertEquals(NOTHING, LiveKeyRules.onKey(onScreen, D, true, 60f, min));
            assertEquals(NOTHING, LiveKeyRules.onKey(onScreen, 0, false, 60f, min));      // gear not known: it could be R
        }
        assertTrue(LiveKeyRules.largeViewMustClose(R, false));
        assertTrue(LiveKeyRules.largeViewMustClose(D, true));
        assertFalse(LiveKeyRules.largeViewMustClose(D, false));
    }

    @Test public void onePushIsOnePress() {
        LiveKeyRules.Presses k = new LiveKeyRules.Presses();
        k.onLink(1000);
        assertFalse(k.onValue(0, 1100));                              // the state when the link came up
        assertTrue(k.onValue(1, 5000));
        assertFalse(k.onValue(3, 5200));
        assertFalse(k.onValue(2, 5210));
        assertFalse(k.onValue(0, 5220));
        assertTrue(k.onValue(1, 5900));                               // a second push soon after
        assertFalse(k.onValue(0, 6000));
    }

    @Test public void aLateClickStillBelongsToItsPress() {
        LiveKeyRules.Presses k = new LiveKeyRules.Presses();
        k.onLink(1000);
        assertFalse(k.onValue(0, 1100));
        assertTrue(k.onValue(1, 5000));
        assertFalse(k.onValue(3, 7700));                              // AutoCam was busy closing the cameras
        assertFalse(k.onValue(2, 7750));
        assertFalse(k.onValue(0, 7800));
        assertTrue(k.onValue(1, 8000));
    }

    @Test public void theFirstPressCountsEvenIfTheCarNeverSentAStateBefore() {
        LiveKeyRules.Presses k = new LiveKeyRules.Presses();
        k.onLink(1000);
        assertTrue(k.onValue(1, 60_000));
        k.onLink(70_000);
        assertFalse(k.onValue(1, 70_200));                            // held or left over while the link came up
    }

    @Test public void aCarThatTellsClicksOnly() {
        LiveKeyRules.Presses k = new LiveKeyRules.Presses();
        k.onLink(0);
        k.onValue(0, 100);
        assertTrue(k.onValue(3, 9000));
        assertFalse(k.onValue(0, 9050));
        assertTrue(k.onValue(3, 9900));
    }

    @Test public void theStoredSpeedFitsTheSlider() {
        assertEquals(30, LiveKeyRules.toKmh(8.34f));                  // EVCam's default
        assertEquals(0, LiveKeyRules.toKmh(0f));
        assertEquals(10, LiveKeyRules.toKmh(0.5f));                   // low, but not "at any speed"
        for (int s : LiveKeyRules.MIN_KMH) assertEquals(s, LiveKeyRules.toKmh(LiveKeyRules.toMetresPerSecond(s)));
    }
}
