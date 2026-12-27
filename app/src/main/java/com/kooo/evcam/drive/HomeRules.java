package com.kooo.evcam.drive;

import java.util.Locale;

/**
 * EVCam Car: "Sentry mode: off at home". Is the car at home? No Android in it (HomeWatcher is the Android side), so it
 * is tested on the desk.
 *
 * The ideas are Carkit's (its HomeCheck and AaRules), copied, not shared: EVCam decides for itself and works without
 * Carkit installed.
 *
 * Home is either of:
 *   1. The home Wi-Fi: the head unit is connected to a network of the home name, and that network has a password
 *      (WPA2/WPA3 personal or enterprise). Anyone can open a hotspot of the same name, so an open network, OWE
 *      ("encrypted, no password") or WEP does not count. The protection is read from the scan results of that name,
 *      and the weakest one counts: an open copy of the name nearby means no.
 *   2. The home place: a position within the radius (150 m by default) of the home place. The place is set by the
 *      "Set home here" button, or learnt while the car is in P on the home Wi-Fi with a good fix (a place set by the
 *      button is never moved by learning).
 * Anything else is "not home" (the place says away) or "not known" (no Wi-Fi of that name, no usable position, or no
 * home set). Both count as not home: sentry records.
 */
public final class HomeRules {
    public static final String OPEN = "open", OWE = "OWE", PSK = "WPA-PSK", SAE = "WPA3-SAE", EAP = "EAP", WEP = "WEP";

    public static final int DEFAULT_RADIUS_M = 150, MIN_RADIUS_M = 30, MAX_RADIUS_M = 2000;
    /** A fix less exact than this (metres) says nothing about home. */
    public static final float MAX_USABLE_ACCURACY_M = 200;
    /** A fix this exact (metres) may teach the home place. */
    public static final float LEARN_ACCURACY_M = 50;
    /** In P the car asks for a position this exact, or takes none. */
    public static final float PARK_ACCURACY_M = 100;
    /** "Set home here": good enough as it is; and still usable if the person says so, after a warning. */
    public static final float BUTTON_GOOD_M = 25, BUTTON_USABLE_M = 100;
    /** A learnt place is moved toward a new fix by this share (the car does not always stand on the same spot). */
    public static final double LEARN_WEIGHT = 0.2;
    /** A fix counts this long for the "Set home here" button (the car stands still) and for learning. */
    public static final long FIX_MAX_AGE_MS = 2 * 60_000;
    /**
     * In P a fix counts only if taken at most this long before the car went to P, or later: before that the car was
     * still driving (two minutes of driving can be two kilometres).
     */
    public static final long PARK_FIX_SLACK_MS = 10_000;

    public static final String BY_BUTTON = "button", BY_LEARNT = "learnt";

    private HomeRules() { }

    /** What home is (from the settings). */
    public static final class Config {
        public String wifiName = "";
        public double lat = Double.NaN, lon = Double.NaN;
        /** BY_BUTTON or BY_LEARNT; "" when no place. */
        public String by = "";
        public int radiusM = DEFAULT_RADIUS_M;
        /** Tests only (the emulator's Wi-Fi is open): an open network of the home name counts. Not in the settings. */
        public boolean allowOpenForTest;

        public boolean placeSet() { return !Double.isNaN(lat) && !Double.isNaN(lon); }
        public boolean wifiSet() { return !norm(wifiName).isEmpty(); }
        public boolean anySet() { return placeSet() || wifiSet(); }
    }

    /** The Wi-Fi as read: ssid null = not connected; "" = connected but the name is hidden (no location permission). */
    public static final class Wifi {
        public String ssid;
        /** OPEN, OWE, WEP, PSK, SAE, EAP (the weakest among the scan results of that name), or null when not known. */
        public String security;

        public Wifi() { }
        public Wifi(String ssid, String security) { this.ssid = ssid; this.security = security; }
    }

    /** A position: NaN lat when there is none. */
    public static final class Fix {
        public double lat = Double.NaN, lon = Double.NaN;
        public float accuracyM = Float.NaN;
        /** Wall-clock time the fix was taken. */
        public long at;

        public Fix() { }
        public Fix(double lat, double lon, float accuracyM, long at) { this.lat = lat; this.lon = lon; this.accuracyM = accuracyM; this.at = at; }
        public boolean has() { return !Double.isNaN(lat) && !Double.isNaN(lon); }
    }

    public static final int HOME = 0, AWAY = 1, UNKNOWN = 2;

    public static final class Verdict {
        public int value = UNKNOWN;
        public boolean byWifi, byPlace;
        public double distanceM = Double.NaN;
        /** What was looked at and how it came out, for the log and the screen. */
        public String text = "";

        public boolean home() { return value == HOME; }
        public String word() { return value == HOME ? "at home" : value == AWAY ? "not at home" : "home not known"; }
    }

    // ------------------------------------------------------------------ the Wi-Fi

    /** Is this Wi-Fi the home Wi-Fi (the name, with a password)? Sets the text of the Wi-Fi part. */
    public static boolean wifiHome(Config c, Wifi w, StringBuilder why) {
        if (!c.wifiSet()) { why.append("no home Wi-Fi set"); return false; }
        String home = "\"" + norm(c.wifiName) + "\"";
        if (w == null || w.ssid == null) { why.append("not on Wi-Fi"); return false; }
        if (w.ssid.isEmpty()) { why.append("on a Wi-Fi whose name cannot be read (no location permission, or location off)"); return false; }
        if (!same(w.ssid, c.wifiName)) { why.append("on \"").append(norm(w.ssid)).append("\", not ").append(home); return false; }
        if (w.security == null) { why.append("on ").append(home).append(", password not known (no scan result)"); return false; }
        if (!secured(w.security) && !(c.allowOpenForTest && (OPEN.equals(w.security) || OWE.equals(w.security)))) {
            why.append("on ").append(home).append(" but it has no password (").append(w.security).append("): not trusted");
            return false;
        }
        why.append("on ").append(home).append(secured(w.security) ? " with a password" : " (open, allowed for a test)");
        return true;
    }

    // ------------------------------------------------------------------ the verdict

    /**
     * The verdict now. notBefore: a fix taken before this wall-clock time does not count (in P: the time the car went to
     * P minus PARK_FIX_SLACK_MS).
     */
    public static Verdict decide(Config c, Wifi w, Fix f, long notBefore) {
        Verdict v = new Verdict();
        if (!c.anySet()) {
            v.text = "no home set (no Wi-Fi name, no place)";
            return v;
        }
        StringBuilder wt = new StringBuilder();
        v.byWifi = wifiHome(c, w, wt);
        StringBuilder pt = new StringBuilder();
        Boolean place = null;
        if (!c.placeSet()) {
            pt.append("no home place");
        } else if (f == null || !f.has()) {
            pt.append("no position");
        } else if (f.at < notBefore) {
            pt.append("position too old");
        } else if (!Float.isNaN(f.accuracyM) && f.accuracyM > MAX_USABLE_ACCURACY_M) {
            pt.append(String.format(Locale.ROOT, "position too rough (±%.0f m)", f.accuracyM));
        } else {
            v.distanceM = meters(c.lat, c.lon, f.lat, f.lon);
            place = v.distanceM <= c.radiusM;
            pt.append(String.format(Locale.ROOT, "%.0f m from the home place (radius %d m%s)", v.distanceM, c.radiusM,
                    Float.isNaN(f.accuracyM) ? "" : String.format(Locale.ROOT, ", GPS ±%.0f m", f.accuracyM)));
        }
        v.byPlace = place != null && place;
        v.value = v.byWifi || v.byPlace ? HOME : place != null ? AWAY : UNKNOWN;
        v.text = "Wi-Fi: " + wt + "; place: " + pt;
        return v;
    }

    // ------------------------------------------------------------------ learning

    /**
     * Learning on the home Wi-Fi: returns the new place (lat, lon) or null when nothing changes. Only while the car is
     * in P (so driving off while still connected does not move it), only with a fresh, exact fix, never over a place
     * set by the button. No place yet, or the fix is outside the radius: the place is the fix. Inside: moved toward it.
     */
    public static double[] learn(Config c, Wifi w, Fix f, boolean inPark, long now) {
        if (!inPark || f == null || !f.has()) return null;
        if (!wifiHome(c, w, new StringBuilder())) return null;
        if (Float.isNaN(f.accuracyM) || f.accuracyM > LEARN_ACCURACY_M) return null;
        if (now - f.at > FIX_MAX_AGE_MS) return null;
        if (BY_BUTTON.equals(c.by) && c.placeSet()) return null;
        if (!c.placeSet()) return new double[] { f.lat, f.lon };
        double d = meters(c.lat, c.lon, f.lat, f.lon);
        if (d > c.radiusM) return new double[] { f.lat, f.lon };
        if (d < 5) return null;
        return new double[] { c.lat + (f.lat - c.lat) * LEARN_WEIGHT, c.lon + (f.lon - c.lon) * LEARN_WEIGHT };
    }

    public static final int FIX_GOOD = 0, FIX_ROUGH = 1, FIX_NO = 2;

    /** "Set home here": is this position good enough, usable with a warning, or not at all? */
    public static int forButton(Fix f, long now) {
        if (f == null || !f.has() || now - f.at > FIX_MAX_AGE_MS) return FIX_NO;
        if (Float.isNaN(f.accuracyM)) return FIX_ROUGH;
        return f.accuracyM <= BUTTON_GOOD_M ? FIX_GOOD : f.accuracyM <= BUTTON_USABLE_M ? FIX_ROUGH : FIX_NO;
    }

    // ------------------------------------------------------------------ helpers

    public static boolean secured(String security) {
        return PSK.equals(security) || SAE.equals(security) || EAP.equals(security);
    }

    /** ScanResult.capabilities ("[WPA2-PSK-CCMP][RSN-PSK-CCMP][ESS]") as one of OPEN, OWE, WEP, PSK, SAE, EAP. */
    public static String security(String capabilities) {
        if (capabilities == null) return null;
        String c = capabilities.toUpperCase(Locale.US);
        if (c.contains("SAE")) return SAE;
        if (c.contains("PSK")) return PSK;
        if (c.contains("EAP")) return EAP;
        if (c.contains("OWE")) return OWE;
        if (c.contains("WEP")) return WEP;
        return OPEN;
    }

    /**
     * The protection of the network the car is connected to. heard: { name, access point address, capabilities } of every
     * network in the last scan. The access point in use must be among them (else null: not known); of all access points
     * with that name the weakest counts, so an open copy of the name nearby means no as well.
     */
    public static String connectedSecurity(String ssid, String bssid, Iterable<String[]> heard) {
        java.util.List<String> kinds = new java.util.ArrayList<>();
        boolean mine = false;
        for (String[] h : heard) {
            if (h[0] == null || !same(h[0], ssid)) continue;
            kinds.add(security(h[2]));
            if (bssid != null && bssid.equalsIgnoreCase(h[1])) mine = true;
        }
        String weakest = weakest(kinds);
        return mine || (weakest != null && !secured(weakest)) ? weakest : null;
    }

    /** The weakest of several protections (the scan results of one name): one without a password wins; null if none. */
    public static String weakest(Iterable<String> securities) {
        String out = null;
        for (String s : securities) {
            if (s == null) continue;
            if (!secured(s)) return s;
            if (out == null || PSK.equals(s)) out = s;
        }
        return out;
    }

    public static boolean same(String a, String b) { return norm(a).equals(norm(b)); }

    /** Android writes a network's name in quotes in some places: compared without them and without outer spaces. */
    public static String norm(String ssid) {
        if (ssid == null) return "";
        String s = ssid.trim();
        if (s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) s = s.substring(1, s.length() - 1);
        return s;
    }

    public static int clampRadius(int m) { return Math.max(MIN_RADIUS_M, Math.min(MAX_RADIUS_M, m)); }

    /** Great-circle distance in metres. */
    public static double meters(double lat1, double lon1, double lat2, double lon2) {
        double r = 6_371_000, p1 = Math.toRadians(lat1), p2 = Math.toRadians(lat2);
        double dp = p2 - p1, dl = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dp / 2) * Math.sin(dp / 2) + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2);
        return 2 * r * Math.asin(Math.min(1, Math.sqrt(a)));
    }
}
