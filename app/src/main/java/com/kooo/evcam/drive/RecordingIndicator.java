package com.kooo.evcam.drive;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.widget.RemoteViews;

import com.kooo.evcam.AppLog;
import com.kooo.evcam.MainActivity;
import com.kooo.evcam.R;

/**
 * EVCam Car: a red dot in the head unit's top bar while EVCam records. Tapping it opens EVCam.
 *
 * It is an ordinary notification, shown only while recording. On the Geely head unit, apps put their own cells in
 * the top bar the way Custom Profiles (an EX5 app) does it, read from its code: a notification on a low-importance
 * channel, ongoing, alert once, whose extras carry
 *   flag_status_icon_notification = true, flag_status_icon_id = an int, flag_status_icon_describe = a text,
 *   flag_status_icon_remote_view  = the cell's RemoteViews, flag_status_icon_specific_width = its width in px.
 * Those keys are mirrored here. Whether this Flyme build draws the cell for EVCam too can only be seen on the car;
 * on any other Android it is just a quiet notification with a dot icon that opens EVCam.
 */
public final class RecordingIndicator {
    private static final String TAG = "RecordingIndicator";
    private static final String CHANNEL_ID = "evcamcar_recording_indicator";
    private static final String NOTIFICATION_TAG = "evcamcar_rec";
    private static final int NOTIFICATION_ID = 7702;
    /** Cell width in dp: the 24dp dot plus the margin Custom Profiles leaves around its icon cells. */
    private static final float CELL_WIDTH_DP = 44f;

    private static volatile Boolean shown;

    private RecordingIndicator() {}

    /** Shows the dot while recording, removes it otherwise. Safe to call often, from any thread. */
    public static void update(Context context, boolean recording) {
        if (context == null) return;
        Context app = context.getApplicationContext();
        if (Boolean.valueOf(recording).equals(shown)) return;
        try {
            NotificationManager nm = app.getSystemService(NotificationManager.class);
            if (nm == null) return;
            if (recording) {
                nm.notify(NOTIFICATION_TAG, NOTIFICATION_ID, build(app, nm));
                AppLog.d(TAG, "recording dot shown");
            } else {
                nm.cancel(NOTIFICATION_TAG, NOTIFICATION_ID);
                AppLog.d(TAG, "recording dot removed");
            }
            shown = recording;
        } catch (Exception e) {
            AppLog.e(TAG, "recording dot: " + e.getMessage(), e);
        }
    }

    /** After a restart of the process: a dot left over from before must not stay when nothing records. */
    public static void sync(Context context) {
        MainActivity a = MainActivity.getInstance();
        shown = null;
        update(context, a != null && a.isCurrentlyRecording() || ScreenlessRecorder.recording());
    }

    private static Notification build(Context app, NotificationManager nm) {
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID, "Recording indicator",
                NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("A red dot in the top bar while AutoCam records; tap it to open AutoCam");
        channel.setShowBadge(false);
        channel.setSound(null, null);
        channel.enableVibration(false);
        nm.createNotificationChannel(channel);

        // opening by the user: an ordinary start of the main screen (singleTask, so the running one comes forward)
        Intent open = new Intent(app, MainActivity.class);
        open.setAction(Intent.ACTION_MAIN);
        open.addCategory(Intent.CATEGORY_LAUNCHER);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pi = PendingIntent.getActivity(app, NOTIFICATION_ID, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        RemoteViews cell = new RemoteViews(app.getPackageName(), R.layout.evcamcar_status_cell);
        cell.setContentDescription(R.id.evcamcar_status_dot, "AutoCam recording");
        cell.setOnClickPendingIntent(R.id.evcamcar_status_cell, pi);

        Bundle extras = new Bundle();
        extras.putBoolean("flag_status_icon_notification", true);
        extras.putInt("flag_status_icon_id", NOTIFICATION_ID);
        extras.putString("flag_status_icon_describe", "AutoCam recording");
        extras.putParcelable("flag_status_icon_remote_view", cell);
        extras.putInt("flag_status_icon_specific_width",
                Math.round(CELL_WIDTH_DP * app.getResources().getDisplayMetrics().density));

        return new Notification.Builder(app, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_evcamcar_rec_dot)
                .setContentTitle("AutoCam is recording")
                .setContentText("Tap to open AutoCam")
                .setContentIntent(pi)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .addExtras(extras)
                .build();
    }
}
