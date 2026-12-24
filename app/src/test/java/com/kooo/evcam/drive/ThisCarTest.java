package com.kooo.evcam.drive;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ThisCarTest {
    @Test public void theCarItWasTestedOn() { assertTrue(ThisCar.isEx5("antora1000_e245_plus", "antora1000_e245_plus_car")); }

    @Test public void otherDevicesAreNot() {
        assertFalse(ThisCar.isEx5("emulator_x86_64", "sdk_gphone_x86_64"));
        assertFalse(ThisCar.isEx5("antora1000_p145_plus", "antora1000_p145_plus_car"));
        assertFalse(ThisCar.isEx5("generic", "Geely EX5"));      // a name on the box is not enough
        assertFalse(ThisCar.isEx5(null, null));
        assertFalse(ThisCar.isEx5("", ""));
    }

    @Test public void theTestSwitchIsForEmulatorsOnly() {
        assertTrue(ThisCar.isEmulator("ranchu"));
        assertFalse(ThisCar.isEmulator("se1000"));
        assertFalse(ThisCar.isEmulator("qcom"));
        assertFalse(ThisCar.isEmulator(null));
    }

    @Test public void cameras() {
        int[] listed = {0, 1, 2, 3, 4, 5, 8}, used = {0, 1, 2, 2, 4, 4, 4};
        for (int i = 0; i < listed.length; i++) assertEquals(used[i], ThisCar.usable(listed[i]));
    }

    @Test public void looksForTheVehicleServiceLessOftenElsewhere() {
        assertEquals(3_000, DriveSignalSource.retryDelay(true, false, 1_000));     // the EX5: always every 3 s
        assertEquals(3_000, DriveSignalSource.retryDelay(false, false, 4));
        assertEquals(60_000, DriveSignalSource.retryDelay(false, false, 5));
        assertEquals(3_000, DriveSignalSource.retryDelay(false, true, 0));         // it was there: as on the EX5
    }

    @Test public void writesNothingInAnotherCar() {
        int[][] writes = {{KeepAwake.PROP_REQUEST, KeepAwake.REQUEST_VALUE}, {KeepAwake.PROP_HEADLAMP, 1},
                {KeepAwake.PROP_POWER_OFF, KeepAwake.POWER_OFF_VALUE}, {KeepAwake.PROP_PARKING_COMFORT, 0}};
        for (int[] w : writes) {
            assertTrue(DriveSignalSource.mayWrite(true, w[0], w[1]));
            assertFalse(DriveSignalSource.mayWrite(false, w[0], w[1]));
        }
    }
}
