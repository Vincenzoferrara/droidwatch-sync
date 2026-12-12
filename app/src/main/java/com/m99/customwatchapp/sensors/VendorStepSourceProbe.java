package com.m99.customwatchapp.sensors;

import android.content.Context;
import android.os.Build;
import android.os.IBinder;

import com.m99.customwatchapp.debug.LogStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Locale;

/**
 * Best-effort probe for vendor/framework step sources (M99/H20-focused).
 * Read-only/capability-safe: no root, no device modification, no fake data.
 *
 * <p>Non-native step sources (vendor app/service paths), separated by device model.
 * Probes:
 * 1) Reflection on com.hsc.gsensor.StepControl and com.smart.cc.stepcounter.PEDOMETERALG
 * 2) hsystemassist binder (ServiceManager.getService)
 * 3) Readability of /data/system/steps and /data/system/hsystemdata.xml
 *
 * Only emits a detected numeric step value when obtained from a safe read method that returns
 * a plausible value; caller decides whether to emit SensorReading.
 */
public final class VendorStepSourceProbe {

    public static final class ProbeResult {
        public final JSONObject json;
        public final String summary;
        public final Double detectedValue;
        public final String detectedSource;
        public final String detectedDetail;

        ProbeResult(JSONObject json, String summary, Double detectedValue, String detectedSource, String detectedDetail) {
            this.json = json;
            this.summary = summary;
            this.detectedValue = detectedValue;
            this.detectedSource = detectedSource;
            this.detectedDetail = detectedDetail;
        }
    }

    private VendorStepSourceProbe() {}

    private static final class StepCandidate {
        final double value;
        final String source;
        final String detail;
        final String method;
        final int score;

        StepCandidate(double value, String source, String detail, String method) {
            this.value = value;
            this.source = source;
            this.detail = detail;
            this.method = method;
            this.score = stepCandidateScore(value, source, method);
        }
    }

    private static int stepCandidateScore(double value, String source, String method) {
        int score = 0;
        if (value > 0d) score += 100; // prefer real non-zero over 0
        if ("hsystemassist".equals(source)) score += 20; // binder getSetpCount is a real vendor source
        if ("vendor_reflection".equals(source)) score += 10;
        if (method != null) {
            String n = method.toLowerCase(Locale.US);
            if (n.contains("getsetpcount") || n.equals("getstepcount") || n.equals("getsteps")) score += 10;
            if (n.equals("getgsensorsteps") || n.equals("getpedometersteps") || n.equals("gettodaysteps") || n.equals("getcurrentsteps")) score += 5;
            if (n.equals("getstepvalue")) score -= 5; // observed to return 0 on target device
        }
        return score;
    }

    private static StepCandidate betterStepCandidate(StepCandidate current, StepCandidate candidate) {
        if (candidate == null) return current;
        if (current == null) return candidate;
        return candidate.score > current.score ? candidate : current;
    }

    private static StepCandidate candidateFromJson(JSONObject o, String source, String detailPrefix) {
        if (o == null || !o.has("detectedValue")) return null;
        double v = o.optDouble("detectedValue", Double.NaN);
        if (Double.isNaN(v) || Double.isInfinite(v) || !isPlausibleStepValue(v)) return null;
        String method = o.optString("detectedMethod", null);
        String detail = detailPrefix;
        if (method != null && !method.isEmpty() && !"null".equals(method)) {
            detail = detailPrefix + "#" + method;
        }
        return new StepCandidate(v, source, detail, method);
    }

    public static ProbeResult probe(Context context) {
        JSONObject root = new JSONObject();
        JSONArray classes = new JSONArray();
        JSONObject binder = new JSONObject();
        JSONArray storage = new JSONArray();
        StepCandidate best = null;
        int accessibleClasses = 0;
        int readableMethods = 0;
        int valuesFound = 0;
        try {
            root.put("ts", System.currentTimeMillis());
            root.put("api", Build.VERSION.SDK_INT);
            root.put("device", Build.DEVICE);
            root.put("model", Build.MODEL);
            root.put("probe", "vendor_step_sources");

            // 1) Reflection probe for vendor classes
            String[] classNames = new String[]{
                    "com.hsc.gsensor.StepControl",
                    "com.smart.cc.stepcounter.PEDOMETERALG"
            };
            for (String cn : classNames) {
                JSONObject cr = probeVendorClass(cn);
                classes.put(cr);
                if (cr.optBoolean("accessible", false)) accessibleClasses++;
                readableMethods += cr.optInt("safeReadMethodsInvoked", 0);
                StepCandidate c = candidateFromJson(cr, "vendor_reflection", cn);
                if (c != null) {
                    valuesFound++;
                    best = betterStepCandidate(best, c);
                }
            }
            root.put("vendorClasses", classes);

            // 2) hsystemassist binder probe
            binder = probeHSystemAssistBinder();
            root.put("hsystemassistBinder", binder);
            StepCandidate binderCandidate = candidateFromJson(binder, "hsystemassist", "hsystemassist");
            if (binderCandidate != null) {
                valuesFound++;
                best = betterStepCandidate(best, binderCandidate);
            }

            // 3) Storage readability probe (expected denied)
            String[] paths = new String[]{"/data/system/steps", "/data/system/hsystemdata.xml"};
            for (String p : paths) {
                storage.put(probeStoragePath(p));
            }
            root.put("storageProbe", storage);

            root.put("accessibleClasses", accessibleClasses);
            root.put("safeReadMethodsInvoked", readableMethods);
            root.put("valuesFound", valuesFound);
            if (best != null) {
                root.put("detectedValue", best.value);
                root.put("detectedSource", best.source);
                root.put("detectedDetail", best.detail);
                root.put("detectedScore", best.score);
            }
        } catch (Exception e) {
            try { root.put("fatal", String.valueOf(e.getMessage())); } catch (Exception ignored) {}
            log("VendorStepSourceProbe: fatal " + e.getMessage());
        }

        Double detectedValue = best != null ? Double.valueOf(best.value) : null;
        String detectedSource = best != null ? best.source : null;
        String detectedDetail = best != null ? best.detail : null;

        String summary = "classesAccessible=" + accessibleClasses
                + " safeReads=" + readableMethods
                + " valuesFound=" + valuesFound
                + " binder=" + binder.optString("status", "unknown")
                + (detectedValue != null ? " detected=" + formatNum(detectedValue) + " source=" + detectedSource : " detected=none");
        rootPutSafe(root, "summary", summary);
        log("VendorStepSourceProbe: " + summary);
        return new ProbeResult(root, summary, detectedValue, detectedSource, detectedDetail);
    }

    private static JSONObject probeVendorClass(String className) {
        JSONObject o = new JSONObject();
        rootPutSafe(o, "className", className);
        try {
            Class<?> cls;
            try {
                cls = Class.forName(className);
            } catch (Throwable t) {
                rootPutSafe(o, "accessible", false);
                rootPutSafe(o, "status", "not_found");
                rootPutSafe(o, "error", String.valueOf(t));
                log("VendorStepSourceProbe: " + className + " not accessible: " + t);
                return o;
            }
            rootPutSafe(o, "accessible", true);
            rootPutSafe(o, "status", "found");
            rootPutSafe(o, "modifiers", Modifier.toString(cls.getModifiers()));
            rootPutSafe(o, "classLoader", cls.getClassLoader() == null ? "bootstrap" : String.valueOf(cls.getClassLoader().getClass()));

            JSONArray ctors = new JSONArray();
            try {
                for (Constructor<?> c : cls.getDeclaredConstructors()) {
                    ctors.put(Modifier.toString(c.getModifiers()) + " " + c.getName() + params(c.getParameterTypes()));
                }
            } catch (Throwable t) { rootPutSafe(o, "constructorsError", String.valueOf(t)); }
            rootPutSafe(o, "constructors", ctors);

            JSONArray methods = new JSONArray();
            Method[] declared = new Method[0];
            try {
                declared = cls.getDeclaredMethods();
            } catch (Throwable t) {
                rootPutSafe(o, "methodsError", String.valueOf(t));
            }
            for (Method m : declared) {
                String sig = Modifier.toString(m.getModifiers()) + " " + m.getReturnType().getName() + " " + m.getName() + params(m.getParameterTypes());
                methods.put(sig);
            }
            rootPutSafe(o, "methods", methods);

            JSONArray fields = new JSONArray();
            try {
                for (Field f : cls.getDeclaredFields()) {
                    fields.put(Modifier.toString(f.getModifiers()) + " " + f.getType().getName() + " " + f.getName());
                }
            } catch (Throwable t) { rootPutSafe(o, "fieldsError", String.valueOf(t)); }
            rootPutSafe(o, "fields", fields);

            log("VendorStepSourceProbe: " + className + " found; methods=" + methods.length() + " fields=" + fields.length() + " ctors=" + ctors.length());

            // Safe read-only method invocations - only known read methods with no args.
            int invoked = 0;
            JSONArray invocations = new JSONArray();
            Double detected = null;
            String detectedMethod = null;
            int detectedScore = Integer.MIN_VALUE;
            for (Method m : declared) {
                String name = m.getName();
                if (!isSafeReadMethod(name)) continue;
                if (m.getParameterTypes().length != 0) {
                    JSONObject inv = new JSONObject();
                    rootPutSafe(inv, "method", name);
                    rootPutSafe(inv, "skipped", "has_parameters");
                    invocations.put(inv);
                    continue;
                }
                JSONObject inv = new JSONObject();
                rootPutSafe(inv, "method", name);
                rootPutSafe(inv, "returnType", m.getReturnType().getName());
                rootPutSafe(inv, "static", Modifier.isStatic(m.getModifiers()));
                try {
                    m.setAccessible(true);
                    Object target = null;
                    if (!Modifier.isStatic(m.getModifiers())) {
                        // Try to construct instance only if no-arg public/declared ctor exists; otherwise skip.
                        target = tryNoArgInstance(cls);
                        if (target == null) {
                            rootPutSafe(inv, "skipped", "instance_required_no_safe_ctor");
                            invocations.put(inv);
                            continue;
                        }
                        rootPutSafe(inv, "instance", "created_noarg");
                    }
                    Object ret = m.invoke(target);
                    invoked++;
                    rootPutSafe(inv, "status", "ok");
                    rootPutSafe(inv, "result", String.valueOf(ret));
                    log("VendorStepSourceProbe: " + className + "#" + name + "() => " + ret);
                    Double parsed = parseNumericResult(ret);
                    if (parsed != null && isPlausibleStepValue(parsed)) {
                        rootPutSafe(inv, "plausibleStepValue", true);
                        int score = stepCandidateScore(parsed, "vendor_reflection", name);
                        rootPutSafe(inv, "candidateScore", score);
                        if (score > detectedScore) {
                            detected = parsed;
                            detectedMethod = name;
                            detectedScore = score;
                        }
                    }
                } catch (Throwable t) {
                    rootPutSafe(inv, "status", "error");
                    rootPutSafe(inv, "error", String.valueOf(t));
                    log("VendorStepSourceProbe: " + className + "#" + name + "() failed: " + t);
                }
                invocations.put(inv);
            }
            rootPutSafe(o, "safeReadMethodsInvoked", invoked);
            rootPutSafe(o, "invocations", invocations);
            if (detected != null) {
                rootPutSafe(o, "detectedValue", detected);
                rootPutSafe(o, "detectedMethod", detectedMethod);
            }
        } catch (Throwable t) {
            rootPutSafe(o, "status", "error");
            rootPutSafe(o, "error", String.valueOf(t));
            log("VendorStepSourceProbe: " + className + " probe error: " + t);
        }
        return o;
    }

    private static JSONObject probeHSystemAssistBinder() {
        JSONObject o = new JSONObject();
        rootPutSafe(o, "serviceName", "hsystemassist");
        try {
            Class<?> smClass;
            try {
                smClass = Class.forName("android.os.ServiceManager");
            } catch (Throwable t) {
                rootPutSafe(o, "status", "service_manager_unavailable");
                rootPutSafe(o, "error", String.valueOf(t));
                return o;
            }
            Method getService = null;
            try {
                getService = smClass.getMethod("getService", String.class);
            } catch (Throwable t) {
                rootPutSafe(o, "status", "getservice_unavailable");
                rootPutSafe(o, "error", String.valueOf(t));
                return o;
            }
            Object binderObj;
            try {
                binderObj = getService.invoke(null, "hsystemassist");
            } catch (Throwable t) {
                rootPutSafe(o, "status", "getservice_error");
                rootPutSafe(o, "error", String.valueOf(t));
                return o;
            }
            if (!(binderObj instanceof IBinder)) {
                rootPutSafe(o, "status", binderObj == null ? "not_found" : "unexpected_type");
                rootPutSafe(o, "value", String.valueOf(binderObj));
                log("VendorStepSourceProbe: hsystemassist binder=" + binderObj);
                return o;
            }
            IBinder binder = (IBinder) binderObj;
            rootPutSafe(o, "status", "found");
            rootPutSafe(o, "binderClass", binder.getClass().getName());
            rootPutSafe(o, "isBinderAlive", binder.isBinderAlive());
            try { rootPutSafe(o, "pingBinder", binder.pingBinder()); } catch (Throwable t) { rootPutSafe(o, "pingError", String.valueOf(t)); }

            String descriptor = null;
            try {
                descriptor = binder.getInterfaceDescriptor();
                rootPutSafe(o, "interfaceDescriptor", descriptor);
            } catch (Throwable t) {
                rootPutSafe(o, "interfaceDescriptorError", String.valueOf(t));
            }
            log("VendorStepSourceProbe: hsystemassist binder found class=" + binder.getClass().getName() + " desc=" + descriptor);

            // Try to discover AIDL stub/proxy classes in classpath without loading arbitrary unknown code.
            JSONArray aidlClasses = new JSONArray();
            String[] aidlCandidates = new String[]{
                    "android.os.IHSystemAssist",
                    "android.os.IHSystemAssist$Stub",
                    "com.android.server.os.IHSystemAssist",
                    "com.android.server.os.IHSystemAssist$Stub"
            };
            for (String cn : aidlCandidates) {
                JSONObject ac = new JSONObject();
                rootPutSafe(ac, "className", cn);
                try {
                    Class<?> cls = Class.forName(cn);
                    rootPutSafe(ac, "accessible", true);
                    JSONArray ms = new JSONArray();
                    for (Method m : cls.getDeclaredMethods()) {
                        ms.put(Modifier.toString(m.getModifiers()) + " " + m.getReturnType().getName() + " " + m.getName() + params(m.getParameterTypes()));
                    }
                    rootPutSafe(ac, "methods", ms);
                    log("VendorStepSourceProbe: AIDL class found " + cn + " methods=" + ms.length());
                } catch (Throwable t) {
                    rootPutSafe(ac, "accessible", false);
                    rootPutSafe(ac, "error", String.valueOf(t));
                }
                aidlClasses.put(ac);
            }
            rootPutSafe(o, "aidlClasses", aidlClasses);

            // Safe query patterns: only attempt obvious read-like methods on AIDL stub/proxy if accessible.
            // Do NOT perform raw transact with unknown codes.
            Double detected = null;
            String detectedMethod = null;
            int detectedScore = Integer.MIN_VALUE;
            JSONArray safeQueries = new JSONArray();
            for (String cn : new String[]{"android.os.IHSystemAssist$Stub", "android.os.IHSystemAssist"}) {
                try {
                    Class<?> cls = Class.forName(cn);
                    Object iface = null;
                    if (cn.endsWith("$Stub")) {
                        try {
                            Method asInterface = cls.getMethod("asInterface", IBinder.class);
                            iface = asInterface.invoke(null, binder);
                            rootPutSafe(o, "asInterface", iface != null ? iface.getClass().getName() : "null");
                        } catch (Throwable t) {
                            rootPutSafe(o, "asInterfaceError", String.valueOf(t));
                        }
                    }
                    Object target = iface != null ? iface : null;
                    if (target == null) continue;
                    for (Method m : target.getClass().getMethods()) {
                        if (!isSafeBinderReadMethod(m.getName())) continue;
                        if (m.getParameterTypes().length != 0) continue;
                        JSONObject q = new JSONObject();
                        rootPutSafe(q, "method", m.getName());
                        rootPutSafe(q, "returnType", m.getReturnType().getName());
                        try {
                            Object ret = m.invoke(target);
                            rootPutSafe(q, "status", "ok");
                            rootPutSafe(q, "result", String.valueOf(ret));
                            log("VendorStepSourceProbe: hsystemassist#" + m.getName() + "() => " + ret);
                            Double parsed = parseNumericResult(ret);
                            if (parsed != null && isPlausibleStepValue(parsed)) {
                                rootPutSafe(q, "plausibleStepValue", true);
                                int score = stepCandidateScore(parsed, "hsystemassist", m.getName());
                                rootPutSafe(q, "candidateScore", score);
                                if (score > detectedScore) {
                                    detected = parsed;
                                    detectedMethod = m.getName();
                                    detectedScore = score;
                                }
                            }
                        } catch (Throwable t) {
                            rootPutSafe(q, "status", "error");
                            rootPutSafe(q, "error", String.valueOf(t));
                        }
                        safeQueries.put(q);
                    }
                } catch (Throwable ignored) { }
            }
            rootPutSafe(o, "safeQueries", safeQueries);
            if (detected != null) {
                rootPutSafe(o, "detectedValue", detected);
                rootPutSafe(o, "detectedMethod", detectedMethod);
            }
            // Explicitly report no raw transact attempted
            rootPutSafe(o, "rawTransactAttempted", false);
        } catch (Throwable t) {
            rootPutSafe(o, "status", "error");
            rootPutSafe(o, "error", String.valueOf(t));
            log("VendorStepSourceProbe: hsystemassist probe error: " + t);
        }
        return o;
    }

    private static JSONObject probeStoragePath(String path) {
        JSONObject p = new JSONObject();
        rootPutSafe(p, "path", path);
        try {
            File f = new File(path);
            boolean exists = f.exists();
            rootPutSafe(p, "exists", exists);
            if (!exists) {
                rootPutSafe(p, "status", "missing");
                log("VendorStepSourceProbe: storage missing " + path);
                return p;
            }
            rootPutSafe(p, "isFile", f.isFile());
            rootPutSafe(p, "isDir", f.isDirectory());
            rootPutSafe(p, "canRead", f.canRead());
            rootPutSafe(p, "canWrite", f.canWrite());
            rootPutSafe(p, "length", f.length());
            if (f.canRead() && f.isFile()) {
                String content = readSmall(f, 512);
                rootPutSafe(p, "status", "readable");
                rootPutSafe(p, "preview", content);
                log("VendorStepSourceProbe: storage readable " + path + " => " + trimForLog(content));
            } else {
                rootPutSafe(p, "status", "denied_or_unreadable");
                log("VendorStepSourceProbe: storage denied/unreadable " + path + " exists=" + exists + " canRead=" + f.canRead());
            }
        } catch (SecurityException se) {
            rootPutSafe(p, "status", "denied");
            rootPutSafe(p, "error", String.valueOf(se.getMessage()));
            log("VendorStepSourceProbe: storage denied " + path + ": " + se);
        } catch (Throwable t) {
            rootPutSafe(p, "status", "error");
            rootPutSafe(p, "error", String.valueOf(t));
            log("VendorStepSourceProbe: storage error " + path + ": " + t);
        }
        return p;
    }

    private static boolean isDangerousMethodName(String n) {
        // "set" is dangerous, but allow read-getters like getSetpCount (vendor typo) that start with get/read/query/is.
        boolean setDanger = n.contains("set") && !(n.startsWith("get") || n.startsWith("read") || n.startsWith("query") || n.startsWith("is"));
        return setDanger
                || n.contains("clear") || n.contains("clean") || n.contains("reset")
                || n.contains("open") || n.contains("close") || n.contains("write") || n.contains("update")
                || n.contains("remove") || n.contains("delete") || n.contains("enable") || n.contains("disable")
                || n.contains("start") || n.contains("stop") || n.contains("init") || n.contains("register")
                || n.contains("unregister") || n.contains("destroy");
    }

    private static boolean isSafeReadMethod(String name) {
        if (name == null) return false;
        String n = name.toLowerCase(Locale.US);
        if (isDangerousMethodName(n)) return false;
        // Known safe reads from analysis + conservative getters (incl. vendor typo getSetpCount)
        return n.equals("getgsensorsteps")
                || n.equals("getstepvalue")
                || n.equals("getsteps")
                || n.equals("getstepcount")
                || n.equals("getsetpcount")
                || n.equals("getstep")
                || n.equals("readsteps")
                || n.equals("readstepcount")
                || n.equals("getpedometersteps")
                || n.equals("gettodaysteps")
                || n.equals("getcurrentsteps");
    }

    private static boolean isSafeBinderReadMethod(String name) {
        if (name == null) return false;
        String n = name.toLowerCase(Locale.US);
        if (isDangerousMethodName(n)) return false;
        // Allow step/setp/pedometer read-like methods (vendor typo: getSetpCount)
        boolean looksLikeStepRead = (n.contains("step") || n.contains("setp") || n.contains("pedometer"))
                && (n.startsWith("get") || n.startsWith("read") || n.startsWith("query") || n.startsWith("is"));
        return looksLikeStepRead;
    }

    private static Double parseNumericResult(Object ret) {
        if (ret == null) return null;
        if (ret instanceof Number) {
            double v = ((Number) ret).doubleValue();
            if (Double.isNaN(v) || Double.isInfinite(v)) return null;
            return v;
        }
        String s = String.valueOf(ret).trim();
        if (s.matches("-?\\d+(\\.\\d+)?")) {
            try { return Double.parseDouble(s); } catch (Exception ignored) {}
        }
        return null;
    }

    private static boolean isPlausibleStepValue(double v) {
        return v >= 0 && v <= 2000000d;
    }

    private static Object tryNoArgInstance(Class<?> cls) {
        try {
            Constructor<?> ctor = cls.getDeclaredConstructor();
            ctor.setAccessible(true);
            return ctor.newInstance();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String params(Class<?>[] types) {
        StringBuilder sb = new StringBuilder("(");
        for (int i = 0; i < types.length; i++) {
            if (i > 0) sb.append(", ");
            sb.append(types[i].getName());
        }
        sb.append(")");
        return sb.toString();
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

    private static String trimForLog(String s) {
        if (s == null) return "null";
        String t = s.replace('\n', '\\').replace('\r', '\\');
        if (t.length() > 160) return t.substring(0, 160) + "...";
        return t;
    }

    private static String formatNum(double v) {
        if (Math.abs(v - Math.rint(v)) < 0.000001d) return String.valueOf((long) Math.rint(v));
        return String.valueOf(v);
    }

    private static void log(String msg) {
        try {
            LogStore.getInstance().add(LogStore.CAT_STEPS, msg);
        } catch (Throwable ignored) {}
    }

    private static void rootPutSafe(JSONObject o, String key, Object value) {
        try { o.put(key, value); } catch (Exception ignored) {}
    }
}
