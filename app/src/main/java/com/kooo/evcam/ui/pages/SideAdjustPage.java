package com.kooo.evcam.ui.pages;

import android.view.View;
import android.widget.LinearLayout;
import android.widget.Switch;

import com.kooo.evcam.MainActivity;
import com.kooo.evcam.R;
import com.kooo.evcam.side.CameraPicture;
import com.kooo.evcam.side.SideCameras;
import com.kooo.evcam.side.SideRules;
import com.kooo.evcam.side.SideSettings;
import com.kooo.evcam.ui.kit.Kit;

/** What each side camera shows in its window: zoom, place, turn, mirror; with the live picture next to it. */
public final class SideAdjustPage extends AdjustPage {
    private final SideSettings set;
    private Kit.SliderRow zoom, moveX, moveY, turn;
    private Switch mirror;
    private View reset;

    public SideAdjustPage(MainActivity act, Kit k) {
        super("side_adjust", R.drawable.kit_side, "Adjust the picture", act, k, new String[]{"left", "right"}, new String[]{"Left camera", "Right camera"});
        set = new SideSettings(act);
    }

    @Override public String parent() { return "side"; }

    @Override String note() { return "This is what the window over the map will show. Videos are not changed by it."; }

    private int side() { return at == 0 ? SideRules.LEFT : SideRules.RIGHT; }

    @Override int purpose() { return com.kooo.evcam.straight.StraightRules.MIRROR; }

    @Override void look(CameraPicture p) { p.setLook(set.picture(side())); }

    @Override void controls(LinearLayout r) {
        zoom = k.slider("Zoom", null, true, k.bar().range(100, 300, 10, null), v -> Kit.pct(v), v -> change(q -> q.zoom = v));
        moveX = k.slider("Left or right", null, true, k.bar().range(-100, 100, 2, 0), v -> v == 0 ? "Middle" : Kit.pct(Math.abs(v)) + (v < 0 ? " left" : " right"), v -> change(q -> q.moveX = v));
        moveY = k.slider("Up or down", null, true, k.bar().range(-100, 100, 2, 0), v -> v == 0 ? "Middle" : Kit.pct(Math.abs(v)) + (v < 0 ? " up" : " down"), v -> change(q -> q.moveY = v));
        turn = k.slider("Turn", null, true, k.bar().range(-45, 45, 1, 0), v -> v == 0 ? "Straight" : Math.abs(v) + "°" + (v < 0 ? " to the left" : " to the right"), v -> change(q -> q.turn = v));
        zoom.live = moveX.live = moveY.live = turn.live = true;
        mirror = k.toggle(v -> change(q -> q.mirror = v));
        Kit.Row m = k.child("Mirror", "Swaps left and right, as in a door mirror.", mirror);
        k.rows(r, zoom.view, moveX.view, moveY.view, turn.view, m.view);
        reset = resetButton(r, () -> { set.setPicture(side(), set.first()); apply(); refresh(); });
    }

    private interface Change { void on(SideSettings.Picture q); }

    private void change(Change c) {
        SideSettings.Picture q = set.picture(side());
        c.on(q);
        set.setPicture(side(), q);
        apply();
        refresh();
    }

    private void apply() {
        if (picture != null) picture.setLook(set.picture(side()));
        SideCameras.get(act).settingsChanged();
    }

    @Override public void refresh() {
        super.refresh();
        SideSettings.Picture q = set.picture(side());
        k.slide(zoom, q.zoom);
        k.slide(moveX, q.moveX);
        k.slide(moveY, q.moveY);
        k.slide(turn, q.turn);
        k.check(mirror, q.mirror);
        Kit.usable(reset, !q.plain(set.first()));
    }
}
