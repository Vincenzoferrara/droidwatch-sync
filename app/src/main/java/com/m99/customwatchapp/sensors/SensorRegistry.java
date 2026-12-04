package com.m99.customwatchapp.sensors;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Aggregates collectors and produces capability reports. */
public class SensorRegistry {
    private final List<SensorCollector> collectors = new ArrayList<>();

    public void register(SensorCollector collector) {
        if (collector != null) collectors.add(collector);
    }

    public List<SensorCollector> getCollectors() {
        return collectors;
    }

    public List<SensorCapability> getAllCapabilities() {
        Map<String, SensorCapability> merged = new LinkedHashMap<>();
        for (SensorCollector collector : collectors) {
            for (SensorCapability cap : collector.getCapabilities()) {
                SensorCapability existing = merged.get(cap.sensor);
                if (existing == null) {
                    merged.put(cap.sensor, cap);
                } else if (!existing.supported && cap.supported) {
                    merged.put(cap.sensor, cap);
                } else if (existing.supported && cap.supported && shouldPrefer(cap, existing)) {
                    merged.put(cap.sensor, cap);
                }
            }
        }
        return new ArrayList<>(merged.values());
    }

    private static boolean shouldPrefer(SensorCapability candidate, SensorCapability existing) {
        if (candidate == null || existing == null) return false;
        // For steps, prefer real direct sources over broadcast fallback.
        if ("steps".equals(candidate.sensor)) {
            return stepSourcePriority(candidate.source) > stepSourcePriority(existing.source);
        }
        return false;
    }

    private static int stepSourcePriority(String source) {
        if (source == null) return 0;
        if ("hsystemassist_binder".equals(source)) return 300;
        if ("sensor_manager".equals(source)) return 200;
        if ("vendor_broadcast".equals(source)) return 100;
        if ("vendor_reflection".equals(source)) return 50;
        if ("raw_sysfs_probe".equals(source)) return 40;
        return 10;
    }

    public JSONObject buildCapsPayload(String device, String model, String fw) throws JSONException {
        JSONObject payload = new JSONObject();
        payload.put("device", device);
        payload.put("model", model);
        payload.put("fw", fw);
        JSONObject caps = new JSONObject();
        for (SensorCapability cap : getAllCapabilities()) {
            caps.put(cap.sensor, cap.toJson());
        }
        payload.put("capabilities", caps);
        return payload;
    }

    public void startAll() {
        for (SensorCollector c : collectors) c.start();
    }

    public void stopAll() {
        for (SensorCollector c : collectors) c.stop();
    }
}
