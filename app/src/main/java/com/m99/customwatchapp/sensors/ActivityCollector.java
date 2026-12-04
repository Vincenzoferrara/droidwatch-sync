package com.m99.customwatchapp.sensors;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.util.Log;

import com.m99.customwatchapp.db.ActivitySessionEntity;
import com.m99.customwatchapp.db.WatchDao;
import com.m99.customwatchapp.debug.LogStore;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;

/**
 * Lightweight on-device activity recognition (API 27, no Play Services dependency).
 *
 * <p>Uses accelerometer magnitude/variance over sliding windows to classify
 * still/walking/running/unknown. Emits activity sessions with start/end via
 * SensorReading (sensor="activity") so they flow through the existing DB/outbox/sync pipeline.
 *
 * <p>Limitations: heuristic only, not medical-grade, tuned conservatively; may misclassify
 * on wrist-worn devices or unusual motion. Accelerometer samples are NOT sent to GB.
 */
public class ActivityCollector implements SensorCollector, SensorEventListener {
    private static final String TAG = "GBW/Activity";

    public static final String SENSOR_ACTIVITY = "activity";
    public static final String TYPE_STILL = "still";
    public static final String TYPE_WALKING = "walking";
    public static final String TYPE_RUNNING = "running";
    public static final String TYPE_UNKNOWN = "unknown";

    private static final long WINDOW_MS = 5_000L;
    private static final int MIN_WINDOWS_FOR_TRANSITION = 2;
    private static final long MIN_SESSION_MS = 10_000L;
    private static final long MIN_EMIT_GAP_MS = 1_000L;

    // Heuristic thresholds on m/s^2 magnitude stats over a window.
    private static final float STILL_VAR_MAX = 0.30f;
    private static final float WALK_VAR_MIN = 0.30f;
    private static final float WALK_VAR_MAX = 6.0f;
    private static final float RUN_VAR_MIN = 6.0f;

    private final SensorManager sensorManager;
    private final Sensor accelerometer;
    private final SensorManagerCollector.ReadingListener listener;
    private final WatchDao dao;
    private final ExecutorService io;

    private boolean started = false;

    private final Object windowLock = new Object();
    private long windowStartMs = 0L;
    private int windowCount = 0;
    private double windowSum = 0d;
    private double windowSumSq = 0d;

    private String candidateType = TYPE_UNKNOWN;
    private int candidateWindows = 0;
    private String stableType = TYPE_UNKNOWN;
    private long stableSinceMs = 0L;
    private long lastEmitMs = 0L;

    public ActivityCollector(Context context, SensorManagerCollector.ReadingListener listener, WatchDao dao, ExecutorService io) {
        this.sensorManager = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
        this.accelerometer = sensorManager != null ? sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) : null;
        this.listener = listener;
        this.dao = dao;
        this.io = io;
    }

    @Override
    public String getSourceName() {
        return "derived_accel";
    }

    @Override
    public List<SensorCapability> getCapabilities() {
        List<SensorCapability> caps = new ArrayList<>();
        if (accelerometer != null) {
            caps.add(new SensorCapability(SENSOR_ACTIVITY, true, true, true, true, getSourceName()));
        } else {
            caps.add(SensorCapability.unsupported(SENSOR_ACTIVITY));
        }
        return caps;
    }

    @Override
    public boolean hasAnySupportedCapability() {
        return accelerometer != null;
    }

    @Override
    public void requestRefresh() {
        Log.i(TAG, "Refresh requested");
        LogStore.getInstance().add(LogStore.CAT_ACTIVITY, "ActivityCollector: refresh requested");
        if (accelerometer == null) {
            LogStore.getInstance().add(LogStore.CAT_ACTIVITY, "ActivityCollector: unsupported (no accelerometer)");
            return;
        }
        if (!started) {
            LogStore.getInstance().add(LogStore.CAT_ACTIVITY, "ActivityCollector: not started");
            return;
        }
        String st = stableType;
        long since = stableSinceMs;
        String cand = candidateType;
        int candW = candidateWindows;
        String msg = "ActivityCollector: stable=" + st + " since=" + since + " candidate=" + cand + " windows=" + candW;
        Log.i(TAG, "Refresh state " + msg);
        LogStore.getInstance().add(LogStore.CAT_ACTIVITY, msg);
        if (io != null && dao != null) {
            io.execute(() -> {
                try {
                    ActivitySessionEntity open = dao.getOpenActivitySession();
                    if (open != null) {
                        String openMsg = "ActivityCollector: open session id=" + open.id + " type=" + open.type + " startTs=" + open.startTs;
                        Log.i(TAG, "Refresh: " + openMsg);
                        LogStore.getInstance().add(LogStore.CAT_ACTIVITY, openMsg);
                    } else {
                        LogStore.getInstance().add(LogStore.CAT_ACTIVITY, "ActivityCollector: no open activity session");
                    }
                } catch (Exception e) {
                    Log.w(TAG, "Refresh DB check failed", e);
                    LogStore.getInstance().add(LogStore.CAT_ACTIVITY, "ActivityCollector: refresh failed: " + e.getMessage());
                }
            });
        }
    }

    @Override
    public void start() {
        if (started || accelerometer == null || sensorManager == null) return;
        started = true;
        resetWindows();
        stableType = TYPE_UNKNOWN;
        stableSinceMs = System.currentTimeMillis();
        candidateType = TYPE_UNKNOWN;
        candidateWindows = 0;
        sensorManager.registerListener(this, accelerometer, SensorManager.SENSOR_DELAY_NORMAL);
        Log.i(TAG, "ActivityCollector started (accel=" + accelerometer.getName() + ")");
    }

    @Override
    public void stop() {
        started = false;
        if (sensorManager != null) {
            try { sensorManager.unregisterListener(this); } catch (Exception ignored) { }
        }
        long now = System.currentTimeMillis();
        closeOpenSession(now, stableType, 0.3d, "collector_stop");
        Log.i(TAG, "ActivityCollector stopped");
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (!started || event == null || event.values == null || event.values.length < 3) return;
        float x = event.values[0];
        float y = event.values[1];
        float z = event.values[2];
        double mag = Math.sqrt(x * x + y * y + z * z);
        long now = System.currentTimeMillis();

        String windowType = null;
        double windowConfidence = 0d;
        synchronized (windowLock) {
            if (windowStartMs == 0L) windowStartMs = now;
            windowCount++;
            windowSum += mag;
            windowSumSq += mag * mag;
            if (now - windowStartMs >= WINDOW_MS) {
                double mean = windowSum / Math.max(1, windowCount);
                double var = (windowSumSq / Math.max(1, windowCount)) - (mean * mean);
                if (var < 0d) var = 0d;
                windowType = classify((float) var, (float) mean);
                windowConfidence = confidenceFor(windowType, (float) var);
                windowStartMs = now;
                windowCount = 0;
                windowSum = 0d;
                windowSumSq = 0d;
            }
        }
        if (windowType != null) {
            handleWindowClassification(windowType, windowConfidence, now);
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
        // no-op
    }

    private void resetWindows() {
        synchronized (windowLock) {
            windowStartMs = 0L;
            windowCount = 0;
            windowSum = 0d;
            windowSumSq = 0d;
        }
    }

    private String classify(float variance, float mean) {
        // mean is kept for future tuning; variance is the primary heuristic here.
        if (variance <= STILL_VAR_MAX) return TYPE_STILL;
        if (variance >= RUN_VAR_MIN) return TYPE_RUNNING;
        if (variance >= WALK_VAR_MIN) return TYPE_WALKING;
        return TYPE_UNKNOWN;
    }

    private double confidenceFor(String type, float variance) {
        if (TYPE_STILL.equals(type)) return variance <= 0.10f ? 0.75d : 0.55d;
        if (TYPE_RUNNING.equals(type)) return variance >= 12.0f ? 0.75d : 0.55d;
        if (TYPE_WALKING.equals(type)) return 0.60d;
        return 0.30d;
    }

    private void handleWindowClassification(String type, double confidence, long now) {
        if (type == null) return;
        if (type.equals(candidateType)) {
            candidateWindows++;
        } else {
            candidateType = type;
            candidateWindows = 1;
        }
        if (candidateWindows < MIN_WINDOWS_FOR_TRANSITION) return;
        if (type.equals(stableType)) return;
        if (stableSinceMs > 0 && (now - stableSinceMs) < MIN_SESSION_MS && !TYPE_UNKNOWN.equals(stableType)) {
            // Avoid flapping: keep current stable session unless it has lasted long enough.
            return;
        }
        String previous = stableType;
        long previousStart = stableSinceMs;
        stableType = type;
        stableSinceMs = now;

        if (!TYPE_UNKNOWN.equals(previous) && previousStart > 0) {
            closeOpenSession(now, previous, confidence, "transition_to_" + type);
        }
        if (!TYPE_UNKNOWN.equals(type)) {
            openSession(type, now, confidence);
        }
    }

    private void openSession(String type, long startTs, double confidence) {
        io.execute(() -> {
            try {
                ActivitySessionEntity open = dao.getOpenActivitySession();
                if (open != null) {
                    // Close stale open session defensively.
                    dao.closeActivitySession(open.id, startTs, open.confidence, "auto_closed_on_new_start");
                }
                ActivitySessionEntity s = new ActivitySessionEntity();
                s.type = type;
                s.startTs = startTs;
                s.endTs = 0L;
                s.confidence = confidence;
                s.source = getSourceName();
                s.state = "open";
                s.notes = "heuristic_accel_v1";
                long id = dao.insertActivitySession(s);
                Log.i(TAG, "Activity start id=" + id + " type=" + type);
                emitSessionReading(id, type, startTs, null, confidence, "start");
            } catch (Exception e) {
                Log.w(TAG, "openSession failed", e);
            }
        });
    }

    private void closeOpenSession(long endTs, String expectedType, double confidence, String reason) {
        io.execute(() -> {
            try {
                ActivitySessionEntity open = expectedType != null ? dao.getOpenActivitySessionByType(expectedType) : null;
                if (open == null) open = dao.getOpenActivitySession();
                if (open == null) return;
                long duration = Math.max(0L, endTs - open.startTs);
                if (duration < MIN_SESSION_MS && "collector_stop".equals(reason)) {
                    // Drop very short session on stop to reduce noise.
                    dao.closeActivitySession(open.id, endTs, confidence, reason + ";dropped_short");
                    Log.i(TAG, "Dropped short activity session id=" + open.id + " durMs=" + duration);
                    return;
                }
                dao.closeActivitySession(open.id, endTs, confidence, reason);
                Log.i(TAG, "Activity end id=" + open.id + " type=" + open.type + " durMs=" + duration);
                emitSessionReading(open.id, open.type, open.startTs, endTs, confidence, "end");
            } catch (Exception e) {
                Log.w(TAG, "closeOpenSession failed", e);
            }
        });
    }

    private void emitSessionReading(long sessionId, String type, long startTs, Long endTs, double confidence, String state) {
        long now = System.currentTimeMillis();
        if (now - lastEmitMs < MIN_EMIT_GAP_MS) {
            // avoid tight emission loops; session is already in DB
        }
        lastEmitMs = now;
        if (listener == null) return;
        try {
            SensorReading r = new SensorReading();
            r.sensor = SENSOR_ACTIVITY;
            r.ts = endTs != null ? endTs.longValue() : startTs;
            r.valueText = type;
            r.unit = "activity";
            r.accuracy = "unknown";
            r.confidence = confidence;
            r.source = getSourceName();
            r.quality = "estimated";
            r.state = state;
            r.startTs = startTs;
            r.endTs = endTs;
            if (endTs != null) r.durationMs = Math.max(0L, endTs.longValue() - startTs);
            JSONObject raw = new JSONObject();
            raw.put("session_id", sessionId);
            raw.put("type", type);
            raw.put("start_ts", startTs);
            if (endTs != null) raw.put("end_ts", endTs.longValue());
            if (r.durationMs != null) raw.put("duration_ms", r.durationMs.longValue());
            raw.put("state", state);
            raw.put("confidence", confidence);
            raw.put("source", getSourceName());
            raw.put("algorithm", "accel_variance_v1");
            r.raw = raw;
            listener.onReading(r);
        } catch (Exception e) {
            Log.w(TAG, "emitSessionReading failed", e);
        }
    }
}
