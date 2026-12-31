package com.kooo.evcam.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

/** AutoCam 1.1.0: the maths of the home map. The place is a public one (the Eiffel Tower). */
public class HomeMapTest {
    private static final double LAT = 48.85837, LON = 2.29448;

    @Test public void knownTile() {
        // the slippy map's own formula: zoom 16 has the tower in tile 33185 / 22545
        assertEquals(33185, (int) HomeMap.tileX(LON, 16));
        assertEquals(22545, (int) HomeMap.tileY(LAT, 16));
        assertEquals(0, (int) HomeMap.tileX(-180, 5));
        assertEquals(0, (int) HomeMap.tileY(89, 5));
    }

    @Test public void scaleOnTheGround() {
        assertEquals(156543.03, HomeMap.metresPerPixel(0, 0), 0.01);
        assertEquals(1.57, HomeMap.metresPerPixel(LAT, 16), 0.01);
    }

    @Test public void theRadiusFitsAndTheZoomIsAsCloseAsPossible() {
        for (float r : new float[]{30, 75, 200, 500, 2000}) {
            int z = HomeMap.zoomFor(LAT, r, 700, 2);
            double px = 2 * r / HomeMap.metresPerPixel(LAT, z) * 2;
            assertTrue(r + " m: " + px, px < 700);
            assertTrue(z == HomeMap.MAX_ZOOM || px > 250);
        }
    }

    @Test public void fewTilesAndTheyCoverTheView() {
        for (int z = 3; z <= 18; z++) {
            List<int[]> t = HomeMap.tilesFor(LAT, LON, z, 1500, 700, 2);
            assertTrue(t.size() >= 6 && t.size() <= HomeMap.MAX_TILES);
            int cx = (int) HomeMap.tileX(LON, z), cy = (int) HomeMap.tileY(LAT, z);
            boolean middle = false;
            for (int[] a : t) if (a[0] == cx && a[1] == cy) middle = true;
            assertTrue(middle);
        }
        // at the edge of the world only the tiles that exist
        for (int[] a : HomeMap.tilesFor(0, -179.99, 3, 1500, 700, 2)) assertTrue(a[0] >= 0 && a[0] < 8);
    }
}
