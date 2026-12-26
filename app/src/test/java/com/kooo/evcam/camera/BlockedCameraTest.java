package com.kooo.evcam.camera;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class BlockedCameraTest {
    @Test public void onlyTheFaultThatWasSeen() {
        assertTrue(BlockedCamera.means(true, 3, 3));
        assertFalse("a hiccup", BlockedCamera.means(true, 2, 3));
        assertFalse("every camera refused: something else", BlockedCamera.means(true, 9, 0));
        assertFalse("another car", BlockedCamera.means(false, 9, 3));
    }

    @Test public void onceInParkWithNothingGoingOn() {
        assertTrue(BlockedCamera.may(true, false, false, false, false));
        assertFalse("driving", BlockedCamera.may(false, false, false, false, false));
        assertFalse("recording", BlockedCamera.may(true, true, false, false, false));
        assertFalse("a camera window", BlockedCamera.may(true, false, true, false, false));
        assertFalse("done since the start", BlockedCamera.may(true, false, false, true, false));
        assertFalse("tried in this P", BlockedCamera.may(true, false, false, false, true));
    }
}
