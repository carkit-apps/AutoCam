package com.kooo.evcam.ui.pages;

import android.view.View;
import android.widget.LinearLayout;

import com.kooo.evcam.AppVersion;
import com.kooo.evcam.MainActivity;
import com.kooo.evcam.R;
import com.kooo.evcam.ui.FirstSteps;
import com.kooo.evcam.ui.kit.Kit;
import com.kooo.evcam.ui.kit.Section;

/** The app itself: permissions, help, version, quit. */
public final class AppPage extends Section {
    /** The EVCam version this app was made from. */
    static final String BASE = "EVCam 1.6.6";
    private Kit.Row permissions, trouble;

    public AppPage(MainActivity act, Kit k) { super("app", R.drawable.kit_settings, "App", act, k); }

    @Override protected View build() {
        LinearLayout p = page();
        LinearLayout a = k.card();
        permissions = k.link("Permissions", "", () -> act.shell().show("permissions"));
        Kit.Row steps = k.link("First steps", "A short tour: what AutoCam does and where to find it.", () -> FirstSteps.show(act, k));
        trouble = k.link("If recordings fail", "", () -> act.shell().show("trouble"));
        k.rows(a, permissions.view, steps.view, trouble.view);
        p.addView(a);

        LinearLayout b = k.card();
        Kit.Row v = k.link("AutoCam " + AppVersion.name(act), "Based on " + BASE + ". Credits and licence.", () -> act.shell().show("about"));
        Kit.Row q = k.row("Quit AutoCam", "Recording stops and AutoCam closes, until the next time the car starts.", k.button("Quit", false, x -> act.confirmQuit()));
        k.rows(b, v.view, q.view);
        p.addView(b, gapTop());
        return p;
    }

    @Override public void refresh() {
        String m = PermissionsPage.missing(act, cfg);
        k.sub(permissions, m.isEmpty() ? "Everything AutoCam needs now is allowed." : "Still missing: " + m + ".", m.isEmpty() ? R.color.kit_dim : R.color.kit_warn);
        k.sub(trouble, cfg.shouldUseCodecRecording() ? "Another way to record, another video format, and a log." : "Android's recorder is in use.", R.color.kit_dim);
    }
}
