package com.kooo.evcam.side;

import android.content.Context;
import android.content.SharedPreferences;

import com.kooo.evcam.AppConfig;

/** AutoCam 1.1.0: the settings of the side cameras (page "Side cameras"). */
public final class SideSettings {
    public static final int MIN_WIDTH = 480, MAX_WIDTH = 1280, DEFAULT_WIDTH = 800;

    private final SharedPreferences p;
    private final AppConfig config;
    private final com.kooo.evcam.straight.StraightSettings straight;

    public SideSettings(Context c) {
        config = new AppConfig(c);
        straight = new com.kooo.evcam.straight.StraightSettings(c);
        p = c.getApplicationContext().getSharedPreferences("side_cameras", Context.MODE_PRIVATE);
    }

    public static boolean isOn(AppConfig c) { return c.isBlindSpotGlobalEnabled(); }

    public boolean on() { return config.isBlindSpotGlobalEnabled(); }
    public void setOn(boolean on) { config.setBlindSpotGlobalEnabled(on); }

    public boolean always() { return p.getBoolean("always", false); }
    public void setAlways(boolean v) { p.edit().putBoolean("always", v).apply(); }

    public boolean both() { return p.getBoolean("both", false); }
    public void setBoth(boolean v) { p.edit().putBoolean("both", v).apply(); }

    public boolean doors() { return p.getBoolean("doors", false); }
    public void setDoors(boolean v) { p.edit().putBoolean("doors", v).apply(); }

    /** 1.5.0: AutoCam's window stays closed while the car shows its own view (on), or moves next to it (off). */
    public boolean closedWithCar() { return p.getBoolean("closed_with_car", true); }
    public void setClosedWithCar(boolean v) { p.edit().putBoolean("closed_with_car", v).apply(); }

    /** 1.5.0: the car's own view when indicating is switched off, for as long as the side cameras are on. */
    public boolean carViewOff() { return p.getBoolean("car_view_off", false); }
    public void setCarViewOff(boolean v) { p.edit().putBoolean("car_view_off", v).apply(); }
    /** AutoCam switched it off in the car and has not switched it on again. */
    public boolean carViewOwed() { return p.getBoolean("car_view_owed", false); }
    public void setCarViewOwed(boolean v) { p.edit().putBoolean("car_view_owed", v).apply(); }

    public int stayS() { return p.getInt("stay_s", SideRules.DEFAULT_STAY_S); }
    public void setStayS(int s) { p.edit().putInt("stay_s", s).apply(); }

    public SideRules.Settings rules() {
        SideRules.Settings s = new SideRules.Settings();
        s.on = on();
        s.always = always();
        s.both = both();
        s.doors = doors();
        s.stayS = stayS();
        s.closedWithCar = closedWithCar();
        return s;
    }

    // ---- the windows

    public int width() { return Math.max(MIN_WIDTH, Math.min(MAX_WIDTH, p.getInt("width", DEFAULT_WIDTH))); }
    public void setWidth(int px) { p.edit().putInt("width", px).apply(); }

    /** The window has the shape of the camera's picture, 16:10. */
    public int height() { return width() * 10 / 16; }

    public int[] place(int side, int screenW, int screenH) {
        int w = width(), h = height();
        String k = side == SideRules.LEFT ? "left" : "right";
        if (!p.contains(k + "_x")) return SideRules.defaultPlace(side, screenW, screenH, w, h);
        return SideRules.keepOnScreen(p.getInt(k + "_x", 0), p.getInt(k + "_y", 0), screenW, screenH, w, h);
    }

    public void setPlace(int side, int x, int y) {
        String k = side == SideRules.LEFT ? "left" : "right";
        p.edit().putInt(k + "_x", x).putInt(k + "_y", y).apply();
    }

    /** The driver has put a window somewhere. */
    public boolean placed() { return p.contains("left_x") || p.contains("right_x"); }

    public void resetPlaces() { p.edit().remove("left_x").remove("left_y").remove("right_x").remove("right_y").apply(); }

    // ---- the picture of one side

    public static final class Picture {
        public int zoom = 100;       // percent
        public int moveX, moveY;     // percent of the window
        public int turn;             // degrees
        public boolean mirror;
        /** As it is without a change by the driver. */
        public boolean plain(Picture first) { return zoom == first.zoom && moveX == first.moveX && moveY == first.moveY && turn == first.turn && mirror == first.mirror; }
    }

    /**
     * AutoCam 1.3.0: a straightened side picture looks back along the car, so it is shown as a door mirror shows it. What the
     * driver set for the bent picture doesn't fit the straight one (and the other way round): each has its own numbers.
     */
    public Picture first() {
        Picture q = new Picture();
        q.mirror = straight.on();
        return q;
    }

    private String key(int side) { return (side == SideRules.LEFT ? "left" : "right") + (straight.on() ? "_straight" : ""); }

    public Picture picture(int side) {
        String k = key(side);
        Picture q = new Picture();
        q.zoom = p.getInt(k + "_zoom", 100);
        q.moveX = p.getInt(k + "_move_x", 0);
        q.moveY = p.getInt(k + "_move_y", 0);
        q.turn = p.getInt(k + "_turn", 0);
        q.mirror = p.getBoolean(k + "_mirror", straight.on());
        return q;
    }

    public void setPicture(int side, Picture q) {
        String k = key(side);
        p.edit().putInt(k + "_zoom", q.zoom).putInt(k + "_move_x", q.moveX).putInt(k + "_move_y", q.moveY).putInt(k + "_turn", q.turn).putBoolean(k + "_mirror", q.mirror).apply();
    }
}
