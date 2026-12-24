package com.kooo.evcam.ui.pages;

import android.view.View;
import android.widget.LinearLayout;
import android.widget.Switch;

import com.kooo.evcam.MainActivity;
import com.kooo.evcam.R;
import com.kooo.evcam.WakeUpHelper;
import com.kooo.evcam.drive.DriveRecordingManager;
import com.kooo.evcam.drive.LiveKeyRules;
import com.kooo.evcam.ui.kit.Kit;
import com.kooo.evcam.ui.kit.Section;
import com.kooo.evcam.ui.kit.State;

/** The settings of "Live cameras": opening it with the key on the steering wheel. */
public final class LivePage extends Section {
    private Kit.Hero head;
    private Switch key;
    private Kit.SubGroup more;
    private Kit.SliderRow above;
    private LinearLayout about;

    public LivePage(MainActivity act, Kit k) { super("live_settings", R.drawable.kit_wheel, "Live cameras", act, k); }

    @Override public String parent() { return "live"; }

    @Override protected View build() {
        LinearLayout p = page();
        p.addView(backHead("Steering-wheel key"));
        LinearLayout c = k.card();
        key = k.toggle(this::setKey);
        head = k.featureHead(R.drawable.kit_wheel, "Open Live cameras with the steering-wheel key", key);
        k.tag(head);
        head.view.addView(k.tipButton("Steering-wheel key", "The custom key on the steering wheel opens Live cameras as one large picture. Press it again to go back to what you had on the screen before.",
                "Below about 30 km/h the car's own 360° view does this job. Above that speed the car closes its view, and AutoCam takes over.",
                "In reverse, and while the 360° view is open, the key does nothing in AutoCam. The car also does what you chose for this key in the car's own settings."), 2, new LinearLayout.LayoutParams(k.dp(80), k.dp(80)));
        c.addView(head.view);
        about = k.vertical();
        about.addView(k.paragraph("At low speed the car's own 360° view shows what is around you. Above about 30" + Kit.NB + "km/h the car closes that view, and AutoCam can take over: press the custom key on the steering wheel and one camera fills the screen."));
        about.addView(k.paragraph("Tap the picture to see the next camera. Press the key again to go back to what was on the screen before."));
        c.addView(about);
        more = k.subGroup();
        above = k.slider("Only above", "At low speed the car's own 360° view does the job.", true, k.bar().steps(LiveKeyRules.MIN_KMH, null),
                v -> v == 0 ? "At any speed" : v + Kit.NB + "km/h", v -> { cfg.setCustomKeySpeedThreshold(LiveKeyRules.toMetresPerSecond(v)); changed(); });
        k.children(more, above.view);
        c.addView(more.view);
        p.addView(c, gapTop());
        return p;
    }

    private void setKey(boolean on) {
        if (on && !WakeUpHelper.hasOverlayPermission(act)) {
            refresh();
            k.confirm("Allow AutoCam over other apps?", false, "Allow", 1, () -> WakeUpHelper.requestOverlayPermission(act),
                    "To come to the front while you use another app, AutoCam needs this once: turn on AutoCam in the list that opens, then come back.");
            return;
        }
        cfg.setCustomKeyWakeupEnabled(on);
        changed();
    }

    private void changed() {
        DriveRecordingManager.get(act).ensureRunning();
        refresh();
    }

    @Override public void refresh() {
        boolean on = cfg.isCustomKeyWakeupEnabled();
        int kmh = LiveKeyRules.toKmh(cfg.getCustomKeySpeedThreshold());
        k.check(key, on);
        k.hero(head, State.of(on, !on ? "Off" : kmh == 0 ? "On: press the custom key to open the cameras, press it again to close them" : "On: above " + kmh + Kit.NB + "km/h the custom key opens the cameras. Press it again to close them.", Kit.NEUTRAL));
        k.showGroup(more, on);
        k.shown(about, !on);
        k.slide(above, kmh);
    }
}
