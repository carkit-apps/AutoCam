package com.kooo.evcam.ui.pages;

import android.view.View;
import android.widget.LinearLayout;

import com.kooo.evcam.AppVersion;
import com.kooo.evcam.MainActivity;
import com.kooo.evcam.R;
import com.kooo.evcam.ui.kit.Kit;
import com.kooo.evcam.ui.kit.Section;

/** Who made this, and under which licence. */
public final class AboutPage extends Section {
    public AboutPage(MainActivity act, Kit k) { super("about", R.drawable.kit_info, "Credits and licence", act, k); }

    @Override public String parent() { return "app"; }

    @Override protected View build() {
        LinearLayout p = page();
        p.addView(backHead("Credits and licence"));
        LinearLayout a = k.card();
        k.rows(a, k.row("AutoCam " + AppVersion.name(act), "A dashcam for the Geely EX5, made from " + AppPage.BASE + ".", null).view,
                k.row("Your car", com.kooo.evcam.drive.ThisCar.isEx5(act) ? "Recognised as a Geely EX5." : "Not recognised as a Geely EX5 (Android calls it \"" + android.os.Build.DEVICE + "\"). AutoCam only listens to this car and never changes anything in it.", null).view,
                k.row("EVCam", "By greenteacher46: github.com/suyunkai/EVCam. English edition by BradTiming: github.com/BradTiming/EVCam.", null).view,
                k.row("Side cameras in EVCam", "After ideas and work by StarshipSeen and AbuCoder, both on Douyin.", null).view,
                k.row("Map", "© OpenStreetMap contributors: openstreetmap.org/copyright.", null).view);
        p.addView(a, gapTop());
        LinearLayout b = k.card();
        b.addView(k.row("Licence", "AutoCam and EVCam are free software under the GNU General Public License, version 3: you may use, study, share and change them, and whoever gives them to others passes on the same rights and the source code. They come without any warranty. The full text is at gnu.org/licenses/gpl-3.0.", null).view);
        p.addView(b, gapTop());
        return p;
    }
}
