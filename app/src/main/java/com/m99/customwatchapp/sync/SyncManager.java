package com.m99.customwatchapp.sync;

import android.util.Log;

import com.m99.customwatchapp.db.SampleEntity;
import com.m99.customwatchapp.db.WatchDao;
import com.m99.customwatchapp.protocol.Envelope;
import com.m99.customwatchapp.protocol.ProtocolCodec;
import com.m99.customwatchapp.protocol.ProtocolHandler;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Handles incremental sync_req/sync_ack with local DB as source of truth. */
public class SyncManager implements ProtocolHandler.SyncListener {
    private static final String TAG = "GBW/Sync";
    private static final int DEFAULT_LIMIT = 200;

    private final WatchDao dao;
    private final ProtocolHandler.Sender sender;
    private final ExecutorService io = Executors.newSingleThreadExecutor();

    public SyncManager(WatchDao dao, ProtocolHandler.Sender sender) {
        this.dao = dao;
        this.sender = sender;
    }

    @Override
    public void onSyncReq(JSONObject payload, Envelope request) {
        final long sinceId = payload != null ? payload.optLong("since_id", 0L) : 0L;
        final int limit = Math.max(1, Math.min(payload != null ? payload.optInt("limit", DEFAULT_LIMIT) : DEFAULT_LIMIT, 500));
        final List<String> sensors = parseSensors(payload);

        io.execute(() -> {
            try {
                List<SampleEntity> rows = (sensors == null || sensors.isEmpty())
                        ? dao.getSamplesSince(sinceId, limit)
                        : dao.getSamplesSinceForSensors(sinceId, sensors, limit);

                JSONArray samples = new JSONArray();
                long fromId = -1;
                long toId = -1;
                for (SampleEntity row : rows) {
                    if (fromId < 0) fromId = row.id;
                    toId = row.id;
                    samples.put(sampleToJson(row));
                }
                boolean hasMore = rows.size() >= limit;
                if (rows.isEmpty()) {
                    fromId = sinceId;
                    toId = sinceId;
                }
                Envelope batch = ProtocolCodec.sampleBatch(fromId, toId, rows.size(), hasMore, samples);
                sender.send(batch);
                Log.i(TAG, "sync_req since_id=" + sinceId + " sent=" + rows.size() + " has_more=" + hasMore);
            } catch (Exception e) {
                Log.e(TAG, "sync_req failed", e);
                try {
                    sender.send(ProtocolCodec.error(request != null ? request.msgId : null, "sync_failed", e.getMessage()));
                } catch (Exception ignored) { }
            }
        });
    }

    @Override
    public void onSyncAck(JSONObject payload, Envelope request) {
        final long ackedToId = payload != null ? payload.optLong("acked_to_id", -1L) : -1L;
        final boolean ok = payload == null || payload.optBoolean("ok", true);
        if (!ok || ackedToId < 0) {
            Log.w(TAG, "sync_ack ignored ok=" + ok + " acked_to_id=" + ackedToId);
            return;
        }
        io.execute(() -> {
            try {
                dao.applySyncAck(ackedToId);
                Log.i(TAG, "sync_ack applied acked_to_id=" + ackedToId);
            } catch (Exception e) {
                Log.e(TAG, "sync_ack apply failed", e);
            }
        });
    }

    public void shutdown() {
        io.shutdown();
    }

    private List<String> parseSensors(JSONObject payload) {
        if (payload == null || !payload.has("sensors")) return null;
        JSONArray arr = payload.optJSONArray("sensors");
        if (arr == null) return null;
        List<String> sensors = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            String s = arr.optString(i, null);
            if (s != null && !s.isEmpty()) sensors.add(s);
        }
        return sensors;
    }

    private JSONObject sampleToJson(SampleEntity row) throws Exception {
        JSONObject obj = new JSONObject();
        obj.put("id", row.id);
        obj.put("sensor", row.sensor);
        obj.put("ts", row.ts);
        if (row.valueNum != null) obj.put("value", row.valueNum);
        else if (row.valueText != null) obj.put("value", row.valueText);
        if (row.unit != null) obj.put("unit", row.unit);
        if (row.accuracy != null) obj.put("accuracy", row.accuracy);
        if (row.confidence != null) obj.put("confidence", row.confidence);
        if (row.source != null) obj.put("source", row.source);
        if (row.quality != null) obj.put("quality", row.quality);
        if (row.rawJson != null) {
            try { obj.put("raw", new JSONObject(row.rawJson)); } catch (Exception ignored) { obj.put("raw_json", row.rawJson); }
        }
        if (row.startTs != null) obj.put("start_ts", row.startTs.longValue());
        if (row.endTs != null) obj.put("end_ts", row.endTs.longValue());
        if (row.durationMs != null) obj.put("duration_ms", row.durationMs.longValue());
        if (row.state != null) obj.put("state", row.state);
        return obj;
    }
}
