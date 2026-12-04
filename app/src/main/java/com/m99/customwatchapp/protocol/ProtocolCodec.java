package com.m99.customwatchapp.protocol;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.List;
import java.util.UUID;

/** Simple JSON codec/builders for protocol v0 messages. */
public class ProtocolCodec {

    public static String newMsgId() {
        return UUID.randomUUID().toString();
    }

    public static Envelope hello(String device, String model, String fw) throws JSONException {
        JSONObject payload = new JSONObject();
        payload.put("device", device);
        payload.put("model", model);
        payload.put("fw", fw);
        return new Envelope(MessageType.HELLO, newMsgId(), now(), "watch", payload);
    }

    public static Envelope caps(JSONObject capabilitiesPayload) throws JSONException {
        return new Envelope(MessageType.CAPS, newMsgId(), now(), "watch", capabilitiesPayload);
    }

    public static Envelope sample(JSONObject samplePayload) throws JSONException {
        return new Envelope(MessageType.SAMPLE, newMsgId(), now(), "watch", samplePayload);
    }

    public static Envelope sampleBatch(long fromId, long toId, int count, boolean hasMore, JSONArray samples) throws JSONException {
        JSONObject payload = new JSONObject();
        payload.put("from_id", fromId);
        payload.put("to_id", toId);
        payload.put("count", count);
        payload.put("has_more", hasMore);
        payload.put("samples", samples);
        return new Envelope(MessageType.SAMPLE_BATCH, newMsgId(), now(), "watch", payload);
    }

    public static Envelope cmdAck(String forMsgId, boolean ok, JSONObject extra) throws JSONException {
        JSONObject payload = new JSONObject();
        payload.put("for", forMsgId);
        payload.put("ok", ok);
        if (extra != null) {
            JSONArray names = extra.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    String k = names.getString(i);
                    payload.put(k, extra.get(k));
                }
            }
        }
        return new Envelope(MessageType.CMD_ACK, newMsgId(), now(), "watch", payload);
    }

    public static Envelope error(String forMsgId, String code, String message) throws JSONException {
        JSONObject payload = new JSONObject();
        if (forMsgId != null) payload.put("for", forMsgId);
        payload.put("code", code);
        payload.put("message", message);
        return new Envelope(MessageType.ERROR, newMsgId(), now(), "watch", payload);
    }

    public static Envelope pong(String forMsgId) throws JSONException {
        JSONObject payload = new JSONObject();
        if (forMsgId != null) payload.put("for", forMsgId);
        return new Envelope(MessageType.PONG, newMsgId(), now(), "watch", payload);
    }

    public static String encode(Envelope envelope) throws JSONException {
        return envelope.toJson().toString();
    }

    public static Envelope decode(String line) throws JSONException {
        return Envelope.fromJsonString(line);
    }

    // --- v1+ extension builders (watch -> phone) ---

    public static Envelope musicCmd(String action, JSONObject extra) throws JSONException {
        JSONObject payload = new JSONObject();
        payload.put("action", action);
        if (extra != null) {
            JSONArray names = extra.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    String k = names.getString(i);
                    payload.put(k, extra.get(k));
                }
            }
        }
        return new Envelope(MessageType.MUSIC_CMD, newMsgId(), now(), "watch", payload);
    }

    public static Envelope deviceFound(boolean found) throws JSONException {
        JSONObject payload = new JSONObject();
        payload.put("found", found);
        return new Envelope(MessageType.DEVICE_FOUND, newMsgId(), now(), "watch", payload);
    }

    public static Envelope notificationDismiss(int id, String action) throws JSONException {
        JSONObject payload = new JSONObject();
        payload.put("id", id);
        if (action != null) payload.put("action", action);
        return new Envelope(MessageType.NOTIFICATION_DISMISS, newMsgId(), now(), "watch", payload);
    }

    /** Watch-side alarm sync message (no fake alarms). */
    public static Envelope alarmSync(JSONArray alarms) throws JSONException {
        JSONObject payload = new JSONObject();
        payload.put("alarms", alarms != null ? alarms : new JSONArray());
        return new Envelope(MessageType.ALARM_SYNC, newMsgId(), now(), "watch", payload);
    }

    /** Scaffold: watch-side calendar/reminder sync response (no fake data). */
    public static Envelope calendarSync(JSONArray events) throws JSONException {
        JSONObject payload = new JSONObject();
        payload.put("events", events != null ? events : new JSONArray());
        return new Envelope(MessageType.CALENDAR_SYNC, newMsgId(), now(), "watch", payload);
    }

    public static Envelope reminderSync(JSONArray reminders) throws JSONException {
        JSONObject payload = new JSONObject();
        payload.put("reminders", reminders != null ? reminders : new JSONArray());
        return new Envelope(MessageType.REMINDER_SYNC, newMsgId(), now(), "watch", payload);
    }

    public static long now() {
        return System.currentTimeMillis();
    }
}
