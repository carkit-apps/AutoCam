package com.kooo.evcam.drive;

import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;

/**
 * AutoCam (#1): which app is in front, from the usage events (the app has usage access on the car). Used only to never
 * start a window of the app while the car's 360/reverse view is in front: the car hides that view as soon as another
 * task moves to the front (its log: "AVMStackCB onTaskMovedToFront ... HideAvmView").
 * Without usage access it cannot tell and answers "no"; the gear (never in R) still holds.
 */
public final class ForegroundApp {
    private ForegroundApp() {}

    /** Whether the newest app moved to the front in the last 30 minutes, and not moved back since, is this package. */
    public static boolean isInFront(Context context, String pkg) {
        String top = topPackage(context);
        return top != null && top.equals(pkg);
    }

    public static String topPackage(Context context) {
        try {
            UsageStatsManager usm = (UsageStatsManager) context.getSystemService(Context.USAGE_STATS_SERVICE);
            if (usm == null) return null;
            long now = System.currentTimeMillis();
            UsageEvents events = usm.queryEvents(now - 30 * 60_000L, now + 1_000);
            if (events == null) return null;
            UsageEvents.Event e = new UsageEvents.Event();
            String top = null;
            while (events.hasNextEvent()) {
                events.getNextEvent(e);
                int type = e.getEventType();
                if (type == UsageEvents.Event.ACTIVITY_RESUMED) {
                    top = e.getPackageName();
                } else if (type == UsageEvents.Event.ACTIVITY_PAUSED || type == UsageEvents.Event.ACTIVITY_STOPPED) {
                    if (e.getPackageName() != null && e.getPackageName().equals(top)) top = null;
                }
            }
            return top;
        } catch (Exception ex) {
            return null;
        }
    }
}
