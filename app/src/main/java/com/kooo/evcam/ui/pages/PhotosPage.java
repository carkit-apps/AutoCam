package com.kooo.evcam.ui.pages;

import android.view.View;
import android.widget.ImageView;

import com.kooo.evcam.MainActivity;
import com.kooo.evcam.R;
import com.kooo.evcam.StorageHelper;
import com.kooo.evcam.straight.StraightRules;
import com.kooo.evcam.straight.StraightSettings;
import com.kooo.evcam.ui.kit.Kit;
import com.kooo.evcam.ui.media.MediaGroup;
import com.kooo.evcam.ui.media.Photo;
import com.kooo.evcam.ui.media.Stage;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

/** The photos: all cameras of one moment, or one of them. */
public final class PhotosPage extends MediaPage {
    private final Map<String, ImageView> pictures = new HashMap<>();
    private int asked;

    public PhotosPage(MainActivity act, Kit k) { super("photos", R.drawable.kit_photos, "Photos", act, k, false); }

    @Override File folder() { return StorageHelper.getPhotoDir(act); }
    @Override boolean isMine(String n) { return n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png"); }
    @Override String emptyText() { return "Press Take photo on Live cameras: every camera takes one at the same moment. Your photos appear here."; }

    @Override View picture(String camera) {
        ImageView v = new ImageView(act);
        v.setScaleType(ImageView.ScaleType.FIT_CENTER);
        pictures.put(camera, v);
        return v;
    }

    @Override View bar() { return null; }

    @Override void showGroup(MediaGroup g) {
        int mine = ++asked;
        StraightSettings s = new StraightSettings(act);
        for (Map.Entry<String, ImageView> e : pictures.entrySet()) {
            File f = g.file(e.getKey());
            Stage.Tile t = stage.tiles.get(e.getKey());
            e.getValue().setImageDrawable(null);
            t.say(f == null ? "No photo from this camera" : "");
            if (f == null) continue;
            String cam = e.getKey();
            Photo.load(f, 1920, !s.playback() ? null : b -> s.grid(cam, StraightRules.WATCH, b.getHeight() / (double) b.getWidth()), b -> {
                if (mine != asked) return;
                e.getValue().setImageBitmap(b);
                if (b == null) t.say("This photo can't be shown.");
            });
        }
    }

    @Override void straightChanged() { if (open != null) showGroup(open); }

    @Override void showCamera(String only) { }

    @Override void stopShowing() {
        asked++;
        for (ImageView v : pictures.values()) v.setImageDrawable(null);
    }
}
