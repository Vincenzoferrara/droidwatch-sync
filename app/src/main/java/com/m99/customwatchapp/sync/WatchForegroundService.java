package com.m99.customwatchapp.sync;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

import androidx.core.app.NotificationCompat;

import com.m99.customwatchapp.alarms.AlarmScheduler;
import com.m99.customwatchapp.ble.NusGattServer;
import com.m99.customwatchapp.db.AlarmEntity;
import com.m99.customwatchapp.db.CalendarEventEntity;
import com.m99.customwatchapp.db.ReminderEntity;
import com.m99.customwatchapp.db.SampleEntity;
import com.m99.customwatchapp.db.WatchDatabase;
import com.m99.customwatchapp.BuildConfig;
import com.m99.customwatchapp.debug.DebugHttpServer;
import com.m99.customwatchapp.debug.LogStore;
import com.m99.customwatchapp.notifications.NotificationHelper;
import com.m99.customwatchapp.protocol.Envelope;
import com.m99.customwatchapp.protocol.MessageType;
import com.m99.customwatchapp.protocol.ProtocolCodec;
import com.m99.customwatchapp.protocol.ProtocolHandler;

import androidx.emoji2.bundled.BundledEmojiCompatConfig;
import androidx.emoji2.text.EmojiCompat;
import com.m99.customwatchapp.sensors.BatteryCollector;
import com.m99.customwatchapp.sensors.RawStepProbe;
import com.m99.customwatchapp.sensors.SensorCapability;
import com.m99.customwatchapp.sensors.SensorCollector;
import com.m99.customwatchapp.sensors.SensorManagerCollector;
import com.m99.customwatchapp.sensors.SensorReading;
import com.m99.customwatchapp.sensors.SensorRegistry;
import com.m99.customwatchapp.sensors.SleepCollector;
import com.m99.customwatchapp.sensors.HSystemAssistStepCollector;
import com.m99.customwatchapp.sensors.RawBloodOxygenCollector;
import com.m99.customwatchapp.sensors.VendorStepSourceProbe;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Foreground service stub: owns BLE NUS server, DB, sensor registry, and protocol wiring.
 */
public class WatchForegroundService extends Service implements NusGattServer.Listener, SensorManagerCollector.ReadingListener {
    private static final String TAG = "GBW/Service";
    private static final String CHANNEL_ID = "gbw_watch";
    private static final int NOTIF_ID = 1001;
    public static final String PREFS = "gbw_prefs";
    private static final String PREF_HTTP_ENABLED = "http_log_server_enabled";
    public static final String PREF_HR_INTERVAL_SEC = "hr_interval_sec";
    public static final String PREF_BLOOD_INTERVAL_SEC = "blood_interval_sec";
    public static final int MIN_SENSOR_INTERVAL_SEC = 30; // minimum interval for configurable sensors (except steps)
    public static final int MAX_SENSOR_INTERVAL_SEC = 86400; // up to once per day
    public static final int MIN_HR_INTERVAL_SEC = MIN_SENSOR_INTERVAL_SEC; // compat alias
    public static final int DEFAULT_HR_INTERVAL_SEC = 60;
    public static final String PREF_BLOOD_SOURCE = "blood_source"; // hsystemassist | raw
    public static final String BLOOD_SOURCE_HSYSTEMASSIST = "hsystemassist";
    public static final String BLOOD_SOURCE_RAW = "raw";
    public static final String ACTION_REFRESH = "com.m99.customwatchapp.action.REFRESH";

    private static volatile WatchForegroundService INSTANCE;

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private WatchDatabase db;
    private SensorRegistry sensorRegistry;
    private SensorManagerCollector sensorManagerCollector;
    private BatteryCollector batteryCollector;
    private SleepCollector sleepCollector;
    private com.m99.customwatchapp.sensors.ActivityCollector activityCollector;
    private HSystemAssistStepCollector hSystemAssistStepCollector;
    private RawBloodOxygenCollector rawBloodOxygenCollector;
    private NusGattServer nusGattServer;
    private ProtocolHandler protocolHandler;
    private SyncManager syncManager;
    private DebugHttpServer debugHttpServer;
    private volatile boolean bleStarted = false;
    private volatile String lastLog = "service starting";
    private volatile boolean chargingPausedCollectors = false;
    private volatile RawStepProbe.ProbeResult lastStepsProbeResult;
    private volatile VendorStepSourceProbe.ProbeResult lastStepSourcesProbeResult;
    // v1 extension state (debug/scaffold; no fake data)
    private volatile JSONObject lastMusicInfo;
    private volatile JSONObject lastMusicState;
    private volatile JSONObject lastWeatherPayload;
    private volatile JSONObject lastNavigationPayload;
    private volatile JSONObject lastAlarmSyncPayload;
    private volatile JSONObject lastAlarmSyncStatus;
    private volatile JSONObject lastReminderSyncPayload;
    private volatile JSONObject lastCalendarSyncPayload;
    private volatile boolean findDeviceActive = false;
    private volatile JSONObject lastTimeSyncStatus;

    private static final String PREF_LAST_WEATHER_JSON = "last_weather_json";
    private static final String PREF_LAST_WEATHER_TS = "last_weather_received_ts";
    private static final String PREF_LAST_NAVIGATION_JSON = "last_navigation_json";
    private static final String PREF_LAST_NAVIGATION_TS = "last_navigation_received_ts";
    private static final String PREF_LAST_TIME_SYNC_JSON = "last_time_sync_status_json";

    public static WatchForegroundService getInstance() { return INSTANCE; }

    public static void start(Context context) {
        Intent i = new Intent(context, WatchForegroundService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(i);
        } else {
            context.startService(i);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        INSTANCE = this;
        LogStore.getInstance().init(this);
        createNotificationChannel();
        startForeground(NOTIF_ID, buildNotification("Gadgetbridge Watch running"));

        try {
            EmojiCompat.init(new BundledEmojiCompatConfig(this));
        } catch (Exception e) {
            Log.w(TAG, "EmojiCompat init failed", e);
        }
        NotificationHelper.init(this);

        db = WatchDatabase.getInstance(this);
        int hrSec = getSharedPreferences(PREFS, MODE_PRIVATE).getInt(PREF_HR_INTERVAL_SEC, DEFAULT_HR_INTERVAL_SEC);
        sensorManagerCollector = new SensorManagerCollector(this, this);
        sensorManagerCollector.setHrIntervalMs(hrSec * 1000L);
        activityCollector = new com.m99.customwatchapp.sensors.ActivityCollector(this, this, db.watchDao(), io);
        batteryCollector = new BatteryCollector(this, this);
        sleepCollector = new SleepCollector(this, this);
        batteryCollector.setChargingListener(this::onChargingStateChanged);
        sensorRegistry = new SensorRegistry();
        sensorRegistry.register(batteryCollector);
        sensorRegistry.register(sensorManagerCollector);
        hSystemAssistStepCollector = new HSystemAssistStepCollector(this, this);
        sensorRegistry.register(hSystemAssistStepCollector);
        rawBloodOxygenCollector = new RawBloodOxygenCollector(this, this);
        sensorRegistry.register(rawBloodOxygenCollector);
        sensorRegistry.register(sleepCollector);
        sensorRegistry.register(activityCollector);

        applyStoredSensorIntervals();

        nusGattServer = new NusGattServer(this, this);
        syncManager = new SyncManager(db.watchDao(), nusGattServer);
        protocolHandler = new ProtocolHandler(nusGattServer, this::handleCommand, syncManager, this::handleNotification, this::handleExtensionMessage);
        nusGattServer.setProtocolHandler(protocolHandler);

        bleStarted = nusGattServer.start();
        log(LogStore.CAT_BLE, bleStarted ? "BLE NUS started" : "BLE NUS not started");
        sensorRegistry.startAll();

        // Enforce charging pause after startAll() in case BatteryCollector reported
        // charging before all collectors were started.
        if (batteryCollector != null && batteryCollector.isCharging()) {
            onChargingStateChanged(true);
        }

        if (isHttpEnabledPref()) {
            startHttpServer();
        }

        // Send hello/caps best-effort on startup (useful when a client is already connected later).
        sendHelloAndCaps();
        rescheduleEnabledAlarms();
        loadPersistedExtensionState();
        Log.i(TAG, "Service created, bleStarted=" + bleStarted);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null) {
            if (ACTION_REFRESH.equals(intent.getAction())) {
                log(LogStore.CAT_GENERAL, "Received ACTION_REFRESH intent");
                refreshAll();
            }
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        try { stopHttpServer(); } catch (Exception ignored) { }
        try { sensorRegistry.stopAll(); } catch (Exception ignored) { }
        try { nusGattServer.stop(); } catch (Exception ignored) { }
        try { syncManager.shutdown(); } catch (Exception ignored) { }
        io.shutdown();
        if (INSTANCE == this) INSTANCE = null;
        Log.i(TAG, "Service destroyed");
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    private void onChargingStateChanged(boolean charging) {
        log(LogStore.CAT_BATTERY, "Charging state changed: " + charging + " - " + (charging ? "pausing wearable/poll sensors" : "resuming wearable/poll sensors"));
        if (sensorManagerCollector != null) {
            sensorManagerCollector.setCharging(charging);
        }
        if (hSystemAssistStepCollector != null) {
            try { hSystemAssistStepCollector.setCharging(charging); } catch (Exception ignored) { }
        }
        if (rawBloodOxygenCollector != null) {
            try { rawBloodOxygenCollector.setCharging(charging); } catch (Exception ignored) { }
        }
        if (charging) {
            enforceChargingPause();
        } else {
            if (chargingPausedCollectors) {
                chargingPausedCollectors = false;
                if (sleepCollector != null) {
                    try { sleepCollector.start(); onLog("SleepCollector resumed after charging"); } catch (Exception e) { Log.w(TAG, "SleepCollector resume failed", e); }
                }
                if (activityCollector != null) {
                    try { activityCollector.start(); onLog("ActivityCollector resumed after charging"); } catch (Exception e) { Log.w(TAG, "ActivityCollector resume failed", e); }
                }
            }
            // Resume poll collectors after charging: trigger a best-effort refresh.
            if (hSystemAssistStepCollector != null) try { hSystemAssistStepCollector.requestRefresh(); } catch (Exception ignored) { }
            if (rawBloodOxygenCollector != null) try { rawBloodOxygenCollector.requestRefresh(); } catch (Exception ignored) { }
        }
    }

    private void enforceChargingPause() {
        chargingPausedCollectors = true;
        if (sleepCollector != null) {
            try { sleepCollector.stop(); onLog("SleepCollector paused for charging"); } catch (Exception e) { Log.w(TAG, "SleepCollector pause failed", e); }
        }
        if (activityCollector != null) {
            try { activityCollector.stop(); onLog("ActivityCollector paused for charging"); } catch (Exception e) { Log.w(TAG, "ActivityCollector pause failed", e); }
        }
    }

    private ProtocolHandler.ProtocolResult handleCommand(String cmd, JSONObject payload, Envelope request) throws Exception {
        switch (cmd) {
            case "get_caps":
                nusGattServer.send(ProtocolCodec.caps(buildCapsJson()));
                return ProtocolHandler.ProtocolResult.ok();
            case "ping":
                return ProtocolHandler.ProtocolResult.ok();
            case "set_realtime":
                // Minimal real implementation: persist/apply interval for known sensors (steps excluded from long-interval config).
                String sensor = payload != null ? payload.optString("sensor", null) : null;
                boolean enabled = payload != null && payload.optBoolean("enabled", false);
                int interval = payload != null ? payload.optInt("interval_sec", DEFAULT_HR_INTERVAL_SEC) : DEFAULT_HR_INTERVAL_SEC;
                int clampedInterval = clampSensorIntervalSec(interval);
                String appliedTo = "none";
                boolean stepsIgnored = false;
                if (sensor == null || sensor.trim().isEmpty() || "all".equalsIgnoreCase(sensor)) {
                    setHrIntervalSec(clampedInterval);
                    setBloodIntervalSec(clampedInterval);
                    appliedTo = "hr,blood,hsystem_heart_rate (steps unchanged)";
                } else if ("heart_rate".equalsIgnoreCase(sensor) || "spo2".equalsIgnoreCase(sensor) || "hr".equalsIgnoreCase(sensor)) {
                    setHrIntervalSec(clampedInterval);
                    appliedTo = "heart_rate,spo2";
                } else if ("blood".equalsIgnoreCase(sensor) || "hsystem_heart_rate".equalsIgnoreCase(sensor)) {
                    setBloodIntervalSec(clampedInterval);
                    appliedTo = "blood,hsystem_heart_rate";
                } else if ("steps".equalsIgnoreCase(sensor)) {
                    stepsIgnored = true;
                    appliedTo = "steps (interval config ignored; steps excluded)";
                } else {
                    appliedTo = "unsupported_sensor_noop";
                }
                JSONObject extra = new JSONObject();
                extra.put("sensor", sensor);
                extra.put("enabled", enabled);
                extra.put("interval_sec", clampedInterval);
                extra.put("applied_to", appliedTo);
                extra.put("steps_interval_ignored", stepsIgnored);
                extra.put("interval_min_sec", MIN_SENSOR_INTERVAL_SEC);
                extra.put("interval_max_sec", MAX_SENSOR_INTERVAL_SEC);
                onLog("set_realtime sensor=" + sensor + " enabled=" + enabled + " interval_sec=" + clampedInterval + " applied=" + appliedTo);
                return ProtocolHandler.ProtocolResult.ok(extra);
            case "find_device":
                return handleFindDevice(payload);
            case "time_sync":
            case "set_time":
                return handleTimeSync(payload);
            default:
                return ProtocolHandler.ProtocolResult.error("unsupported_command", "Unknown cmd: " + cmd);
        }
    }

    private void handleNotification(JSONObject payload, Envelope request) throws Exception {
        log(LogStore.CAT_NOTIFICATION, "Notification from phone: " + (payload != null ? payload.optString("app_name", payload.optString("app_id", "?")) : "?")
                + " / " + (payload != null ? payload.optString("title", "") : ""));
        NotificationHelper.showFromPayload(this, payload);
    }

    private ProtocolHandler.ProtocolResult handleExtensionMessage(String type, JSONObject payload, Envelope request) throws Exception {
        if (type == null) return ProtocolHandler.ProtocolResult.error("bad_message", "Missing type");
        switch (type) {
            case MessageType.MUSIC_INFO:
                lastMusicInfo = payload != null ? payload : new JSONObject();
                log(LogStore.CAT_GENERAL, "Music info received: " + lastMusicInfo.optString("track", "") + " - " + lastMusicInfo.optString("artist", ""));
                return ProtocolHandler.ProtocolResult.ok();
            case MessageType.MUSIC_STATE:
                lastMusicState = payload != null ? payload : new JSONObject();
                log(LogStore.CAT_GENERAL, "Music state received: state=" + lastMusicState.opt("state") + " pos=" + lastMusicState.opt("position"));
                return ProtocolHandler.ProtocolResult.ok();
            case MessageType.SET_WEATHER:
                lastWeatherPayload = payload != null ? new JSONObject(payload.toString()) : new JSONObject();
                persistWeatherPayload(lastWeatherPayload);
                log(LogStore.CAT_GENERAL, "Weather received: keys=" + lastWeatherPayload.length());
                return ProtocolHandler.ProtocolResult.ok();
            case MessageType.SET_NAVIGATION:
                lastNavigationPayload = payload != null ? new JSONObject(payload.toString()) : new JSONObject();
                persistNavigationPayload(lastNavigationPayload);
                log(LogStore.CAT_GENERAL, "Navigation received: " + summarizeNavigation(lastNavigationPayload));
                showNavigationNotification(lastNavigationPayload);
                return ProtocolHandler.ProtocolResult.ok();
            case MessageType.FIND_DEVICE:
                return handleFindDevice(payload);
            case MessageType.TIME_SYNC:
                return handleTimeSync(payload);
            case MessageType.ALARM_SYNC:
                lastAlarmSyncPayload = payload != null ? payload : new JSONObject();
                return handleAlarmSync(payload);
            case MessageType.REMINDER_SYNC:
                lastReminderSyncPayload = payload != null ? payload : new JSONObject();
                return handleReminderSync(lastReminderSyncPayload);
            case MessageType.CALENDAR_SYNC:
                lastCalendarSyncPayload = payload != null ? payload : new JSONObject();
                return handleCalendarSync(lastCalendarSyncPayload);
            case MessageType.NOTIFICATION_DISMISS:
                int dismissId = payload != null ? payload.optInt("id", -1) : -1;
                if (dismissId >= 0) {
                    try {
                        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
                        if (nm != null) nm.cancel(dismissId);
                        log(LogStore.CAT_NOTIFICATION, "notification_dismiss from phone applied id=" + dismissId);
                    } catch (Exception e) {
                        log(LogStore.CAT_NOTIFICATION, "notification_dismiss apply failed: " + e.getMessage());
                    }
                }
                return ProtocolHandler.ProtocolResult.ok();
            default:
                return ProtocolHandler.ProtocolResult.error("unsupported_type", "Unsupported extension type: " + type);
        }
    }

    private ProtocolHandler.ProtocolResult handleAlarmSync(JSONObject payload) {
        int upserted = 0;
        int deleted = 0;
        int skipped = 0;
        try {
            if (payload == null || !payload.has("alarms")) {
                log(LogStore.CAT_ALARM, "alarm_sync rejected: missing alarms array");
                return ProtocolHandler.ProtocolResult.error("bad_alarm_sync", "Missing alarms array");
            }
            JSONArray alarms = payload.optJSONArray("alarms");
            if (alarms == null) {
                log(LogStore.CAT_ALARM, "alarm_sync rejected: alarms is not an array");
                return ProtocolHandler.ProtocolResult.error("bad_alarm_sync", "alarms must be an array");
            }

            java.util.Set<Integer> seenPositions = new java.util.HashSet<>();
            long now = System.currentTimeMillis();
            for (int i = 0; i < alarms.length(); i++) {
                JSONObject obj = alarms.optJSONObject(i);
                if (obj == null) { skipped++; continue; }
                if (!obj.has("position")) { skipped++; continue; }
                int position = obj.optInt("position", Integer.MIN_VALUE);
                seenPositions.add(position);

                AlarmEntity existing = db.watchDao().getAlarmByGbPosition(position);
                AlarmEntity a = existing != null ? existing : new AlarmEntity();
                boolean isNew = (existing == null);
                if (isNew) {
                    a.createdTs = now;
                    a.vibrate = true;
                    a.ringtoneUri = null;
                    a.snoozeMinutes = 5;
                }

                a.gbPosition = position;
                a.enabled = obj.optBoolean("enabled", false);
                a.hour = Math.max(0, Math.min(23, obj.optInt("hour", a.hour)));
                a.minute = Math.max(0, Math.min(59, obj.optInt("minute", a.minute)));
                a.daysMask = obj.optInt("repetition", 0);
                boolean snooze = obj.optBoolean("snooze", true);
                if (snooze) {
                    if (a.snoozeMinutes <= 0) a.snoozeMinutes = 5;
                } else {
                    a.snoozeMinutes = 0;
                }

                String title = optStringOrNull(obj, "title");
                String description = optStringOrNull(obj, "description");
                if (title != null) a.label = title;
                else if (description != null) a.label = description;
                else if (isNew) a.label = null;

                if (isNew) {
                    long id = db.watchDao().insertAlarm(a);
                    a.id = id;
                } else {
                    db.watchDao().updateAlarm(a);
                }

                if (a.enabled) {
                    setSystemAlarm(a);
                } else {
                    log(LogStore.CAT_ALARM, "alarm_sync: disable/delete not supported by standard AlarmClock intent; gbPosition=" + a.gbPosition);
                }
                upserted++;
            }

            List<AlarmEntity> gbManaged = db.watchDao().getGbManagedAlarms();
            for (AlarmEntity managed : gbManaged) {
                if (managed.gbPosition == null) continue;
                if (!seenPositions.contains(managed.gbPosition)) {
                    db.watchDao().deleteAlarmById(managed.id);
                    deleted++;
                    log(LogStore.CAT_ALARM, "alarm_sync: removed gb-managed alarm from local DB (system clock delete not supported by standard intent) gbPosition=" + managed.gbPosition);
                }
            }

            JSONObject status = new JSONObject();
            status.put("ok", true);
            status.put("received", alarms.length());
            status.put("upserted", upserted);
            status.put("deleted", deleted);
            status.put("skipped", skipped);
            status.put("gbManagedCount", db.watchDao().getGbManagedAlarms().size());
            status.put("ts", System.currentTimeMillis());
            lastAlarmSyncStatus = status;
            log(LogStore.CAT_ALARM, "alarm_sync applied: received=" + alarms.length() + " upserted=" + upserted + " deleted=" + deleted + " skipped=" + skipped);
            return ProtocolHandler.ProtocolResult.ok(status);
        } catch (Exception e) {
            Log.w(TAG, "alarm_sync failed", e);
            log(LogStore.CAT_ALARM, "alarm_sync failed: " + e.getMessage());
            try {
                JSONObject status = new JSONObject();
                status.put("ok", false);
                status.put("error", e.getMessage());
                status.put("ts", System.currentTimeMillis());
                lastAlarmSyncStatus = status;
            } catch (Exception ignored) { }
            return ProtocolHandler.ProtocolResult.error("alarm_sync_failed", e.getMessage());
        }
    }

    private void setSystemAlarm(com.m99.customwatchapp.db.AlarmEntity a) {
        try {
            android.content.Intent i = new android.content.Intent(android.provider.AlarmClock.ACTION_SET_ALARM)
                    .putExtra(android.provider.AlarmClock.EXTRA_HOUR, a.hour)
                    .putExtra(android.provider.AlarmClock.EXTRA_MINUTES, a.minute)
                    .putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, true)
                    .putExtra(android.provider.AlarmClock.EXTRA_VIBRATE, a.vibrate);
            if (a.label != null && !a.label.trim().isEmpty()) {
                i.putExtra(android.provider.AlarmClock.EXTRA_MESSAGE, a.label);
            }
            if (a.isRepeating()) {
                java.util.ArrayList<Integer> days = new java.util.ArrayList<>();
                if (a.repeatsOnDay(0)) days.add(java.util.Calendar.MONDAY);
                if (a.repeatsOnDay(1)) days.add(java.util.Calendar.TUESDAY);
                if (a.repeatsOnDay(2)) days.add(java.util.Calendar.WEDNESDAY);
                if (a.repeatsOnDay(3)) days.add(java.util.Calendar.THURSDAY);
                if (a.repeatsOnDay(4)) days.add(java.util.Calendar.FRIDAY);
                if (a.repeatsOnDay(5)) days.add(java.util.Calendar.SATURDAY);
                if (a.repeatsOnDay(6)) days.add(java.util.Calendar.SUNDAY);
                i.putExtra(android.provider.AlarmClock.EXTRA_DAYS, days);
            }
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            log(LogStore.CAT_ALARM, "alarm_sync: SET_ALARM sent gbPosition=" + a.gbPosition + " " + a.hour + ":" + String.format("%02d", a.minute) + " enabled=" + a.enabled);
        } catch (Exception e) {
            log(LogStore.CAT_ALARM, "alarm_sync: SET_ALARM failed gbPosition=" + a.gbPosition + ": " + e.getMessage());
        }
    }

    private ProtocolHandler.ProtocolResult handleReminderSync(JSONObject payload) {
        int stored = 0;
        try {
            JSONArray reminders = payload != null ? payload.optJSONArray("reminders") : null;
            if (reminders == null) {
                log(LogStore.CAT_GENERAL, "reminder_sync received: no reminders array");
                return ProtocolHandler.ProtocolResult.ok(new JSONObject().put("stored", 0));
            }
            long now = System.currentTimeMillis();
            for (int i = 0; i < reminders.length(); i++) {
                JSONObject obj = reminders.optJSONObject(i);
                if (obj == null) continue;
                ReminderEntity e = new ReminderEntity();
                e.reminderId = optStringOrNull(obj, "reminder_id");
                if (e.reminderId == null) e.reminderId = optStringOrNull(obj, "id");
                e.message = optStringOrNull(obj, "message");
                if (obj.has("timestamp") && !obj.isNull("timestamp")) e.timestamp = obj.optLong("timestamp");
                e.date = optStringOrNull(obj, "date");
                if (obj.has("repetition") && !obj.isNull("repetition")) {
                    Object rep = obj.opt("repetition");
                    e.repetition = rep != null ? String.valueOf(rep) : null;
                }
                e.rawJson = obj.toString();
                e.updatedTs = now;
                db.watchDao().upsertReminderByReminderId(e);
                stored++;
            }
            log(LogStore.CAT_GENERAL, "reminder_sync stored=" + stored);
            return ProtocolHandler.ProtocolResult.ok(new JSONObject().put("stored", stored));
        } catch (Exception e) {
            Log.w(TAG, "reminder_sync failed", e);
            log(LogStore.CAT_GENERAL, "reminder_sync failed: " + e.getMessage());
            return ProtocolHandler.ProtocolResult.error("reminder_sync_failed", e.getMessage());
        }
    }

    private ProtocolHandler.ProtocolResult handleCalendarSync(JSONObject payload) {
        int stored = 0;
        int deleted = 0;
        try {
            String action = payload != null ? optStringOrNull(payload, "action") : null;
            JSONObject eventObj = payload != null ? payload.optJSONObject("event") : null;
            String eventId = payload != null ? optStringOrNull(payload, "id") : null;
            if (eventId == null) eventId = payload != null ? optStringOrNull(payload, "event_id") : null;
            String type = payload != null ? optStringOrNull(payload, "type") : null;

            if (eventObj != null) {
                if (eventId == null) eventId = optStringOrNull(eventObj, "id");
                if (eventId == null) eventId = optStringOrNull(eventObj, "event_id");
                if (type == null) type = optStringOrNull(eventObj, "type");
            }

            if ("delete".equalsIgnoreCase(action) || "remove".equalsIgnoreCase(action)) {
                if (eventId != null && !eventId.trim().isEmpty()) {
                    db.watchDao().deleteCalendarEventByEventIdAndType(eventId, type);
                    deleted = 1;
                    log(LogStore.CAT_GENERAL, "calendar_sync delete eventId=" + eventId + " type=" + type);
                } else {
                    log(LogStore.CAT_GENERAL, "calendar_sync delete missing event id");
                }
                return ProtocolHandler.ProtocolResult.ok(new JSONObject().put("deleted", deleted));
            }

            // Default/add/upsert: persist event if present
            if (eventObj == null) {
                // Some implementations may send event fields at top-level
                if (payload != null && (payload.has("title") || payload.has("start") || payload.has("startTs") || eventId != null)) {
                    eventObj = payload;
                }
            }
            if (eventObj != null) {
                CalendarEventEntity e = new CalendarEventEntity();
                e.eventId = eventId;
                e.type = type;
                e.title = optStringOrNull(eventObj, "title");
                if (e.title == null) e.title = optStringOrNull(eventObj, "summary");
                e.description = optStringOrNull(eventObj, "description");
                e.location = optStringOrNull(eventObj, "location");
                e.startTs = optLongObj(eventObj, "startTs", "start", "begin", "timestamp");
                e.endTs = optLongObj(eventObj, "endTs", "end", "finish");
                if (eventObj.has("allDay") && !eventObj.isNull("allDay")) e.allDay = eventObj.optBoolean("allDay");
                e.rawJson = eventObj.toString();
                e.updatedTs = System.currentTimeMillis();
                db.watchDao().upsertCalendarEventByEventId(e);
                stored = 1;
                log(LogStore.CAT_GENERAL, "calendar_sync stored eventId=" + e.eventId + " title=" + e.title);
            } else {
                log(LogStore.CAT_GENERAL, "calendar_sync received: no event payload");
            }
            return ProtocolHandler.ProtocolResult.ok(new JSONObject().put("stored", stored).put("deleted", deleted));
        } catch (Exception e) {
            Log.w(TAG, "calendar_sync failed", e);
            log(LogStore.CAT_GENERAL, "calendar_sync failed: " + e.getMessage());
            return ProtocolHandler.ProtocolResult.error("calendar_sync_failed", e.getMessage());
        }
    }

    private static String optStringOrNull(JSONObject obj, String key) {
        if (obj == null || key == null || !obj.has(key) || obj.isNull(key)) return null;
        String v = obj.optString(key, null);
        if (v == null) return null;
        v = v.trim();
        return v.isEmpty() ? null : v;
    }

    private static Long optLongObj(JSONObject obj, String... keys) {
        if (obj == null || keys == null) return null;
        for (String k : keys) {
            if (k == null || !obj.has(k) || obj.isNull(k)) continue;
            Object v = obj.opt(k);
            if (v instanceof Number) return ((Number) v).longValue();
            try {
                String s = String.valueOf(v).trim();
                if (!s.isEmpty()) return Long.parseLong(s);
            } catch (Exception ignored) { }
        }
        return null;
    }

    private ProtocolHandler.ProtocolResult handleFindDevice(JSONObject payload) {
        boolean start = payload == null || payload.optBoolean("start", true);
        log(LogStore.CAT_GENERAL, "find_device start=" + start);
        try {
            if (start) {
                findDeviceActive = true;
                startFindVibration();
                launchFindDeviceUi();
                sendDeviceFound(true);
            } else {
                findDeviceActive = false;
                cancelFindVibration();
                sendDeviceFound(false);
            }
        } catch (Exception e) {
            Log.w(TAG, "find_device handling failed", e);
            return ProtocolHandler.ProtocolResult.error("find_device_failed", e.getMessage());
        }
        return ProtocolHandler.ProtocolResult.ok(new JSONObject());
    }

    public void stopFindDeviceFromUser() {
        if (!findDeviceActive) {
            cancelFindVibration();
            return;
        }
        findDeviceActive = false;
        cancelFindVibration();
        sendDeviceFound(false);
        log(LogStore.CAT_GENERAL, "find_device stopped by user");
    }

    private void startFindVibration() {
        try {
            android.os.Vibrator v = (android.os.Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (v != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    v.vibrate(android.os.VibrationEffect.createWaveform(new long[]{0, 500, 300, 500, 300, 500}, -1));
                } else {
                    v.vibrate(new long[]{0, 500, 300, 500, 300, 500}, -1);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "find_device vibration failed", e);
        }
    }

    private void cancelFindVibration() {
        try {
            android.os.Vibrator v = (android.os.Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (v != null) v.cancel();
        } catch (Exception e) {
            Log.w(TAG, "find_device vibration cancel failed", e);
        }
    }

    private void sendDeviceFound(boolean found) {
        try {
            nusGattServer.send(ProtocolCodec.deviceFound(found));
        } catch (Exception e) {
            Log.w(TAG, "device_found send failed", e);
        }
    }

    private void launchFindDeviceUi() {
        try {
            Intent i = new Intent(this, com.m99.customwatchapp.finddevice.FindDeviceActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            startActivity(i);
        } catch (Exception e) {
            Log.w(TAG, "Failed to launch FindDeviceActivity", e);
        }
    }

    private ProtocolHandler.ProtocolResult handleTimeSync(JSONObject payload) {
        // Real time setting requires privileged permission on most Android watches.
        // We acknowledge and log; no fake success beyond receipt.
        long ts = payload != null ? payload.optLong("ts", System.currentTimeMillis()) : System.currentTimeMillis();
        String tz = payload != null ? payload.optString("tz", null) : null;
        long receivedAt = System.currentTimeMillis();
        log(LogStore.CAT_GENERAL, "time_sync received ts=" + ts + " tz=" + tz + " (ack only; system clock set not attempted)");
        JSONObject extra = new JSONObject();
        JSONObject status = new JSONObject();
        try {
            extra.put("applied", false);
            extra.put("reason", "system_time_set_not_supported_in_app");
            extra.put("received_ts", ts);
            if (tz != null) extra.put("tz", tz);

            status.put("received_at_ms", receivedAt);
            status.put("received_ts", ts);
            if (tz != null) status.put("tz", tz);
            status.put("ack_ok", true);
            status.put("applied", false);
            status.put("reason", "system_time_set_not_supported_in_app");
        } catch (Exception ignored) { }
        lastTimeSyncStatus = status;
        persistTimeSyncStatus(status);
        return ProtocolHandler.ProtocolResult.ok(extra);
    }

    @Override
    public void onReading(SensorReading reading) {
        // Persist to DB + outbox. Keep simple; avoid main thread DB.
        io.execute(() -> {
            try {
                SampleEntity entity = new SampleEntity();
                entity.sensor = reading.sensor;
                entity.ts = reading.ts;
                entity.valueNum = reading.valueNum;
                entity.valueText = reading.valueText;
                entity.unit = reading.unit;
                entity.accuracy = reading.accuracy;
                entity.confidence = reading.confidence;
                entity.source = reading.source;
                entity.quality = reading.quality;
                entity.rawJson = reading.raw != null ? reading.raw.toString() : null;
                entity.startTs = reading.startTs;
                entity.endTs = reading.endTs;
                entity.durationMs = reading.durationMs;
                entity.state = reading.state;
                entity.synced = false;
                long id = db.watchDao().insertSampleWithOutbox(entity);
                entity.id = id;
                // Best-effort realtime notify as protocol sample.
                JSONObject payload = reading.toPayloadJson();
                payload.put("id", id);
                nusGattServer.send(ProtocolCodec.sample(payload));
                LogStore.getInstance().add(categoryForSensor(reading.sensor),
                        "Persisted sample id=" + id + " sensor=" + reading.sensor + " value=" + reading.valueNum);
            } catch (Exception e) {
                Log.e(TAG, "Failed to persist/send reading", e);
                LogStore.getInstance().add(categoryForSensor(reading.sensor),
                        "Persist/send failed sensor=" + reading.sensor + ": " + e.getMessage());
            }
        });
    }

    @Override
    public void onLog(String message) {
        log(LogStore.CAT_GENERAL, message);
    }

    public void log(String category, String message) {
        lastLog = message;
        LogStore.getInstance().add(category, message);
        Log.i(TAG, message == null ? "null" : message);
    }

    @Override
    public void onLineReceived(String line) {
        // ProtocolHandler already handles; hook available for debugging/metrics.
    }

    public List<SensorCapability> getCapabilities() {
        return sensorRegistry != null ? sensorRegistry.getAllCapabilities() : java.util.Collections.emptyList();
    }

    public org.json.JSONArray getAllSensorsJson() {
        return sensorManagerCollector != null ? sensorManagerCollector.listAllSensors() : new org.json.JSONArray();
    }

    public java.util.Map<String, String> getDebugSensorLastValues() {
        return sensorManagerCollector != null ? sensorManagerCollector.getDebugLastValues() : java.util.Collections.emptyMap();
    }

    public String getLastLog() { return lastLog; }
    public boolean isBleStarted() { return bleStarted; }
    public WatchDatabase getDatabase() { return db; }

    public boolean isHttpEnabledPref() {
        return getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(PREF_HTTP_ENABLED, false);
    }

    public void setHttpEnabledPref(boolean enabled) {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(PREF_HTTP_ENABLED, enabled).apply();
    }

    public synchronized boolean startHttpServer() {
        if (debugHttpServer != null && debugHttpServer.isAlive()) return true;
        try {
            debugHttpServer = new DebugHttpServer(this, DebugHttpServer.DEFAULT_PORT);
            debugHttpServer.start();
            setHttpEnabledPref(true);
            log(LogStore.CAT_GENERAL, "HTTP log server started on port " + DebugHttpServer.DEFAULT_PORT);
            return true;
        } catch (Exception e) {
            log(LogStore.CAT_GENERAL, "HTTP log server start failed: " + e.getMessage());
            Log.w(TAG, "HTTP server start failed", e);
            debugHttpServer = null;
            return false;
        }
    }

    public synchronized void stopHttpServer() {
        if (debugHttpServer != null) {
            try { debugHttpServer.stop(); } catch (Exception ignored) { }
            debugHttpServer = null;
            setHttpEnabledPref(false);
            log(LogStore.CAT_GENERAL, "HTTP log server stopped");
        }
    }

    public synchronized boolean isHttpServerRunning() {
        return debugHttpServer != null && debugHttpServer.isAlive();
    }

    public int getHttpPort() { return DebugHttpServer.DEFAULT_PORT; }

    public int getHrIntervalSec() {
        int v = getSharedPreferences(PREFS, MODE_PRIVATE).getInt(PREF_HR_INTERVAL_SEC, DEFAULT_HR_INTERVAL_SEC);
        return clampSensorIntervalSec(v);
    }

    public void setHrIntervalSec(int sec) {
        int clamped = clampSensorIntervalSec(sec);
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt(PREF_HR_INTERVAL_SEC, clamped).apply();
        if (sensorManagerCollector != null) sensorManagerCollector.setHrIntervalMs(clamped * 1000L);
        onLog("HR interval set to " + clamped + "s (min 30s, max 24h; sampling window applies to HR/SpO2)");
    }

    public int getBloodIntervalSec() {
        int v = getSharedPreferences(PREFS, MODE_PRIVATE).getInt(PREF_BLOOD_INTERVAL_SEC, DEFAULT_HR_INTERVAL_SEC);
        return clampSensorIntervalSec(v);
    }

    public void setBloodIntervalSec(int sec) {
        int clamped = clampSensorIntervalSec(sec);
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt(PREF_BLOOD_INTERVAL_SEC, clamped).apply();
        if (hSystemAssistStepCollector != null) hSystemAssistStepCollector.setIntervalSec(clamped);
        if (rawBloodOxygenCollector != null) rawBloodOxygenCollector.setIntervalSec(clamped);
        onLog("Blood/oxygen interval set to " + clamped + "s (steps unaffected)");
    }

    private void applyStoredSensorIntervals() {
        int hr = getHrIntervalSec();
        int blood = getBloodIntervalSec();
        if (sensorManagerCollector != null) sensorManagerCollector.setHrIntervalMs(hr * 1000L);
        if (hSystemAssistStepCollector != null) hSystemAssistStepCollector.setIntervalSec(blood);
        if (rawBloodOxygenCollector != null) rawBloodOxygenCollector.setIntervalSec(blood);
        log(LogStore.CAT_SENSOR, "Applied sensor intervals: hr=" + hr + "s blood=" + blood + "s (steps fixed)");
    }

    public static int clampSensorIntervalSec(int sec) {
        if (sec < MIN_SENSOR_INTERVAL_SEC) return MIN_SENSOR_INTERVAL_SEC;
        if (sec > MAX_SENSOR_INTERVAL_SEC) return MAX_SENSOR_INTERVAL_SEC;
        return sec;
    }

    public String getBloodSource() {
        String v = getSharedPreferences(PREFS, MODE_PRIVATE).getString(PREF_BLOOD_SOURCE, BLOOD_SOURCE_HSYSTEMASSIST);
        if (BLOOD_SOURCE_RAW.equalsIgnoreCase(v)) return BLOOD_SOURCE_RAW;
        return BLOOD_SOURCE_HSYSTEMASSIST;
    }

    public void setBloodSource(String source) {
        String normalized = BLOOD_SOURCE_RAW.equalsIgnoreCase(source) ? BLOOD_SOURCE_RAW : BLOOD_SOURCE_HSYSTEMASSIST;
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(PREF_BLOOD_SOURCE, normalized).apply();
        log(LogStore.CAT_SENSOR, "Blood source set: " + normalized);
        applyBloodSource(normalized);
        sendHelloAndCaps();
    }



    private void applyBloodSource(String normalized) {
        // HSystemAssistStepCollector keeps running for steps; it skips blood when raw is selected.
        if (hSystemAssistStepCollector != null) {
            try { hSystemAssistStepCollector.requestRefresh(); } catch (Exception ignored) { }
        }
        if (rawBloodOxygenCollector != null) {
            try { rawBloodOxygenCollector.stop(); } catch (Exception ignored) { }
            if (BLOOD_SOURCE_RAW.equals(normalized)) {
                try { rawBloodOxygenCollector.start(); } catch (Exception ignored) { }
                try { rawBloodOxygenCollector.requestRefresh(); } catch (Exception ignored) { }
            }
        }
    }

    public void sendHelloAndCaps() {
        io.execute(() -> {
            try {
                nusGattServer.send(ProtocolCodec.hello("Gadgetbridge Watch", "H20/M99", BuildConfig.VERSION_NAME));
                nusGattServer.send(ProtocolCodec.caps(buildCapsJson()));
            } catch (Exception e) {
                Log.w(TAG, "hello/caps send failed", e);
            }
        });
    }

    private JSONObject buildSensorIntervalsJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("hr_interval_sec", getHrIntervalSec());
            o.put("blood_interval_sec", getBloodIntervalSec());
            o.put("steps_interval_sec", JSONObject.NULL); // steps excluded from long-interval config
            o.put("min_interval_sec", MIN_SENSOR_INTERVAL_SEC);
            o.put("max_interval_sec", MAX_SENSOR_INTERVAL_SEC);
        } catch (Exception ignored) { }
        return o;
    }

    private JSONObject buildFeaturesJson() {
        JSONObject f = new JSONObject();
        try {
            f.put("notifications", true);
            f.put("music_info", true);
            f.put("music_state", true);
            f.put("music_cmd", true);
            f.put("set_weather", true); // received, persisted, displayed in WeatherActivity
            f.put("set_navigation", true); // received, persisted, displayed in NavigationActivity
            f.put("find_device", true);
            f.put("device_found", true);
            f.put("time_sync", "ack_only"); // no privileged system clock set
            f.put("notification_dismiss", true);
            f.put("alarm_sync", true);
            f.put("reminder_sync", "receive_store_list");
            f.put("calendar_sync", "receive_store_list");
        } catch (Exception ignored) { }
        return f;
    }

    public JSONObject getFeaturesJson() {
        return buildFeaturesJson();
    }

    private JSONObject buildCapsJson() throws Exception {
        JSONObject caps = sensorRegistry != null
                ? sensorRegistry.buildCapsPayload("Gadgetbridge Watch", "H20/M99", BuildConfig.VERSION_NAME)
                : new JSONObject();
        caps.put("version_code", BuildConfig.VERSION_CODE);
        caps.put("protocol_version", Envelope.VERSION);
        caps.put("sensor_intervals", buildSensorIntervalsJson());
        caps.put("features", buildFeaturesJson());
        return caps;
    }

    public JSONObject getLastMusicInfo() { return lastMusicInfo; }
    public JSONObject getLastMusicState() { return lastMusicState; }
    public JSONObject getLastWeatherPayload() { return lastWeatherPayload; }
    public JSONObject getLastNavigationPayload() { return lastNavigationPayload; }
    public JSONObject getLastAlarmSyncPayload() { return lastAlarmSyncPayload; }
    public JSONObject getLastAlarmSyncStatus() { return lastAlarmSyncStatus; }
    public JSONObject getLastReminderSyncPayload() { return lastReminderSyncPayload; }
    public JSONObject getLastCalendarSyncPayload() { return lastCalendarSyncPayload; }
    public boolean isFindDeviceActive() { return findDeviceActive; }
    public JSONObject getLastTimeSyncStatus() { return lastTimeSyncStatus; }
    public long getLastWeatherReceivedTs() {
        return getSharedPreferences(PREFS, MODE_PRIVATE).getLong(PREF_LAST_WEATHER_TS, 0L);
    }
    public long getLastNavigationReceivedTs() {
        return getSharedPreferences(PREFS, MODE_PRIVATE).getLong(PREF_LAST_NAVIGATION_TS, 0L);
    }

    public boolean sendMusicCmdToPhone(String action, JSONObject extra) {
        try {
            nusGattServer.send(ProtocolCodec.musicCmd(action, extra));
            log(LogStore.CAT_GENERAL, "music_cmd sent: " + action);
            return true;
        } catch (Exception e) {
            log(LogStore.CAT_GENERAL, "music_cmd send failed: " + e.getMessage());
            return false;
        }
    }

    public boolean sendNotificationDismissToPhone(int id, String action) {
        try {
            nusGattServer.send(ProtocolCodec.notificationDismiss(id, action));
            log(LogStore.CAT_NOTIFICATION, "notification_dismiss sent id=" + id + " action=" + action);
            return true;
        } catch (Exception e) {
            log(LogStore.CAT_NOTIFICATION, "notification_dismiss send failed: " + e.getMessage());
            return false;
        }
    }

    public RawStepProbe.ProbeResult getLastStepsProbeResult() { return lastStepsProbeResult; }

    public VendorStepSourceProbe.ProbeResult getLastStepSourcesProbeResult() { return lastStepSourcesProbeResult; }

    /**
     * Best-effort vendor/framework step source probe (reflection on vendor classes, hsystemassist binder,
     * /data/system/steps readability). No root, no device modification, no fake data.
     * Emits a clearly-sourced SensorReading only when a real numeric value is obtained from a safe read.
     */
    public void probeStepSources() {
        log(LogStore.CAT_STEPS, "VendorStepSourceProbe: manual probe requested");
        io.execute(() -> {
            try {
                VendorStepSourceProbe.ProbeResult r = VendorStepSourceProbe.probe(getApplicationContext());
                lastStepSourcesProbeResult = r;
                if (r != null && r.detectedValue != null) {
                    SensorReading reading = new SensorReading();
                    reading.sensor = "steps";
                    reading.ts = System.currentTimeMillis();
                    reading.valueNum = r.detectedValue;
                    reading.unit = "count";
                    reading.accuracy = "unknown";
                    // Use clearly-sourced origin: vendor_reflection or hsystemassist
                    reading.source = r.detectedSource != null ? r.detectedSource : "vendor_reflection";
                    reading.quality = "ok";
                    try {
                        JSONObject raw = new JSONObject();
                        raw.put("probe", "vendor_step_sources");
                        raw.put("detectedSource", r.detectedSource);
                        raw.put("detectedDetail", r.detectedDetail);
                        raw.put("detectedValue", r.detectedValue);
                        reading.raw = raw;
                    } catch (Exception ignored) { }
                    log(LogStore.CAT_STEPS, "VendorStepSourceProbe: emitting real reading value=" + r.detectedValue
                            + " source=" + reading.source + " detail=" + r.detectedDetail);
                    onReading(reading);
                } else {
                    log(LogStore.CAT_STEPS, "VendorStepSourceProbe: no real step value obtained from safe sources; no reading emitted");
                }
            } catch (Exception e) {
                log(LogStore.CAT_STEPS, "VendorStepSourceProbe: failed: " + e.getMessage());
                Log.w(TAG, "probeStepSources failed", e);
            }
        });
    }

    /**
     * Best-effort raw step probe (SensorManager name/stringType/vendor scan + sysfs/proc read-only scan).
     * Never fabricates values. Emits a clearly-sourced reading only if a real numeric value is detected.
     */
    public void probeSteps() {
        log(LogStore.CAT_STEPS, "RawStepProbe: manual probe requested");
        io.execute(() -> {
            try {
                RawStepProbe.ProbeResult r = RawStepProbe.probe(getApplicationContext());
                lastStepsProbeResult = r;
                if (r != null && r.detectedValue != null) {
                    SensorReading reading = new SensorReading();
                    reading.sensor = "steps";
                    reading.ts = System.currentTimeMillis();
                    reading.valueNum = r.detectedValue;
                    reading.unit = "count";
                    reading.accuracy = "unknown";
                    reading.source = r.detectedSource != null ? r.detectedSource : "raw_sysfs_probe";
                    reading.quality = "ok";
                    try {
                        JSONObject raw = new JSONObject();
                        raw.put("probe", "raw_sysfs_probe");
                        raw.put("path", r.detectedPath);
                        raw.put("detectedValue", r.detectedValue);
                        reading.raw = raw;
                    } catch (Exception ignored) { }
                    log(LogStore.CAT_STEPS, "RawStepProbe: emitting real reading value=" + r.detectedValue
                            + " source=" + reading.source);
                    onReading(reading);
                } else {
                    log(LogStore.CAT_STEPS, "RawStepProbe: no confident real step value detected; no reading emitted");
                }
            } catch (Exception e) {
                log(LogStore.CAT_STEPS, "RawStepProbe: failed: " + e.getMessage());
                Log.w(TAG, "probeSteps failed", e);
            }
        });
    }

    /**
     * Best-effort refresh of all sensor/collector data and service capabilities.
     * Safe to call from any thread; work is dispatched to the service IO executor.
     */
    public void refreshAll() {
        onLog("RefreshAll: user-triggered refresh started");
        io.execute(() -> {
            try {
                onLog("RefreshAll: sending hello/caps");
                nusGattServer.send(ProtocolCodec.hello("Gadgetbridge Watch", "H20/M99", BuildConfig.VERSION_NAME));
                nusGattServer.send(ProtocolCodec.caps(buildCapsJson()));
                onLog("RefreshAll: hello/caps sent");
            } catch (Exception e) {
                onLog("RefreshAll: hello/caps failed: " + e.getMessage());
                Log.w(TAG, "RefreshAll hello/caps failed", e);
            }

            if (sensorRegistry == null) {
                onLog("RefreshAll: sensor registry unavailable");
                return;
            }

            for (SensorCollector collector : sensorRegistry.getCollectors()) {
                String name = collector != null ? collector.getClass().getSimpleName() : "null";
                try {
                    if (collector == null) {
                        onLog("RefreshAll: skipping null collector");
                        continue;
                    }
                    onLog("RefreshAll: refreshing " + name);
                    collector.requestRefresh();
                } catch (Exception e) {
                    onLog("RefreshAll: " + name + " refresh failed: " + e.getMessage());
                    Log.w(TAG, "RefreshAll collector failed: " + name, e);
                }
            }
            onLog("RefreshAll: completed (best-effort)");
        });
    }

    private static String categoryForSensor(String sensor) {
        if ("steps".equals(sensor)) return LogStore.CAT_STEPS;
        if ("heart_rate".equals(sensor)) return LogStore.CAT_HEART_RATE;
        if ("hsystem_heart_rate".equals(sensor)) return LogStore.CAT_HEART_RATE;
        if ("blood".equals(sensor)) return LogStore.CAT_SENSOR;
        if ("battery".equals(sensor)) return LogStore.CAT_BATTERY;
        if ("activity".equals(sensor)) return LogStore.CAT_ACTIVITY;
        if ("sleep".equals(sensor)) return LogStore.CAT_SLEEP;
        if ("light".equals(sensor)) return LogStore.CAT_LIGHT;
        if ("proximity".equals(sensor)) return LogStore.CAT_PROXIMITY;
        if ("rotary_encoder".equals(sensor)) return LogStore.CAT_ROTARY;
        if ("accelerometer".equals(sensor)) return LogStore.CAT_SENSOR;
        if ("gyroscope".equals(sensor)) return LogStore.CAT_SENSOR;
        return LogStore.CAT_GENERAL;
    }

    private void rescheduleEnabledAlarms() {
        io.execute(() -> {
            try {
                List<AlarmEntity> alarms = db.watchDao().getEnabledAlarms();
                log(LogStore.CAT_ALARM, "Rescheduling enabled alarms on service start: count=" + alarms.size());
                for (AlarmEntity a : alarms) {
                    AlarmScheduler.schedule(this, a);
                }
            } catch (Exception e) {
                log(LogStore.CAT_ALARM, "Alarm reschedule failed: " + e.getMessage());
                Log.w(TAG, "Alarm reschedule failed", e);
            }
        });
    }

    private void loadPersistedExtensionState() {
        try {
            String weatherJson = getSharedPreferences(PREFS, MODE_PRIVATE).getString(PREF_LAST_WEATHER_JSON, null);
            if (weatherJson != null && !weatherJson.trim().isEmpty()) {
                lastWeatherPayload = new JSONObject(weatherJson);
                log(LogStore.CAT_GENERAL, "Loaded persisted weather payload");
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed to load persisted weather", e);
        }
        try {
            String navJson = getSharedPreferences(PREFS, MODE_PRIVATE).getString(PREF_LAST_NAVIGATION_JSON, null);
            if (navJson != null && !navJson.trim().isEmpty()) {
                lastNavigationPayload = new JSONObject(navJson);
                log(LogStore.CAT_GENERAL, "Loaded persisted navigation payload");
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed to load persisted navigation", e);
        }
        try {
            String tsJson = getSharedPreferences(PREFS, MODE_PRIVATE).getString(PREF_LAST_TIME_SYNC_JSON, null);
            if (tsJson != null && !tsJson.trim().isEmpty()) {
                lastTimeSyncStatus = new JSONObject(tsJson);
                log(LogStore.CAT_GENERAL, "Loaded persisted time sync status");
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed to load persisted time sync status", e);
        }
    }

    private void persistWeatherPayload(JSONObject payload) {
        try {
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putString(PREF_LAST_WEATHER_JSON, payload != null ? payload.toString() : null)
                    .putLong(PREF_LAST_WEATHER_TS, System.currentTimeMillis())
                    .apply();
        } catch (Exception e) {
            Log.w(TAG, "Failed to persist weather", e);
        }
    }

    private void persistNavigationPayload(JSONObject payload) {
        try {
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putString(PREF_LAST_NAVIGATION_JSON, payload != null ? payload.toString() : null)
                    .putLong(PREF_LAST_NAVIGATION_TS, System.currentTimeMillis())
                    .apply();
        } catch (Exception e) {
            Log.w(TAG, "Failed to persist navigation", e);
        }
    }

    private String summarizeNavigation(JSONObject p) {
        if (p == null) return "null";
        String instruction = p.optString("instruction", "");
        String distance = p.optString("distance_to_turn", "");
        return (instruction.isEmpty() ? "(no instruction)" : instruction)
                + (distance.isEmpty() ? "" : " [" + distance + "]");
    }

    private void showNavigationNotification(JSONObject payload) {
        try {
            final String channelId = "gbw_navigation";
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                NotificationChannel ch = new NotificationChannel(channelId, "Navigation",
                        NotificationManager.IMPORTANCE_DEFAULT);
                ch.setDescription("Turn-by-turn navigation from phone");
                nm.createNotificationChannel(ch);
            }

            String instruction = payload != null ? payload.optString("instruction", "") : "";
            String distance = payload != null ? payload.optString("distance_to_turn", "") : "";
            String eta = payload != null ? payload.optString("eta", "") : "";
            String targetDist = payload != null ? payload.optString("distance_to_target", "") : "";
            String title = instruction != null && !instruction.trim().isEmpty() ? instruction.trim() : "Navigation";
            StringBuilder body = new StringBuilder();
            if (distance != null && !distance.trim().isEmpty()) body.append("Turn: ").append(distance.trim());
            if (eta != null && !eta.trim().isEmpty()) {
                if (body.length() > 0) body.append(" • ");
                body.append("ETA ").append(eta.trim());
            }
            if (targetDist != null && !targetDist.trim().isEmpty()) {
                if (body.length() > 0) body.append(" • ");
                body.append("Dest ").append(targetDist.trim());
            }
            if (body.length() == 0) body.append("Navigation update received");

            Intent intent = new Intent(this, com.m99.customwatchapp.navigation.NavigationActivity.class);
            intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
            PendingIntent pi = PendingIntent.getActivity(this, 3101, intent, flags);

            Notification n = new NotificationCompat.Builder(this, channelId)
                    .setSmallIcon(android.R.drawable.ic_menu_directions)
                    .setContentTitle(title)
                    .setContentText(body.toString())
                    .setStyle(new NotificationCompat.BigTextStyle().bigText(body.toString()))
                    .setContentIntent(pi)
                    .setOnlyAlertOnce(true)
                    .setAutoCancel(false)
                    .build();
            nm.notify(3101, n);
        } catch (Exception e) {
            Log.w(TAG, "showNavigationNotification failed", e);
        }
    }

    private void persistTimeSyncStatus(JSONObject status) {
        try {
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putString(PREF_LAST_TIME_SYNC_JSON, status != null ? status.toString() : null)
                    .apply();
        } catch (Exception e) {
            Log.w(TAG, "Failed to persist time sync status", e);
        }
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID, "Gadgetbridge Watch", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("BLE sync and sensor collection");
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(channel);
        }
    }

    private Notification buildNotification(String text) {
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("Gadgetbridge Watch")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setOngoing(true)
                .build();
    }
}
