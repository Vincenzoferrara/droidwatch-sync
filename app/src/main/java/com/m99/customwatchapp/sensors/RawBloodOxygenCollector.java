package com.m99.customwatchapp.sensors;

import android.content.Context;
import android.util.Log;

import com.m99.customwatchapp.debug.LogStore;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;


/**
 * Best-effort raw/direct blood-oxygen collector.
 *
 * <p>Attempts read-only sysfs/vendor driver reads for SpO2/blood-oxygen-like values.
 * This is intentionally conservative: no writes, no root, no fake data. If no readable
 * numeric value is found, nothing is emitted.
 *
 * <p>Static evidence (HscHeartRateApk/com.a.a.a) shows hrs3300 sysfs paths including
 * {@code /sys/class/hrdrv/hrs3300/spo2h}. Runtime readability from an unprivileged app
 * is device-dependent and must be confirmed on-device.
 *
 * <p>Poll/cached sysfs probe: no motion-pause. Charging pauses polling.
 */
public class RawBloodOxygenCollector implements SensorCollector {
    private static final String TAG = "GBW/RawBlood";
    public static final String SOURCE = "raw_sysfs_spo2";
    public static final String PREF_BLOOD_SOURCE = "blood_source";
    public static final String MODE_HSYSTEMASSIST = "hsystemassist";
    public static final String MODE_RAW = "raw";
    public static final int MIN_INTERVAL_SEC = 30;
    public static final int DEFAULT_INTERVAL_SEC = 60;
    public static final int MAX_INTERVAL_SEC = 86400; // up to once per day (except steps)

    private static final long MIN_EMIT_INTERVAL_MS = 60_000L;

    private final Context context;
    private final SensorManagerCollector.ReadingListener listener;
    private final PollingCollectorSupport poller;

    private volatile Double lastValue = null;
    private volatile String lastPath = null;

    public RawBloodOxygenCollector(Context context, SensorManagerCollector.ReadingListener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
        this.poller = new PollingCollectorSupport(TAG, LogStore.CAT_SENSOR, "gbw-raw-blood-poll",
                MIN_EMIT_INTERVAL_MS, this::pollOnce);
    }

    @Override
    public String getSourceName() {
        return SOURCE;
    }

    public static boolean isRawMode(Context context) {
        if (context == null) return false;
        try {
            String v = context.getApplicationContext()
                    .getSharedPreferences("gbw_prefs", Context.MODE_PRIVATE)
                    .getString(PREF_BLOOD_SOURCE, MODE_HSYSTEMASSIST);
            return MODE_RAW.equalsIgnoreCase(v);
        } catch (Exception ignored) {
            return false;
        }
    }

    @Override
    public List<SensorCapability> getCapabilities() {
        List<SensorCapability> caps = new ArrayList<>();
        if (isRawMode(context)) {
            caps.add(new SensorCapability("blood", true, true, true, false, SOURCE));
        } else {
            caps.add(SensorCapability.unsupported("blood"));
        }
        return caps;
    }

    @Override
    public void start() {
        if (!isRawMode(context)) {
            Log.i(TAG, "Not starting: blood source is not raw");
            LogStore.getInstance().add(LogStore.CAT_SENSOR, "RawBloodOxygenCollector: not started (blood source != raw)");
            return;
        }
        poller.start(3L);
        Log.i(TAG, "Started raw blood/oxygen polling every " + poller.getIntervalSec() + "s");
        LogStore.getInstance().add(LogStore.CAT_SENSOR,
                "RawBloodOxygenCollector: started (raw sysfs mode) intervalSec=" + poller.getIntervalSec()
                        + " (poll/cached source; no motion-pause)");
    }

    @Override
    public void stop() {
        poller.stop();
        Log.i(TAG, "Stopped");
        LogStore.getInstance().add(LogStore.CAT_SENSOR, "RawBloodOxygenCollector: stopped");
    }

    @Override
    public boolean hasAnySupportedCapability() {
        return isRawMode(context);
    }

    @Override
    public void requestRefresh() {
        LogStore.getInstance().add(LogStore.CAT_SENSOR, "RawBloodOxygenCollector: refresh requested");
        if (!isRawMode(context)) {
            LogStore.getInstance().add(LogStore.CAT_SENSOR, "RawBloodOxygenCollector: refresh skipped (source != raw)");
            return;
        }
        poller.requestRefresh();
    }

    public void setCharging(boolean charging) { poller.setCharging(charging); }
    public boolean isCharging() { return poller.isCharging(); }
    public void setIntervalSec(int sec) { poller.setIntervalSec(sec); }
    public int getIntervalSec() { return poller.getIntervalSec(); }

    private void pollOnce() {
        if (!isRawMode(context)) return;
        ProbeResult r = probeSysfs();
        if (r == null || r.value == null) {
            LogStore.getInstance().add(LogStore.CAT_SENSOR,
                    "RawBloodOxygenCollector: no readable raw blood value (no fake data emitted)");
            return;
        }

        long now = System.currentTimeMillis();
        boolean changed = lastValue == null || Math.abs(r.value - lastValue) > 0.0001d
                || (r.path != null && !r.path.equals(lastPath));
        if (!poller.shouldEmit(now, changed)) {
            LogStore.getInstance().add(LogStore.CAT_SENSOR,
                    "RawBloodOxygenCollector: value available but throttled value=" + r.value + " changed=" + changed);
            return;
        }
        poller.markEmitted(now);
        lastValue = r.value;
        lastPath = r.path;
        emit(r);
    }

    private void emit(ProbeResult r) {
        SensorReading reading = new SensorReading();
        reading.sensor = "blood";
        reading.ts = System.currentTimeMillis();
        reading.valueNum = r.value;
        reading.unit = null; // do not guess unit
        reading.accuracy = "unknown";
        reading.source = SOURCE;
        reading.quality = "ok";
        try {
            JSONObject raw = new JSONObject();
            raw.put("collector", "raw_sysfs_spo2");
            raw.put("path", r.path);
            raw.put("rawString", r.rawString);
            raw.put("parsedValue", r.value);
            raw.put("semantics_unconfirmed", true);
            raw.put("live_measurement", false);
            raw.put("measurement_source", "polled_sysfs_probe");
            raw.put("note", "Best-effort read-only sysfs probe; value/unit not vendor-validated. No fake data.");
            reading.raw = raw;
        } catch (Exception ignored) {
        }
        Log.i(TAG, "Emitting raw blood=" + r.value + " path=" + r.path);
        LogStore.getInstance().add(LogStore.CAT_SENSOR,
                "RawBloodOxygenCollector: emitting blood=" + r.value + " source=" + SOURCE
                        + " path=" + r.path + " raw=" + truncateForLog(r.rawString));
        if (listener != null) {
            try {
                listener.onReading(reading);
            } catch (Exception e) {
                Log.w(TAG, "listener.onReading failed", e);
                LogStore.getInstance().add(LogStore.CAT_SENSOR,
                        "RawBloodOxygenCollector: onReading failed: " + e.getMessage());
            }
        }
    }

    static final class ProbeResult {
        final Double value;
        final String path;
        final String rawString;
        ProbeResult(Double value, String path, String rawString) {
            this.value = value;
            this.path = path;
            this.rawString = rawString;
        }
    }

    static List<String> candidatePaths() {
        Set<String> out = new LinkedHashSet<>();
        // Static evidence from HscHeartRateApk com.a.a.a (hrs3300 driver): type 4 -> spo2h.
        out.add("/sys/class/hrdrv/hrs3300/spo2h");
        // Conservative additional candidates (may or may not exist / be readable).
        out.add("/sys/class/hrdrv/hrs3300/spo2");
        out.add("/sys/class/hrdrv/hrs3300/oximeter");
        out.add("/sys/class/hrdrv/bd1662/spo2");
        out.add("/sys/class/hrdrv/bd1662/spo2h");
        out.add("/sys/class/hrdrv/bd1662/oximeter");
        out.add("/sys/bus/iio/devices/iio:device0/in_spo2_input");
        out.add("/sys/bus/iio/devices/iio:device1/in_spo2_input");
        out.add("/sys/bus/iio/devices/iio:device0/in_oxygen_input");
        out.add("/sys/bus/iio/devices/iio:device1/in_oxygen_input");
        return new ArrayList<>(out);
    }

    ProbeResult probeSysfs() {
        for (String path : candidatePaths()) {
            try {
                File f = new File(path);
                if (!f.exists() || !f.isFile()) continue;
                if (!f.canRead()) {
                    LogStore.getInstance().add(LogStore.CAT_SENSOR,
                            "RawBloodOxygenCollector: path exists but not readable: " + path);
                    continue;
                }
                String content = readSmall(f, 128);
                if (content == null) continue;
                String trimmed = content.trim();
                if (trimmed.isEmpty() || "null".equalsIgnoreCase(trimmed)) continue;
                Double parsed = parseValue(trimmed, path);
                if (parsed != null) {
                    LogStore.getInstance().add(LogStore.CAT_SENSOR,
                            "RawBloodOxygenCollector: readable candidate " + path + "=" + truncateForLog(trimmed));
                    return new ProbeResult(parsed, path, trimmed);
                }
                LogStore.getInstance().add(LogStore.CAT_SENSOR,
                        "RawBloodOxygenCollector: readable but unparsed " + path + "=" + truncateForLog(trimmed));
            } catch (SecurityException se) {
                LogStore.getInstance().add(LogStore.CAT_SENSOR,
                        "RawBloodOxygenCollector: denied " + path + " (" + se.getMessage() + ")");
            } catch (Throwable t) {
                LogStore.getInstance().add(LogStore.CAT_SENSOR,
                        "RawBloodOxygenCollector: error " + path + " (" + t.getMessage() + ")");
            }
        }
        return null;
    }

    static Double parseValue(String raw, String path) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty()) return null;
        Double direct = tryParseDouble(s);
        if (direct != null && isPlausible(direct, path)) return direct;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("-?\\d+(?:\\.\\d+)?").matcher(s);
        Double last = null;
        while (m.find()) {
            Double v = tryParseDouble(m.group());
            if (v != null && isPlausible(v, path)) last = v;
        }
        return last;
    }

    static boolean isPlausible(double v, String path) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return false;
        String p = path == null ? "" : path.toLowerCase(Locale.US);
        if (p.contains("spo2") || p.contains("oxim")) return v >= 0d && v <= 100d;
        // heartrate/up/down from hrs3300 are not blood oxygen; avoid mislabeling as blood.
        if (p.endsWith("/heartrate") || p.endsWith("/up") || p.endsWith("/down")) return false;
        return v >= 0d && v <= 1000d;
    }

    private static Double tryParseDouble(String s) {
        if (s == null) return null;
        String t = s.trim();
        if (!t.matches("-?\\d+(\\.\\d+)?")) return null;
        try {
            double v = Double.parseDouble(t);
            if (Double.isNaN(v) || Double.isInfinite(v)) return null;
            return v;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String readSmall(File f, int maxChars) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new FileReader(f))) {
            char[] buf = new char[128];
            int n;
            while (sb.length() < maxChars && (n = br.read(buf, 0, Math.min(buf.length, maxChars - sb.length()))) >= 0) {
                sb.append(buf, 0, n);
            }
        }
        return sb.toString();
    }

    private static String truncateForLog(String s) {
        if (s == null) return "null";
        String t = s.replace('\n', ' ').replace('\r', ' ');
        return t.length() > 120 ? t.substring(0, 120) + "..." : t;
    }
}
