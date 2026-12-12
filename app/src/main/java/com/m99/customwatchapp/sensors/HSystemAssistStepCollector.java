package com.m99.customwatchapp.sensors;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorManager;
import android.os.IBinder;
import android.util.Log;

import com.m99.customwatchapp.debug.LogStore;

import org.json.JSONObject;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;


/**
 * Real step/blood collector using vendor hsystemassist binder (independent of com.hsc.walk app).
 *
 * <p>M99/H20-specific vendor path (non-native Android sensor): polls
 * {@code ServiceManager.getService("hsystemassist")} and invokes
 * {@code getSetpCount()} (vendor typo) and read-only {@code getHsystemDataByType(6)} (blood)
 * via reflection/AIDL proxy. Emits only real numeric values; no fake data.
 *
 * <p>For other watch models, add a separate device support/collector class.
 */
public class HSystemAssistStepCollector implements SensorCollector {
    private static final String TAG = "GBW/HSA-Steps";
    private static final String SOURCE = "hsystemassist_binder";
    public static final int MIN_INTERVAL_SEC = 30;
    public static final int DEFAULT_INTERVAL_SEC = 60;
    public static final int MAX_INTERVAL_SEC = 86400; // up to once per day (except steps)
    private static final long MIN_EMIT_INTERVAL_MS = 30_000L;
    private static final int HSYSTEM_BLOOD_TYPE = com.m99.customwatchapp.device.M99WatchSupport.HSYSTEM_BLOOD_TYPE;
    private static final int HSYSTEM_HEART_TYPE = com.m99.customwatchapp.device.M99WatchSupport.HSYSTEM_HEART_TYPE;
    private static final long MIN_BLOOD_EMIT_INTERVAL_MS = 60_000L;
    private static final long MIN_HEART_EMIT_INTERVAL_MS = 60_000L;

    private final Context context;
    private final SensorManagerCollector.ReadingListener listener;
    private final SensorManager sensorManager;
    private final PollingCollectorSupport poller;

    private volatile boolean serviceAccessible;
    private volatile boolean methodAccessible;
    private volatile String resolvedMethodName;
    private volatile boolean bloodMethodAccessible;
    private volatile String resolvedBloodMethodName;
    private volatile long lastEmitMs = 0L;
    private volatile int lastValue = Integer.MIN_VALUE;
    private volatile long lastBloodEmitMs = 0L;
    private volatile String lastBloodRaw = null;
    private volatile Double lastBloodValue = null;
    private volatile long lastHeartEmitMs = 0L;
    private volatile String lastHeartRaw = null;
    private volatile Double lastHeartValue = null;
    private volatile int bloodIntervalSec = DEFAULT_INTERVAL_SEC;
    private volatile long lastBloodPollMs = 0L;
    private volatile long lastHeartPollMs = 0L;

    public HSystemAssistStepCollector(Context context, SensorManagerCollector.ReadingListener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
        this.sensorManager = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
        this.poller = new PollingCollectorSupport(TAG, LogStore.CAT_SENSOR, "gbw-hsa-poll",
                0L, this::pollOnce); // per-sensor throttles handled internally
        probeAccessibility();
    }

    @Override
    public String getSourceName() {
        return SOURCE;
    }

    @Override
    public List<SensorCapability> getCapabilities() {
        List<SensorCapability> caps = new ArrayList<>();
        boolean stepsSupported = isStepsSupported();
        if (stepsSupported) {
            caps.add(new SensorCapability("steps", true, true, true, false, SOURCE));
        } else {
            caps.add(SensorCapability.unsupported("steps"));
        }
        boolean bloodSupported = isBloodSupported();
        if (bloodSupported) {
            caps.add(new SensorCapability("blood", true, true, true, false, SOURCE));
        } else {
            caps.add(SensorCapability.unsupported("blood"));
        }
        boolean heartSupported = isHeartSupported();
        if (heartSupported) {
            caps.add(new SensorCapability("hsystem_heart_rate", true, true, true, false, SOURCE));
        } else {
            caps.add(SensorCapability.unsupported("hsystem_heart_rate"));
        }
        return caps;
    }

    private boolean isRawBloodSourceSelected() {
        try {
            String v = context.getSharedPreferences("gbw_prefs", Context.MODE_PRIVATE)
                    .getString("blood_source", "hsystemassist");
            return "raw".equalsIgnoreCase(v);
        } catch (Exception ignored) {
            return false;
        }
    }

    @Override
    public void start() {
        if (poller.isStarted()) return;
        if (!hasAnySupportedCapability()) {
            Log.i(TAG, "Not starting: service=" + serviceAccessible + " stepsMethod=" + methodAccessible + " bloodMethod=" + bloodMethodAccessible);
            LogStore.getInstance().add(LogStore.CAT_STEPS, "HSystemAssistStepCollector: not started (unsupported/unavailable)");
            return;
        }
        poller.start(2L);
        Log.i(TAG, "Started polling hsystemassist binder every " + poller.getIntervalSec() + "s, stepMethod=" + resolvedMethodName
                + " bloodMethod=" + resolvedBloodMethodName);
        LogStore.getInstance().add(LogStore.CAT_STEPS,
                "HSystemAssistStepCollector: started, stepMethod=" + resolvedMethodName
                        + " bloodMethod=" + resolvedBloodMethodName + " intervalSec=" + poller.getIntervalSec()
                        + " (poll/cached source; no motion-pause)");
    }

    @Override
    public void stop() {
        poller.stop();
        Log.i(TAG, "Stopped");
        LogStore.getInstance().add(LogStore.CAT_STEPS, "HSystemAssistStepCollector: stopped");
    }

    @Override
    public boolean hasAnySupportedCapability() {
        return isStepsSupported() || isBloodSupported() || isHeartSupported();
    }

    @Override
    public void requestRefresh() {
        Log.i(TAG, "Refresh requested");
        LogStore.getInstance().add(LogStore.CAT_STEPS, "HSystemAssistStepCollector: refresh requested");
        if (!hasAnySupportedCapability()) {
            LogStore.getInstance().add(LogStore.CAT_STEPS, "HSystemAssistStepCollector: refresh skipped (unsupported)");
            return;
        }
        // Bypass throttle for explicit refresh.
        lastEmitMs = 0L;
        lastBloodEmitMs = 0L;
        lastHeartEmitMs = 0L;
        lastBloodPollMs = 0L;
        lastHeartPollMs = 0L;
        poller.requestRefresh();
    }

    public void setCharging(boolean charging) { poller.setCharging(charging); }
    public boolean isCharging() { return poller.isCharging(); }
    public void setIntervalSec(int sec) {
        int clamped = PollingCollectorSupport.clampIntervalSec(sec);
        int prev = this.bloodIntervalSec;
        this.bloodIntervalSec = clamped;
        if (prev != clamped) {
            LogStore.getInstance().add(LogStore.CAT_SENSOR,
                    "HSystemAssistStepCollector: blood/oxygen/hsystem_hr intervalSec=" + clamped
                            + " (steps remain on fixed poll cadence)");
        }
    }
    public int getIntervalSec() { return bloodIntervalSec; }

    private boolean isStepsSupported() {
        return serviceAccessible && methodAccessible && !hasSensorManagerStepSensor();
    }

    private boolean isBloodSupported() {
        return !isRawBloodSourceSelected() && serviceAccessible && bloodMethodAccessible;
    }

    private boolean isHeartSupported() {
        // Prefer direct SensorManager heart_rate when present. Keep hsystem_heart_rate only as fallback
        // when no direct HR sensor is available. HSystem type 5 may contain time-value history, but
        // current implementation only emits latest value; raw is preserved for debugging.
        return serviceAccessible && bloodMethodAccessible && !hasSensorManagerHeartRateSensor();
    }

    private boolean hasSensorManagerHeartRateSensor() {
        if (sensorManager == null) return false;
        try {
            Sensor hr = sensorManager.getDefaultSensor(Sensor.TYPE_HEART_RATE);
            if (hr != null) return true;
            // Also check vendor HR types used by SensorManagerCollector.
            for (int type : new int[]{65572, 21}) {
                if (sensorManager.getDefaultSensor(type) != null) return true;
            }
            return false;
        } catch (Throwable t) {
            return false;
        }
    }

    private boolean hasSensorManagerStepSensor() {
        if (sensorManager == null) return false;
        try {
            return sensorManager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) != null
                    || sensorManager.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR) != null;
        } catch (Throwable t) {
            return false;
        }
    }

    private void probeAccessibility() {
        try {
            BinderStepReader reader = BinderStepReader.resolve();
            serviceAccessible = reader.serviceFound;
            methodAccessible = reader.method != null && reader.iface != null;
            resolvedMethodName = reader.method != null ? reader.method.getName() : null;
            bloodMethodAccessible = reader.bloodMethod != null && reader.iface != null;
            resolvedBloodMethodName = reader.bloodMethod != null ? reader.bloodMethod.getName() : null;
            Log.i(TAG, "Accessibility probe: service=" + serviceAccessible + " stepMethod=" + methodAccessible
                    + " resolved=" + resolvedMethodName + " bloodMethod=" + bloodMethodAccessible
                    + " bloodResolved=" + resolvedBloodMethodName + " detail=" + reader.detail);
            LogStore.getInstance().add(LogStore.CAT_STEPS,
                    "HSystemAssistStepCollector: accessibility service=" + serviceAccessible
                            + " stepMethod=" + methodAccessible + " resolved=" + resolvedMethodName
                            + " bloodMethod=" + bloodMethodAccessible + " bloodResolved=" + resolvedBloodMethodName);
        } catch (Throwable t) {
            serviceAccessible = false;
            methodAccessible = false;
            resolvedMethodName = null;
            bloodMethodAccessible = false;
            resolvedBloodMethodName = null;
            Log.w(TAG, "Accessibility probe failed", t);
            LogStore.getInstance().add(LogStore.CAT_STEPS,
                    "HSystemAssistStepCollector: accessibility probe failed: " + t.getMessage());
        }
    }

    private void pollOnce() {
        BinderStepReader reader = BinderStepReader.resolve();
        serviceAccessible = reader.serviceFound;
        methodAccessible = reader.method != null && reader.iface != null;
        bloodMethodAccessible = reader.bloodMethod != null && reader.iface != null;
        if (reader.method != null) resolvedMethodName = reader.method.getName();
        if (reader.bloodMethod != null) resolvedBloodMethodName = reader.bloodMethod.getName();

        if (isStepsSupported()) {
            Integer value = reader.readStepCount();
            if (value == null) {
                LogStore.getInstance().add(LogStore.CAT_STEPS,
                        "HSystemAssistStepCollector: step read returned no plausible value detail=" + reader.detail);
            } else if (value < 0) {
                LogStore.getInstance().add(LogStore.CAT_STEPS,
                        "HSystemAssistStepCollector: invalid negative step value=" + value);
            } else {
                long now = System.currentTimeMillis();
                boolean changed = value != lastValue;
                if (changed || (now - lastEmitMs) >= MIN_EMIT_INTERVAL_MS) {
                    lastEmitMs = now;
                    lastValue = value;
                    emitReading(value);
                }
            }
        } else if (hasSensorManagerStepSensor()) {
            LogStore.getInstance().add(LogStore.CAT_STEPS,
                    "HSystemAssistStepCollector: step polling inactive (SensorManager step sensor present)");
        } else if (!methodAccessible) {
            LogStore.getInstance().add(LogStore.CAT_STEPS,
                    "HSystemAssistStepCollector: step binder/method unavailable detail=" + reader.detail);
        }

        long now = System.currentTimeMillis();
        long bloodIntervalMs = Math.max(PollingCollectorSupport.MIN_INTERVAL_SEC, bloodIntervalSec) * 1000L;
        if (isRawBloodSourceSelected()) {
            LogStore.getInstance().add(LogStore.CAT_SENSOR,
                    "HSystemAssistStepCollector: blood polling skipped (blood source=raw)");
        } else if (isBloodSupported()) {
            if (lastBloodPollMs == 0L || (now - lastBloodPollMs) >= bloodIntervalMs) {
                lastBloodPollMs = now;
                pollBlood(reader);
            }
        } else {
            LogStore.getInstance().add(LogStore.CAT_STEPS,
                    "HSystemAssistStepCollector: blood unavailable detail=" + reader.detail);
        }

        if (isHeartSupported()) {
            if (lastHeartPollMs == 0L || (now - lastHeartPollMs) >= bloodIntervalMs) {
                lastHeartPollMs = now;
                pollHeart(reader);
            }
        } else if (hasSensorManagerHeartRateSensor()) {
            LogStore.getInstance().add(LogStore.CAT_HEART_RATE,
                    "HSystemAssistStepCollector: hsystem heart type 5 skipped (SensorManager heart_rate preferred; direct sensor present)");
        } else {
            LogStore.getInstance().add(LogStore.CAT_HEART_RATE,
                    "HSystemAssistStepCollector: hsystem heart type 5 unavailable detail=" + reader.detail);
        }
    }

    private void emitReading(int stepCount) {
        SensorReading r = new SensorReading();
        r.sensor = "steps";
        r.ts = System.currentTimeMillis();
        r.valueNum = (double) stepCount;
        r.unit = "count";
        r.accuracy = "unknown";
        r.source = SOURCE;
        r.quality = "ok";
        try {
            JSONObject raw = new JSONObject();
            raw.put("collector", "hsystemassist_binder");
            raw.put("method", resolvedMethodName);
            raw.put("stepcount", stepCount);
            r.raw = raw;
        } catch (Exception ignored) {
        }
        Log.i(TAG, "Emitting steps=" + stepCount + " method=" + resolvedMethodName);
        LogStore.getInstance().add(LogStore.CAT_STEPS,
                "HSystemAssistStepCollector: emitting steps=" + stepCount + " method=" + resolvedMethodName);
        if (listener != null) {
            try {
                listener.onReading(r);
            } catch (Exception e) {
                Log.w(TAG, "listener.onReading failed", e);
                LogStore.getInstance().add(LogStore.CAT_STEPS,
                        "HSystemAssistStepCollector: onReading failed: " + e.getMessage());
            }
        }
    }

    private void pollBlood(BinderStepReader reader) {
        String raw = reader.readBloodRaw(HSYSTEM_BLOOD_TYPE);
        if (raw == null) {
            LogStore.getInstance().add(LogStore.CAT_SENSOR,
                    "HSystemAssistStepCollector: blood read returned null detail=" + reader.detail);
            return;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || "null".equalsIgnoreCase(trimmed)) {
            LogStore.getInstance().add(LogStore.CAT_SENSOR,
                    "HSystemAssistStepCollector: blood read empty/null type=" + HSYSTEM_BLOOD_TYPE);
            return;
        }
        Double value = parseBloodValue(trimmed);
        if (value == null) {
            LogStore.getInstance().add(LogStore.CAT_SENSOR,
                    "HSystemAssistStepCollector: blood parse failed type=" + HSYSTEM_BLOOD_TYPE + " raw=" + truncateForLog(trimmed));
            return;
        }
        long now = System.currentTimeMillis();
        boolean changed = lastBloodValue == null || Math.abs(value - lastBloodValue) > 0.0001d
                || !trimmed.equals(lastBloodRaw);
        if (!changed && (now - lastBloodEmitMs) < MIN_BLOOD_EMIT_INTERVAL_MS) {
            return;
        }
        lastBloodEmitMs = now;
        lastBloodRaw = trimmed;
        lastBloodValue = value;
        emitBloodReading(value, trimmed);
    }

    private void emitBloodReading(double value, String rawString) {
        SensorReading r = new SensorReading();
        r.sensor = "blood";
        r.ts = System.currentTimeMillis();
        r.valueNum = value;
        r.unit = null; // Unknown unit from hsystemassist type 6; report raw numeric only.
        r.accuracy = "unknown";
        r.source = SOURCE;
        r.quality = "ok";
        try {
            JSONObject raw = new JSONObject();
            raw.put("collector", "hsystemassist_binder");
            raw.put("method", resolvedBloodMethodName);
            raw.put("type", HSYSTEM_BLOOD_TYPE);
            raw.put("rawString", rawString);
            raw.put("parsedValue", value);
            raw.put("origin", "hsystemassist_type6");
            raw.put("semantics_unconfirmed", true);
            raw.put("live_measurement", false);
            raw.put("measurement_source", "polled_binder_value");
            raw.put("note", "hsystemdata type 6 (blood); unit/semantics not confirmed - read-only polled binder value, no live measurement triggered");
            r.raw = raw;
        } catch (Exception ignored) {
        }
        Log.i(TAG, "Emitting blood=" + value + " raw=" + truncateForLog(rawString));
        LogStore.getInstance().add(LogStore.CAT_SENSOR,
                "HSystemAssistStepCollector: emitting blood=" + value + " method=" + resolvedBloodMethodName
                        + " raw=" + truncateForLog(rawString));
        if (listener != null) {
            try {
                listener.onReading(r);
            } catch (Exception e) {
                Log.w(TAG, "listener.onReading failed for blood", e);
                LogStore.getInstance().add(LogStore.CAT_SENSOR,
                        "HSystemAssistStepCollector: blood onReading failed: " + e.getMessage());
            }
        }
    }

    private void pollHeart(BinderStepReader reader) {
        String raw = reader.readBloodRaw(HSYSTEM_HEART_TYPE);
        if (raw == null) {
            LogStore.getInstance().add(LogStore.CAT_HEART_RATE,
                    "HSystemAssistStepCollector: hsystem heart read returned null type=" + HSYSTEM_HEART_TYPE + " detail=" + reader.detail);
            return;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || "null".equalsIgnoreCase(trimmed)) {
            LogStore.getInstance().add(LogStore.CAT_HEART_RATE,
                    "HSystemAssistStepCollector: hsystem heart read empty/null type=" + HSYSTEM_HEART_TYPE);
            return;
        }
        Double value = parseHeartValue(trimmed);
        if (value == null) {
            LogStore.getInstance().add(LogStore.CAT_HEART_RATE,
                    "HSystemAssistStepCollector: hsystem heart parse failed type=" + HSYSTEM_HEART_TYPE + " raw=" + truncateForLog(trimmed));
            return;
        }
        long now = System.currentTimeMillis();
        boolean changed = lastHeartValue == null || Math.abs(value - lastHeartValue) > 0.0001d
                || !trimmed.equals(lastHeartRaw);
        if (!changed && (now - lastHeartEmitMs) < MIN_HEART_EMIT_INTERVAL_MS) {
            return;
        }
        lastHeartEmitMs = now;
        lastHeartRaw = trimmed;
        lastHeartValue = value;
        emitHeartReading(value, trimmed);
    }

    private void emitHeartReading(double value, String rawString) {
        SensorReading r = new SensorReading();
        r.sensor = "hsystem_heart_rate";
        r.ts = System.currentTimeMillis();
        r.valueNum = value;
        r.unit = "bpm";
        r.accuracy = "unknown";
        r.source = SOURCE;
        r.quality = "ok";
        try {
            JSONObject raw = new JSONObject();
            raw.put("collector", "hsystemassist_binder");
            raw.put("method", resolvedBloodMethodName);
            raw.put("type", HSYSTEM_HEART_TYPE);
            raw.put("rawString", rawString);
            raw.put("parsedValue", value);
            raw.put("note", "hsystemdata type 5 (heart); read-only, separate from SensorManager heart_rate");
            r.raw = raw;
        } catch (Exception ignored) {
        }
        Log.i(TAG, "Emitting hsystem_heart_rate=" + value + " method=" + resolvedBloodMethodName + " raw=" + truncateForLog(rawString));
        LogStore.getInstance().add(LogStore.CAT_HEART_RATE,
                "HSystemAssistStepCollector: emitting hsystem_heart_rate=" + value + " method=" + resolvedBloodMethodName
                        + " raw=" + truncateForLog(rawString));
        if (listener != null) {
            try {
                listener.onReading(r);
            } catch (Exception e) {
                Log.w(TAG, "listener.onReading failed for hsystem_heart_rate", e);
                LogStore.getInstance().add(LogStore.CAT_HEART_RATE,
                        "HSystemAssistStepCollector: hsystem_heart_rate onReading failed: " + e.getMessage());
            }
        }
    }

    static Double parseBloodValue(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty() || "null".equalsIgnoreCase(s)) return null;
        // Common formats observed in hsystemdata: "minute-value,minute-value" or "time-value".
        // We pick the last plausible numeric component.
        String[] parts = s.split(",");
        for (int i = parts.length - 1; i >= 0; i--) {
            String part = parts[i].trim();
            if (part.isEmpty()) continue;
            Double v = parseBloodComponent(part);
            if (v != null) return v;
        }
        return parseBloodComponent(s);
    }

    static Double parseHeartValue(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty() || "null".equalsIgnoreCase(s)) return null;
        String[] parts = s.split(",");
        for (int i = parts.length - 1; i >= 0; i--) {
            String part = parts[i].trim();
            if (part.isEmpty()) continue;
            Double v = parseHeartComponent(part);
            if (v != null) return v;
        }
        return parseHeartComponent(s);
    }

    private static Double parseBloodComponent(String part) {
        if (part == null) return null;
        String p = part.trim();
        if (p.isEmpty()) return null;
        // Accept plain numeric
        Double direct = tryParseDouble(p);
        if (direct != null && isPlausibleBloodValue(direct)) return direct;

        // Accept "minute-value" or "time:value" or "time value" - take last numeric token.
        String[] tokens = p.split("[-:;\\s]+");
        for (int i = tokens.length - 1; i >= 0; i--) {
            Double v = tryParseDouble(tokens[i].trim());
            if (v != null && isPlausibleBloodValue(v)) return v;
        }

        // Fallback: extract all numbers and pick last plausible.
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("-?\\d+(?:\\.\\d+)?").matcher(p);
        Double last = null;
        while (m.find()) {
            Double v = tryParseDouble(m.group());
            if (v != null && isPlausibleBloodValue(v)) last = v;
        }
        return last;
    }

    private static Double parseHeartComponent(String part) {
        if (part == null) return null;
        String p = part.trim();
        if (p.isEmpty()) return null;
        Double direct = tryParseDouble(p);
        if (direct != null && isPlausibleHeartValue(direct)) return direct;
        String[] tokens = p.split("[-:;\\s]+");
        for (int i = tokens.length - 1; i >= 0; i--) {
            Double v = tryParseDouble(tokens[i].trim());
            if (v != null && isPlausibleHeartValue(v)) return v;
        }
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("-?\\d+(?:\\.\\d+)?").matcher(p);
        Double last = null;
        while (m.find()) {
            Double v = tryParseDouble(m.group());
            if (v != null && isPlausibleHeartValue(v)) last = v;
        }
        return last;
    }

    private static Double tryParseDouble(String s) {
        if (s == null) return null;
        String t = s.trim();
        if (t.isEmpty()) return null;
        if (!t.matches("-?\\d+(\\.\\d+)?")) return null;
        try {
            double v = Double.parseDouble(t);
            if (Double.isNaN(v) || Double.isInfinite(v)) return null;
            return v;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static boolean isPlausibleBloodValue(double v) {
        // Defensive range: blood type unknown (could be SpO2-like, glucose-like, pressure-like, etc).
        // Reject clearly impossible values but avoid over-assuming.
        return v >= 0d && v <= 1000d;
    }

    private static boolean isPlausibleHeartValue(double v) {
        // Conservative bpm range for hsystem heart type 5 (read-only, vendor format unconfirmed).
        return v >= 20d && v <= 250d;
    }

    private static String truncateForLog(String s) {
        if (s == null) return "null";
        String t = s.replace('\n', ' ').replace('\r', ' ');
        return t.length() > 120 ? t.substring(0, 120) + "..." : t;
    }

    /**
     * Resolves and invokes hsystemassist binder step count. No raw transact, no dangerous methods.
     */
    static final class BinderStepReader {
        final boolean serviceFound;
        final Object iface;
        final Method method;
        final Method bloodMethod;
        final String detail;

        private BinderStepReader(boolean serviceFound, Object iface, Method method, Method bloodMethod, String detail) {
            this.serviceFound = serviceFound;
            this.iface = iface;
            this.method = method;
            this.bloodMethod = bloodMethod;
            this.detail = detail;
        }

        static BinderStepReader resolve() {
            try {
                Class<?> smClass = Class.forName("android.os.ServiceManager");
                Method getService = smClass.getMethod("getService", String.class);
                Object binderObj = getService.invoke(null, "hsystemassist");
                if (!(binderObj instanceof IBinder)) {
                    return new BinderStepReader(false, null, null, null, binderObj == null ? "service_not_found" : "unexpected_type");
                }
                IBinder binder = (IBinder) binderObj;
                Object iface = null;
                // Prefer AIDL Stub.asInterface for proper proxy.
                String[] stubCandidates = new String[]{
                        "android.os.IHSystemAssist$Stub",
                        "com.android.server.os.IHSystemAssist$Stub"
                };
                for (String cn : stubCandidates) {
                    try {
                        Class<?> stub = Class.forName(cn);
                        Method asInterface = stub.getMethod("asInterface", IBinder.class);
                        iface = asInterface.invoke(null, binder);
                        if (iface != null) break;
                    } catch (Throwable ignored) {
                    }
                }
                // Fallback to direct interface class scan using binder proxy queryLocalInterface-like reflection? No - unsafe.
                // Try interface classes directly if asInterface not available.
                if (iface == null) {
                    String[] ifaceCandidates = new String[]{
                            "android.os.IHSystemAssist",
                            "com.android.server.os.IHSystemAssist"
                    };
                    for (String cn : ifaceCandidates) {
                        try {
                            Class<?> cls = Class.forName(cn);
                            if (cls.isInstance(binder)) {
                                iface = binder;
                                break;
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                }
                if (iface == null) {
                    return new BinderStepReader(true, null, null, null, "interface_unavailable");
                }
                Method chosen = null;
                int bestScore = Integer.MIN_VALUE;
                Method bloodChosen = null;
                int bestBloodScore = Integer.MIN_VALUE;
                for (Method m : iface.getClass().getMethods()) {
                    String name = m.getName();
                    if (isSafeBloodReadMethod(name) && m.getParameterTypes().length == 1
                            && isIntParam(m.getParameterTypes()[0]) && isStringReturn(m.getReturnType())) {
                        int score = bloodMethodScore(name);
                        if (score > bestBloodScore) {
                            bestBloodScore = score;
                            bloodChosen = m;
                        }
                    }
                    if (!isSafeStepReadMethod(name)) continue;
                    if (m.getParameterTypes().length != 0) continue;
                    if (!isNumericReturn(m.getReturnType())) continue;
                    int score = methodScore(name);
                    if (score > bestScore) {
                        bestScore = score;
                        chosen = m;
                    }
                }
                if (chosen != null) {
                    try { chosen.setAccessible(true); } catch (Throwable ignored) { }
                }
                if (bloodChosen != null) {
                    try { bloodChosen.setAccessible(true); } catch (Throwable ignored) { }
                }
                String detail = "resolvedStep:" + (chosen != null ? chosen.getName() : "none")
                        + ";resolvedBlood:" + (bloodChosen != null ? bloodChosen.getName() : "none");
                return new BinderStepReader(true, iface, chosen, bloodChosen, detail);
            } catch (Throwable t) {
                return new BinderStepReader(false, null, null, null, "resolve_error:" + t.getMessage());
            }
        }

        Integer readStepCount() {
            if (iface == null || method == null) return null;
            try {
                Object ret = method.invoke(iface);
                Double parsed = parseNumeric(ret);
                if (parsed == null) {
                    return null;
                }
                if (parsed < 0d || parsed > 2_000_000d) return null;
                long rounded = Math.round(parsed);
                if (rounded < 0L || rounded > 2_000_000L) return null;
                return Integer.valueOf((int) rounded);
            } catch (Throwable t) {
                Log.w(TAG, "readStepCount failed: " + t.getMessage());
                return null;
            }
        }

        String readBloodRaw(int type) {
            if (iface == null || bloodMethod == null) return null;
            try {
                Object ret = bloodMethod.invoke(iface, Integer.valueOf(type));
                if (ret == null) return null;
                String s = String.valueOf(ret);
                if (s == null) return null;
                s = s.trim();
                if (s.isEmpty() || "null".equalsIgnoreCase(s)) return null;
                return s;
            } catch (Throwable t) {
                Log.w(TAG, "readBloodRaw failed: " + t.getMessage());
                return null;
            }
        }

        private static boolean isIntParam(Class<?> p) {
            return p == int.class || p == Integer.class;
        }

        private static boolean isStringReturn(Class<?> ret) {
            return ret == String.class || CharSequence.class.isAssignableFrom(ret);
        }

        private static boolean isSafeBloodReadMethod(String name) {
            if (name == null) return false;
            String n = name.toLowerCase(Locale.US);
            if (n.contains("clear") || n.contains("clean") || n.contains("reset")
                    || n.contains("write") || n.contains("update") || n.contains("remove")
                    || n.contains("delete") || n.contains("insert") || n.contains("set")
                    || n.contains("start") || n.contains("stop") || n.contains("open")
                    || n.contains("close") || n.contains("register") || n.contains("unregister")) {
                // Allow get... (set is part of getSetpCount typo but blood methods we want are get*; be conservative)
                if (!(n.startsWith("get") || n.startsWith("read") || n.startsWith("query"))) return false;
            }
            return n.startsWith("get") && n.contains("hsystemdata") && n.contains("type");
        }

        private static int bloodMethodScore(String name) {
            String n = name.toLowerCase(Locale.US);
            if (n.equals("gethsystemdatabytype")) return 100;
            if (n.contains("gethsystemdata") && n.contains("type")) return 90;
            return 0;
        }

        private static boolean isNumericReturn(Class<?> ret) {
            if (ret == null) return false;
            return ret == int.class || ret == Integer.class
                    || ret == long.class || ret == Long.class
                    || ret == double.class || ret == Double.class
                    || ret == float.class || ret == Float.class
                    || Number.class.isAssignableFrom(ret);
        }

        private static int methodScore(String name) {
            String n = name.toLowerCase(Locale.US);
            if (n.equals("getsetpcount") || n.equals("getstepcount")) return 100;
            if (n.equals("getsteps") || n.equals("gettodaysteps") || n.equals("getcurrentsteps")) return 90;
            if (n.contains("setpcount") || n.contains("stepcount")) return 80;
            if (n.contains("step") || n.contains("setp")) return 70;
            return 0;
        }

        private static boolean isSafeStepReadMethod(String name) {
            if (name == null) return false;
            String n = name.toLowerCase(Locale.US);
            if (n.contains("set") && !(n.startsWith("get") || n.startsWith("read") || n.startsWith("query") || n.startsWith("is"))) {
                return false;
            }
            if (n.contains("clear") || n.contains("clean") || n.contains("reset")
                    || n.contains("open") || n.contains("close") || n.contains("write") || n.contains("update")
                    || n.contains("remove") || n.contains("delete") || n.contains("enable") || n.contains("disable")
                    || n.contains("start") || n.contains("stop") || n.contains("init") || n.contains("register")
                    || n.contains("unregister") || n.contains("destroy")) {
                return false;
            }
            return (n.contains("step") || n.contains("setp") || n.contains("pedometer"))
                    && (n.startsWith("get") || n.startsWith("read") || n.startsWith("query") || n.startsWith("is"));
        }

        private static Double parseNumeric(Object ret) {
            if (ret == null) return null;
            if (ret instanceof Number) {
                double v = ((Number) ret).doubleValue();
                if (Double.isNaN(v) || Double.isInfinite(v)) return null;
                return v;
            }
            String s = String.valueOf(ret).trim();
            if (s.matches("-?\\d+(\\.\\d+)?")) {
                try {
                    return Double.parseDouble(s);
                } catch (Exception ignored) {
                }
            }
            return null;
        }
    }
}
