package com.kooo.evcam.ui.pages;

import android.view.View;
import android.widget.LinearLayout;

import com.kooo.evcam.MainActivity;
import com.kooo.evcam.R;
import com.kooo.evcam.camera.CameraLayout;
import com.kooo.evcam.ui.kit.Kit;

import java.util.Arrays;

/** AutoCam 1.5.1: which camera is the front, rear, left and right one, for a car where AutoCam gets it wrong. */
public final class WhichPage extends AdjustPage {
    private static final String[] NAMES = {"Front", "Rear", "Left", "Right"};
    private static final long REMADE_MS = 1_500;
    private final CameraLayout layout;
    private Kit.Row row;
    private View reset;

    public WhichPage(MainActivity act, Kit k) {
        super("picture_which", R.drawable.kit_picture, "Which camera is which", act, k, CameraLayout.POSITIONS, NAMES);
        layout = CameraLayout.get(act);
    }

    @Override public String parent() { return "picture"; }

    @Override String note() { return "Is a picture black, or in the wrong place? Pick another camera for it here. If that camera was used for another place, the two are swapped."; }

    @Override void controls(LinearLayout r) {
        row = k.link("Camera", "", this::pick);
        k.rows(r, row.view);
        reset = resetButton(r, "Let AutoCam find them", () -> change(layout::automaticAgain));
        r.addView(k.paragraph("Your choice counts for as long as the car lists the same number of cameras. If that number changes after a restart, AutoCam finds them itself again."));
    }

    /** For the page Picture. */
    static String words(MainActivity act) {
        CameraLayout l = CameraLayout.get(act);
        return (l.byHand() ? "Chosen by you." : "Found by AutoCam.") + " Change it if a picture is black or in the wrong place.";
    }

    private void pick() {
        String[] all = layout.all(), now = layout.now();
        if (now == null) { k.snackbar("The car doesn't list four cameras at the moment."); return; }
        String[] items = new String[all.length];
        for (int i = 0; i < all.length; i++) {
            int at = Arrays.asList(now).indexOf(all[i]);
            items[i] = "Camera " + all[i] + (at < 0 ? "" : "  ·  now " + NAMES[at].toLowerCase(java.util.Locale.ROOT));
        }
        int position = this.at;
        k.listDialog("Camera for " + NAMES[position].toLowerCase(java.util.Locale.ROOT), items, Arrays.asList(all).indexOf(now[position]),
                i -> { if (!all[i].equals(now[position])) change(() -> layout.choose(position, all[i])); });
    }

    private void change(java.util.function.BooleanSupplier what) {
        clear();        // the picture lets go of its camera first
        row.view.postDelayed(() -> {
            if (!what.getAsBoolean()) k.snackbar("Used as soon as nothing records any more.");
            refresh();
            row.view.postDelayed(() -> { if (id.equals(act.shell().current())) show(); }, REMADE_MS);
        }, 100);
    }

    @Override public void refresh() {
        super.refresh();
        String[] now = layout.now();
        Kit.put(row.sub, now == null ? "The car doesn't list four cameras at the moment." : "Camera " + now[at] + " of the " + layout.all().length + " the car lists, numbered from 0. " + (layout.byHand() ? "Chosen by you." : "Found by AutoCam."));
        Kit.usable(reset, layout.byHand());
    }
}
