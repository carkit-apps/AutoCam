package com.kooo.evcam.camera;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/** The head unit's channels: 18 right, 19 rear, 20 front, 21 left for apps; 6, 7, 8 and 16 for the car's 360 view. */
public class CameraLayoutTest {
    private static final Set<String> NONE = Collections.emptySet();
    private static final String[] ALL = {"16", "18", "19", "20", "21", "6", "7", "8"};

    private static String[] ids(int n) { String[] r = new String[n]; for (int i = 0; i < n; i++) r[i] = "" + i; return r; }
    private static String[] order(String front, String back, String left, String right) { return new String[]{front, back, left, right}; }
    private static Set<String> set(String... s) { return new HashSet<>(Arrays.asList(s)); }

    /** What the picture of each position is, when the car lists these channels. */
    private static String[] channels(String... listed) {
        String[] a = CameraLayout.automatic(ids(listed.length), NONE);
        for (int i = 0; i < 4; i++) a[i] = listed[Integer.parseInt(a[i])];
        return a;
    }

    @Test public void theUsualStart() {
        assertArrayEquals(order("2", "1", "3", "0"), CameraLayout.automatic(ids(4), NONE));
        assertArrayEquals(order("20", "19", "21", "18"), channels("18", "19", "20", "21"));
    }

    @Test public void the360ViewWasLate() {
        assertArrayEquals(order("3", "2", "4", "1"), CameraLayout.automatic(ids(8), NONE));
        assertArrayEquals(order("20", "19", "21", "18"), channels(ALL));
        assertArrayEquals("only its last channel was still free", order("20", "19", "21", "18"), channels("16", "18", "19", "20", "21"));
        assertArrayEquals(order("20", "19", "21", "18"), channels("16", "18", "19", "20", "21", "8"));
        assertArrayEquals(order("20", "19", "21", "18"), channels("16", "18", "19", "20", "21", "7", "8"));
    }

    @Test public void fewerThanFour() { for (int n = 0; n < 4; n++) assertNull(CameraLayout.automatic(ids(n), NONE)); }

    @Test public void aRefusedCameraMovesTheBlockOnlyWhereThatCanBeRight() {
        assertFalse("four listed: there is no other block", CameraLayout.moves(ids(4), NONE, "0"));
        for (String id : ids(8)) assertFalse("all eight listed: known for certain", CameraLayout.moves(ids(8), NONE, id));
        assertTrue("five, the odd one at the end", CameraLayout.moves(ids(5), NONE, "4"));
        assertArrayEquals(order("2", "1", "3", "0"), CameraLayout.automatic(ids(5), set("4")));
        assertFalse("in the middle: that camera is held, the others are right", CameraLayout.moves(ids(5), NONE, "2"));
        assertTrue("six, two odd ones first", CameraLayout.moves(ids(6), NONE, "1"));
        assertArrayEquals(order("4", "3", "5", "2"), CameraLayout.automatic(ids(6), set("0", "1")));
        assertFalse("not one of the four", CameraLayout.moves(ids(6), NONE, "5"));
    }

    @Test public void itAlwaysEnds() {
        for (int n = 4; n <= 12; n++) {
            Set<String> refused = new HashSet<>();
            int moves = 0;
            for (boolean again = true; again; ) {
                again = false;
                for (String id : CameraLayout.automatic(ids(n), refused)) if (CameraLayout.moves(ids(n), refused, id)) { refused.add(id); moves++; again = true; break; }
                assertTrue(moves <= n);
            }
        }
    }

    @Test public void aCabinCameraIsLeftOut() {
        assertArrayEquals(new String[]{"1", "2", "3", "4"}, CameraLayout.sameKind(ids(5), new String[]{"a", "b", "b", "b", "b"}));
        assertArrayEquals("no four alike: all of them", ids(5), CameraLayout.sameKind(ids(5), new String[]{"a", "a", "b", "b", "b"}));
        assertArrayEquals(ids(8), CameraLayout.sameKind(ids(8), new String[]{"b", "b", "b", "b", "b", "b", "b", "b"}));
    }

    @Test public void chosenByHand() {
        String[] now = order("3", "2", "4", "1");
        assertArrayEquals("a free one", order("3", "2", "4", "6"), CameraLayout.swapped(now, 3, "6"));
        assertArrayEquals("one in use: swapped", order("4", "2", "3", "1"), CameraLayout.swapped(now, 0, "4"));
        assertArrayEquals(now, CameraLayout.swapped(now, 0, "3"));
        assertArrayEquals(now, CameraLayout.saved("3,2,4,1", ids(8)));
        assertNull("not listed any more", CameraLayout.saved("3,2,4,1", ids(4)));
        assertNull(CameraLayout.saved("3,3,4,1", ids(8)));
        assertNull(CameraLayout.saved("3,2", ids(8)));
        assertNull(CameraLayout.saved(null, ids(8)));
    }
}
