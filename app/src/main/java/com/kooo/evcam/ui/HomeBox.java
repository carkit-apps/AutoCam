package com.kooo.evcam.ui;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.kooo.evcam.AppConfig;
import com.kooo.evcam.AppVersion;
import com.kooo.evcam.R;
import com.kooo.evcam.drive.HomeRules;
import com.kooo.evcam.drive.HomeWatcher;
import com.kooo.evcam.ui.kit.Kit;

/**
 * AutoCam 1.1.0: "Set home here": the GPS is watched live, its accuracy shown as it gets better; a position within 25 m
 * can be saved, a rougher one (to 100 m) only after a warning. And the same place on a small map, on a tap only.
 */
public final class HomeBox {
    /** After this time without an exact position the box says what helps. */
    private static final long HINT_AFTER_MS = 20_000, GIVE_UP_MS = 90_000;

    private final Activity act;
    private final Kit k;
    private final AppConfig cfg;
    private final HomeWatcher watcher;
    private final Runnable changed;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private Kit.Box box;
    private TextView big, note;
    private Button save;
    private HomeRules.Fix best;
    private long began;
    private boolean ended;

    public HomeBox(Activity act, Kit k, AppConfig cfg, HomeWatcher watcher, Runnable changed) {
        this.act = act; this.k = k; this.cfg = cfg; this.watcher = watcher; this.changed = changed;
    }

    /** The live reading. */
    public void setHere() {
        box = k.box("Set home here", false);
        box.paragraph("Home is the place where the car stands now. AutoCam waits for an exact position.");
        big = k.title("Looking for GPS…", 44);
        big.setGravity(Gravity.CENTER);
        big.setPadding(0, k.dp(28), 0, k.dp(4));
        box.body.addView(big, new LinearLayout.LayoutParams(Kit.MATCH, Kit.WRAP));
        note = k.text("", 28, R.color.kit_dim);
        note.setGravity(Gravity.CENTER);
        note.setMinLines(2);
        box.body.addView(note, new LinearLayout.LayoutParams(Kit.MATCH, Kit.WRAP));
        box.button("Cancel", 0, box.dialog::dismiss);
        save = box.button("Save", 1, this::save);
        Kit.usable(save, false);
        box.dialog.setOnDismissListener(d -> end());
        box.show();
        begin();
    }

    private void begin() {
        ended = false;
        best = null;
        began = SystemClock.elapsedRealtime();
        watcher.startMeasuring(new HomeWatcher.Measuring() {
            @Override public void onPosition(HomeRules.Fix f) {
                if (ended) return;
                // the newest counts unless it is clearly rougher: the car stands still
                if (best == null || Float.isNaN(best.accuracyM) || f.accuracyM <= best.accuracyM * 1.2f || f.at - best.at > 10_000) best = f;
                show();
            }
            @Override public void onNoGps(String why) {
                Kit.put(big, "No GPS");
                Kit.put(note, why);
                end();
            }
        });
        ui.post(tick);
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (ended) return;
            show();
            if (SystemClock.elapsedRealtime() - began > GIVE_UP_MS && HomeRules.forButton(best, System.currentTimeMillis()) != HomeRules.FIX_GOOD) {
                boolean rough = HomeRules.forButton(best, System.currentTimeMillis()) == HomeRules.FIX_ROUGH;
                end();
                if (!rough) {
                    Kit.put(big, "No exact position");
                    Kit.put(note, "In a garage or between tall buildings the GPS doesn't get through. Try again outside, close to home.");
                    save.setText("Try again");
                    save.setOnClickListener(v -> { save.setText("Save"); save.setOnClickListener(x -> save()); Kit.usable(save, false); begin(); });
                    Kit.usable(save, true);
                }
                return;
            }
            ui.postDelayed(this, 500);
        }
    };

    private void show() {
        int how = HomeRules.forButton(best, System.currentTimeMillis());
        long waited = SystemClock.elapsedRealtime() - began;
        if (best == null || Float.isNaN(best.accuracyM)) {
            Kit.put(big, "Looking for GPS…");
            Kit.put(note, waited < HINT_AFTER_MS ? "This can take half a minute." : "Still nothing. The GPS needs open sky: it doesn't work in a garage.");
        } else {
            Kit.put(big, "Accurate to " + Math.round(best.accuracyM) + Kit.NB + "m");
            k.tint(big, how == HomeRules.FIX_GOOD ? R.color.kit_good : how == HomeRules.FIX_ROUGH ? R.color.kit_warn : R.color.kit_text);
            Kit.put(note, how == HomeRules.FIX_GOOD ? "Good. Save it now, or wait a moment: it may get better still."
                    : how == HomeRules.FIX_ROUGH ? (waited < HINT_AFTER_MS ? "Not exact enough yet. It should be " + Math.round(HomeRules.BUTTON_GOOD_M) + Kit.NB + "m or better."
                            : "It should be " + Math.round(HomeRules.BUTTON_GOOD_M) + Kit.NB + "m or better. You can save it as it is, but AutoCam may then take a neighbour's street for home.")
                    : "Far too rough to use. Waiting for a better one.");
        }
        boolean usable = how == HomeRules.FIX_GOOD || (how == HomeRules.FIX_ROUGH && waited >= HINT_AFTER_MS);
        save.setText(how == HomeRules.FIX_ROUGH && usable ? "Save anyway" : "Save");
        Kit.usable(save, usable);
    }

    private void end() {
        ended = true;
        ui.removeCallbacks(tick);
        watcher.stopMeasuring();
    }

    private void save() {
        if (best == null) return;
        HomeRules.Fix f = best;
        end();
        String wifi = watcher.saveHome(f);
        changed.run();
        box.dialog.dismiss();
        Kit.Box b = k.box("Home is set", false);
        b.paragraph((Float.isNaN(f.accuracyM) ? "The car gave a GPS position without saying how exact it is." : "The GPS was accurate to " + Math.round(f.accuracyM) + Kit.NB + "m.")
                + " Anywhere within " + cfg.getHomeRadiusM() + Kit.NB + "m of here counts as home.");
        if (wifi != null) b.paragraph("The Wi-Fi in use, \"" + wifi + "\", is your home Wi-Fi from now on.");
        TextView p = b.paragraph(MAP_NOTE);
        p.setTextColor(k.c(R.color.kit_dim));
        b.button("Show on a map", 0, () -> { b.dialog.dismiss(); showMap(); });
        b.button("Done", 1, b.dialog::dismiss);
        b.show();
    }

    public static final String MAP_NOTE = "To check it, you can see it on a map. The map comes from openstreetmap.org, which then sees roughly which area you look at. Nothing is kept in the car.";

    // ==================== the map ====================

    public void showMap() {
        HomeRules.Config c = watcher.config();
        if (!c.placeSet()) return;
        if (!HomeMap.online(act)) {
            k.tipBox("No internet", "The map needs an internet connection. Home itself works without one.");
            return;
        }
        Kit.Box b = k.box("Your home place", false);
        HomeMap map = new HomeMap(act, "AutoCam/" + AppVersion.name(act) + " (Android; home map)");
        map.setClipToOutline(true);
        map.setBackground(k.round(R.color.kit_field, 24));
        map.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View v, android.graphics.Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), k.dp(24)); }
        });
        b.body.addView(map, new LinearLayout.LayoutParams(Kit.MATCH, k.dp(660)));
        float acc = cfg.getHomePlaceAccuracyM();
        TextView legend = k.text("", 26, R.color.kit_dim);
        legend.setPadding(0, k.dp(18), 0, 0);
        String words = (Float.isNaN(acc) ? "Red: home." : "Red: home, accurate to " + Math.round(acc) + Kit.NB + "m.") + " Blue: counts as home, " + c.radiusM + Kit.NB + "m around it.";
        Kit.put(legend, "Loading the map…");
        b.body.addView(legend, new LinearLayout.LayoutParams(Kit.MATCH, Kit.WRAP));
        b.button("Wrong place: set home again", 0, () -> { b.dialog.dismiss(); setHere(); });
        b.button("Close", 1, b.dialog::dismiss);
        b.dialog.setOnDismissListener(d -> map.close());
        b.show();
        map.load(c.lat, c.lon, acc, c.radiusM, (got, wanted) -> Kit.put(legend, got == 0 ? "The map could not be loaded. Is the internet connection working?" : words));
    }
}
