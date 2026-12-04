package com.m99.customwatchapp.sensors;

import android.content.Context;
import android.content.SharedPreferences;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;

import com.m99.customwatchapp.debug.LogStore;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Skeleton collector based on Android SensorManager.
 * Detects available sensors and can emit normalized SensorReading objects.
 * Source: sensor_manager.
 */
public class SensorManagerCollector implements SensorCollector, SensorEventListener {
    private static final String TAG = "GBW/SensorMgr";

    public interface ReadingListener {
        void onReading(SensorReading reading);
    }

    private final SensorManager sensorManager;
    private final ReadingListener listener;
    private final Map<Integer, String> sensorTypeToName = new LinkedHashMap<>();
    /** Sensors detected but NOT collected/persisted as health data (capability/debug visibility only). */
    private final Map<Integer, String> debugOnlyTypeToName = new LinkedHashMap<>();
    private final List<Sensor> activeSensors = new ArrayList<>();
    private final Map<String, Long> lastEmitMs = new java.util.HashMap<>();
    /** Last-seen values for debug-only sensors (no DB persistence). */
    private final Map<String, String> debugLastValues = new java.util.HashMap<>();
    private final Map<String, Long> lastDebugLogMs = new java.util.HashMap<>();
    private static final long MIN_DEBUG_LOG_MS = 30_000L;
    private boolean started = false;

    private volatile long hrIntervalMs = 60000L;
    private static final long MIN_STEPS_MS = 30000L;
    private static final long MIN_TEMP_MS = 60000L;
    private static final long MIN_DEFAULT_MS = 5000L;
    private static final long HR_DIAG_LOG_MS = 30_000L;
    /** HR/SpO2 are sampled in a short window then unregistered to save battery. */
    private static final long HR_SAMPLE_WINDOW_MS = 15_000L;
    private static final long MIN_HR_INTERVAL_MS = 30_000L;
    private volatile long lastHrDiagMs = 0L;
    private volatile int hrReceivedCount = 0;
    private volatile int hrEmittedCount = 0;
    private volatile int hrThrottledCount = 0;
    private ScheduledExecutorService scheduler;

    // Wearable auto-pause: if a wearable sensor reads 0 for N consecutive valid readings,
    // pause it until the gyroscope (or accelerometer fallback) detects movement.
    private static final int ZERO_PAUSE_COUNT = 5;
    private static final float GYRO_MOTION_THRESHOLD = 0.5f; // rad/s
    private static final float ACCEL_MOTION_THRESHOLD = 1.0f; // m/s^2 delta from gravity
    private static final java.util.Set<String> WEARABLE_ZERO_PAUSE_SENSORS =
            new java.util.HashSet<>(java.util.Arrays.asList("heart_rate", "spo2"));
    private static final java.util.Set<String> WEARABLE_CHARGING_PAUSE_SENSORS =
            new java.util.HashSet<>(java.util.Arrays.asList("heart_rate", "spo2"));

    private static class WearablePauseState {
        final String name;
        Sensor sensor;
        int consecutiveZero = 0;
        boolean pausedForNoMotion = false;
        boolean pausedForCharging = false;
        volatile boolean samplingWindowActive = false;
        volatile ScheduledFuture<?> windowTimeoutFuture;
        volatile ScheduledFuture<?> periodicFuture;

        WearablePauseState(String name) { this.name = name; }

        boolean isPaused() { return pausedForNoMotion || pausedForCharging; }
    }

    private final Map<String, WearablePauseState> wearableStates = new java.util.HashMap<>();
    private Sensor motionSensor = null;
    private boolean motionSensorIsGyro = false;
    private boolean motionRegistered = false;
    private volatile boolean charging = false;

    // TYPE_STEP_COUNTER is cumulative since boot. GB expects an absolute *daily* total,
    // so we keep a small local baseline/offset and emit steps since local midnight.
    // OpenWatch (Hale-MTU/OpenWatch) StepRecorder evidence: tracks boot count and last
    // reading; on a new boot the counter restarts at 0 and the first total is steps since
    // boot, so baseline must be reset while preserving already-counted daily steps.
    private static final String STEPS_PREFS = "gbw_steps";
    private static final String KEY_DAY_START = "day_start";
    private static final String KEY_BASELINE = "baseline";
    private static final String KEY_OFFSET = "offset";
    private static final String KEY_LAST_CUM = "last_cum";
    private static final String KEY_BOOT_COUNT = "boot_count";
    private static final String KEY_DETECTOR_DAILY = "detector_daily";
    private static final long MAX_SUSPICIOUS_STEP_DELTA = 5000L; // log-only guard for unlikely 30s jumps
    private final SharedPreferences stepsPrefs;
    private final int bootCount;
    private volatile int activeStepSensorType = -1;

    public void setHrIntervalMs(long ms) {
        long clamped = Math.max(MIN_HR_INTERVAL_MS, ms);
        this.hrIntervalMs = clamped;
        Log.i(TAG, "HR interval set: " + clamped + "ms (sampleWindowMs=" + HR_SAMPLE_WINDOW_MS + ")");
        LogStore.getInstance().add(LogStore.CAT_HEART_RATE,
                "HR interval set: " + clamped + "ms (sampleWindowMs=" + HR_SAMPLE_WINDOW_MS + ")");
        if (started) rescheduleWearableSampling();
    }
    public long getHrIntervalMs() { return hrIntervalMs; }

    public SensorManagerCollector(Context context, ReadingListener listener) {
        this.sensorManager = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
        this.listener = listener;
        this.stepsPrefs = context.getSharedPreferences(STEPS_PREFS, Context.MODE_PRIVATE);
        int boot = -1;
        try {
            boot = Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        } catch (Exception e) {
            Log.w(TAG, "Unable to read BOOT_COUNT", e);
        }
        this.bootCount = boot;
            // Health-relevant mappings (persisted/synced). Not all are mandatory on H20/M99.
        // Step source is always SensorManager (TYPE_STEP_COUNTER primary, STEP_DETECTOR fallback).
        // Do NOT use vendor broadcasts for counting; they are not a physical sensor source.
        sensorTypeToName.put(Sensor.TYPE_HEART_RATE, "heart_rate");
        sensorTypeToName.put(Sensor.TYPE_STEP_COUNTER, "steps");
        sensorTypeToName.put(Sensor.TYPE_STEP_DETECTOR, "steps");
        sensorTypeToName.put(21, "heart_rate"); // Some vendors expose HR as type 21
        sensorTypeToName.put(65572, "spo2"); // common vendor SpO2
        sensorTypeToName.put(33121, "spo2"); // common vendor SpO2
        sensorTypeToName.put(Sensor.TYPE_AMBIENT_TEMPERATURE, "temperature");

        // Known debug-only sensors (detected/reported in capabilities, NOT persisted as Health Connect data).
        debugOnlyTypeToName.put(Sensor.TYPE_ACCELEROMETER, "accelerometer");
        debugOnlyTypeToName.put(Sensor.TYPE_LIGHT, "light");
        debugOnlyTypeToName.put(Sensor.TYPE_PROXIMITY, "proximity");
        debugOnlyTypeToName.put(36, "rotary_encoder"); // TYPE_DEVICE_PRIVATE_BASE / rotary on some devices
        debugOnlyTypeToName.put(Sensor.TYPE_GYROSCOPE, "gyroscope");
    }

    @Override
    public String getSourceName() {
        return "sensor_manager";
    }

    public org.json.JSONArray listAllSensors() {
        org.json.JSONArray arr = new org.json.JSONArray();
        if (sensorManager == null) return arr;
        for (Sensor s : sensorManager.getSensorList(Sensor.TYPE_ALL)) {
            try {
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("type", s.getType());
                o.put("name", s.getName());
                o.put("vendor", s.getVendor());
                o.put("stringType", s.getStringType());
                arr.put(o);
            } catch (Exception ignored) {}
        }
        return arr;
    }

    @Override
    public List<SensorCapability> getCapabilities() {
        if (sensorManager == null) return Collections.emptyList();
        Map<String, SensorCapability> caps = new LinkedHashMap<>();
        // Default known health capabilities, mark supported when sensor exists.
        caps.put("heart_rate", SensorCapability.unsupported("heart_rate"));
        caps.put("spo2", SensorCapability.unsupported("spo2"));
        caps.put("steps", SensorCapability.unsupported("steps"));
        caps.put("temperature", SensorCapability.unsupported("temperature"));

        for (Map.Entry<Integer, String> e : sensorTypeToName.entrySet()) {
            Sensor s = sensorManager.getDefaultSensor(e.getKey());
            if (s != null) {
                String name = e.getValue();
                boolean realtime = name.equals("heart_rate") || name.equals("spo2");
                boolean history = name.equals("steps") || name.equals("heart_rate") || name.equals("spo2");
                caps.put(name, new SensorCapability(name, true, realtime, history, false, getSourceName()));
            }
        }

        // Debug-only sensors: detected and reported for visibility, NOT collected/persisted as health data.
        // This avoids spamming DB/sync with Health Connect-irrelevant data (light/proximity/rotary/accel raw etc.).
        for (Map.Entry<Integer, String> e : debugOnlyTypeToName.entrySet()) {
            Sensor s = sensorManager.getDefaultSensor(e.getKey());
            if (s != null) {
                String name = e.getValue();
                caps.put(name, new SensorCapability(name, true, false, false, false, getSourceName()));
            }
        }

        // Any other SensorManager sensors present: report as debug-only unsupported-for-health capabilities.
        // Use a stable name based on stringType/type; no DB collection.
        for (Sensor s : sensorManager.getSensorList(Sensor.TYPE_ALL)) {
            String name = resolveSensorName(s);
            if (name == null || caps.containsKey(name)) continue;
            // Unknown/unmapped sensor - expose for debug, no health collection.
            caps.put(name, new SensorCapability(name, true, false, false, false, getSourceName()));
        }
        return new ArrayList<>(caps.values());
    }

    /** Resolve a stable sensor name. Health-mapped names take priority, then debug-mapped, then generic. */
    private String resolveSensorName(Sensor s) {
        if (s == null) return null;
        String mapped = sensorTypeToName.get(s.getType());
        if (mapped != null) return mapped;
        String dbg = debugOnlyTypeToName.get(s.getType());
        if (dbg != null) return dbg;
        String st = s.getStringType();
        if (st != null && !st.isEmpty()) {
            // android.sensor.light -> light, com.vendor.foo -> vendor_com_vendor_foo
            String n = st;
            if (n.startsWith("android.sensor.")) n = n.substring("android.sensor.".length());
            n = n.toLowerCase(java.util.Locale.US).replaceAll("[^a-z0-9_]+", "_").replaceAll("^_+|_+$", "");
            if (!n.isEmpty()) return n;
        }
        return "type_" + s.getType();
    }

    /** True if sensor is health-relevant and should be collected/persisted. */
    private boolean isHealthSensor(String name) {
        return "heart_rate".equals(name) || "spo2".equals(name) || "steps".equals(name) || "temperature".equals(name);
    }

    public Map<String, String> getDebugLastValues() {
        synchronized (debugLastValues) {
            return new java.util.HashMap<>(debugLastValues);
        }
    }

    @Override
    public boolean hasAnySupportedCapability() {
        for (SensorCapability c : getCapabilities()) {
            if (c.supported) return true;
        }
        return false;
    }

    @Override
    public void requestRefresh() {
        Log.i(TAG, "Refresh requested");
        LogStore.getInstance().add(LogStore.CAT_GENERAL, "SensorManagerCollector: refresh requested");
        try {
            if (!started || sensorManager == null) {
                String msg = "SensorManagerCollector: not started or SensorManager unavailable";
                Log.w(TAG, msg);
                LogStore.getInstance().add(LogStore.CAT_GENERAL, msg);
                return;
            }
            List<SensorCapability> caps = getCapabilities();
            boolean anySupported = false;
            for (SensorCapability cap : caps) {
                if (!cap.supported) continue;
                anySupported = true;
                String sensorName = cap.sensor;
                String detail = "SensorManagerCollector: " + sensorName + " is event-driven; will report on next sensor event";
                String cat = LogStore.CAT_GENERAL;
                if ("steps".equals(sensorName)) {
                    detail = "SensorManagerCollector: steps are event-driven (TYPE_STEP_COUNTER/DETECTOR); current daily value will emit on next sensor event";
                    cat = LogStore.CAT_STEPS;
                } else if ("heart_rate".equals(sensorName) || "spo2".equals(sensorName)) {
                    WearablePauseState st = wearableStates.get(sensorName);
                    if (st != null && isWearableSamplingSensor(sensorName)) {
                        if (st.isPaused()) {
                            detail = "SensorManagerCollector: " + sensorName + " sampling paused (" + (st.pausedForCharging ? "charging" : "no_motion") + ")";
                        } else {
                            detail = "SensorManagerCollector: " + sensorName + " sampling window requested now (windowMs=" + HR_SAMPLE_WINDOW_MS + ", intervalMs=" + hrIntervalMs + ")";
                            if (scheduler != null && !scheduler.isShutdown()) {
                                final WearablePauseState stFinal = st;
                                scheduler.execute(() -> {
                                    try { openWearableSampleWindow(stFinal); }
                                    catch (Exception e) { Log.w(TAG, "Manual sample failed for " + stFinal.name, e); }
                                });
                            }
                        }
                    } else {
                        detail = "SensorManagerCollector: " + sensorName + " is event-driven/wearable; next reading on sensor event";
                    }
                    cat = LogStore.CAT_HEART_RATE;
                } else if ("temperature".equals(sensorName)) {
                    detail = "SensorManagerCollector: temperature is event-driven; no forced read available, next reading on sensor event";
                } else if ("light".equals(sensorName)) {
                    detail = "SensorManagerCollector: light detected (debug-only, not persisted as health data)";
                    cat = LogStore.CAT_LIGHT;
                } else if ("proximity".equals(sensorName)) {
                    detail = "SensorManagerCollector: proximity detected (debug-only, not persisted as health data)";
                    cat = LogStore.CAT_PROXIMITY;
                } else if ("rotary_encoder".equals(sensorName)) {
                    detail = "SensorManagerCollector: rotary_encoder detected (debug-only, not persisted as health data)";
                    cat = LogStore.CAT_ROTARY;
                } else if (!isHealthSensor(sensorName)) {
                    detail = "SensorManagerCollector: " + sensorName + " detected (debug-only, not persisted as health data)";
                    cat = LogStore.CAT_SENSOR;
                }
                Log.i(TAG, "Refresh: " + detail);
                LogStore.getInstance().add(cat, detail);
            }
            if (!anySupported) {
                LogStore.getInstance().add(LogStore.CAT_GENERAL, "SensorManagerCollector: no supported SensorManager sensors to refresh");
            }
        } catch (Exception e) {
            Log.w(TAG, "Refresh failed", e);
            LogStore.getInstance().add(LogStore.CAT_GENERAL, "SensorManagerCollector: refresh failed: " + e.getMessage());
        }
    }

    @Override
    public void start() {
        if (started || sensorManager == null) return;
        started = true;
        activeSensors.clear();
        wearableStates.clear();
        motionSensor = null;
        motionSensorIsGyro = false;
        motionRegistered = false;
        activeStepSensorType = -1;
        if (scheduler == null || scheduler.isShutdown()) {
            scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "gbw-sensor-sampler");
                t.setDaemon(true);
                return t;
            });
        }

        java.util.Set<String> registeredNames = new java.util.HashSet<>();
        for (Map.Entry<Integer, String> e : sensorTypeToName.entrySet()) {
            String name = e.getValue();
            if (registeredNames.contains(name)) continue;
            Sensor s = sensorManager.getDefaultSensor(e.getKey());
            if (s != null) {
                registeredNames.add(name);
                activeSensors.add(s);
                if (isWearableManaged(name)) {
                    WearablePauseState st = wearableStates.computeIfAbsent(name, WearablePauseState::new);
                    st.sensor = s;
                    st.consecutiveZero = 0;
                    st.pausedForNoMotion = false;
                    st.pausedForCharging = charging && shouldPauseOnCharging(name);
                    st.samplingWindowActive = false;
                    st.windowTimeoutFuture = null;
                    st.periodicFuture = null;
                }
                if ("steps".equals(name)) activeStepSensorType = e.getKey();
                if (isWearableManaged(name) && shouldPauseOnZero(name)) {
                    // Battery-saving mode: HR/SpO2 are sampled on timer, not continuously registered.
                    Log.i(TAG, "Wearable sensor uses sampling mode: " + name + " type=" + e.getKey()
                            + " name=" + s.getName() + " intervalMs=" + hrIntervalMs
                            + " windowMs=" + HR_SAMPLE_WINDOW_MS);
                } else if (!isPausedForCharging(name)) {
                    sensorManager.registerListener(this, s, SensorManager.SENSOR_DELAY_NORMAL);
                    Log.i(TAG, "Registered sensor: " + name + " type=" + e.getKey() + " name=" + s.getName());
                } else {
                    Log.i(TAG, "Skipped registering " + name + " while charging");
                }
            }
        }
        if (activeStepSensorType == Sensor.TYPE_STEP_COUNTER) {
            Log.i(TAG, "Step source: SensorManager.TYPE_STEP_COUNTER (primary, cumulative-since-boot)");
        } else if (activeStepSensorType == Sensor.TYPE_STEP_DETECTOR) {
            Log.i(TAG, "Step source: SensorManager.TYPE_STEP_DETECTOR (fallback, delta events)");
        } else {
            Log.w(TAG, "No hardware step sensor available; steps capability will be unavailable");
        }

        // Debug-only sensors: register for in-memory last-value visibility only. No DB/sync emission.
        // Skip high-frequency continuous sensors (accel/gyro) to avoid battery drain; they are still reported as capabilities.
        java.util.Set<String> registeredDebugNames = new java.util.HashSet<>();
        for (Map.Entry<Integer, String> e : debugOnlyTypeToName.entrySet()) {
            String name = e.getValue();
            if (registeredNames.contains(name) || registeredDebugNames.contains(name)) continue;
            if (isHealthSensor(name)) continue;
            if ("accelerometer".equals(name) || "gyroscope".equals(name)) {
                Log.i(TAG, "Debug-only capability reported, not continuously registered: " + name);
                continue;
            }
            Sensor s = sensorManager.getDefaultSensor(e.getKey());
            if (s != null) {
                registeredDebugNames.add(name);
                activeSensors.add(s);
                try {
                    sensorManager.registerListener(this, s, SensorManager.SENSOR_DELAY_NORMAL);
                    Log.i(TAG, "Registered debug-only sensor (no DB): " + name + " type=" + e.getKey() + " name=" + s.getName());
                } catch (Exception ex) {
                    Log.w(TAG, "Failed to register debug-only sensor " + name, ex);
                }
            }
        }

        // Internal motion sensor used only to resume wearable sensors after auto-pause. Not emitted.
        Sensor gyro = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
        if (gyro != null) {
            motionSensor = gyro;
            motionSensorIsGyro = true;
        } else {
            Sensor accel = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            if (accel != null) {
                motionSensor = accel;
                motionSensorIsGyro = false;
            }
        }
        if (motionSensor != null) {
            Log.i(TAG, "Motion sensor for wearable resume: " + motionSensor.getName() + " gyro=" + motionSensorIsGyro);
        } else {
            Log.w(TAG, "No motion sensor available for wearable auto-resume");
        }
        startWearableSampling();
    }

    @Override
    public void stop() {
        started = false;
        stopWearableSampling();
        if (sensorManager != null) {
            sensorManager.unregisterListener(this);
        }
        activeSensors.clear();
        motionRegistered = false;
        for (WearablePauseState st : wearableStates.values()) {
            st.consecutiveZero = 0;
            st.pausedForNoMotion = false;
            st.pausedForCharging = false;
            st.samplingWindowActive = false;
            st.windowTimeoutFuture = null;
            st.periodicFuture = null;
        }
    }

    private boolean isWearableManaged(String name) {
        return shouldPauseOnZero(name) || shouldPauseOnCharging(name);
    }

    private boolean shouldPauseOnZero(String name) {
        return WEARABLE_ZERO_PAUSE_SENSORS.contains(name);
    }

    private boolean shouldPauseOnCharging(String name) {
        return WEARABLE_CHARGING_PAUSE_SENSORS.contains(name);
    }

    private boolean isPausedForCharging(String name) {
        if (!charging || !shouldPauseOnCharging(name)) return false;
        WearablePauseState st = wearableStates.get(name);
        return st == null || st.pausedForCharging;
    }

    public void setCharging(boolean charging) {
        if (this.charging == charging) return;
        this.charging = charging;
        Log.i(TAG, "Charging state changed: " + charging);
        LogStore.getInstance().add(LogStore.CAT_HEART_RATE, "Charging state changed: " + charging);
        if (!started || sensorManager == null) return;
        for (WearablePauseState st : wearableStates.values()) {
            if (!shouldPauseOnCharging(st.name) || st.sensor == null) continue;
            if (charging) {
                if (!st.pausedForCharging) {
                    st.pausedForCharging = true;
                    st.consecutiveZero = 0;
                    if (isWearableSamplingSensor(st.name)) {
                        closeWearableSampleWindow(st, "charging");
                        Log.i(TAG, "Paused " + st.name + " for charging (sampling mode)");
                    } else if (!st.pausedForNoMotion) {
                        try {
                            sensorManager.unregisterListener(this, st.sensor);
                            Log.i(TAG, "Paused " + st.name + " for charging");
                        } catch (Exception e) {
                            Log.w(TAG, "Failed to pause " + st.name + " for charging", e);
                        }
                    } else {
                        Log.i(TAG, st.name + " already paused for no-motion; marked charging-paused");
                    }
                }
            } else {
                if (st.pausedForCharging) {
                    st.pausedForCharging = false;
                    if (!st.pausedForNoMotion) {
                        if (isWearableSamplingSensor(st.name)) {
                            Log.i(TAG, "Resumed " + st.name + " after charging (sampling mode)");
                            if (scheduler != null && !scheduler.isShutdown()) {
                                final WearablePauseState stFinal = st;
                                scheduler.execute(() -> {
                                    try { openWearableSampleWindow(stFinal); }
                                    catch (Exception e) { Log.w(TAG, "Immediate sample after charging failed for " + stFinal.name, e); }
                                });
                            }
                        } else {
                            try {
                                sensorManager.registerListener(this, st.sensor, SensorManager.SENSOR_DELAY_NORMAL);
                                Log.i(TAG, "Resumed " + st.name + " after charging");
                            } catch (Exception e) {
                                Log.w(TAG, "Failed to resume " + st.name + " after charging", e);
                            }
                        }
                    } else {
                        Log.i(TAG, st.name + " still paused for no-motion after charging");
                    }
                }
            }
        }
        updateMotionSensorRegistration();
    }

    private boolean isWearableSamplingSensor(String name) {
        return shouldPauseOnZero(name); // HR/SpO2: battery-saving sampling mode
    }

    private void startWearableSampling() {
        for (WearablePauseState st : wearableStates.values()) {
            if (st.sensor == null || !isWearableSamplingSensor(st.name)) continue;
            scheduleWearableSample(st, 0L);
        }
    }

    private void stopWearableSampling() {
        for (WearablePauseState st : wearableStates.values()) {
            if (st.periodicFuture != null) { st.periodicFuture.cancel(false); st.periodicFuture = null; }
            closeWearableSampleWindow(st, "stop");
        }
        if (scheduler != null) {
            scheduler.shutdownNow();
            scheduler = null;
        }
    }

    private void rescheduleWearableSampling() {
        if (scheduler == null || scheduler.isShutdown()) return;
        for (WearablePauseState st : wearableStates.values()) {
            if (st.sensor == null || !isWearableSamplingSensor(st.name)) continue;
            if (st.periodicFuture != null) { st.periodicFuture.cancel(false); st.periodicFuture = null; }
            scheduleWearableSample(st, 0L);
        }
    }

    private void scheduleWearableSample(WearablePauseState st, long initialDelayMs) {
        if (!started || scheduler == null || scheduler.isShutdown() || st.sensor == null) return;
        if (!isWearableSamplingSensor(st.name)) return;
        if (st.periodicFuture != null) { st.periodicFuture.cancel(false); st.periodicFuture = null; }
        long period = Math.max(hrIntervalMs, MIN_HR_INTERVAL_MS);
        final String sensorName = st.name;
        st.periodicFuture = scheduler.scheduleAtFixedRate(() -> {
            try { openWearableSampleWindow(st); }
            catch (Exception e) { Log.w(TAG, "Wearable sample tick failed for " + sensorName, e); }
        }, Math.max(0L, initialDelayMs), period, TimeUnit.MILLISECONDS);
        Log.i(TAG, "Scheduled wearable sampling: " + sensorName + " periodMs=" + period + " windowMs=" + HR_SAMPLE_WINDOW_MS);
        LogStore.getInstance().add(LogStore.CAT_HEART_RATE, "Scheduled " + sensorName + " sampling periodMs=" + period + " windowMs=" + HR_SAMPLE_WINDOW_MS);
    }

    private synchronized void openWearableSampleWindow(WearablePauseState st) {
        if (!started || sensorManager == null || st == null || st.sensor == null) return;
        if (!isWearableSamplingSensor(st.name)) return;
        if (st.isPaused()) {
            Log.d(TAG, "Skip " + st.name + " sample: paused=" + (st.pausedForCharging ? "charging" : "no_motion"));
            updateMotionSensorRegistration();
            return;
        }
        if (st.samplingWindowActive) return;
        try {
            sensorManager.registerListener(this, st.sensor, SensorManager.SENSOR_DELAY_NORMAL);
            st.samplingWindowActive = true;
            Log.i(TAG, "Opened " + st.name + " sample window (" + HR_SAMPLE_WINDOW_MS + "ms)");
            LogStore.getInstance().add(LogStore.CAT_HEART_RATE, "Opened " + st.name + " sample window " + HR_SAMPLE_WINDOW_MS + "ms");
            if (scheduler != null && !scheduler.isShutdown()) {
                final String name = st.name;
                st.windowTimeoutFuture = scheduler.schedule(() -> {
                    try { closeWearableSampleWindow(st, "timeout"); }
                    catch (Exception e) { Log.w(TAG, "Window timeout close failed for " + name, e); }
                }, HR_SAMPLE_WINDOW_MS, TimeUnit.MILLISECONDS);
            }
        } catch (Exception e) {
            st.samplingWindowActive = false;
            Log.w(TAG, "Failed to open " + st.name + " sample window", e);
        }
    }

    private synchronized void closeWearableSampleWindow(WearablePauseState st, String reason) {
        if (st == null) return;
        ScheduledFuture<?> wf = st.windowTimeoutFuture;
        st.windowTimeoutFuture = null;
        if (wf != null) wf.cancel(false);
        if (!st.samplingWindowActive) return;
        st.samplingWindowActive = false;
        if (sensorManager != null && st.sensor != null) {
            try { sensorManager.unregisterListener(this, st.sensor); } catch (Exception ignored) { }
        }
        Log.i(TAG, "Closed " + st.name + " sample window: " + reason);
        LogStore.getInstance().add(LogStore.CAT_HEART_RATE, "Closed " + st.name + " sample window: " + reason);
        if ("timeout".equals(reason) && shouldPauseOnZero(st.name)) {
            st.consecutiveZero++;
            Log.w(TAG, st.name + " no valid reading in sample window " + st.consecutiveZero + "/" + ZERO_PAUSE_COUNT);
            LogStore.getInstance().add(LogStore.CAT_HEART_RATE,
                    st.name + " no valid reading in window " + st.consecutiveZero + "/" + ZERO_PAUSE_COUNT);
            if (st.consecutiveZero >= ZERO_PAUSE_COUNT) {
                pauseWearableUntilMotion(st);
            }
        }
    }

    private boolean isAnyPausedForNoMotion() {
        for (WearablePauseState st : wearableStates.values()) {
            if (st.pausedForNoMotion) return true;
        }
        return false;
    }

    private void updateMotionSensorRegistration() {
        if (sensorManager == null || motionSensor == null) return;
        boolean needMotion = isAnyPausedForNoMotion();
        // We can't easily know if motion sensor is currently registered; track with a flag.
        if (needMotion && !motionRegistered) {
            try {
                sensorManager.registerListener(this, motionSensor, SensorManager.SENSOR_DELAY_NORMAL);
                motionRegistered = true;
                Log.i(TAG, "Motion sensor registered for wearable resume: " + motionSensor.getName());
            } catch (Exception e) {
                Log.w(TAG, "Failed to register motion sensor", e);
            }
        } else if (!needMotion && motionRegistered) {
            try {
                sensorManager.unregisterListener(this, motionSensor);
            } catch (Exception ignored) { }
            motionRegistered = false;
            Log.i(TAG, "Motion sensor unregistered (no wearable no-motion pauses active)");
        }
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event == null || event.sensor == null) return;

        // While any wearable sensor is paused due to repeated zero readings, watch for motion.
        if (motionRegistered && motionSensor != null && event.sensor.getType() == motionSensor.getType()) {
            if (isSignificantMotion(event)) {
                resumeWearablesAfterMotion();
            }
            return;
        }

        String sensorName = sensorTypeToName.get(event.sensor.getType());
        if (sensorName == null) {
            handleDebugOnlySensorEvent(event);
            return;
        }

        WearablePauseState wState = wearableStates.get(sensorName);
        if (wState != null && wState.pausedForCharging) return;

        long now = System.currentTimeMillis();
        long minMs = minIntervalMs(sensorName);
        Long last = lastEmitMs.get(sensorName);
        boolean inSamplingWindow = wState != null && wState.samplingWindowActive && isWearableSamplingSensor(sensorName);
        boolean throttledByInterval = last != null && (now - last) < minMs;
        boolean throttled = throttledByInterval && !inSamplingWindow;

        // STEP_DETECTOR emits deltas; never skip accumulation, only throttle emission.
        boolean isStepDetector = "steps".equals(sensorName)
                && event.sensor.getType() == Sensor.TYPE_STEP_DETECTOR;
        if ("heart_rate".equals(sensorName)) {
            hrReceivedCount++;
            if (throttled) {
                hrThrottledCount++;
                maybeLogHrDiag(now, event, true, minMs, last);
                return;
            }
        }
        if (throttled && !isStepDetector) return;

        SensorReading reading = new SensorReading();
        reading.sensor = sensorName;
        reading.ts = now;
        reading.source = getSourceName();
        reading.quality = "ok";
        reading.accuracy = mapAccuracy(event.accuracy);
        reading.raw = buildRaw(event);

        if (event.values != null && event.values.length > 0) {
            double rawValue = (double) event.values[0];
            if ("steps".equals(sensorName)) {
                Double dailySteps = normalizeDailySteps(event.sensor.getType(), rawValue, now);
                if (dailySteps == null) return; // invalid/reset handling skipped this sample
                reading.valueNum = dailySteps;
                reading.unit = unitFor(sensorName);
                if (throttled) {
                    // Accumulated above; emit later to avoid flooding DB/protocol.
                    return;
                }
            } else if (shouldPauseOnZero(sensorName)) {
                reading.valueNum = rawValue;
                reading.unit = unitFor(sensorName);
                boolean sampling = inSamplingWindow && wState != null;
                if (rawValue <= 0d) {
                    if (sampling) {
                        Log.d(TAG, sensorName + " zero reading in sample window, waiting for valid reading");
                        return; // keep window open; timeout will count missing window
                    }
                    int count = wState != null ? ++wState.consecutiveZero : 0;
                    Log.w(TAG, sensorName + " zero reading " + count + "/" + ZERO_PAUSE_COUNT);
                    if (wState != null && count >= ZERO_PAUSE_COUNT) {
                        pauseWearableUntilMotion(wState);
                        return; // do not emit noisy zero reading while pausing
                    }
                } else if (wState != null) {
                    wState.consecutiveZero = 0;
                }
            } else if ("spo2".equals(sensorName) || "temperature".equals(sensorName)) {
                reading.valueNum = rawValue;
                reading.unit = unitFor(sensorName);
            } else {
                reading.valueNum = rawValue;
            }
        }

        lastEmitMs.put(sensorName, now);
        if ("heart_rate".equals(sensorName)) {
            hrEmittedCount++;
            String hrMsg = "HR emitted value=" + reading.valueNum
                    + " bpm accuracy=" + reading.accuracy
                    + " intervalMs=" + hrIntervalMs
                    + " recv=" + hrReceivedCount
                    + " emit=" + hrEmittedCount
                    + " thr=" + hrThrottledCount;
            Log.i(TAG, hrMsg);
            LogStore.getInstance().add(LogStore.CAT_HEART_RATE, hrMsg);
        }
        if (listener != null) {
            listener.onReading(reading);
        }
        if (inSamplingWindow && wState != null && wState.samplingWindowActive) {
            closeWearableSampleWindow(wState, "reading");
        }
    }

    private boolean isSignificantMotion(SensorEvent event) {
        if (event == null || event.values == null) return false;
        if (motionSensorIsGyro) {
            if (event.values.length < 3) return false;
            float x = event.values[0], y = event.values[1], z = event.values[2];
            double mag = Math.sqrt(x * x + y * y + z * z);
            return mag >= GYRO_MOTION_THRESHOLD;
        }
        if (event.values.length < 3) return false;
        float x = event.values[0], y = event.values[1], z = event.values[2];
        double mag = Math.sqrt(x * x + y * y + z * z);
        double delta = Math.abs(mag - SensorManager.GRAVITY_EARTH);
        return delta >= ACCEL_MOTION_THRESHOLD;
    }

    private void pauseWearableUntilMotion(WearablePauseState st) {
        if (st == null || st.pausedForNoMotion || sensorManager == null || st.sensor == null) return;
        st.pausedForNoMotion = true;
        st.consecutiveZero = 0;
        if (isWearableSamplingSensor(st.name)) {
            closeWearableSampleWindow(st, "paused_no_motion");
            Log.i(TAG, st.name + " paused after repeated zero/missing readings; waiting for motion (sampling mode)");
            LogStore.getInstance().add(LogStore.CAT_HEART_RATE, st.name + " paused for no-motion (sampling mode)");
        } else if (!st.pausedForCharging) {
            try {
                sensorManager.unregisterListener(this, st.sensor);
                Log.i(TAG, st.name + " paused after repeated zero readings; waiting for motion");
            } catch (Exception e) {
                Log.w(TAG, "Failed to unregister " + st.name + " sensor", e);
            }
        } else {
            Log.i(TAG, st.name + " hit zero-pause threshold while charging-paused");
        }
        if (motionSensor == null) {
            Log.w(TAG, st.name + " paused but no motion sensor available; will remain paused until service restart or charging state change");
        }
        updateMotionSensorRegistration();
    }

    private void resumeWearablesAfterMotion() {
        if (sensorManager == null) return;
        boolean resumedAny = false;
        for (WearablePauseState st : wearableStates.values()) {
            if (!st.pausedForNoMotion) continue;
            st.pausedForNoMotion = false;
            st.consecutiveZero = 0;
            if (st.pausedForCharging) {
                Log.i(TAG, st.name + " motion detected but still charging-paused");
                continue;
            }
            if (st.sensor == null) continue;
            if (isWearableSamplingSensor(st.name)) {
                Log.i(TAG, "Motion detected; " + st.name + " will sample on next window (sampling mode)");
                LogStore.getInstance().add(LogStore.CAT_HEART_RATE, "Motion detected; " + st.name + " resuming sampling mode");
                // Trigger an immediate sample to check for skin contact after motion.
                if (scheduler != null && !scheduler.isShutdown()) {
                    final WearablePauseState stFinal = st;
                    scheduler.execute(() -> {
                        try { openWearableSampleWindow(stFinal); }
                        catch (Exception e) { Log.w(TAG, "Immediate sample after motion failed for " + stFinal.name, e); }
                    });
                }
                resumedAny = true;
            } else {
                try {
                    sensorManager.registerListener(this, st.sensor, SensorManager.SENSOR_DELAY_NORMAL);
                    Log.i(TAG, "Motion detected; " + st.name + " sensor resumed");
                    resumedAny = true;
                } catch (Exception e) {
                    Log.w(TAG, "Failed to re-register " + st.name + " sensor", e);
                }
            }
        }
        if (resumedAny || !isAnyPausedForNoMotion()) {
            updateMotionSensorRegistration();
        }
    }

    private void maybeLogHrDiag(long now, SensorEvent event, boolean throttled, long minMs, Long lastEmit) {
        if (now - lastHrDiagMs < HR_DIAG_LOG_MS) return;
        lastHrDiagMs = now;
        double val = (event != null && event.values != null && event.values.length > 0) ? (double) event.values[0] : Double.NaN;
        long ago = lastEmit != null ? (now - lastEmit) : -1L;
        String msg = "HR diag: value=" + val
                + " accuracy=" + (event != null ? mapAccuracy(event.accuracy) : "unknown")
                + " throttled=" + throttled
                + " intervalMs=" + hrIntervalMs
                + " minMs=" + minMs
                + " lastEmitAgoMs=" + ago
                + " recv=" + hrReceivedCount
                + " emit=" + hrEmittedCount
                + " thr=" + hrThrottledCount;
        Log.i(TAG, msg);
        LogStore.getInstance().add(LogStore.CAT_HEART_RATE, msg);
    }

    private long minIntervalMs(String sensorName) {
        if ("heart_rate".equals(sensorName)) return hrIntervalMs;
        if ("spo2".equals(sensorName)) return hrIntervalMs;
        if ("steps".equals(sensorName)) return MIN_STEPS_MS;
        if ("temperature".equals(sensorName)) return MIN_TEMP_MS;
        return MIN_DEFAULT_MS;
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
        // No-op in skeleton.
    }

    private String mapAccuracy(int accuracy) {
        switch (accuracy) {
            case SensorManager.SENSOR_STATUS_ACCURACY_HIGH: return "high";
            case SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM: return "medium";
            case SensorManager.SENSOR_STATUS_ACCURACY_LOW: return "low";
            default: return "unknown";
        }
    }

    private String unitFor(String sensorName) {
        if ("heart_rate".equals(sensorName)) return "bpm";
        if ("spo2".equals(sensorName)) return "%";
        if ("steps".equals(sensorName)) return "count";
        if ("temperature".equals(sensorName)) return "C";
        return null;
    }

    /**
     * Convert SensorManager step events to a daily step count.
     * Returns null when the sample should be skipped (no usable value).
     *
     * Primary source is Android SensorManager (real sensor read), never vendor broadcasts.
     * Evidence (OpenWatch, Hale-MTU/OpenWatch, StepRecorder.kt/StepMinuteCounter.kt):
     * - TYPE_STEP_COUNTER is cumulative since boot; total may reset on reboot.
     * - StepRecorder stores boot count and last reading; on a new boot it counts from 0
     *   while preserving progress semantics. We adapt this to a daily-total model by keeping
     *   a day baseline/offset and resetting baseline on boot/counter drop.
     * - Batched/delayed delivery can happen; normalize by counter value, not delivery cadence.
     *
     * STEP_DETECTOR fallback: delta events (usually 1.0) accumulated into daily total.
     */
    private Double normalizeDailySteps(int sensorType, double rawValue, long now) {
        if (rawValue < 0 || Double.isNaN(rawValue) || Double.isInfinite(rawValue)) {
            Log.w(TAG, "Ignoring invalid step value: type=" + sensorType + " raw=" + rawValue);
            return null;
        }

        if (sensorType == Sensor.TYPE_STEP_DETECTOR) {
            return normalizeDailyStepDetector(rawValue, now);
        }
        if (sensorType != Sensor.TYPE_STEP_COUNTER) {
            // Unknown/vendor step sensor: treat as absolute count, non-negative.
            Log.d(TAG, "Non-standard step sensor type=" + sensorType + " raw=" + rawValue);
            return rawValue;
        }

        long dayStart = getDayStartMs(now);
        long storedDayStart = stepsPrefs.getLong(KEY_DAY_START, -1L);
        long baseline = stepsPrefs.getLong(KEY_BASELINE, -1L);
        long offset = stepsPrefs.getLong(KEY_OFFSET, 0L);
        long lastCum = stepsPrefs.getLong(KEY_LAST_CUM, -1L);
        int storedBoot = stepsPrefs.getInt(KEY_BOOT_COUNT, -1);
        long cum = (long) rawValue;

        boolean changed = false;
        if (storedDayStart != dayStart) {
            // New local day: baseline becomes current counter, offset resets.
            Log.i(TAG, "Steps day rollover: dayStart=" + dayStart + " cum=" + cum + " lastCum=" + lastCum);
            storedDayStart = dayStart;
            baseline = cum;
            offset = 0L;
            changed = true;
        }
        if (baseline < 0) {
            baseline = cum;
            changed = true;
        }

        boolean bootChanged = bootCount >= 0 && storedBoot >= 0 && bootCount != storedBoot;
        if (bootChanged) {
            // Strong reboot signal (OpenWatch pattern). Preserve counted daily steps.
            long countedBeforeReset = Math.max(0L, (lastCum >= 0 ? lastCum : cum) - baseline + offset);
            Log.i(TAG, "Step counter boot change: " + storedBoot + "->" + bootCount
                    + " preserving=" + countedBeforeReset + " cum=" + cum + " lastCum=" + lastCum);
            baseline = 0L;
            offset = countedBeforeReset;
            changed = true;
        } else if (lastCum >= 0 && cum < lastCum) {
            // Counter reset (reboot or sensor reset). Preserve steps already counted today.
            long countedBeforeReset = Math.max(0L, (lastCum - baseline) + offset);
            Log.i(TAG, "Step counter reset detected: cum=" + cum + " lastCum=" + lastCum
                    + " preserving=" + countedBeforeReset);
            baseline = 0L;
            offset = countedBeforeReset;
            changed = true;
        }

        if (lastCum >= 0 && cum > lastCum) {
            long delta = cum - lastCum;
            if (delta > MAX_SUSPICIOUS_STEP_DELTA) {
                Log.w(TAG, "Large step delta observed: delta=" + delta + " cum=" + cum
                        + " lastCum=" + lastCum + " (logged only; counter value kept)");
            }
        }

        if (cum != lastCum) {
            lastCum = cum;
            changed = true;
        }
        if (bootCount >= 0 && storedBoot != bootCount) {
            storedBoot = bootCount;
            changed = true;
        }
        if (changed) {
            stepsPrefs.edit()
                    .putLong(KEY_DAY_START, storedDayStart)
                    .putLong(KEY_BASELINE, baseline)
                    .putLong(KEY_OFFSET, offset)
                    .putLong(KEY_LAST_CUM, lastCum)
                    .putInt(KEY_BOOT_COUNT, storedBoot)
                    .apply();
        }

        long daily = (cum - baseline) + offset;
        if (daily < 0) {
            Log.w(TAG, "Daily steps negative after normalization, clamping: daily=" + daily
                    + " cum=" + cum + " baseline=" + baseline + " offset=" + offset);
            daily = 0;
        }
        return (double) daily;
    }

    private Double normalizeDailyStepDetector(double rawValue, long now) {
        int delta = (int) Math.max(1, Math.round(rawValue));
        long dayStart = getDayStartMs(now);
        long storedDayStart = stepsPrefs.getLong(KEY_DAY_START, -1L);
        long daily = stepsPrefs.getLong(KEY_DETECTOR_DAILY, 0L);
        int storedBoot = stepsPrefs.getInt(KEY_BOOT_COUNT, -1);
        boolean changed = false;

        if (storedDayStart != dayStart) {
            Log.i(TAG, "Step detector day rollover: dayStart=" + dayStart + " oldDaily=" + daily);
            storedDayStart = dayStart;
            daily = 0L;
            changed = true;
        }
        if (bootCount >= 0 && storedBoot != bootCount) {
            // STEP_DETECTOR has no cumulative counter across boot; daily is preserved for same day.
            storedBoot = bootCount;
            changed = true;
        }
        daily += delta;
        changed = true;
        if (changed) {
            stepsPrefs.edit()
                    .putLong(KEY_DAY_START, storedDayStart)
                    .putLong(KEY_DETECTOR_DAILY, daily)
                    .putInt(KEY_BOOT_COUNT, storedBoot)
                    .apply();
        }
        Log.d(TAG, "Step detector delta=" + delta + " daily=" + daily);
        return (double) daily;
    }

    private static long getDayStartMs(long now) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(now);
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        return cal.getTimeInMillis();
    }

    private void handleDebugOnlySensorEvent(SensorEvent event) {
        if (event == null || event.sensor == null) return;
        String name = debugOnlyTypeToName.get(event.sensor.getType());
        if (name == null) {
            // Not an explicitly mapped debug sensor; ignore to avoid unexpected DB-less collection.
            return;
        }
        if (isHealthSensor(name)) return;

        final String valueStr;
        if (event.values == null || event.values.length == 0) {
            valueStr = "";
        } else if (event.values.length == 1) {
            valueStr = String.format(java.util.Locale.US, "%.3f", event.values[0]);
        } else {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < event.values.length && i < 6; i++) {
                if (i > 0) sb.append(',');
                sb.append(String.format(java.util.Locale.US, "%.3f", event.values[i]));
            }
            valueStr = sb.toString();
        }
        String summary = valueStr;
        try {
            String st = event.sensor.getStringType();
            if (st != null && !st.isEmpty()) summary = valueStr + " (" + st + ")";
        } catch (Exception ignored) { }

        synchronized (debugLastValues) {
            debugLastValues.put(name, summary);
        }

        long now = System.currentTimeMillis();
        Long lastLog = lastDebugLogMs.get(name);
        if (lastLog == null || (now - lastLog) >= MIN_DEBUG_LOG_MS) {
            lastDebugLogMs.put(name, now);
            String cat = LogStore.CAT_SENSOR;
            if ("light".equals(name)) cat = LogStore.CAT_LIGHT;
            else if ("proximity".equals(name)) cat = LogStore.CAT_PROXIMITY;
            else if ("rotary_encoder".equals(name)) cat = LogStore.CAT_ROTARY;
            LogStore.getInstance().add(cat, "Debug sensor " + name + " value=" + valueStr + " (not persisted)");
        }
    }

    private JSONObject buildRaw(SensorEvent event) {
        JSONObject raw = new JSONObject();
        try {
            raw.put("type", event.sensor.getType());
            raw.put("name", event.sensor.getName());
            JSONArray values = new JSONArray();
            if (event.values != null) {
                for (float v : event.values) values.put((double) v);
            }
            raw.put("values", values);
        } catch (JSONException ignored) { }
        return raw;
    }
}
