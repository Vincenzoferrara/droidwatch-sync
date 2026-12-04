package com.m99.customwatchapp.sensors;

import com.m99.customwatchapp.debug.LogStore;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Small reusable helper for poll/cached collectors (not for true hardware sampling like HR/SpO2 windows).
 * Handles: configurable interval (30s-86400s), charging pause skip, safe scheduler lifecycle,
 * requestRefresh bypass, and optional min-emit throttle.
 */
public class PollingCollectorSupport {
    public static final int MIN_INTERVAL_SEC = 30;
    public static final int DEFAULT_INTERVAL_SEC = 60;
    public static final int MAX_INTERVAL_SEC = 86400;

    public interface PollAction {
        void poll() throws Exception;
    }

    private final String tag;
    private final String logCat;
    private final String threadName;
    private final long minEmitIntervalMs;
    private final PollAction action;
    private final AtomicBoolean started = new AtomicBoolean(false);

    private volatile int intervalSec = DEFAULT_INTERVAL_SEC;
    private volatile boolean charging = false;
    private volatile long lastEmitMs = 0L;
    private ScheduledExecutorService scheduler;
    private ScheduledFuture<?> pollFuture;

    public PollingCollectorSupport(String tag, String logCat, String threadName, long minEmitIntervalMs, PollAction action) {
        this.tag = tag;
        this.logCat = logCat != null ? logCat : LogStore.CAT_SENSOR;
        this.threadName = threadName;
        this.minEmitIntervalMs = Math.max(0L, minEmitIntervalMs);
        this.action = action;
    }

    public static int clampIntervalSec(int sec) {
        if (sec < MIN_INTERVAL_SEC) return MIN_INTERVAL_SEC;
        if (sec > MAX_INTERVAL_SEC) return MAX_INTERVAL_SEC;
        return sec;
    }

    public synchronized void start(long initialDelaySec) {
        if (!started.compareAndSet(false, true)) {
            if (scheduler == null || scheduler.isShutdown()) {
                // recreate below
            } else {
                return;
            }
        }
        ensureSchedulerLocked();
        scheduleLocked(initialDelaySec);
    }

    public synchronized void stop() {
        if (!started.compareAndSet(true, false)) return;
        ScheduledFuture<?> f = pollFuture;
        pollFuture = null;
        if (f != null) f.cancel(false);
        ScheduledExecutorService exec = scheduler;
        scheduler = null;
        if (exec != null) exec.shutdownNow();
    }

    public boolean isStarted() { return started.get(); }

    public void setCharging(boolean charging) {
        boolean was = this.charging;
        this.charging = charging;
        if (was != charging) {
            LogStore.getInstance().add(logCat,
                    tag + ": charging=" + charging + " (poll/cached source; polling "
                            + (charging ? "paused" : "resumed") + ", no motion-pause)");
        }
    }

    public boolean isCharging() { return charging; }

    public synchronized void setIntervalSec(int sec) {
        int clamped = clampIntervalSec(sec);
        int prev = this.intervalSec;
        this.intervalSec = clamped;
        if (prev != clamped) {
            LogStore.getInstance().add(logCat, tag + ": intervalSec=" + clamped);
            if (started.get()) {
                scheduleLocked(clamped);
            }
        }
    }

    public int getIntervalSec() { return intervalSec; }

    /** Bypasses charging is NOT bypassed - charging still skips polling. Throttle is bypassed. */
    public void requestRefresh() {
        lastEmitMs = 0L;
        pollSafe("refresh");
    }

    public boolean shouldEmit(long now, boolean changed) {
        if (changed) return true;
        return minEmitIntervalMs <= 0L || (now - lastEmitMs) >= minEmitIntervalMs;
    }

    public void markEmitted(long now) {
        lastEmitMs = now;
    }

    public void resetEmitThrottle() {
        lastEmitMs = 0L;
    }

    public void pollSafe(String reason) {
        try {
            if (charging) {
                LogStore.getInstance().add(logCat,
                        tag + ": charging, polling skipped (" + reason + ", cached/poll source; no motion-pause)");
                return;
            }
            action.poll();
        } catch (Throwable t) {
            LogStore.getInstance().add(logCat, tag + ": poll failed (" + reason + "): " + t.getMessage());
        }
    }

    private void ensureSchedulerLocked() {
        if (scheduler != null && !scheduler.isShutdown()) return;
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, threadName);
            t.setDaemon(true);
            return t;
        });
    }

    private void scheduleLocked(long initialDelaySec) {
        ensureSchedulerLocked();
        ScheduledFuture<?> f = pollFuture;
        pollFuture = null;
        if (f != null) f.cancel(false);
        if (scheduler == null || scheduler.isShutdown()) return;
        pollFuture = scheduler.scheduleWithFixedDelay(() -> pollSafe("scheduled"),
                Math.max(0L, initialDelaySec), Math.max(MIN_INTERVAL_SEC, intervalSec), TimeUnit.SECONDS);
    }
}
