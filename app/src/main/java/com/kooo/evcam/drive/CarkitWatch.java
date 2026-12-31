package com.kooo.evcam.drive;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * AutoCam 1.0.2: whether Carkit (dev.ex5.carkit, our own app for the EX5) holds the car awake now, so that AutoCam
 * never switches the car off under Carkit's own hold.
 *
 * Carkit 0.8.5/0.8.6 holds the car awake at home with the same request AutoCam uses (TRANSMIT_USAGE_MODE = 2). Two
 * holders asking at once is harmless (the requests just repeat), but AutoCam's power-off at the end of its hold would
 * end Carkit's hold too.
 *
 * Carkit publishes no state another app can read: its "holding now" flag is in its private preferences; its Home
 * Assistant bridge sends it to Home Assistant over the network, not on the car; its status broadcast and log provider
 * answer only senders holding DUMP (the shell); it sends no broadcast. What it does write where AutoCam can read it is
 * Android's log: every line of Carkit's own log also goes to logcat with the tag "Carkit", and AutoCam may read the
 * log (READ_LOGS, given by Carstick; since 1.1.0 only for this). So this reads Carkit's keep-awake lines
 * ("awake: ...") from the log, once, when AutoCam is about to switch the car off, and finds Carkit's last word on its
 * hold. It is a best effort, and it decides only one way: it can stop a power-off, never cause one.
 *
 * - Only the lines of Carkit's newest process (the PID of the newest "awake:" line) count: an older process's state
 *   does not tell what the running one does.
 * - Newest first, the first line that tells: a hold line (ON / a request / holding without a request / a hold taken
 *   over after a restart, the service stopping during a hold) = YES; a release, "not holding: ...", or Carkit
 *   starting or set with the function off = NO. "started: on" and "settings: on" do not tell (both also come during a
 *   hold) and are passed over. A process whose deciding lines are no longer in the log (Android's log is a ring
 *   buffer) = UNKNOWN.
 * - Carkit installed and the answer UNKNOWN, or the log could not be read: AutoCam does not switch the car off (it
 *   just stops asking; the car leaves usage mode 2 about 30 min after the last request).
 * - Carkit not installed: NO.
 *
 * The line texts are Carkit 0.8.6's (AwakeRules / AwakeModule); a Carkit that words them differently reads as UNKNOWN
 * (no power-off), never as "not holding".
 */
public final class CarkitWatch {
    public static final String PACKAGE = "dev.ex5.carkit";
    public static final String TAG = "Carkit";
    public static final int YES = 1, NO = 0, UNKNOWN = -1;

    /** logcat "-v threadtime" or "-v time"/"brief": the PID before the tag's colon, e.g. "I/Carkit  ( 5566): awake: ..." or "01-09 01:25:36.255  5566  5590 I Carkit  : awake: ...". */
    private static final Pattern BRIEF = Pattern.compile("[VDIWEF]/" + TAG + "\\s*\\(\\s*(\\d+)\\):\\s*awake: (.*)$");
    private static final Pattern THREADTIME = Pattern.compile("\\s(\\d+)\\s+\\d+\\s+[VDIWEF]\\s+" + TAG + "\\s*:\\s*awake: (.*)$");

    private static final String[] HOLD = {
            "ON: holding the car awake",
            "request: usage mode 2 asked",
            "holding, but no request now",
            "the hold from before this start is still wanted: kept",
            "Carkit held the car awake before this start",
            "Carkit's service is stopping during a hold",
    };
    /** "started: on" and "settings: on" do not tell (Carkit logs them also during a hold taken over or kept): skipped. */
    private static final String[] NOT_HOLDING = {
            "OFF: released",
            "not holding:",
            "started: off",
            "settings: off",
    };

    public static final class Answer {
        public final int holding;
        public final String why;
        Answer(int holding, String why) { this.holding = holding; this.why = why; }
    }

    private CarkitWatch() {}

    /** The answer from a logcat dump (any of the usual formats; other tags' lines are ignored). */
    public static Answer parse(String dump) {
        List<String> texts = new ArrayList<>();
        List<Integer> pids = new ArrayList<>();
        if (dump != null) {
            for (String raw : dump.split("\\r?\\n")) {
                Matcher m = BRIEF.matcher(raw);
                if (!m.find()) {
                    m = THREADTIME.matcher(raw);
                    if (!m.find()) continue;
                }
                pids.add(Integer.parseInt(m.group(1)));
                texts.add(m.group(2).trim());
            }
        }
        if (texts.isEmpty()) return new Answer(UNKNOWN, "no keep-awake line of Carkit in Android's log");
        int pid = pids.get(pids.size() - 1);
        for (int i = texts.size() - 1; i >= 0; i--) {
            if (pids.get(i) != pid) continue;
            String t = texts.get(i);
            for (String h : HOLD) if (t.startsWith(h)) return new Answer(YES, "Carkit holds the car awake (its log: \"" + cut(t) + "\")");
            for (String n : NOT_HOLDING) if (t.startsWith(n)) return new Answer(NO, "Carkit does not hold the car (its log: \"" + cut(t) + "\")");
        }
        return new Answer(UNKNOWN, "Carkit's last word on its hold is no longer in Android's log");
    }

    private static String cut(String t) {
        return t.length() <= 80 ? t : t.substring(0, 80) + "…";
    }
}
