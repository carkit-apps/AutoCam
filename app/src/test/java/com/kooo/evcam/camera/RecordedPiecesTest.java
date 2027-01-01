package com.kooo.evcam.camera;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** What a deleted, empty file cost, and how it is said. */
public class RecordedPiecesTest {
    @Test
    public void emptyFirstPieceThatGoesOnInASecondFileCostsNothing() {
        RecordedPieces p = new RecordedPieces();
        p.start("a_left.mp4", 0);
        p.next("b_left.mp4", 60_000, false);
        p.next("b_left-2.mp4", 63_200, true);
        p.close(120_000);
        assertEquals(0, p.lostSeconds(Collections.singletonList("b_left.mp4"), 120_000));
    }

    @Test
    public void lostFileCountsItsWholeTime() {
        RecordedPieces p = new RecordedPieces();
        p.start("a_left.mp4", 0);
        p.next("b_left.mp4", 60_000, false);
        assertEquals(60, p.lostSeconds(Collections.singletonList("a_left.mp4"), 61_000));
        p.close(72_400);
        assertEquals(12, p.lostSeconds(Collections.singletonList("b_left.mp4"), 90_000));
        assertEquals(72, p.lostSeconds(Arrays.asList("a_left.mp4", "b_left.mp4"), 90_000));
    }

    @Test
    public void fileOpenedRightBeforeAStopCostsNothing() {
        RecordedPieces p = new RecordedPieces();
        p.start("a_left.mp4", 0);
        p.next("b_left.mp4", 60_000, false);
        p.close(60_300);
        assertEquals(0, p.lostSeconds(Collections.singletonList("b_left.mp4"), 60_300));
    }

    @Test
    public void message() {
        Map<String, Integer> lost = new LinkedHashMap<>();
        lost.put("Left", 12);
        assertEquals("Left camera: about 12 s of recording lost", RecordedPieces.message(lost));
        lost.put("Rear", 14);
        assertEquals("Left and rear cameras: about 14 s of recording lost", RecordedPieces.message(lost));
        lost.put("Front", 180);
        assertEquals("Left, rear and front cameras: about 3 min of recording lost", RecordedPieces.message(lost));
    }
}
