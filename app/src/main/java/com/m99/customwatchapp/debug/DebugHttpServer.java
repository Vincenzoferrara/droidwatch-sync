package com.m99.customwatchapp.debug;

import com.m99.customwatchapp.BuildConfig;
import com.m99.customwatchapp.db.SampleEntity;
import com.m99.customwatchapp.db.WatchDatabase;
import com.m99.customwatchapp.sensors.RawStepProbe;
import com.m99.customwatchapp.sensors.SensorCapability;
import com.m99.customwatchapp.sensors.VendorStepSourceProbe;
import com.m99.customwatchapp.sync.WatchForegroundService;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import fi.iki.elonen.NanoHTTPD;
import java.nio.charset.StandardCharsets;
import java.io.ByteArrayInputStream;

/**
 * Tiny debug HTTP server. Enable from UI; read from PC via:
 *   curl http://<watch-ip>:8765/logs?tail=200
 */
public class DebugHttpServer extends NanoHTTPD {
    public static final int DEFAULT_PORT = 8765;

    private final WatchForegroundService service;
    private final ExecutorService queryExec = Executors.newSingleThreadExecutor();

    public DebugHttpServer(WatchForegroundService service, int port) {
        super(port);
        this.service = service;
    }

    @Override
    public void stop() {
        super.stop();
        queryExec.shutdownNow();
    }

    @Override
    public Response serve(IHTTPSession session) {
        try {
            String uri = session.getUri();
            Map<String, String> params = session.getParms();
            if ("/".equals(uri) || "/status".equals(uri)) return status();
            if ("/logs".equals(uri)) return withTimeout(() -> logs(params), 3);
            if ("/clear".equals(uri)) {
                LogStore.getInstance().clear();
                return text("ok\n");
            }
            if ("/caps".equals(uri)) return caps();
            if ("/samples".equals(uri)) return withTimeout(() -> samples(params), 4);
            if ("/sensors".equals(uri)) return sensors();
            if ("/debug/steps_probe".equals(uri) || "/steps_probe".equals(uri)) return stepsProbe(params);
            if ("/debug/step_sources_probe".equals(uri) || "/step_sources_probe".equals(uri)) return stepSourcesProbe(params);
            if ("/extensions".equals(uri) || "/debug/extensions".equals(uri)) return extensions();
            if ("/debug/actfetch_test".equals(uri)) return actFetchTest(params);
            if ("/debug/send_music_cmd".equals(uri)) return sendMusicCmd(params);
            if ("/debug/media_button_test".equals(uri) || "/media_button_test".equals(uri)) return mediaButtonTest(params);
            if ("/debug/send_notification_dismiss".equals(uri)) return sendNotificationDismiss(params);
            return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain; charset=utf-8", "not found\n");
        } catch (Exception e) {
            return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain; charset=utf-8",
                    "error: " + e + "\n");
        }
    }

    private Response withTimeout(Callable<Response> task, int seconds) {
        try {
            Future<Response> f = queryExec.submit(task);
            return f.get(seconds, TimeUnit.SECONDS);
        } catch (Exception e) {
            return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain; charset=utf-8",
                    "timeout/error: " + e + "\n");
        }
    }

    private Response status() throws Exception {
        JSONObject o = new JSONObject();
        o.put("app", "gadgetbridge-watch");
        o.put("fw", BuildConfig.VERSION_NAME);
        o.put("versionCode", BuildConfig.VERSION_CODE);
        o.put("serviceRunning", service != null);
        o.put("lastLog", service != null ? service.getLastLog() : null);
        o.put("logLines", LogStore.getInstance().size());
        if (service != null) {
            JSONArray caps = new JSONArray();
            for (SensorCapability c : service.getCapabilities()) {
                JSONObject jc = new JSONObject();
                jc.put("sensor", c.sensor);
                jc.put("supported", c.supported);
                jc.put("realtime", c.realtime);
                jc.put("history", c.history);
                jc.put("derived", c.derived);
                jc.put("source", c.source);
                caps.put(jc);
            }
            o.put("capabilities", caps);
            o.put("bleStarted", service.isBleStarted());
            o.put("httpPort", DEFAULT_PORT);
            o.put("hrIntervalSec", service.getHrIntervalSec());
            o.put("hrSamplingMode", "timer_window");
            o.put("hrSampleWindowMs", 15000);
            RawStepProbe.ProbeResult pr = service.getLastStepsProbeResult();
            if (pr != null) {
                JSONObject p = new JSONObject();
                p.put("summary", pr.summary);
                p.put("detectedValue", pr.detectedValue);
                p.put("detectedSource", pr.detectedSource);
                p.put("detectedPath", pr.detectedPath);
                p.put("result", pr.json);
                o.put("stepsProbe", p);
            } else {
                o.put("stepsProbe", JSONObject.NULL);
            }
            VendorStepSourceProbe.ProbeResult sr = service.getLastStepSourcesProbeResult();
            if (sr != null) {
                JSONObject p = new JSONObject();
                p.put("summary", sr.summary);
                p.put("detectedValue", sr.detectedValue);
                p.put("detectedSource", sr.detectedSource);
                p.put("detectedDetail", sr.detectedDetail);
                p.put("result", sr.json);
                o.put("stepSourcesProbe", p);
            } else {
                o.put("stepSourcesProbe", JSONObject.NULL);
            }
            try {
                java.util.Map<String, String> dbg = service.getDebugSensorLastValues();
                JSONObject dbgObj = new JSONObject();
                if (dbg != null) {
                    for (java.util.Map.Entry<String, String> e : dbg.entrySet()) dbgObj.put(e.getKey(), e.getValue());
                }
                o.put("debugSensorLastValues", dbgObj);
            } catch (Exception ignored) { }
            try {
                o.put("features", service.getFeaturesJson());
            } catch (Exception ignored) { }
            try {
                JSONObject ext = new JSONObject();
                ext.put("music_info", service.getLastMusicInfo() != null ? service.getLastMusicInfo() : JSONObject.NULL);
                ext.put("music_state", service.getLastMusicState() != null ? service.getLastMusicState() : JSONObject.NULL);
                ext.put("set_weather", service.getLastWeatherPayload() != null ? service.getLastWeatherPayload() : JSONObject.NULL);
                ext.put("set_navigation", service.getLastNavigationPayload() != null ? service.getLastNavigationPayload() : JSONObject.NULL);
                ext.put("alarm_sync", service.getLastAlarmSyncPayload() != null ? service.getLastAlarmSyncPayload() : JSONObject.NULL);
                ext.put("alarm_sync_status", service.getLastAlarmSyncStatus() != null ? service.getLastAlarmSyncStatus() : JSONObject.NULL);
                ext.put("reminder_sync", service.getLastReminderSyncPayload() != null ? service.getLastReminderSyncPayload() : JSONObject.NULL);
                ext.put("calendar_sync", service.getLastCalendarSyncPayload() != null ? service.getLastCalendarSyncPayload() : JSONObject.NULL);
                ext.put("canned_responses_sync", service.getLastCannedMessagesPayload() != null ? service.getLastCannedMessagesPayload() : new org.json.JSONArray());
                ext.put("canned_responses_count", service.getLastCannedMessagesCount());
                ext.put("canned_responses_last_ts", service.getLastCannedMessagesTs());
                o.put("extensions", ext);
            } catch (Exception ignored) { }
        }
        return json(o.toString(2) + "\n");
    }

    private Response logs(Map<String, String> params) {
        int tail = 200;
        try { tail = Integer.parseInt(params.get("tail")); } catch (Exception ignored) { }
        return text(LogStore.getInstance().tail(tail));
    }

    private Response caps() throws Exception {
        if (service == null) return text("service not running\n");
        JSONArray caps = new JSONArray();
        for (SensorCapability c : service.getCapabilities()) {
            JSONObject jc = new JSONObject();
            jc.put("sensor", c.sensor);
            jc.put("supported", c.supported);
            jc.put("realtime", c.realtime);
            jc.put("history", c.history);
            jc.put("derived", c.derived);
            jc.put("source", c.source);
            caps.put(jc);
        }
        return json(caps.toString(2) + "\n");
    }

    private Response sensors() throws Exception {
        if (service == null) return text("service not running\n");
        return json(service.getAllSensorsJson().toString(2) + "\n");
    }

    private Response samples(Map<String, String> params) throws Exception {
        if (service == null) return text("service not running\n");
        int limit = 50;
        try { limit = Integer.parseInt(params.get("limit")); } catch (Exception ignored) { }
        limit = Math.max(1, Math.min(500, limit));
        long sinceId = 0;
        try { sinceId = Long.parseLong(params.get("since_id")); } catch (Exception ignored) { }
        WatchDatabase db = service.getDatabase();
        List<SampleEntity> rows = db.watchDao().getSamplesSince(sinceId, limit);
        JSONArray arr = new JSONArray();
        for (SampleEntity s : rows) {
            JSONObject o = new JSONObject();
            o.put("id", s.id);
            o.put("sensor", s.sensor);
            o.put("ts", s.ts);
            o.put("valueNum", s.valueNum);
            o.put("valueText", s.valueText);
            o.put("unit", s.unit);
            o.put("accuracy", s.accuracy);
            o.put("confidence", s.confidence);
            o.put("source", s.source);
            o.put("quality", s.quality);
            o.put("synced", s.synced);
            arr.put(o);
        }
        return json(arr.toString(2) + "\n");
    }

    private Response stepsProbe(Map<String, String> params) {
        if (service == null) return text("service not running\n");
        boolean run = "1".equals(params.get("run")) || "true".equals(params.get("run"));
        if (run) {
            service.probeSteps();
            // best-effort wait briefly for result
            for (int i = 0; i < 20; i++) {
                try { Thread.sleep(100); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); break; }
                RawStepProbe.ProbeResult pr = service.getLastStepsProbeResult();
                if (pr != null && (System.currentTimeMillis() - pr.json.optLong("ts", 0)) < 15_000) break;
            }
        }
        RawStepProbe.ProbeResult pr = service.getLastStepsProbeResult();
        try {
            JSONObject o = new JSONObject();
            o.put("runRequested", run);
            if (pr != null) {
                o.put("summary", pr.summary);
                o.put("detectedValue", pr.detectedValue);
                o.put("detectedSource", pr.detectedSource);
                o.put("detectedPath", pr.detectedPath);
                o.put("result", pr.json);
            } else {
                o.put("summary", "no probe run yet");
                o.put("result", JSONObject.NULL);
            }
            return json(o.toString(2) + "\n");
        } catch (Exception e) {
            return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain; charset=utf-8", "error: " + e + "\n");
        }
    }

    private Response stepSourcesProbe(Map<String, String> params) {
        if (service == null) return text("service not running\n");
        boolean run = "1".equals(params.get("run")) || "true".equals(params.get("run"));
        if (run) {
            service.probeStepSources();
            // best-effort wait briefly for result
            for (int i = 0; i < 30; i++) {
                try { Thread.sleep(100); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); break; }
                VendorStepSourceProbe.ProbeResult sr = service.getLastStepSourcesProbeResult();
                if (sr != null && (System.currentTimeMillis() - sr.json.optLong("ts", 0)) < 15_000) break;
            }
        }
        VendorStepSourceProbe.ProbeResult sr = service.getLastStepSourcesProbeResult();
        try {
            JSONObject o = new JSONObject();
            o.put("runRequested", run);
            if (sr != null) {
                o.put("summary", sr.summary);
                o.put("detectedValue", sr.detectedValue);
                o.put("detectedSource", sr.detectedSource);
                o.put("detectedDetail", sr.detectedDetail);
                o.put("result", sr.json);
            } else {
                o.put("summary", "no probe run yet");
                o.put("result", JSONObject.NULL);
            }
            return json(o.toString(2) + "\n");
        } catch (Exception e) {
            return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain; charset=utf-8", "error: " + e + "\n");
        }
    }

    private Response extensions() throws Exception {
        if (service == null) return text("service not running\n");
        JSONObject o = new JSONObject();
        o.put("music_info", service.getLastMusicInfo() != null ? service.getLastMusicInfo() : JSONObject.NULL);
        o.put("music_state", service.getLastMusicState() != null ? service.getLastMusicState() : JSONObject.NULL);
        o.put("set_weather", service.getLastWeatherPayload() != null ? service.getLastWeatherPayload() : JSONObject.NULL);
        o.put("set_navigation", service.getLastNavigationPayload() != null ? service.getLastNavigationPayload() : JSONObject.NULL);
        o.put("alarm_sync", service.getLastAlarmSyncPayload() != null ? service.getLastAlarmSyncPayload() : JSONObject.NULL);
        o.put("alarm_sync_status", service.getLastAlarmSyncStatus() != null ? service.getLastAlarmSyncStatus() : JSONObject.NULL);
        o.put("reminder_sync", service.getLastReminderSyncPayload() != null ? service.getLastReminderSyncPayload() : JSONObject.NULL);
        o.put("calendar_sync", service.getLastCalendarSyncPayload() != null ? service.getLastCalendarSyncPayload() : JSONObject.NULL);
        o.put("canned_responses_sync", service.getLastCannedMessagesPayload() != null ? service.getLastCannedMessagesPayload() : new org.json.JSONArray());
        o.put("canned_responses_count", service.getLastCannedMessagesCount());
        o.put("canned_responses_last_ts", service.getLastCannedMessagesTs());
        return json(o.toString(2) + "\n");
    }

    private Response mediaButtonTest(Map<String, String> params) throws Exception {
        if (service == null) return text("service not running\n");
        String action = params.get("action");
        if (action == null || action.trim().isEmpty()) action = "playpause";
        boolean ok = service.simulateMediaButtonAction(action.trim());
        JSONObject o = new JSONObject();
        o.put("ok", ok);
        o.put("action", action.trim());
        o.put("simulated", true);
        return json(o.toString(2) + "\n");
    }

    private Response actFetchTest(Map<String, String> params) throws Exception {
        if (service == null) return text("service not running\n");
        long ts;
        try { ts = Long.parseLong(params.get("ts")); }
        catch (Exception ignored) { ts = 0L; }
        JSONObject o = new JSONObject();
        o.put("t", "actfetch");
        o.put("ts", ts);
        boolean ok = service.simulateBangleLine("GB(" + o.toString() + ")");
        JSONObject r = new JSONObject();
        r.put("ok", ok);
        r.put("ts", ts);
        r.put("note", "synthetic actfetch fed through Bangle handler");
        return json(r.toString(2) + "\n");
    }

    private Response sendMusicCmd(Map<String, String> params) throws Exception {
        if (service == null) return text("service not running\n");
        String action = params.get("action");
        if (action == null || action.trim().isEmpty()) {
            return newFixedLengthResponse(Response.Status.BAD_REQUEST, "text/plain; charset=utf-8", "missing action\n");
        }
        JSONObject extra = new JSONObject();
        for (Map.Entry<String, String> e : params.entrySet()) {
            if ("action".equals(e.getKey())) continue;
            extra.put(e.getKey(), e.getValue());
        }
        boolean ok = service.sendMusicCmdToPhone(action.trim(), extra.length() > 0 ? extra : null);
        JSONObject o = new JSONObject();
        o.put("ok", ok);
        o.put("action", action.trim());
        return json(o.toString(2) + "\n");
    }

    private Response sendNotificationDismiss(Map<String, String> params) throws Exception {
        if (service == null) return text("service not running\n");
        int id;
        try { id = Integer.parseInt(params.get("id")); }
        catch (Exception e) { return newFixedLengthResponse(Response.Status.BAD_REQUEST, "text/plain; charset=utf-8", "missing/invalid id\n"); }
        String action = params.get("action");
        if (action == null || action.trim().isEmpty()) action = "dismiss";
        boolean ok = service.sendNotificationDismissToPhone(id, action);
        JSONObject o = new JSONObject();
        o.put("ok", ok);
        o.put("id", id);
        o.put("action", action);
        return json(o.toString(2) + "\n");
    }

    private Response text(String body) {
        String b = body == null ? "" : body;
        byte[] bytes = b.getBytes(StandardCharsets.UTF_8);
        return newFixedLengthResponse(Response.Status.OK, "text/plain; charset=utf-8", new ByteArrayInputStream(bytes), bytes.length);
    }

    private Response json(String body) {
        String b = body == null ? "{}" : body;
        byte[] bytes = b.getBytes(StandardCharsets.UTF_8);
        return newFixedLengthResponse(Response.Status.OK, "application/json; charset=utf-8", new ByteArrayInputStream(bytes), bytes.length);
    }
}
