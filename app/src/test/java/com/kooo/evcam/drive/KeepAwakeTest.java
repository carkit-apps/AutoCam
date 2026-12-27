package com.kooo.evcam.drive;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.Before;
import org.junit.Test;

/**
 * AutoCam 1.0.2: the keep-awake rules (the usage-mode request, the headlamp switch, the power-off at the release),
 * with a fake car: a request moves usage mode 0/1 to 2, the power-off moves 2 to 1, the headlamp switch takes its
 * writes.
 */
public class KeepAwakeTest {
    private static final int REQ = KeepAwake.PROP_REQUEST, LAMP = KeepAwake.PROP_HEADLAMP, OFF = KeepAwake.PROP_POWER_OFF, PC = KeepAwake.PROP_PARKING_COMFORT;
    private static final long MIN = 60_000L;

    private long now = 1_000_000_000L;    // true time
    private long wallShift;
    private int boot = 7;
    private final List<String> writes = new ArrayList<>();
    private final List<String> log = new ArrayList<>();
    private KeepAwake.Saved stored = new KeepAwake.Saved();
    private boolean writeOk = true, reqTaken = true;
    private int camping = KeepAwake.NO;
    private CarkitWatch.Answer carkit = new CarkitWatch.Answer(KeepAwake.NO, "Carkit is not installed");
    private int carkitAsked;
    private KeepAwake k;
    private KeepAwake.Inputs in;

    private final KeepAwake.Host host = new KeepAwake.Host() {
        @Override public long now() { return now + wallShift; }
        @Override public long elapsed() { return now - 999_000_000L; }
        @Override public int bootCount() { return boot; }
        @Override public boolean writeInt(int prop, int value) {
            if (!DriveSignalSource.writable(prop, value)) throw new AssertionError("wrote what it must never write: 0x" + Integer.toHexString(prop) + " = " + value);
            String name = prop == REQ ? "REQ" : prop == LAMP ? "LAMP" : prop == OFF ? "OFF" : "PC";
            writes.add(name + "=" + value);
            if (!writeOk) return false;
            if (prop == LAMP || prop == PC) k.onInt(prop, value);
            if (prop == REQ && reqTaken && (in.usage == 0 || in.usage == 1)) in.usage = 2;
            if (prop == OFF && in.usage == 2) in.usage = 1;
            return true;
        }
        @Override public int camping() { return camping; }
        @Override public CarkitWatch.Answer carkit() { carkitAsked++; return carkit; }
        @Override public void log(String line) { log.add(line); }
        @Override public void save(KeepAwake.Saved s) {
            stored = new KeepAwake.Saved();
            stored.hold = s.hold; stored.holdAt = s.holdAt; stored.holdElapsed = s.holdElapsed; stored.holdBoot = s.holdBoot;
            stored.lastRequestAt = s.lastRequestAt; stored.headlampOwed = s.headlampOwed; stored.legacyParkingComfort = s.legacyParkingComfort;
        }
    };

    @Before
    public void setUp() {
        k = new KeepAwake(host, null);
        in = parkedRecording();
    }

    /** Parked, sentry recording, the car switched off (usage mode 1), locked, doors closed and watched, not charging. */
    private KeepAwake.Inputs parkedRecording() {
        KeepAwake.Inputs i = new KeepAwake.Inputs();
        i.optionOn = true; i.wanted = true; i.gearKnown = true; i.inPark = true; i.recording = true; i.connected = true;
        i.usage = 1; i.speed = 0f; i.lockSts = CarWatch.LOCKED; i.doors = KeepAwake.YES; i.doorsWatchedFrom = now - 10 * MIN;
        i.charging = KeepAwake.NO; i.plugNow = KeepAwake.NO;
        return i;
    }

    private void carValues(int lamp, float battery) {
        k.onInt(PC, 0);
        k.onInt(LAMP, lamp);
        k.onBattery(battery);
    }

    private void tick(long ms) {
        now += ms;
        k.evaluate(in);
    }

    private void hold() {
        carValues(3, 80f);
        k.evaluate(in);
        assertTrue(k.owned());
        assertEquals("[LAMP=0, REQ=2]", writes.toString());
        writes.clear();
    }

    private boolean logged(String part) {
        for (String l : log) if (l.contains(part)) return true;
        return false;
    }

    // ------------------------------------------------------------------ the hold

    @Test
    public void holdStartsWithHeadlampOffThenTheRequest() {
        hold();
        assertTrue(stored.hold);
        assertEquals(3, stored.headlampOwed);
        assertEquals(now, stored.lastRequestAt);
        assertEquals(2, in.usage);
        assertTrue(k.statusWords().startsWith("car kept awake (0 min, 80 %"));
        assertTrue(logged("request: usage mode 2 asked (TRANSMIT_USAGE_MODE 0x2140764e = 2), the hold starts"));
    }

    @Test
    public void waitsForRecordingWantedAndTheBattery() {
        k.evaluate(in);                                 // battery not known
        assertTrue(writes.isEmpty());
        carValues(3, 80f);
        in.recording = false; k.evaluate(in);
        in.recording = true; in.wanted = false; k.evaluate(in);
        in.wanted = true; in.optionOn = false; k.evaluate(in);
        in.optionOn = true; in.connected = false; k.evaluate(in);
        assertTrue(writes.isEmpty());
        assertFalse(k.owned());
        in.connected = true; k.evaluate(in);
        assertTrue(k.owned());
    }

    /** In the car, a request while the car is in mode 2 does not extend it, so nothing is asked on a timer. */
    @Test
    public void nothingIsRepeatedWhileTheCarIsInModeTwo() {
        hold();
        for (int i = 0; i < 28 * 12; i++) tick(5_000);       // 28 min
        assertTrue(writes.isEmpty());
        k.onNotify(KeepAwake.POP_LEAVING, 1);                // its warning: still mode 2, still nothing
        tick(5_000);
        assertTrue(writes.isEmpty());
        assertTrue(logged("AutoCam asks again then"));
    }

    @Test
    public void asksAtOnceEachTimeTheCarLeavesModeTwo() {
        hold();
        for (int round = 0; round < 5; round++) {             // the car leaves mode 2 about 29 min after it entered it
            tick(29 * MIN);
            assertTrue(writes.isEmpty());
            in.usage = 1;
            tick(0);                                          // the same moment the mode is read
            assertEquals("[REQ=2]", writes.toString());
            assertEquals(2, in.usage);
            writes.clear();
        }
        assertTrue(logged("the car left usage mode 2 during the hold"));
        assertFalse(logged("again: the usage mode is not 2"));
    }

    @Test
    public void notAskedAgainOnceTheHoldEnded() {
        hold();
        tick(29 * MIN);
        in.wanted = false;
        tick(1_000);
        writes.clear();
        in.usage = 1;
        for (int i = 0; i < 60; i++) tick(5_000);
        assertFalse(writes.contains("REQ=2"));
    }

    @Test
    public void neverAsksWhileTheCarIsSwitchedOnAndAsksAtOnceWhenSwitchedOffAgain() {
        carValues(3, 80f);
        in.usage = 13;
        k.evaluate(in);
        assertTrue(k.owned());
        assertTrue(writes.isEmpty());                        // held, no request at 13
        assertTrue(logged("holding, but no request now: the car is ready to drive (usage mode 13)"));
        in.usage = 11; tick(5_000);
        assertTrue(writes.isEmpty());
        in.usage = 2; tick(5_000);                            // switched off, still in P
        assertEquals("[LAMP=0, REQ=2]", writes.toString());
        assertTrue(logged("the car was switched off again (usage mode 2)"));
    }

    @Test
    public void waitsForTheUsageModeAndTheHeadlampSwitch() {
        k.onBattery(80f);
        in.usage = CarWatch.UM_UNKNOWN;
        k.evaluate(in);
        assertTrue(k.owned());
        assertTrue(writes.isEmpty());
        in.usage = 1; tick(5_000);
        assertTrue(writes.isEmpty());                        // headlamp switch not read
        k.onInt(LAMP, 3); tick(5_000);
        assertEquals("[LAMP=0, REQ=2]", writes.toString());
    }

    @Test
    public void triesThreeTimesWhenModeTwoDoesNotComeThenStops() {
        carValues(3, 80f);
        reqTaken = false;
        k.evaluate(in);
        assertEquals("[LAMP=0, REQ=2]", writes.toString());
        writes.clear();
        tick(5_000);
        assertTrue(writes.isEmpty());                         // the request gets its 90 s first
        tick(KeepAwake.CONFIRM_MS);
        assertEquals("[REQ=2]", writes.toString());
        assertTrue(logged("try 2 of 3"));
        tick(KeepAwake.CONFIRM_MS + 1_000);
        assertEquals("[REQ=2, REQ=2]", writes.toString());
        for (int i = 0; i < 120; i++) tick(5_000);
        assertEquals("[REQ=2, REQ=2]", writes.toString());   // no more than three in a row
        assertTrue(k.gaveUp());
        assertTrue(logged("not asked again until it has been in mode 2 or switched on"));
        in.usage = 2; tick(5_000);                            // the car is in mode 2 again (someone used it): afresh
        assertFalse(k.gaveUp());
        reqTaken = true;
        in.usage = 1; tick(5_000);
        assertEquals("[REQ=2, REQ=2, REQ=2]", writes.toString());
    }

    @Test
    public void aCarThatFallsOutOfModeTwoAtOnceIsNotAskedForEver() {
        hold();
        for (int i = 0; i < 20; i++) { tick(500); in.usage = 1; tick(2_000); }
        assertEquals("[REQ=2, REQ=2]", writes.toString());   // with the first one: three
        assertTrue(k.gaveUp());
    }

    @Test
    public void asksAgainAfterTheLinkWasAwayAndTheCarReadsModeOne() {
        hold();
        tick(5 * MIN);
        in.usage = CarWatch.UM_UNKNOWN; in.connected = false;
        k.onDisconnected();
        tick(10_000);
        assertTrue(writes.isEmpty());
        in.connected = true; in.usage = 1; k.onInt(LAMP, 0);
        tick(1_000);
        assertEquals("[REQ=2]", writes.toString());
    }

    @Test
    public void aRequestThatCannotBeHandedOverIsTriedAgain() {
        carValues(3, 80f);
        writeOk = false;
        k.evaluate(in);
        assertTrue(k.owned());
        assertEquals(0, stored.lastRequestAt);
        writeOk = true;
        writes.clear();
        tick(KeepAwake.RETRY_MS + 1_000);
        assertEquals("[LAMP=0, REQ=2]", writes.toString()); // nothing went through the first time
    }

    // ------------------------------------------------------------------ the headlamp switch

    @Test
    public void headlampBackWhenTheCarLeavesP() {
        hold();
        in.inPark = false; tick(1_000);
        assertEquals("[LAMP=3]", writes.toString());
        assertEquals(-1, stored.headlampOwed);
        assertFalse(k.owned());
        assertFalse(logged("POWER-OFF:"));
    }

    @Test
    public void headlampBackWhenSwitchedOnInP() {
        hold();
        in.usage = 11; tick(1_000);
        assertEquals("[LAMP=3]", writes.toString());
        assertTrue(k.owned());
    }

    @Test
    public void headlampStaysOffWhileModeTwoAfterAReleaseWithoutPowerOff() {
        hold();
        in.lockSts = 1;                                      // not locked: no power-off
        in.optionOn = false; tick(1_000);
        assertFalse(k.owned());
        assertTrue(logged("not switched off: the car isn't locked"));
        assertTrue(writes.isEmpty());                        // still mode 2: the low beams would come on
        in.usage = 1; tick(1_000);
        assertEquals("[LAMP=3]", writes.toString());
    }

    @Test
    public void aHeadlampTheDriverSetIsHis() {
        hold();
        k.onInt(LAMP, 2);
        assertEquals(-1, stored.headlampOwed);
        in.inPark = false; tick(1_000);
        assertTrue(writes.isEmpty());
    }

    @Test
    public void headlampAlreadyOffIsNotOwed() {
        carValues(0, 80f);
        k.evaluate(in);
        assertEquals("[REQ=2]", writes.toString());
        assertEquals(-1, stored.headlampOwed);
    }

    // ------------------------------------------------------------------ the release and the power-off

    @Test
    public void sentrySwitchedOffSwitchesTheCarOffWhenEverythingHolds() {
        hold();
        tick(MIN);
        in.optionOn = false; tick(1_000);
        assertEquals("[OFF=1]", writes.toString());
        tick(5_000);
        assertEquals("[OFF=1, LAMP=3]", writes.toString());   // mode 1 within seconds: the headlamp back
        assertTrue(logged("POWER-OFF: the car's own power-off written (BCM_FUNC_DISPLAY_ONOFF 0x21207170 = 1)"));
        assertEquals(1, carkitAsked);
        assertEquals(1, k.powerOffs());
        assertTrue(k.statusWords(), k.statusWords().startsWith("car switched off") || k.statusWords().isEmpty());
    }

    @Test
    public void floorCapAndRecordingStopAlsoSwitchOff() {
        hold();
        k.onBattery(29.5f); tick(1_000);
        assertTrue(logged("keep awake: OFF (battery floor)"));
        assertTrue(writes.toString(), writes.contains("OFF=1"));
        assertEquals("car switched off (battery floor)", k.statusWords());
        // not again in this P
        k.onBattery(40f); in.usage = 1; writes.clear(); tick(10_000);
        assertFalse(k.owned());

        setUp(); log.clear(); writes.clear(); carkitAsked = 0;
        hold();
        tick(8 * 60 * MIN);
        assertTrue(logged("keep awake: OFF (time cap)"));
        assertTrue(writes.contains("OFF=1"));

        setUp(); log.clear(); writes.clear();
        now += 2 * MIN;                                      // the app has run the grace already
        hold();
        in.recording = false; tick(1_000); tick(KeepAwake.RECORDING_GRACE_MS);
        assertTrue(logged("keep awake: OFF (recording stopped)"));
        assertTrue(writes.contains("OFF=1"));
    }

    @Test
    public void neverSwitchesOffWhenTheCarLeftP() {
        hold();
        in.inPark = false; in.speed = 0f; tick(1_000);
        assertFalse(writes.contains("OFF=1"));
        assertTrue(logged("not switched off: the car left P"));
        assertEquals(0, carkitAsked);
    }

    @Test
    public void neverSwitchesOffAfterADoorOpenedOrAnUnlock() {
        hold();
        tick(MIN);
        in.doorOpenedAt = now; in.doors = KeepAwake.YES;     // opened and closed again since the request
        in.optionOn = false; tick(1_000);
        assertFalse(writes.contains("OFF=1"));
        assertTrue(logged("not switched off: a door was opened since the last request"));

        setUp(); log.clear(); writes.clear();
        hold();
        tick(MIN);
        in.unlockedAt = now;                                 // unlocked and locked again
        in.optionOn = false; tick(1_000);
        assertFalse(writes.contains("OFF=1"));
        assertTrue(logged("not switched off: the car was unlocked since the last request"));

        setUp(); log.clear(); writes.clear();
        hold();
        in.doors = KeepAwake.NO; in.doorOpenWhat = "boot";
        in.optionOn = false; tick(1_000);
        assertTrue(logged("not switched off: a door is open (boot)"));
    }

    @Test
    public void eachPowerOffConditionBlocksIt() {
        String[][] cases = {
                { "lock", "can't tell whether the car is locked" },
                { "moving", "the car is moving" },
                { "speed", "the car's speed isn't known" },
                { "charging", "the car is charging" },
                { "chargingUnknown", "can't tell whether the car is charging" },
                { "doorsUnknown", "the doors aren't known" },
                { "watchedLate", "the doors were not watched since the last request" },
                { "camping", "Parking Comfort reads 1" },
                { "carkit", "Carkit holds the car awake" },
                { "carkitUnknown", "can't tell whether Carkit holds the car awake" },
                { "unplugged", "unplugging means someone is at the car" },
                { "cablePulled", "the cable was unplugged during the hold" },
                { "notTwo", "the car is in usage mode 1, not 2" },
                { "link", "the car's vehicle service isn't reachable" },
        };
        for (String[] c : cases) {
            setUp(); log.clear(); writes.clear();
            carkit = new CarkitWatch.Answer(KeepAwake.NO, "Carkit is not installed");
            if (c[0].equals("cablePulled")) in.plugNow = KeepAwake.YES;
            hold();
            tick(MIN);
            switch (c[0]) {
                case "lock": in.lockSts = CarWatch.LOCK_UNKNOWN; break;
                case "moving": in.speed = 2f; break;
                case "speed": in.speed = Float.NaN; break;
                case "charging": in.charging = KeepAwake.YES; break;
                case "chargingUnknown": in.charging = KeepAwake.UNKNOWN; break;
                case "doorsUnknown": in.doors = KeepAwake.UNKNOWN; break;
                case "watchedLate": in.doorsWatchedFrom = now; break;
                case "camping": k.onInt(PC, 1); break;
                case "carkit": carkit = CarkitWatch.parse("I/Carkit  ( 5566): awake: request: usage mode 2 asked (TRANSMIT_USAGE_MODE 0x2140764e = 2), every 20 min"); break;
                case "carkitUnknown": carkit = CarkitWatch.parse(""); break;
                case "cablePulled": in.plugNow = KeepAwake.NO; break;
                case "notTwo": in.usage = 1; break;
                case "link": in.connected = false; break;
                default: break;
            }
            if (c[0].equals("unplugged")) { in.wanted = false; in.notWantedWhy = "unplugged (sentry only while charging)"; }
            else if (c[0].equals("notTwo")) { in.optionOn = false; k.evaluate(in); }
            else in.optionOn = false;
            tick(1_000);
            assertFalse(c[0], k.owned());
            assertFalse(c[0] + " " + writes, writes.contains("OFF=1"));
            assertTrue(c[0] + ": " + log, logged("not switched off: " + c[1]));
        }
    }

    @Test
    public void releaseBeforeAnyRequestDoesNotSwitchOff() {
        carValues(3, 80f);
        in.usage = 13;
        k.evaluate(in);
        assertTrue(k.owned());
        in.optionOn = false; tick(1_000);
        assertTrue(logged("not switched off: AutoCam did not ask for mode 2 in this hold"));
        assertTrue(writes.isEmpty());
    }

    @Test
    public void quitNeverSwitchesOff() {
        hold();
        k.releaseNow("app quit");
        assertFalse(k.owned());
        assertFalse(writes.contains("OFF=1"));
        assertTrue(logged("not switched off: AutoCam was quit"));
        tick(1_000);
        assertFalse(k.owned());                               // latched in this P
    }

    @Test
    public void powerOffThatDoesNotTakeIsNotRepeated() {
        hold();
        tick(MIN);
        in.optionOn = false;
        // the car ignores the power-off: keep it in mode 2
        now += 1_000;
        k.evaluate(in);
        in.usage = 2;
        writes.clear();
        tick(KeepAwake.POWER_OFF_CHECK_MS + 1_000);
        assertTrue(logged("the power-off did not take"));
        assertFalse(writes.contains("OFF=1"));
    }

    // ------------------------------------------------------------------ a restart, Parking Comfort, the cap

    @Test
    public void aHoldFromBeforeARestartIsKeptWithOneRequestAtOnce() {
        hold();
        KeepAwake.Saved s = stored;
        now += 5 * MIN;
        k = new KeepAwake(host, s);
        assertTrue(logged("AutoCam held the car awake before this start"));
        carValues(0, 80f);
        k.evaluate(in);
        assertTrue(logged("still wanted after the restart: kept"));
        assertEquals("[REQ=2]", writes.toString());
        assertTrue(logged("AutoCam restarted during the hold"));
    }

    @Test
    public void aHoldFromBeforeARestartWithTheCarOutOfPIsReleasedWithoutPowerOff() {
        hold();
        KeepAwake.Saved s = stored;
        k = new KeepAwake(host, s);
        carValues(0, 80f);
        in.inPark = false;
        k.evaluate(in);
        assertFalse(k.owned());
        assertEquals("[LAMP=3]", writes.toString());
    }

    @Test
    public void capCountsMonotonicallyWithTheWallClockAsBackstop() {
        hold();
        wallShift = -3_600_000L;                              // the wall clock goes back an hour
        tick(8 * 60 * MIN);
        assertFalse(k.owned());
        assertTrue(logged("OFF (time cap)"));
    }

    @Test
    public void parkingComfortIsNeverWrittenExceptTheOldHoldsCleanUp() {
        hold();
        tick(30 * MIN);
        in.inPark = false; tick(1_000);
        for (String w : writes) assertFalse(w, w.startsWith("PC="));

        // an older AutoCam's hold, Camping mode not running: 0 once
        KeepAwake.Saved s = new KeepAwake.Saved();
        s.legacyParkingComfort = true;
        k = new KeepAwake(host, s);
        writes.clear();
        k.onInt(PC, 1); k.onInt(LAMP, 3); k.onBattery(80f);
        in = parkedRecording(); in.optionOn = false;
        camping = KeepAwake.UNKNOWN;
        k.evaluate(in);
        assertTrue(writes.isEmpty());                         // can't tell: not written
        camping = KeepAwake.YES;
        tick(KeepAwake.LEGACY_RETRY_MS + 1_000);
        assertTrue(writes.isEmpty());                         // Camping's: left to it
        assertFalse(stored.legacyParkingComfort);

        s = new KeepAwake.Saved();
        s.legacyParkingComfort = true;
        k = new KeepAwake(host, s);
        k.onInt(PC, 1); k.onInt(LAMP, 3); k.onBattery(80f);
        camping = KeepAwake.NO;
        k.evaluate(in);
        assertEquals("[PC=0]", writes.toString());
        assertFalse(stored.legacyParkingComfort);
        writes.clear();
        tick(MIN);
        assertTrue(writes.isEmpty());                         // once
    }

    @Test
    public void campingModeOnShowsInTheWords() {
        k.onInt(PC, 1);
        assertTrue(k.campingByDriver());
        assertEquals("car kept awake by Camping mode", k.statusWords());
    }

    @Test
    public void clamps() {
        assertEquals(25, KeepAwake.clampFloor(5));
        assertEquals(90, KeepAwake.clampFloor(99));
        assertEquals(1, KeepAwake.clampCap(0));
        assertEquals(24, KeepAwake.clampCap(30));
    }

    @Test
    public void onlyTheFourWritesArePossible() {
        assertTrue(DriveSignalSource.writable(REQ, 2));
        assertFalse(DriveSignalSource.writable(REQ, 1));
        assertTrue(DriveSignalSource.writable(OFF, 1));
        assertFalse(DriveSignalSource.writable(OFF, 0));
        assertTrue(DriveSignalSource.writable(PC, 0));
        assertFalse(DriveSignalSource.writable(PC, 1));
        assertTrue(DriveSignalSource.writable(LAMP, 3));
        assertFalse(DriveSignalSource.writable(0x21407100, 1));
    }

    @Test
    public void requestMessageBytesAsCarkits() {
        // as Carkit's Proto.setInt(0x2140764e, 2): WrappedVehiclePropValue{1: {1: prop, 5: packed zigzag 2 = 4}}
        byte[] m = DriveSignalSource.setIntMessage(REQ, 2);
        StringBuilder sb = new StringBuilder();
        for (byte b : m) sb.append(String.format("%02x", b & 0xff));
        assertEquals("0a0908ceec818a022a0104", sb.toString());
    }
}
