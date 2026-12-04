package com.m99.customwatchapp.tools;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.SystemClock;

/** In-memory countdown timer state with alarm-backed finish notification. */
public final class TimerState {
    public static final String ACTION_TIMER_FINISHED = "com.m99.customwatchapp.action.TIMER_FINISHED";
    private static final int REQ_TIMER_ALARM = 4101;

    private static long durationMs = 60_000L;
    private static long remainingMs = 60_000L;
    private static long endElapsedMs = 0L;
    private static boolean running = false;
    private static boolean finished = false;

    private TimerState() {}

    public static synchronized void setDurationMs(long ms) {
        if (running) return;
        durationMs = Math.max(1000L, ms);
        remainingMs = durationMs;
        finished = false;
    }

    public static synchronized long getDurationMs() { return durationMs; }

    public static synchronized long getRemainingMs() {
        if (running) {
            long left = endElapsedMs - SystemClock.elapsedRealtime();
            if (left <= 0L) return 0L;
            return left;
        }
        return remainingMs;
    }

    public static synchronized boolean isRunning() { return running; }
    public static synchronized boolean isFinished() { return finished; }

    public static synchronized void start(Context context) {
        if (running) return;
        long base = remainingMs > 0 ? remainingMs : durationMs;
        endElapsedMs = SystemClock.elapsedRealtime() + base;
        running = true;
        finished = false;
        scheduleAlarm(context, endElapsedMs);
    }

    public static synchronized void pause(Context context) {
        if (!running) return;
        remainingMs = Math.max(0L, endElapsedMs - SystemClock.elapsedRealtime());
        running = false;
        cancelAlarm(context);
    }

    public static synchronized void reset(Context context) {
        running = false;
        finished = false;
        remainingMs = durationMs;
        endElapsedMs = 0L;
        cancelAlarm(context);
    }

    public static synchronized boolean markFinished(Context context) {
        if (finished && !running && remainingMs <= 0L) {
            cancelAlarm(context);
            return false;
        }
        running = false;
        finished = true;
        remainingMs = 0L;
        endElapsedMs = 0L;
        cancelAlarm(context);
        return true;
    }

    public static synchronized void clearFinishedFlag() {
        if (finished) {
            finished = false;
            remainingMs = durationMs;
        }
    }

    private static void scheduleAlarm(Context context, long triggerElapsedMs) {
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        PendingIntent pi = alarmIntent(context);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerElapsedMs, pi);
        } else {
            am.setExact(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerElapsedMs, pi);
        }
    }

    private static void cancelAlarm(Context context) {
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        am.cancel(alarmIntent(context));
    }

    private static PendingIntent alarmIntent(Context context) {
        Intent i = new Intent(context, TimerAlertReceiver.class);
        i.setAction(ACTION_TIMER_FINISHED);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(context, REQ_TIMER_ALARM, i, flags);
    }

    public static String format(long ms) {
        long totalSec = Math.max(0L, (ms + 999L) / 1000L);
        long hours = totalSec / 3600L;
        long minutes = (totalSec % 3600L) / 60L;
        long seconds = totalSec % 60L;
        if (hours > 0) {
            return String.format(java.util.Locale.US, "%d:%02d:%02d", hours, minutes, seconds);
        }
        return String.format(java.util.Locale.US, "%02d:%02d", minutes, seconds);
    }
}
