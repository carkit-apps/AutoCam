package com.kooo.evcam;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.Html;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.kooo.evcam.ui.kit.Kit;

/**
 * AutoCam 1.2.5: the page before anything else (see Consent). A screen of its own, not a box over the main one: nothing behind it, no
 * way round it. "Accept and continue" works only once the box is ticked; "Close" and Back leave the app.
 */
public final class ConsentActivity extends Activity {
    private static final String NEXT = "next", TICKED = "ticked";
    private static final String TITLE = "Experimental software: read this before you use it";
    private static final String[] TERMS = {
            "AutoCam is a free hobby project for research and testing. The maker of your car has not made it, checked it or approved it.",
            "It was <b>not tested in your car</b>. Cars and their software differ, also between versions and regions: yours may react differently.",
            "It can fail at any moment: miss or lose recordings, drain the battery, disturb the car’s screen or cause damage. Its pictures can be late, frozen or wrong: "
                    + "never use them instead of your mirrors, your own eyes or the car’s own cameras. Do not set it up while driving. Filming is restricted in some places: follow the law where you are.",
            "<b>You use it entirely at your own risk.</b> It is provided “as is”, with all its faults and without any warranty. You stay responsible for the car, for your driving and for the safety of everyone in and around the car.",
            "To the fullest extent the law allows, the authors are not liable for any injury, death, damage, loss, cost or fine, direct or indirect, whatever the cause, including negligence, even if they were told it could happen. "
                    + "If others make a claim because of how you used AutoCam, you answer for it, not the authors.",
    };
    private CheckBox tick;

    /** next: the start that was asked for, done after the yes. */
    static void ask(Context c, Intent next) {
        Intent i = new Intent(c, ConsentActivity.class);
        if (next != null) i.putExtra(NEXT, new Intent(next).setClass(c, MainActivity.class));
        if (!(c instanceof Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        c.startActivity(i);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (Consent.accepted(this)) { finish(); return; }
        Kit k = new Kit(this);

        LinearLayout page = k.vertical();
        page.setBackgroundColor(k.c(R.color.kit_bg));
        page.setGravity(Gravity.CENTER);
        page.setPadding(k.dp(64), k.dp(48), k.dp(64), k.dp(48));
        LinearLayout card = k.vertical();
        card.setBackground(k.round(R.color.kit_tile, 40));
        card.setPadding(k.dp(72), k.dp(56), k.dp(72), k.dp(56));
        int width = Math.min(k.dp(1720), getResources().getDisplayMetrics().widthPixels - k.dp(128));
        page.addView(card, new LinearLayout.LayoutParams(width, Kit.WRAP));

        LinearLayout head = k.horizontal();
        head.addView(k.icon(R.drawable.kit_warning, 72, R.color.kit_warn));
        TextView title = k.title(TITLE, 44);
        title.setMaxLines(2);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, Kit.WRAP, 1f);
        tp.setMarginStart(k.dp(32));
        head.addView(title, tp);
        card.addView(head);

        ScrollView scroll = new ScrollView(this);
        LinearLayout body = k.vertical();
        for (String text : TERMS) {
            TextView v = k.text(Html.fromHtml(text, Html.FROM_HTML_MODE_LEGACY), 30, R.color.kit_text);
            v.setLineSpacing(k.dp(8), 1f);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(Kit.MATCH, Kit.WRAP);
            p.topMargin = k.dp(28);
            body.addView(v, p);
        }
        scroll.addView(body);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(Kit.MATCH, Kit.WRAP, 1f);     // on a small screen this part gives way and scrolls
        sp.topMargin = k.dp(12);
        card.addView(scroll, sp);

        View line = new View(this);
        line.setBackgroundColor(k.c(R.color.kit_line));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Kit.MATCH, k.dp(2));
        lp.topMargin = k.dp(48);
        card.addView(line, lp);

        tick = new CheckBox(this);
        tick.setText("I have read this. I understand that AutoCam is experimental and was not tested in my car, and I accept the risk and these terms.");
        tick.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 30);
        tick.setTextColor(k.c(R.color.kit_text));
        tick.setLineSpacing(k.dp(6), 1f);
        tick.setMinHeight(k.dp(96));
        tick.setPadding(k.dp(24), k.dp(12), 0, k.dp(12));
        android.graphics.drawable.Drawable box = tick.getButtonDrawable();
        if (box != null) {      // Android's box is small for a car's screen: twice its size
            int side = k.dp(64);
            tick.setButtonDrawable(null);
            box = box.mutate();
            box.setBounds(0, 0, side, side);
            tick.setCompoundDrawablesRelative(box, null, null, null);
            tick.setCompoundDrawablePadding(k.dp(24));
            tick.setPadding(0, k.dp(12), 0, k.dp(12));
        }
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(Kit.MATCH, Kit.WRAP);
        cp.topMargin = k.dp(20);
        card.addView(tick, cp);

        LinearLayout buttons = k.horizontal();
        buttons.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        Button close = button(k, "Close", false, v -> leave());
        Button yes = button(k, "Accept and continue", true, v -> accept());
        buttons.addView(close, new LinearLayout.LayoutParams(Kit.WRAP, k.dp(96)));
        LinearLayout.LayoutParams yp = new LinearLayout.LayoutParams(Kit.WRAP, k.dp(96));
        yp.setMarginStart(k.dp(24));
        buttons.addView(yes, yp);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(Kit.MATCH, Kit.WRAP);
        bp.topMargin = k.dp(20);
        card.addView(buttons, bp);

        tick.setChecked(state != null && state.getBoolean(TICKED));
        tick.setOnCheckedChangeListener((v, on) -> usable(yes, on));
        usable(yes, tick.isChecked());
        boolean day = (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK) != android.content.res.Configuration.UI_MODE_NIGHT_YES;
        page.setSystemUiVisibility(day ? View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR : 0);     // dark clock and icons on the light page
        setContentView(page);
    }

    private static void usable(Button b, boolean on) {
        b.setEnabled(on);
        b.setAlpha(on ? 1f : 0.35f);
    }

    private Button button(Kit k, String text, boolean primary, View.OnClickListener click) {
        Button b = k.button(text, primary, click);
        b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 30);
        b.setMinWidth(k.dp(260));
        b.setMinimumWidth(k.dp(260));
        b.setBackground(k.pressable(primary ? R.color.kit_accent : R.color.kit_badge, 48));
        return b;
    }

    private void accept() {
        if (!tick.isChecked()) return;
        Consent.accept(this);
        KeepAliveProvider.begin(getApplicationContext());     // what waited for the yes
        Intent next = getIntent().getParcelableExtra(NEXT);
        startActivity(next != null ? next : new Intent(this, MainActivity.class));
        finish();
    }

    private void leave() {
        moveTaskToBack(true);
        finish();
    }

    @Override public void onBackPressed() { leave(); }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (tick != null) out.putBoolean(TICKED, tick.isChecked());
    }
}
