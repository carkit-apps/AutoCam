package com.kooo.evcam.ui.pages;

import android.view.View;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import com.kooo.evcam.AppConfig;
import com.kooo.evcam.AppLog;
import com.kooo.evcam.MainActivity;
import com.kooo.evcam.R;
import com.kooo.evcam.drive.DriveRecordingManager;
import com.kooo.evcam.ui.kit.Kit;
import com.kooo.evcam.ui.kit.Section;

import java.io.File;

/** For when videos are missing, broken or won't play: another way to record, another format, a log. */
public final class TroublePage extends Section {
    private Kit.Options way, format;
    private Switch details;
    private Kit.Expander car;
    private TextView carText;
    private Kit.SubGroup formatGroup;
    private Kit.Row formatRow;

    public TroublePage(MainActivity act, Kit k) { super("trouble", R.drawable.kit_repair, "If recordings fail", act, k); }

    @Override public String parent() { return "app"; }

    @Override protected View build() {
        LinearLayout p = page();
        p.addView(backHead("If recordings fail"));
        p.addView(k.note("Nothing here needs changing as long as your videos are fine.").view);

        LinearLayout a = k.card();
        a.addView(k.row("Videos are missing or broken", "Try the other way of recording. It counts from the next video on.", null).view);
        Kit.SubGroup ga = k.subGroup();
        way = k.options(new String[]{"AutoCam's own recorder", "Android's recorder"},
                new String[]{"Can write the date and time into the picture, and makes the smallest videos.",
                        "Simpler, for when the other one fails. Without date and time in the picture, and videos take almost twice the space."}, this::pickWay);
        k.mark(way.rows[0], "Recommended");
        ga.body.addView(way.view);
        a.addView(ga.view);
        p.addView(a, gapTop());

        LinearLayout b = k.card();
        formatRow = k.row("Videos don't play on your phone or computer", "Choose the format that everything can play.", null);
        b.addView(formatRow.view);
        formatGroup = k.subGroup();
        format = k.options(new String[]{"Smaller videos (H.265)", "Plays everywhere (H.264)"},
                new String[]{"Any phone from the last few years plays it. Some older computers don't.", "For older phones and computers. Videos take almost twice the space."},
                i -> { cfg.setForceH264Encoding(i == 1); refresh(); });
        k.mark(format.rows[0], "Recommended");
        formatGroup.body.addView(format.view);
        b.addView(formatGroup.view);
        p.addView(b, gapTop());

        if (cfg.getCameraCount() >= 4) {
            LinearLayout w = k.card();
            w.addView(k.link("A picture is black, or in the wrong place", "See which camera is used for front, rear, left and right, and pick another one.", () -> act.shell().show("picture_which")).view);
            p.addView(w, gapTop());
        }

        LinearLayout c = k.card("To find the cause");
        details = k.toggle(act::setDebugOverlay);
        Kit.Row d = k.row("Show camera details on Live cameras", "Pictures per second, size and recorder of each camera, over the pictures.", details);
        Kit.Row l = k.row("Save a log", "A text file with what AutoCam did since it started, in the folder Download/AutoCam_Log.", k.button("Save", false, v -> saveLog()));
        k.rows(c, d.view, l.view);
        car = k.expander(R.drawable.kit_info, "What AutoCam reads from the car", R.color.kit_dim);
        carText = k.code("");
        car.body.addView(carText);
        c.addView(car.view);
        p.addView(c, gapTop());
        return p;
    }

    private void pickWay(int i) {
        if (i == 1 && cfg.isTimestampWatermarkEnabled()) {
            k.confirm("Use Android's recorder?", false, "Use it", 1, () -> set(1), "The date and time are then no longer written into the picture.");
            return;
        }
        set(i);
    }

    private void set(int i) {
        cfg.setRecordingMode(i == 1 ? AppConfig.RECORDING_MODE_MEDIA_RECORDER : AppConfig.RECORDING_MODE_AUTO);
        refresh();
    }

    private void saveLog() {
        File f = AppLog.saveLogsToFile(act);
        k.snackbar(f == null ? "The log couldn't be saved: AutoCam may not write files." : "Saved: Download/AutoCam_Log/" + f.getName());
    }

    @Override public void refresh() {
        boolean own = cfg.shouldUseCodecRecording();
        k.choose(way, own ? 0 : 1);
        k.choose(format, own && !cfg.isForceH264Encoding() ? 0 : 1);
        Kit.put(formatRow.sub, own ? "Choose the format that everything can play. It counts from the next video on." : "Android's recorder always makes videos that play everywhere (H.264).");
        k.showGroup(formatGroup, own);
        k.check(details, act.isDebugOverlayShown());
        DriveRecordingManager m = DriveRecordingManager.peek();
        if (car.isOpen()) Kit.put(carText, m == null ? "Nothing yet." : m.describe());
    }
}
