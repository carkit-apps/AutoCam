package com.kooo.evcam.telegram;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class WhoMaySendTest {
    @Test public void anEmptyListIsNobody() {
        for (String empty : new String[]{"", "  ", null, ",", " , "}) {
            assertFalse(TelegramConfig.allows(empty, 12345));
            assertFalse(TelegramConfig.allows(empty, 0));
        }
    }

    @Test public void onlyTheNumbersOnTheList() {
        assertTrue(TelegramConfig.allows("12345", 12345));
        assertTrue(TelegramConfig.allows("1, 12345 ,-100987", 12345));
        assertTrue(TelegramConfig.allows("1, 12345 ,-100987", -100987));
        assertFalse(TelegramConfig.allows("12345", 1234));
        assertFalse(TelegramConfig.allows("12345,abc", 5));
    }

    @Test public void aStrangerSeesOnlyTheirOwnNumber() {
        String t = StrangerAnswers.text(777);
        assertTrue(t.contains("777"));
        assertFalse(t.toLowerCase().matches(".*(autocam|car|camera|evcam).*"));
    }

    @Test public void notInGroupsAndNotTooOften() {
        StrangerAnswers s = new StrangerAnswers();
        assertFalse(s.may(1, "group", 0));
        assertFalse(s.may(1, "supergroup", 0));
        assertTrue(s.may(1, "private", 1_000));
        assertFalse(s.may(1, "private", 2_000));
        assertTrue(s.may(2, "private", 2_000));
        assertTrue(s.may(1, "private", 62_000));
        int answered = 0;
        for (int i = 0; i < 100; i++) if (s.may(100 + i, "private", 63_000)) answered++;
        assertEquals(StrangerAnswers.PER_HOUR - 3, answered);
        assertTrue(s.may(5, "private", 1_000 + StrangerAnswers.HOUR_MS));
    }
}
