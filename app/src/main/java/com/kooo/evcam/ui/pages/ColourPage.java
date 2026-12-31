package com.kooo.evcam.ui.pages;

import android.util.Range;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.RadioGroup;

import com.kooo.evcam.AppConfig;
import com.kooo.evcam.MainActivity;
import com.kooo.evcam.R;
import com.kooo.evcam.camera.ImageAdjustManager;
import com.kooo.evcam.ui.kit.Kit;

import java.util.ArrayList;
import java.util.List;

/** Brightness, colour tone, sharpness and noise of all cameras, for the live pictures and the videos. */
public final class ColourPage extends AdjustPage {
    private static final int[] TONES = {AppConfig.AWB_MODE_DEFAULT, AppConfig.AWB_MODE_DAYLIGHT, AppConfig.AWB_MODE_CLOUDY_DAYLIGHT, AppConfig.AWB_MODE_SHADE,
            AppConfig.AWB_MODE_TWILIGHT, AppConfig.AWB_MODE_FLUORESCENT, AppConfig.AWB_MODE_WARM_FLUORESCENT, AppConfig.AWB_MODE_INCANDESCENT};
    private static final String[] TONE_NAMES = {"Automatic", "Daylight", "Cloudy", "Shade", "Dusk", "White street lamps", "Warm white lamps", "Yellow street lamps"};
    private static final int[] SHARP_IDS = {0xc01, 0xc02, 0xc03}, NOISE_IDS = {0xc11, 0xc12, 0xc13};
    private static final int[] SHARP = {AppConfig.EDGE_MODE_OFF, AppConfig.EDGE_MODE_DEFAULT, AppConfig.EDGE_MODE_HIGH_QUALITY};
    private static final int[] NOISE = {AppConfig.NOISE_REDUCTION_OFF, AppConfig.NOISE_REDUCTION_DEFAULT, AppConfig.NOISE_REDUCTION_HIGH_QUALITY};

    private LinearLayout into;
    private Kit.SliderRow light;
    private Kit.Row tone;
    private RadioGroup sharp, noise;
    private Kit.Row sharpRow, noiseRow;
    private View reset, nothing;
    private int lightMax;

    public ColourPage(MainActivity act, Kit k) {
        super("picture_colour", R.drawable.kit_picture, "Brightness and colours", act, k,
                here(act, "front", "back", "left", "right"), here(act, "Front", "Rear", "Left", "Right"));
    }

    @Override public String parent() { return "picture"; }

    @Override String note() { return "Applies to all cameras, in the live pictures and in the videos."; }

    @Override void controls(LinearLayout r) { into = r; }

    private ImageAdjustManager m() { return act.getImageAdjustManager(); }

    /** Built once the cameras have said what they can do. */
    private void fill() {
        ImageAdjustManager m = m();
        if (light != null || m == null || !m.hasCameras()) return;
        Range<Integer> range = m.getExposureRange();
        lightMax = range == null ? 0 : Math.min(-range.getLower(), range.getUpper());
        List<View> rows = new ArrayList<>();
        light = k.slider("Brightness", null, true, k.bar().range(-Math.max(1, lightMax), Math.max(1, lightMax), 1, 0), v -> v == 0 ? "Normal" : (v > 0 ? "+" : "−") + Math.abs(v), v -> { m.setExposureCompensation(v); apply(); });
        light.live = true;
        if (lightMax > 0) rows.add(light.view);
        tone = k.link("Colour tone", "", this::pickTone);
        tone.title.setTextSize(Kit.CHILD_TITLE);
        tone.sub.setTextSize(Kit.CHILD_SUB);
        if (m.isAwbModeSupported()) rows.add(tone.view);
        sharp = k.segments(new String[]{"Soft", "Normal", "Sharp"}, SHARP_IDS);
        k.onSegment(sharp, id -> { m.setEdgeMode(SHARP[at(SHARP_IDS, id)]); apply(); });
        sharp.setLayoutParams(new LinearLayout.LayoutParams(k.dp(480), Kit.WRAP));
        sharpRow = k.child("Sharpness", null, sharp);
        if (m.isEdgeModeSupported()) rows.add(sharpRow.view);
        noise = k.segments(new String[]{"Off", "Normal", "Strong"}, NOISE_IDS);
        k.onSegment(noise, id -> { m.setNoiseReductionMode(NOISE[at(NOISE_IDS, id)]); apply(); });
        noise.setLayoutParams(new LinearLayout.LayoutParams(k.dp(480), Kit.WRAP));
        noiseRow = k.child("Less grain at night", null, noise);
        if (m.isNoiseReductionModeSupported()) rows.add(noiseRow.view);
        into.removeAllViews();
        if (rows.isEmpty()) {
            nothing = k.note("This car's cameras don't let apps change brightness or colours.").view;
            into.addView(nothing);
            return;
        }
        k.rows(into, rows.toArray(new View[0]));
        reset = resetButton(into, () -> { m.resetToDefault(); cfg.setImageAdjustEnabled(false); act.setImageAdjustEnabled(false); refresh(); });
    }

    private static int at(int[] ids, int id) { for (int i = 0; i < ids.length; i++) if (ids[i] == id) return i; return 1; }

    private void pickTone() {
        k.listDialog("Colour tone", TONE_NAMES, toneAt(), i -> { m().setAwbMode(TONES[i]); apply(); });
    }

    private int toneAt() {
        int now = m().getAwbMode();
        for (int i = 0; i < TONES.length; i++) if (TONES[i] == now) return i;
        return 0;
    }

    /** Saved and shown at once. The first change switches the adjusting on: there is no switch of its own to forget. */
    private void apply() {
        ImageAdjustManager m = m();
        m.saveParamsToConfig();
        if (!cfg.isImageAdjustEnabled()) { cfg.setImageAdjustEnabled(true); act.setImageAdjustEnabled(true); }
        m.updateAllCameras();
        refresh();
    }

    @Override public void refresh() {
        super.refresh();
        fill();
        ImageAdjustManager m = m();
        if (m == null || light == null || nothing != null) return;
        k.slide(light, Math.max(-Math.max(1, lightMax), Math.min(Math.max(1, lightMax), m.getExposureCompensation())));
        Kit.put(tone.sub, toneAt() == 0 ? "Automatic: the camera follows the light." : TONE_NAMES[toneAt()]);
        int e = m.getEdgeMode(), n = m.getNoiseReductionMode();
        k.checkRadio(sharp, e == AppConfig.EDGE_MODE_OFF ? SHARP_IDS[0] : e == AppConfig.EDGE_MODE_HIGH_QUALITY ? SHARP_IDS[2] : SHARP_IDS[1]);
        k.checkRadio(noise, n == AppConfig.NOISE_REDUCTION_OFF ? NOISE_IDS[0] : n == AppConfig.NOISE_REDUCTION_HIGH_QUALITY ? NOISE_IDS[2] : NOISE_IDS[1]);
        if (reset != null) Kit.usable(reset, changed(cfg));
    }

    static boolean changed(AppConfig c) {
        return c.isImageAdjustEnabled() && (c.getExposureCompensation() != 0 || c.getAwbMode() != AppConfig.AWB_MODE_DEFAULT
                || c.getEdgeMode() != AppConfig.EDGE_MODE_DEFAULT || c.getNoiseReductionMode() != AppConfig.NOISE_REDUCTION_DEFAULT);
    }
}
