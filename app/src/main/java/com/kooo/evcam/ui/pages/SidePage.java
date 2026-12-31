package com.kooo.evcam.ui.pages;

import android.graphics.Point;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.RadioGroup;
import android.widget.Switch;

import com.kooo.evcam.MainActivity;
import com.kooo.evcam.R;
import com.kooo.evcam.WakeUpHelper;
import com.kooo.evcam.drive.DriveRecordingManager;
import com.kooo.evcam.side.SideCameras;
import com.kooo.evcam.side.SideMap;
import com.kooo.evcam.side.SideRules;
import com.kooo.evcam.side.SideSettings;
import com.kooo.evcam.ui.kit.Kit;
import com.kooo.evcam.ui.kit.Section;
import com.kooo.evcam.ui.kit.State;

/** The camera on the side you indicate, in a window over the map. */
public final class SidePage extends Section {
    private static final int ID_ONE = 0x51d1, ID_BOTH = 0x51d2;

    private final SideSettings set;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Kit.Hero head;
    private Switch on, doors, closedWithCar, carViewOff;
    private SideMap map;
    private Button tryIt, back;
    private Kit.SubGroup options, turnMore;
    private Kit.Options when;
    private RadioGroup sides;
    private Kit.SliderRow stay, size;

    public SidePage(MainActivity act, Kit k) {
        super("side", R.drawable.kit_side, "Side cameras", act, k);
        set = new SideSettings(act);
    }

    @Override protected View build() {
        LinearLayout p = page();
        LinearLayout c = k.card();
        on = k.toggle(this::setOn);
        head = k.featureHead(R.drawable.kit_side, "Show the side cameras", on);
        c.addView(head.view);

        LinearLayout intro = k.horizontal();
        intro.setGravity(android.view.Gravity.TOP);
        intro.setPadding(0, k.dp(12), 0, k.dp(20));
        Point screen = new Point();
        act.getWindowManager().getDefaultDisplay().getRealSize(screen);
        map = new SideMap(act, k, set, screen.x, screen.y, this::changed);
        intro.addView(map, new LinearLayout.LayoutParams(k.dp(860), Kit.WRAP));
        LinearLayout words = k.vertical();
        android.widget.TextView a = k.text("Indicate left, and the left camera appears in a window over the map. Indicate right, and the right one appears. It goes away by itself when you're done.", Kit.CHILD_TITLE, R.color.kit_text);
        a.setLineSpacing(k.dp(6), 1f);
        words.addView(a);
        android.widget.TextView b = k.text("It works at any speed. In reverse, and while the car's own camera view fills the screen, nothing appears.", Kit.SUB, R.color.kit_dim);
        b.setPadding(0, k.dp(16), 0, 0);
        words.addView(b);
        if (com.kooo.evcam.drive.ThisCar.isEx5(act)) {
            android.widget.TextView o = k.text("The car has its own view when you indicate. It shows it at the left, and only when you drive slowly (below about 30 km/h). Below you choose what happens then.", Kit.SUB, R.color.kit_dim);
            o.setPadding(0, k.dp(12), 0, 0);
            words.addView(o);
        }
        android.widget.TextView d = k.text("It adds to your mirrors and a look over your shoulder. It doesn't replace them.", Kit.SUB, R.color.kit_dim);
        d.setPadding(0, k.dp(12), 0, 0);
        words.addView(d);
        android.widget.TextView e = k.text("Drag the two windows in the drawing to where you want them.", Kit.SUB, R.color.kit_dim);
        e.setPadding(0, k.dp(12), 0, k.dp(24));
        words.addView(e);
        LinearLayout buttons = k.horizontal();
        tryIt = k.button("Try it", true, v -> tryNow());
        back = k.button("Put the windows back", false, v -> { set.resetPlaces(); changed(); });
        buttons.addView(tryIt);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(Kit.WRAP, k.dp(88));
        bp.setMarginStart(k.dp(20));
        buttons.addView(back, bp);
        words.addView(buttons);
        LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(0, Kit.WRAP, 1f);
        wp.setMarginStart(k.dp(48));
        intro.addView(words, wp);
        c.addView(intro);

        options = k.subGroup();
        when = k.options(new String[]{"When you indicate", "All the time"},
                new String[]{"The picture is there when you need it, and the map is free the rest of the time.",
                        "Both sides stay on top of the map and other apps, for example for narrow streets. The cameras run all the time then."},
                i -> { set.setAlways(i == 1); changed(); });
        k.mark(when.rows[0], "Recommended");
        turnMore = k.subGroup();
        sides = k.segments(new String[]{"Only that side", "Both sides"}, new int[]{ID_ONE, ID_BOTH});
        k.onSegment(sides, id -> { set.setBoth(id == ID_BOTH); changed(); });
        sides.setLayoutParams(new LinearLayout.LayoutParams(k.dp(560), Kit.WRAP));
        Kit.Row sidesRow = k.child("Show", "Which windows appear when you indicate.", sides);
        stay = k.slider("Stays after the turn signal goes off", null, true, k.bar().steps(SideRules.STAY_S, null), v -> v + Kit.NB + "s", v -> { set.setStayS(v); changed(); });
        doors = k.toggle(v -> { set.setDoors(v); changed(); });
        Kit.Row doorRow = k.child("Also when a door opens in Park", "Someone opens the front passenger's door or a rear door: you see on that side whether anybody is coming.", doors);
        if (com.kooo.evcam.drive.ThisCar.isEx5(act)) {
            closedWithCar = k.toggle(v -> { set.setClosedWithCar(v); changed(); });
            Kit.Row closedRow = k.child("No window while the car shows its own view", "Off: AutoCam's window appears too, next to the car's view.", closedWithCar);
            carViewOff = k.toggle(v -> { set.setCarViewOff(v); changed(); });
            Kit.Row offRow = k.child("Switch off the car's own view when you indicate", "Then only AutoCam's window appears, at any speed. The 360 view in reverse and by its button stays. It is the car's own setting: AutoCam switches it on again when you turn this off, or the side cameras. Do that before you uninstall AutoCam.", carViewOff);
            k.children(turnMore, sidesRow.view, stay.view, closedRow.view, offRow.view, doorRow.view);
        } else k.children(turnMore, sidesRow.view, stay.view, doorRow.view);
        LinearLayout whenBox = k.vertical();
        whenBox.addView(when.view);
        // the sub-settings of "When you indicate" sit right under it, above "All the time"
        when.view.addView(turnMore.view, 1);
        size = k.slider("Size of the windows", null, true, k.bar().range(SideSettings.MIN_WIDTH, SideSettings.MAX_WIDTH, 80, null), SidePage::sizeWords, v -> { set.setWidth(v); changed(); });
        Kit.Row adjust = k.link("Adjust the picture", "Zoom in, move, straighten or mirror what each side camera shows.", () -> act.shell().show("side_adjust"));
        adjust.title.setTextSize(Kit.CHILD_TITLE);
        adjust.sub.setTextSize(Kit.CHILD_SUB);
        k.children(options, whenBox, size.view, adjust.view);
        c.addView(options.view);
        p.addView(c);
        return p;
    }

    private static String sizeWords(int px) {
        String s = px <= 560 ? "Small" : px <= 880 ? "Medium" : px <= 1120 ? "Large" : "Very large";
        return s + "  ·  " + Math.round(px * 100f / 2560) + Kit.NB + "% of the screen's width";
    }

    private void changed() {
        SideCameras.get(act).settingsChanged();
        DriveRecordingManager.get(act).ensureRunning();
        map.invalidate();
        refresh();
    }

    private boolean allowed() {
        if (WakeUpHelper.hasOverlayPermission(act)) return true;
        k.confirm("Allow AutoCam over other apps?", false, "Allow", 1, () -> WakeUpHelper.requestOverlayPermission(act),
                "The windows appear over the map and other apps. Android asks you to allow that once: turn on AutoCam in the list that opens, then come back.");
        return false;
    }

    private void setOn(boolean v) {
        if (v && !allowed()) { refresh(); return; }
        set.setOn(v);
        changed();
    }

    /** The windows as they will be: both at once, or one after the other. */
    private void tryNow() {
        if (!allowed()) return;
        SideCameras s = SideCameras.get(act);
        if (s.blockedNow()) { k.snackbar("Not in reverse, and not while the car's own camera view is open."); return; }
        if (set.always() || set.both()) { s.tryNow(SideRules.BOTH, SideCameras.TRY_MS); return; }
        s.tryNow(SideRules.LEFT, SideCameras.TRY_MS / 2);
        ui.removeCallbacksAndMessages(null);
        ui.postDelayed(() -> s.tryNow(SideRules.RIGHT, SideCameras.TRY_MS / 2), SideCameras.TRY_MS / 2);
    }

    @Override public void onLeave() {
        ui.removeCallbacksAndMessages(null);
        SideCameras.get(act).endTry();
    }

    @Override public void refresh() {
        // AutoCam 1.2.3: another car may have fewer cameras than the EX5, and may not tell when you indicate
        int cams = com.kooo.evcam.drive.ThisCar.cameras(act);
        DriveRecordingManager m = DriveRecordingManager.peek();
        boolean none = cams < 4, o = set.on() && !none, always = set.always(), deaf = !always && m != null && m.isCarSilent();
        Kit.usable(on, !none);
        Kit.usable(tryIt, !none);
        k.check(on, o);
        boolean may = !o || WakeUpHelper.hasOverlayPermission(act);
        k.hero(head, State.of(o, none ? "Not possible here: this needs a camera on each side, and Android lists " + (cams == 0 ? "no camera." : cams == 1 ? "one camera." : "too few cameras.")
                        : !o ? "Off" : deaf ? "This car doesn't tell AutoCam when you indicate. \"All the time\" works." : !may ? "AutoCam may not show windows over other apps yet: switch this off and on again to allow it." : always ? "On: both sides, all the time" : set.both() ? "On: both sides when you indicate" : "On: the side you indicate",
                may && !(o && deaf) ? Kit.NEUTRAL : Kit.WARN));
        k.showGroup(options, o);
        k.choose(when, always ? 1 : 0);
        k.showGroup(turnMore, !always);
        k.checkRadio(sides, set.both() ? ID_BOTH : ID_ONE);
        k.slide(stay, set.stayS());
        k.check(doors, set.doors());
        if (closedWithCar != null) {
            k.check(closedWithCar, set.closedWithCar());
            k.check(carViewOff, set.carViewOff());
            Kit.usable(closedWithCar, !set.carViewOff());
        }
        k.slide(size, set.width());
        Kit.shown(back, set.placed());
        map.invalidate();
    }
}
