package com.kooo.evcam.ui;

import static org.junit.Assert.assertEquals;

import com.kooo.evcam.ui.kit.Kit;

import org.junit.Test;

/** AutoCam 1.1.0: numbers, times and typography. */
public class WordsTest {
    @Test public void durations() {
        assertEquals("10 s", Words.duration(10));
        assertEquals("2 min", Words.duration(120));
        assertEquals("1 min 30 s", Words.duration(90));
    }

    @Test public void sizes() {
        assertEquals("–", Words.size(-1));
        assertEquals("0\u00A0MB", Words.size(0));
        assertEquals("512\u00A0KB", Words.size(512 * 1024));
        assertEquals("850\u00A0MB", Words.size(850L << 20));
        assertEquals("9.4\u00A0GB", Words.size((long) (9.4 * (1L << 30))));
        assertEquals("120\u00A0GB", Words.size(120L << 30));
    }

    @Test public void captions() {
        assertEquals("Front camera, 1 of 4", Words.caption("20261221_180350_front.mp4", 0, 4));
        assertEquals("Rear camera", Words.caption("20261221_180350_back.jpg", 0, 1));
    }

    @Test public void quotes() {
        assertEquals("the car\u2019s \u201CPause at home\u201D", Kit.nice("the car's \"Pause at home\"").toString());
        assertEquals("(\u201Cx\u201D)", Kit.nice("(\"x\")").toString());
    }
}
