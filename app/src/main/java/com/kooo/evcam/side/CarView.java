package com.kooo.evcam.side;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.RemoteException;

import com.kooo.evcam.AppLog;
import com.kooo.evcam.drive.DriveRecordingManager;

/**
 * AutoCam 1.4.0: what the car's own 360 view shows now, told by that program itself, so that the side windows never cover
 * it. A car without that program, or with another version of it: nothing is told, and nothing changes.
 *
 * AutoCam 1.5.0: also switches that program's "show the view when indicating" off and on, on the driver's wish only. It is
 * the switch of the car's own 360 settings (its calls 5 = on and 6 = off, with the number of the setting), and the car keeps it.
 *
 * Its service takes a listener (call 1: the listener, a name) and answers at once with the present state, then with each
 * change (call 1 of the listener, one number).
 */
final class CarView {
    private static final String TAG = "CarView";
    private static final String SERVICE = "com.geely.cabin.avmsdk.IAvmSdkService", LISTENER = "com.geely.cabin.avmsdk.IAvmSdkClient";
    static final int HIDDEN = 0, FULL = 1, HALF = 2;
    private static final int CALL_SETTING_ON = 5, CALL_SETTING_OFF = 6, SETTING_TURN_SIGNAL_VIEW = 10;

    private final Context context;
    private final Runnable changed;
    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean bound, tells;
    private int state = HIDDEN;
    private IBinder car;

    CarView(Context c, Runnable changed) { context = c; this.changed = changed; }

    int state() { return state; }

    /** Its word can be taken: the link stands. */
    boolean tells() { return tells; }

    private final Binder listener = new Binder() {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code == INTERFACE_TRANSACTION) { if (reply != null) reply.writeString(LISTENER); return true; }
            if (code < FIRST_CALL_TRANSACTION || code > LAST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags);
            data.enforceInterface(LISTENER);
            if (code == 1) {
                int s = data.readInt();
                main.post(() -> set(s));
            } else if (reply != null) reply.writeNoException();
            return true;
        }
    };

    private final ServiceConnection link = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName n, IBinder b) {
            Parcel in = Parcel.obtain(), out = Parcel.obtain();
            try {
                in.writeInterfaceToken(SERVICE);
                in.writeStrongBinder(listener);
                in.writeString(context.getPackageName());
                b.transact(1, in, out, 0);
                out.readException();
                tells = bound;
                if (bound) { car = b; main.post(changed); }
                AppLog.d(TAG, "The car's own camera view tells when it is shown");
            } catch (RemoteException | RuntimeException e) {
                AppLog.w(TAG, "The car's own camera view doesn't tell when it is shown: " + e);
            } finally {
                in.recycle();
                out.recycle();
            }
        }
        @Override public void onServiceDisconnected(ComponentName n) { tells = false; car = null; set(HIDDEN); }
    };

    private void set(int s) {
        if (s < 0 || s == state || (!bound && s != HIDDEN)) return;
        AppLog.d(TAG, "The car's own camera view: " + (s == HIDDEN ? "hidden" : s == FULL ? "full" : s == HALF ? "at the left, with the turn signal" : "state " + s));
        state = s;
        changed.run();
    }

    /** 1.5.0: the car's own view when indicating, on or off. False: could not be said now. */
    boolean setTurnSignalView(boolean on) {
        IBinder b = car;
        if (b == null) return false;
        Parcel in = Parcel.obtain(), out = Parcel.obtain();
        try {
            in.writeInterfaceToken(SERVICE);
            in.writeInt(SETTING_TURN_SIGNAL_VIEW);
            if (!b.transact(on ? CALL_SETTING_ON : CALL_SETTING_OFF, in, out, 0)) return false;
            out.readException();
            AppLog.i(TAG, "The car's own view when indicating: switched " + (on ? "on" : "off"));
            return true;
        } catch (RemoteException | RuntimeException e) {
            AppLog.w(TAG, "The car's own view when indicating could not be switched: " + e);
            return false;
        } finally {
            in.recycle();
            out.recycle();
        }
    }

    /** Only while the side cameras are switched on. The car's program is never started for this: it runs already, or there is none. */
    void listen(boolean yes) {
        if (yes == bound) return;
        bound = yes;
        try {
            if (yes) context.bindService(new Intent().setComponent(new ComponentName(DriveRecordingManager.AVM_PACKAGE, DriveRecordingManager.AVM_PACKAGE + ".AvmService")), link, 0);
            else { tells = false; car = null; state = HIDDEN; context.unbindService(link); }
        } catch (RuntimeException e) { AppLog.w(TAG, "No link to the car's own camera view: " + e); }
    }
}
