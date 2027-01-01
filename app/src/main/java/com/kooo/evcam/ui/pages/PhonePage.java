package com.kooo.evcam.ui.pages;

import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import com.kooo.evcam.MainActivity;
import com.kooo.evcam.R;
import com.kooo.evcam.telegram.TelegramConfig;
import com.kooo.evcam.ui.kit.Kit;
import com.kooo.evcam.ui.kit.Section;
import com.kooo.evcam.ui.kit.State;

/** Videos and photos on the phone: over the Wi-Fi from the lists, or from anywhere through a Telegram bot. */
public final class PhonePage extends Section {
    private final TelegramConfig bot;
    private Kit.Hero head;
    private Switch on;
    private Kit.Problem problem;
    private Kit.Row tokenRow, whoRow;
    private Button tokenButton, whoButton;
    private Kit.Expander setup;

    public PhonePage(MainActivity act, Kit k) {
        super("phone", R.drawable.kit_phone, "Phone", act, k);
        bot = new TelegramConfig(act);
    }

    @Override protected View build() {
        LinearLayout p = page();
        LinearLayout a = k.card();
        Kit.Row copy = k.row("Copy videos and photos to your phone", "Open one under Videos or Photos, tap \"Copy to phone\" and scan the code with your phone. Car and phone have to be on the same Wi-Fi.",
                k.button("Open Videos", false, v -> act.shell().show("videos")));
        a.addView(copy.view);
        p.addView(a);

        LinearLayout c = k.card();
        on = k.toggle(this::setOn);
        head = k.featureHead(R.drawable.kit_phone, "Ask the car from anywhere, with Telegram", on);
        head.view.addView(k.tipButton("What you can send", "/photo: a photo from every camera",
                "/record or /record 30: a video of one minute, or of the number of seconds you give",
                "/start_rec and /stop_rec: start and stop recording",
                "/status: what AutoCam is doing", "/help: this list",
                "It works while the car's screen system is on and has internet."), 2, new LinearLayout.LayoutParams(k.dp(80), k.dp(80)));
        c.addView(head.view);
        problem = k.problem();
        c.addView(problem.view);
        Kit.SubGroup g = k.subGroup();
        tokenButton = k.button("Enter", false, v -> editToken());
        tokenRow = k.child("Your bot's key", "", tokenButton);
        whoButton = k.button("Enter", false, v -> editWho());
        whoRow = k.child("Who may send commands", "", whoButton);
        k.children(g, tokenRow.view, whoRow.view);
        setup = k.expander(R.drawable.kit_steps, "How to set it up", R.color.kit_dim);
        for (String s : new String[]{"1.  In Telegram on your phone, open a chat with BotFather and send /newbot. Give it any name.",
                "2.  BotFather answers with a key like 123456:ABC-DEF. Enter it here.",
                "3.  Switch this on. Then open a chat with your own bot and send it anything. It answers with your number.",
                "4.  Enter that number here, at \"Who may send commands\". Until you do, the bot obeys nobody. Several people? Each of them sends the bot a message to see their number.",
                "5.  Send /help to your bot: now it answers with what it can do."}) {
            TextView t = k.paragraph(s);
            setup.body.addView(t);
        }
        g.body.addView(setup.view);
        c.addView(g.view);
        p.addView(c, gapTop());
        return p;
    }

    private void setOn(boolean want) {
        if (want && !bot.isConfigured()) { refresh(); setup.open(true); k.snackbar("Enter your bot's key first."); return; }
        bot.setAutoStart(want);
        if (want) act.startTelegramService(); else act.stopTelegramService();
        refresh();
    }

    private void restart() {
        if (!bot.isAutoStart()) return;
        act.stopTelegramService();
        if (bot.isConfigured()) act.startTelegramService();
    }

    private void editToken() {
        k.inputDialog("Your bot's key", "123456:ABC-DEF…", bot.getBotToken(), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, "Save", t -> {
            String v = t.trim();
            if (!v.isEmpty() && !v.matches("\\d+:[A-Za-z0-9_-]{10,}")) return "A key looks like 123456:ABC-DEF…: numbers, a colon, then letters and numbers.";
            bot.saveConfig(v, bot.getAllowedChatIds());
            if (v.isEmpty() && bot.isAutoStart()) { bot.setAutoStart(false); act.stopTelegramService(); } else restart();
            refresh();
            return null;
        });
    }

    private void editWho() {
        k.inputDialog("Who may send commands", "Your Telegram number, several separated by commas", bot.getAllowedChatIds(), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, "Save", t -> {
            String v = t.replace(" ", "").trim();
            if (!v.isEmpty() && !v.matches("-?\\d+(,-?\\d+)*")) return "Only numbers, separated by commas.";
            bot.saveConfig(bot.getBotToken(), v);
            refresh();
            return null;
        });
    }

    @Override public void refresh() {
        boolean want = bot.isAutoStart() && bot.isConfigured(), runs = act.isTelegramServiceRunning();
        String error = act.telegramError();
        k.check(on, want);
        boolean nobody = bot.isConfigured() && bot.getAllowedChatIds().isEmpty();   // AutoCam 1.2.3: an empty list is nobody
        k.hero(head, State.of(want, !want ? "Off" : error != null ? "No connection to Telegram" : !runs ? "Connecting…" : nobody ? "On, but the bot obeys nobody yet" : "On: send your bot a message and the car answers",
                want && (error != null || nobody) ? Kit.WARN : Kit.NEUTRAL));
        k.problem(problem, !nobody ? "" : (want ? "" : "Switch this on. ") + "Send your bot any message from your phone: it answers with your number. Enter that number at \"Who may send commands\". Until then the bot obeys nobody.", Kit.WARN, "");
        String key = bot.getBotToken();
        Kit.put(tokenRow.sub, key.isEmpty() ? "Not entered yet." : "Ends in …" + key.substring(Math.max(0, key.length() - 4)) + ".");
        Kit.put(tokenButton, key.isEmpty() ? "Enter" : "Change");
        String who = bot.getAllowedChatIds();
        Kit.put(whoRow.sub, who.isEmpty() ? "Nobody yet. Enter your Telegram number, or the bot does nothing." : "Only " + who.replace(",", ", ") + ".");
        Kit.put(whoButton, who.isEmpty() ? "Enter" : "Change");
    }
}
