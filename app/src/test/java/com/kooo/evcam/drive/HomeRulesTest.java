package com.kooo.evcam.drive;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;

/** EVCam Car car5: the "at home" rules, on the desk. Made-up places (no real address). */
public class HomeRulesTest {
    private static final double LAT = 48.0, LON = 11.0;
    /** About 1 m of latitude in degrees. */
    private static final double M = 1.0 / 111_195;
    private static final long NOW = 1_800_000_000_000L;

    private static HomeRules.Config cfg(String wifi, boolean place) {
        HomeRules.Config c = new HomeRules.Config();
        c.wifiName = wifi;
        if (place) { c.lat = LAT; c.lon = LON; c.by = HomeRules.BY_BUTTON; }
        return c;
    }

    private static HomeRules.Fix fixAt(double northM, float acc, long at) {
        return new HomeRules.Fix(LAT + northM * M, LON, acc, at);
    }

    private static final long NB = NOW - HomeRules.FIX_MAX_AGE_MS;

    @Test public void nothingSetIsUnknown() {
        HomeRules.Verdict v = HomeRules.decide(cfg("", false), new HomeRules.Wifi("homenet", HomeRules.PSK), fixAt(0, 5, NOW), NB);
        assertEquals(HomeRules.UNKNOWN, v.value);
        assertFalse(v.home());
    }

    @Test public void homeWifiWithPassword() {
        HomeRules.Verdict v = HomeRules.decide(cfg("homenet", false), new HomeRules.Wifi("\"homenet\"", HomeRules.PSK), null, NB);
        assertTrue(v.home());
        assertTrue(v.byWifi);
        assertEquals(HomeRules.HOME, HomeRules.decide(cfg("homenet", false), new HomeRules.Wifi("homenet", HomeRules.SAE), null, NB).value);
        assertEquals(HomeRules.HOME, HomeRules.decide(cfg(" homenet ", false), new HomeRules.Wifi("homenet", HomeRules.EAP), null, NB).value);
    }

    @Test public void homeWifiNameWithoutPasswordDoesNotCount() {
        for (String sec : new String[] { HomeRules.OPEN, HomeRules.OWE, HomeRules.WEP, null }) {
            HomeRules.Verdict v = HomeRules.decide(cfg("homenet", false), new HomeRules.Wifi("homenet", sec), null, NB);
            assertEquals("security " + sec, HomeRules.UNKNOWN, v.value);
        }
    }

    @Test public void openAllowedOnlyForTest() {
        HomeRules.Config c = cfg("homenet", false);
        c.allowOpenForTest = true;
        assertTrue(HomeRules.decide(c, new HomeRules.Wifi("homenet", HomeRules.OPEN), null, NB).home());
        assertFalse(HomeRules.decide(c, new HomeRules.Wifi("homenet", HomeRules.WEP), null, NB).home());
    }

    @Test public void otherWifiHiddenNameOrNoWifi() {
        HomeRules.Config c = cfg("homenet", false);
        assertEquals(HomeRules.UNKNOWN, HomeRules.decide(c, new HomeRules.Wifi("cafe", HomeRules.PSK), null, NB).value);
        assertEquals(HomeRules.UNKNOWN, HomeRules.decide(c, new HomeRules.Wifi("", null), null, NB).value);
        assertEquals(HomeRules.UNKNOWN, HomeRules.decide(c, new HomeRules.Wifi(), null, NB).value);
        assertEquals(HomeRules.UNKNOWN, HomeRules.decide(c, null, null, NB).value);
        assertEquals(HomeRules.UNKNOWN, HomeRules.decide(c, new HomeRules.Wifi("Homenet", HomeRules.PSK), null, NB).value);
    }

    @Test public void placeWithinRadius() {
        HomeRules.Config c = cfg("", true);
        HomeRules.Verdict v = HomeRules.decide(c, null, fixAt(149, 10, NOW), NB);
        assertTrue(v.home());
        assertTrue(v.byPlace);
        assertEquals(149, v.distanceM, 1.0);
        HomeRules.Verdict out = HomeRules.decide(c, null, fixAt(152, 10, NOW), NB);
        assertEquals(HomeRules.AWAY, out.value);
        c.radiusM = 300;
        assertTrue(HomeRules.decide(c, null, fixAt(250, 10, NOW), NB).home());
    }

    @Test public void placeNeedsAUsableFix() {
        HomeRules.Config c = cfg("", true);
        assertEquals(HomeRules.UNKNOWN, HomeRules.decide(c, null, null, NB).value);
        assertEquals(HomeRules.UNKNOWN, HomeRules.decide(c, null, new HomeRules.Fix(), NB).value);
        assertEquals("too old", HomeRules.UNKNOWN, HomeRules.decide(c, null, fixAt(0, 5, NB - 1), NB).value);
        assertEquals("too rough", HomeRules.UNKNOWN, HomeRules.decide(c, null, fixAt(0, 250, NOW), NB).value);
        assertTrue("no accuracy given", HomeRules.decide(c, null, fixAt(0, Float.NaN, NOW), NB).home());
    }

    @Test public void eitherIsEnough() {
        HomeRules.Config c = cfg("homenet", true);
        // away by place, but on the home Wi-Fi: home (the Wi-Fi is the stronger sign)
        assertTrue(HomeRules.decide(c, new HomeRules.Wifi("homenet", HomeRules.PSK), fixAt(500, 10, NOW), NB).home());
        // at the place, Wi-Fi off: home
        assertTrue(HomeRules.decide(c, new HomeRules.Wifi(), fixAt(20, 10, NOW), NB).home());
        // away and not on it
        assertEquals(HomeRules.AWAY, HomeRules.decide(c, new HomeRules.Wifi("cafe", HomeRules.PSK), fixAt(500, 10, NOW), NB).value);
    }

    @Test public void learnOnlyInParkOnHomeWifiWithAGoodFresFix() {
        HomeRules.Config c = cfg("homenet", false);
        HomeRules.Wifi home = new HomeRules.Wifi("homenet", HomeRules.PSK);
        assertNull("not in P", HomeRules.learn(c, home, fixAt(0, 10, NOW), false, NOW));
        assertNull("not on the home Wi-Fi", HomeRules.learn(c, new HomeRules.Wifi("cafe", HomeRules.PSK), fixAt(0, 10, NOW), true, NOW));
        assertNull("open copy", HomeRules.learn(c, new HomeRules.Wifi("homenet", HomeRules.OPEN), fixAt(0, 10, NOW), true, NOW));
        assertNull("rough", HomeRules.learn(c, home, fixAt(0, 60, NOW), true, NOW));
        assertNull("no accuracy", HomeRules.learn(c, home, fixAt(0, Float.NaN, NOW), true, NOW));
        assertNull("old", HomeRules.learn(c, home, fixAt(0, 10, NOW - HomeRules.FIX_MAX_AGE_MS - 1), true, NOW));
        double[] p = HomeRules.learn(c, home, fixAt(0, 10, NOW), true, NOW);
        assertNotNull(p);
        assertEquals(LAT, p[0], 1e-9);
    }

    @Test public void learnMovesALearntPlaceButNeverAButtonPlace() {
        HomeRules.Config c = cfg("homenet", true);
        HomeRules.Wifi home = new HomeRules.Wifi("homenet", HomeRules.PSK);
        assertNull("set by the button", HomeRules.learn(c, home, fixAt(40, 10, NOW), true, NOW));
        c.by = HomeRules.BY_LEARNT;
        double[] p = HomeRules.learn(c, home, fixAt(40, 10, NOW), true, NOW);
        assertNotNull(p);
        assertEquals(8, HomeRules.meters(LAT, LON, p[0], p[1]), 0.5);        // a fifth of the way
        assertNull("under 5 m: no change", HomeRules.learn(c, home, fixAt(3, 10, NOW), true, NOW));
        double[] far = HomeRules.learn(c, home, fixAt(400, 10, NOW), true, NOW);
        assertNotNull(far);
        assertEquals(400, HomeRules.meters(LAT, LON, far[0], far[1]), 1.0);   // outside the radius: jumps
    }

    @Test public void button() {
        assertEquals(HomeRules.FIX_NO, HomeRules.forButton(null, NOW));
        assertEquals(HomeRules.FIX_NO, HomeRules.forButton(new HomeRules.Fix(), NOW));
        assertEquals(HomeRules.FIX_NO, HomeRules.forButton(fixAt(0, 10, NOW - HomeRules.FIX_MAX_AGE_MS - 1), NOW));
        assertEquals(HomeRules.FIX_NO, HomeRules.forButton(fixAt(0, 150, NOW), NOW));
        assertEquals(HomeRules.FIX_ROUGH, HomeRules.forButton(fixAt(0, 80, NOW), NOW));
        assertEquals(HomeRules.FIX_ROUGH, HomeRules.forButton(fixAt(0, 26, NOW), NOW));
        assertEquals(HomeRules.FIX_GOOD, HomeRules.forButton(fixAt(0, 25, NOW), NOW));
    }

    @Test public void securityParsing() {
        assertEquals(HomeRules.PSK, HomeRules.security("[WPA2-PSK-CCMP][RSN-PSK-CCMP][ESS]"));
        assertEquals(HomeRules.SAE, HomeRules.security("[RSN-SAE-CCMP][ESS]"));
        assertEquals(HomeRules.EAP, HomeRules.security("[WPA2-EAP-CCMP][ESS]"));
        assertEquals(HomeRules.OWE, HomeRules.security("[RSN-OWE-CCMP][ESS]"));
        assertEquals(HomeRules.WEP, HomeRules.security("[WEP][ESS]"));
        assertEquals(HomeRules.OPEN, HomeRules.security("[ESS]"));
        assertNull(HomeRules.security(null));
        assertEquals(HomeRules.OPEN, HomeRules.weakest(Arrays.asList(HomeRules.SAE, HomeRules.OPEN)));
        assertEquals(HomeRules.PSK, HomeRules.weakest(Arrays.asList(HomeRules.SAE, HomeRules.PSK)));
        assertNull(HomeRules.weakest(Arrays.<String>asList()));
    }

    @Test public void radiusClamp() {
        assertEquals(HomeRules.MIN_RADIUS_M, HomeRules.clampRadius(1));
        assertEquals(HomeRules.MAX_RADIUS_M, HomeRules.clampRadius(99_999));
        assertEquals(150, HomeRules.clampRadius(150));
    }

    // ---- AutoCam 1.1.0: the network in use, not just its name

    private static final String AP = "aa:bb:cc:00:00:01", OTHER = "aa:bb:cc:00:00:02", WPA2 = "[WPA2-PSK-CCMP][ESS]";

    private static String[] ap(String name, String address, String caps) { return new String[] { name, address, caps }; }

    @Test
    public void theAccessPointInUseMustBeAmongTheOnesHeard() {
        assertEquals(HomeRules.PSK, HomeRules.connectedSecurity("Home", AP, java.util.Arrays.asList(ap("Home", AP, WPA2), ap("Cafe", OTHER, "[ESS]"))));
        // a hotspot named like home that the last scan did not hear, while the real one was heard: not known, so not home
        assertNull(HomeRules.connectedSecurity("Home", OTHER, java.util.Collections.singletonList(ap("Home", AP, WPA2))));
        assertNull(HomeRules.connectedSecurity("Home", null, java.util.Collections.singletonList(ap("Home", AP, WPA2))));
        assertNull(HomeRules.connectedSecurity("Home", AP, new java.util.ArrayList<String[]>()));
    }

    @Test
    public void anOpenCopyOfTheNameNeverCounts() {
        java.util.List<String[]> both = java.util.Arrays.asList(ap("Home", AP, WPA2), ap("Home", OTHER, "[ESS]"));
        assertEquals(HomeRules.OPEN, HomeRules.connectedSecurity("Home", AP, both));
        assertEquals(HomeRules.OPEN, HomeRules.connectedSecurity("Home", OTHER, both));
        assertEquals(HomeRules.OPEN, HomeRules.connectedSecurity("Home", null, both));
        assertEquals(HomeRules.OWE, HomeRules.connectedSecurity("Home", AP, java.util.Collections.singletonList(ap("Home", AP, "[RSN-OWE-CCMP][ESS]"))));
        assertFalse(HomeRules.secured(HomeRules.OPEN));
    }
}
