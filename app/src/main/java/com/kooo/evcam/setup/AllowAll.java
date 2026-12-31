package com.kooo.evcam.setup;

import android.Manifest;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.provider.Settings;

import com.kooo.evcam.AppLog;
import com.kooo.evcam.drive.ThisCar;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * AutoCam 1.2.4: "Allow all". While the ADB of the car's screen system is open, AutoCam gives itself what it needs, so that
 * no computer is needed for that. Only at the user's tap, only on this device (127.0.0.1), only the fixed commands below,
 * and only for AutoCam itself. It never opens ADB.
 */
public final class AllowAll {
    private static final String TAG = "AllowAll";
    /** Where the EX5 has it, then Android's usual port. */
    private static final int[] PORTS = {5566, 5555};
    /** For the emulator tests only: "settings put global autocam_emulator_adb host:port". */
    private static final String EMULATOR_SETTING = "autocam_emulator_adb";

    /** How it went. CLOSED: no ADB answered. KEY: it only answers computers it knows. */
    public enum Result { DONE, CLOSED, KEY, FAILED }

    private AllowAll() {}

    /** The commands. The log permission only with Carkit there, and last: nothing else depends on it. */
    static List<String> commands(String pkg, int user, int api, boolean readLogs) {
        List<String> l = new ArrayList<>();
        String grant = "pm grant --user " + user + " " + pkg + " android.permission.", op = "appops set --user " + user + " " + pkg + " ";
        l.add(grant + "CAMERA");
        l.add(grant + "ACCESS_FINE_LOCATION");
        if (api >= 33) l.add(grant + "POST_NOTIFICATIONS");
        if (api < 30) {
            l.add(grant + "WRITE_EXTERNAL_STORAGE");
            l.add(grant + "READ_EXTERNAL_STORAGE");
        }
        l.add(op + "SYSTEM_ALERT_WINDOW allow");
        l.add(op + "GET_USAGE_STATS allow");
        l.add("dumpsys deviceidle whitelist +" + pkg);
        if (api >= 30) l.add(op + "MANAGE_EXTERNAL_STORAGE allow");
        if (readLogs) l.add(grant + "READ_LOGS");
        return l;
    }

    /** Where the ADB of this device may answer: { host, port }. */
    static List<String[]> places(Context c) {
        List<String[]> l = new ArrayList<>();
        String test = ThisCar.isEmulator(Build.HARDWARE) ? Settings.Global.getString(c.getContentResolver(), EMULATOR_SETTING) : null;
        if (test != null && test.indexOf(':') > 0) l.add(new String[]{test.substring(0, test.indexOf(':')), test.substring(test.indexOf(':') + 1)});
        else for (int port : PORTS) l.add(new String[]{"127.0.0.1", String.valueOf(port)});
        return l;
    }

    /** Answers on the main thread. */
    public static void run(Context context, boolean readLogs, Consumer<Result> answer) {
        Context c = context.getApplicationContext();
        new Thread(() -> {
            Result r = Result.CLOSED;
            for (String[] at : places(c)) {
                Result now = ask(c, at[0], Integer.parseInt(at[1]), readLogs);
                if (now != Result.CLOSED) r = now;
                if (now == Result.DONE) break;
            }
            Result result = r;
            AppLog.i(TAG, "Allow all: " + result);
            new Handler(Looper.getMainLooper()).post(() -> answer.accept(result));
        }, "AutoCamAllowAll").start();
    }

    private static Result ask(Context c, String host, int port, boolean readLogs) {
        try (CarAdb adb = new CarAdb(host, port, 5000)) {
            for (String command : commands(c.getPackageName(), Process.myUid() / 100000, Build.VERSION.SDK_INT, readLogs)) {
                String said = adb.shell(command + " 2>&1", 10_000);
                if (!said.isEmpty()) AppLog.i(TAG, command + ": " + (said.length() > 200 ? said.substring(0, 200) : said));
            }
            return Result.DONE;
        } catch (java.net.ConnectException e) {
            return Result.CLOSED;
        } catch (CarAdb.WantsKey e) {
            return Result.KEY;
        } catch (IOException | RuntimeException e) {
            AppLog.w(TAG, "ADB on port " + port + ": " + e);
            return Result.FAILED;
        }
    }
}
