package com.kooo.evcam.ui.pages;

import android.Manifest;
import android.app.AppOpsManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Process;
import android.provider.Settings;
import android.view.View;
import android.widget.LinearLayout;

import com.kooo.evcam.AccessibilityHelper;
import com.kooo.evcam.AppConfig;
import com.kooo.evcam.AppLog;
import com.kooo.evcam.MainActivity;
import com.kooo.evcam.R;
import com.kooo.evcam.WakeUpHelper;
import com.kooo.evcam.drive.CarkitWatch;
import com.kooo.evcam.setup.AllowAll;
import com.kooo.evcam.side.SideSettings;
import com.kooo.evcam.ui.kit.Kit;
import com.kooo.evcam.ui.kit.Section;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/** What Android has to allow, why AutoCam asks for it, and whether it is allowed now. */
public final class PermissionsPage extends Section {
    /** The one request code for permissions asked from a page. */
    public static final int REQUEST = 4711;

    private static final class Item {
        final BooleanSupplier given;
        Kit.Row row;
        View allow, allowed;
        Item(BooleanSupplier g) { given = g; }
    }

    private final List<Item> items = new ArrayList<>();
    private View all;

    public PermissionsPage(MainActivity act, Kit k) { super("permissions", R.drawable.kit_permissions, "Permissions", act, k); }

    @Override public String parent() { return "app"; }

    @Override protected View build() {
        LinearLayout p = page();
        p.addView(backHead("Permissions"));
        LinearLayout quick = k.card();
        k.rows(quick, k.row("Allow all at once", "While this car's ADB is open, AutoCam can allow everything it needs by itself. Or allow them one by one below.",
                k.button("Allow all", true, v -> allowAll(act, k, this::refresh))).view);
        all = quick;
        p.addView(quick, gapTop());
        LinearLayout a = k.card("Needed for recording");
        k.rows(a, item("Camera", "To record and to show the cameras.", () -> cameraOk(act), () -> ask(Manifest.permission.CAMERA)),
                item("Files", "To save videos and photos, in the car or on a USB stick, and to delete the oldest ones.", () -> filesOk(act), this::askFiles),
                item("Run in the background", "So Android doesn't stop AutoCam while you use other apps.", () -> WakeUpHelper.isIgnoringBatteryOptimizations(act), () -> WakeUpHelper.requestIgnoreBatteryOptimizations(act)));
        p.addView(a, gapTop());
        LinearLayout b = k.card("Needed for some functions");
        List<View> some = new ArrayList<>(java.util.Arrays.asList(
                item("Show over other apps", "For recording that starts by itself, the side cameras" + (com.kooo.evcam.drive.ThisCar.isEx5(act) ? ", the floating buttons and the steering-wheel key." : " and the floating buttons."), () -> WakeUpHelper.hasOverlayPermission(act), () -> WakeUpHelper.requestOverlayPermission(act)),
                item("See which app is open", "So AutoCam never puts a window over the car's own camera view. It looks only at that.", () -> usageOk(act), () -> open(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))),
                item("Location", "Only for sentry mode's \"Pause at home\". Android also wants it before an app may read the name of the Wi-Fi.", () -> granted(act, Manifest.permission.ACCESS_FINE_LOCATION), () -> ask(Manifest.permission.ACCESS_FINE_LOCATION)),
                item("Restart helper", "Under Accessibility. It starts AutoCam again if the car stops it. It can't see or touch what is on the screen.", () -> AccessibilityHelper.isAccessibilityServiceEnabled(act), () -> open(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)))));
        if (carkitInstalled(act)) {
            some.add(item("Read Android's log", "Only for sentry mode with \"Keep the car awake\": before it switches the car off, it looks whether Carkit still keeps the car awake. Without it, the car is left on.",
                    () -> granted(act, Manifest.permission.READ_LOGS), () -> allowAll(act, k, this::refresh)));
        }
        k.rows(b, some.toArray(new View[0]));
        p.addView(b, gapTop());
        return p;
    }

    private View item(String title, String why, BooleanSupplier given, Runnable ask) {
        Item i = new Item(given);
        LinearLayout end = k.horizontal();
        i.allow = k.button("Allow", true, v -> ask.run());
        LinearLayout ok = k.horizontal();
        ok.addView(k.icon(R.drawable.kit_check, 36, R.color.kit_good));
        android.widget.TextView t = k.text("Allowed", Kit.CHILD_TITLE, R.color.kit_good);
        t.setPadding(k.dp(12), 0, k.dp(16), 0);
        ok.addView(t);
        i.allowed = ok;
        end.addView(i.allow);
        end.addView(ok);
        i.row = k.row(title, why, end);
        items.add(i);
        return i.row.view;
    }

    // ---- what is allowed

    static boolean granted(Context c, String p) { return c.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED; }

    static boolean cameraOk(Context c) { return granted(c, Manifest.permission.CAMERA); }

    static boolean filesOk(Context c) {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ? Environment.isExternalStorageManager() : granted(c, Manifest.permission.WRITE_EXTERNAL_STORAGE);
    }

    static boolean carkitInstalled(Context c) {
        try {
            c.getPackageManager().getPackageInfo(CarkitWatch.PACKAGE, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    static boolean usageOk(Context c) {
        AppOpsManager ops = (AppOpsManager) c.getSystemService(Context.APP_OPS_SERVICE);
        return ops != null && ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.getPackageName()) == AppOpsManager.MODE_ALLOWED;
    }

    /** What is missing for the functions that are on now, in a few words; "" = nothing. */
    static String missing(Context c, AppConfig cfg) {
        List<String> m = new ArrayList<>();
        if (!cameraOk(c)) m.add("camera");
        if (!filesOk(c)) m.add("files");
        if (!WakeUpHelper.isIgnoringBatteryOptimizations(c)) m.add("run in the background");
        boolean windows = cfg.isDriveRecordingEnabled() || SideSettings.isOn(cfg) || cfg.isFloatingWindowEnabled() || cfg.isRecordingFloatingEnabled() || cfg.isCustomKeyWakeupEnabled();
        if (windows && !WakeUpHelper.hasOverlayPermission(c)) m.add("show over other apps");
        if ((SideSettings.isOn(cfg) || cfg.isCustomKeyWakeupEnabled()) && !usageOk(c)) m.add("see which app is open");
        if (cfg.isSentryModeEnabled() && !cfg.isSentryAlsoAtHome() && !granted(c, Manifest.permission.ACCESS_FINE_LOCATION)) m.add("location");
        return String.join(", ", m);
    }

    // ---- asking

    /** Everything on this page that ADB can give, given by AutoCam itself (setup/AllowAll); then says how it went. */
    public static void allowAll(MainActivity act, Kit k, Runnable then) {
        k.snackbar("Asking the car's ADB…");
        AllowAll.run(act, carkitInstalled(act), r -> {
            if (act.isFinishing() || act.isDestroyed()) return;
            act.onAllowedThroughAdb();
            boolean ok = basics(act);
            k.snackbar(ok ? "Everything AutoCam needs is allowed." : r == AllowAll.Result.CLOSED ? "This car's ADB is closed. Open it first, or allow them one by one under App, Permissions."
                    : r == AllowAll.Result.KEY ? "This car's ADB only answers computers it knows. Allow them one by one under App, Permissions."
                    : "The car didn't allow everything. Look under App, Permissions.");
            then.run();
        });
    }

    /** All that "Allow all" gives, whatever is switched on (without the log permission). */
    public static boolean basics(Context c) {
        return cameraOk(c) && filesOk(c) && WakeUpHelper.isIgnoringBatteryOptimizations(c) && WakeUpHelper.hasOverlayPermission(c) && usageOk(c) && granted(c, Manifest.permission.ACCESS_FINE_LOCATION);
    }

    private void ask(String permission) {
        // after two refusals Android no longer asks: then the app's page in the settings
        if (!act.shouldShowRequestPermissionRationale(permission) && cfg.wasPermissionAsked(permission)) {
            open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + act.getPackageName())));
            return;
        }
        cfg.setPermissionAsked(permission);
        act.requestPermissions(new String[]{permission}, REQUEST);
    }

    private void askFiles() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) { ask(Manifest.permission.WRITE_EXTERNAL_STORAGE); return; }
        try {
            act.startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + act.getPackageName())));
        } catch (RuntimeException e) {
            open(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
        }
    }

    private void open(Intent i) {
        try {
            act.startActivity(i);
        } catch (RuntimeException e) {
            AppLog.w("PermissionsPage", "No settings page for " + i.getAction() + ": " + e.getMessage());
            k.snackbar("This car has no settings page for that. Open the car's ADB, then tap \"Allow all\" at the top.");
        }
    }

    @Override public void refresh() {
        for (Item i : items) {
            boolean ok = i.given.getAsBoolean();
            Kit.shown(i.allow, !ok);
            Kit.shown(i.allowed, ok);
        }
        if (all != null) Kit.shown(all, !basics(act) || carkitInstalled(act) && !granted(act, Manifest.permission.READ_LOGS));
    }
}
