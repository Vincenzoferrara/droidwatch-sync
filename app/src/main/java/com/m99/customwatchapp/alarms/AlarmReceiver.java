package com.m99.customwatchapp.alarms;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.PowerManager;
import android.util.Log;

import com.m99.customwatchapp.db.AlarmEntity;
import com.m99.customwatchapp.db.WatchDao;
import com.m99.customwatchapp.db.WatchDatabase;
import com.m99.customwatchapp.debug.LogStore;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Receives alarm fires, boot completed, and snooze/dismiss actions. */
public class AlarmReceiver extends BroadcastReceiver {
    private static final String TAG = "GBW/AlarmReceiver";
    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor();

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        String action = intent.getAction();
        Log.i(TAG, "onReceive action=" + action);
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)
                || "android.intent.action.QUICKBOOT_POWERON".equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            rescheduleAll(context.getApplicationContext());
            return;
        }
        long alarmId = intent.getLongExtra(AlarmScheduler.EXTRA_ALARM_ID, -1L);
        if (AlarmScheduler.ACTION_ALARM_DISMISS.equals(action)) {
            if (alarmId >= 0) handleDismiss(context.getApplicationContext(), alarmId);
            return;
        }
        if (AlarmScheduler.ACTION_ALARM_SNOOZE.equals(action)) {
            int snoozeMin = intent.getIntExtra(AlarmRingActivity.EXTRA_SNOOZE_MINUTES, 5);
            if (alarmId >= 0) handleSnooze(context.getApplicationContext(), alarmId, snoozeMin);
            return;
        }
        if (AlarmScheduler.ACTION_ALARM_FIRE.equals(action)) {
            if (alarmId >= 0) handleFire(context.getApplicationContext(), alarmId);
        }
    }

    private void handleFire(Context ctx, long alarmId) {
        PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
        PowerManager.WakeLock wl = null;
        try {
            if (pm != null) {
                wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "gbw:alarm_fire");
                wl.acquire(10000);
            }
        } catch (Exception ignored) { }
        final PowerManager.WakeLock wakeLock = wl;
        EXEC.execute(() -> {
            try {
                WatchDao dao = WatchDatabase.getInstance(ctx).watchDao();
                AlarmEntity alarm = dao.getAlarmById(alarmId);
                if (alarm == null) {
                    LogStore.getInstance().add(LogStore.CAT_GENERAL, "Alarm fired but missing id=" + alarmId);
                    AlarmNotifications.cancel(ctx, alarmId);
                    return;
                }
                if (!alarm.enabled) {
                    LogStore.getInstance().add(LogStore.CAT_GENERAL, "Alarm fired but disabled id=" + alarmId);
                    AlarmNotifications.cancel(ctx, alarmId);
                    return;
                }
                LogStore.getInstance().add(LogStore.CAT_GENERAL, "Alarm firing id=" + alarmId + " " + alarm.hour + ":" + alarm.minute);
                // One-shot: disable after firing. Repeating: keep enabled and reschedule next.
                if (!alarm.isRepeating()) {
                    alarm.enabled = false;
                    dao.updateAlarm(alarm);
                } else {
                    AlarmScheduler.schedule(ctx, alarm);
                }
                String timeText = String.format(java.util.Locale.US, "%02d:%02d", alarm.hour, alarm.minute);
                android.app.Notification n = AlarmNotifications.buildRinging(ctx, alarm.id, alarm.label, timeText, alarm.snoozeMinutes);
                android.app.NotificationManager nm = (android.app.NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm != null) nm.notify(AlarmNotifications.notifId(alarm.id), n);
            } catch (Exception e) {
                Log.e(TAG, "handleFire failed", e);
            } finally {
                try { if (wakeLock != null && wakeLock.isHeld()) wakeLock.release(); } catch (Exception ignored) { }
            }
        });
    }

    private void handleDismiss(Context ctx, long alarmId) {
        AlarmNotifications.cancel(ctx, alarmId);
        AlarmRingActivity.requestStop();
        EXEC.execute(() -> {
            try {
                WatchDao dao = WatchDatabase.getInstance(ctx).watchDao();
                AlarmEntity alarm = dao.getAlarmById(alarmId);
                if (alarm != null) {
                    LogStore.getInstance().add(LogStore.CAT_GENERAL, "Alarm dismissed id=" + alarmId);
                    if (alarm.isRepeating() && alarm.enabled) {
                        AlarmScheduler.schedule(ctx, alarm);
                    }
                }
            } catch (Exception e) {
                Log.e(TAG, "handleDismiss failed", e);
            }
        });
    }

    private void handleSnooze(Context ctx, long alarmId, int snoozeMin) {
        AlarmNotifications.cancel(ctx, alarmId);
        AlarmRingActivity.requestStop();
        if (snoozeMin <= 0) snoozeMin = 5;
        AlarmScheduler.scheduleSnooze(ctx, alarmId, snoozeMin);
        LogStore.getInstance().add(LogStore.CAT_GENERAL, "Alarm snoozed id=" + alarmId + " for " + snoozeMin + "m");
    }

    private void rescheduleAll(Context ctx) {
        EXEC.execute(() -> {
            try {
                WatchDao dao = WatchDatabase.getInstance(ctx).watchDao();
                List<AlarmEntity> alarms = dao.getEnabledAlarms();
                LogStore.getInstance().add(LogStore.CAT_GENERAL, "Rescheduling alarms on boot/update, count=" + alarms.size());
                for (AlarmEntity a : alarms) AlarmScheduler.schedule(ctx, a);
            } catch (Exception e) {
                Log.e(TAG, "rescheduleAll failed", e);
            }
        });
    }
}
