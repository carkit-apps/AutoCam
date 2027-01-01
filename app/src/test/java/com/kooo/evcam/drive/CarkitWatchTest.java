package com.kooo.evcam.drive;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** AutoCam 1.0.2: Carkit's hold, from its keep-awake lines in Android's log (texts as Carkit 0.8.6 writes them). */
public class CarkitWatchTest {
    private static String brief(int pid, String text) { return "I/Carkit  ( " + pid + "): awake: " + text + "\n"; }

    @Test
    public void holdingWhenItsNewestWordIsAHold() {
        String log = brief(5566, "started: on, while plugged in, floor 50 %, at most 2 h; holds by asking ...")
                + brief(5566, "not holding: not plugged in")
                + brief(5566, "ON: holding the car awake (in P at home, plugged in, battery 80.0 %, floor 50 %, at most 2 h; usage mode 1)")
                + brief(5566, "request: usage mode 2 asked (TRANSMIT_USAGE_MODE 0x2140764e = 2), the hold starts; usage mode before: 1")
                + brief(5566, "car: headlamp switch = 0");
        assertEquals(CarkitWatch.YES, CarkitWatch.parse(log).holding);
    }

    @Test
    public void notHoldingAfterItsRelease() {
        String log = brief(5566, "ON: holding the car awake (...)")
                + brief(5566, "OFF: released (unplugged), held 1 h 2 min, battery 79.0 %; no more requests")
                + brief(5566, "car: Parking Comfort = 0");
        assertEquals(CarkitWatch.NO, CarkitWatch.parse(log).holding);
    }

    @Test
    public void aHoldTakenOverAtCarkitsStartCounts() {
        // the constructor's line comes before "started: on", which does not tell
        String log = brief(4000, "OFF: released (switched off)")
                + brief(6100, "Carkit held the car awake before this start (since 12 min): checking whether it still should; if so, one request at once")
                + brief(6100, "started: on, always at home, floor 50 %, at most 2 h; holds by asking ...");
        assertEquals(CarkitWatch.YES, CarkitWatch.parse(log).holding);
    }

    @Test
    public void onlyTheNewestProcessCounts() {
        String log = brief(4000, "ON: holding the car awake (...)")
                + brief(6100, "started: off; holds by asking for usage mode 2 ...");
        assertEquals(CarkitWatch.NO, CarkitWatch.parse(log).holding);
        String rolledOut = brief(4000, "ON: holding the car awake (...)")
                + brief(6100, "car: headlamp switch = 3");
        assertEquals(CarkitWatch.UNKNOWN, CarkitWatch.parse(rolledOut).holding);
    }

    @Test
    public void nothingInTheLogCannotTell() {
        assertEquals(CarkitWatch.UNKNOWN, CarkitWatch.parse("").holding);
        assertEquals(CarkitWatch.UNKNOWN, CarkitWatch.parse(null).holding);
        assertEquals(CarkitWatch.UNKNOWN, CarkitWatch.parse("I/Carkit  ( 5566): wifi: home Wi-Fi connected\n").holding);
        assertEquals(CarkitWatch.UNKNOWN, CarkitWatch.parse(brief(5566, "settings: on, while plugged in")).holding);
    }

    @Test
    public void threadtimeFormatToo() {
        String log = "01-09 01:25:36.255  5566  5590 I Carkit  : awake: holding, but no request now: the car is switched on (usage mode 11)\n";
        assertEquals(CarkitWatch.YES, CarkitWatch.parse(log).holding);
        String other = "01-09 01:25:36.255  5566  5590 I Carkitx : awake: ON: holding\n";
        assertEquals(CarkitWatch.UNKNOWN, CarkitWatch.parse(other).holding);
    }
}
