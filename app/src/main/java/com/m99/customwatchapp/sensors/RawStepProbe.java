package com.m99.customwatchapp.sensors;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorManager;
import android.os.Build;

import com.m99.customwatchapp.debug.LogStore;

import org.json.JSONArray;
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
 * Best-effort raw step sensor probe. Read-only, no root required.
 * Does not fabricate values; only reports what was found/readable/denied.
 */
public final class RawStepProbe {

    public static final class ProbeResult {
        public final JSONObject json;
        public final String summary;
        public final Double detectedValue;
        public final String detectedSource;
        public final String detectedPath;

        ProbeResult(JSONObject json, String summary, Double detectedValue, String detectedSource, String detectedPath) {
            this.json = json;
            this.summary = summary;
            this.detectedValue = detectedValue;
            this.detectedSource = detectedSource;
            this.detectedPath = detectedPath;
        }
    }

    private RawStepProbe() {}

    public static ProbeResult probe(Context context) {
        JSONObject root = new JSONObject();
        JSONArray sensorMatches = new JSONArray();
        JSONArray pathChecks = new JSONArray();
        JSONArray readableValues = new JSONArray();
        Double detectedValue = null;
        String detectedSource = null;
        String detectedPath = null;
        int found = 0;
        int readable = 0;
        int denied = 0;
        try {
            root.put("ts", System.currentTimeMillis());
            root.put("api", Build.VERSION.SDK_INT);
            root.put("device", Build.DEVICE);
            root.put("model", Build.MODEL);

            // 1) SensorManager: any sensor whose name/stringType/vendor contains step/pedometer
            try {
                SensorManager sm = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
                if (sm == null) {
                    LogStore.getInstance().add(LogStore.CAT_STEPS, "RawStepProbe: SensorManager unavailable");
                } else {
                    List<Sensor> all = sm.getSensorList(Sensor.TYPE_ALL);
                    root.put("sensorManagerCount", all.size());
                    for (Sensor s : all) {
                        String name = safe(s.getName());
                        String vendor = safe(s.getVendor());
                        String typeStr = safe(typeString(s));
                        String hay = (name + " " + vendor + " " + typeStr).toLowerCase(Locale.US);
                        boolean match = hay.contains("step") || hay.contains("pedometer");
                        if (match) {
                            JSONObject o = new JSONObject();
                            o.put("name", name);
                            o.put("vendor", vendor);
                            o.put("type", s.getType());
                            o.put("stringType", typeStr);
                            o.put("reportingMode", reportingMode(s));
                            o.put("maxRange", s.getMaximumRange());
                            o.put("resolution", s.getResolution());
                            sensorMatches.put(o);
                            found++;
                            LogStore.getInstance().add(LogStore.CAT_STEPS,
                                    "RawStepProbe: SensorManager match type=" + s.getType()
                                            + " name=" + name + " stringType=" + typeStr + " vendor=" + vendor);
                        }
                    }
                }
            } catch (Exception e) {
                LogStore.getInstance().add(LogStore.CAT_STEPS, "RawStepProbe: SensorManager scan failed: " + e.getMessage());
                root.put("sensorManagerError", String.valueOf(e.getMessage()));
            }

            // 2) sysfs/proc/vendor path probe (read-only)
            List<String> candidates = collectCandidatePaths();
            root.put("candidatePathCount", candidates.size());
            for (String path : candidates) {
                JSONObject p = new JSONObject();
                p.put("path", path);
                try {
                    File f = new File(path);
                    boolean exists = f.exists();
                    p.put("exists", exists);
                    if (!exists) {
                        p.put("status", "missing");
                        pathChecks.put(p);
                        continue;
                    }
                    found++;
                    p.put("isFile", f.isFile());
                    p.put("isDir", f.isDirectory());
                    p.put("canRead", f.canRead());
                    if (f.isDirectory()) {
                        String[] kids = f.list();
                        int kcount = kids == null ? -1 : kids.length;
                        p.put("childCount", kcount);
                        if (kids == null) {
                            p.put("status", "denied");
                            denied++;
                            LogStore.getInstance().add(LogStore.CAT_STEPS, "RawStepProbe: dir denied " + path);
                        } else {
                            p.put("status", "dir");
                            JSONArray sampleKids = new JSONArray();
                            int max = Math.min(kids.length, 20);
                            for (int i = 0; i < max; i++) sampleKids.put(kids[i]);
                            p.put("childrenSample", sampleKids);
                            LogStore.getInstance().add(LogStore.CAT_STEPS, "RawStepProbe: dir found " + path + " children=" + kcount);
                        }
                        pathChecks.put(p);
                        continue;
                    }
                    if (!f.canRead()) {
                        p.put("status", "denied");
                        denied++;
                        LogStore.getInstance().add(LogStore.CAT_STEPS, "RawStepProbe: denied " + path);
                        pathChecks.put(p);
                        continue;
                    }
                    // read-only, small read
                    String content = readSmall(f, 256);
                    p.put("status", "readable");
                    p.put("contentPreview", content);
                    readable++;
                    LogStore.getInstance().add(LogStore.CAT_STEPS, "RawStepProbe: readable " + path + " value=" + trimForLog(content));
                    pathChecks.put(p);

                    Double parsed = parseStepLikeValue(path, content);
                    if (parsed != null) {
                        JSONObject rv = new JSONObject();
                        rv.put("path", path);
                        rv.put("value", parsed);
                        rv.put("raw", content);
                        readableValues.put(rv);
                        if (detectedValue == null && isPlausibleStepPath(path)) {
                            detectedValue = parsed;
                            detectedSource = "raw_sysfs_probe:" + path;
                            detectedPath = path;
                        }
                    }
                } catch (SecurityException se) {
                    p.put("status", "denied");
                    p.put("error", String.valueOf(se.getMessage()));
                    denied++;
                    LogStore.getInstance().add(LogStore.CAT_STEPS, "RawStepProbe: denied " + path + " (" + se.getMessage() + ")");
                    pathChecks.put(p);
                } catch (Exception e) {
                    p.put("status", "error");
                    p.put("error", String.valueOf(e.getMessage()));
                    LogStore.getInstance().add(LogStore.CAT_STEPS, "RawStepProbe: error " + path + " (" + e.getMessage() + ")");
                    pathChecks.put(p);
                }
            }

            root.put("sensorMatches", sensorMatches);
            root.put("pathChecks", pathChecks);
            root.put("readableValues", readableValues);
            root.put("found", found);
            root.put("readable", readable);
            root.put("denied", denied);
            if (detectedValue != null) {
                root.put("detectedValue", detectedValue);
                root.put("detectedSource", detectedSource);
                root.put("detectedPath", detectedPath);
            }
        } catch (Exception e) {
            try { root.put("fatal", String.valueOf(e.getMessage())); } catch (Exception ignored) {}
            LogStore.getInstance().add(LogStore.CAT_STEPS, "RawStepProbe: fatal " + e.getMessage());
        }
        String summary = "found=" + found + " readable=" + readable + " denied=" + denied
                + " sensorMatches=" + sensorMatches.length()
                + " numericValues=" + readableValues.length()
                + (detectedValue != null ? " detected=" + detectedValue + "@" + detectedPath : " detected=none");
        LogStore.getInstance().add(LogStore.CAT_STEPS, "RawStepProbe: " + summary);
        return new ProbeResult(root, summary, detectedValue, detectedSource, detectedPath);
    }

    private static List<String> collectCandidatePaths() {
        Set<String> out = new LinkedHashSet<>();
        // Explicit/common candidates
        String[] explicit = new String[]{
                "/sys/class/misc/stepcounter/steps",
                "/sys/class/misc/stepcounter/step_counter",
                "/sys/class/misc/stepcounter/stepcount",
                "/sys/class/misc/pedometer/steps",
                "/sys/class/misc/pedometer/step_counter",
                "/sys/devices/virtual/misc/stepcounter/steps",
                "/sys/devices/virtual/misc/stepcounter/step_counter",
                "/proc/driver/stepcounter",
                "/proc/stepcounter",
                "/sys/bus/iio/devices/iio:device0/in_steps_input",
                "/sys/bus/iio/devices/iio:device1/in_steps_input",
        };
        out.addAll(Arrays.asList(explicit));

        // Pattern scans (shallow, read-only)
        scanGlob("/sys/class", out);
        scanGlob("/sys/devices", out);
        scanGlob("/sys/bus/platform/devices", out);
        scanGlob("/sys/bus/iio/devices", out);
        scanGlob("/proc", out);

        return new ArrayList<>(out);
    }

    private static void scanGlob(String basePath, Set<String> out) {
        try {
            File base = new File(basePath);
            if (!base.exists() || !base.isDirectory()) return;
            File[] children = base.listFiles();
            if (children == null) return;
            for (File child : children) {
                String name = child.getName().toLowerCase(Locale.US);
                String full = child.getAbsolutePath();
                boolean nameMatch = name.contains("step") || name.contains("pedometer")
                        || name.contains("sc7a20") || name.contains("mc34xx")
                        || name.contains("hrs3300");
                if (nameMatch) {
                    out.add(full);
                    // also inspect common files inside matching dir
                    if (child.isDirectory()) {
                        String[] inner = new String[]{"steps", "step", "step_counter", "stepcount", "pedometer", "value", "count"};
                        for (String in : inner) {
                            File f = new File(child, in);
                            out.add(f.getAbsolutePath());
                        }
                        File[] kids = child.listFiles();
                        if (kids != null) {
                            for (File k : kids) {
                                String kn = k.getName().toLowerCase(Locale.US);
                                if (kn.contains("step") || kn.contains("pedom") || kn.contains("count")) {
                                    out.add(k.getAbsolutePath());
                                }
                            }
                        }
                    }
                }
                // For /sys/devices, scan one level deeper for *step* dirs
                if ("/sys/devices".equals(basePath) && child.isDirectory()) {
                    File[] lvl2 = child.listFiles();
                    if (lvl2 != null) {
                        for (File c2 : lvl2) {
                            String n2 = c2.getName().toLowerCase(Locale.US);
                            if (n2.contains("step") || n2.contains("pedometer")) {
                                out.add(c2.getAbsolutePath());
                                if (c2.isDirectory()) {
                                    File[] kids = c2.listFiles();
                                    if (kids != null) {
                                        for (File k : kids) {
                                            String kn = k.getName().toLowerCase(Locale.US);
                                            if (kn.contains("step") || kn.contains("pedom") || kn.equals("value") || kn.equals("count")) {
                                                out.add(k.getAbsolutePath());
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } catch (SecurityException ignored) {
            LogStore.getInstance().add(LogStore.CAT_STEPS, "RawStepProbe: scan denied " + basePath);
        } catch (Exception ignored) {
        }
    }

    private static String readSmall(File f, int maxChars) {
        StringBuilder sb = new StringBuilder();
        BufferedReader br = null;
        try {
            br = new BufferedReader(new FileReader(f));
            char[] buf = new char[128];
            int n;
            while (sb.length() < maxChars && (n = br.read(buf, 0, Math.min(buf.length, maxChars - sb.length()))) != -1) {
                sb.append(buf, 0, n);
            }
        } catch (Exception e) {
            return "ERROR:" + e.getMessage();
        } finally {
            try { if (br != null) br.close(); } catch (Exception ignored) {}
        }
        return sb.toString().trim();
    }

    private static Double parseStepLikeValue(String path, String content) {
        if (content == null) return null;
        String s = content.trim();
        if (s.isEmpty() || s.startsWith("ERROR:")) return null;
        // reject obvious binary/control junk
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 32 && c != '\n' && c != '\r' && c != '\t') return null;
        }
        // plain integer
        if (s.matches("-?\\d+")) {
            try {
                long v = Long.parseLong(s);
                if (v >= 0 && v <= 2_000_000L) return (double) v;
            } catch (Exception ignored) {}
            return null;
        }
        // key=value or key: value lines
        String[] lines = s.split("\\r?\\n");
        for (String line : lines) {
            String l = line.trim().toLowerCase(Locale.US);
            if (!(l.contains("step") || l.contains("pedom") || l.contains("count"))) continue;
            String[] parts = line.split("[:=\\s]+");
            for (int i = parts.length - 1; i >= 0; i--) {
                String p = parts[i].trim();
                if (p.matches("-?\\d+")) {
                    try {
                        long v = Long.parseLong(p);
                        if (v >= 0 && v <= 2_000_000L) return (double) v;
                    } catch (Exception ignored) {}
                }
            }
        }
        return null;
    }

    private static boolean isPlausibleStepPath(String path) {
        String p = path.toLowerCase(Locale.US);
        // avoid generic count/value files unless clearly step/pedometer related
        if (p.contains("step") || p.contains("pedom")) return true;
        return false;
    }

    private static String typeString(Sensor s) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT_WATCH) {
            try {
                String t = s.getStringType();
                return t == null ? "" : t;
            } catch (Exception ignored) {}
        }
        return "";
    }

    private static String reportingMode(Sensor s) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            try {
                int m = s.getReportingMode();
                switch (m) {
                    case Sensor.REPORTING_MODE_CONTINUOUS: return "continuous";
                    case Sensor.REPORTING_MODE_ON_CHANGE: return "on_change";
                    case Sensor.REPORTING_MODE_ONE_SHOT: return "one_shot";
                    case Sensor.REPORTING_MODE_SPECIAL_TRIGGER: return "special_trigger";
                    default: return String.valueOf(m);
                }
            } catch (Exception ignored) {}
        }
        return "unknown";
    }

    private static String safe(String s) { return s == null ? "" : s; }

    private static String trimForLog(String s) {
        if (s == null) return "null";
        String t = s.replace('\n', '\\').replace('\r', '\\');
        if (t.length() > 120) return t.substring(0, 120) + "...";
        return t;
    }
}
