package com.kooo.evcam.service;

import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.kooo.evcam.AppConfig;
import com.kooo.evcam.AppLog;
import com.kooo.evcam.FloatingWindowService;
import com.kooo.evcam.MainActivity;
import com.kooo.evcam.WakeUpHelper;
import com.kooo.evcam.ui.FloatingButton;

import java.util.Locale;

/** A button on top of the other apps that starts and stops recording, with the running time next to it. Drag it, tap it. */
public class RecordingFloatingService extends Service {
    private static final String TAG = "RecordingFloatingService";

    public static final String ACTION_SHOW = "com.github.autocam.action.SHOW_RECORDING_FLOATING";
    public static final String ACTION_HIDE = "com.github.autocam.action.HIDE_RECORDING_FLOATING";
    public static final String ACTION_UPDATE_SIZE = "com.github.autocam.action.UPDATE_RECORDING_FLOATING_SIZE";
    public static final String EXTRA_BUTTON_SIZE = "button_size";
    public static final String EXTRA_TEXT_SIZE = "text_size";
    private static final int CLICK_THRESHOLD = 10;

    private final Handler main = new Handler(Looper.getMainLooper());
    private AppConfig config;
    private WindowManager windows;
    private LinearLayout box;
    private FloatingButton button;
    private TextView time;
    private WindowManager.LayoutParams at;
    private boolean recording, hidden;
    private long since;

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (ACTION_UPDATE_SIZE.equals(intent.getAction())) resize(intent.getIntExtra(EXTRA_BUTTON_SIZE, -1), intent.getIntExtra(EXTRA_TEXT_SIZE, -1));
            else if (FloatingWindowService.ACTION_APP_FOREGROUND_STATE.equals(intent.getAction())) { hidden = intent.getBooleanExtra(FloatingWindowService.EXTRA_IS_FOREGROUND, false); if (box != null) box.setVisibility(hidden ? View.GONE : View.VISIBLE); }
            else setRecording(intent.getBooleanExtra(FloatingWindowService.EXTRA_IS_RECORDING, false));
        }
    };

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!recording || time == null) return;
            long s = Math.max(0, System.currentTimeMillis() - since) / 1000;
            time.setText(s >= 3600 ? String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) : String.format(Locale.ROOT, "%02d:%02d", s / 60, s % 60));
            main.postDelayed(this, 1000);
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        config = new AppConfig(this);
        windows = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        IntentFilter f = new IntentFilter(ACTION_UPDATE_SIZE);
        f.addAction(FloatingWindowService.ACTION_RECORDING_STATE_CHANGED);
        f.addAction(FloatingWindowService.ACTION_APP_FOREGROUND_STATE);
        hidden = FloatingWindowService.isAppInFront();
        ContextCompat.registerReceiver(this, receiver, f, ContextCompat.RECEIVER_NOT_EXPORTED);
        recording = FloatingWindowService.isRecordingNow();
        since = FloatingWindowService.recordingSince();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_HIDE.equals(intent.getAction())) {
            hide();
            stopSelf();
            return START_NOT_STICKY;
        }
        show();
        return START_STICKY;
    }

    @Nullable @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onDestroy() {
        hide();
        unregisterReceiver(receiver);
        super.onDestroy();
    }

    /** The size of the running time that goes with a button of this size. */
    public static int textFor(int buttonDp) { return Math.max(18, Math.round(buttonDp * 0.26f)); }

    private void show() {
        if (box != null) return;
        if (!WakeUpHelper.hasOverlayPermission(this)) {
            AppLog.w(TAG, "No record button: AutoCam may not show over other apps");
            stopSelf();
            return;
        }
        int size = Math.round(config.getRecordingFloatingButtonSizeDp() * getResources().getDisplayMetrics().density);
        box = new LinearLayout(this);
        box.setGravity(Gravity.CENTER_VERTICAL);
        button = new FloatingButton(this, true);
        box.addView(button, new LinearLayout.LayoutParams(size, size));
        time = new TextView(this);
        time.setTextColor(Color.WHITE);
        time.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        time.setFontFeatureSettings("tnum");
        time.setIncludeFontPadding(false);
        GradientDrawable pill = new GradientDrawable();
        pill.setColor(0xF0161B22);
        pill.setCornerRadius(999);
        time.setBackground(pill);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-2, -2);
        tl.leftMargin = size / 12;
        box.addView(time, tl);
        styleTime(size, config.getRecordingFloatingTimeTextSizeSp());

        at = new WindowManager.LayoutParams(-2, -2, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        at.gravity = Gravity.TOP | Gravity.START;
        DisplayMetrics screen = screen();
        int[] left = config.getRecordingFloatingPosition();
        at.x = left == null ? 20 : Math.min(left[0], Math.max(0, screen.widthPixels - size));
        at.y = left == null ? (screen.heightPixels - size) / 2 : Math.min(left[1], Math.max(0, screen.heightPixels - size));
        box.setOnTouchListener(new Drag());
        try {
            windows.addView(box, at);
        } catch (RuntimeException e) {
            AppLog.e(TAG, "The record button could not be shown", e);
            box = null;
            stopSelf();
            return;
        }
        box.setVisibility(hidden ? View.GONE : View.VISIBLE);
        setRecording(recording);
    }

    private void hide() {
        main.removeCallbacks(tick);
        if (box != null) windows.removeView(box);
        box = null;
        button = null;
        time = null;
    }

    private void styleTime(int buttonPx, int textSp) {
        time.setTextSize(textSp);
        int pad = Math.max(8, buttonPx / 10);
        time.setPadding(pad * 2, pad, pad * 2, pad);
    }

    private void resize(int buttonDp, int textSp) {
        if (box == null || buttonDp <= 0) return;
        int size = Math.round(buttonDp * getResources().getDisplayMetrics().density);
        button.getLayoutParams().width = size;
        button.getLayoutParams().height = size;
        button.requestLayout();
        styleTime(size, textSp > 0 ? textSp : textFor(buttonDp));
        windows.updateViewLayout(box, at);
    }

    private void setRecording(boolean on) {
        if (on && !recording) since = System.currentTimeMillis();
        recording = on;
        main.removeCallbacks(tick);
        if (box == null) return;
        button.setRecording(on);
        time.setVisibility(on ? View.VISIBLE : View.GONE);
        if (on) tick.run();
    }

    private DisplayMetrics screen() {
        DisplayMetrics m = new DisplayMetrics();
        windows.getDefaultDisplay().getMetrics(m);
        return m;
    }

    /** Hands the tap to AutoCam's screen, which owns the cameras; starts it (hidden from other apps' starts) if there is none. */
    private void tapped() {
        if (MainActivity.getInstance() != null) {
            sendBroadcast(new Intent("com.github.autocam.action.TOGGLE_RECORDING").setPackage(getPackageName()));
            return;
        }
        Intent i = MainActivity.internalStartIntent(this);   // AutoCam (#13): through the internal alias
        i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
        i.putExtra("auto_start_recording", true);
        startActivity(i);
        Toast.makeText(this, "Starting to record…", Toast.LENGTH_SHORT).show();
    }

    private final class Drag implements View.OnTouchListener {
        private int x, y;
        private float downX, downY;
        private boolean moved;

        @Override public boolean onTouch(View v, MotionEvent e) {
            switch (e.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    x = at.x;
                    y = at.y;
                    downX = e.getRawX();
                    downY = e.getRawY();
                    moved = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    int dx = Math.round(e.getRawX() - downX), dy = Math.round(e.getRawY() - downY);
                    if (Math.abs(dx) > CLICK_THRESHOLD || Math.abs(dy) > CLICK_THRESHOLD) moved = true;
                    if (!moved) return true;
                    DisplayMetrics s = screen();
                    at.x = Math.max(0, Math.min(x + dx, s.widthPixels - v.getWidth()));
                    at.y = Math.max(0, Math.min(y + dy, s.heightPixels - v.getHeight()));
                    windows.updateViewLayout(box, at);
                    return true;
                case MotionEvent.ACTION_UP:
                    if (moved) config.setRecordingFloatingPosition(at.x, at.y); else tapped();
                    return true;
                default:
                    return false;
            }
        }
    }
}
