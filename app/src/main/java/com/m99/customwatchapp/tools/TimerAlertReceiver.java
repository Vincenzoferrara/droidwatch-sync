package com.m99.customwatchapp.tools;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;

import androidx.core.app.NotificationCompat;

import com.m99.customwatchapp.R;

/** Fires when a countdown timer reaches zero. */
public class TimerAlertReceiver extends BroadcastReceiver {
    public static final String CHANNEL_ID = "gbw_timer_alerts";
    private static final int NOTIF_ID = 3101;

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        if (!TimerState.ACTION_TIMER_FINISHED.equals(intent.getAction())) return;
        boolean transitioned = TimerState.markFinished(context);
        if (!transitioned) return;
        showAlert(context);
    }

    public static void showAlert(Context context) {
        if (context == null) return;
        ensureChannel(context);
        vibrate(context);

        Notification n = new NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle("Timer finished")
                .setContentText("Your countdown timer has ended.")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setDefaults(Notification.DEFAULT_SOUND)
                .setAutoCancel(true)
                .build();
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(NOTIF_ID, n);
    }

    private static void ensureChannel(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "Timer alerts", NotificationManager.IMPORTANCE_HIGH);
        ch.setDescription("Countdown timer completion alerts");
        ch.enableVibration(true);
        nm.createNotificationChannel(ch);
    }

    private static void vibrate(Context context) {
        try {
            Vibrator v = (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
            if (v == null || !v.hasVibrator()) return;
            long[] pattern = new long[]{0, 400, 200, 400, 200, 600};
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                v.vibrate(VibrationEffect.createWaveform(pattern, -1));
            } else {
                v.vibrate(pattern, -1);
            }
        } catch (Exception ignored) {
            // Best-effort vibration on supported devices.
        }
    }
}
