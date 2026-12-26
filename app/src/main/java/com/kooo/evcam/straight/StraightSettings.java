package com.kooo.evcam.straight;

import android.content.Context;
import android.content.SharedPreferences;

import com.kooo.evcam.AppLog;
import com.kooo.evcam.drive.ThisCar;

/** AutoCam 1.3.0: the settings of "Straighten the pictures" (page Picture). On from the start in an EX5, whose lenses are known. */
public final class StraightSettings {
    private final SharedPreferences p;
    public final boolean ex5;

    public StraightSettings(Context c) {
        p = c.getApplicationContext().getSharedPreferences("straighten", Context.MODE_PRIVATE);
        ex5 = ThisCar.isEx5(c);
    }

    public boolean on() { return p.getBoolean("on", ex5); }
    public void setOn(boolean on) { p.edit().putBoolean("on", on).apply(); }

    public int amount() { return Math.max(0, Math.min(2, p.getInt("amount", StraightRules.WIDE))); }
    public void setAmount(int a) { p.edit().putInt("amount", a).apply(); }

    /** Videos and photos: shown straightened, or as they were recorded. The files are never changed. */
    public boolean playback() { return on() && p.getBoolean("playback", true); }
    public void setPlayback(boolean straight) { p.edit().putBoolean("playback", straight).apply(); }

    public StraightRules.Fine fine(String camera) {
        StraightRules.Fine f = new StraightRules.Fine();
        f.up = p.getInt(camera + "_up", 0);
        f.level = p.getInt(camera + "_level", 0);
        f.zoom = p.getInt(camera + "_zoom", 100);
        f.sees = p.getInt(camera + "_sees", StraightRules.Fine.LENS);
        return f;
    }

    public void setFine(String camera, StraightRules.Fine f) {
        p.edit().putInt(camera + "_up", f.up).putInt(camera + "_level", f.level).putInt(camera + "_zoom", f.zoom).putInt(camera + "_sees", f.sees).apply();
    }

    /** Where each point of the straightened picture comes from. shape = height : width of the camera's picture. */
    public float[] grid(String camera, int purpose, double shape) {
        StraightRules.Fine f = fine(camera);
        return StraightRules.view(ex5, camera, purpose, amount(), f).grid(StraightRules.lens(ex5, f, shape));
    }

    /**
     * Once after the update: "Straighten the live picture" of before 1.3.0 is gone. It bent the picture further instead of
     * straightening it, so its values mean nothing here and are dropped; who had it on wants straight pictures and gets them.
     */
    public static void upgrade(Context c, SharedPreferences old) {
        if (!old.contains("fisheye_correction_enabled")) return;
        boolean was = old.getBoolean("fisheye_correction_enabled", false);
        if (was) new StraightSettings(c).setOn(true);
        SharedPreferences.Editor e = old.edit();
        for (String k : old.getAll().keySet()) if (k.startsWith("fisheye_correction_")) e.remove(k);
        e.apply();
        AppLog.i("Straighten", "The straightening of before 1.3.0 was " + (was ? "on: the new one is on" : "off") + "; its values are dropped");
    }
}
