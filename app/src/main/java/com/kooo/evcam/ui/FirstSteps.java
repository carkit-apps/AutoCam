package com.kooo.evcam.ui;

import android.app.Activity;
import android.view.View;
import android.widget.LinearLayout;

import com.kooo.evcam.AppConfig;
import com.kooo.evcam.MainActivity;
import com.kooo.evcam.R;
import com.kooo.evcam.ui.kit.Kit;
import com.kooo.evcam.ui.pages.PermissionsPage;

/** The welcome of a new install, also under App: what AutoCam does, in five lines. */
public final class FirstSteps {
    private FirstSteps() {}

    public static void showOnce(MainActivity act, AppConfig cfg) {
        if (!cfg.isFirstLaunch()) return;
        cfg.setFirstLaunchCompleted();
        act.getWindow().getDecorView().post(() -> { if (!act.isFinishing()) welcome(act, new Kit(act)); });
    }

    /** A new install: the welcome, then what Android still has to allow. */
    private static void welcome(MainActivity act, Kit k) {
        show(act, k).setOnDismissListener(d -> { if (!act.isFinishing() && !PermissionsPage.basics(act)) allow(act, k); });
    }

    private static void allow(MainActivity act, Kit k) {
        Kit.Box b = k.box("Allow what AutoCam needs", false);
        k.rows(b.body, step(k, R.drawable.kit_permissions, "All at once", "While this car's ADB is open, AutoCam can do it by itself: camera, files, location, windows over other apps, which app is open, and running in the background."),
                step(k, R.drawable.kit_settings, "Or later, one by one", "Under App, Permissions. There you also see what each one is for."));
        b.button("Later", 0, b.dialog::dismiss);
        b.button("Allow all", 1, () -> { b.dialog.dismiss(); PermissionsPage.allowAll(act, k, () -> act.shell().refreshNow()); });
        b.show();
    }

    public static android.app.Dialog show(Activity act, Kit k) {
        Kit.Box b = k.box("How AutoCam works", false);
        boolean ex5 = com.kooo.evcam.drive.ThisCar.isEx5(act);
        View first = ex5 ? step(k, R.drawable.kit_record, "It records by itself", "Shift out of Park and it starts. Park and it stops. The oldest videos make room for new ones.")
                : step(k, R.drawable.kit_record, "Record", "Press Record on Live cameras. AutoCam was made for the Geely EX5: how much works by itself in this car, you see on the page \"Recording\".");
        k.rows(b.body, first,
                step(k, R.drawable.kit_videos, "Watch and copy", "Under Videos and Photos. \"Copy to phone\" sends one to your phone over Wi-Fi."),
                step(k, R.drawable.kit_sentry, "Watch the parked car", "Sentry mode keeps recording in Park. It is off until you switch it on."),
                step(k, R.drawable.kit_side, "See beside you", "Side cameras show the side you indicate, over the map. Off until you switch it on."),
                step(k, R.drawable.kit_hide, "Leave it running", "Use Hide or the car's Home button. AutoCam goes on in the background."));
        b.button("OK", 1, b.dialog::dismiss);
        b.show();
        return b.dialog;
    }

    private static View step(Kit k, int icon, String title, String text) {
        Kit.Row r = k.row(title, text, null);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(k.dp(80), k.dp(80));
        p.setMarginEnd(k.dp(32));
        r.view.addView(k.badge(icon, 80).view, 0, p);
        return r.view;
    }
}
