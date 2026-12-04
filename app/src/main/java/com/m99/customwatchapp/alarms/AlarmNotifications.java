package com.m99.customwatchapp.alarms;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import androidx.core.app.NotificationCompat;

import com.m99.customwatchapp.R;

/** Notification channel and builder for alarm ringing. */
public final class AlarmNotifications {
    public static final String CHANNEL_ID = "gbw_alarms";
    public static final int NOTIF_BASE_ID = 50000;

    private AlarmNotifications() {}

    public static void ensureChannel(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "Alarms",
                    NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription("Watch alarms");
            ch.enableVibration(true);
            ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
            NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    public static int notifId(long alarmId) {
        return NOTIF_BASE_ID + (int) (Math.abs(alarmId) % 10000);
    }

    public static Notification buildRinging(Context context, long alarmId, String label, String timeText, int snoozeMinutes) {
        ensureChannel(context);
        Intent fullScreen = new Intent(context, AlarmRingActivity.class);
        fullScreen.putExtra(AlarmScheduler.EXTRA_ALARM_ID, alarmId);
        fullScreen.putExtra(AlarmRingActivity.EXTRA_LABEL, label);
        fullScreen.putExtra(AlarmRingActivity.EXTRA_TIME_TEXT, timeText);
        fullScreen.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        fullScreen.setData(android.net.Uri.parse("gbwalarm-ring://" + alarmId));
        PendingIntent fullScreenPi = PendingIntent.getActivity(context, notifId(alarmId), fullScreen,
                PendingIntent.FLAG_UPDATE_CURRENT | immutableFlag());

        Intent dismissI = new Intent(context, AlarmReceiver.class);
        dismissI.setAction(AlarmScheduler.ACTION_ALARM_DISMISS);
        dismissI.putExtra(AlarmScheduler.EXTRA_ALARM_ID, alarmId);
        dismissI.setData(android.net.Uri.parse("gbwalarm-dismiss://" + alarmId));
        PendingIntent dismissPi = PendingIntent.getBroadcast(context, notifId(alarmId) + 1, dismissI,
                PendingIntent.FLAG_UPDATE_CURRENT | immutableFlag());

        Intent snoozeI = new Intent(context, AlarmReceiver.class);
        snoozeI.setAction(AlarmScheduler.ACTION_ALARM_SNOOZE);
        snoozeI.putExtra(AlarmScheduler.EXTRA_ALARM_ID, alarmId);
        snoozeI.putExtra(AlarmRingActivity.EXTRA_SNOOZE_MINUTES, snoozeMinutes);
        snoozeI.setData(android.net.Uri.parse("gbwalarm-snooze://" + alarmId));
        PendingIntent snoozePi = PendingIntent.getBroadcast(context, notifId(alarmId) + 2, snoozeI,
                PendingIntent.FLAG_UPDATE_CURRENT | immutableFlag());

        String title = (label == null || label.trim().isEmpty()) ? "Alarm" : label.trim();
        return new NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle(title)
                .setContentText(timeText)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setOngoing(true)
                .setAutoCancel(false)
                .setFullScreenIntent(fullScreenPi, true)
                .setContentIntent(fullScreenPi)
                .addAction(0, "Snooze", snoozePi)
                .addAction(0, "Dismiss", dismissPi)
                .build();
    }

    public static void cancel(Context context, long alarmId) {
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.cancel(notifId(alarmId));
    }

    private static int immutableFlag() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0;
    }
}
