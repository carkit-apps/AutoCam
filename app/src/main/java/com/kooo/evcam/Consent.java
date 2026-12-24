package com.kooo.evcam;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.provider.Settings;

import com.kooo.evcam.drive.ThisCar;

import java.io.File;

/**
 * AutoCam 1.2.5: "Experimental software: read this before you use it" (ConsentActivity). Until a person has ticked and
 * accepted it, nothing of a new install runs: every start of the service and of the main screen asks mayRun first. An
 * install that was already in use before 1.2.5 keeps working after the update (a recording is never held up by it), and is
 * asked at the next opening of the screen. Asked once, and again only when the terms change in substance (TERMS).
 */
public final class Consent {
    /** The version of the text in ConsentActivity. */
    public static final int TERMS = 1;
    private static final String FILE = "consent", ACCEPTED = "accepted", AT = "acceptedAt", IN_USE = "inUseBefore";
    /** For the emulator tests only: "settings put global autocam_emulator_accepted 1". */
    private static final String EMULATOR_SETTING = "autocam_emulator_accepted";

    private Consent() {}

    /** Settles, once, whether this install was in use before there was a question. Called first thing in the process. */
    private static synchronized void look(Context c) {
        SharedPreferences p = prefs(c);
        if (p.contains(IN_USE)) return;
        String[] files = new File(c.getApplicationInfo().dataDir, "shared_prefs").list();
        p.edit().putBoolean(IN_USE, usedBefore(files)).commit();
    }

    /** Settings of any kind were there already. */
    static boolean usedBefore(String[] files) {
        if (files != null) for (String f : files) if (f.endsWith(".xml") && !f.equals(FILE + ".xml")) return true;
        return false;
    }

    public static boolean accepted(Context c) {
        if (prefs(c).getInt(ACCEPTED, 0) >= TERMS) return true;
        if (!ThisCar.isEmulator(Build.HARDWARE)) return false;
        try {
            return Settings.Global.getInt(c.getContentResolver(), EMULATOR_SETTING, 0) == 1;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Whether anything may run at all. */
    public static boolean mayRun(Context c) {
        look(c);
        return accepted(c) || prefs(c).getBoolean(IN_USE, false);
    }

    static void accept(Context c) {
        look(c);
        prefs(c).edit().putInt(ACCEPTED, TERMS).putLong(AT, System.currentTimeMillis()).commit();
        AppLog.i("Consent", "The terms (version " + TERMS + ") were accepted on the screen");
    }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(FILE, Context.MODE_PRIVATE); }
}
