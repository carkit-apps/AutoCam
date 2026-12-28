package com.kooo.evcam.straight;

import android.content.Context;
import android.content.SharedPreferences;

import com.kooo.evcam.AppLog;
import com.kooo.evcam.drive.ThisCar;

/** AutoCam 1.3.0: the settings of "Straighten the pictures" (page Picture). On from the start in an EX5, whose lenses are known. */
public final class StraightSettings {
    private static final String[] CAMERAS = {"front", "back", "left", "right"};
    private final SharedPreferences p;
    public final boolean ex5;

    public StraightSettings(Context c) {
        p = c.getApplicationContext().getSharedPreferences("straighten", Context.MODE_PRIVATE);
        ex5 = ThisCar.isEx5(c);
    }

    public boolean on() { return p.getBoolean("on", ex5); }
    public void setOn(boolean on) { p.edit().putBoolean("on", on).apply(); }

    /** 1.4.0: one view for all cameras (from the start), or each camera its own. */
    public boolean same() { return p.getBoolean("same", true); }

    /** Off: nothing changes on the screen until another view is picked for one of them. */
    public void setSame(boolean same) {
        SharedPreferences.Editor e = p.edit().putBoolean("same", same);
        if (!same) for (String c : CAMERAS) e.putInt(c + "_amount", amount());
        e.apply();
    }

    /** The view for all cameras. */
    public int amount() { return StraightRules.amount(ex5, p.getInt("amount", StraightRules.WIDE)); }
    public void setAmount(int a) { p.edit().putInt("amount", a).apply(); }

    /** The view of this camera. */
    public int amount(String camera) { return same() ? amount() : StraightRules.amount(ex5, p.getInt(camera + "_amount", amount())); }
    public void setAmount(String camera, int a) { p.edit().putInt(camera + "_amount", a).apply(); }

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
    public float[] grid(String camera, int purpose, double shape) { return grid(camera, purpose, amount(camera), shape); }

    /** The same for a view that isn't chosen, to compare them. */
    public float[] grid(String camera, int purpose, int amount, double shape) {
        StraightRules.Fine f = fine(camera);
        return StraightRules.view(ex5, camera, purpose, amount, f).grid(StraightRules.lens(ex5, f, shape));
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
