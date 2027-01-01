package com.kooo.evcam.drive;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** AutoCam 1.0.2: the usage mode and the lock from the MCU log, the doors; lines as the car wrote them. */
public class CarWatchTest {
    private static final String PWR_LOCKED = "01-09 00:56:14 1612782:PWR:DBG:[InputMsgChange_0]UM=2,CM=0,HvBatt=0,Disp=910,DrvrPf=0,Door=2,Chrg=1,ChgStsUB_Tri=0,LockSts=3,LockTrig=9,";
    private static final String PWR_UNLOCKED = "01-09 00:50:02 1240000:PWR:DBG:[InputMsgChange_0]UM=11,CM=0,HvBatt=0,Disp=910,DrvrPf=0,Door=2,Chrg=1,ChgStsUB_Tri=0,LockSts=1,LockTrig=9,";
    private static final String TRIP = "01-08 18:14:18 800328:TRIP:DBG:UM1->1,1,Carti1,327848666,NTT327826572,40,NewTrip0->0";
    private static final String ODO = "01-08 18:08:42 464385:ODO:DBG:OdoPA,1,2,3,UM13,Li0,";

    @Test
    public void usageModeFromEachKindOfLine() {
        CarWatch w = new CarWatch();
        assertEquals(CarWatch.UM_UNKNOWN, w.usage());
        assertTrue(w.feedMcu(ODO, 1));
        assertEquals(13, w.usage());
        assertTrue(w.feedMcu(ODO + "\n" + TRIP, 2));
        assertEquals(1, w.usage());
        assertTrue(w.feedMcu(TRIP + "\n" + PWR_LOCKED + "\n", 3));
        assertEquals(2, w.usage());
        assertFalse(w.feedMcu(TRIP + "\n" + PWR_LOCKED, 4));     // lines seen before: nothing new
        assertEquals(2, w.usage());
    }

    @Test
    public void lockNewestLineWinsAndUnlocksAreRemembered() {
        CarWatch w = new CarWatch();
        assertEquals(CarWatch.LOCK_UNKNOWN, w.lockSts());
        w.feedMcu(PWR_UNLOCKED + "\n" + PWR_LOCKED, 1000);
        assertEquals(CarWatch.LOCKED, w.lockSts());
        assertEquals(1000, w.unlockedAt());
        // an older unlocked line coming late does not unlock it
        CarWatch w2 = new CarWatch();
        w2.feedMcu(PWR_LOCKED, 10);
        w2.feedMcu(PWR_UNLOCKED, 20);
        assertEquals(CarWatch.LOCKED, w2.lockSts());
        assertEquals(20, w2.unlockedAt());
        // a newer unlock does
        w2.feedMcu("01-09 01:10:00 2000000:PWR:DBG:[InputMsgChange_0]UM=2,CM=0,LockSts=1,LockTrig=1,", 30);
        assertEquals(1, w2.lockSts());
        assertEquals(30, w2.unlockedAt());
    }

    @Test
    public void lockOnlyFromPowerLines() {
        CarWatch w = new CarWatch();
        w.feedMcu("01-09 00:56:14 1612782:TRIP:DBG:UM2->2,1,Carti1,1,NTT1,40,LockSts=3", 1);
        assertEquals(CarWatch.LOCK_UNKNOWN, w.lockSts());
    }

    /** AutoCam 1.1.0: the doors of the side cameras; the driver's own door does not count. */
    @Test
    public void whichSideHasAnOpenDoor() {
        CarWatch w = new CarWatch();
        w.onCarState(new int[] { 1, 2, 2, 2, 2, 2 }, 1);
        assertFalse(w.leftDoorOpen() || w.rightDoorOpen());
        w.onCarState(new int[] { 2, 1, 2, 2, 2, 2 }, 2);
        assertTrue(w.rightDoorOpen() && !w.leftDoorOpen());
        w.onCarState(new int[] { 2, 2, 1, 2, 1, 1 }, 3);
        assertTrue(w.leftDoorOpen() && !w.rightDoorOpen());
        w.onCarState(new int[] { 2, 2, 2, 1, 2, 2 }, 4);
        assertTrue(w.rightDoorOpen() && !w.leftDoorOpen());
    }

    @Test
    public void doorsClosedOpenAndUnknown() {
        CarWatch w = new CarWatch();
        assertEquals(CarWatch.UNKNOWN, w.doors());
        w.onCarState(new int[] { 2, 2, 2, 2, 2, 2, 0, 0, 0, 0, 0, 0, 0, 0 }, 100);
        assertEquals(CarWatch.YES, w.doors());
        assertEquals(100, w.watchedFrom());
        assertEquals(0, w.doorOpenedAt());
        w.onCarState(new int[] { 1, 2, 2, 2, 2, 2, 0, 0, 0, 0, 0, 0, 0, 0 }, 200);
        assertEquals(CarWatch.NO, w.doors());
        assertEquals(200, w.doorOpenedAt());
        assertEquals("driver's door", w.openWhat());
        w.onCarState(new int[] { 2, 2, 2, 2, 2, 2, 0, 0, 0, 0, 0, 0, 0, 0 }, 300);
        assertEquals(CarWatch.YES, w.doors());
        assertEquals(200, w.doorOpenedAt());
        w.onTrunk(5, 400);
        assertEquals(CarWatch.NO, w.doors());
        assertEquals(400, w.doorOpenedAt());
        w.onTrunk(1, 500);
        assertEquals(CarWatch.YES, w.doors());
        w.onCarState(new int[] { 2, 0, 2, 2, 2, 2 }, 600);
        assertEquals(CarWatch.UNKNOWN, w.doors());
    }

    @Test
    public void aLostLinkForgetsUsageLockAndDoors() {
        CarWatch w = new CarWatch();
        w.feedMcu(PWR_LOCKED, 1);
        w.onCarState(new int[] { 2, 2, 2, 2, 2, 2 }, 1);
        w.onDisconnected();
        assertEquals(CarWatch.UM_UNKNOWN, w.usage());
        assertEquals(CarWatch.LOCK_UNKNOWN, w.lockSts());
        assertEquals(CarWatch.UNKNOWN, w.doors());
        assertEquals(0, w.watchedFrom());
        assertTrue(w.feedMcu(PWR_LOCKED, 2));                    // read again after the link came back
        assertEquals(CarWatch.LOCKED, w.lockSts());
    }
}
