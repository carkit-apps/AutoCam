package com.kooo.evcam.drive;

import java.util.Locale;

/**
 * "Keep the car awake while parked" for sentry. No Android in it (the DriveRecordingManager is the host), so it is
 * tested on the desk (KeepAwakeTest).
 *
 * AutoCam 1.0.2: the hold is the car's usage mode 2 (convenience), asked for the way the voice assistant asks and as
 * Carkit 0.8.5/0.8.6 does (awake.AwakeRules there; logic and wording reused): a write of TRANSMIT_USAGE_MODE
 * (PROP_REQUEST, 0x2140764e, int, area 0, write only) = 2 makes the car go to usage mode 2, from mode 1 within a
 * second. The car leaves mode 2 about 29 min after it ENTERED it (popup 1394, then mode 1 within a minute); a request
 * while it is already in mode 2 does not extend that (measured in the car). So
 * nothing is repeated on a timer: one request when the hold starts, one when the driver switches the car off again in P
 * (usage mode 11/13 to 0, 1 or 2), and one at once whenever the car reads mode 0 or 1 while the hold is wanted. When
 * mode 2 does not come, at most MAX_TRIES requests in a row, CONFIRM_MS apart; then none until the car has been in
 * mode 2, or switched on, again. The head unit goes off only minutes after mode 1, so the first request is in time.
 * Requests only in P and never at usage mode 11 or 13 (the car is on; nothing to ask), with the usage mode read (from
 * the MCU log, CarWatch), the battery and the headlamp switch read. Held, the car draws about 150 W from its battery
 * with the headlamps off (measured: 149 W); the cameras and the recording come on top.
 *
 * Up to 1.0.1 the hold was the car's Parking Comfort switch (0x21207626). It works only while the car is already in
 * usage mode 2 and adds nothing measurable (150 W with it, 149 W without); it is no longer written,
 * except 0 once to clean up a hold that AutoCam 1.0.0/1.0.1 left (Saved.legacyParkingComfort; never while the car's
 * Camping mode runs or when that cannot be told).
 *
 * The headlamp switch (PROP_HEADLAMP, 0x21407016): in usage mode 2 in the dark with the switch on Auto (3) the car
 * switches its low beams on (about 90 W). So before each request a switch that reads anything but 0 is saved
 * ("owed", kept over a restart) and set to 0; the saved value goes back when the car leaves P, when it is switched on
 * (usage mode 11 or 13), or, once AutoCam no longer holds it, when the car is in mode 0 or 1. A value the driver sets
 * meanwhile (anything but 0) stands: nothing is owed any more.
 *
 * Arm (the hold starts) when: the option on, sentry records in P now (the home verdict settled), a sentry recording
 * really runs (frames written), the battery read and at or above the floor.
 * Release when: the option off (sentry, keep-awake or the master switch), the battery under the floor, the time cap
 * (monotonic: elapsed time since the arm in the same boot, the wall clock as a backstop), and, once the gear is known:
 * the car left P, sentry no longer records (paused at home, unplugged with "Only while charging"), no recording for
 * RECORDING_GRACE_MS. After the floor, the cap or the recording stopping it is not armed again in the same P.
 *
 * The release: AutoCam stops asking, and writes the car's own power-off (PROP_POWER_OFF, BCM_FUNC_DISPLAY_ONOFF
 * 0x21207170 = 1, the control centre's "Turn off power?") once, but only when ALL hold (Carkit 0.8.6's rule, plus the
 * unlock): AutoCam's hold was active and it asked for mode 2 in it; the release was not caused by leaving P, unplugging
 * or quitting the app, and the cable was not pulled during the hold; the vehicle service connected; not charging (and
 * that known); gear P at a standstill; usage mode 2; the car locked (LockSts 3) and not unlocked since the last request;
 * the doors read since before the last request, all closed, none opened since it; Parking Comfort not 1 (Camping mode
 * would be ended with it); Carkit not holding the car awake (CarkitWatch; not known = no power-off). Proven on the car:
 * mode 2 to 1 within about 7 s, the head unit off about 4 min later. Otherwise the car leaves
 * mode 2 by itself, about 29 min after it entered it.
 *
 * At the app's start a saved hold is taken over: kept if everything still holds (one request at once), else released.
 *
 * Nothing but the request (2), the headlamp switch, the power-off (1) and Parking Comfort (0, the clean-up) is ever
 * written; DriveSignalSource.setInt refuses everything else.
 */
public final class KeepAwake {
    public static final int PROP_REQUEST = 0x2140764E;           // 557872718, TRANSMIT_USAGE_MODE
    public static final int REQUEST_VALUE = 2;
    public static final int PROP_HEADLAMP = 0x21407016;          // 557871126
    public static final int PROP_POWER_OFF = 0x21207170;         // 555774320, BCM_FUNC_DISPLAY_ONOFF
    public static final int POWER_OFF_VALUE = 1;
    public static final int PROP_PARKING_COMFORT = 0x21207626;   // 555775526, read; written only 0 (the clean-up)
    public static final int PROP_BATTERY_PCT = 0x2160730E;       // float, %
    public static final int PROP_NOTIFY_INFO = 0x214173CE;       // int vector {notifyID, shown, ...}
    public static final int POP_LEAVING = 1394, POP_LEAVING_2 = 478;

    public static final int YES = CarWatch.YES, NO = CarWatch.NO, UNKNOWN = CarWatch.UNKNOWN;

    public static final int DEFAULT_FLOOR_PCT = 30, MIN_FLOOR_PCT = 25, MAX_FLOOR_PCT = 90;
    public static final int DEFAULT_CAP_H = 8, MIN_CAP_H = 1, MAX_CAP_H = 24;
    /** The usage mode should read 2 this long after a request. */
    public static final long CONFIRM_MS = 90_000;
    public static final int MAX_TRIES = 3;
    /** A request that could not be handed to the vehicle service: again after. */
    public static final long RETRY_MS = 30_000;
    public static final long RECORDING_GRACE_MS = 60_000;
    public static final long HEADLAMP_RETRY_MS = 10_000;
    public static final long LEGACY_RETRY_MS = 30_000;
    /** At a standstill: the speed (m/s) at most this (about 1 km/h). */
    public static final float STANDSTILL_MS = 0.3f;
    /** After the power-off the car read mode 1 within about 7 s; still 2 this long after: it did not take. */
    public static final long POWER_OFF_CHECK_MS = 120_000;

    /** What the manager provides. */
    public interface Host {
        long now();                                // wall ms
        long elapsed();                            // ms since boot, monotonic (SystemClock.elapsedRealtime)
        int bootCount();                           // which boot this is (Settings.Global.BOOT_COUNT), -1 if not known
        /** Writes one int property through the vehicle service; false if it could not be handed over. */
        boolean writeInt(int prop, int value);
        /** Whether the car's stock Camping mode runs now (only for the Parking Comfort clean-up): YES, NO, UNKNOWN. */
        int camping();
        /** Whether Carkit holds the car awake now. Asked only when everything else allows the power-off. */
        CarkitWatch.Answer carkit();
        void log(String line);
        void save(Saved s);
    }

    /** What survives a restart of the app. */
    public static final class Saved {
        public boolean hold;
        public long holdAt;                // wall ms
        public long holdElapsed = -1;      // elapsedRealtime at the arm
        public int holdBoot = -1;          // boot count at the arm
        public long lastRequestAt;         // wall ms, 0 = none
        public int headlampOwed = -1;      // the headlamp value AutoCam set to 0 and owes back (-1 = none)
        public boolean legacyParkingComfort;   // AutoCam 1.0.0/1.0.1 held Parking Comfort: 0 once
    }

    /** The conditions, from the manager, at each evaluate(). */
    public static final class Inputs {
        public boolean optionOn;       // master, sentry and "Keep the car awake" all on
        public boolean wanted;         // sentry records now in P (P known, sentry effective)
        public boolean wantedKnown = true;   // false while that cannot be told yet (the home verdict is being read)
        /** Why sentry does not record now, when it does not: "paused at home", "unplugged", or "". */
        public String notWantedWhy = "";
        public boolean gearKnown;
        public boolean inPark;
        public boolean recording;      // a recording really runs (frames written lately)
        public boolean connected;
        public int floorPct = DEFAULT_FLOOR_PCT;
        public int capHours = DEFAULT_CAP_H;
        // the car
        public int usage = CarWatch.UM_UNKNOWN;
        public float speed = Float.NaN;
        public int lockSts = CarWatch.LOCK_UNKNOWN;
        public long unlockedAt;
        public int doors = UNKNOWN;
        public long doorOpenedAt, doorsWatchedFrom;
        public String doorOpenWhat = "";
        /** Charging now (charge state 2 or more): YES, NO, UNKNOWN. */
        public int charging = UNKNOWN;
        /** The cable right now: YES, NO, UNKNOWN. */
        public int plugNow = UNKNOWN;
    }

    private final Host host;
    private final Saved saved;
    private final long startedElapsed;

    // what the car says
    private int pc = -1, headlamp = -1;
    private float battery = Float.NaN;
    private int usage = CarWatch.UM_UNKNOWN;

    // this P
    private boolean latched;
    private String released = "";     // why it was let go last, for the status line ("" = not)
    private long releasedAt;

    // requests
    private boolean requestDue;       // the hold starts, the app restarted, the car was switched off again
    private long retryAt;             // wall ms: a request could not be handed over, again then (0 = none)
    private long confirmBy;
    private int usageBefore = CarWatch.UM_UNKNOWN;
    private int tries;
    private boolean afterLogged = true;
    private long warningAt;
    private boolean offAgain;
    private boolean awaiting;         // asked in mode 0 or 1 and mode 2 has not come yet
    private boolean gaveUp;           // MAX_TRIES in a row without mode 2
    private boolean wasInTwo;         // mode 2 was read since the last request (for the log)
    private String lastNoRequest = "";
    private boolean takenOver;
    private long notRecordingSince;
    private long nextHeadlampTry, nextLegacyTry;
    private boolean legacyWaitLogged;
    private boolean cableInThisHold;

    // the power-off
    private long powerOffAt;
    private boolean powerOffNotTaken;
    private String powerOffWhyNot = "";
    private int powerOffs;

    public KeepAwake(Host host, Saved saved) {
        this.host = host;
        this.saved = saved == null ? new Saved() : saved;
        this.startedElapsed = host.elapsed();
        if (this.saved.hold) {
            takenOver = true;
            host.log("keep awake: AutoCam held the car awake before this start (since " + age(heldMs()) + "): checking whether it still should; if so, one request at once");
        }
        if (this.saved.headlampOwed > 0) host.log("keep awake: the headlamp switch is still to be put back to " + this.saved.headlampOwed);
        if (this.saved.legacyParkingComfort) {
            host.log("keep awake: an older AutoCam held the car's Parking Comfort: set to 0 once, when it reads 1 and the car's Camping mode is known not to run");
        }
    }

    // ------------------------------------------------------------------ from the car

    public void onInt(int prop, int value) {
        if (prop == PROP_PARKING_COMFORT) {
            if (pc != value) host.log("car: Parking Comfort = " + value);
            pc = value;
        } else if (prop == PROP_HEADLAMP) {
            if (headlamp != value) host.log("car: headlamp switch = " + value);
            headlamp = value;
            if (value != 0 && saved.headlampOwed >= 0) {
                host.log("keep awake: the headlamp switch reads " + value + " now: nothing left to put back");
                saved.headlampOwed = -1;
                host.save(saved);
            }
        }
    }

    /** NOTIFY_INFO: {notifyID, notifyStatus, ...}; status 1 = the popup is shown. */
    public void onNotify(int id, int shown) {
        if ((id != POP_LEAVING && id != POP_LEAVING_2) || shown != 1) return;
        long now = host.now();
        if (warningAt != 0 && now - warningAt < 5_000) return;     // the car sends both popups at once
        warningAt = now;
        host.log("car: its \"leaving convenience\" warning (popup " + id + ")" + (saved.hold ? ": the car goes to usage mode 1 within a minute, AutoCam asks again then" : ""));
    }

    public void onBattery(float pct) { battery = pct; }

    /** The link to the vehicle service went: what it said is no longer known. */
    public void onDisconnected() {
        pc = -1;
        headlamp = -1;
    }

    // ------------------------------------------------------------------ the rules

    /** Called on every change and every few seconds. */
    public void evaluate(Inputs in) {
        long now = host.now();
        long el = host.elapsed();
        if (in.gearKnown && !in.inPark) {
            latched = false;
            if (!saved.hold && !released.isEmpty()) { released = ""; releasedAt = 0; }
        }
        if (in.recording || !in.wanted) notRecordingSince = 0;
        else if (notRecordingSince == 0) notRecordingSince = el;
        if (saved.hold && in.plugNow == YES) cableInThisHold = true;
        int was = usage;
        usage = in.usage;
        if (was != usage) onUsage(was, now);

        legacy(in, now);
        headlampBack(in, now);

        if (saved.hold) {
            String why = releaseReason(in, el);
            if (takenOver) {
                boolean certain = why != null && (why.startsWith("not wanted: switched off") || why.startsWith("time cap"));
                if (!certain && (!in.connected || Float.isNaN(battery) || !in.gearKnown)) return;
                takenOver = false;
                if (why == null) {
                    host.log("keep awake: still wanted after the restart: kept");
                    requestDue = true;
                }
            }
            if (why != null) {
                if (latches(why)) latched = true;
                release(why, in, now);
                return;
            }
            hold(in, now);
            return;
        }
        powerOffTaken(now);

        // arm?
        if (!in.optionOn || !in.wanted || !in.inPark || !in.connected || latched || !in.recording) return;
        if (Float.isNaN(battery)) return;
        if (battery < in.floorPct) {
            latched = true;
            released = "battery floor";
            releasedAt = now;
            host.log(String.format(Locale.ROOT, "keep awake: not armed, battery %.1f %% is under the floor %d %%", battery, in.floorPct));
            return;
        }
        startHold(in, now, el);
    }

    private void onUsage(int was, long now) {
        if (saved.hold && (was == CarWatch.UM_ACTIVE || was == CarWatch.UM_DRIVING) && asksIn(usage)) {
            // switched off again without leaving P: the headlamp switch may be back on Auto; ask (and set it to 0) at once
            offAgain = true;
            requestDue = true;
        }
        if (usage == CarWatch.UM_CONVENIENCE) { awaiting = false; wasInTwo = true; }
        if (gaveUp && (usage == CarWatch.UM_CONVENIENCE || usage == CarWatch.UM_ACTIVE || usage == CarWatch.UM_DRIVING)) { gaveUp = false; tries = 0; }
        if (confirmBy != 0 && !afterLogged && usage != CarWatch.UM_UNKNOWN) {
            afterLogged = true;
            host.log("keep awake: after the request: usage mode " + usage + " " + Math.max(0, (now - saved.lastRequestAt) / 1000) + " s after it (before it " + umShort(usageBefore) + ")");
        }
    }

    /** The car is out of mode 2 and off: what a hold must not let stand. */
    private static boolean dropped(int um) { return um == CarWatch.UM_ABANDONED || um == CarWatch.UM_INACTIVE; }

    private static boolean asksIn(int um) {
        return um == CarWatch.UM_ABANDONED || um == CarWatch.UM_INACTIVE || um == CarWatch.UM_CONVENIENCE;
    }

    /** Why no request may be sent now, or null. */
    private String requestBlocker(Inputs in) {
        if (!in.connected) return "the car's vehicle service isn't reachable";
        if (!in.gearKnown || !in.inPark) return "the car is not in P";
        if (usage == CarWatch.UM_UNKNOWN) return "waiting for the car (usage mode not read yet)";
        if (usage == CarWatch.UM_DRIVING) return "the car is ready to drive (usage mode 13)";
        if (usage == CarWatch.UM_ACTIVE) return "the car is switched on (usage mode 11)";
        if (!asksIn(usage)) return "usage mode " + usage + " (not one AutoCam asks in)";
        if (Float.isNaN(battery)) return "waiting for the car (battery level not read yet)";
        if (headlamp < 0) return "waiting for the car (headlamp switch not read yet)";
        return null;
    }

    /** Why a hold must end now, or null. Judged with what is known: the gear only once it has come. */
    private String releaseReason(Inputs in, long el) {
        if (!in.optionOn) return "not wanted: switched off";
        if (!Float.isNaN(battery) && battery < in.floorPct) return "battery floor";
        if (capReached(in.capHours)) return "time cap";
        if (!in.gearKnown) return null;
        if (!in.inPark) return "not wanted: the car left P";
        if (!in.wanted && in.wantedKnown) return "not wanted: " + (in.notWantedWhy.isEmpty() ? "sentry does not record now" : in.notWantedWhy);
        if (notRecordingSince != 0 && host.elapsed() - notRecordingSince >= RECORDING_GRACE_MS && el - startedElapsed >= RECORDING_GRACE_MS) return "recording stopped";
        return null;
    }

    private void startHold(Inputs in, long now, long el) {
        saved.hold = true;
        saved.holdAt = now;
        saved.holdElapsed = el;
        saved.holdBoot = host.bootCount();
        host.save(saved);
        released = "";
        releasedAt = 0;
        powerOffAt = 0;
        powerOffNotTaken = false;
        powerOffWhyNot = "";
        cableInThisHold = in.plugNow == YES;
        tries = 0;
        requestDue = true;
        retryAt = 0;
        gaveUp = false;
        lastNoRequest = "";
        host.log(String.format(Locale.ROOT, "keep awake: ON, holding the car awake (sentry records in P; battery %.1f %%, floor %d %%, at most %d h; usage mode %s; asked again whenever the car drops to usage mode 1)",
                battery, in.floorPct, in.capHours, CarWatch.usageText(usage)));
        hold(in, now);
    }

    private void hold(Inputs in, long now) {
        String blocked = requestBlocker(in);
        if (blocked != null) {
            if (!blocked.equals(lastNoRequest)) { lastNoRequest = blocked; host.log("keep awake: holding, but no request now: " + blocked); }
            return;
        }
        lastNoRequest = "";
        String why = null;
        if (confirmBy != 0 && now >= confirmBy) {
            confirmBy = 0;
            awaiting = false;
            if (!afterLogged) {
                afterLogged = true;
                host.log("keep awake: after the request: usage mode " + umShort(usage) + " " + CONFIRM_MS / 1000 + " s after it (before it " + umShort(usageBefore) + ")");
            }
            if (usage == CarWatch.UM_CONVENIENCE) tries = 0;
        }
        if (requestDue) {
            tries = 0;
            why = offAgain ? "the car was switched off again (usage mode " + usage + ")"
                    : saved.lastRequestAt < saved.holdAt ? "the hold starts" : "AutoCam restarted during the hold";
        } else if (dropped(usage) && !awaiting && !gaveUp) {
            if (tries >= MAX_TRIES) {
                gaveUp = true;
                host.log("keep awake: the car did not stay in usage mode 2 after " + MAX_TRIES + " requests in a row: not asked again until it has been in mode 2 or switched on");
                return;
            }
            why = tries == 0 ? "the car left usage mode 2 during the hold"
                    : (wasInTwo ? "the car left usage mode 2 during the hold" : "again: the usage mode is not 2 after the request")
                            + " (try " + (tries + 1) + " of " + MAX_TRIES + ")";
        }
        if (why == null || (retryAt != 0 && now < retryAt)) return;
        request(in, why, now);
    }

    private void request(Inputs in, String why, long now) {
        // in mode 2 the low beams come on in the dark with the switch on Auto: the switch to 0 first, its value owed back
        if (headlamp > 0) {
            saved.headlampOwed = headlamp;
            host.save(saved);
            host.log("keep awake: headlamp switch " + headlamp + " -> 0 (in usage mode 2 the low beams come on in the dark on Auto); " + headlamp + " goes back when the car leaves P, is switched on, or leaves mode 2 after the hold");
            host.writeInt(PROP_HEADLAMP, 0);
        }
        String before = CarWatch.usageText(usage);
        if (!host.writeInt(PROP_REQUEST, REQUEST_VALUE)) {
            retryAt = now + RETRY_MS;
            host.log("keep awake: request (" + why + ") could not be handed to the vehicle service: again in " + RETRY_MS / 1000 + " s");
            return;
        }
        tries++;
        requestDue = false;
        offAgain = false;
        retryAt = 0;
        awaiting = dropped(usage);
        wasInTwo = usage == CarWatch.UM_CONVENIENCE;
        saved.lastRequestAt = now;
        host.save(saved);
        usageBefore = usage;
        afterLogged = false;
        confirmBy = now + CONFIRM_MS;
        host.log(String.format(Locale.ROOT, "keep awake: request: usage mode 2 asked (TRANSMIT_USAGE_MODE 0x2140764e = 2), %s; usage mode before: %s; battery %.1f %%",
                why, before, battery));
    }

    /** in == null: no power-off (the app is quitting). */
    private void release(String why, Inputs in, long now) {
        long held = heldMs();
        String not = in == null ? "AutoCam was quit" : powerOffBlocker(why, in);
        String seen = in == null ? "" : seen(in, now);
        saved.hold = false;
        host.save(saved);
        released = shortWhy(why);
        releasedAt = now;
        confirmBy = 0;
        requestDue = false;
        retryAt = 0;
        tries = 0;
        offAgain = false;
        gaveUp = false;
        powerOffAt = 0;
        powerOffNotTaken = false;
        host.log("keep awake: OFF (" + why + "), held " + age(held)
                + (Float.isNaN(battery) ? "" : String.format(Locale.ROOT, ", battery %.1f %%", battery))
                + (not == null ? "; switching the car off with its own power-off"
                        : "; no more requests: the car leaves usage mode 2 by itself, about 29 min after it entered it")
                + (saved.headlampOwed > 0 ? "; the headlamp switch goes back to " + saved.headlampOwed + " when the car leaves mode 2, is switched on or leaves P" : ""));
        if (not != null) {
            powerOffWhyNot = not;
            host.log("keep awake: not switched off: " + not + (seen.isEmpty() ? "" : "; seen: " + seen));
            return;
        }
        if (!host.writeInt(PROP_POWER_OFF, POWER_OFF_VALUE)) {
            powerOffWhyNot = "the power-off could not be handed to the vehicle service";
            host.log("keep awake: POWER-OFF NOT SENT: the power-off (BCM_FUNC_DISPLAY_ONOFF 0x21207170 = 1) could not be handed to the vehicle service; seen: " + seen);
            return;
        }
        powerOffAt = now;
        powerOffWhyNot = "";
        powerOffs++;
        host.log("keep awake: POWER-OFF: the car's own power-off written (BCM_FUNC_DISPLAY_ONOFF 0x21207170 = 1) to end AutoCam's hold (" + why
                + "); seen: " + seen + "; in the first test the car went from usage mode 2 to 1 within about 7 s and the head unit off about 4 min later");
    }

    /** Why the car must not be switched off at this release, or null when every condition holds. */
    private String powerOffBlocker(String why, Inputs in) {
        if (!saved.hold) return "AutoCam's hold was not active";
        if (why.startsWith("not wanted: the car left P")) return "the car left P";
        if (why.contains("unplugged")) return "unplugging means someone is at the car";
        if (why.startsWith("app quit")) return "AutoCam was quit";
        if (cableInThisHold && in.plugNow == NO) return "the cable was unplugged during the hold: someone is at the car";
        if (saved.lastRequestAt == 0 || saved.lastRequestAt < saved.holdAt) return "AutoCam did not ask for mode 2 in this hold";
        if (!in.connected) return "the car's vehicle service isn't reachable";
        if (in.charging == YES) return "the car is charging";
        if (in.charging != NO) return "can't tell whether the car is charging";
        if (!in.gearKnown || !in.inPark) return "the car is not in P";
        if (Float.isNaN(in.speed)) return "the car's speed isn't known";
        if (Math.abs(in.speed) > STANDSTILL_MS) return "the car is moving";
        if (usage == CarWatch.UM_UNKNOWN) return "the usage mode isn't known";
        if (usage != CarWatch.UM_CONVENIENCE) return "the car is in usage mode " + usage + ", not 2";
        if (in.lockSts == CarWatch.LOCK_UNKNOWN) return "can't tell whether the car is locked";
        if (in.lockSts != CarWatch.LOCKED) return "the car isn't locked";
        if (in.unlockedAt != 0 && in.unlockedAt >= saved.lastRequestAt) return "the car was unlocked since the last request";
        if (in.doors == UNKNOWN || in.doorsWatchedFrom == 0) return "the doors aren't known";
        if (in.doors == NO) return "a door is open" + (in.doorOpenWhat.isEmpty() ? "" : " (" + in.doorOpenWhat + ")");
        if (in.doorOpenedAt != 0 && in.doorOpenedAt >= saved.lastRequestAt) return "a door was opened since the last request";
        if (in.doorsWatchedFrom > saved.lastRequestAt) return "the doors were not watched since the last request (AutoCam or its link to the car restarted)";
        if (pc == 1) return "Parking Comfort reads 1 (the car's Camping mode would end with it)";
        CarkitWatch.Answer c = host.carkit();
        if (c == null) return "can't tell whether Carkit holds the car awake";
        if (c.holding == YES) return c.why;
        if (c.holding != NO) return "can't tell whether Carkit holds the car awake (" + c.why + ")";
        return null;
    }

    /** The conditions as seen, for the log. */
    private String seen(Inputs in, long now) {
        return "gear " + (!in.gearKnown ? "not known" : in.inPark ? "P" : "not P")
                + ", speed " + (Float.isNaN(in.speed) ? "not known" : String.format(Locale.ROOT, "%.1f m/s", in.speed))
                + ", usage mode " + CarWatch.usageText(usage)
                + ", LockSts " + CarWatch.lockText(in.lockSts)
                + (in.unlockedAt == 0 ? "" : ", last unlocked " + age(now - in.unlockedAt) + " ago")
                + ", doors " + (in.doors == YES ? "closed" : in.doors == NO ? "open" : "not known")
                + (in.doorOpenedAt == 0 ? ", no door seen open" : ", a door last seen open " + age(now - in.doorOpenedAt) + " ago")
                + ", last request " + (saved.lastRequestAt == 0 ? "none" : age(now - saved.lastRequestAt) + " ago")
                + ", charging " + (in.charging == YES ? "yes" : in.charging == NO ? "no" : "not known")
                + ", cable " + (in.plugNow == YES ? "in" : in.plugNow == NO ? "out" : "not known") + (cableInThisHold ? " (in during the hold)" : "")
                + ", Parking Comfort " + (pc < 0 ? "not known" : String.valueOf(pc));
    }

    /** After a power-off: the car should leave mode 2 within seconds; still 2 after POWER_OFF_CHECK_MS: it did not take. */
    private void powerOffTaken(long now) {
        if (powerOffAt == 0 || powerOffNotTaken || saved.hold) return;
        if (usage != CarWatch.UM_CONVENIENCE || now - powerOffAt < POWER_OFF_CHECK_MS) return;
        powerOffNotTaken = true;
        powerOffWhyNot = "the power-off did not take (usage mode still 2 " + POWER_OFF_CHECK_MS / 60_000 + " min later)";
        host.log("keep awake: the power-off did not take: the car still reads usage mode 2 " + POWER_OFF_CHECK_MS / 1000
                + " s after it; not written again: the car leaves mode 2 by itself about 29 min after it entered it");
    }

    /** Lets go now (the app is quitting): no more requests, no power-off. */
    public void releaseNow(String why) {
        if (!saved.hold) return;
        latched = true;
        release(why, null, host.now());
    }

    // ------------------------------------------------------------------ the headlamp switch, the old Parking Comfort

    /** Puts back a headlamp value AutoCam owes, when the danger of lit low beams is over or the driver is there. */
    private void headlampBack(Inputs in, long now) {
        if (saved.headlampOwed <= 0 || !in.connected || headlamp != 0 || now < nextHeadlampTry) return;
        String when = null;
        if (in.gearKnown && !in.inPark) when = "the car left P";
        else if (usage == CarWatch.UM_ACTIVE || usage == CarWatch.UM_DRIVING) when = "the car is switched on (usage mode " + usage + ")";
        else if (!saved.hold && (usage == CarWatch.UM_ABANDONED || usage == CarWatch.UM_INACTIVE)) {
            when = powerOffAt != 0 ? "the car left usage mode 2 after AutoCam's power-off" : "the car is in usage mode " + usage + " and AutoCam no longer holds it";
        }
        if (when == null) return;
        nextHeadlampTry = now + HEADLAMP_RETRY_MS;
        host.log("keep awake: putting the headlamp switch back to " + saved.headlampOwed + " (" + when + ")");
        host.writeInt(PROP_HEADLAMP, saved.headlampOwed);
    }

    /** AutoCam 1.0.0/1.0.1 held Parking Comfort at 1: 0 once, never while the car's Camping mode runs or can't be told. */
    private void legacy(Inputs in, long now) {
        if (!saved.legacyParkingComfort || !in.connected || pc < 0 || now < nextLegacyTry) return;
        if (pc == 0) {
            saved.legacyParkingComfort = false;
            host.save(saved);
            host.log("keep awake: Parking Comfort reads 0: nothing left from the older AutoCam's hold");
            return;
        }
        int camp = host.camping();
        if (camp == YES) {
            saved.legacyParkingComfort = false;
            host.save(saved);
            host.log("keep awake: Parking Comfort reads 1 and the car's Camping mode runs: left to it");
            return;
        }
        if (camp != NO) {
            nextLegacyTry = now + LEGACY_RETRY_MS;
            if (!legacyWaitLogged) {
                legacyWaitLogged = true;
                host.log("keep awake: Parking Comfort reads 1 (left by an older AutoCam?), but can't tell whether the car's Camping mode runs: not written; looking again every " + LEGACY_RETRY_MS / 1000 + " s");
            }
            return;
        }
        saved.legacyParkingComfort = false;
        host.save(saved);
        host.log("keep awake: Parking Comfort reads 1, left from an older AutoCam's hold: set to 0 once");
        host.writeInt(PROP_PARKING_COMFORT, 0);
    }

    // ------------------------------------------------------------------ time

    /** How long it has been held: elapsed time in the same boot, else the wall clock; -1 if neither can tell. */
    long heldMs() {
        if (sameBoot()) return host.elapsed() - saved.holdElapsed;
        long wall = host.now() - saved.holdAt;
        return wall >= 0 ? wall : -1;
    }

    private boolean sameBoot() {
        return saved.holdElapsed >= 0 && saved.holdBoot == host.bootCount() && host.elapsed() >= saved.holdElapsed;
    }

    /** The cap: by the monotonic time; the wall clock as a backstop (a forward jump only ends it early, the safe way). */
    boolean capReached(int capHours) {
        long cap = capHours * 3_600_000L;
        long held = heldMs();
        if (held < 0) return true;
        if (held >= cap) return true;
        return host.now() - saved.holdAt >= cap;
    }

    /** Whether a release for this reason ends keeping awake for the rest of this P. */
    private static boolean latches(String why) {
        return !why.startsWith("not wanted");
    }

    private static String shortWhy(String why) {
        if (why.startsWith("battery floor")) return "battery floor";
        if (why.startsWith("time cap")) return "time cap";
        if (why.startsWith("recording stopped")) return "recording stopped";
        if (why.startsWith("app quit")) return "app quit";
        if (why.startsWith("not wanted")) return "";
        return why;
    }

    private static String umShort(int um) { return um == CarWatch.UM_UNKNOWN ? "not known" : String.valueOf(um); }

    // ------------------------------------------------------------------ for the manager and the screens

    public boolean owned() { return saved.hold; }

    /** Something still to be done with the car (a hold, a headlamp value owed, the old Parking Comfort, a request to confirm). */
    public boolean needsCar() { return saved.hold || saved.headlampOwed > 0 || saved.legacyParkingComfort; }

    /** Whether evaluate() should be called every few seconds. */
    public boolean needsTicks() {
        return needsCar() || confirmBy != 0 || (powerOffAt != 0 && host.now() - powerOffAt < POWER_OFF_CHECK_MS + 10_000);
    }

    public boolean campingByDriver() { return !saved.hold && pc == 1; }

    public float battery() { return battery; }

    public int switchNow() { return pc; }

    public int headlampNow() { return headlamp; }

    public int headlampOwed() { return saved.headlampOwed; }

    public int usageNow() { return usage; }

    public long lastRequestAt() { return saved.lastRequestAt; }

    /** While holding: the car did not come (back) to usage mode 2 after MAX_TRIES requests. */
    public boolean gaveUp() { return saved.hold && gaveUp; }

    public long powerOffAt() { return powerOffAt; }

    public int powerOffs() { return powerOffs; }

    public String powerOffWhyNot() { return powerOffWhyNot; }

    /** While holding: why no request can be sent now ("" = none). */
    public String holdWaiting() { return saved.hold && !lastNoRequest.isEmpty() ? lastNoRequest : ""; }

    /** "car kept awake (2 h 10 min, 74 %)", "car switched off (battery floor)", "car released (battery floor)", or "". */
    public String statusWords() {
        if (saved.hold) {
            return "car kept awake (" + age(heldMs()) + (Float.isNaN(battery) ? "" : String.format(Locale.ROOT, ", %.0f %%", battery)) + ")";
        }
        if (campingByDriver()) return "car kept awake by Camping mode";
        if (!released.isEmpty()) {
            boolean off = powerOffAt != 0 && !powerOffNotTaken && releasedAt == powerOffAt;
            return (off ? "car switched off (" : "car released (") + released + ")";
        }
        return "";
    }

    /** 1.1.0: the same for the screens, in the words of a person; statusWords stays as it is for the log. */
    public String screenWords() {
        if (saved.hold) return "the car stays awake (" + age(heldMs()) + " so far)";
        if (campingByDriver()) return "Camping mode keeps the car awake";
        String why = "battery floor".equals(released) ? "the battery reached your limit"
                : "time cap".equals(released) ? "the time you allowed is over"
                : "recording stopped".equals(released) ? "recording had stopped" : "";
        if (why.isEmpty()) return "";
        boolean off = powerOffAt != 0 && !powerOffNotTaken && releasedAt == powerOffAt;
        return (off ? "the car was switched off: " : "the car is no longer kept awake: ") + why;
    }

    /** 1.1.0: why the car is not being asked at this moment, for the screens; "" = it is. */
    public String waitingWords() {
        String w = holdWaiting();
        if (w.isEmpty()) return "";
        if (usage == CarWatch.UM_DRIVING || usage == CarWatch.UM_ACTIVE) return "the car is switched on anyway";
        if (w.contains("isn't reachable")) return "AutoCam has no link to the car";
        return "waiting for the car";
    }

    public static int clampFloor(int p) { return Math.max(MIN_FLOOR_PCT, Math.min(MAX_FLOOR_PCT, p)); }

    public static int clampCap(int h) { return Math.max(MIN_CAP_H, Math.min(MAX_CAP_H, h)); }

    static String age(long ms) {
        if (ms < 0) return "unknown time";
        long m = ms / 60_000;
        return m < 60 ? m + " min" : (m / 60) + " h " + (m % 60) + " min";
    }
}
