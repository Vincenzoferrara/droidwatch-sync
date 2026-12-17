package com.m99.customwatchapp.banglejs;

import android.util.Log;

import com.m99.customwatchapp.protocol.ProtocolHandler;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Bangle.js / Gadgetbridge-BangleJS protocol compatibility layer.
 *
 * Gadgetbridge (BangleJSDeviceSupport) speaks a line-based protocol over Nordic UART:
 *  - phone -> watch: "\x10GB(<json>)\n" commands and raw commands like "setTime(...)" / "g.dump()"
 *  - watch -> phone: JSON lines {"t":"..."} (and occasionally other lines)
 *
 * This class parses incoming GB/Bangle commands and emits Bangle-style JSON responses/events.
 * It is intentionally pragmatic: it maps supported features and reports unsupported ones honestly.
 */
public class BangleJsCompat {
    private static final String TAG = "GBW/BangleJS";

    public interface Listener {
        void onBangleNotify(JSONObject bangleMsg) throws Exception;
        void onBangleNotifyRemove(JSONObject bangleMsg) throws Exception;
        void onBangleMusicInfo(JSONObject bangleMsg) throws Exception;
        void onBangleMusicState(JSONObject bangleMsg) throws Exception;
        void onBangleCall(JSONObject bangleMsg) throws Exception;
        void onBangleFind(boolean start) throws Exception;
        void onBangleVibrate(int durationMs) throws Exception;
        void onBangleAlarmSync(JSONArray alarms) throws Exception;
        void onBangleCalendarAdd(JSONObject bangleMsg) throws Exception;
        void onBangleCalendarRemove(JSONObject bangleMsg) throws Exception;
        void onBangleWeather(JSONObject bangleMsg) throws Exception;
        void onBangleSetTime(long epochSeconds, float tzHours) throws Exception;
        void onBangleIsGpsActive() throws Exception;
        void onBangleGps(JSONObject bangleMsg) throws Exception;
        void onBangleActFetch(JSONObject bangleMsg) throws Exception;
        void onBangleListRecs(JSONObject bangleMsg) throws Exception;
        void onBangleFetchRec(JSONObject bangleMsg) throws Exception;
        void onBangleActRealtimeConfig(JSONObject bangleMsg) throws Exception;
        void onBangleAccelSender(JSONObject bangleMsg) throws Exception;
        void onBangleHttp(JSONObject bangleMsg) throws Exception;
        void onBangleCannedMessages(JSONArray messages) throws Exception;
        void onBangleLoyaltyCards(JSONArray cards) throws Exception;
        void onBangleContacts(JSONArray contacts) throws Exception;
        void onBangleNav(JSONObject bangleMsg) throws Exception;
        void onBangleIsNavigationActive() throws Exception;
        void onBangleAudio(double volume) throws Exception;
        void onBangleCallAudioRequest(String source) throws Exception;
        void onBangleClipboard(String text) throws Exception;
        void onBangleRawCommand(String command) throws Exception;
        void onBangleLog(String msg);
    }

    private final Sender sender;
    private final Listener listener;

    public interface Sender {
        boolean sendRaw(String data);
    }

    public BangleJsCompat(Sender sender, Listener listener) {
        this.sender = sender;
        this.listener = listener;
    }

    /** Returns true if this line should be handled as Bangle.js/Gadgetbridge-Bangle protocol. */
    public static boolean looksLikeBangleLine(String line) {
        if (line == null) return false;
        String s = stripControlPrefix(line).trim();
        if (s.isEmpty()) return false;
        if (s.startsWith("GB(")) return true;
        if (s.startsWith("setTime(")) return true;
        if (s.startsWith("E.setTimeZone(")) return true;
        if (s.equals("g.dump()") || s.startsWith("g.dump(")) return true;
        // Bangle JSON command from watch side is not expected inbound, but accept defensively.
        if (s.startsWith("{") && s.contains("\"t\"") && !s.contains("\"msg_id\"") && !s.contains("\"type\"")) return true;
        // Some GB commands may come as plain JSON with t
        if (s.startsWith("{") && s.contains("\"t\"")) {
            // If it also looks like our envelope (has v/type/msg_id/src/payload), it's NOT bangle
            boolean envelope = s.contains("\"type\"") && s.contains("\"msg_id\"") && s.contains("\"payload\"");
            return !envelope;
        }
        return false;
    }

    public void handleLine(String rawLine) {
        String line = stripControlPrefix(rawLine).trim();
        if (line.isEmpty()) return;
        log("Bangle RX: " + line);
        try {
            if (line.startsWith("GB(")) {
                handleGbWrapper(line);
                return;
            }
            if (line.startsWith("setTime(") || line.contains("setTime(")) {
                handleSetTimeCommand(line);
                return;
            }
            if (line.startsWith("g.dump()")) {
                handleScreenshotRequest();
                return;
            }
            if (line.startsWith("{")) {
                handleJsonObject(new JSONObject(normalizeJsonEscapes(line)));
                return;
            }
            // Unknown raw command - log but do not crash
            if (listener != null) listener.onBangleRawCommand(line);
        } catch (Exception e) {
            Log.w(TAG, "Bangle handler error for line: " + line, e);
            log("Bangle handler error: " + e.getMessage());
            sendError("handler", "bad_command", safeMsg(e));
        }
    }

    private void handleGbWrapper(String line) throws Exception {
        // Format: GB({...})  or GB({...});
        int open = line.indexOf("GB(");
        if (open < 0) throw new IllegalArgumentException("Missing GB(");
        String inner = line.substring(open + 3);
        // strip trailing ) ; whitespace
        inner = trimTrailingWrapper(inner);
        JSONObject json = new JSONObject(normalizeJsonEscapes(inner));
        handleJsonObject(json);
    }

    private static String trimTrailingWrapper(String s) {
        String t = s.trim();
        // remove trailing semicolons
        while (t.endsWith(";")) t = t.substring(0, t.length() - 1).trim();
        // remove matching trailing ')'
        if (t.endsWith(")")) t = t.substring(0, t.length() - 1).trim();
        return t;
    }

        /**
     * Normalize non-standard JSON escapes from some GB/Bangle payloads.
     * GB may encode UTF-8 bytes as backslash-x NN (invalid JSON). We decode consecutive byte escapes as UTF-8
     * so emoji/CJK survive as real Unicode (not mojibake). Invalid sequences fall back to backslash-u00NN.
     */
    private static String normalizeJsonEscapes(String s) {
        if (s == null || s.indexOf('\\') < 0) return s;
        StringBuilder out = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 3 < s.length()) {
                char e = s.charAt(i + 1);
                if ((e == 'x' || e == 'X') && isHex(s.charAt(i + 2)) && isHex(s.charAt(i + 3))) {
                    // Collect consecutive \xNN bytes (GB encodes UTF-8 bytes this way).
                    java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream(8);
                    int j = i;
                    while (j + 3 < s.length() && s.charAt(j) == '\\'
                            && (s.charAt(j + 1) == 'x' || s.charAt(j + 1) == 'X')
                            && isHex(s.charAt(j + 2)) && isHex(s.charAt(j + 3))) {
                        int b = (Character.digit(s.charAt(j + 2), 16) << 4)
                                | Character.digit(s.charAt(j + 3), 16);
                        baos.write(b);
                        j += 4;
                    }
                    byte[] bytes = baos.toByteArray();
                    String decoded = decodeUtf8OrNull(bytes);
                    if (decoded != null) {
                        appendJsonSafe(out, decoded);
                        i = j - 1;
                        continue;
                    }
                    // Fallback: preserve previous behavior for the first byte only.
                    out.append("\\u00").append(s.charAt(i + 2)).append(s.charAt(i + 3));
                    i += 3;
                    continue;
                }
            }
            out.append(c);
        }
        return out.toString();
    }

    private static String decodeUtf8OrNull(byte[] bytes) {
        if (bytes == null || bytes.length == 0) return null;
        try {
            java.nio.charset.CharsetDecoder dec = java.nio.charset.StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT);
            return dec.decode(java.nio.ByteBuffer.wrap(bytes)).toString();
        } catch (Exception ignored) {
            return null;
        }
    }

    private static void appendJsonSafe(StringBuilder out, String decoded) {
        for (int k = 0; k < decoded.length(); k++) {
            char ch = decoded.charAt(k);
            if (ch == '"' || ch == '\\') {
                out.append('\\').append(ch);
            } else if (ch < 0x20) {
                out.append(String.format(java.util.Locale.US, "\\u%04x", (int) ch));
            } else {
                out.append(ch);
            }
        }
    }

    private static boolean isHex(char c) {
        return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
    }

    private void handleJsonObject(JSONObject json) throws Exception {
        String t = json.optString("t", "");
        if (t.isEmpty()) {
            log("Bangle JSON missing t");
            return;
        }
        switch (t) {
            case "notify":
                if (listener != null) listener.onBangleNotify(json);
                break;
            case "notify-":
                if (listener != null) listener.onBangleNotifyRemove(json);
                break;
            case "musicinfo":
                if (listener != null) listener.onBangleMusicInfo(json);
                break;
            case "musicstate":
                if (listener != null) listener.onBangleMusicState(json);
                break;
            case "call":
                if (listener != null) listener.onBangleCall(json);
                break;
            case "callaudio":
                if (listener != null) listener.onBangleCallAudioRequest(json.optString("source", "watch"));
                break;
            case "find":
                boolean start = json.optBoolean("n", false);
                if (listener != null) listener.onBangleFind(start);
                sendAck("find");
                break;
            case "vibrate":
                int n = json.optInt("n", 0);
                if (listener != null) listener.onBangleVibrate(n);
                sendAck("vibrate");
                break;
            case "alarm":
                if (listener != null) listener.onBangleAlarmSync(json.optJSONArray("d"));
                break;
            case "calendar":
                if (listener != null) listener.onBangleCalendarAdd(json);
                break;
            case "calendar-":
                if (listener != null) listener.onBangleCalendarRemove(json);
                break;
            case "weather":
                if (listener != null) listener.onBangleWeather(json);
                break;
            case "is_gps_active":
                if (listener != null) listener.onBangleIsGpsActive();
                break;
            case "gps":
                if (listener != null) listener.onBangleGps(json);
                break;
            case "actfetch":
                if (listener != null) listener.onBangleActFetch(json);
                break;
            case "listRecs":
                if (listener != null) listener.onBangleListRecs(json);
                break;
            case "fetchRec":
                if (listener != null) listener.onBangleFetchRec(json);
                break;
            case "act":
                if (listener != null) listener.onBangleActRealtimeConfig(json);
                break;
            case "accelsender":
                if (listener != null) listener.onBangleAccelSender(json);
                break;
            case "http":
                // Direction matters:
                // - GB->watch: HTTP response {t:"http", id, resp|err}
                // - watch->GB: HTTP request {t:"http", url, ...} (NOT supported/proxied by this app)
                boolean isResponse = json.has("resp") || json.has("err") || (!json.has("url") && json.has("id"));
                if (isResponse) {
                    if (listener != null) listener.onBangleHttp(json);
                } else {
                    // No arbitrary HTTP proxy on watch (no policy/UI/allowlist). Reply explicitly.
                    sendHttpError(json.optString("id", null), "HTTP proxy not supported on Android watch");
                    if (listener != null) listener.onBangleHttp(json);
                }
                break;
            case "canned_responses_sync":
                if (listener != null) listener.onBangleCannedMessages(json.optJSONArray("d"));
                break;
            case "nav":
                if (listener != null) listener.onBangleNav(json);
                break;
            case "is_navigation_active":
                // Honest: this app has no navigation-active state from a nav engine.
                sendNavigationActive(false);
                if (listener != null) listener.onBangleIsNavigationActive();
                break;
            case "cards":
                // Gadgetbridge sends the whole supported card set at once (Catima/FossWallet).
                JSONArray cards = json.optJSONArray("d");
                log("cards received count=" + (cards != null ? cards.length() : 0));
                if (listener != null) listener.onBangleLoyaltyCards(cards);
                break;

            case "contacts":
                // {"t":"contacts","d":[{"name":"...","number":"..."}, ...]}
                JSONArray contacts = json.optJSONArray("d");
                log("contacts received count=" + (contacts != null ? contacts.length() : 0));
                if (listener != null) listener.onBangleContacts(contacts);
                break;

            case "contacts-":
                log("contacts clear received");
                if (listener != null) listener.onBangleContacts(new JSONArray());
                break;
            case "audio":
                double vol = json.optDouble("v", -1);
                log("audio volume received: " + vol);
                if (listener != null) listener.onBangleAudio(vol);
                break;
            case "clipboard":
                log("clipboard text received len=" + json.optString("text", "").length());
                if (listener != null) listener.onBangleClipboard(json.optString("text", ""));
                break;
            case "error":
                log("GB error message: " + json.optString("err", json.toString()));
                break;
            default:
                log("Unhandled Bangle command t=" + t);
                break;
        }
    }

    private void handleSetTimeCommand(String line) throws Exception {
        // Example: setTime(1710000000);E.setTimeZone(2);(s=>...)(...)
        Long epoch = extractSetTimeEpoch(line);
        Float tz = extractTimeZone(line);
        if (epoch == null) {
            log("setTime command without parseable epoch: " + line);
            return;
        }
        if (listener != null) listener.onBangleSetTime(epoch, tz != null ? tz : 0f);
        sendInfo("Time sync received");
    }

    private void handleScreenshotRequest() {
        // g.dump() is Espruino-specific; not supported on Android watch.
        log("g.dump() screenshot requested (not supported)");
        sendError("screenshot", "unsupported", "Screenshot/g.dump() not supported on Android watch");
    }

    public static Long extractSetTimeEpoch(String line) {
        if (line == null) return null;
        int idx = line.indexOf("setTime(");
        if (idx < 0) return null;
        int start = idx + "setTime(".length();
        int end = line.indexOf(')', start);
        if (end < 0) return null;
        String num = line.substring(start, end).trim();
        try {
            // may be float
            double d = Double.parseDouble(num);
            return (long) d;
        } catch (Exception e) {
            return null;
        }
    }

    public static Float extractTimeZone(String line) {
        if (line == null) return null;
        int idx = line.indexOf("setTimeZone(");
        if (idx < 0) return null;
        int start = idx + "setTimeZone(".length();
        int end = line.indexOf(')', start);
        if (end < 0) return null;
        String num = line.substring(start, end).trim();
        try {
            return Float.parseFloat(num);
        } catch (Exception e) {
            return null;
        }
    }

    private static String stripControlPrefix(String line) {
        if (line == null) return "";
        int i = 0;
        while (i < line.length()) {
            char c = line.charAt(i);
            // strip common control chars used by Bangle protocol (DLE 0x10, XON/XOFF etc.)
            if (c == 0x10 || c == 0x11 || c == 0x13 || c == '\r') {
                i++;
                continue;
            }
            break;
        }
        return line.substring(i);
    }

    // --------------------- Outgoing Bangle JSON messages ---------------------

    public boolean sendJson(JSONObject obj) {
        if (obj == null) return false;
        // Gadgetbridge's Bangle.js line splitter expects CRLF; plain LF triggers an
        // off-by-one that drops the final JSON char (see Tilda-Gadgetbridge note).
        return sender.sendRaw(obj.toString() + "\r\n");
    }

    public void sendVer(String fw, String hw) {
        try {
            JSONObject o = new JSONObject();
            o.put("t", "ver");
            o.put("fw", fw);
            o.put("hw", hw);
            sendJson(o);
        } catch (JSONException e) {
            Log.w(TAG, "sendVer failed", e);
        }
    }

    public void sendStatus(int batteryPercent, boolean charging) {
        try {
            JSONObject o = new JSONObject();
            o.put("t", "status");
            o.put("bat", Math.max(0, Math.min(100, batteryPercent)));
            o.put("chg", charging ? 1 : 0);
            sendJson(o);
        } catch (JSONException e) {
            Log.w(TAG, "sendStatus failed", e);
        }
    }

    public void sendNotifyControl(String event, int id) {
        try {
            JSONObject o = new JSONObject();
            o.put("t", "notify");
            o.put("n", event);
            o.put("id", id);
            sendJson(o);
        } catch (JSONException e) {
            Log.w(TAG, "sendNotifyControl failed", e);
        }
    }

    public boolean sendMusic(String action) {
        try {
            JSONObject o = new JSONObject();
            o.put("t", "music");
            o.put("n", action);
            return sendJson(o);
        } catch (JSONException e) {
            Log.w(TAG, "sendMusic failed", e);
            return false;
        }
    }

    public void sendCall(String action) {
        try {
            JSONObject o = new JSONObject();
            o.put("t", "call");
            o.put("n", action);
            sendJson(o);
        } catch (JSONException e) {
            Log.w(TAG, "sendCall failed", e);
        }
    }

    /**
     * Ask the phone to route the active call audio to the given source.
     * Real routing is controlled by the phone (call is on phone SIM). This is a best-effort hint.
     * source: "phone" | "speaker" | "bluetooth" | "watch"
     */
    public boolean sendCallAudio(String source) {
        String normalized = source == null ? "" : source.trim().toLowerCase(java.util.Locale.US);
        if (normalized.isEmpty()) normalized = "phone";
        try {
            JSONObject o = new JSONObject();
            o.put("t", "call");
            o.put("n", "audio");
            o.put("source", normalized);
            return sendJson(o);
        } catch (JSONException e) {
            Log.w(TAG, "sendCallAudio failed", e);
            return false;
        }
    }

    /**
     * Ask the phone (via Gadgetbridge) to start a call to the given number.
     * Sends {"t":"call","n":"start","number":"..."}.
     */
    public boolean sendCallStart(String number) {
        String normalized = number == null ? "" : number.trim();
        if (normalized.isEmpty()) {
            Log.w(TAG, "sendCallStart ignored: empty number");
            return false;
        }
        try {
            JSONObject o = new JSONObject();
            o.put("t", "call");
            o.put("n", "start");
            o.put("number", normalized);
            return sendJson(o);
        } catch (JSONException e) {
            Log.w(TAG, "sendCallStart failed", e);
            return false;
        }
    }

    public void sendFindPhone(boolean start) {
        try {
            JSONObject o = new JSONObject();
            o.put("t", "findPhone");
            o.put("n", start);
            sendJson(o);
        } catch (JSONException e) {
            Log.w(TAG, "sendFindPhone failed", e);
        }
    }

    public void sendGpsPower(boolean on) {
        try {
            JSONObject o = new JSONObject();
            o.put("t", "gps_power");
            o.put("status", on);
            sendJson(o);
        } catch (JSONException e) {
            Log.w(TAG, "sendGpsPower failed", e);
        }
    }

    public void sendNavigationActive(boolean active) {
        try {
            JSONObject o = new JSONObject();
            o.put("t", "navigation");
            o.put("active", active);
            sendJson(o);
        } catch (JSONException e) {
            Log.w(TAG, "sendNavigationActive failed", e);
        }
    }

    public void sendHttpError(String id, String err) {
        try {
            JSONObject o = new JSONObject();
            o.put("t", "http");
            if (id != null) o.put("id", id);
            o.put("err", err);
            sendJson(o);
        } catch (JSONException e) {
            Log.w(TAG, "sendHttpError failed", e);
        }
    }

    public void sendInfo(String msg) {
        try {
            JSONObject o = new JSONObject();
            o.put("t", "info");
            o.put("msg", msg);
            sendJson(o);
        } catch (JSONException e) {
            Log.w(TAG, "sendInfo failed", e);
        }
    }

    public void sendError(String tag, String code, String msg) {
        try {
            JSONObject o = new JSONObject();
            o.put("t", "error");
            o.put("msg", (tag != null ? (tag + ": ") : "") + (code != null ? (code + " ") : "") + (msg != null ? msg : ""));
            sendJson(o);
        } catch (JSONException e) {
            Log.w(TAG, "sendError failed", e);
        }
    }

    public void sendAck(String what) {
        // No standard Bangle ack; use info for debug visibility.
        log("Handled Bangle command: " + what);
    }

    public void sendActivityRealtime(int hrm, int steps, int movement) {
        sendActivity(hrm, steps, movement, true);
    }

    /** Send a stored activity sample with an explicit timestamp (history/actfetch export). */
    public boolean sendActivityAt(int hrm, int steps, int movement, long tsMillis) {
        try {
            JSONObject o = new JSONObject();
            o.put("t", "act");
            o.put("hrm", hrm);
            o.put("stp", steps);
            o.put("mov", movement);
            o.put("rt", 0);
            o.put("ts", tsMillis);
            return sendJson(o);
        } catch (JSONException e) {
            Log.w(TAG, "sendActivityAt failed", e);
            return false;
        }
    }

    /** Send Bangle.js activity sample. rt=true for realtime-only (GB does not store), rt=false for stored/history sample. */
    public void sendActivity(int hrm, int steps, int movement, boolean realtime) {
        try {
            JSONObject o = new JSONObject();
            o.put("t", "act");
            o.put("hrm", hrm);
            o.put("stp", steps);
            o.put("mov", movement);
            o.put("rt", realtime ? 1 : 0);
            // Include timestamp for stored samples so GB can place them correctly.
            if (!realtime) {
                o.put("ts", System.currentTimeMillis());
            }
            sendJson(o);
        } catch (JSONException e) {
            Log.w(TAG, "sendActivity failed", e);
        }
    }

    private void log(String msg) {
        Log.i(TAG, msg);
        if (listener != null) listener.onBangleLog(msg);
    }

    private static String safeMsg(Exception e) {
        if (e == null) return "error";
        String m = e.getMessage();
        return m != null ? m : e.getClass().getSimpleName();
    }
}
