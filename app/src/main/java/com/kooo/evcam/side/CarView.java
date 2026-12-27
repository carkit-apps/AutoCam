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
 * it. Listens only. A car without that program, or with another version of it: nothing is told, and nothing changes.
 *
 * Its service takes a listener (call 1: the listener, a name) and answers at once with the present state, then with each
 * change (call 1 of the listener, one number).
 */
final class CarView {
    private static final String TAG = "CarView";
    private static final String SERVICE = "com.geely.cabin.avmsdk.IAvmSdkService", LISTENER = "com.geely.cabin.avmsdk.IAvmSdkClient";
    static final int HIDDEN = 0, FULL = 1, HALF = 2;

    private final Context context;
    private final Runnable changed;
    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean bound, tells;
    private int state = HIDDEN;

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
                AppLog.d(TAG, "The car's own camera view tells when it is shown");
            } catch (RemoteException | RuntimeException e) {
                AppLog.w(TAG, "The car's own camera view doesn't tell when it is shown: " + e);
            } finally {
                in.recycle();
                out.recycle();
            }
        }
        @Override public void onServiceDisconnected(ComponentName n) { tells = false; set(HIDDEN); }
    };

    private void set(int s) {
        if (s < 0 || s == state || (!bound && s != HIDDEN)) return;
        AppLog.d(TAG, "The car's own camera view: " + (s == HIDDEN ? "hidden" : s == FULL ? "full" : s == HALF ? "at the left, with the turn signal" : "state " + s));
        state = s;
        changed.run();
    }

    /** Only while the side cameras are switched on. The car's program is never started for this: it runs already, or there is none. */
    void listen(boolean yes) {
        if (yes == bound) return;
        bound = yes;
        try {
            if (yes) context.bindService(new Intent().setComponent(new ComponentName(DriveRecordingManager.AVM_PACKAGE, DriveRecordingManager.AVM_PACKAGE + ".AvmService")), link, 0);
            else { tells = false; state = HIDDEN; context.unbindService(link); }
        } catch (RuntimeException e) { AppLog.w(TAG, "No link to the car's own camera view: " + e); }
    }
}
