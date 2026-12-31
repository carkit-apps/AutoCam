package com.kooo.evcam.drive;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import com.kooo.evcam.AppConfig;
import com.kooo.evcam.AppLog;
import com.kooo.evcam.MainActivity;

import java.util.concurrent.CopyOnWriteArrayList;

/**
 * EVCam Car: records while the car is out of P, and stops a set time after it goes to P, unless sentry mode is on.
 *
 * One per process. Started by CameraForegroundService (which the boot receiver and the keep-alive start), so it runs
 * without any screen of the app. Recording itself stays where upstream has it, in MainActivity: when there is no
 * MainActivity, or its cameras are closed, it is started hidden (see MainActivity.EXTRA_HIDDEN): fully transparent,
 * not touchable, and moved to the back as soon as recording runs.
 *
 * Rules:
 * - wanted = master switch on AND (driving OR sentry on); driving = gear is known and not P. If the car never sends a
 *   gear, driving = speed above 0.3 m/s, and the stop delay is at least 3 minutes (so a red light does not cut it).
 * - wanted goes on: start recording (unless already recording).
 * - wanted goes off: stop after the delay, if it is still off then. Shifting out of P meanwhile cancels the stop.
 * - The user's own record button wins until the next change: stopping by hand while driving is not undone, and
 *   starting by hand in P is not stopped.
 * - No vehicle data at all: nothing automatic happens; the last known state is kept when the link drops.
 *
 * car3, two options for leaving P. They began as tests against a brief black flicker of the car's own 360 view on
 * P->R; that flicker came from EVCam's window coming up over the 360 view, and since AutoCam 1.0.0 recording starts
 * from the background without any window, so neither is about the flicker any more.
 * - "Keep the cameras open in Park" (off by default): while the gear is known to be P, the cameras are opened ahead
 *   ("warm": open, no capture session, not recording), so leaving P only starts the file (about half a second
 *   sooner on the emulator). Closed after WARM_MAX_MS in P without a drive. At most MAX_WARM_ATTEMPTS per
 *   vehicle-service connection and per drive, never while the screen is off. If the cameras are lost while warm
 *   (another app took them, background camera access cut), they are let go, not fought for.
 * - "Start after leaving Park" (0 to 10 s, default 2): only a delay; the start waits that long, and going back to P
 *   meanwhile cancels it (nothing is recorded).
 *
 * car5, sentry options:
 * - "When parked": "Always" (as before) or "Only while charging": sentry records in P only while the charging cable
 *   is in (the car's plug state, PROP_PLUG_STATE; the charge state if the plug state never comes). Plugging in while
 *   parked starts it, unplugging stops it after the stop delay. Plug state not known: not charging.
 * - "Also at home" (off by default): off, sentry does not record in P at home, where the car stands charging for hours
 *   and would overwrite the day's driving in the loop. EVCam decides "at home" itself (HomeRules / HomeWatcher: the
 *   home Wi-Fi with a password, or one GPS position within the radius of the home place), without asking another app.
 * - The home verdict is made at the first moment it matters in a P (sentry on, "Also at home" off, and recording in P
 *   wanted by "When parked": the shift to P, plugging in, switching sentry on), and kept until the car leaves P, so
 *   the car switching Wi-Fi off later in P changes nothing. Within the P it may only turn into "at home" (the home
 *   Wi-Fi joins a little after parking), never the other way round. "Not known" counts as not at home: sentry records.
 * - Location is read only then, and only if the home Wi-Fi did not already decide it: one position (the last known one
 *   if taken at most 10 s before the shift to P or later and within 100 m, else one GPS request of at most 30 s,
 *   removed at once). A second read in the
 *   same P only if the first found nothing and a sentry recording has since started (EVCam may read the location in
 *   the background only while its foreground service was started from a visible moment, as at a recording start).
 *   Learning: in a P decided "at home" by the home Wi-Fi, one more position, only if there is no home place yet or the
 *   learnt one is over 7 days old. Nothing else reads the location, except the "Set home here" button.
 * - Only for a gear known to be P; with the speed fallback sentry records as before.
 *
 * car6, "Keep the car awake while parked" (under sentry, on by default): while sentry records in P (home verdict
 * settled), the head unit and the cameras are kept powered after the driver leaves. AutoCam 1.0.2: by asking for the
 * car's usage mode 2, again each time the car leaves it (Parking Comfort is no longer used), with the headlamp switch off meanwhile, and
 * at the end of the hold the car's own power-off when it is safe. The rules are in KeepAwake; this class feeds it the
 * car's values (the usage mode, the lock and the doors through CarWatch) and the conditions, and writes through
 * DriveSignalSource.setInt, which writes nothing but the request, the headlamp switch, the power-off and Parking
 * Comfort = 0. Switching the master off lets go of it first.
 */
public final class DriveRecordingManager implements DriveSignalSource.Listener, HomeWatcher.Listener {
    private static final String TAG = "DriveRecording";

    private static final float MOVING_SPEED_MS = 0.3f;              // about 1 km/h
    private static final long SPEED_FALLBACK_MIN_DELAY_MS = 180_000;
    private static final long GEAR_WAIT_BEFORE_SPEED_MS = 20_000;    // how long to wait for a gear before trusting speed
    private static final long CHECK_INTERVAL_MS = 10_000;
    private static final long MIN_HIDDEN_LAUNCH_INTERVAL_MS = 30_000;
    private static final int MAX_WARM_ATTEMPTS = 3;
    private static final long REAL_RECORDING_WINDOW_MS = 15_000;
    /** AutoCam: hidden starts of the app to (re)start a recording, per P or drive. */
    private static final int MAX_HIDDEN_RESTARTS = 3;
    /** AutoCam: hidden starts that only create the app's screen in P (cameras closed), per process. */
    private static final int MAX_HOST_STARTS = 3;
    private static final long HOST_START_INTERVAL_MS = 60_000;
    public static final String AVM_PACKAGE = "com.geely.avm_app";

    public interface StateListener {
        void onDriveStateChanged();
    }

    private static DriveRecordingManager instance;

    public static synchronized DriveRecordingManager get(Context context) {
        if (instance == null) instance = new DriveRecordingManager(context.getApplicationContext());
        return instance;
    }

    /** For places that must not create it (UI refresh); may be null. */
    public static synchronized DriveRecordingManager peek() {
        return instance;
    }

    private final Context context;
    private final AppConfig config;
    private final boolean ex5;             // AutoCam 1.2.3: another car is only listened to, never written to (ThisCar)
    private final Handler main = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArrayList<StateListener> listeners = new CopyOnWriteArrayList<>();
    private DriveSignalSource source;

    // what the car says (main thread)
    private boolean connected;
    private int currentGear = -1;          // CURRENT_GEAR, -1 = never seen
    private int selectedGear = -1;         // GEAR_SELECTION, -1 = never seen
    private float speed = Float.NaN;
    private long connectedSince;
    private long askedAgainOnConnection = -1;   // AutoCam 1.0.1: connectedSince of the connection the extra read was asked on

    // what we decided (main thread)
    private boolean wanted;
    private boolean userOverride;          // the user's button decided since the last change
    private boolean autoStarted;           // the running (or starting) recording was started by this class
    private long stopAt;                   // 0 = no stop pending, else uptime ms
    private long lastHiddenLaunch;
    private int hiddenRestarts;            // AutoCam: hidden starts to record in this P / drive
    private int screenlessTries;           // AutoCam 1.5.0: starts without a screen in this P / drive
    private int hostStarts;                // AutoCam: hidden host starts in this process
    private long lastHostStart;
    private String launchRefusedWhy = "";
    private String lastAction = "";

    // car3 (main thread)
    private long startAt;                  // 0 = no delayed start pending, else uptime ms
    private long wantedSince;              // uptime when recording became wanted by the gear/speed, for the timing log
    private int startDelayUsedS;           // the start delay that applied to it
    private boolean timingPending;         // log the time to the running recorder once
    private int warmAttempts;              // hidden warm starts since the last connection / drive
    private boolean warmGaveUpLogged;
    private boolean warmHeld;              // the cameras are (or are being) kept open by this class in P
    private long warmSince;                // AutoCam: uptime when the warm cameras were up
    private boolean warmExpired;           // AutoCam: closed after WARM_MAX_MS in this P, not opened again until a drive
    private static final long WARM_MAX_MS = 5 * 60_000;

    // car5: sentry when parked / at home (main thread)
    private static final int NO_VERDICT = -1;
    private static final int MAX_LOCATION_READS_PER_PARK = 1;      // AutoCam: one position per P at most (the verdict, or learning on the home Wi-Fi)
    private static final long LEARN_AGAIN_MS = 7L * 24 * 3600_000;
    private static final long FIX_TIMEOUT_MS = 30_000;
    private HomeWatcher home;
    private int parkHome = NO_VERDICT;     // HomeRules.HOME / AWAY / UNKNOWN once decided in this P, NO_VERDICT before
    private String parkHomeText = "";
    private long parkSinceWall;            // wall clock when this P began (0 = not in P)
    private int parkGen;                   // counts the P periods, so a late GPS answer from an earlier P is dropped
    private boolean homeChecking;          // a position is being read for the verdict
    private boolean retriedAfterRecording;
    private int locationReads;             // in this P
    private boolean redecideHome;          // the home settings changed: decide again in this P
    private int plugState = -1, chargeState = -1;

    // car6: keep the car awake while parked
    private final KeepAwake keepAwake;
    private final CarWatch carWatch = new CarWatch();   // AutoCam 1.0.2: usage mode, lock, doors
    private boolean stoppingAfterRelease;  // the master switch went off while AutoCam held the car (or owes the headlamp)
    private int lastLockLogged = CarWatch.LOCK_UNKNOWN, lastUsageLogged = CarWatch.UM_UNKNOWN, lastDoorsLogged = CarWatch.UNKNOWN;
    private static final long KEEP_AWAKE_TICK_MS = 5_000;
    private final Runnable keepAwakeTick = new Runnable() {
        @Override
        public void run() {
            evaluateKeepAwake();
        }
    };

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            evaluate("check");
            askOnceIfParkingComfortUnknown();
            main.postDelayed(this, CHECK_INTERVAL_MS);
        }
    };

    private DriveRecordingManager(Context context) {
        this.context = context;
        this.config = new AppConfig(context);
        this.ex5 = ThisCar.isEx5(context);
        this.keepAwake = new KeepAwake(new KeepAwake.Host() {
            @Override public long now() { return System.currentTimeMillis(); }
            @Override public long elapsed() { return SystemClock.elapsedRealtime(); }
            @Override public int bootCount() {
                try {
                    return android.provider.Settings.Global.getInt(context.getContentResolver(), android.provider.Settings.Global.BOOT_COUNT, -1);
                } catch (Exception e) {
                    return -1;
                }
            }
            @Override public boolean writeInt(int prop, int value) {
                if (!ex5) return false;
                DriveSignalSource s = source;
                boolean ok = s != null && connected && s.setInt(prop, value);
                if (ok) main.postDelayed(() -> { DriveSignalSource s2 = source; if (s2 != null) s2.requestAll(); }, 1_000);
                return ok;
            }
            @Override public int camping() { return campingNow(); }
            @Override public CarkitWatch.Answer carkit() { return carkitNow(); }
            @Override public void log(String line) { AppLog.d(TAG, line); }
            @Override public void save(KeepAwake.Saved saved) { config.saveKeepAwake(saved); }
        }, config.getKeepAwakeSaved());
    }

    // ==================== life ====================

    private boolean screenWatched;

    /**
     * AutoCam (#1): the app's screen is created hidden in P only while the screen is on; when it comes on (the car
     * wakes), that is checked at once instead of at the next 10 s check, so it is done before the driver shifts to R.
     */
    private void watchScreenOn() {
        if (screenWatched) return;
        screenWatched = true;
        android.content.IntentFilter screenActions = new android.content.IntentFilter(Intent.ACTION_SCREEN_ON);
        if (!ex5) screenActions.addAction(Intent.ACTION_SCREEN_OFF);     // AutoCam 1.2.3: recordsWithScreen()
        try {
            androidx.core.content.ContextCompat.registerReceiver(context, new android.content.BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent i) {
                    main.post(() -> evaluate(Intent.ACTION_SCREEN_OFF.equals(i.getAction()) ? "screen off" : "screen on"));
                }
            }, screenActions, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED);
        } catch (Exception e) {
            AppLog.w(TAG, "screen-on watch failed: " + e.getMessage());
        }
    }

    /** Starts or stops listening to the car according to the master switch. Safe to call often. */
    public void ensureRunning() {
        main.post(() -> {
            boolean drive = config.isDriveRecordingEnabled();
            if (drive || othersNeedCar()) {
                if (!drive && wanted) {      // switched off: a recording goes on until it is stopped by hand, as ever
                    stopAt = 0;
                    wanted = false;
                    notifyListeners();
                }
                stoppingAfterRelease = false;
                if (source == null) {
                    source = new DriveSignalSource(this, config.getCustomKeySpeedPropId(), ex5);
                }
                source.setSpeedPropId(config.getCustomKeySpeedPropId());
                if (!source.isRunning()) {
                    AppLog.d(TAG, "listening to the vehicle service");
                    source.start();
                    main.removeCallbacks(tick);
                    main.postDelayed(tick, CHECK_INTERVAL_MS);
                }
                watchScreenOn();
            } else if (ex5 && keepAwake.needsCar() && (source == null || !source.isRunning())) {
                // AutoCam: the master switch is off but a hold from before (another process, an update), a headlamp
                // value owed or an older AutoCam's Parking Comfort is still saved: listen to the car only to finish
                // that, then stop (evaluateKeepAwake calls back here)
                stoppingAfterRelease = true;
                if (source == null) source = new DriveSignalSource(this, config.getCustomKeySpeedPropId(), ex5);
                AppLog.d(TAG, "master switch off, but the keep-awake has something left to do with the car: connecting only for that");
                source.start();
                main.removeCallbacks(tick);
                main.postDelayed(tick, CHECK_INTERVAL_MS);
            } else if (ex5 && source != null && source.isRunning() && keepAwake.needsCar()) {
                // car6: let go of the car first (and put the headlamp switch back), then stop listening
                if (!stoppingAfterRelease) AppLog.d(TAG, "master switch off: letting go of the car before no longer listening");
                stoppingAfterRelease = true;
            } else if (source != null && source.isRunning()) {
                stoppingAfterRelease = false;
                AppLog.d(TAG, "master switch off: no longer listening");
                source.stop();
                main.removeCallbacks(tick);
                connected = false;
                stopAt = 0;
                wanted = false;
                notifyListeners();
            }
            // AutoCam 1.5.0: the car's own view when indicating is still off, by AutoCam: SideCameras switches it on again, or keeps it off
            if (ex5 && new com.kooo.evcam.side.SideSettings(context).carViewOwed()) com.kooo.evcam.side.SideCameras.get(context);
            evaluate("settings");
        });
    }

    /** Settings changed (master switch, sentry, delay, home). */
    public void onSettingsChanged() {
        main.post(() -> redecideHome = true);
        ensureRunning();
    }

    // ==================== car5: sentry when parked, at home ====================

    /** The home watcher (for the settings screen too: "Set home here", the live line). Created if needed. */
    public HomeWatcher homeWatcher() {
        if (home == null) home = new HomeWatcher(context, config, this);
        return home;
    }

    @Override
    public void onHomeInputsChanged(String what) {
        main.post(() -> {
            if ("Wi-Fi".equals(what)) {
                if (parkHome != NO_VERDICT && parkHome != HomeRules.HOME && isParkKnown() && homeWatcher().wifiIsHome()) {
                    parkHome = HomeRules.HOME;
                    parkHomeText = HomeRules.decide(homeWatcher().config(), homeWatcher().wifiNow(), null, 0).text;
                    homeWatcher().watchWifi(false);
                    AppLog.d(TAG, "still in P, the home Wi-Fi joined: at home" + sentryEffect());
                    lastAction = "in P: at home";
                }
            } else {
                redecideHome = true;
            }
            evaluate("home: " + what);
        });
    }

    @Override
    public void onCharge(int prop, int value) {
        main.post(() -> {
            boolean was = isPluggedIn();
            if (prop == DriveSignalSource.PROP_PLUG_STATE) {
                if (value != plugState) AppLog.d(TAG, "car: plug state " + value + " (" + plugText(value) + ")");
                plugState = value;
            } else {
                if (value != chargeState) AppLog.d(TAG, "car: charge state " + value);
                chargeState = value;
            }
            if (was != isPluggedIn()) {
                AppLog.d(TAG, isPluggedIn() ? "charging cable in" : "charging cable out");
                notifyListeners();
                evaluate("charging");
            }
        });
    }

    private static String plugText(int v) {
        if (v == DriveSignalSource.PLUG_NOT_CONNECTED) return "not connected";
        if (v == DriveSignalSource.PLUG_CONNECTED) return "connected";
        if (v == 0) return "none";
        return "taken as connected";
    }

    /** The charging cable is in (plug state; the charge state only if the plug state never came). Not known: no. */
    public boolean isPluggedIn() {
        if (plugState >= 0) return plugState != DriveSignalSource.PLUG_NOT_CONNECTED && plugState != 0;
        return chargeState >= 2;
    }

    private boolean chargeKnown() { return plugState >= 0 || chargeState >= 0; }

    /** "When parked" lets sentry record now: "Always", or "Only while charging" with the cable in. */
    private boolean parkedConditionMet() {
        return !config.isSentryOnlyWhileCharging() || isPluggedIn();
    }

    /** Whether the home verdict is needed now: sentry would record in P, and "Also at home" is off. */
    private boolean homeMatters() {
        return config.isDriveRecordingEnabled() && config.isSentryModeEnabled() && !config.isSentryAlsoAtHome() && parkedConditionMet();
    }

    /** In P at home with "Also at home" off: sentry does not record. */
    public boolean isPausedAtHome() {
        return parkHome == HomeRules.HOME && !config.isSentryAlsoAtHome();
    }

    /** Sentry records now (in P): on, "When parked" met, and not at home (unless "Also at home"). */
    public boolean isSentryActive() {
        return config.isSentryModeEnabled() && parkedConditionMet() && !isPausedAtHome();
    }

    private String sentryEffect() {
        if (!config.isSentryModeEnabled()) return " (sentry is off)";
        return isSentryActive() ? ": sentry records" : ": sentry does not record";
    }

    /** At the start and end of a P, and whenever the verdict is needed for the first time in a P. */
    private void updateHomeVerdict() {
        boolean inP = isParkKnown();
        if (!inP) {
            if (parkSinceWall != 0) {
                if (parkHome != NO_VERDICT) AppLog.d(TAG, "left P: the home verdict (" + verdictWord(parkHome) + ") no longer applies");
                parkSinceWall = 0;
                parkHome = NO_VERDICT;
                parkHomeText = "";
                homeChecking = false;
                retriedAfterRecording = false;
                locationReads = 0;
                if (home != null) { home.cancelFix(); home.watchWifi(false); }
            }
            redecideHome = false;
            return;
        }
        if (parkSinceWall == 0) {
            parkSinceWall = System.currentTimeMillis();
            parkGen++;
        }
        if (!homeMatters()) {
            if (home != null) home.watchWifi(false);
            return;
        }
        if (parkHome == NO_VERDICT || (redecideHome && !homeChecking)) {
            decideHome(parkHome == NO_VERDICT ? "in P" : "in P, home settings changed");
        } else if (parkHome != HomeRules.HOME) {
            homeWatcher().watchWifi(true);
        }
        redecideHome = false;
    }

    private void decideHome(String why) {
        HomeWatcher w = homeWatcher();
        redecideHome = false;
        w.refreshWifi();
        HomeRules.Config c = w.config();
        HomeRules.Verdict byWifi = HomeRules.decide(c, w.wifiNow(), null, 0);
        if (byWifi.home()) {
            setVerdict(HomeRules.HOME, byWifi.text, why + ": at home by the home Wi-Fi, no location read");
            w.watchWifi(false);
            maybeLearn(c);
            return;
        }
        if (!c.placeSet() || locationReads >= MAX_LOCATION_READS_PER_PARK) {
            setVerdict(byWifi.value, byWifi.text, why + ": " + verdictWord(byWifi.value) + (c.placeSet() ? " (no more location reads in this P)" : ""));
            w.watchWifi(true);
            return;
        }
        // the Wi-Fi did not decide: one position
        locationReads++;
        homeChecking = true;
        setVerdict(HomeRules.UNKNOWN, byWifi.text + "; place: reading one position", why + ": not on the home Wi-Fi, reading one position");
        w.watchWifi(true);
        final int gen = parkGen;
        w.takeFix(HomeRules.PARK_ACCURACY_M, parkSinceWall - HomeRules.PARK_FIX_SLACK_MS, FIX_TIMEOUT_MS, why + ", sentry on", (f, how) -> main.post(() -> {
            if (gen != parkGen || parkSinceWall == 0) return;      // that P is over
            homeChecking = false;
            if (parkHome == HomeRules.HOME) return;                 // the Wi-Fi joined meanwhile
            HomeRules.Verdict v = HomeRules.decide(w.config(), w.wifiNow(), f, parkSinceWall - HomeRules.PARK_FIX_SLACK_MS);
            setVerdict(v.value, v.text + (f == null ? " (" + how + ")" : ""), "in P: " + v.word());
            if (v.home()) w.watchWifi(false);
            evaluate("home position");
        }));
    }

    /** On the home Wi-Fi in P: one position to learn the place, only if none is set or the learnt one is old. */
    private void maybeLearn(HomeRules.Config c) {
        if (HomeRules.BY_BUTTON.equals(c.by) && c.placeSet()) return;
        if (c.placeSet() && System.currentTimeMillis() - config.getHomePlaceLearntAt() < LEARN_AGAIN_MS) return;
        if (locationReads >= MAX_LOCATION_READS_PER_PARK) return;
        locationReads++;
        final int gen = parkGen;
        homeWatcher().takeFix(HomeRules.LEARN_ACCURACY_M, parkSinceWall - HomeRules.PARK_FIX_SLACK_MS, FIX_TIMEOUT_MS, "learning the home place on the home Wi-Fi", (f, how) -> main.post(() -> {
            if (gen != parkGen || f == null) return;
            homeWatcher().refreshWifi();
            homeWatcher().learnFrom(f);
        }));
    }

    private void setVerdict(int value, String text, String log) {
        parkHome = value;
        parkHomeText = text;
        AppLog.d(TAG, log + sentryEffect());   // AutoCam: never the Wi-Fi name or a distance in the log
        lastAction = "in P: " + verdictWord(value);
    }

    /** A sentry recording started in P: if the first read found nothing, one more now (the app was just visible). */
    private void maybeRetryHomeAfterRecordingStart() {
        // AutoCam: no second position in the same P (location only when strictly necessary: one read per P)
    }

    private static String verdictWord(int v) {
        return v == HomeRules.HOME ? "at home" : v == HomeRules.AWAY ? "not at home" : v == HomeRules.UNKNOWN ? "home not known" : "not decided";
    }

    public void addListener(StateListener l) { listeners.addIfAbsent(l); }

    public void removeListener(StateListener l) { listeners.remove(l); }

    // ==================== from the car (any thread) ====================

    @Override
    public void onConnection(boolean isConnected) {
        main.post(() -> {
            if (connected == isConnected) return;
            connected = isConnected;
            if (isConnected) {
                connectedSince = SystemClock.uptimeMillis();
                wheelKey.onLink(connectedSince);
                // AutoCam: warmAttempts is not reset here: a link that drops and comes back must not buy new attempts
            }
            AppLog.d(TAG, "vehicle service " + (isConnected ? "connected" : "not connected"));
            if (!isConnected) {
                carWatch.onDisconnected();      // AutoCam 1.0.2: usage mode, lock and doors not known until read again
                keepAwake.onDisconnected();
                com.kooo.evcam.side.SideCameras.get(context).onLinkLost();
            }
            notifyListeners();
            evaluate("link");
        });
    }

    @Override
    public void onGear(int prop, int gear) {
        main.post(() -> {
            if (gear == DriveSignalSource.GEAR_UNKNOWN) return;
            boolean changed;
            if (prop == DriveSignalSource.PROP_CURRENT_GEAR) {
                changed = currentGear != gear;
                currentGear = gear;
            } else {
                changed = selectedGear != gear;
                selectedGear = gear;
            }
            if (changed) {
                AppLog.d(TAG, (prop == DriveSignalSource.PROP_CURRENT_GEAR ? "CURRENT_GEAR" : "GEAR_SELECTION") + " = " + gear + " (" + gearName(gear) + ")");
                notifyListeners();
                evaluate("gear");
            }
        });
    }

    @Override
    public void onKeepAwakeInt(int prop, int value) {
        main.post(() -> {
            int was = prop == KeepAwake.PROP_PARKING_COMFORT ? keepAwake.switchNow() : keepAwake.headlampNow();
            keepAwake.onInt(prop, value);
            if (was != value) {
                evaluateKeepAwake();
                notifyListeners();
            }
        });
    }

    @Override
    public void onMcuLog(String text) {
        main.post(() -> {
            if (!carWatch.feedMcu(text, System.currentTimeMillis())) return;
            if (carWatch.usage() != lastUsageLogged) {
                lastUsageLogged = carWatch.usage();
                AppLog.d(TAG, "car: usage mode " + CarWatch.usageText(carWatch.usage()) + " (MCU log)");
            }
            if (carWatch.lockSts() != lastLockLogged) {
                lastLockLogged = carWatch.lockSts();
                AppLog.d(TAG, "car: LockSts " + CarWatch.lockText(carWatch.lockSts()) + " (MCU log)");
            }
            evaluateKeepAwake();
            notifyListeners();
        });
    }

    @Override
    public void onCarInts(int prop, int[] values) {
        final long arrived = SystemClock.uptimeMillis();
        main.post(() -> {
            long now = System.currentTimeMillis();
            if (prop == DriveSignalSource.PROP_TURN_SIGNAL) {
                com.kooo.evcam.side.SideCameras.get(context).onTurn(values[0]);
                return;
            }
            if (prop == DriveSignalSource.PROP_CUSTOM_KEY) {
                onCustomKey(values[0], arrived);
                return;
            }
            if (prop == KeepAwake.PROP_NOTIFY_INFO) {
                if (values.length >= 2) keepAwake.onNotify(values[0], values[1]);
            } else if (prop == CarWatch.PROP_CAR_STATE) {
                carWatch.onCarState(values, now);
                com.kooo.evcam.side.SideCameras.get(context).onDoors(carWatch.leftDoorOpen(), carWatch.rightDoorOpen());
            } else if (prop == CarWatch.PROP_TRUNK_STATUS) {
                carWatch.onTrunk(values[0], now);
            }
            if (carWatch.doors() != lastDoorsLogged) {
                lastDoorsLogged = carWatch.doors();
                AppLog.d(TAG, "car: doors " + doorsText());
            }
            evaluateKeepAwake();
        });
    }

    private final LiveKeyRules.Presses wheelKey = new LiveKeyRules.Presses();       // the steering wheel's custom key

    /**
     * AutoCam 1.1.0: the steering wheel's custom key (setting "Open with the steering-wheel key", off by default). What
     * it does is decided in LiveKeyRules from what is really on the screen, never from a remembered flag.
     */
    private void onCustomKey(int value, long arrived) {
        if (!wheelKey.onValue(value, arrived) || !wheelKeyOn()) return;
        MainActivity a = MainActivity.getInstance();
        boolean onScreen = a != null && a.isLiveOnScreen();
        boolean view360 = ForegroundApp.isInFront(context, AVM_PACKAGE);
        int min = LiveKeyRules.toKmh(config.getCustomKeySpeedThreshold());
        LiveKeyRules.Action what = LiveKeyRules.onKey(onScreen, effectiveGear(), view360, speed * 3.6f, min);
        AppLog.d(TAG, String.format(java.util.Locale.ROOT, "steering-wheel key: %s (gear %s, %.0f km/h, from %d km/h, Live cameras %s, 360 view %s)",
                what, effectiveGear() > 0 ? gearName(effectiveGear()) : "not known", speed * 3.6f, min, onScreen ? "on the screen" : "not on the screen", view360 ? "in front" : "not in front"));
        if (what == LiveKeyRules.Action.OPEN) com.kooo.evcam.WakeUpHelper.openForUser(context);
        else if (what == LiveKeyRules.Action.CLOSE) a.closeByKey();
    }

    /** Something else than recording needs the car's values: the side cameras or the steering-wheel key. */
    private boolean othersNeedCar() {
        return com.kooo.evcam.side.SideSettings.isOn(config) || wheelKeyOn();
    }

    /** The key's number is the EX5's own: in another car it does nothing. */
    private boolean wheelKeyOn() { return ex5 && config.isCustomKeyWakeupEnabled(); }

    // ==================== AutoCam 1.2.3: a car that isn't an EX5 ====================

    public boolean isEx5() { return ex5; }

    /**
     * Not an EX5, and it tells neither its gear nor its speed: there is no vehicle service like the EX5's, or it has
     * said nothing useful for a while. Never true on an EX5, and not before that is certain.
     */
    public boolean isCarSilent() {
        if (ex5 || !"none".equals(drivingSource())) return false;
        if (connected) return SystemClock.uptimeMillis() - connectedSince >= GEAR_WAIT_BEFORE_SPEED_MS;
        return source != null && source.isMissing();
    }

    /**
     * "Record the whole time the screen is on" (off by default): EVCam's own "Auto-Start Recording", only offered where
     * the gear and the speed are not known. The screen going off ends it, after the usual "Stop after parking" time.
     */
    public boolean recordsWithScreen() {
        return isCarSilent() && config.isRecordWithScreenEnabled() && isScreenOn();
    }

    private String doorsText() {
        int d = carWatch.doors();
        return d == CarWatch.YES ? "all closed" : d == CarWatch.NO ? "open (" + carWatch.openWhat() + ")" : "not known";
    }

    @Override
    public void onBattery(float pct) {
        main.post(() -> {
            float was = keepAwake.battery();
            keepAwake.onBattery(pct);
            if (Float.isNaN(was) || Math.floor(was) != Math.floor(pct)) {
                if (keepAwake.owned()) AppLog.d(TAG, String.format(java.util.Locale.ROOT, "car: battery %.1f %%", pct));
                evaluateKeepAwake();
                notifyListeners();
            }
        });
    }

    @Override
    public void onSetStatus(int status) {
        if (status != 0) AppLog.w(TAG, "vehicle service: write answered with status " + status);
    }

    @Override
    public void onSpeed(float metresPerSecond) {
        main.post(() -> {
            boolean wasMoving = isMoving(speed);
            speed = metresPerSecond;
            if (wasMoving != isMoving(speed)) {
                notifyListeners();
                evaluate("speed");
            }
        });
    }

    // ==================== from the app (main thread) ====================

    /** The user pressed the record button (in the app or through the floating window broadcast). */
    public void onUserToggledRecording(boolean nowStarting) {
        main.post(() -> {
            if (!config.isDriveRecordingEnabled()) return;
            userOverride = true;
            autoStarted = false;
            if (nowStarting) stopAt = 0;
            if (startAt != 0) {
                startAt = 0;
                timingPending = false;
                AppLog.d(TAG, "start delay cancelled by the user's button");
            }
            AppLog.d(TAG, "user " + (nowStarting ? "started" : "stopped") + " recording: automatic start/stop paused until the next gear change");
            notifyListeners();
        });
    }

    /** car3: the warm open ended (hidden start or on screen). */
    public void onWarmResult(boolean ok, String why) {
        main.post(() -> {
            if (ok) {
                warmHeld = true;
                warmSince = SystemClock.uptimeMillis();
                lastAction = "cameras ready";
                AppLog.d(TAG, "cameras warm (open, not recording)");
            } else {
                warmHeld = false;
                lastAction = "warm open failed: " + why;
                AppLog.w(TAG, lastAction + " (attempt " + warmAttempts + " of " + MAX_WARM_ATTEMPTS + ")");
            }
            notifyListeners();
        });
    }

    /** car3: the warm cameras were lost (taken by another app, or camera access cut) and have been let go. */
    public void onWarmLost(String why) {
        main.post(() -> {
            warmHeld = false;
            lastAction = "warm cameras lost: " + why;
            AppLog.w(TAG, lastAction + ", let go (attempt " + warmAttempts + " of " + MAX_WARM_ATTEMPTS + " used)");
            notifyListeners();
        });
    }

    /** car3: the first data of a recording was written: logs the time from the gear change once. */
    public void onRecorderRunning() {
        main.post(() -> {
            maybeRetryHomeAfterRecordingStart();   // car5
            if (!timingPending) return;
            timingPending = false;
            long ms = SystemClock.uptimeMillis() - wantedSince;
            AppLog.d(TAG, "recorder running " + ms + " ms after leaving P (start delay " + startDelayUsedS + " s)");
            lastAction = "recording (" + ms + " ms after leaving P)";
            notifyListeners();
        });
    }

    /** The hidden start ended without a recording (cameras did not come up). */
    public void onAutoStartFailed(String why) {
        main.post(() -> {
            lastAction = "start failed: " + why;
            AppLog.w(TAG, lastAction);
            notifyListeners();
        });
    }

    // ==================== the decision ====================

    private int effectiveGear() {
        if (currentGear > 0) return currentGear;
        if (selectedGear > 0) return selectedGear;
        return -1;
    }

    /** "gear", "speed" or "none": where "driving" comes from right now. */
    public String drivingSource() {
        if (effectiveGear() > 0) return "gear";
        if (!Float.isNaN(speed) && connected && SystemClock.uptimeMillis() - connectedSince >= GEAR_WAIT_BEFORE_SPEED_MS) return "speed";
        if (!Float.isNaN(speed) && !connected) return "speed";
        return "none";
    }

    private static boolean isMoving(float s) {
        return !Float.isNaN(s) && Math.abs(s) > MOVING_SPEED_MS;
    }

    public boolean isDriving() {
        switch (drivingSource()) {
            case "gear": return effectiveGear() != DriveSignalSource.GEAR_PARK;
            case "speed": return isMoving(speed);
            default: return false;
        }
    }

    /** The gear is known (from the car, not the speed) and it is P. */
    private boolean isParkKnown() {
        return "gear".equals(drivingSource()) && effectiveGear() == DriveSignalSource.GEAR_PARK;
    }

    /**
     * car3: whether the cameras should stay open while not recording: the option on (master on too), and the gear
     * known to be P or a delayed start pending. The last known gear counts while the link to the vehicle service is
     * down for a moment, so a short drop does not close and reopen them (they are only opened while connected).
     */
    public boolean keepCamerasOpen() {
        return config.isDriveRecordingEnabled() && config.isDrivePreopenCamerasEnabled()
                && (isParkKnown() || startAt != 0);
    }

    private long stopDelayMs() {
        long ms = config.getDriveParkStopDelaySeconds() * 1000L;
        if ("speed".equals(drivingSource())) ms = Math.max(ms, SPEED_FALLBACK_MIN_DELAY_MS);
        return ms;
    }

    private void evaluate(String why) {
        boolean enabled = config.isDriveRecordingEnabled();
        updateHomeVerdict();
        boolean nowWanted = enabled && (isDriving() || isSentryActive() || recordsWithScreen())
                && ThisCar.cameras(context) > 0;      // AutoCam 1.2.3: no camera at all: nothing to start (always 4 on an EX5)
        boolean recording = isRecordingNow();
        long now = SystemClock.uptimeMillis();

        if (nowWanted != wanted) {
            AppLog.d(TAG, "recording " + (nowWanted ? "wanted" : "no longer wanted") + " (" + why + ": " + describe(false) + ")");
            wanted = nowWanted;
            userOverride = false;          // a new situation: automatic again
            if (nowWanted) {
                stopAt = 0;
                hiddenRestarts = 0;
                screenlessTries = 0;
                launchRefusedWhy = "";
                boolean byDriving = isDriving();
                if (byDriving) {
                    warmAttempts = 0;      // a drive: warm attempts may start again next time in P
                    warmGaveUpLogged = false;
                    warmExpired = false;
                }
                if (!recording) {
                    wantedSince = now;
                    timingPending = byDriving;
                    int delayS = byDriving ? config.getDriveStartDelaySeconds() : 0;
                    startDelayUsedS = delayS;
                    if (delayS > 0) {
                        startAt = now + delayS * 1000L;
                        lastAction = "start in " + delayS + " s";
                        AppLog.d(TAG, "leaving P: start in " + delayS + " s");
                    } else {
                        if (byDriving) AppLog.d(TAG, "leaving P: start now");
                        requestStart(true);
                    }
                }
            } else {
                if (startAt != 0) {
                    startAt = 0;
                    timingPending = false;
                    if (!recording) autoStarted = false;   // nothing was started: nothing to stop
                    lastAction = "start cancelled (back in P)";
                    AppLog.d(TAG, "back to P within the start delay: start cancelled");
                }
                MainActivity pending = MainActivity.getInstance();
                if (pending != null && pending.isDriveStartPendingNow() && !pending.isRecordingNow()) {
                    // AutoCam (#19): a start still waiting for the cameras ends now, and a hidden window with it
                    pending.driveCancelStart("no longer wanted (" + why + ")");
                    recording = false;
                    autoStarted = false;
                }
                if (ScreenlessRecorder.active() && !ScreenlessRecorder.recording()) {     // 1.5.0: the same for a start without a screen
                    ScreenlessRecorder.stop(false, "no longer wanted (" + why + ")");
                    recording = false;
                    autoStarted = false;
                }
                if (enabled && (recording || autoStarted)) {
                    scheduleStop(now);
                } else {
                    stopAt = 0;
                }
            }
            notifyListeners();
        }

        recording = isRecordingNow();      // a start just above may have begun: no second start below

        if (!nowWanted && startAt != 0) {
            // master switch off during the start delay
            startAt = 0;
            timingPending = false;
        }

        if (!enabled) {
            releaseWarm("master switch off");
            evaluateKeepAwake();
            return;
        }

        if (wanted) {
            stopAt = 0;
            if (startAt != 0) {
                if (now >= startAt) {
                    startAt = 0;
                    AppLog.d(TAG, "start delay over (" + startDelayUsedS + " s)");
                    if (!recording && !userOverride) requestStart(true);
                    notifyListeners();
                }
            } else if (!recording && !userOverride && now - lastHiddenLaunch >= MIN_HIDDEN_LAUNCH_INTERVAL_MS) {
                // started by us but stopped by something else (camera error, app killed): try again, now and then
                requestStart(false);
            }
        } else if (stopAt == 0 && recording && autoStarted && !userOverride) {
            // a start that was still on its way when the car went back to P
            scheduleStop(now);
            notifyListeners();
        } else if (stopAt != 0 && now >= stopAt) {
            stopAt = 0;
            if (!userOverride && recording) {
                AppLog.d(TAG, "stop delay over, gear still P: stopping recording");
                lastAction = "stopped after P";
                autoStarted = false;
                MainActivity a = MainActivity.getInstance();
                if (ScreenlessRecorder.active()) ScreenlessRecorder.stop(keepCamerasOpen(), "stop delay over");
                else if (a != null) a.driveStopRecording();
            }
            notifyListeners();
        }
        if (stopAt != 0 || startAt != 0) {
            // check again exactly when it is due
            long due = stopAt != 0 && startAt != 0 ? Math.min(stopAt, startAt) : Math.max(stopAt, startAt);
            main.removeCallbacks(dueCheck);
            main.postDelayed(dueCheck, Math.max(0, due - now));
        }

        // AutoCam (#1): the app's screen created hidden while in P, so leaving P never needs a window
        maybeHostStart(now);

        // car3: cameras open in P, ready to record
        if (keepCamerasOpen()) {
            maybeWarm(now, isRecordingNow());
        } else if (!wanted) {
            // not while driving: the recording uses them
            releaseWarm(config.isDrivePreopenCamerasEnabled() ? "not in P" : "option off");
        }
        evaluateKeepAwake();
    }

    /**
     * car6: the conditions for KeepAwake. "Wanted" = sentry records in P now, the home verdict settled (not while the
     * position is being read, so it is never armed at home for those seconds).
     */
    private void evaluateKeepAwake() {
        boolean enabled = config.isDriveRecordingEnabled();
        KeepAwake.Inputs in = new KeepAwake.Inputs();
        in.optionOn = ex5 && enabled && config.isSentryModeEnabled() && config.isKeepAwakeEnabled();
        in.gearKnown = "gear".equals(drivingSource());
        in.inPark = isParkKnown();
        boolean verdictPending = homeChecking || (homeMatters() && parkHome == NO_VERDICT);
        in.wanted = enabled && in.inPark && isSentryActive() && !verdictPending;
        in.wantedKnown = !verdictPending;   // AutoCam: a hold is not let go while home is still being told
        // AutoCam: "recording" for the keep-awake is what the recorders really write (frames in the last 15 s), not
        // a start that is pending or retrying
        in.recording = isRecordingNow() && RecorderPulse.writingWithin(REAL_RECORDING_WINDOW_MS);
        if (!in.wanted && config.isSentryModeEnabled()) {
            in.notWantedWhy = !parkedConditionMet() ? "unplugged (sentry only while charging)" : isPausedAtHome() ? "paused at home" : "";
        }
        in.connected = connected;
        in.floorPct = config.getKeepAwakeFloorPct();
        in.capHours = config.getKeepAwakeCapHours();
        // AutoCam 1.0.2: the car, for the requests and the power-off at the release
        in.usage = carWatch.usage();
        in.speed = speed;
        in.lockSts = carWatch.lockSts();
        in.unlockedAt = carWatch.unlockedAt();
        in.doors = carWatch.doors();
        in.doorOpenedAt = carWatch.doorOpenedAt();
        in.doorsWatchedFrom = carWatch.watchedFrom();
        in.doorOpenWhat = carWatch.openWhat();
        in.charging = chargeState >= 2 ? KeepAwake.YES
                : chargeState >= 0 || plugState == DriveSignalSource.PLUG_NOT_CONNECTED ? KeepAwake.NO : KeepAwake.UNKNOWN;
        in.plugNow = !chargeKnown() ? KeepAwake.UNKNOWN : isPluggedIn() ? KeepAwake.YES : KeepAwake.NO;
        boolean ownedBefore = keepAwake.owned();
        String wordsBefore = keepAwake.statusWords();
        keepAwake.evaluate(in);
        // AutoCam (#11): the CPU wake lock only while recording or while the car is kept awake
        com.kooo.evcam.WakeUpHelper.setPersistentWakeLockWanted(context, isRecordingNow() || keepAwake.owned());
        main.removeCallbacks(keepAwakeTick);
        if (keepAwake.needsTicks()) main.postDelayed(keepAwakeTick, KEEP_AWAKE_TICK_MS);   // the requests, the cap, the headlamp
        if (stoppingAfterRelease && !keepAwake.needsCar()) ensureRunning();
        if (ownedBefore != keepAwake.owned() || !wordsBefore.equals(keepAwake.statusWords())) notifyListeners();
    }

    /** car6: for the settings screen. */
    public KeepAwake keepAwake() { return keepAwake; }

    /**
     * AutoCam 1.0.1: Parking Comfort (set by the car's Camping mode, or by AutoCam's keep-awake) still not read 15 s
     * into a connection: one more "send all" (a read, nothing is written), once per connection. Without the value the
     * main screen cannot say "car kept awake by Camping mode".
     */
    private void askOnceIfParkingComfortUnknown() {
        if (!connected || keepAwake.switchNow() >= 0 || askedAgainOnConnection == connectedSince) return;
        if (SystemClock.uptimeMillis() - connectedSince < 15_000) return;
        askedAgainOnConnection = connectedSince;
        DriveSignalSource s = source;
        if (s == null) return;
        AppLog.d(TAG, "Parking Comfort not read yet: asking the vehicle service for all values once more");
        s.requestAll();
    }

    /**
     * AutoCam (#3): the app is quitting: the hold ends first (no more requests; never a power-off: someone is at the
     * screen), then {@code then} runs. AutoCam 1.0.2: nothing to read back (the car leaves usage mode 2 by itself about
     * 29 min after it entered it); a headlamp value still owed is put back at the app's next start.
     */
    public void releaseBeforeQuit(Runnable then) {
        main.post(() -> {
            if (keepAwake.owned()) {
                AppLog.d(TAG, "quit: ending the keep-awake hold first");
                keepAwake.releaseNow("app quit");
            }
            then.run();
        });
    }

    /**
     * AutoCam 1.0.2: whether the car's stock Camping mode runs, for the clean-up of an older AutoCam's Parking Comfort
     * only. From the usage events (AutoCam has usage access): a Camping screen of com.flyme.auto.scenedirector
     * (.activities.camping.*CampingActivity) seen since the head unit started and not destroyed since = YES; none seen
     * since the start = NO; without usage access, or if the events cannot be read = UNKNOWN (then nothing is written).
     */
    private int campingNow() {
        try {
            android.app.AppOpsManager ops = (android.app.AppOpsManager) context.getSystemService(Context.APP_OPS_SERVICE);
            if (ops == null || ops.checkOpNoThrow(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), context.getPackageName())
                    != android.app.AppOpsManager.MODE_ALLOWED) {
                return KeepAwake.UNKNOWN;
            }
            android.app.usage.UsageStatsManager usm = (android.app.usage.UsageStatsManager) context.getSystemService(Context.USAGE_STATS_SERVICE);
            if (usm == null) return KeepAwake.UNKNOWN;
            long now = System.currentTimeMillis();
            android.app.usage.UsageEvents events = usm.queryEvents(now - SystemClock.elapsedRealtime(), now + 1_000);
            if (events == null) return KeepAwake.UNKNOWN;
            android.app.usage.UsageEvents.Event e = new android.app.usage.UsageEvents.Event();
            int answer = KeepAwake.NO;
            while (events.hasNextEvent()) {
                events.getNextEvent(e);
                String cls = e.getClassName();
                if (!"com.flyme.auto.scenedirector".equals(e.getPackageName()) || cls == null || !cls.contains(".camping.") || !cls.endsWith("CampingActivity")) continue;
                int type = e.getEventType();
                if (type == 24 /* ACTIVITY_DESTROYED */) answer = KeepAwake.NO;
                else if (type == android.app.usage.UsageEvents.Event.ACTIVITY_RESUMED || type == android.app.usage.UsageEvents.Event.ACTIVITY_PAUSED
                        || type == android.app.usage.UsageEvents.Event.ACTIVITY_STOPPED) answer = KeepAwake.YES;
            }
            AppLog.d(TAG, "the car's Camping mode (usage events since the head unit started): " + (answer == KeepAwake.YES ? "runs" : "not running"));
            return answer;
        } catch (Exception ex) {
            AppLog.w(TAG, "Camping mode could not be told: " + ex.getMessage());
            return KeepAwake.UNKNOWN;
        }
    }

    /**
     * AutoCam 1.0.2: whether Carkit holds the car awake (CarkitWatch): read from Android's log once, only when every
     * other condition allows the power-off. Blocking, at most about 4 s.
     */
    private CarkitWatch.Answer carkitNow() {
        String pkg = config.getKeepAwakeTestCarkitPackage();
        try {
            context.getPackageManager().getPackageInfo(pkg, 0);
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return new CarkitWatch.Answer(KeepAwake.NO, "Carkit is not installed");
        }
        Process p = null;
        try {
            p = new ProcessBuilder("logcat", "-d", "-v", "brief", "-s", CarkitWatch.TAG + ":I").redirectErrorStream(true).start();
            final java.io.InputStream is = p.getInputStream();
            final java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            Thread reader = new Thread(() -> {
                byte[] buf = new byte[8192];
                int n;
                try { while ((n = is.read(buf)) > 0) { synchronized (out) { if (out.size() < 4_000_000) out.write(buf, 0, n); } } } catch (java.io.IOException ignored) { }
            }, "AutoCamCarkitLog");
            reader.start();
            if (!p.waitFor(4, java.util.concurrent.TimeUnit.SECONDS)) return new CarkitWatch.Answer(KeepAwake.UNKNOWN, "Android's log did not come within 4 s");
            reader.join(1_000);
            String text;
            synchronized (out) { text = out.toString("UTF-8"); }
            CarkitWatch.Answer a = CarkitWatch.parse(text);
            AppLog.d(TAG, "Carkit's keep-awake, from Android's log: " + (a.holding == KeepAwake.YES ? "holding" : a.holding == KeepAwake.NO ? "not holding" : "can't tell") + " (" + a.why + ")");
            return a;
        } catch (Exception e) {
            return new CarkitWatch.Answer(KeepAwake.UNKNOWN, "Android's log could not be read: " + e.getClass().getSimpleName());
        } finally {
            if (p != null) p.destroy();
        }
    }

    /** car3: opens the cameras without recording while in P, if they are not open. */
    private void maybeWarm(long now, boolean recording) {
        if (wanted || recording || startAt != 0) return;
        if (warmExpired) return;
        MainActivity a = MainActivity.getInstance();
        if (a != null && a.isDriveCamerasOpen()) {
            if (!warmHeld) {
                warmHeld = true;
                warmSince = now;
                AppLog.d(TAG, "cameras warm (open, not recording): kept open in P");
                notifyListeners();
            } else if (warmSince != 0 && now - warmSince >= WARM_MAX_MS && a.isInBackgroundNow()) {
                // AutoCam: power and heat: no drive came, so they are let go until the next drive
                warmExpired = true;
                releaseWarm("open " + WARM_MAX_MS / 60_000 + " min in P without a drive");
            }
            return;
        }
        if (a != null && a.isDriveWarmPending()) return;
        if (warmHeld) {
            warmHeld = false;
            AppLog.d(TAG, "warm cameras are closed now (" + (isScreenOn() ? "closed elsewhere" : "screen off") + ")");
            notifyListeners();
        }
        if (!connected) return;                 // opened only while the car's gear is live
        if (!isScreenOn()) return;              // the screen-off logic closes the cameras; not reopened in the dark
        if (warmAttempts >= MAX_WARM_ATTEMPTS) {
            if (!warmGaveUpLogged) {
                warmGaveUpLogged = true;
                lastAction = "warm open given up (" + MAX_WARM_ATTEMPTS + " attempts)";
                AppLog.w(TAG, "warm open given up after " + MAX_WARM_ATTEMPTS + " attempts, until the next connection or drive");
                notifyListeners();
            }
            return;
        }
        if (now - lastHiddenLaunch < MIN_HIDDEN_LAUNCH_INTERVAL_MS) return;
        if (a != null && a.driveWarmCamerasOnScreen()) {         // the app is open on screen: its cameras come up there
            lastHiddenLaunch = now;
            return;
        }
        if (a != null && a.driveWarmInBackground()) {            // AutoCam: the app exists: opened behind, no window
            warmAttempts++;
            lastHiddenLaunch = now;
            lastAction = "opening cameras (in the background)";
            notifyListeners();
            return;
        }
        String blocked = launchBlockedWhy(true);
        if (blocked != null) return;
        warmAttempts++;
        lastHiddenLaunch = now;
        lastAction = "opening cameras (hidden)";
        AppLog.d(TAG, "in P: starting the app hidden to open the cameras without recording (attempt " + warmAttempts + " of " + MAX_WARM_ATTEMPTS + ")");
        try {
            Intent i = MainActivity.hiddenStartIntent(context);
            i.putExtra(MainActivity.EXTRA_DRIVE_WARM, true);
            context.startActivity(i);
        } catch (Exception e) {
            lastAction = "could not start: " + e.getMessage();
            AppLog.e(TAG, "hidden warm start failed: " + e.getMessage());
        }
        notifyListeners();
    }

    /** car3: closes the cameras this class kept open, if nothing else uses them. */
    private void releaseWarm(String why) {
        if (!warmHeld) return;
        warmHeld = false;
        MainActivity a = MainActivity.getInstance();
        if (a != null && a.driveReleaseWarmCameras()) {
            AppLog.d(TAG, "warm cameras closed (" + why + ")");
        }
        notifyListeners();
    }

    /**
     * AutoCam (#1): why no screen of the app may be started now, or null. Never in R, never while the car's 360/reverse
     * view (com.geely.avm_app) is in front, never with the screen off; a host start (cameras closed) only in P.
     */
    private String launchBlockedWhy(boolean hostOnly) {
        int g = effectiveGear();
        if (g == DriveSignalSource.GEAR_REVERSE) return "gear R";
        if (hostOnly && !isParkKnown()) return "not in P";
        if (!isScreenOn()) return "screen off";
        if (ForegroundApp.isInFront(context, AVM_PACKAGE)) return "the 360 view is in front";
        return null;
    }

    /**
     * AutoCam (#1): while in P with no screen of the app (after the car starts, or after the app was ended), creates it
     * hidden once, with the cameras left closed, and steps back at once. From then on every start (R, D, sentry)
     * opens the cameras behind whatever is in front, without a window, so the car's 360 view is never covered.
     */
    private void maybeHostStart(long now) {
        if (MainActivity.getInstance() != null) return;
        if (!config.isDriveRecordingEnabled() || !connected || !isParkKnown() || wanted) return;
        if (hostStarts >= MAX_HOST_STARTS) return;
        if (lastHostStart != 0 && now - lastHostStart < HOST_START_INTERVAL_MS) return;
        if (lastHiddenLaunch != 0 && now - lastHiddenLaunch < 5_000) return;
        if (launchBlockedWhy(true) != null) return;
        hostStarts++;
        lastHostStart = now;
        lastHiddenLaunch = now;
        AppLog.d(TAG, "in P: creating the app's screen hidden with the cameras closed, so leaving P needs no window (" + hostStarts + " of " + MAX_HOST_STARTS + ")");
        try {
            Intent i = MainActivity.hiddenStartIntent(context);
            i.putExtra(MainActivity.EXTRA_HOST, true);
            context.startActivity(i);
        } catch (Exception e) {
            AppLog.e(TAG, "hidden host start failed: " + e.getMessage());
        }
    }

    private boolean isScreenOn() {
        try {
            android.os.PowerManager pm = (android.os.PowerManager) context.getSystemService(Context.POWER_SERVICE);
            return pm == null || pm.isInteractive();
        } catch (Exception e) {
            return true;
        }
    }

    private final Runnable dueCheck = () -> evaluate("delay");

    private void scheduleStop(long now) {
        long delay = stopDelayMs();
        stopAt = now + delay;
        lastAction = "stop in " + (delay / 1000) + " s";
        AppLog.d(TAG, "will stop recording in " + delay / 1000 + " s unless the car leaves P");
    }

    private boolean isRecordingNow() {
        MainActivity a = MainActivity.getInstance();
        return a != null && a.isDriveRecordingActive() || ScreenlessRecorder.active();
    }

    private void requestStart(boolean transition) {
        autoStarted = true;
        if (ScreenlessRecorder.active()) return;
        MainActivity a = MainActivity.getInstance();
        boolean open = a != null && a.isDriveCamerasOpen();
        String since = timingPending ? " (" + (SystemClock.uptimeMillis() - wantedSince) + " ms after leaving P)" : "";
        AppLog.d(TAG, (open ? "start: cameras already open" : "start: opening cameras") + since);
        if (a != null && a.driveStartRecordingDirectly()) {
            lastAction = "started";
            AppLog.d(TAG, "started recording in the running app" + (a.isOnScreenNow() ? "" : " (in the background, no window)"));
            return;
        }
        long now = SystemClock.uptimeMillis();
        if (!transition && now - lastHiddenLaunch < MIN_HIDDEN_LAUNCH_INTERVAL_MS) return;
        // AutoCam (#1): a window of the app in front, even an invisible one, makes the car hide its 360/reverse view
        String blocked = launchBlockedWhy(false);
        // AutoCam 1.5.0: in R or behind the 360 view no screen may come up, and none exists yet (the car was started and put
        // into R at once): recorded without one
        if (blocked != null && a == null && !blocked.equals("screen off") && screenlessTries < MAX_HIDDEN_RESTARTS
                && ScreenlessRecorder.start(context, this::onScreenlessFailed)) {
            screenlessTries++;
            lastHiddenLaunch = now;
            launchRefusedWhy = "";
            lastAction = "starting (without a screen)";
            AppLog.d(TAG, "the app's screen does not exist and may not be started (" + blocked + "): recording without it");
            return;
        }
        if (blocked != null) {
            if (!blocked.equals(launchRefusedWhy)) {
                launchRefusedWhy = blocked;
                AppLog.w(TAG, "the app's screen does not exist and is not started now (" + blocked + "): recording starts once it may");
            }
            lastAction = "waiting (" + blocked + ")";
            return;
        }
        if (hiddenRestarts >= MAX_HIDDEN_RESTARTS) {
            if (!"given up".equals(launchRefusedWhy)) {
                launchRefusedWhy = "given up";
                AppLog.w(TAG, "hidden start given up after " + MAX_HIDDEN_RESTARTS + " tries in this " + (isParkKnown() ? "P" : "drive"));
            }
            lastAction = "start given up (" + MAX_HIDDEN_RESTARTS + " tries)";
            return;
        }
        hiddenRestarts++;
        launchRefusedWhy = "";
        lastHiddenLaunch = now;
        lastAction = "starting (hidden)";
        AppLog.d(TAG, "starting the app hidden to record (try " + hiddenRestarts + " of " + MAX_HIDDEN_RESTARTS + ")");
        try {
            Intent i = MainActivity.hiddenStartIntent(context);
            i.putExtra(MainActivity.EXTRA_DRIVE_START, true);
            context.startActivity(i);
        } catch (Exception e) {
            lastAction = "could not start: " + e.getMessage();
            AppLog.e(TAG, "hidden start failed: " + e.getMessage());
        }
    }

    // ==================== for the screens ====================

    public boolean isConnected() { return connected; }

    /** AutoCam: the gear from the car (CURRENT_GEAR, else GEAR_SELECTION), -1 if not known. */
    public int gearNow() { return effectiveGear(); }

    /** AutoCam 1.5.0: metres per second, NaN = not known. */
    public float speedNow() { return speed; }

    private void onScreenlessFailed(String why) {
        lastAction = "start failed: " + why;
        AppLog.w(TAG, lastAction);
        notifyListeners();
    }

    /** AutoCam: the gear is known (from the car) and it is P. */
    public boolean isInPark() { return isParkKnown(); }

    /** AutoCam: recording is wanted now by the gear, the speed or sentry. */
    public boolean isRecordingWanted() { return wanted; }

    /** AutoCam: the user's own button decided since the last gear change. */
    public boolean isPausedByUser() { return userOverride; }

    public boolean isStopPending() { return stopAt != 0; }

    public long startInSeconds() {
        return startAt == 0 ? 0 : Math.max(0, (startAt - SystemClock.uptimeMillis() + 999) / 1000);
    }

    public long stopInSeconds() {
        return stopAt == 0 ? 0 : Math.max(0, (stopAt - SystemClock.uptimeMillis() + 999) / 1000);
    }

    /** The full state for the settings screen (with the home verdict's reasons). */
    public String describe() { return describe(true); }

    /**
     * AutoCam (#28): {@code withHomeReasons} false for the log: the verdict's reasons hold the Wi-Fi name and the
     * distance to the home place, which never go into the log.
     */
    private String describe(boolean withHomeReasons) {
        StringBuilder sb = new StringBuilder();
        sb.append(connected ? "vehicle service connected" : "vehicle service not connected");
        int g = effectiveGear();
        sb.append(", gear ").append(g > 0 ? gearName(g) : "unknown");
        if (currentGear <= 0 && selectedGear > 0) sb.append(" (GEAR_SELECTION)");
        if (!Float.isNaN(speed)) sb.append(String.format(java.util.Locale.ROOT, ", %.0f km/h", speed * 3.6f));
        sb.append(", driving from ").append(drivingSource());
        if (stopAt != 0) sb.append(", stop in ").append(stopInSeconds()).append(" s");
        if (startAt != 0) sb.append(", start in ").append(startInSeconds()).append(" s");
        if (warmHeld && !wanted) sb.append(", cameras ready (open, not recording)");
        sb.append(", charging cable ").append(!chargeKnown() ? "not known" : isPluggedIn() ? "in" : "out");
        sb.append(", sentry: ").append(sentryWords());
        if (withHomeReasons && parkHome != NO_VERDICT) sb.append(" (").append(parkHomeText).append(")");
        if (carWatch.usage() != CarWatch.UM_UNKNOWN) sb.append(", usage mode ").append(carWatch.usage());
        if (carWatch.lockSts() != CarWatch.LOCK_UNKNOWN) sb.append(carWatch.lockSts() == CarWatch.LOCKED ? ", locked" : ", unlocked");
        if (carWatch.doors() != CarWatch.UNKNOWN) sb.append(", doors ").append(carWatch.doors() == CarWatch.YES ? "closed" : "open");
        if (keepAwake.owned()) sb.append(", kept awake by AutoCam");
        if (keepAwake.switchNow() == 1) sb.append(", Parking Comfort 1");
        if (!Float.isNaN(keepAwake.battery())) sb.append(String.format(java.util.Locale.ROOT, ", battery %.0f %%", keepAwake.battery()));
        if (userOverride) sb.append(", paused by your button");
        if (!lastAction.isEmpty()) sb.append(", last: ").append(lastAction);
        return sb.toString();
    }

    public String headline() {
        if (!config.isDriveRecordingEnabled()) return "Off. You can still record by hand, with the button on Live cameras.";
        boolean recording = isRecordingNow();
        String src = drivingSource();
        if (isCarSilent()) return silentHeadline(recording);
        if (!connected && "none".equals(src)) return recording ? "Recording. Waiting for the car to say which gear it is in." : "Waiting for the car to say which gear it is in.";
        int g = effectiveGear();
        if (recording) {
            if (stopAt != 0) return "Recording. Stops in " + stopInSeconds() + " s.";
            if (wanted && isSentryActive() && !isDriving()) return "Recording in Park (sentry mode).";
            return "Recording" + ("gear".equals(src) && g > 0 ? ", gear " + gearName(g) + "." : ".");
        }
        if (startAt != 0) return "Starts in " + startInSeconds() + " s.";
        if (wanted && userOverride) return stoppedByHandWords();
        if (wanted) return "Starting…";
        if (isParkKnown()) return "Ready. The car is in Park.";
        if ("speed".equals(src)) return "Ready. The car doesn't say which gear it is in, so its speed decides.";
        return "Ready" + (g > 0 ? ". Gear " + gearName(g) + "." : ".");
    }

    private String silentHeadline(boolean recording) {
        if (recording) return stopAt != 0 ? "Recording. Stops in " + stopInSeconds() + " s." : wanted ? "Recording." : "Recording by hand.";
        if (wanted && userOverride) return stoppedByHandWords();
        if (wanted) return "Starting…";
        return "This car doesn't tell AutoCam which gear it is in, so AutoCam can't tell when you drive off.";
    }

    /** When a recording that was stopped by hand starts by itself again. */
    public String stoppedByHandWords() {
        return isCarSilent() ? "You stopped it. It starts again the next time the screen comes on." : "You stopped it. It starts again at the next gear change.";
    }

    /** Short text for the main screen. */
    public String shortStatus() {
        if (!config.isDriveRecordingEnabled()) return "Automatic recording off";
        int g = effectiveGear();
        String gear = g == DriveSignalSource.GEAR_PARK ? "Parked" : g > 0 ? "Gear " + gearName(g)
                : ("speed".equals(drivingSource()) ? (isMoving(speed) ? "Moving" : "Stopped") : "Waiting for the car");
        String s = gear + "  ·  Sentry: " + sentryWords();
        if (stopAt != 0) s += "  ·  stop in " + stopInSeconds() + " s";
        if (startAt != 0) s += "  ·  start in " + startInSeconds() + " s";
        else if (warmHeld && !wanted && stopAt == 0) s += "  ·  cameras ready";
        return s;
    }

    /**
     * The effective sentry in plain words. Out of P: what it will do ("on while charging · not at home"). In P: what it
     * does ("off (at home)", "waiting for charging", "on · not at home", "on · checking home").
     */
    public String sentryWords() {
        String base = sentryBaseWords();
        String ka = isParkKnown() || keepAwake.owned() ? keepAwake.statusWords() : "";
        return ka.isEmpty() ? base : base + " · " + ka;
    }

    /** 1.1.0: the same for the screens: one short phrase. */
    public String sentryScreenWords() {
        if (!config.isSentryModeEnabled()) return "off";
        boolean charging = config.isSentryOnlyWhileCharging(), atHomeToo = config.isSentryAlsoAtHome();
        if (!isParkKnown()) return (charging ? "on while charging" : "on") + (atHomeToo ? "" : ", except at home");
        if (!parkedConditionMet()) return "waiting for the charging cable";
        if (atHomeToo) return "on";
        if (homeChecking) return "on, checking whether this is home";
        if (parkHome == HomeRules.HOME) return "paused at home";
        if (parkHome == HomeRules.UNKNOWN) return "on (AutoCam can't tell whether this is home)";
        return "on, not at home";
    }

    private String sentryBaseWords() {
        if (!config.isSentryModeEnabled()) return "off";
        boolean charging = config.isSentryOnlyWhileCharging();
        boolean atHomeToo = config.isSentryAlsoAtHome();
        String on = charging ? "on while charging" : "on";
        if (!isParkKnown()) return on + (atHomeToo ? "" : " · not at home");
        if (!parkedConditionMet()) return "waiting for charging";
        if (atHomeToo) return on;
        if (homeChecking) return on + " · checking home";
        if (parkHome == HomeRules.HOME) return "off (at home)";
        if (parkHome == HomeRules.AWAY) return on + " · not at home";
        if (parkHome == HomeRules.UNKNOWN) return on + " · home not known";
        return on + " · not at home";
    }

    public static String gearName(int gear) {
        switch (gear) {
            case DriveSignalSource.GEAR_PARK: return "P";
            case DriveSignalSource.GEAR_REVERSE: return "R";
            case DriveSignalSource.GEAR_NEUTRAL: return "N";
            case DriveSignalSource.GEAR_DRIVE: return "D";
            default: return "gear " + gear;
        }
    }

    private void notifyListeners() {
        for (StateListener l : listeners) {
            try { l.onDriveStateChanged(); } catch (Exception ignored) {}
        }
    }
}
