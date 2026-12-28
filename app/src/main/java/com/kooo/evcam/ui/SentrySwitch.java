package com.kooo.evcam.ui;

import android.content.Context;

import com.kooo.evcam.AppConfig;
import com.kooo.evcam.drive.DriveRecordingManager;
import com.kooo.evcam.ui.kit.Kit;

/** AutoCam 1.1.0: sentry mode on or off, the same way from everywhere: Live cameras, Recording ("Never") and its own page. */
public final class SentrySwitch {
    private SentrySwitch() {}

    public static void set(Context ctx, boolean on) {
        new AppConfig(ctx).setSentryModeEnabled(on);
        DriveRecordingManager.get(ctx).onSettingsChanged();
    }

    /** Asks before it is switched on, and says what it costs with the settings as they are. */
    public static void confirmOn(Kit k, AppConfig config, Runnable yes) { confirmOn(k, config, yes, null); }

    public static void confirmOn(Kit k, AppConfig config, Runnable yes, Runnable no) {
        DriveRecordingManager m = DriveRecordingManager.peek();
        boolean silent = m != null && m.isCarSilent(), ex5 = m == null || m.isEx5();
        StringBuilder what = new StringBuilder("AutoCam keeps recording while the car is in Park");
        if (silent) what = new StringBuilder("This car doesn't tell AutoCam when it is parked. So with sentry mode on, AutoCam records all the time, also while you drive");
        else if (config.isSentryOnlyWhileCharging()) what.append(", but only while the charging cable is in");
        if (!silent && !config.isSentryAlsoAtHome()) what.append(config.isSentryOnlyWhileCharging() ? " and not at home" : ", except at home");
        what.append(".");
        String power;
        if (!ex5) {
            power = "Recording ends when the car switches its screen system off. Only in a Geely EX5 can AutoCam keep the car awake for it.";
        } else if (config.isKeepAwakeEnabled()) {
            power = "It keeps the car awake after you leave, for up to " + config.getKeepAwakeCapHours() + " hours. That takes about 150\u202FW from the car's battery plus the cameras: roughly 3.6\u202FkWh in a full day. At "
                    + config.getKeepAwakeFloorPct() + Kit.NB + "% battery it stops and lets the car sleep.";
        } else {
            power = "The car is not kept awake: recording ends when the car switches its screen system off, a few minutes after you leave.";
        }
        Kit.Box b = k.box("Turn on sentry mode?", false);
        b.paragraph(what);
        b.paragraph(power);
        boolean[] done = {false};
        b.button("Cancel", 0, b.dialog::cancel);
        b.button("Turn on", 1, () -> { done[0] = true; b.dialog.dismiss(); yes.run(); });
        if (no != null) b.dialog.setOnCancelListener(d -> { if (!done[0]) no.run(); });
        b.show();
    }
}
