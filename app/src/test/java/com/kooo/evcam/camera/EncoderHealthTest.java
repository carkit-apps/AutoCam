package com.kooo.evcam.camera;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** The recorder's health check (the "-2" files). */
public class EncoderHealthTest {
    private static EncoderHealth longRunning() {
        EncoderHealth h = new EncoderHealth();
        h.encoderCreated();
        h.fileOpened();
        h.fileStarted();
        for (int i = 0; i < 12811; i++) {
            h.frame(true);
        }
        return h;
    }

    @Test
    public void checkBetweenOpeningAFileAndTheFirstOutputIsNoFailure() {
        EncoderHealth h = longRunning();
        h.encoderCreated();
        h.fileOpened();
        assertNull(h.problem());      // the check ran 15 ms after the file was opened
        h.frame(false);
        h.frame(false);
        assertNull(h.problem());
        h.fileStarted();
        h.frame(true);
        assertNull(h.problem());
        assertTrue(h.delivering());
    }

    @Test
    public void deadEncoderIsCaught() {
        EncoderHealth h = longRunning();
        h.encoderCreated();
        h.fileOpened();
        for (int i = 0; i < EncoderHealth.MAX_FRAMES_WITHOUT_OUTPUT; i++) {
            h.frame(false);
        }
        assertNull(h.problem());
        h.frame(false);
        assertNotNull(h.problem());
        assertFalse(h.delivering());
    }

    @Test
    public void encoderThatStopsInTheMiddleOfAFileIsCaught() {
        EncoderHealth h = longRunning();
        for (int i = 0; i <= EncoderHealth.MAX_FRAMES_WITHOUT_OUTPUT; i++) {
            h.frame(false);
        }
        assertEquals("no encoder output for 31 frames", h.problem());
    }

    @Test
    public void rebuildThatWaitedFindsTheEncoderHealthyAgain() {
        EncoderHealth h = longRunning();
        h.encoderCreated();
        h.fileOpened();
        for (int i = 0; i <= EncoderHealth.MAX_FRAMES_WITHOUT_OUTPUT; i++) {
            h.frame(false);
        }
        assertNotNull(h.problem());   // the check asks for a rebuild
        h.fileStarted();              // and the output comes before the rebuild runs
        h.frame(true);
        assertNull(h.problem());
        assertTrue(h.delivering());
    }

    @Test
    public void framesWithoutOutputDoNotCarryOverToTheNextFile() {
        EncoderHealth h = longRunning();
        for (int i = 0; i < 25; i++) {
            h.frame(false);
        }
        h.fileOpened();
        for (int i = 0; i < 10; i++) {
            h.frame(false);
        }
        assertNull(h.problem());
    }

    @Test
    public void brokenEncoderStaysBrokenUntilReplaced() {
        EncoderHealth h = longRunning();
        h.broken("the encoder is in an invalid state");
        assertEquals("the encoder is in an invalid state", h.problem());
        h.fileOpened();
        assertTrue(h.isBroken());
        h.encoderCreated();           // a file switch replaces the encoder: no second rebuild
        assertNull(h.problem());
    }
}
