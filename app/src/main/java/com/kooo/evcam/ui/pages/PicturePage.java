package com.kooo.evcam.ui.pages;

import android.content.Context;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.util.Size;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.RadioGroup;
import android.widget.Switch;

import com.kooo.evcam.AppConfig;
import com.kooo.evcam.MainActivity;
import com.kooo.evcam.R;
import com.kooo.evcam.straight.StraightSettings;
import com.kooo.evcam.ui.kit.Kit;
import com.kooo.evcam.ui.kit.Section;

import java.util.ArrayList;
import java.util.List;

/** How the videos look: date and time, quality, and corrections of the picture. */
public final class PicturePage extends Section {
    private static final int[] Q_IDS = {0x9101, 0x9102, 0x9103}, F_IDS = {0x9111, 0x9112};
    private static final String[] Q = {AppConfig.BITRATE_LOW, AppConfig.BITRATE_MEDIUM, AppConfig.BITRATE_HIGH};

    private static final int[] A_IDS = {0x9121, 0x9122, 0x9123};
    private final StraightSettings straightSet;
    private Switch stamp, straight;
    private RadioGroup quality, smooth, amount;
    private Kit.Row amountRow;
    private Kit.Row stampRow, qualityRow, smoothRow, sizeRow, colourRow, straightRow;
    private Kit.SubGroup straightMore;
    private List<Size> sizes = new ArrayList<>();

    public PicturePage(MainActivity act, Kit k) { super("picture", R.drawable.kit_picture, "Picture", act, k); straightSet = new StraightSettings(act); }

    @Override protected View build() {
        LinearLayout p = page();

        LinearLayout a = k.card();
        stamp = k.toggle(this::setStamp);
        stampRow = k.row("Date and time in the picture", "Shows when it happened, also after you copy or send a video. Leave it on: it doesn't slow down recording or make videos larger.", stamp);
        k.mark(stampRow, "Recommended");
        a.addView(stampRow.view);
        p.addView(a);

        LinearLayout b = k.card();
        quality = k.segments(new String[]{"Low", "Standard", "High"}, Q_IDS);
        k.onSegment(quality, id -> { cfg.setBitrateLevel(Q[id - Q_IDS[0]]); refresh(); });
        quality.setLayoutParams(new LinearLayout.LayoutParams(k.dp(620), Kit.WRAP));
        qualityRow = k.row("Video quality", "", quality);
        smooth = k.segments(new String[]{"12 a second", "25 a second"}, F_IDS);
        k.onSegment(smooth, id -> { cfg.setFramerateLevel(id == F_IDS[0] ? AppConfig.FRAMERATE_LOW : AppConfig.FRAMERATE_STANDARD); refresh(); });
        smooth.setLayoutParams(new LinearLayout.LayoutParams(k.dp(620), Kit.WRAP));
        smoothRow = k.row("Pictures per second", "", smooth);
        sizes = sizes();
        sizeRow = k.link("Picture size", "", this::pickSize);
        List<View> rows = new ArrayList<>();
        rows.add(qualityRow.view);
        rows.add(smoothRow.view);
        if (sizes.size() > 1) rows.add(sizeRow.view);
        k.rows(b, rows.toArray(new View[0]));
        p.addView(b, gapTop());

        LinearLayout c = k.card();
        colourRow = k.link("Brightness and colours", "", () -> act.shell().show("picture_colour"));
        straight = k.toggle(on -> { straightSet.setOn(on); act.straightenSwitched(); refresh(); });
        straightRow = k.row("Straighten the pictures", "Wide-angle cameras bend straight lines. This shows them straight, like an ordinary camera: on Live cameras, in the windows at the turn signal, and when you watch videos and photos. The files stay as the camera recorded them.", straight);
        straightMore = k.subGroup();
        amount = k.segments(new String[]{"Natural", "Wide", "Widest"}, A_IDS);
        k.onSegment(amount, id -> { straightSet.setAmount(id - A_IDS[0]); act.straightenChanged(); refresh(); });
        amount.setLayoutParams(new LinearLayout.LayoutParams(k.dp(620), Kit.WRAP));
        amountRow = k.child("How much you see", "", amount);
        Kit.Row l = k.link("Fine-tune each camera", "Look higher or lower, level the picture or zoom in, with the picture next to it.", () -> act.shell().show("picture_straight"));
        l.title.setTextSize(Kit.CHILD_TITLE);
        l.sub.setTextSize(Kit.CHILD_SUB);
        k.children(straightMore, amountRow.view, l.view);
        k.rows(c, colourRow.view, straightRow.view);
        c.addView(straightMore.view);
        p.addView(c, gapTop());
        return p;
    }

    /** The stamp is drawn by AutoCam's own recorder: with it on, that recorder is used by itself. */
    private void setStamp(boolean on) {
        cfg.setTimestampWatermarkEnabled(on);
        if (on && !cfg.shouldUseCodecRecording()) cfg.setRecordingMode(AppConfig.RECORDING_MODE_AUTO);
        if (act.isRecordingNow()) k.snackbar(on ? "From the next video on, the date and time are in the picture." : "From the next video on, the date and time are left out.");
        refresh();
    }

    // ---- the picture's size

    /** The sizes the first camera offers for video, no odd ones, the largest first. */
    private List<Size> sizes() {
        List<Size> out = new ArrayList<>();
        try {
            CameraManager m = (CameraManager) act.getSystemService(Context.CAMERA_SERVICE);
            String[] ids = m.getCameraIdList();
            if (ids.length == 0) return out;
            StreamConfigurationMap map = m.getCameraCharacteristics(ids[0]).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            Size[] all = map == null ? null : map.getOutputSizes(SurfaceTexture.class);
            if (all == null) return out;
            for (Size s : all) if (s.getWidth() >= 640 && s.getHeight() >= 480 && s.getWidth() <= 1920) out.add(s);
            out.sort((x, y) -> y.getWidth() * y.getHeight() - x.getWidth() * x.getHeight());
        } catch (Exception ignored) { }
        return out;
    }

    private static String words(Size s) { return s.getWidth() + " × " + s.getHeight(); }

    private void pickSize() {
        String[] items = new String[sizes.size() + 1];
        items[0] = "Automatic: 1280 × 800 or nearest (recommended)";
        int now = 0;
        for (int i = 0; i < sizes.size(); i++) {
            items[i + 1] = words(sizes.get(i));
            if ((sizes.get(i).getWidth() + "x" + sizes.get(i).getHeight()).equals(cfg.getTargetResolution())) now = i + 1;
        }
        k.listDialog("Picture size", items, now, i -> {
            cfg.setTargetResolution(i == 0 ? AppConfig.RESOLUTION_DEFAULT : sizes.get(i - 1).getWidth() + "x" + sizes.get(i - 1).getHeight());
            if (!act.reopenCameras()) k.snackbar("Used as soon as this recording has ended and the cameras start again.");
            refresh();
        });
    }

    @Override public void refresh() {
        k.check(stamp, cfg.isTimestampWatermarkEnabled() && cfg.shouldUseCodecRecording());
        String q = cfg.getBitrateLevel();
        int qi = AppConfig.BITRATE_LOW.equals(q) ? 0 : AppConfig.BITRATE_HIGH.equals(q) ? 2 : 1;
        k.checkRadio(quality, Q_IDS[qi]);
        String[] what = {"Number plates are hard to read when moving.", "Clear enough for number plates close by.", "Finer detail."};
        Kit.put(qualityRow.sub, what[qi] + " One hour takes about " + VideoSize.perHour(cfg) + ".");
        boolean low = AppConfig.FRAMERATE_LOW.equals(cfg.getFramerateLevel());
        k.checkRadio(smooth, low ? F_IDS[0] : F_IDS[1]);
        Kit.put(smoothRow.sub, low ? "Half the size, but fast movement looks jerky." : "Smooth, as the cameras give it.");
        Kit.put(sizeRow.sub, cfg.isDefaultResolution() ? "Automatic: 1280 × 800, or the nearest size the cameras have." : cfg.getTargetResolution().replace("x", " × "));
        Kit.put(colourRow.sub, ColourPage.changed(cfg) ? "Changed by you." : "As the cameras give them.");
        boolean s = straightSet.on();
        int much = straightSet.amount();
        k.checkRadio(amount, A_IDS[much]);
        Kit.put(amountRow.sub, much == 0 ? "As an ordinary camera shows it. Things look closest." : much == 1 ? "More to the left and right. Straight lines stay nearly straight." : "Nearly all the camera sees. Long lines curve a little towards the edges.");
        k.check(straight, s);
        k.showGroup(straightMore, s);
    }
}
