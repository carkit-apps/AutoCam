package com.kooo.evcam;

import android.content.Context;

/** This app's version, for the screen and for the name it gives itself towards a server. */
public final class AppVersion {
    private AppVersion() {}

    public static String name(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "";
        }
    }
}
