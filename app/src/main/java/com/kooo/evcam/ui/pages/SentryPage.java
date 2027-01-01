package com.kooo.evcam.ui.pages;

import android.Manifest;
import android.content.pm.PackageManager;
import android.os.SystemClock;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.RadioGroup;
import android.widget.Switch;

import com.kooo.evcam.AppConfig;
import com.kooo.evcam.MainActivity;
import com.kooo.evcam.R;
import com.kooo.evcam.drive.CarWatch;
import com.kooo.evcam.drive.DriveRecordingManager;
import com.kooo.evcam.drive.HomeRules;
import com.kooo.evcam.drive.HomeWatcher;
import com.kooo.evcam.drive.KeepAwake;
import com.kooo.evcam.ui.HomeBox;
import com.kooo.evcam.ui.SentrySwitch;
import com.kooo.evcam.ui.kit.Kit;
import com.kooo.evcam.ui.kit.Section;
import com.kooo.evcam.ui.kit.State;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Recording that goes on in Park: when, how long the car may stay awake for it, and not at home. */
public final class SentryPage extends Section {
    private static final int[] RADII_M = {30, 50, 75, 100, 150, 200, 300, 500, 750, 1000, 1500, 2000};
    private static final int ID_ALWAYS = 0x5e1, ID_CHARGING = 0x5e2;

    private Kit.Hero head;
    private Switch sentry, awake, pause;
    private Kit.SubGroup options, awakeMore, homeMore;
    private RadioGroup when;
    private Kit.Row whenRow, awakeRow, wifiRow, placeRow, pauseRow, notAwakeRow;
    private Kit.SliderRow floor, cap, radius;
    private Kit.Problem problem;
    private LinearLayout about;
    private android.widget.TextView aboutMore;
    private View pauseLine;
    private Button placeSet, placeMap, placeForget, wifiButton;
    private long wifiReadAt;

    public SentryPage(MainActivity act, Kit k) { super("sentry", R.drawable.kit_sentry, "Sentry mode", act, k); }

    @Override protected View build() {
        LinearLayout p = page();
        LinearLayout c = k.card();
        sentry = k.toggle(this::setSentry);
        head = k.featureHead(R.drawable.kit_sentry, "Keep recording in Park", sentry);
        head.view.addView(k.tipButton("Sentry mode", "After you park, recording goes on with the same cameras and the same videos as while driving. The oldest videos make room for new ones.",
                "It never opens the car's windows, never switches the screen on, and records no sound."), 2, new LinearLayout.LayoutParams(k.dp(80), k.dp(80)));
        c.addView(head.view);
        about = k.vertical();
        about.addView(k.paragraph("A dashcam for the parked car: after you park, all cameras go on recording what happens around it."));
        aboutMore = k.paragraph("");
        about.addView(aboutMore);
        problem = k.problem();
        c.addView(problem.view);
        c.addView(about);

        options = k.subGroup();
        when = k.segments(new String[]{"Always", "Only while charging"}, new int[]{ID_ALWAYS, ID_CHARGING});
        k.onSegment(when, id -> { cfg.setSentryWhenParked(id == ID_CHARGING ? AppConfig.SENTRY_CHARGING : AppConfig.SENTRY_ALWAYS); changed(); });
        when.setLayoutParams(new LinearLayout.LayoutParams(k.dp(640), Kit.WRAP));
        whenRow = k.child("When parked", "", when);

        awake = k.toggle(on -> { cfg.setKeepAwakeEnabled(on); changed(); });
        awakeRow = k.child("Keep the car awake", "", awake);
        k.tip(awakeRow, "Keep the car awake", "A few minutes after you leave, the car switches its screen system off, and the cameras with it. With this on, AutoCam asks the car to stay awake while it records in Park.",
                "That takes about 150\u202FW from the car's battery plus the cameras: roughly 3.6\u202FkWh in a full day. If the climate control was on when you left, the car may switch it on again, and that takes more. So switch it off before you get out.",
                "It ends when you drive off, at the battery level or after the number of hours you set here. At those two limits AutoCam also switches the car off, but only if it is locked and nobody has opened a door.");
        awakeMore = k.subGroup();
        floor = k.slider("Stop at this battery level", null, true, k.bar().range(KeepAwake.MIN_FLOOR_PCT, KeepAwake.MAX_FLOOR_PCT, 5, null), v -> Kit.pct(v), v -> { cfg.setKeepAwakeFloorPct(v); changed(); });
        cap = k.slider("At most", null, true, k.bar().range(KeepAwake.MIN_CAP_H, KeepAwake.MAX_CAP_H, 1, null), v -> v == 1 ? "1 hour" : v + " hours", v -> { cfg.setKeepAwakeCapHours(v); changed(); });
        k.children(awakeMore, floor.view, cap.view);

        pause = k.toggle(on -> { cfg.setSentryAlsoAtHome(!on); changed(); });
        pauseRow = k.child("Pause at home", "In your own driveway nothing is recorded. Either of these two tells AutoCam that the car is at home:", pause);
        homeMore = k.subGroup();
        wifiButton = k.button("Change", false, v -> editWifi());
        wifiRow = k.child("Home Wi-Fi", "", wifiButton);
        k.tip(wifiRow, "Home Wi-Fi", "The car is at home while it is connected to the Wi-Fi with this name, but only if that very network has a password. Anyone can open a hotspot with the same name: one without a password never counts, and neither does yours while such a copy is in reach.",
                "AutoCam can't check the password itself, only the car can: it joined the network with it.");
        placeRow = k.stacked("Home place", "", placeButtons());
        placeRow.title.setTextSize(Kit.CHILD_TITLE);
        placeRow.sub.setTextSize(Kit.CHILD_SUB);
        radius = k.slider("Counts as home within", null, true, k.bar().steps(RADII_M, null), v -> v + Kit.NB + "m", v -> { cfg.setHomeRadiusM(v); changed(); });
        k.children(homeMore, wifiRow.view, placeRow.view, radius.view);

        notAwakeRow = k.child("The car isn't kept awake", "Only in a Geely EX5 (the electric one) can AutoCam ask the car to stay awake. It doesn't recognise your car as one, so it never changes anything in it. Recording ends when the car switches its screen system off. That is why the battery level and the number of hours can't be set here.", null);
        k.children(options, whenRow.view, com.kooo.evcam.drive.ThisCar.isEx5(act) ? awakeRow.view : notAwakeRow.view);
        options.body.addView(awakeMore.view);
        k.children(options, pauseRow.view);
        pauseLine = options.body.getChildAt(options.body.getChildCount() - 2);     // the line above it
        options.body.addView(homeMore.view);
        c.addView(options.view);
        p.addView(c);
        return p;
    }

    private View placeButtons() {
        LinearLayout l = k.horizontal();
        placeSet = k.button("Set home here", true, v -> setHere());
        placeMap = k.button("Show on a map", false, v -> box().showMap());
        placeForget = k.button("Forget", false, v -> k.confirm("Forget the home place?", false, "Forget", 2, () -> { watcher().forgetPlace(); changed(); },
                "The home Wi-Fi stays. AutoCam learns the place again the next time you park on the home Wi-Fi."));
        l.addView(placeSet);
        LinearLayout.LayoutParams m = new LinearLayout.LayoutParams(Kit.WRAP, k.dp(88));
        m.setMarginStart(k.dp(20));
        l.addView(placeMap, m);
        LinearLayout.LayoutParams f = new LinearLayout.LayoutParams(Kit.WRAP, k.dp(88));
        f.setMarginStart(k.dp(20));
        l.addView(placeForget, f);
        return l;
    }

    // ==================== actions ====================

    private void setSentry(boolean on) {
        if (on) SentrySwitch.confirmOn(k, cfg, () -> { SentrySwitch.set(act, true); refresh(); }, this::refresh);
        else { SentrySwitch.set(act, false); refresh(); }
    }

    private void changed() {
        DriveRecordingManager.get(act).onSettingsChanged();
        refresh();
    }

    private HomeWatcher watcher() { return DriveRecordingManager.get(act).homeWatcher(); }

    private HomeBox box() { return new HomeBox(act, k, cfg, watcher(), this::changed); }

    private void setHere() {
        if (act.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            act.requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION}, PermissionsPage.REQUEST);
            return;
        }
        box().setHere();
    }

    private void editWifi() {
        watcher().refreshWifi();
        String now = cfg.getHomeWifiName();
        HomeRules.Wifi w = watcher().wifiNow();
        String offer = now.isEmpty() && w.ssid != null && HomeRules.secured(w.security) ? HomeRules.norm(w.ssid) : now;
        k.inputDialog("Home Wi-Fi", "Name of your Wi-Fi", offer, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, "Save", t -> {
            cfg.setHomeWifiName(t);
            changed();
            return null;
        });
    }

    // ==================== the page as it is now ====================

    @Override public void onShow() { wifiReadAt = 0; }

    @Override public void refresh() {
        boolean drive = cfg.isDriveRecordingEnabled(), on = cfg.isSentryModeEnabled(), charging = cfg.isSentryOnlyWhileCharging();
        DriveRecordingManager m = DriveRecordingManager.peek();
        k.check(sentry, on);
        boolean ex5 = m == null || m.isEx5(), silent = m != null && m.isCarSilent();
        String now = !on ? (silent ? "Off" : "Off: recording stops after parking") : m == null ? "On" : silent ? (charging ? "On, but nothing is recorded" : "On: records all the time") : cap(m.sentryScreenWords());
        k.hero(head, State.of(drive && on, now, Kit.NEUTRAL));
        k.problem(problem, on && !drive ? "\"Record while driving\" is off (page \"Recording\"), so sentry mode does nothing."
                : on && silent ? (charging ? "This car doesn't tell AutoCam when it is charging. Choose \"Always\"." : "This car doesn't tell AutoCam when it is parked, so AutoCam records all the time, also while you drive.") : homeProblem(on), Kit.WARN, "");
        k.showGroup(options, on);
        Kit.shown(about, !on);
        Kit.put(aboutMore, silent ? "This car doesn't tell AutoCam when it is parked. Switched on, AutoCam therefore records all the time, also while you drive, until the car switches its screen system off."
                : "When you switch it on, you choose whether it records wherever you park or only while charging, " + (ex5 ? "how much of the battery it may use, " : "") + "and whether it pauses at home.");
        k.checkRadio(when, charging ? ID_CHARGING : ID_ALWAYS);
        Kit.put(whenRow.sub, charging ? "Records only while the charging cable is in, for example at a public charger." : "Records wherever you park.");

        boolean keep = cfg.isKeepAwakeEnabled();
        k.check(awake, keep);
        Kit.put(awakeRow.sub, !keep ? "Off: the car switches off a few minutes after you leave, and recording ends." : awakeWords(m));
        k.showGroup(awakeMore, keep && ex5);
        k.slide(floor, cfg.getKeepAwakeFloorPct());
        k.slide(cap, cfg.getKeepAwakeCapHours());

        boolean notHome = !cfg.isSentryAlsoAtHome();
        k.check(pause, notHome);
        k.showGroup(homeMore, notHome && !silent);
        Kit.shown(pauseRow.view, !silent);
        Kit.shown(pauseLine, !silent);
        k.slide(radius, cfg.getHomeRadiusM());
        if (!notHome || !on || silent) return;
        HomeWatcher w = DriveRecordingManager.get(act).homeWatcher();
        long t = SystemClock.uptimeMillis();
        if (wifiReadAt == 0 || t - wifiReadAt > 10_000) { wifiReadAt = t; w.refreshWifi(); }
        String name = cfg.getHomeWifiName();
        Kit.put(wifiRow.sub, name.isEmpty() ? "Not set. " + w.wifiText() : "\"" + name + "\". " + w.wifiText());
        Kit.put(wifiButton, name.isEmpty() ? "Set" : "Change");
        HomeRules.Config hc = w.config();
        Kit.put(placeRow.sub, placeWords(hc));
        Kit.put(placeSet, hc.placeSet() ? "Set again here" : "Set home here");
        Kit.shown(placeMap, hc.placeSet());
        Kit.shown(placeForget, hc.placeSet());
        Kit.usable(radius.view, hc.placeSet());
    }

    private String homeProblem(boolean on) {
        if (!on || cfg.isSentryAlsoAtHome()) return "";
        String why = watcher().permissionProblem();
        return why == null ? "" : why;
    }

    private String placeWords(HomeRules.Config c) {
        if (!c.placeSet()) return "Not set. AutoCam learns it by itself the first time you park on the home Wi-Fi.";
        long at = cfg.getHomePlaceLearntAt();
        float acc = cfg.getHomePlaceAccuracyM();
        String day = at > 0 ? " on " + new SimpleDateFormat("d MMMM", Locale.ENGLISH).format(new Date(at)) : "";
        return (HomeRules.BY_BUTTON.equals(c.by) ? "Set by you" : "Learnt while parked on the home Wi-Fi") + day + (Float.isNaN(acc) ? "." : ", accurate to " + Math.round(acc) + Kit.NB + "m.");
    }

    private static String cap(String s) { return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1); }

    private static String awakeWords(DriveRecordingManager m) {
        KeepAwake ka = m == null ? null : m.keepAwake();
        if (ka == null) return "Takes about 150\u202FW from the car's battery while it records in Park.";
        String words = ka.screenWords();
        String battery = Float.isNaN(ka.battery()) ? "" : " Battery " + Kit.pct(ka.battery()) + ".";
        if (ka.owned()) {
            if (ka.gaveUp()) return "The car doesn't stay awake, so AutoCam stopped asking." + battery;
            String waiting = ka.waitingWords();
            return waiting.isEmpty() ? cap(words) + "." : "On, but not asking now: " + waiting + ".";
        }
        if (!words.isEmpty()) return cap(words) + "." + battery;
        if (ka.usageNow() == CarWatch.UM_UNKNOWN) return "Takes about 150\u202FW from the car's battery while it records in Park.";
        return "Takes about 150\u202FW from the car's battery while it records in Park." + battery;
    }
}
