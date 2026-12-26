package com.kooo.evcam.transfer;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

/** AutoCam 1.1.0: the parts of a video a phone's browser asks for. */
public class PhoneServerTest {
    @Test public void ranges() {
        assertArrayEquals(new long[]{0, 999}, PhoneServer.range("bytes=0-", 1000));
        assertArrayEquals(new long[]{0, 1}, PhoneServer.range("bytes=0-1", 1000));
        assertArrayEquals(new long[]{500, 999}, PhoneServer.range("bytes=500-99999", 1000));
        assertArrayEquals(new long[]{900, 999}, PhoneServer.range("bytes=-100", 1000));
        assertArrayEquals(new long[]{0, 999}, PhoneServer.range("bytes=-5000", 1000));
    }

    @Test public void nonsenseIsTheWholeFile() {
        for (String h : new String[]{null, "", "bytes=", "bytes=a-b", "bytes=5-2", "bytes=1000-", "bytes=0-1,5-9", "items=0-1", "bytes=-"}) assertNull(h, PhoneServer.range(h, 1000));
    }
}
