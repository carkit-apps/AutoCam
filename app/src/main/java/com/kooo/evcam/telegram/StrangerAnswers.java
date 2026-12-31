package com.kooo.evcam.telegram;

import java.util.HashMap;
import java.util.Map;

/**
 * AutoCam 1.2.3: the bot obeys only the numbers entered on the page "Phone". Anybody else gets one thing: their own
 * Telegram number, which is how the owner finds the number to enter. Nothing about the car or the app, only in a
 * private chat, and rarely, so that nobody can keep the car busy with it.
 */
final class StrangerAnswers {
    static final long AGAIN_MS = 60_000, HOUR_MS = 3_600_000;
    static final int PER_HOUR = 20;

    private final Map<Long, Long> last = new HashMap<>();
    private long hourFrom;
    private int inHour;

    /** Whether this sender is answered now; counts it if so. {@code now}: a clock that only goes forward. */
    synchronized boolean may(long id, String chatType, long now) {
        if (!"private".equals(chatType)) return false;
        if (inHour == 0 || now - hourFrom >= HOUR_MS) { hourFrom = now; inHour = 0; last.clear(); }
        Long at = last.get(id);
        if (inHour >= PER_HOUR || (at != null && now - at < AGAIN_MS)) return false;
        last.put(id, now);
        inHour++;
        return true;
    }

    static String text(long id) {
        return "Your Telegram number is " + id + ". This bot only obeys the numbers entered in its settings.";
    }
}
