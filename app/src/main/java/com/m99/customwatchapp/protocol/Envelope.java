package com.m99.customwatchapp.protocol;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * Common protocol v0 envelope.
 * {
 *   "v":0, "type":"...", "msg_id":"...", "ts":..., "src":"watch|phone", "payload":{...}
 * }
 */
public class Envelope {
    public static final int VERSION = 1; // v1 adds capability-gated extensions; v0 peers still accepted on receive

    public int v = VERSION;
    public String type;
    public String msgId;
    public long ts;
    public String src;
    public JSONObject payload;

    public Envelope() {
        this.payload = new JSONObject();
    }

    public Envelope(String type, String msgId, long ts, String src, JSONObject payload) {
        this.v = VERSION;
        this.type = type;
        this.msgId = msgId;
        this.ts = ts;
        this.src = src;
        this.payload = payload != null ? payload : new JSONObject();
    }

    public JSONObject toJson() throws JSONException {
        JSONObject obj = new JSONObject();
        obj.put("v", v);
        obj.put("type", type);
        obj.put("msg_id", msgId);
        obj.put("ts", ts);
        obj.put("src", src);
        obj.put("payload", payload != null ? payload : new JSONObject());
        return obj;
    }

    public static Envelope fromJson(JSONObject obj) throws JSONException {
        Envelope e = new Envelope();
        e.v = obj.optInt("v", VERSION);
        e.type = obj.optString("type", null);
        e.msgId = obj.optString("msg_id", null);
        e.ts = obj.optLong("ts", 0L);
        e.src = obj.optString("src", null);
        e.payload = obj.optJSONObject("payload");
        if (e.payload == null) e.payload = new JSONObject();
        return e;
    }

    public static Envelope fromJsonString(String line) throws JSONException {
        return fromJson(new JSONObject(line));
    }
}
