package com.kooo.evcam.ui.pages;

import android.content.Intent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.Switch;

import com.kooo.evcam.AppLog;
import com.kooo.evcam.FloatingWindowService;
import com.kooo.evcam.MainActivity;
import com.kooo.evcam.R;
import com.kooo.evcam.WakeUpHelper;
import com.kooo.evcam.service.RecordingFloatingService;
import com.kooo.evcam.ui.kit.Kit;
import com.kooo.evcam.ui.kit.Section;
import com.kooo.evcam.ui.kit.State;

/** Two small buttons that stay on top of other apps: one opens AutoCam, one records. */
public final class ScreenPage extends Section {
    private Kit.Hero openHead, recHead;
    private Switch open, rec;
    private Kit.SubGroup openMore, recMore;
    private Kit.SliderRow openSize, openAlpha, recSize;

    private static final int[] SIZES = {80, 96, 128, 160};

    private static String size(int px) { return px <= 80 ? "Small" : px <= 96 ? "Medium" : px <= 128 ? "Large" : "Extra large"; }

    public ScreenPage(MainActivity act, Kit k) { super("screen", R.drawable.kit_screen, "Floating buttons", act, k); }

    @Override protected View build() {
        LinearLayout p = page();
        p.addView(k.note("Small buttons on top of the map and other apps. Drag them where you like. They show on this page too, so that you can see their size.").view);

        LinearLayout a = k.card();
        open = k.toggle(this::setOpen);
        openHead = k.featureHead(R.drawable.kit_live, "Button that opens AutoCam", open);
        a.addView(openHead.view);
        openMore = k.subGroup();
        openSize = k.slider("Size", null, true, k.bar().steps(SIZES, null), ScreenPage::size, v -> { cfg.setFloatingWindowSize(v); FloatingWindowService.sendUpdateFloatingWindow(act); });
        openAlpha = k.slider("Opacity", null, true, k.bar().range(20, 100, 5, null), v -> Kit.pct(v), v -> { cfg.setFloatingWindowAlpha(v); FloatingWindowService.sendUpdateFloatingWindow(act); });
        k.children(openMore, openSize.view, openAlpha.view);
        a.addView(openMore.view);
        p.addView(a, gapTop());

        LinearLayout b = k.card();
        rec = k.toggle(this::setRec);
        recHead = k.featureHead(R.drawable.kit_record, "Button that records", rec);
        b.addView(recHead.view);
        recMore = k.subGroup();
        recSize = k.slider("Size", null, true, k.bar().steps(SIZES, null), ScreenPage::size, v -> { cfg.setRecordingFloatingButtonSizeDp(v); cfg.setRecordingFloatingTimeTextSizeSp(RecordingFloatingService.textFor(v)); sendSize(v); });
        k.children(recMore, recSize.view);
        b.addView(recMore.view);
        p.addView(b, gapTop());
        return p;
    }

    private boolean allowed() {
        if (WakeUpHelper.hasOverlayPermission(act)) return true;
        k.confirm("Allow AutoCam over other apps?", false, "Allow", 1, () -> WakeUpHelper.requestOverlayPermission(act),
                "The button floats over other apps. Android asks you to allow that once: turn on AutoCam in the list that opens, then come back.");
        return false;
    }

    private void setOpen(boolean on) {
        if (on && !allowed()) { refresh(); return; }
        cfg.setFloatingWindowEnabled(on);
        if (on) FloatingWindowService.start(act); else FloatingWindowService.stop(act);
        refresh();
    }

    private void setRec(boolean on) {
        if (on && !allowed()) { refresh(); return; }
        cfg.setRecordingFloatingEnabled(on);
        try {
            act.startService(new Intent(act, RecordingFloatingService.class).setAction(on ? RecordingFloatingService.ACTION_SHOW : RecordingFloatingService.ACTION_HIDE));
        } catch (RuntimeException e) {
            AppLog.e("ScreenPage", "The floating record button could not be switched", e);
        }
        refresh();
    }

    private void sendSize(int dp) {
        act.sendBroadcast(new Intent(RecordingFloatingService.ACTION_UPDATE_SIZE).setPackage(act.getPackageName())
                .putExtra(RecordingFloatingService.EXTRA_BUTTON_SIZE, dp).putExtra(RecordingFloatingService.EXTRA_TEXT_SIZE, RecordingFloatingService.textFor(dp)));
    }

    /** Both buttons hide while AutoCam is in front; on this page they show, so that size and opacity can be seen. */
    @Override public void onShow() { FloatingWindowService.sendAppForegroundState(act, false); }

    @Override public void onLeave() { FloatingWindowService.sendAppForegroundState(act, true); }

    @Override public void refresh() {
        boolean o = cfg.isFloatingWindowEnabled(), r = cfg.isRecordingFloatingEnabled();
        k.check(open, o);
        k.hero(openHead, State.of(o, o ? "On: tap it to open AutoCam. A red dot means it’s recording. It hides while AutoCam is open." : "Off", Kit.NEUTRAL));
        k.showGroup(openMore, o);
        k.slide(openSize, cfg.getFloatingWindowSize());
        k.slide(openAlpha, cfg.getFloatingWindowAlpha());
        k.check(rec, r);
        k.hero(recHead, State.of(r, r ? "On: tap it to start or stop recording. The time next to it runs while recording. It hides while AutoCam is open." : "Off", Kit.NEUTRAL));
        k.showGroup(recMore, r);
        k.slide(recSize, cfg.getRecordingFloatingButtonSizeDp());
    }
}
