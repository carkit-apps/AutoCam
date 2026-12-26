package com.kooo.evcam.ui.media;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.io.File;
import java.util.Calendar;
import java.util.List;

/** AutoCam 1.1.0: the lists of videos and photos. */
public class MediaGroupTest {
    @Test public void names() {
        assertArrayEquals(new String[]{"20261221_180350", "front"}, MediaGroup.parts("20261221_180350_front.mp4"));
        assertArrayEquals(new String[]{"20261221_180350-2", "back"}, MediaGroup.parts("20261221_180350-2_back.mp4"));
        assertArrayEquals(new String[]{"holiday_film", ""}, MediaGroup.parts("holiday_film.mp4"));
    }

    @Test public void groupsNewestFirstCamerasInOrder() {
        List<MediaGroup> l = MediaGroup.group(new File[]{new File("20261221_180350_right.mp4"), new File("20261221_180350_front.mp4"),
                new File("20261221_180450_back.mp4"), new File("20261221_180350_back.mp4"), new File("20261220_235959_front.mp4")});
        assertEquals(3, l.size());
        assertEquals("20261221_180450", l.get(0).key);
        MediaGroup g = l.get(1);
        assertEquals(3, g.count());
        assertEquals("20261221_180350_front.mp4", g.cover().getName());
        assertEquals("20261221_180350_back.mp4", g.inOrder().get(1).getName());
        assertEquals("20261220_235959", l.get(2).key);
        assertEquals(0, MediaGroup.group(null).size());
    }

    @Test public void aSecondPieceGoesWithTheOtherCameras() {
        List<MediaGroup> l = MediaGroup.group(new File[]{new File("20261221_142545-2_left.mp4"), new File("20261221_142545_front.mp4"),
                new File("20261221_142545_back.mp4"), new File("20261221_142545_right.mp4"), new File("20261221_142545-2_front.mp4")});
        assertEquals(2, l.size());
        MediaGroup whole = l.get(0).count() == 4 ? l.get(0) : l.get(1);
        assertEquals("20261221_142545", whole.key);
        assertEquals("20261221_142545-2_left.mp4", whole.file("left").getName());
        assertEquals("20261221_142545_front.mp4", whole.file("front").getName());
        assertEquals("holiday-film", MediaGroup.moment("holiday-film"));
    }

    @Test public void days() {
        Calendar c = Calendar.getInstance();
        c.set(2026, Calendar.DECEMBER, 22, 0, 30, 0);
        long now = c.getTimeInMillis();
        assertEquals("Today", MediaGroup.dayName(now - 60_000, now));
        assertEquals("Yesterday", MediaGroup.dayName(now - 3_600_000, now));
        assertEquals("Sunday 20 December", MediaGroup.dayName(now - 25 * 3_600_000L, now));
        assertEquals("Monday 22 December 2025", MediaGroup.dayName(now - 365 * 86_400_000L, now));
    }

    @Test public void length() {
        assertEquals("0:58", MediaList.length(58_200));
        assertEquals("12:04", MediaList.length(724_000));
    }

    /** 1.2.0: playing on into the next recording. */
    @Test public void theSameDriveGoesOn() {
        List<MediaGroup> l = MediaGroup.group(new File[]{new File("20261222_140000_front.mp4"), new File("20261222_140101_front.mp4"),
                new File("20261222_140230_front.mp4"), new File("20261222_150000_front.mp4")});
        MediaGroup a = l.get(3), b = l.get(2), c = l.get(1), later = l.get(0);
        org.junit.Assert.assertTrue(b.follows(a, 60_700));
        org.junit.Assert.assertTrue("a short stop", c.follows(b, 60_000));
        org.junit.Assert.assertFalse("another drive", later.follows(c, 60_000));
        org.junit.Assert.assertFalse("backwards", a.follows(b, 60_000));
    }
}
