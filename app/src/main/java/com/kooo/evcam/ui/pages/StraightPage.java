package com.kooo.evcam.ui.pages;

import android.view.View;
import android.widget.LinearLayout;

import com.kooo.evcam.MainActivity;
import com.kooo.evcam.R;
import com.kooo.evcam.camera.MultiCameraManager;
import com.kooo.evcam.camera.SingleCamera;
import com.kooo.evcam.ui.kit.Kit;

/** Takes the round bend of a wide-angle camera out of the live picture. */
public final class StraightPage extends AdjustPage {
    private Kit.SliderRow how, zoom;
    private View reset;

    public StraightPage(MainActivity act, Kit k) {
        super("picture_straight", R.drawable.kit_picture, "Straighten the live picture", act, k,
                here(act, "front", "back", "left", "right"), here(act, "Front", "Rear", "Left", "Right"));
    }

    @Override public String parent() { return "picture"; }

    @Override String note() { return "Changes the live pictures only: Live cameras and the side camera windows. Videos and photos stay as the camera sees them."; }

    @Override void controls(LinearLayout r) {
        how = k.slider("Straighten", "Until the edge of the road looks straight.", true, k.bar().range(0, 100, 2, null), v -> v == 0 ? "Off" : Kit.pct(v),
                v -> { cfg.setFisheyeCorrectionK1(camera(), v / 100f); apply(); });
        zoom = k.slider("Zoom", "Hides the dark corners that straightening leaves.", true, k.bar().range(100, 300, 5, null), v -> Kit.pct(v),
                v -> { cfg.setFisheyeCorrectionZoom(camera(), v / 100f); apply(); });
        how.live = zoom.live = true;
        k.rows(r, how.view, zoom.view);
        reset = resetButton(r, () -> { cfg.resetFisheyeCorrection(camera()); apply(); });
    }

    private void apply() {
        MultiCameraManager m = act.getCameraManager();
        SingleCamera c = m == null ? null : m.getCamera(camera());
        if (c != null) c.updateFisheyeParams(cfg);
        refresh();
    }

    @Override public void refresh() {
        super.refresh();
        int h = Math.round(Math.max(0, cfg.getFisheyeCorrectionK1(camera())) * 100), z = Math.round(cfg.getFisheyeCorrectionZoom(camera()) * 100);
        k.slide(how, Math.min(100, h));
        k.slide(zoom, Math.max(100, Math.min(300, z)));
        Kit.usable(reset, h != 0 || z != 100);
    }
}
