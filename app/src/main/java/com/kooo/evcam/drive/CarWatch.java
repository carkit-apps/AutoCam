package com.kooo.evcam.drive;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * AutoCam 1.0.2: what the sentry keep-awake must know about the car besides the gear, read from values the vehicle
 * service already sends (nothing is written here): the car's usage mode and its central lock from the vehicle MCU's
 * log, the doors from the car's door signal. No Android in it (DriveRecordingManager feeds it), so it is tested on the
 * desk (CarWatchTest). Ported from Carkit 0.8.6 (trip.McuUsage, awake.CarWatch).
 *
 * The usage mode: the vehicle service's own copy (SENSOR_TYPE_USG_MODE 0x2140741C) is stuck at the value it had when
 * the head unit started (seen with Carkit), so the live value is read from the MCU's text log (MCU_LOG, 0x2110801F,
 * a string; each value is a window of recent lines, so lines repeat). Its lines carry the raw usage mode (UsgModSts:
 * 0 abandoned, 1 inactive, 2 convenience, 11 active, 13 driving):
 *
 *   01-08 11:13:17 7037183:PWR:DBG:[InputMsgChange_0]UM=13,CM=0,HvBatt=...,LockSts=3,LockTrig=9,...  at a power-input change
 *   01-08 18:14:18 800328:TRIP:DBG:UM2->2,1,Carti1,327848666,NTT327826572,40,...                     about once a minute
 *   01-08 18:08:42 464385:ODO:DBG:OdoPA,...,UM2,Li0,...                                             every 10 to 40 s
 *
 * Each line is used once, in order; the last new line wins.
 *
 * The lock: LockSts in the PWR lines (the CAN signal LockgCenStsLockSt: 1 unlocked, 3 locked, 2 the boot alone
 * unlocked, 0 not known). The newest line by its own time stamp, then the MCU's tick, wins (lines can come out of
 * order; the tick starts again when the MCU restarts). Locked means LockSts 3 and nothing else. The last time a line
 * said anything but 3 is kept (unlockedAt), so "unlocked since the last request" can be told.
 *
 * The doors: CAR_STATE (0x214174A3, int vector, index 0 to 5: the four doors, the bonnet, the boot; 1 open, 2 closed,
 * 0 not known) and the boot's TRUNK_STATUS (0x214073BC: 1 closed, 2 to 9 open or moving, 0 not known). All six 2 =
 * closed; any 1 (or the boot open) = open, remembered with the time it was seen. watchedFrom is when the doors were
 * first read in this connection: a door opened before that is not known.
 *
 * When the link to the vehicle service goes, the usage mode, the lock and the doors are "not known" again until they
 * are read anew (a change missed meanwhile must not leave a stale value); doorOpenedAt and unlockedAt are kept.
 */
public final class CarWatch {
    public static final int YES = 1, NO = 0, UNKNOWN = -1;
    public static final int UM_UNKNOWN = Integer.MIN_VALUE;
    /** Raw usage modes (CAN UsgModSts). */
    public static final int UM_ABANDONED = 0, UM_INACTIVE = 1, UM_CONVENIENCE = 2, UM_ACTIVE = 11, UM_DRIVING = 13;
    public static final int LOCK_UNKNOWN = Integer.MIN_VALUE;
    public static final int LOCKED = 3;

    public static final int PROP_MCU_LOG = 0x2110801F;       // 554729503, string
    public static final int PROP_CAR_STATE = 0x214174A3;     // 557937827, int vector
    public static final int PROP_TRUNK_STATUS = 0x214073BC;  // 557872060, int

    private static final Pattern PWR = Pattern.compile("PWR:DBG:\\[InputMsgChange_0\\]UM=(\\d+)");
    private static final Pattern TRIP = Pattern.compile("TRIP:DBG:UM(\\d+)->(\\d+),");
    private static final Pattern ODO = Pattern.compile("ODO:DBG:OdoPA,.*?,UM(\\d+),");
    private static final Pattern LOCK_STS = Pattern.compile("LockSts=(-?\\d+)");
    private static final Pattern STAMP = Pattern.compile("(\\d{2})-(\\d{2}) (\\d{2}):(\\d{2}):(\\d{2}) (\\d+):");
    private static final int SEEN_MAX = 400;

    private final Map<String, Boolean> seen = new LinkedHashMap<String, Boolean>(64, 0.75f, false) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Boolean> e) { return size() > SEEN_MAX; }
    };

    private int usage = UM_UNKNOWN;
    private int lockSts = LOCK_UNKNOWN;
    private long lockKey = Long.MIN_VALUE, lockTick = -1;
    private long unlockedAt;

    private int carState = UNKNOWN, trunk = UNKNOWN;
    private final int[] doorStates = new int[4];   // 1 open, 2 closed, 0 not known
    private long doorOpenedAt;
    private long watchedFrom;
    private String openWhat = "";

    // ------------------------------------------------------------------ the MCU log

    /** One value of MCU_LOG, read at wall time now. True when the usage mode or the lock changed. */
    public boolean feedMcu(String text, long now) {
        if (text == null || text.isEmpty()) return false;
        int wasUsage = usage, wasLock = lockSts;
        for (String raw : text.split("[\\r\\n]+")) {
            String line = raw.trim();
            if (line.isEmpty() || seen.containsKey(line)) continue;
            int um = UM_UNKNOWN;
            Matcher m = PWR.matcher(line);
            if (m.find()) um = num(m.group(1));
            else if ((m = TRIP.matcher(line)).find()) um = num(m.group(2));
            else if ((m = ODO.matcher(line)).find()) um = num(m.group(1));
            else continue;
            seen.put(line, Boolean.TRUE);
            if (um != UM_UNKNOWN) usage = um;
            if (!line.contains("[InputMsgChange_0]")) continue;
            Matcher l = LOCK_STS.matcher(line);
            if (!l.find()) continue;
            int sts = num(l.group(1));
            if (sts == UM_UNKNOWN) continue;
            long key = Long.MIN_VALUE + 1, tick = -1;
            Matcher t = STAMP.matcher(line);
            if (t.find()) {
                key = ((Long.parseLong(t.group(1)) * 31 + Long.parseLong(t.group(2))) * 24 + Long.parseLong(t.group(3))) * 3600
                        + Long.parseLong(t.group(4)) * 60 + Long.parseLong(t.group(5));
                tick = Long.parseLong(t.group(6));
            }
            if (sts != LOCKED) unlockedAt = now;      // an unlock in the window counts, also an older line
            boolean newer = lockSts == LOCK_UNKNOWN || key > lockKey || (key == lockKey && tick >= lockTick)
                    || lockKey - key > 300L * 86400;  // December's line, then January's: the new year
            if (!newer) continue;
            lockSts = sts;
            lockKey = key;
            lockTick = tick;
        }
        return usage != wasUsage || lockSts != wasLock;
    }

    /** The usage mode of the newest line (UM_UNKNOWN if none since the link came up). */
    public int usage() { return usage; }

    /** LockSts of the newest PWR line, LOCK_UNKNOWN if none since the link came up. */
    public int lockSts() { return lockSts; }

    /** The last time a lock state other than 3 was read (wall ms, 0 = not since the app started). */
    public long unlockedAt() { return unlockedAt; }

    // ------------------------------------------------------------------ the doors

    /** CAR_STATE, the int vector (status AVAILABLE only). */
    public void onCarState(int[] v, long now) {
        if (v == null || v.length < 6) return;
        boolean open = false, unknown = false;
        StringBuilder what = new StringBuilder();
        String[] names = { "driver's door", "front passenger door", "rear left door", "rear right door", "bonnet", "boot" };
        for (int i = 0; i < 6; i++) {
            if (v[i] == 1) { open = true; if (what.length() > 0) what.append(", "); what.append(names[i]); }
            else if (v[i] != 2) unknown = true;
        }
        carState = open ? NO : unknown ? UNKNOWN : YES;
        System.arraycopy(v, 0, doorStates, 0, 4);
        if (open) openWhat = what.toString();
        seenDoors(now);
    }

    /** TRUNK_STATUS (status AVAILABLE only): 1 closed, 2 to 9 open or moving, 0 not known. */
    public void onTrunk(int v, long now) {
        trunk = v == 1 ? YES : v >= 2 && v <= 9 ? NO : UNKNOWN;
        if (trunk == NO) openWhat = "boot";
        seenDoors(now);
    }

    private void seenDoors(long now) {
        if (watchedFrom == 0 && carState != UNKNOWN) watchedFrom = now;
        if (doors() == NO) doorOpenedAt = now;
    }

    /** All closed (YES), one open (NO), not known (UNKNOWN). The boot's own signal only adds "open". */
    public int doors() {
        if (carState == NO || trunk == NO) return NO;
        return carState;
    }

    /** AutoCam 1.1.0, side cameras: a door on that side is open now (the driver's own door does not count). */
    public boolean leftDoorOpen() { return doorStates[2] == 1; }
    public boolean rightDoorOpen() { return doorStates[1] == 1 || doorStates[3] == 1; }

    public long doorOpenedAt() { return doorOpenedAt; }
    public long watchedFrom() { return watchedFrom; }
    public String openWhat() { return openWhat; }

    /** The link to the vehicle service went. */
    public void onDisconnected() {
        usage = UM_UNKNOWN;
        lockSts = LOCK_UNKNOWN;
        lockKey = Long.MIN_VALUE;
        lockTick = -1;
        seen.clear();
        carState = UNKNOWN;
        trunk = UNKNOWN;
        java.util.Arrays.fill(doorStates, 0);
        watchedFrom = 0;
    }

    // ------------------------------------------------------------------ words

    public static String usageText(int um) {
        switch (um) {
            case UM_ABANDONED: return "0 (abandoned)";
            case UM_INACTIVE: return "1 (switched off)";
            case UM_CONVENIENCE: return "2 (convenience: awake, not ready)";
            case UM_ACTIVE: return "11 (on, not ready)";
            case UM_DRIVING: return "13 (ready to drive)";
            case UM_UNKNOWN: return "not known";
            default: return um + " (?)";
        }
    }

    public static String lockText(int sts) {
        switch (sts) {
            case LOCK_UNKNOWN: return "not known";
            case 1: return "1 (unlocked)";
            case 2: return "2 (the boot unlocked)";
            case LOCKED: return "3 (locked)";
            default: return sts + " (?)";
        }
    }

    private static int num(String s) {
        try { return Integer.parseInt(s); } catch (NumberFormatException e) { return UM_UNKNOWN; }
    }
}
