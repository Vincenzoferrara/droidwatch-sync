package com.m99.customwatchapp.sensors;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;

import com.m99.customwatchapp.debug.LogStore;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Lightweight on-device sleep detector (heuristic, NOT medical-grade).
 *
 * <p>Approach: accelerometer actigraphy without Google Play Services.
 * - Registers TYPE_ACCELEROMETER at low rate and computes movement magnitude per epoch.
 * - Classifies epochs as STILL/MOVING using a conservative threshold.
 * - A sleep session starts after sustained stillness; ends after sustained movement.
 * - Emits sleep_stage samples (sensor="sleep_stage") with duration and stage.
 *
 * <p>Limitations: heuristic estimate only; no polysomnography/clinical validation;
 * stage granularity is coarse (AWAKE/LIGHT_SLEEP/DEEP_SLEEP by movement intensity);
 * may misclassify quiet wakefulness as sleep or restless sleep as wake.
 * Accelerometer data is processed locally only - never sent to GB.
 */
public class SleepCollector implements SensorCollector, SensorEventListener {
    private static final String TAG = "GBW/Sleep";

    // Stage codes follow Gadgetbridge ActivityKind conventions for easy mapping.
    public static final int STAGE_AWAKE_SLEEP = 0x02000000;
    public static final int STAGE_LIGHT_SLEEP = 0x00000002;
    public static final int STAGE_DEEP_SLEEP  = 0x00000004;
    public static final String SENSOR = "sleep_stage";

    private static final long EPOCH_MS = 60_000L;
    private static final float MOVEMENT_THRESHOLD = 0.25f; // m/s^2 magnitude delta avg, conservative
    private static final float DEEP_STILL_THRESHOLD = 0.08f;
    private static final int STILL_EPOCHS_TO_START = 20;   // 20 min stillness before sleep start
    private static final int MOVE_EPOCHS_TO_END = 5;       // 5 min movement before sleep end
    private static final int MIN_SESSION_MS = 15 * 60_000; // ignore sessions shorter than 15 min

    private final Context context;
    private final SensorManager sensorManager;
    private final SensorManagerCollector.ReadingListener listener;
    private final Sensor accelerometer;
    private final boolean supported;

    private HandlerThread handlerThread;
    private Handler handler;
    private boolean started = false;

    // Epoch accumulators - accessed only on handler thread
    private double sumMagnitude = 0;
    private double sumMagnitudeSq = 0;
    private int sampleCount = 0;

    // Sleep state machine - accessed only on handler thread
    private boolean sleeping = false;
    private int consecutiveStill = 0;
    private int consecutiveMove = 0;
    private long currentStageStartMs = 0;
    private int currentStage = STAGE_AWAKE_SLEEP;
    private long sessionStartMs = 0;
    private int deepStillEpochs = 0;

    public SleepCollector(Context context, SensorManagerCollector.ReadingListener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
        this.sensorManager = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
        Sensor acc = null;
        if (sensorManager != null) {
            acc = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        }
        this.accelerometer = acc;
        this.supported = acc != null;
        Log.i(TAG, "SleepCollector init supported=" + supported
                + (acc != null ? " name=" + acc.getName() : " (no accelerometer)"));
    }

    @Override
    public String getSourceName() {
        return "derived";
    }

    @Override
    public List<SensorCapability> getCapabilities() {
        List<SensorCapability> caps = new ArrayList<>();
        if (supported) {
            caps.add(new SensorCapability("sleep", true, false, true, true, getSourceName()));
            caps.add(new SensorCapability(SENSOR, true, false, true, true, getSourceName()));
        } else {
            caps.add(new SensorCapability("sleep", false, false, false, true, getSourceName()));
            caps.add(SensorCapability.unsupported(SENSOR));
        }
        return caps;
    }

    @Override
    public boolean hasAnySupportedCapability() {
        return supported;
    }

    @Override
    public void requestRefresh() {
        Log.i(TAG, "Refresh requested");
        LogStore.getInstance().add(LogStore.CAT_SLEEP, "SleepCollector: refresh requested");
        if (!supported) {
            LogStore.getInstance().add(LogStore.CAT_SLEEP, "SleepCollector: unsupported (no accelerometer)");
            return;
        }
        if (!started) {
            LogStore.getInstance().add(LogStore.CAT_SLEEP, "SleepCollector: not started, cannot evaluate state");
            return;
        }
        Handler h = handler;
        if (h == null) {
            LogStore.getInstance().add(LogStore.CAT_SLEEP, "SleepCollector: handler unavailable, cannot evaluate state");
            return;
        }
        h.post(() -> {
            try {
                long now = System.currentTimeMillis();
                String stateMsg = "SleepCollector: sleeping=" + sleeping
                        + " stage=" + (sleeping ? stageName(currentStage) : "none")
                        + " stillEpochs=" + consecutiveStill
                        + " moveEpochs=" + consecutiveMove;
                Log.i(TAG, "Refresh state: " + stateMsg);
                LogStore.getInstance().add(LogStore.CAT_SLEEP, stateMsg);
                if (sleeping && currentStageStartMs > 0 && listener != null) {
                    long durationMs = Math.max(0L, now - currentStageStartMs);
                    SensorReading r = new SensorReading();
                    r.sensor = SENSOR;
                    r.ts = currentStageStartMs;
                    r.valueNum = (double) currentStage;
                    r.valueText = stageName(currentStage);
                    r.unit = "stage";
                    r.accuracy = "unknown";
                    r.confidence = 0.4;
                    r.source = getSourceName();
                    r.quality = "estimated";
                    try {
                        JSONObject raw = new JSONObject();
                        raw.put("stage_code", currentStage);
                        raw.put("stage_name", stageName(currentStage));
                        raw.put("duration_sec", durationMs / 1000L);
                        raw.put("end_ts", now);
                        raw.put("heuristic", "accelerometer_actigraphy_v1");
                        raw.put("refresh", true);
                        raw.put("medical_grade", false);
                        r.raw = raw;
                    } catch (Exception ignored) { }
                    listener.onReading(r);
                    LogStore.getInstance().add(LogStore.CAT_SLEEP, "SleepCollector: emitted refresh snapshot stage=" + stageName(currentStage));
                } else if (!sleeping) {
                    LogStore.getInstance().add(LogStore.CAT_SLEEP, "SleepCollector: no active sleep session");
                }
            } catch (Exception e) {
                Log.w(TAG, "Refresh failed", e);
                LogStore.getInstance().add(LogStore.CAT_SLEEP, "SleepCollector: refresh failed: " + e.getMessage());
            }
        });
    }

    @Override
    public synchronized void start() {
        if (started || !supported) return;
        handlerThread = new HandlerThread("gbw-sleep");
        handlerThread.start();
        handler = new Handler(handlerThread.getLooper());
        resetEpoch();
        started = true;
        sensorManager.registerListener(this, accelerometer, SensorManager.SENSOR_DELAY_NORMAL, handler);
        handler.postDelayed(epochRunnable, EPOCH_MS);
        Log.i(TAG, "SleepCollector started");
    }

    @Override
    public synchronized void stop() {
        if (!started) return;
        started = false;
        try {
            if (sensorManager != null) sensorManager.unregisterListener(this);
        } catch (Exception ignored) { }
        if (handler != null) {
            handler.removeCallbacksAndMessages(null);
            // Flush current stage on handler thread before quitting
            Handler h = handler;
            h.post(() -> {
                try { finishCurrentStage(System.currentTimeMillis(), true); } catch (Exception ignored) { }
                try { h.getLooper().quitSafely(); } catch (Exception ignored) { }
            });
        }
        handler = null;
        handlerThread = null;
        Log.i(TAG, "SleepCollector stopped");
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event == null || event.values == null || event.values.length < 3) return;
        float x = event.values[0], y = event.values[1], z = event.values[2];
        double mag = Math.sqrt(x * x + y * y + z * z);
        // We track deviation from gravity (~9.81) as movement proxy
        double movement = Math.abs(mag - SensorManager.GRAVITY_EARTH);
        sumMagnitude += movement;
        sumMagnitudeSq += movement * movement;
        sampleCount++;
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
        // no-op
    }

    private final Runnable epochRunnable = new Runnable() {
        @Override
        public void run() {
            try {
                processEpoch();
            } catch (Exception e) {
                Log.w(TAG, "Epoch processing failed", e);
            } finally {
                if (started && handler != null) handler.postDelayed(this, EPOCH_MS);
            }
        }
    };

    private void processEpoch() {
        long now = System.currentTimeMillis();
        double avgMovement = sampleCount > 0 ? (sumMagnitude / sampleCount) : 0;
        boolean still = sampleCount == 0 || avgMovement < MOVEMENT_THRESHOLD;
        boolean deepStill = sampleCount == 0 || avgMovement < DEEP_STILL_THRESHOLD;
        resetEpoch();

        if (still) {
            consecutiveStill++;
            consecutiveMove = 0;
            if (deepStill) deepStillEpochs++;
        } else {
            consecutiveMove++;
            consecutiveStill = 0;
            deepStillEpochs = 0;
        }

        if (!sleeping) {
            if (consecutiveStill >= STILL_EPOCHS_TO_START) {
                // Sleep started retroactively at the beginning of the still streak
                sleeping = true;
                sessionStartMs = now - (consecutiveStill * EPOCH_MS);
                currentStage = deepStill ? STAGE_DEEP_SLEEP : STAGE_LIGHT_SLEEP;
                currentStageStartMs = sessionStartMs;
                deepStillEpochs = consecutiveStill;
                Log.i(TAG, "Sleep session started (heuristic) at " + sessionStartMs);
            }
            return;
        }

        // Sleeping: determine current stage
        int newStage = deepStill ? STAGE_DEEP_SLEEP : (still ? STAGE_LIGHT_SLEEP : STAGE_AWAKE_SLEEP);
        if (consecutiveMove >= MOVE_EPOCHS_TO_END) {
            // Session ended: close current stage and emit session
            finishCurrentStage(now - (consecutiveMove * EPOCH_MS), false);
            finalizeSession(now - (consecutiveMove * EPOCH_MS));
            sleeping = false;
            consecutiveMove = 0;
            consecutiveStill = 0;
            deepStillEpochs = 0;
            return;
        }

        if (newStage != currentStage) {
            finishCurrentStage(now, false);
            currentStage = newStage;
            currentStageStartMs = now;
        }
    }

    private void finishCurrentStage(long endMs, boolean forceFlush) {
        if (!sleeping || currentStageStartMs <= 0) return;
        long durationMs = endMs - currentStageStartMs;
        if (durationMs < EPOCH_MS && !forceFlush) return;
        if (durationMs <= 0) return;
        emitStage(currentStageStartMs, durationMs, currentStage, forceFlush);
        currentStageStartMs = endMs;
    }

    private void finalizeSession(long endMs) {
        if (sessionStartMs <= 0) return;
        long durationMs = endMs - sessionStartMs;
        if (durationMs < MIN_SESSION_MS) {
            Log.i(TAG, "Sleep session discarded (too short): " + (durationMs / 1000) + "s");
            sessionStartMs = 0;
            return;
        }
        Log.i(TAG, "Sleep session finalized duration_s=" + (durationMs / 1000));
        // Session summary as a separate sample (sleep sensor) for easy display/sync.
        emitSessionSummary(sessionStartMs, endMs, durationMs);
        sessionStartMs = 0;
    }

    private void emitStage(long startMs, long durationMs, int stage, boolean flushing) {
        if (listener == null) return;
        SensorReading r = new SensorReading();
        r.sensor = SENSOR;
        r.ts = startMs;
        r.valueNum = (double) stage;
        r.valueText = stageName(stage);
        r.unit = "stage";
        r.accuracy = "unknown";
        r.confidence = 0.4; // heuristic - low confidence
        r.source = getSourceName();
        r.quality = "estimated";
        try {
            JSONObject raw = new JSONObject();
            raw.put("stage_code", stage);
            raw.put("stage_name", stageName(stage));
            raw.put("duration_sec", durationMs / 1000L);
            raw.put("end_ts", startMs + durationMs);
            raw.put("heuristic", "accelerometer_actigraphy_v1");
            raw.put("flushing", flushing);
            raw.put("medical_grade", false);
            r.raw = raw;
        } catch (Exception ignored) { }
        try {
            listener.onReading(r);
        } catch (Exception e) {
            Log.w(TAG, "Failed to emit sleep stage", e);
        }
    }

    private void emitSessionSummary(long startMs, long endMs, long durationMs) {
        if (listener == null) return;
        SensorReading r = new SensorReading();
        r.sensor = "sleep";
        r.ts = startMs;
        r.valueNum = (double) (durationMs / 1000L);
        r.unit = "sec";
        r.accuracy = "unknown";
        r.confidence = 0.4;
        r.source = getSourceName();
        r.quality = "estimated";
        try {
            JSONObject raw = new JSONObject();
            raw.put("start_ts", startMs);
            raw.put("end_ts", endMs);
            raw.put("duration_sec", durationMs / 1000L);
            raw.put("heuristic", "accelerometer_actigraphy_v1");
            raw.put("medical_grade", false);
            r.raw = raw;
        } catch (Exception ignored) { }
        try {
            listener.onReading(r);
        } catch (Exception e) {
            Log.w(TAG, "Failed to emit sleep session", e);
        }
    }

    private void resetEpoch() {
        sumMagnitude = 0;
        sumMagnitudeSq = 0;
        sampleCount = 0;
    }

    private static String stageName(int stage) {
        if (stage == STAGE_DEEP_SLEEP) return "deep_sleep";
        if (stage == STAGE_LIGHT_SLEEP) return "light_sleep";
        if (stage == STAGE_AWAKE_SLEEP) return "awake_sleep";
        return "unknown";
    }
}
