package com.m99.customwatchapp.sensors;

import org.json.JSONException;
import org.json.JSONObject;

/** Normalized sample payload before persistence/transport. */
public class SensorReading {
    public String sensor;
    public long ts;
    public Double valueNum;
    public String valueText;
    public String unit;
    public String accuracy = "unknown";
    public Double confidence;
    public String source = "sensor_manager";
    public String quality = "ok";
    public JSONObject raw;

    /** Optional session fields (e.g. activity sessions). */
    public Long startTs;
    public Long endTs;
    public Long durationMs;
    /** start | end | ongoing (optional). */
    public String state;

    public JSONObject toPayloadJson() throws JSONException {
        JSONObject obj = new JSONObject();
        obj.put("sensor", sensor);
        obj.put("ts", ts);
        if (valueNum != null) obj.put("value", valueNum);
        else if (valueText != null) obj.put("value", valueText);
        if (unit != null) obj.put("unit", unit);
        if (accuracy != null) obj.put("accuracy", accuracy);
        if (confidence != null) obj.put("confidence", confidence);
        if (source != null) obj.put("source", source);
        if (quality != null) obj.put("quality", quality);
        if (raw != null) obj.put("raw", raw);
        if (startTs != null) obj.put("start_ts", startTs.longValue());
        if (endTs != null) obj.put("end_ts", endTs.longValue());
        if (durationMs != null) obj.put("duration_ms", durationMs.longValue());
        if (state != null) obj.put("state", state);
        return obj;
    }
}
