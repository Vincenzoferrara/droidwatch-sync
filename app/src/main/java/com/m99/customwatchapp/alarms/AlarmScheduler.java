package com.m99.customwatchapp.alarms;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.Log;

import com.m99.customwatchapp.db.AlarmEntity;

import java.util.Calendar;

/** Schedules/cancels local watch alarms with AlarmManager. */
public final class AlarmScheduler {
    private static final String TAG = "GBW/AlarmScheduler";
    public static final String ACTION_ALARM_FIRE = "com.m99.customwatchapp.action.ALARM_FIRE";
    public static final String ACTION_ALARM_DISMISS = "com.m99.customwatchapp.action.ALARM_DISMISS";
    public static final String ACTION_ALARM_SNOOZE = "com.m99.customwatchapp.action.ALARM_SNOOZE";
    public static final String EXTRA_ALARM_ID = "alarm_id";

    private AlarmScheduler() {}

    public static void schedule(Context context, AlarmEntity alarm) {
        if (alarm == null || !alarm.enabled) return;
        long triggerAt = computeNextTriggerAt(alarm, System.currentTimeMillis());
        if (triggerAt <= 0) return;
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am == null) {
            Log.w(TAG, "AlarmManager unavailable");
            return;
        }
        PendingIntent pi = firePendingIntent(context, alarm.id);
        Intent showIntent = new Intent(context, AlarmListActivity.class);
        showIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent showPi = PendingIntent.getActivity(context, (int) (alarm.id & 0x7fffffff), showIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | immutableFlag());
        AlarmManager.AlarmClockInfo info = new AlarmManager.AlarmClockInfo(triggerAt, showPi);
        try {
            am.setAlarmClock(info, pi);
            Log.i(TAG, "Scheduled alarm id=" + alarm.id + " at " + triggerAt);
        } catch (Exception e) {
            Log.e(TAG, "setAlarmClock failed, falling back", e);
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi);
                } else {
                    am.setExact(AlarmManager.RTC_WAKEUP, triggerAt, pi);
                }
            } catch (Exception e2) {
                Log.e(TAG, "fallback schedule failed", e2);
            }
        }
    }

    public static void cancel(Context context, long alarmId) {
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        try {
            am.cancel(firePendingIntent(context, alarmId));
            Log.i(TAG, "Cancelled alarm id=" + alarmId);
        } catch (Exception e) {
            Log.w(TAG, "cancel failed id=" + alarmId, e);
        }
    }

    public static void scheduleSnooze(Context context, long alarmId, int snoozeMinutes) {
        if (snoozeMinutes <= 0) snoozeMinutes = 5;
        long triggerAt = System.currentTimeMillis() + snoozeMinutes * 60_000L;
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        PendingIntent pi = firePendingIntent(context, alarmId);
        Intent showIntent = new Intent(context, AlarmListActivity.class);
        showIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent showPi = PendingIntent.getActivity(context, (int) (alarmId & 0x7fffffff), showIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | immutableFlag());
        try {
            am.setAlarmClock(new AlarmManager.AlarmClockInfo(triggerAt, showPi), pi);
            Log.i(TAG, "Scheduled snooze id=" + alarmId + " in " + snoozeMinutes + "m");
        } catch (Exception e) {
            Log.e(TAG, "snooze schedule failed", e);
        }
    }

    public static PendingIntent firePendingIntent(Context context, long alarmId) {
        Intent i = new Intent(context, AlarmReceiver.class);
        i.setAction(ACTION_ALARM_FIRE);
        i.putExtra(EXTRA_ALARM_ID, alarmId);
        i.setData(android.net.Uri.parse("gbwalarm://" + alarmId));
        return PendingIntent.getBroadcast(context, (int) (alarmId & 0x7fffffff), i,
                PendingIntent.FLAG_UPDATE_CURRENT | immutableFlag());
    }

    public static long computeNextTriggerAt(AlarmEntity alarm, long now) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(now);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        cal.set(Calendar.HOUR_OF_DAY, alarm.hour);
        cal.set(Calendar.MINUTE, alarm.minute);

        if (!alarm.isRepeating()) {
            long t = cal.getTimeInMillis();
            if (t <= now) t += 24L * 60 * 60 * 1000;
            return t;
        }

        Calendar probe = (Calendar) cal.clone();
        if (probe.getTimeInMillis() <= now) {
            probe.add(Calendar.DAY_OF_YEAR, 1);
        }
        for (int i = 0; i < 8; i++) {
            int dayBit = calendarDayToBit(probe.get(Calendar.DAY_OF_WEEK));
            if (alarm.repeatsOnDay(dayBit)) {
                long t = probe.getTimeInMillis();
                if (t > now) return t;
            }
            probe.add(Calendar.DAY_OF_YEAR, 1);
        }
        long t = cal.getTimeInMillis();
        if (t <= now) t += 24L * 60 * 60 * 1000;
        return t;
    }

    /** Calendar.DAY_OF_WEEK (Sun=1..Sat=7) -> bit 0=Mon..6=Sun. */
    public static int calendarDayToBit(int calendarDayOfWeek) {
        switch (calendarDayOfWeek) {
            case Calendar.MONDAY: return 0;
            case Calendar.TUESDAY: return 1;
            case Calendar.WEDNESDAY: return 2;
            case Calendar.THURSDAY: return 3;
            case Calendar.FRIDAY: return 4;
            case Calendar.SATURDAY: return 5;
            case Calendar.SUNDAY: return 6;
            default: return 0;
        }
    }

    public static String daysMaskLabel(int daysMask) {
        if (daysMask == 0) return "Once";
        String[] names = {"Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"};
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 7; i++) {
            if ((daysMask & (1 << i)) != 0) {
                if (sb.length() > 0) sb.append(' ');
                sb.append(names[i]);
            }
        }
        return sb.length() == 0 ? "Once" : sb.toString();
    }

    private static int immutableFlag() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0;
    }
}
