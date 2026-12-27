package com.kooo.evcam.ui;

import android.content.Context;
import android.content.SharedPreferences;

import com.kooo.evcam.AppConfig;
import com.kooo.evcam.AppLog;
import com.kooo.evcam.side.SideSettings;

/**
 * AutoCam 1.1.0: once after the update: settings whose screens are gone are put back, so nothing keeps running that
 * nobody can switch off any more. What the driver chose and can still choose stays as it is.
 */
public final class Upgrade {
    private static final String DONE = "upgraded_to_110";

    private Upgrade() {}

    public static void run(Context c, AppConfig cfg) {
        com.kooo.evcam.straight.StraightSettings.upgrade(c, c.getApplicationContext().getSharedPreferences("app_config", Context.MODE_PRIVATE));
        SharedPreferences p = c.getApplicationContext().getSharedPreferences("upgrade", Context.MODE_PRIVATE);
        if (p.getBoolean(DONE, false)) return;
        StringBuilder log = new StringBuilder();
        // the side cameras: on only if something of the old blind-spot windows was really on
        if (cfg.isBlindSpotGlobalEnabled()) {
            boolean any = cfg.isTurnSignalLinkageEnabled() || cfg.isDoorLinkageEnabled();
            cfg.setBlindSpotGlobalEnabled(any);
            SideSettings s = new SideSettings(c);
            s.setBoth(cfg.isLongViewModeEnabled());
            s.setDoors(cfg.isDoorLinkageEnabled());
            log.append("side cameras ").append(any ? "on" : "off").append("; ");
        }
        // functions that left the app
        if (cfg.isMjpegStreamEnabled()) { cfg.setMjpegStreamEnabled(false); log.append("stream off; "); }
        if (cfg.isSecondaryDisplayEnabled()) { cfg.setSecondaryDisplayEnabled(false); log.append("second screen off; "); }
        if (cfg.isMainFloatingEnabled()) { cfg.setMainFloatingEnabled(false); log.append("camera window off; "); }
        if (cfg.isMockTurnSignalFloatingEnabled()) { cfg.setMockTurnSignalFloatingEnabled(false); log.append("test turn signal off; "); }
        if (cfg.isPreviewCorrectionEnabled()) { cfg.setPreviewCorrectionEnabled(false); log.append("tile shift off; "); }
        if (cfg.getTonemapMode() != AppConfig.TONEMAP_MODE_DEFAULT) cfg.setTonemapMode(AppConfig.TONEMAP_MODE_DEFAULT);
        if (cfg.getEffectMode() != AppConfig.EFFECT_MODE_DEFAULT) cfg.setEffectMode(AppConfig.EFFECT_MODE_DEFAULT);
        String car = cfg.getCarModel();
        if (!AppConfig.CAR_MODEL_GALAXY_E5.equals(car) && !AppConfig.CAR_MODEL_PHONE.equals(car)) {
            cfg.setCarModel(AppConfig.CAR_MODEL_GALAXY_E5);
            log.append("car ").append(car).append(" -> EX5; ");
        }
        p.edit().putBoolean(DONE, true).apply();
        AppLog.i("Upgrade", "Settings of 1.1.0: " + (log.length() == 0 ? "nothing to change" : log));
    }
}
