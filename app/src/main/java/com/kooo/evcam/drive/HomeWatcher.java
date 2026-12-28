package com.kooo.evcam.drive;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.ScanResult;
import android.net.wifi.SupplicantState;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import com.kooo.evcam.AppConfig;
import com.kooo.evcam.AppLog;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * EVCam Car: the Android side of HomeRules. Reads the connected Wi-Fi (name and protection) and, only when asked,
 * one position from the car's GPS. Main thread only.
 *
 * Location is never tracked: there is no running location listener and no periodic GPS. takeFix() uses the last
 * known position if it is recent and exact enough, else asks the GPS for one position and gives up after a time
 * limit; either way the request is removed at once. The DriveRecordingManager calls it only in the moments listed
 * there (the car going to P with sentry on, when the home Wi-Fi did not already decide), and the "Set home here"
 * button calls it.
 *
 * Reading the Wi-Fi name also needs the location permission on Android 11 (no GPS is used for it). An app without
 * a screen in front gets it only while its foreground service may use location: CameraForegroundService carries the
 * "location" type for that, and has it when it was (re)started while EVCam was visible, as when a recording starts
 * from the hidden main screen. Without it the name reads as hidden, there is no position, and the verdict is "not
 * known": sentry records.
 */
public final class HomeWatcher {
    private static final String TAG = "DriveRecording";

    public interface Listener {
        /** The Wi-Fi changed while it was being watched, or the home settings changed through this class. */
        void onHomeInputsChanged(String what);
    }

    public interface FixCallback {
        /** fix null: none within the limit (how says why). */
        void onFix(HomeRules.Fix fix, String how);
    }

    private final Context context;
    private final AppConfig config;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());

    private HomeRules.Wifi wifi = new HomeRules.Wifi();
    private BroadcastReceiver wifiReceiver;
    private HomeRules.Fix lastFix = new HomeRules.Fix();
    private String lastFixHow = "";

    // the one position request that may be open
    private LocationListener pendingListener;
    private Runnable pendingTimeout;
    private final List<FixCallback> pendingCallbacks = new ArrayList<>();
    private float pendingMaxAccuracy;

    public HomeWatcher(Context context, AppConfig config, Listener listener) {
        this.context = context;
        this.config = config;
        this.listener = listener;
    }

    public HomeRules.Config config() {
        HomeRules.Config c = new HomeRules.Config();
        c.wifiName = config.getHomeWifiName();
        c.lat = config.getHomePlaceLat();
        c.lon = config.getHomePlaceLon();
        c.by = config.getHomePlaceBy();
        c.radiusM = config.getHomeRadiusM();
        c.allowOpenForTest = config.isHomeWifiOpenAllowedForTest();
        return c;
    }

    // ------------------------------------------------------------------ the Wi-Fi

    public HomeRules.Wifi wifiNow() { return wifi; }

    public boolean wifiIsHome() { return HomeRules.wifiHome(config(), wifi, new StringBuilder()); }

    /** Reads the connected Wi-Fi now: its name, and whether this very access point has a password (HomeRules.connectedSecurity). */
    @SuppressWarnings("deprecation")
    public HomeRules.Wifi refreshWifi() {
        HomeRules.Wifi w = new HomeRules.Wifi();
        try {
            WifiManager wm = (WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            WifiInfo info = wm == null ? null : wm.getConnectionInfo();
            String s = info == null ? "" : HomeRules.norm(info.getSSID());
            boolean readable = info != null && info.getNetworkId() != -1 && !s.isEmpty() && !"<unknown ssid>".equals(s);
            boolean completed = info != null && info.getSupplicantState() == SupplicantState.COMPLETED;
            boolean up = wifiNetworkUp(cm);
            if (readable && (completed || up)) w.ssid = s;
            else if (up || (completed && info.getIpAddress() != 0)) w.ssid = "";
            if (w.ssid != null && !w.ssid.isEmpty() && wm != null) {
                List<String[]> heard = new ArrayList<>();
                List<ScanResult> results = wm.getScanResults();
                if (results != null) {
                    for (ScanResult r : results) heard.add(new String[] { r.SSID, r.BSSID, r.capabilities });
                }
                w.security = HomeRules.connectedSecurity(w.ssid, info.getBSSID(), heard);
            }
        } catch (RuntimeException ignored) { }
        wifi = w;
        return w;
    }

    /**
     * Watches for the Wi-Fi joining or leaving (a broadcast; nothing is polled). Used while in P with a verdict that
     * is not "at home", so the home Wi-Fi joining a little after parking still counts.
     */
    public void watchWifi(boolean on) {
        if (on && wifiReceiver == null) {
            wifiReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent i) {
                    HomeRules.Wifi before = wifi;
                    refreshWifi();
                    if (!eq(before.ssid, wifi.ssid) || !eq(before.security, wifi.security)) changed("Wi-Fi");
                }
            };
            try {
                IntentFilter f = new IntentFilter(WifiManager.NETWORK_STATE_CHANGED_ACTION);
                f.addAction(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION);   // the access point's protection is known from here on
                context.registerReceiver(wifiReceiver, f);
            } catch (RuntimeException e) {
                wifiReceiver = null;
            }
        } else if (!on && wifiReceiver != null) {
            try { context.unregisterReceiver(wifiReceiver); } catch (RuntimeException ignored) { }
            wifiReceiver = null;
        }
    }

    // ------------------------------------------------------------------ one position, on demand

    public boolean fixPending() { return pendingListener != null; }

    public HomeRules.Fix lastFix() { return lastFix; }

    /**
     * One position: the last known one if it was taken at notBefore (wall ms) or later and is at most maxAccuracyM
     * (metres), else one asked from the GPS, waited for at most timeoutMs. The request is removed as soon as a position
     * this exact arrives, or at the time limit. A request already open is shared, not doubled.
     */
    public void takeFix(float maxAccuracyM, long notBefore, long timeoutMs, String why, FixCallback cb) {
        long now = System.currentTimeMillis();
        HomeRules.Fix known = lastKnown();
        if (known != null && known.at >= notBefore && known.at <= now + 5_000 && !Float.isNaN(known.accuracyM) && known.accuracyM <= maxAccuracyM) {
            remember(known, "last known position, " + ((now - known.at) / 1000) + " s old");
            AppLog.d(TAG, "location read (" + why + "): " + lastFixHow + ", no GPS request");
            cb.onFix(known, lastFixHow);
            return;
        }
        pendingCallbacks.add(cb);
        if (pendingListener != null) return;
        LocationManager lm = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null || !granted(Manifest.permission.ACCESS_FINE_LOCATION)) {
            finishFix(null, lm == null ? "no location service" : "no location permission");
            return;
        }
        pendingMaxAccuracy = maxAccuracyM;
        final long asked = now;
        pendingListener = new LocationListener() {
            @Override
            public void onLocationChanged(Location l) {
                if (l == null || pendingListener != this) return;
                if (l.hasAccuracy() && l.getAccuracy() > pendingMaxAccuracy) return;     // wait for a better one
                HomeRules.Fix f = new HomeRules.Fix(l.getLatitude(), l.getLongitude(), l.hasAccuracy() ? l.getAccuracy() : Float.NaN,
                        l.getTime() > 0 ? l.getTime() : System.currentTimeMillis());
                finishFix(f, "GPS, " + ((System.currentTimeMillis() - asked) / 1000) + " s");
            }
            @Override public void onStatusChanged(String p, int s, Bundle b) { }
            @Override public void onProviderEnabled(String p) { }
            @Override public void onProviderDisabled(String p) { }
        };
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 0, 0, pendingListener, Looper.getMainLooper());
        } catch (SecurityException | IllegalArgumentException e) {
            finishFix(null, "GPS not given: " + e.getMessage());
            return;
        }
        AppLog.d(TAG, "location read (" + why + "): asking the GPS for one position, at most " + (timeoutMs / 1000) + " s");
        pendingTimeout = () -> finishFix(null, "no GPS position within " + (timeoutMs / 1000) + " s");
        main.postDelayed(pendingTimeout, timeoutMs);
    }

    /** Ends an open position request (leaving P, the option switched off). */
    public void cancelFix() {
        if (pendingListener == null) return;
        pendingCallbacks.clear();
        finishFix(null, "cancelled");
    }

    private void finishFix(HomeRules.Fix f, String how) {
        if (pendingListener != null) {
            try {
                LocationManager lm = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
                if (lm != null) lm.removeUpdates(pendingListener);
            } catch (RuntimeException ignored) { }
            pendingListener = null;
            AppLog.d(TAG, "GPS request removed (" + (f != null ? "position after " + how.replace("GPS, ", "") : how) + ")");
        }
        if (pendingTimeout != null) {
            main.removeCallbacks(pendingTimeout);
            pendingTimeout = null;
        }
        if (f != null) remember(f, how);
        List<FixCallback> cbs = new ArrayList<>(pendingCallbacks);
        pendingCallbacks.clear();
        for (FixCallback cb : cbs) {
            try { cb.onFix(f, how); } catch (RuntimeException e) { AppLog.e(TAG, "home fix callback: " + e.getMessage()); }
        }
    }

    private void remember(HomeRules.Fix f, String how) {
        lastFix = f;
        lastFixHow = how;
    }

    private HomeRules.Fix lastKnown() {
        try {
            LocationManager lm = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
            if (lm == null) return null;
            Location best = null;
            for (String p : lm.getAllProviders()) {
                Location l = lm.getLastKnownLocation(p);
                if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
            }
            if (best == null) return null;
            return new HomeRules.Fix(best.getLatitude(), best.getLongitude(), best.hasAccuracy() ? best.getAccuracy() : Float.NaN,
                    best.getTime() > 0 ? best.getTime() : System.currentTimeMillis());
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ the settings

    /** Learning on the home Wi-Fi: saves the place if HomeRules.learn says so. Returns true if it changed. */
    public boolean learnFrom(HomeRules.Fix f) {
        HomeRules.Config c = config();
        double[] p = HomeRules.learn(c, wifi, f, true, System.currentTimeMillis());
        if (p == null) return false;
        config.setHomePlace(p[0], p[1], HomeRules.BY_LEARNT);
        config.setHomePlaceLearntAt(System.currentTimeMillis());
        config.setHomePlaceAccuracyM(f.accuracyM);
        AppLog.d(TAG, (c.placeSet() ? "home place refined" : "home place learnt") + " on the home Wi-Fi (in P, GPS ±" + Math.round(f.accuracyM) + " m)");
        return true;
    }

    // ---- "Set home here" (AutoCam 1.1.0): the GPS is watched live until the person takes a position or closes the box

    public interface Measuring {
        /** A new position: how exact it is (metres, NaN if the car does not say). */
        void onPosition(HomeRules.Fix fix);
        /** The GPS cannot be used: why, in words. */
        void onNoGps(String why);
    }

    private LocationListener measuring;

    /** Starts the live reading. Ends with stopMeasuring(); whoever starts it has to stop it. */
    public void startMeasuring(Measuring m) {
        stopMeasuring();
        refreshWifi();
        LocationManager lm = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null || !granted(Manifest.permission.ACCESS_FINE_LOCATION)) { m.onNoGps("AutoCam may not read the location. Allow it on the page \"App\", \"Permissions\"."); return; }
        if (!locationOn()) { m.onNoGps("Location is switched off in the car's settings."); return; }
        measuring = new LocationListener() {
            @Override public void onLocationChanged(Location l) {
                if (l == null || measuring != this) return;
                m.onPosition(new HomeRules.Fix(l.getLatitude(), l.getLongitude(), l.hasAccuracy() ? l.getAccuracy() : Float.NaN, System.currentTimeMillis()));
            }
            @Override public void onStatusChanged(String p, int s, Bundle b) { }
            @Override public void onProviderEnabled(String p) { }
            @Override public void onProviderDisabled(String p) { }
        };
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 0, 0, measuring, Looper.getMainLooper());
            AppLog.d(TAG, "Set home here: reading the GPS");
        } catch (SecurityException | IllegalArgumentException e) {
            measuring = null;
            m.onNoGps("The car gives no GPS position (" + e.getMessage() + ").");
        }
    }

    public void stopMeasuring() {
        if (measuring == null) return;
        try {
            LocationManager lm = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
            if (lm != null) lm.removeUpdates(measuring);
        } catch (RuntimeException ignored) { }
        measuring = null;
        AppLog.d(TAG, "Set home here: GPS released");
    }

    /** Home is here. Takes the name of the Wi-Fi in use too, if none is set yet and it has a password. Returns that name, or null. */
    public String saveHome(HomeRules.Fix f) {
        config.setHomePlace(f.lat, f.lon, HomeRules.BY_BUTTON);
        config.setHomePlaceLearntAt(System.currentTimeMillis());
        config.setHomePlaceAccuracyM(f.accuracyM);
        remember(f, "Set home here");
        AppLog.d(TAG, "home place set by the button" + (Float.isNaN(f.accuracyM) ? "" : String.format(Locale.ROOT, " (±%.0f m)", f.accuracyM)));
        String name = null;
        if (!config().wifiSet() && wifi.ssid != null && !wifi.ssid.isEmpty() && HomeRules.secured(wifi.security)) {
            name = HomeRules.norm(wifi.ssid);
            config.setHomeWifiName(name);
            AppLog.d(TAG, "home Wi-Fi set by the button (the name is not logged)");
        }
        changed("home set");
        return name;
    }

    public void forgetPlace() {
        config.clearHomePlace();
        AppLog.d(TAG, "home place forgotten");
        changed("home place forgotten");
    }

    // ------------------------------------------------------------------ texts

    /** Null while the location can be read, else what is missing. */
    public String permissionProblem() {
        if (!granted(Manifest.permission.ACCESS_FINE_LOCATION)) return "AutoCam may not read the location, so it can't tell when the car is at home. Allow it under App, Permissions.";
        if (!locationOn()) return "Location is switched off in the car's settings, so AutoCam can't tell when the car is at home.";
        return null;
    }

    /** The Wi-Fi in use, for the line under the home Wi-Fi's name. */
    public String wifiText() {
        HomeRules.Config c = config();
        if (wifi.ssid == null) return "The car is not on Wi-Fi now.";
        if (wifi.ssid.isEmpty()) return "The car is on Wi-Fi, but its name can't be read.";
        String name = "\"" + HomeRules.norm(wifi.ssid) + "\"";
        if (!c.wifiSet() || !HomeRules.same(wifi.ssid, c.wifiName)) return "The car is on " + name + " now.";
        if (wifi.security == null) return "The car is on " + name + " now. AutoCam doesn't know yet if this one has a password.";
        if (!HomeRules.wifiHome(c, wifi, new StringBuilder())) return "The car is on a network called " + name + " without a password. It doesn't count as home.";
        return "The car is on " + name + " now, with a password: at home.";
    }

    public String configText() {
        HomeRules.Config c = config();
        String w = c.wifiSet() ? "home Wi-Fi \"" + HomeRules.norm(c.wifiName) + "\"" : "no home Wi-Fi";
        String p = c.placeSet() ? "home place " + (HomeRules.BY_BUTTON.equals(c.by) ? "set by the button" : "learnt on the home Wi-Fi") + ", radius " + c.radiusM + " m" : "no home place";
        return w + ", " + p;
    }

    // ------------------------------------------------------------------ inside

    private boolean granted(String p) {
        try { return context.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED; } catch (RuntimeException e) { return false; }
    }

    private boolean locationOn() {
        try {
            LocationManager lm = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
            return lm != null && (android.os.Build.VERSION.SDK_INT < 28 || lm.isLocationEnabled());
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static boolean wifiNetworkUp(ConnectivityManager cm) {
        if (cm == null) return false;
        try {
            Network[] all = cm.getAllNetworks();
            if (all == null) return false;
            for (Network n : all) {
                NetworkCapabilities c = cm.getNetworkCapabilities(n);
                if (c != null && c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !c.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return true;
            }
        } catch (RuntimeException ignored) { }
        return false;
    }

    private static boolean eq(String a, String b) { return a == null ? b == null : a.equals(b); }

    private void changed(String what) {
        if (listener != null) {
            try { listener.onHomeInputsChanged(what); } catch (RuntimeException ignored) { }
        }
    }
}
