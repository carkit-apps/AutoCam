package com.kooo.evcam.ui.pages;

import android.view.View;
import android.widget.LinearLayout;

import com.kooo.evcam.MainActivity;
import com.kooo.evcam.R;
import com.kooo.evcam.straight.StraightRules;
import com.kooo.evcam.straight.StraightSettings;
import com.kooo.evcam.ui.kit.Kit;

import java.util.function.Consumer;

/** AutoCam 1.3.0: the straightened picture of each camera: a little higher, level, closer; and in a car nobody measured, its lens. */
public final class StraightPage extends AdjustPage {
    private final StraightSettings set;
    private Kit.SliderRow up, level, zoom, sees;
    private View reset;

    public StraightPage(MainActivity act, Kit k) {
        super("picture_straight", R.drawable.kit_picture, "Fine-tune each camera", act, k,
                here(act, "front", "back", "left", "right"), here(act, "Front", "Rear", "Left", "Right"));
        set = new StraightSettings(act);
    }

    @Override public String parent() { return "picture"; }

    @Override String note() {
        return com.kooo.evcam.drive.ThisCar.cameras(act) < 4 ? "For Live cameras and for watching videos and photos. The files stay as the camera recorded them."
                : "For Live cameras and for watching videos and photos. The windows at the turn signal have their own: Side cameras, Adjust the picture.";
    }

    @Override void controls(LinearLayout r) {
        if (!set.ex5) sees = k.slider("How wide this camera sees", "Move it until the edge of a wall or a door near the side looks straight.", true, k.bar().range(90, 200, 5, null), v -> v + "°", v -> change(f -> f.sees = v));
        up = k.slider("Look higher or lower", null, true, k.bar().range(-20, 20, 1, 0), v -> v == 0 ? "As it is" : Math.abs(v) + "°" + (v > 0 ? " higher" : " lower"), v -> change(f -> f.up = v));
        level = k.slider("Level", "Until the horizon is level.", true, k.bar().range(-10, 10, 1, 0), v -> v == 0 ? "As it is" : Math.abs(v) + "°" + (v < 0 ? " to the left" : " to the right"), v -> change(f -> f.level = v));
        zoom = k.slider("Zoom", null, true, k.bar().range(100, 200, 5, null), v -> Kit.pct(v), v -> change(f -> f.zoom = v));
        up.live = level.live = zoom.live = true;
        if (sees != null) { sees.live = true; k.rows(r, sees.view, up.view, level.view, zoom.view); }
        else k.rows(r, up.view, level.view, zoom.view);
        reset = resetButton(r, "Undo my changes", () -> { set.setFine(camera(), new StraightRules.Fine()); act.straightenChanged(); refresh(); });
    }

    private void change(Consumer<StraightRules.Fine> c) {
        StraightRules.Fine f = set.fine(camera());
        c.accept(f);
        set.setFine(camera(), f);
        act.straightenChanged();
        refresh();
    }

    @Override public void refresh() {
        super.refresh();
        StraightRules.Fine f = set.fine(camera());
        if (sees != null) k.slide(sees, f.sees);
        k.slide(up, f.up);
        k.slide(level, f.level);
        k.slide(zoom, f.zoom);
        Kit.usable(reset, !f.plain());
    }
}
