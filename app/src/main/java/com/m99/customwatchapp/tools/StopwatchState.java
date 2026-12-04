package com.m99.customwatchapp.tools;

import android.os.SystemClock;

import java.util.ArrayList;
import java.util.List;

/** In-memory stopwatch state shared across activity recreations. */
public final class StopwatchState {
    private static boolean running;
    private static long startElapsedMs;
    private static long accumulatedMs;
    private static final List<Long> laps = new ArrayList<>();

    private StopwatchState() {}

    public static synchronized void start() {
        if (running) return;
        startElapsedMs = SystemClock.elapsedRealtime();
        running = true;
    }

    public static synchronized void stop() {
        if (!running) return;
        accumulatedMs += SystemClock.elapsedRealtime() - startElapsedMs;
        running = false;
    }

    public static synchronized void reset() {
        running = false;
        startElapsedMs = 0L;
        accumulatedMs = 0L;
        laps.clear();
    }

    public static synchronized long lap() {
        long total = getElapsedMs();
        laps.add(0, total);
        return total;
    }

    public static synchronized long getElapsedMs() {
        long total = accumulatedMs;
        if (running) {
            total += SystemClock.elapsedRealtime() - startElapsedMs;
        }
        return total;
    }

    public static synchronized boolean isRunning() { return running; }

    public static synchronized List<Long> getLaps() {
        return new ArrayList<>(laps);
    }

    public static String format(long ms) {
        long totalSec = ms / 1000L;
        long minutes = totalSec / 60L;
        long seconds = totalSec % 60L;
        long centis = (ms % 1000L) / 10L;
        if (minutes >= 60) {
            long hours = minutes / 60L;
            minutes = minutes % 60L;
            return String.format(java.util.Locale.US, "%d:%02d:%02d.%02d", hours, minutes, seconds, centis);
        }
        return String.format(java.util.Locale.US, "%02d:%02d.%02d", minutes, seconds, centis);
    }
}
