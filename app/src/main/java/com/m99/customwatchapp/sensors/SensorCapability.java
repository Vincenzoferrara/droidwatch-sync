package com.m99.customwatchapp.sensors;

import org.json.JSONException;
import org.json.JSONObject;

/** Capability descriptor for a sensor. No sensor is mandatory. */
public class SensorCapability {
    public final String sensor;
    public final boolean supported;
    public final boolean realtime;
    public final boolean history;
    public final boolean derived;
    public final String source;

    public SensorCapability(String sensor, boolean supported, boolean realtime, boolean history, boolean derived, String source) {
        this.sensor = sensor;
        this.supported = supported;
        this.realtime = realtime;
        this.history = history;
        this.derived = derived;
        this.source = source;
    }

    public static SensorCapability unsupported(String sensor) {
        return new SensorCapability(sensor, false, false, false, false, "none");
    }

    public JSONObject toJson() throws JSONException {
        JSONObject obj = new JSONObject();
        obj.put("supported", supported);
        if (supported) {
            obj.put("realtime", realtime);
            obj.put("history", history);
            obj.put("derived", derived);
            obj.put("source", source);
        }
        return obj;
    }
}
