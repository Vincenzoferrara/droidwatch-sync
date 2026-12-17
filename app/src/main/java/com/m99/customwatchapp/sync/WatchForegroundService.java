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

import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.view.KeyEvent;

import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.view.KeyEvent;

import androidx.core.app.NotificationCompat;

import com.m99.customwatchapp.alarms.AlarmScheduler;
import com.m99.customwatchapp.banglejs.BangleJsCompat;
import com.m99.customwatchapp.ble.NusGattServer;
import com.m99.customwatchapp.db.ActivitySessionEntity;
import com.m99.customwatchapp.db.AlarmEntity;
import com.m99.customwatchapp.db.CalendarEventEntity;
import com.m99.customwatchapp.db.ContactEntity;
import com.m99.customwatchapp.db.LoyaltyCardEntity;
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

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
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
    public static final String ACTION_MEDIA_PLAYPAUSE = "com.m99.customwatchapp.action.MEDIA_PLAYPAUSE";
    public static final String ACTION_MEDIA_NEXT = "com.m99.customwatchapp.action.MEDIA_NEXT";
    public static final String ACTION_MEDIA_PREV = "com.m99.customwatchapp.action.MEDIA_PREV";
    public static final String PREF_ALARM_CLOCK_COMPONENT = "alarm_clock_component"; // package/class or "auto"
    public static final String PREF_ALARM_SYNC_MODE = "alarm_sync_mode"; // intent | clock_provider
    public static final String ALARM_SYNC_MODE_INTENT = "intent";
    public static final String ALARM_SYNC_MODE_CLOCK_PROVIDER = "clock_provider";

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
    private BangleJsCompat bangleJsCompat;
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
    private volatile Double lastPhoneVolume;
    private volatile JSONObject lastWeatherPayload;
    private volatile JSONObject lastNavigationPayload;
    private volatile JSONObject lastAlarmSyncPayload;
    private volatile JSONObject lastAlarmSyncStatus;
    private volatile JSONObject lastReminderSyncPayload;
    private volatile JSONObject lastCalendarSyncPayload;
    private volatile JSONObject lastLoyaltyCardsPayload;
    private volatile boolean findDeviceActive = false;
    private volatile JSONObject lastTimeSyncStatus;
    private volatile org.json.JSONArray lastCannedMessagesPayload;
    private volatile long lastCannedMessagesTs = 0L;
    private volatile int lastBangleHr = 0;
    private volatile int lastBangleSteps = 0;
    private volatile boolean bangleRealtimeHrm = false;
    private volatile boolean bangleRealtimeStep = false;
    private volatile long lastBangleStoredActMs = 0;
    private static final long BANGLE_STORED_ACT_INTERVAL_MS = 60_000L;
    // GB/Bangle "act.stp" is a per-sample delta (GB sums samples). Our vendor step source is a
    // cumulative daily counter, so convert to delta for stored (rt=0) samples to avoid inflation.
    private volatile int lastBangleStoredStepsCumulative = 0;
    private volatile long lastBangleStoredStepsDay = Long.MIN_VALUE;

    // actfetch (activity history export) runs on its own thread so it cannot starve sensor writes.
    private final ExecutorService actFetchExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "gbw-actfetch");
        t.setDaemon(true);
        return t;
    });
    private final java.util.concurrent.atomic.AtomicBoolean actFetchActive =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private final java.util.concurrent.atomic.AtomicBoolean actFetchCancel =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private final ExecutorService recFetchExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "gbw-recfetch");
        t.setDaemon(true);
        return t;
    });
    /** recorder log id -> activity session, rebuilt on every listRecs request. */
    private final java.util.concurrent.ConcurrentHashMap<String, com.m99.customwatchapp.db.ActivitySessionEntity>
            recSessions = new java.util.concurrent.ConcurrentHashMap<>();

    // MediaSession so Android system media buttons (including Bangle.js Music app button events
    // routed by the watch OS) can control playback on this watch.
    private MediaSession mediaSession;
    private volatile long lastMediaButtonSentMs = 0L;

    private static final String PREF_LAST_WEATHER_JSON = "last_weather_json";
    private static final String PREF_LAST_WEATHER_TS = "last_weather_received_ts";
    private static final String PREF_LAST_NAVIGATION_JSON = "last_navigation_json";
    private static final String PREF_LAST_NAVIGATION_TS = "last_navigation_received_ts";
    private static final String PREF_LAST_TIME_SYNC_JSON = "last_time_sync_status_json";
    private static final String PREF_LAST_CANNED_JSON = "bangle_canned_messages_json";
    private static final String PREF_LAST_CANNED_TS = "bangle_canned_messages_ts";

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
        startForeground(NOTIF_ID, buildNotification("droidwatch-sync running"));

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
        // Non-native/vendor integrations are device-specific (e.g. M99/H20 steps via hsystemassist app/service).
        if (com.m99.customwatchapp.device.M99WatchSupport.supportsVendorHsystemAssistSteps()) {
            hSystemAssistStepCollector = new HSystemAssistStepCollector(this, this);
            sensorRegistry.register(hSystemAssistStepCollector);
        } else {
            log(LogStore.CAT_STEPS, "M99/H20 vendor step collector skipped for this device");
        }
        if (com.m99.customwatchapp.device.M99WatchSupport.supportsVendorRawSpo2SysfsProbe()) {
            rawBloodOxygenCollector = new RawBloodOxygenCollector(this, this);
            sensorRegistry.register(rawBloodOxygenCollector);
        } else {
            log(LogStore.CAT_SENSOR, "M99/H20 raw SpO2 sysfs probe skipped for this device");
        }
        sensorRegistry.register(sleepCollector);
        sensorRegistry.register(activityCollector);

        applyStoredSensorIntervals();

        nusGattServer = new NusGattServer(this, this);
        syncManager = new SyncManager(db.watchDao(), nusGattServer);
        bangleJsCompat = new BangleJsCompat(nusGattServer::sendRaw, new BangleCompatBridge());
        // Bangle.js-only mode: do not wire custom JSON envelope ProtocolHandler.
        nusGattServer.setBangleJsCompat(bangleJsCompat);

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
        initMediaSession();
        Log.i(TAG, "Service created, bleStarted=" + bleStarted);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null) {
            String action = intent.getAction();
            if (ACTION_REFRESH.equals(action)) {
                log(LogStore.CAT_GENERAL, "Received ACTION_REFRESH intent");
                refreshAll();
            } else if (Intent.ACTION_MEDIA_BUTTON.equals(action)) {
                log(LogStore.CAT_GENERAL, "Received ACTION_MEDIA_BUTTON intent");
                handleMediaButtonIntent(intent);
            } else if ("com.m99.customwatchapp.action.MEDIA_BUTTON_TEST".equals(action)) {
                String cmd = intent.getStringExtra("cmd");
                if (cmd == null) cmd = "playpause";
                boolean ok = simulateMediaButtonAction(cmd);
                log(LogStore.CAT_GENERAL, "MEDIA_BUTTON_TEST cmd=" + cmd + " ok=" + ok);
            } else if (ACTION_MEDIA_PLAYPAUSE.equals(action)) {
                log(LogStore.CAT_GENERAL, "Notification action: playpause");
                sendMusicCmdToPhone("playpause", null);
                updateMusicNotification();
            } else if (ACTION_MEDIA_NEXT.equals(action)) {
                log(LogStore.CAT_GENERAL, "Notification action: next");
                sendMusicCmdToPhone("next", null);
            } else if (ACTION_MEDIA_PREV.equals(action)) {
                log(LogStore.CAT_GENERAL, "Notification action: previous");
                sendMusicCmdToPhone("previous", null);
            }
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        try { releaseMediaSession(); } catch (Exception ignored) { }
        try { stopHttpServer(); } catch (Exception ignored) { }
        try { sensorRegistry.stopAll(); } catch (Exception ignored) { }
        try { nusGattServer.stop(); } catch (Exception ignored) { }
        try { syncManager.shutdown(); } catch (Exception ignored) { }
        actFetchCancel.set(true);
        actFetchExecutor.shutdownNow();
        recFetchExecutor.shutdownNow();
        recSessions.clear();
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
        int providerUpserts = 0;
        int providerDeletes = 0;
        int providerErrors = 0;
        boolean clockProviderMode = isClockProviderMode();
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
                boolean prevEnabled = !isNew && a.enabled;
                int prevHour = a.hour;
                int prevMinute = a.minute;
                int prevDaysMask = a.daysMask;
                String prevLabel = a.label;
                int prevSnoozeMinutes = a.snoozeMinutes;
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

                boolean changed = isNew
                        || prevEnabled != a.enabled
                        || prevHour != a.hour
                        || prevMinute != a.minute
                        || prevDaysMask != a.daysMask
                        || prevSnoozeMinutes != a.snoozeMinutes
                        || (prevLabel == null ? a.label != null : !prevLabel.equals(a.label));

                // Persist locally first (source of truth for GB-managed sync state).
                if (isNew) {
                    long id = db.watchDao().insertAlarm(a);
                    a.id = id;
                } else {
                    db.watchDao().updateAlarm(a);
                }

                if (clockProviderMode) {
                    if (changed || a.clockProviderId == null) {
                        try {
                            Long providerId = com.m99.customwatchapp.alarms.ClockProviderAlarmClient.upsertAlarm(this, a);
                            if (providerId != null && !providerId.equals(a.clockProviderId)) {
                                a.clockProviderId = providerId;
                                db.watchDao().updateAlarm(a);
                            }
                            providerUpserts++;
                            log(LogStore.CAT_ALARM, "alarm_sync(clock_provider): upserted gbPosition=" + a.gbPosition
                                    + " providerId=" + a.clockProviderId + " enabled=" + a.enabled);
                        } catch (Exception e) {
                            providerErrors++;
                            log(LogStore.CAT_ALARM, "alarm_sync(clock_provider): upsert failed gbPosition=" + a.gbPosition + ": " + e.getMessage());
                        }
                    } else {
                        log(LogStore.CAT_ALARM, "alarm_sync(clock_provider): unchanged, skipping provider write gbPosition=" + a.gbPosition);
                    }
                } else {
                    if (a.enabled && changed) {
                        // Stagger system clock intents: some clock apps drop rapid-fire SET_ALARM requests.
                        final com.m99.customwatchapp.db.AlarmEntity alarmToSet = a;
                        final int delayMs = upserted * 1500;
                        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> setSystemAlarm(alarmToSet), delayMs);
                    } else if (a.enabled) {
                        log(LogStore.CAT_ALARM, "alarm_sync: unchanged enabled alarm, skipping SET_ALARM gbPosition=" + a.gbPosition);
                    } else {
                        log(LogStore.CAT_ALARM, "alarm_sync: disable/delete not supported by standard AlarmClock intent; gbPosition=" + a.gbPosition);
                    }
                }
                upserted++;
            }

            List<AlarmEntity> gbManaged = db.watchDao().getGbManagedAlarms();
            for (AlarmEntity managed : gbManaged) {
                if (managed.gbPosition == null) continue;
                if (!seenPositions.contains(managed.gbPosition)) {
                    if (clockProviderMode) {
                        try {
                            com.m99.customwatchapp.alarms.ClockProviderAlarmClient.deleteAlarm(this, managed);
                            providerDeletes++;
                            log(LogStore.CAT_ALARM, "alarm_sync(clock_provider): deleted provider alarm for gbPosition=" + managed.gbPosition
                                    + " providerId=" + managed.clockProviderId);
                        } catch (Exception e) {
                            providerErrors++;
                            log(LogStore.CAT_ALARM, "alarm_sync(clock_provider): provider delete failed gbPosition=" + managed.gbPosition
                                    + " (local row kept for retry): " + e.getMessage());
                            continue; // keep local row so next sync can retry delete
                        }
                    } else {
                        log(LogStore.CAT_ALARM, "alarm_sync: removed gb-managed alarm from local DB (system clock delete not supported by standard intent) gbPosition=" + managed.gbPosition);
                    }
                    db.watchDao().deleteAlarmById(managed.id);
                    deleted++;
                }
            }

            JSONObject status = new JSONObject();
            status.put("ok", providerErrors == 0);
            status.put("mode", clockProviderMode ? ALARM_SYNC_MODE_CLOCK_PROVIDER : ALARM_SYNC_MODE_INTENT);
            status.put("received", alarms.length());
            status.put("upserted", upserted);
            status.put("deleted", deleted);
            status.put("skipped", skipped);
            status.put("providerUpserts", providerUpserts);
            status.put("providerDeletes", providerDeletes);
            status.put("providerErrors", providerErrors);
            status.put("gbManagedCount", db.watchDao().getGbManagedAlarms().size());
            status.put("ts", System.currentTimeMillis());
            lastAlarmSyncStatus = status;
            log(LogStore.CAT_ALARM, "alarm_sync applied: mode=" + (clockProviderMode ? ALARM_SYNC_MODE_CLOCK_PROVIDER : ALARM_SYNC_MODE_INTENT)
                    + " received=" + alarms.length() + " upserted=" + upserted + " deleted=" + deleted
                    + " skipped=" + skipped + " providerErrors=" + providerErrors);
            if (clockProviderMode && providerErrors > 0) {
                return ProtocolHandler.ProtocolResult.error("alarm_sync_provider_error",
                        "Clock provider sync had errors (" + providerErrors + "). Check alarm logs/provider permission.");
            }
            return ProtocolHandler.ProtocolResult.ok(status);
        } catch (Exception e) {
            Log.w(TAG, "alarm_sync failed", e);
            log(LogStore.CAT_ALARM, "alarm_sync failed: " + e.getMessage());
            try {
                JSONObject status = new JSONObject();
                status.put("ok", false);
                status.put("mode", clockProviderMode ? ALARM_SYNC_MODE_CLOCK_PROVIDER : ALARM_SYNC_MODE_INTENT);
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
            String pref = getPreferredAlarmClockComponent();
            java.util.List<android.content.pm.ResolveInfo> handlers = listAlarmClockApps();
            android.content.ComponentName chosen = null;
            if (pref != null && !"auto".equals(pref)) {
                try { chosen = android.content.ComponentName.unflattenFromString(pref); } catch (Exception ignored) {}
            }
            if (chosen == null && handlers != null && handlers.size() > 1 && (pref == null || "auto".equals(pref))) {
                log(LogStore.CAT_ALARM, "alarm_sync: multiple clock apps found, asking user to choose");
                android.content.Intent ask = new android.content.Intent(this, com.m99.customwatchapp.alarms.AlarmClockChooserActivity.class);
                ask.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(ask);
                return;
            }
            if (chosen == null && handlers != null && !handlers.isEmpty()) {
                // Prefer modified Clock debug app by default when present (resolve real SET_ALARM handler).
                String[] preferredPkgs = new String[] {"com.best.deskclock.debug", "com.best.deskclock"};
                for (String pkg : preferredPkgs) {
                    for (android.content.pm.ResolveInfo ri : handlers) {
                        if (ri.activityInfo != null && pkg.equals(ri.activityInfo.packageName)) {
                            chosen = new android.content.ComponentName(ri.activityInfo.packageName, ri.activityInfo.name);
                            break;
                        }
                    }
                    if (chosen != null) break;
                }
                if (chosen == null) {
                    android.content.pm.ResolveInfo ri = handlers.get(0);
                    if (ri.activityInfo != null) {
                        chosen = new android.content.ComponentName(ri.activityInfo.packageName, ri.activityInfo.name);
                    }
                }
            }
            boolean sent = false;
            if (chosen != null) {
                try {
                    android.content.Intent targeted = new android.content.Intent(i).setComponent(chosen);
                    startActivity(targeted);
                    sent = true;
                    log(LogStore.CAT_ALARM, "alarm_sync: SET_ALARM sent via " + chosen.flattenToShortString() + " gbPosition=" + a.gbPosition + " " + a.hour + ":" + String.format("%02d", a.minute) + " enabled=" + a.enabled);
                } catch (Exception e) {
                    log(LogStore.CAT_ALARM, "alarm_sync: preferred clock failed " + chosen + ": " + e.getMessage());
                }
            }
            if (!sent) {
                startActivity(i);
                log(LogStore.CAT_ALARM, "alarm_sync: SET_ALARM sent (default handler) gbPosition=" + a.gbPosition + " " + a.hour + ":" + String.format("%02d", a.minute) + " enabled=" + a.enabled);
            }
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
            String msgType = payload != null ? optStringOrNull(payload, "t") : null;
            JSONObject eventObj = payload != null ? payload.optJSONObject("event") : null;
            String eventId = optIdString(payload, "id", "event_id");
            String type = normalizeCalendarType(payload != null ? optStringOrNull(payload, "type") : null);

            if (eventObj != null) {
                if (eventId == null) eventId = optIdString(eventObj, "id", "event_id");
                if (type == null) type = normalizeCalendarType(optStringOrNull(eventObj, "type"));
            }

            boolean isDelete = "delete".equalsIgnoreCase(action) || "remove".equalsIgnoreCase(action)
                    || "calendar-".equalsIgnoreCase(msgType);
            if (isDelete) {
                if (eventId != null && !eventId.trim().isEmpty()) {
                    deleted = db.watchDao().deleteCalendarEventRobust(eventId, type);
                    if (deleted <= 0) {
                        // Best-effort feedback: robust method may not know count for typed delete.
                        deleted = db.watchDao().getCalendarEventByEventIdAnyType(eventId) == null ? 1 : 0;
                    }
                    log(LogStore.CAT_GENERAL, "calendar_sync delete eventId=" + eventId + " type=" + type + " deleted=" + deleted);
                } else {
                    log(LogStore.CAT_GENERAL, "calendar_sync delete missing event id payload=" + safeJsonKeys(payload));
                }
                return ProtocolHandler.ProtocolResult.ok(new JSONObject().put("deleted", deleted));
            }

            // Default/add/upsert: persist event if present
            if (eventObj == null && payload != null) {
                // Some implementations may send event fields at top-level
                if (payload.has("title") || payload.has("summary") || payload.has("start") || payload.has("startTs")
                        || payload.has("timestamp") || payload.has("begin") || eventId != null) {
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
                if (e.location == null) e.location = optStringOrNull(eventObj, "calName");
                e.startTs = normalizeEventTs(optLongObj(eventObj, "startTs", "start", "begin", "timestamp", "ts", "t"));
                e.endTs = normalizeEventTs(optLongObj(eventObj, "endTs", "end", "finish", "end_timestamp"));
                Long durationSec = optLongObj(eventObj, "durationInSeconds", "duration_seconds", "durationSec");
                if (e.endTs == null && e.startTs != null && durationSec != null && durationSec > 0) {
                    e.endTs = e.startTs + (durationSec * 1000L);
                }
                if (eventObj.has("allDay") && !eventObj.isNull("allDay")) e.allDay = eventObj.optBoolean("allDay");
                if (e.allDay == null && eventObj.has("allday") && !eventObj.isNull("allday")) e.allDay = eventObj.optBoolean("allday");
                e.rawJson = eventObj.toString();
                e.updatedTs = System.currentTimeMillis();
                db.watchDao().upsertCalendarEventByEventId(e);
                stored = 1;
                log(LogStore.CAT_GENERAL, "calendar_sync stored eventId=" + e.eventId + " type=" + e.type + " title=" + e.title);
            } else {
                log(LogStore.CAT_GENERAL, "calendar_sync received: no event payload keys=" + safeJsonKeys(payload));
            }
            return ProtocolHandler.ProtocolResult.ok(new JSONObject().put("stored", stored).put("deleted", deleted));
        } catch (Exception e) {
            Log.w(TAG, "calendar_sync failed", e);
            log(LogStore.CAT_GENERAL, "calendar_sync failed: " + e.getMessage());
            return ProtocolHandler.ProtocolResult.error("calendar_sync_failed", e.getMessage());
        }
    }

    private static String optIdString(JSONObject obj, String... keys) {
        if (obj == null || keys == null) return null;
        for (String k : keys) {
            if (k == null || !obj.has(k) || obj.isNull(k)) continue;
            Object v = obj.opt(k);
            if (v == null) continue;
            String s = String.valueOf(v).trim();
            if (!s.isEmpty() && !"null".equalsIgnoreCase(s)) return s;
        }
        return null;
    }

    private static String normalizeCalendarType(String type) {
        if (type == null) return null;
        String t = type.trim();
        return t.isEmpty() ? null : t;
    }

    private static Long normalizeEventTs(Long ts) {
        if (ts == null || ts <= 0) return ts;
        // Bangle/Gadgetbridge calendar timestamps are often seconds; local DB/UI expect epoch millis.
        if (ts < 100_000_000_000L) return ts * 1000L;
        return ts;
    }

    private static String safeJsonKeys(JSONObject obj) {
        if (obj == null) return "null";
        try {
            StringBuilder sb = new StringBuilder();
            java.util.Iterator<String> it = obj.keys();
            int n = 0;
            while (it.hasNext() && n < 12) {
                if (sb.length() > 0) sb.append(',');
                sb.append(it.next());
                n++;
            }
            return sb.toString();
        } catch (Exception e) {
            return "?";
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
        // Bangle.js-only mode: no custom device_found envelope.
        log(LogStore.CAT_GENERAL, "device_found(" + found + ") suppressed (custom protocol removed; Bangle.js-only)");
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
                // Bangle.js-only mode: realtime is exposed via Bangle act/status messages.
                sendBangleRealtimeForReading(reading);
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

    @Override
    public void onDeviceConnected(String address) {
        log(LogStore.CAT_BLE, "BLE connected: " + address + " - sending Bangle ver/status");
        sendHelloAndCaps();
    }

    @Override
    public void onDeviceDisconnected(String address) {
        // Abort an in-flight history export; BLE TX is gone.
        actFetchCancel.set(true);
    }

    public void log(String category, String message) {
        lastLog = message;
        LogStore.getInstance().add(category, message);
        Log.i(TAG, message == null ? "null" : message);
    }

    @Override
    public void onLineReceived(String line) {
        // Bangle.js-only mode: no custom-protocol detection/fallback.
    }

    /** Debug: feed a synthetic GB Bangle line through the real handler (e.g. actfetch test). */
    public boolean simulateBangleLine(String line) {
        if (line == null || bangleJsCompat == null) return false;
        bangleJsCompat.handleLine(line);
        return true;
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
        // Default ON so logs are reachable over local network for debugging.
        return getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(PREF_HTTP_ENABLED, true);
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

    public java.util.List<android.content.pm.ResolveInfo> listAlarmClockApps() {
        android.content.Intent i = new android.content.Intent(android.provider.AlarmClock.ACTION_SET_ALARM);
        return getPackageManager().queryIntentActivities(i, 0);
    }

    public String getPreferredAlarmClockComponent() {
        return getSharedPreferences(PREFS, MODE_PRIVATE).getString(PREF_ALARM_CLOCK_COMPONENT, "auto");
    }

    public void setPreferredAlarmClockComponent(String value) {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(PREF_ALARM_CLOCK_COMPONENT, value == null ? "auto" : value).apply();
        log(LogStore.CAT_ALARM, "Preferred alarm clock set to: " + value);
    }

    public String getAlarmSyncMode() {
        String v = getSharedPreferences(PREFS, MODE_PRIVATE).getString(PREF_ALARM_SYNC_MODE, ALARM_SYNC_MODE_INTENT);
        if (ALARM_SYNC_MODE_CLOCK_PROVIDER.equalsIgnoreCase(v)) return ALARM_SYNC_MODE_CLOCK_PROVIDER;
        return ALARM_SYNC_MODE_INTENT;
    }

    public void setAlarmSyncMode(String mode) {
        String normalized = ALARM_SYNC_MODE_CLOCK_PROVIDER.equalsIgnoreCase(mode)
                ? ALARM_SYNC_MODE_CLOCK_PROVIDER : ALARM_SYNC_MODE_INTENT;
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(PREF_ALARM_SYNC_MODE, normalized).apply();
        log(LogStore.CAT_ALARM, "Alarm sync mode set: " + normalized);
    }

    public boolean isClockProviderMode() {
        return ALARM_SYNC_MODE_CLOCK_PROVIDER.equals(getAlarmSyncMode());
    }

    public synchronized void resyncAlarmsToClock() {
        io.execute(() -> {
            try {
                List<com.m99.customwatchapp.db.AlarmEntity> alarms = db.watchDao().getGbManagedAlarms();
                if (isClockProviderMode()) {
                    int ok = 0;
                    int err = 0;
                    for (com.m99.customwatchapp.db.AlarmEntity a : alarms) {
                        if (a == null || !a.enabled) continue;
                        try {
                            Long providerId = com.m99.customwatchapp.alarms.ClockProviderAlarmClient.upsertAlarm(WatchForegroundService.this, a);
                            if (providerId != null && !providerId.equals(a.clockProviderId)) {
                                a.clockProviderId = providerId;
                                db.watchDao().updateAlarm(a);
                            }
                            ok++;
                        } catch (Exception e) {
                            err++;
                            log(LogStore.CAT_ALARM, "Clock provider resync failed gbPosition=" + a.gbPosition + ": " + e.getMessage());
                        }
                    }
                    log(LogStore.CAT_ALARM, "Manual alarm resync (clock_provider) ok=" + ok + " err=" + err);
                    return;
                }

                int sent = 0;
                for (com.m99.customwatchapp.db.AlarmEntity a : alarms) {
                    if (a == null || !a.enabled) continue;
                    final com.m99.customwatchapp.db.AlarmEntity aa = a;
                    final int delayMs = sent * 1500;
                    new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> setSystemAlarm(aa), delayMs);
                    sent++;
                }
                log(LogStore.CAT_ALARM, "Manual alarm resync scheduled count=" + sent + " (intent mode)");
            } catch (Exception e) {
                log(LogStore.CAT_ALARM, "Manual alarm resync failed: " + e.getMessage());
            }
        });
    }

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

    /** Send Bangle.js ver/status (GB-compatible). */
    public void sendBangleHelloStatusBestEffort() {
        io.execute(this::sendBangleHelloStatus);
    }

    /** Compatibility entry point: Bangle.js-only hello/status. */
    public void sendHelloAndCaps() {
        sendBangleHelloStatusBestEffort();
    }

    private void sendBangleHelloStatus() {
        try {
            if (bangleJsCompat == null) return;
            bangleJsCompat.sendVer(BuildConfig.VERSION_NAME, "H20/M99-Android");
            int bat = batteryCollector != null ? batteryCollector.getLastLevel() : -1;
            boolean chg = batteryCollector != null && batteryCollector.isCharging();
            if (bat < 0) {
                // fallback: read sticky battery intent
                try {
                    android.content.Intent i = registerReceiver(null, new android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED));
                    if (i != null) {
                        int level = i.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1);
                        int scale = i.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100);
                        if (level >= 0 && scale > 0) bat = Math.round((level * 100f) / scale);
                        int plugged = i.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0);
                        int status = i.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1);
                        chg = plugged != 0 || status == android.os.BatteryManager.BATTERY_STATUS_CHARGING || status == android.os.BatteryManager.BATTERY_STATUS_FULL;
                    }
                } catch (Exception ignored) {}
            }
            if (bat >= 0) {
                bangleJsCompat.sendStatus(bat, chg);
                log(LogStore.CAT_BATTERY, "Bangle status sent bat=" + bat + " chg=" + (chg ? 1 : 0));
            } else {
                log(LogStore.CAT_BATTERY, "Bangle status skipped: battery level unknown");
            }
            // Report GPS power as off (no GPS hardware/provider exposed by this app).
            bangleJsCompat.sendGpsPower(false);
        } catch (Exception e) {
            Log.w(TAG, "Bangle hello/status send failed", e);
        }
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
            f.put("canned_responses_sync", "receive_store_list");
            f.put("canned_responses_count", getLastCannedMessagesCount());
            f.put("canned_responses_last_ts", getLastCannedMessagesTs());
        } catch (Exception ignored) { }
        return f;
    }

    public JSONObject getFeaturesJson() {
        return buildFeaturesJson();
    }

    private JSONObject buildCapsJson() throws Exception {
        JSONObject caps = sensorRegistry != null
                ? sensorRegistry.buildCapsPayload("droidwatch-sync", "H20/M99", BuildConfig.VERSION_NAME)
                : new JSONObject();
        caps.put("version_code", BuildConfig.VERSION_CODE);
        caps.put("protocol_version", Envelope.VERSION);
        caps.put("sensor_intervals", buildSensorIntervalsJson());
        caps.put("features", buildFeaturesJson());
        return caps;
    }

    public JSONObject getLastMusicInfo() { return lastMusicInfo; }
    public JSONObject getLastMusicState() { return lastMusicState; }
    public Double getLastPhoneVolume() { return lastPhoneVolume; }
    public JSONObject getLastWeatherPayload() { return lastWeatherPayload; }
    public JSONObject getLastNavigationPayload() { return lastNavigationPayload; }
    public JSONObject getLastAlarmSyncPayload() { return lastAlarmSyncPayload; }
    public JSONObject getLastAlarmSyncStatus() { return lastAlarmSyncStatus; }
    public JSONObject getLastReminderSyncPayload() { return lastReminderSyncPayload; }
    public JSONObject getLastCalendarSyncPayload() { return lastCalendarSyncPayload; }
    public JSONObject getLastLoyaltyCardsPayload() { return lastLoyaltyCardsPayload; }
    public boolean isFindDeviceActive() { return findDeviceActive; }
    public JSONObject getLastTimeSyncStatus() { return lastTimeSyncStatus; }
    public org.json.JSONArray getLastCannedMessagesPayload() {
        if (lastCannedMessagesPayload != null) return lastCannedMessagesPayload;
        try {
            String json = getSharedPreferences(PREFS, MODE_PRIVATE).getString(PREF_LAST_CANNED_JSON, null);
            if (json != null && !json.trim().isEmpty()) {
                lastCannedMessagesPayload = new org.json.JSONArray(json);
                lastCannedMessagesTs = getSharedPreferences(PREFS, MODE_PRIVATE).getLong(PREF_LAST_CANNED_TS, 0L);
            }
        } catch (Exception ignored) { }
        return lastCannedMessagesPayload;
    }
    public long getLastCannedMessagesTs() {
        if (lastCannedMessagesTs > 0) return lastCannedMessagesTs;
        lastCannedMessagesTs = getSharedPreferences(PREFS, MODE_PRIVATE).getLong(PREF_LAST_CANNED_TS, 0L);
        return lastCannedMessagesTs;
    }
    public int getLastCannedMessagesCount() {
        org.json.JSONArray arr = getLastCannedMessagesPayload();
        return arr != null ? arr.length() : 0;
    }
    public long getLastWeatherReceivedTs() {
        return getSharedPreferences(PREFS, MODE_PRIVATE).getLong(PREF_LAST_WEATHER_TS, 0L);
    }
    public long getLastNavigationReceivedTs() {
        return getSharedPreferences(PREFS, MODE_PRIVATE).getLong(PREF_LAST_NAVIGATION_TS, 0L);
    }

    private String lastMusicCmdSent = null;
    private long lastMusicCmdSentMs = 0L;

    public boolean sendMusicCmdToPhone(String action, JSONObject extra) {
        try {
            if (action == null) return false;
            String norm = action.trim().toLowerCase(java.util.Locale.US);
            if (norm.isEmpty()) return false;
            long now = System.currentTimeMillis();
            // Small debounce only to collapse accidental duplicate callbacks (not intentional presses).
            if ((now - lastMusicCmdSentMs) < 120) {
                log(LogStore.CAT_GENERAL, "Bangle music cmd suppressed (debounce): " + norm);
                return true;
            }
            if (bangleJsCompat != null) {
                boolean ok = bangleJsCompat.sendMusic(norm);
                lastMusicCmdSent = norm;
                lastMusicCmdSentMs = now;
                if (ok) {
                    log(LogStore.CAT_GENERAL, "Bangle music cmd sent: " + norm);
                } else {
                    log(LogStore.CAT_GENERAL, "Bangle music cmd NOT delivered (TX not ready/failed): " + norm);
                }
                return ok;
            }
        } catch (Exception e) {
            log(LogStore.CAT_GENERAL, "Bangle music_cmd send failed: " + e.getMessage());
        }
        return false;
    }

    public boolean sendNotificationDismissToPhone(int id, String action) {
        try {
            if (bangleJsCompat != null) {
                String bAction = (action == null) ? "DISMISS" : action.trim().toUpperCase(java.util.Locale.US);
                if (bAction.isEmpty()) bAction = "DISMISS";
                bangleJsCompat.sendNotifyControl(bAction, id);
                log(LogStore.CAT_NOTIFICATION, "Bangle notify control sent n=" + bAction + " id=" + id);
                return true;
            }
        } catch (Exception e) {
            log(LogStore.CAT_NOTIFICATION, "Bangle notify control send failed: " + e.getMessage());
        }
        return false;
    }

    public boolean sendBangleNotifyOpen(int id) {
        try {
            if (bangleJsCompat == null) return false;
            bangleJsCompat.sendNotifyControl("OPEN", id);
            log(LogStore.CAT_NOTIFICATION, "Bangle notify OPEN sent id=" + id);
            return true;
        } catch (Exception e) {
            log(LogStore.CAT_NOTIFICATION, "Bangle notify OPEN failed: " + e.getMessage());
            return false;
        }
    }

    public boolean sendBangleCallCommand(String action) {
        try {
            if (bangleJsCompat == null || action == null) return false;
            bangleJsCompat.sendCall(action.toLowerCase(java.util.Locale.US));
            log(LogStore.CAT_GENERAL, "Bangle call cmd sent: " + action);
            return true;
        } catch (Exception e) {
            log(LogStore.CAT_GENERAL, "Bangle call cmd send failed: " + e.getMessage());
            return false;
        }
    }

    /**
     * Best-effort request to route active call audio on the phone.
     * NOTE: the actual call is on the phone SIM; real routing is controlled by the phone.
     * "watch"/"bluetooth" only works if the watch is connected to the phone as a BT HFP
     * handsfree device ("Telefonate"/Headset). We NEVER open Bluetooth settings automatically.
     */
    public boolean sendBangleCallAudio(String source) {
        try {
            if (bangleJsCompat == null) {
                log(LogStore.CAT_GENERAL, "Bangle call audio ERROR: bangleJsCompat not ready (cannot send to phone)");
                return false;
            }
            String normalized = source == null ? "phone" : source.trim().toLowerCase(java.util.Locale.US);
            if (normalized.isEmpty()) normalized = "phone";

            if (!isBangleBridgeConnected()) {
                log(LogStore.CAT_GENERAL, "Bangle call audio ERROR: watch not connected to phone/GB, cannot route source=" + normalized);
                return false;
            }

            boolean ok = bangleJsCompat.sendCallAudio(normalized);
            if (!ok) {
                log(LogStore.CAT_GENERAL, "Bangle call audio ERROR: send failed source=" + normalized + " (bridge connected but send returned false)");
                return false;
            }

            if ("watch".equals(normalized) || "bluetooth".equals(normalized) || "bt".equals(normalized)) {
                log(LogStore.CAT_GENERAL, "Bangle call audio sent source=" + normalized
                        + " (BEST-EFFORT: requires watch paired as BT HFP/Telefonate on phone; real routing is on phone; no BT settings opened)");
            } else {
                log(LogStore.CAT_GENERAL, "Bangle call audio sent source=" + normalized
                        + " (best-effort; real routing is on phone)");
            }
            return true;
        } catch (Exception e) {
            log(LogStore.CAT_GENERAL, "Bangle call audio ERROR: send exception source=" + source + ": " + e.getMessage());
            return false;
        }
    }

    /** Request real/current call audio route + mute state from phone/GB. */
    public boolean requestBangleCallAudioState() {
        try {
            if (bangleJsCompat == null || !isBangleBridgeConnected()) return false;
            JSONObject o = new JSONObject();
            o.put("t", "call");
            o.put("n", "AUDIOSTATE");
            boolean ok = bangleJsCompat.sendJson(o);
            log(LogStore.CAT_GENERAL, "Bangle call audiostate request " + (ok ? "sent" : "failed"));
            return ok;
        } catch (Exception e) {
            log(LogStore.CAT_GENERAL, "Bangle call audiostate request failed: " + e.getMessage());
            return false;
        }
    }

    /** Best-effort mute toggle request to phone/GB (real mute is on phone call stack). */
    public boolean sendBangleCallMute(Boolean muteOn, boolean toggle) {
        try {
            if (bangleJsCompat == null || !isBangleBridgeConnected()) return false;
            JSONObject o = new JSONObject();
            o.put("t", "call");
            o.put("n", "MUTE");
            if (toggle || muteOn == null) o.put("mode", "toggle");
            else o.put("on", muteOn.booleanValue());
            boolean ok = bangleJsCompat.sendJson(o);
            log(LogStore.CAT_GENERAL, "Bangle call mute request sent toggle=" + toggle + " on=" + muteOn + " ok=" + ok);
            return ok;
        } catch (Exception e) {
            log(LogStore.CAT_GENERAL, "Bangle call mute request failed: " + e.getMessage());
            return false;
        }
    }

    /**
     * Ask the paired phone (Gadgetbridge/Bangle protocol) to place a call using the phone's SIM.
     * The watch must NOT dial locally.
     */
    public boolean isBangleBridgeConnected() {
        return nusGattServer != null && nusGattServer.isConnected();
    }

    public boolean sendBangleCallStart(String number) {
        try {
            if (bangleJsCompat == null) {
                log(LogStore.CAT_GENERAL, "Bangle call start failed: bangleJsCompat not ready");
                return false;
            }
            String normalized = number == null ? "" : number.trim();
            if (normalized.isEmpty()) {
                log(LogStore.CAT_GENERAL, "Bangle call start ignored: empty number");
                return false;
            }
            boolean ok = bangleJsCompat.sendCallStart(normalized);
            log(LogStore.CAT_GENERAL, "Bangle call start " + (ok ? "sent" : "send failed") + " number=" + normalized);
            if (ok) {
                try {
                    JSONObject payload = new JSONObject();
                    payload.put("id", 900001);
                    payload.put("app_name", "Phone");
                    payload.put("title", "Chiamata al telefono: " + normalized);
                    payload.put("body", "Richiesta inviata al telefono");
                    payload.put("ts", System.currentTimeMillis());
                    NotificationHelper.showFromPayload(this, payload);
                    com.m99.customwatchapp.call.CallUiActivity.show(this, normalized, normalized, "Avvio chiamata sul telefono...");
                } catch (Exception ignored) { }
            }
            return ok;
        } catch (Exception e) {
            log(LogStore.CAT_GENERAL, "Bangle call start send failed: " + e.getMessage());
            return false;
        }
    }

    public boolean sendBangleFindPhone(boolean start) {
        try {
            if (bangleJsCompat == null) return false;
            bangleJsCompat.sendFindPhone(start);
            log(LogStore.CAT_GENERAL, "Bangle findPhone sent start=" + start);
            return true;
        } catch (Exception e) {
            log(LogStore.CAT_GENERAL, "Bangle findPhone send failed: " + e.getMessage());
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
                onLog("RefreshAll: sending Bangle ver/status");
                sendBangleHelloStatus();
                onLog("RefreshAll: hello/status sent");
            } catch (Exception e) {
                onLog("RefreshAll: hello/status failed: " + e.getMessage());
                Log.w(TAG, "RefreshAll hello/status failed", e);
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

    /** For debug/testing: simulate a media-button action (same path as MediaSession callback). */
    private String mapMediaKeyToAction(int key) {
        switch (key) {
            // M99/watch hardware often exposes a single toggle button as PLAY/PAUSE/PLAY_PAUSE.
            // Treat all play/pause-like keys as toggle to avoid inverted/stuck state on ROMs.
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_HEADSETHOOK:
            case KeyEvent.KEYCODE_MEDIA_PLAY:
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_STOP:
                return "playpause";
            case KeyEvent.KEYCODE_MEDIA_NEXT:
                return "next";
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
                return "previous";
            case KeyEvent.KEYCODE_VOLUME_UP:
                return "volumeup";
            case KeyEvent.KEYCODE_VOLUME_DOWN:
                return "volumedown";
            default:
                return null;
        }
    }

    private void handleMediaButtonAction(String action, int keyCode, String source) {
        if (action == null) return;
        String norm = action.trim().toLowerCase(java.util.Locale.US);
        if (norm.isEmpty()) return;
        long now = System.currentTimeMillis();
        // Debounce protects against double delivery (ACTION_MEDIA_BUTTON intent + MediaSession callback)
        // and against ROM key-repeat storms, but must not block intentional quick presses.
        if (now - lastMediaButtonSentMs < 150) {
            log(LogStore.CAT_GENERAL, "Media button suppressed (debounce): " + norm + " src=" + source + " key=" + keyCode);
            return;
        }
        lastMediaButtonSentMs = now;
        log(LogStore.CAT_GENERAL, "Media button -> music cmd: " + norm + " src=" + source + " key=" + keyCode);
        boolean ok = sendMusicCmdToPhone(norm, null);
        if (!ok) log(LogStore.CAT_GENERAL, "Media button music cmd failed (service/bangle not ready)");
        // IMPORTANT: do not force MediaSession playback state from outgoing commands.
        // Forcing local state can create callback/transport feedback loops on some ROMs.
        // Playback state/metadata are refreshed from actual musicstate/musicinfo received from phone.
    }

    public boolean simulateMediaButtonAction(String action) {
        if (action == null) return false;
        String a = action.trim().toLowerCase(java.util.Locale.US);
        handleMediaButtonAction(a, -1, "simulate");
        return true;
    }

    private void handleMediaButtonIntent(Intent intent) {
        try {
            if (intent == null) return;
            KeyEvent ev = intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
            if (ev == null) {
                log(LogStore.CAT_GENERAL, "ACTION_MEDIA_BUTTON received without KeyEvent");
                return;
            }
            if (ev.getAction() != KeyEvent.ACTION_DOWN) return; // ignore UP/repeats
            if (ev.getRepeatCount() > 0) return;
            int key = ev.getKeyCode();
            String action = mapMediaKeyToAction(key);
            if (action == null) {
                log(LogStore.CAT_GENERAL, "ACTION_MEDIA_BUTTON ignored key=" + key);
                return;
            }
            if (mediaSession == null) initMediaSession();
            // Handle directly. Debounce in handleMediaButtonAction() prevents double-send when both
            // ACTION_MEDIA_BUTTON intent delivery and MediaSession callback fire for the same press.
            handleMediaButtonAction(action, key, "ACTION_MEDIA_BUTTON");
        } catch (Exception e) {
            Log.w(TAG, "handleMediaButtonIntent failed", e);
            log(LogStore.CAT_GENERAL, "ACTION_MEDIA_BUTTON handle failed: " + e.getMessage());
        }
    }

    private void initMediaSession() {
        try {
            if (mediaSession != null) return;
            mediaSession = new MediaSession(this, "GBWMusicButtons");
            mediaSession.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
            try {
                Intent mbrIntent = new Intent(Intent.ACTION_MEDIA_BUTTON);
                mbrIntent.setClass(this, MediaButtonReceiver.class);
                android.app.PendingIntent mbrPi = android.app.PendingIntent.getBroadcast(
                        this, 0, mbrIntent,
                        android.app.PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? android.app.PendingIntent.FLAG_IMMUTABLE : 0));
                mediaSession.setMediaButtonReceiver(mbrPi);
            } catch (Exception e) {
                Log.w(TAG, "setMediaButtonReceiver failed", e);
            }
            mediaSession.setCallback(new MediaSession.Callback() {
                @Override public void onPlay() { handleMediaButtonAction("playpause", KeyEvent.KEYCODE_MEDIA_PLAY, "callback:onPlay"); }
                @Override public void onPause() { handleMediaButtonAction("playpause", KeyEvent.KEYCODE_MEDIA_PAUSE, "callback:onPause"); }
                @Override public void onSkipToNext() { handleMediaButtonAction("next", KeyEvent.KEYCODE_MEDIA_NEXT, "callback:onSkipToNext"); }
                @Override public void onSkipToPrevious() { handleMediaButtonAction("previous", KeyEvent.KEYCODE_MEDIA_PREVIOUS, "callback:onSkipToPrevious"); }
                @Override public void onStop() { handleMediaButtonAction("playpause", KeyEvent.KEYCODE_MEDIA_STOP, "callback:onStop"); }
                @Override
                public boolean onMediaButtonEvent(Intent mediaButtonIntent) {
                    if (mediaButtonIntent == null) return super.onMediaButtonEvent(mediaButtonIntent);
                    KeyEvent ev = mediaButtonIntent.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
                    if (ev == null) return super.onMediaButtonEvent(mediaButtonIntent);
                    // Consume UP/repeats so they don't trigger transport callbacks.
                    if (ev.getAction() != KeyEvent.ACTION_DOWN) return true;
                    if (ev.getRepeatCount() > 0) return true;
                    int key = ev.getKeyCode();
                    String action = mapMediaKeyToAction(key);
                    if (action == null) return super.onMediaButtonEvent(mediaButtonIntent);
                    handleMediaButtonAction(action, key, "mediaSessionCallback");
                    return true;
                }
            });
            updateMediaSessionPlaybackState(false);
            try { mediaSession.setActive(true); } catch (Exception ignored) {}
            updateMediaSessionMetadataFromMusic();
            log(LogStore.CAT_GENERAL, "MediaSession initialized for system media button -> Bangle music control");
        } catch (Exception e) {
            Log.w(TAG, "MediaSession init failed", e);
            log(LogStore.CAT_GENERAL, "MediaSession init failed: " + e.getMessage());
        }
    }


    private void releaseMediaSession() {
        try {
            if (mediaSession != null) {
                try { mediaSession.setActive(false); } catch (Exception ignored) {}
                try { mediaSession.release(); } catch (Exception ignored) {}
            }
        } catch (Exception ignored) {
        } finally {
            mediaSession = null;
        }
    }

    private void updateMediaSessionPlaybackState(boolean playing) {
        try {
            if (mediaSession == null) initMediaSession();
            if (mediaSession == null) return;
            long actions = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                    | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_STOP;
            PlaybackState state = new PlaybackState.Builder()
                    .setActions(actions)
                    .setState(playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                            PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
                    .build();
            mediaSession.setPlaybackState(state);
        } catch (Exception e) {
            Log.w(TAG, "updateMediaSessionPlaybackState failed", e);
        }
    }

    private void updateMediaSessionMetadataFromMusic() {
        try {
            if (mediaSession == null) initMediaSession();
            if (mediaSession == null) return;
            JSONObject info = lastMusicInfo;
            JSONObject st = lastMusicState;
            MediaMetadata.Builder mb = new MediaMetadata.Builder();
            String title = info != null ? info.optString("track", "") : "";
            String artist = info != null ? info.optString("artist", "") : "";
            String album = info != null ? info.optString("album", "") : "";
            if (title != null && !title.trim().isEmpty()) mb.putString(MediaMetadata.METADATA_KEY_TITLE, title);
            if (artist != null && !artist.trim().isEmpty()) mb.putString(MediaMetadata.METADATA_KEY_ARTIST, artist);
            if (album != null && !album.trim().isEmpty()) mb.putString(MediaMetadata.METADATA_KEY_ALBUM, album);
            mediaSession.setMetadata(mb.build());

            boolean playing = false;
            if (st != null) {
                Object raw = st.opt("state");
                if (raw == null) raw = st.opt("playback_state");
                if (raw instanceof Number) {
                    int sVal = ((Number) raw).intValue();
                    // Bangle/app numeric mapping: 1=playing, 2=paused, 3=stopped
                    playing = (sVal == 1);
                } else if (raw != null) {
                    String sv = String.valueOf(raw).trim().toLowerCase(java.util.Locale.US);
                    // Gadgetbridge BangleJS sends: "play", "pause", "stop"
                    playing = sv.equals("play") || sv.equals("playing") || sv.equals("1") || sv.equals("true");
                }
            }
            updateMediaSessionPlaybackState(playing);
            updateMusicNotification();
        } catch (Exception e) {
            Log.w(TAG, "updateMediaSessionMetadataFromMusic failed", e);
        }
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
        String instruction = p.optString("instruction", p.optString("instr", ""));
        String distance = p.optString("distance_to_turn", p.optString("distance", ""));
        return (instruction.isEmpty() ? "(no instruction)" : instruction)
                + (distance.isEmpty() ? "" : " [" + distance + "]");
    }

    private boolean isNavigationActiveState() {
        JSONObject p = lastNavigationPayload;
        if (p == null) return false;
        if (p.has("active")) return p.optBoolean("active", false);
        String action = p.optString("action", "");
        if ("stop".equalsIgnoreCase(action) || "clear".equalsIgnoreCase(action) || "end".equalsIgnoreCase(action)) return false;
        String instr = p.optString("instr", p.optString("instruction", ""));
        String dist = p.optString("distance", p.optString("distance_to_turn", ""));
        String eta = p.optString("eta", "");
        long ts = p.optLong("received_at", getLastNavigationReceivedTs());
        boolean fresh = ts <= 0 || (System.currentTimeMillis() - ts) < 6 * 60 * 60 * 1000L;
        return fresh && (!instr.trim().isEmpty() || !dist.trim().isEmpty() || !eta.trim().isEmpty());
    }

    private void applyPhoneVolumeBestEffort(double volume) {
        try {
            android.media.AudioManager am = (android.media.AudioManager) getSystemService(Context.AUDIO_SERVICE);
            if (am == null) {
                log(LogStore.CAT_GENERAL, "Bangle audio: AudioManager unavailable");
                return;
            }
            int stream = android.media.AudioManager.STREAM_MUSIC;
            int max = am.getStreamMaxVolume(stream);
            if (max <= 0) {
                log(LogStore.CAT_GENERAL, "Bangle audio: invalid max volume");
                return;
            }
            int target;
            if (volume >= 0 && volume <= 1.0) target = (int) Math.round(volume * max);
            else if (volume > 1.0 && volume <= 100.0) target = (int) Math.round((volume / 100.0) * max);
            else target = (int) Math.round(volume); // assume raw index
            if (target < 0) target = 0;
            if (target > max) target = max;
            am.setStreamVolume(stream, target, 0);
            log(LogStore.CAT_GENERAL, "Bangle audio applied to STREAM_MUSIC index=" + target + "/" + max + " (from " + volume + ")");
        } catch (SecurityException se) {
            log(LogStore.CAT_GENERAL, "Bangle audio apply blocked by permission: " + se.getMessage());
        } catch (Exception e) {
            log(LogStore.CAT_GENERAL, "Bangle audio apply failed: " + e.getMessage());
        }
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
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID, "droidwatch-sync", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("BLE sync and sensor collection");
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(channel);
        }
    }

    private static String firstNonEmptyB64(JSONObject obj, String... keys) {
        if (obj == null || keys == null) return null;
        for (String k : keys) {
            if (k == null) continue;
            Object v = obj.opt(k);
            if (!(v instanceof String)) continue;
            String s = ((String) v).trim();
            if (s.isEmpty() || "null".equalsIgnoreCase(s)) continue;
            // Accept raw base64 or data: URLs; reject obvious non-bitmap placeholders.
            String lower = s.toLowerCase(java.util.Locale.US);
            if (lower.startsWith("http://") || lower.startsWith("https://")) continue;
            return s;
        }
        return null;
    }

    private static boolean looksLikePersonOrMediaContext(String src, String sender, String title, String body) {
        String s = ((src == null ? "" : src) + " " + (sender == null ? "" : sender) + " " + (title == null ? "" : title)).toLowerCase(java.util.Locale.US);
        // Messaging/chat apps where a single bitmap is commonly a contact avatar/photo preview.
        String[] hints = {"whats", "telegram", "signal", "messag", "sms", "mms", "chat", "gmail", "mail", "outlook", "instagram", "facebook", "messenger", "discord", "slack", "teams"};
        for (String h : hints) {
            if (s.contains(h)) return true;
        }
        // If sender is present and distinct, it's likely a person/message context.
        return sender != null && !sender.trim().isEmpty();
    }

    private class BangleCompatBridge implements BangleJsCompat.Listener {
        @Override
        public void onBangleNotify(JSONObject bangleMsg) throws Exception {
            JSONObject payload = new JSONObject();
            int id = bangleMsg.optInt("id", (int) (System.currentTimeMillis() & 0x7fffffff));
            payload.put("id", id);
            String src = bangleMsg.optString("src", "App");
            String title = bangleMsg.optString("title", "");
            String subject = bangleMsg.optString("subject", "");
            String body = bangleMsg.optString("body", "");
            String sender = bangleMsg.optString("sender", "");
            if ((title == null || title.isEmpty()) && subject != null && !subject.isEmpty()) title = subject;
            if ((body == null || body.isEmpty()) && subject != null && !subject.isEmpty() && !subject.equals(title)) body = subject;
            payload.put("app_name", src);
            payload.put("app_id", src);
            payload.put("title", title);
            payload.put("body", body);
            payload.put("sender", sender);
            payload.put("tel", bangleMsg.optString("tel", ""));
            payload.put("ts", System.currentTimeMillis());
            // Tolerant bitmap/icon mapping (GB/Bangle field names vary).
            String iconB64 = firstNonEmptyB64(bangleMsg, "icon", "icon_b64", "appIcon", "app_icon", "icon64");
            String pictureB64 = firstNonEmptyB64(bangleMsg, "picture", "picture_b64", "img", "image", "preview", "attachment", "media", "photo");
            // Some senders use "icon" for avatar and no separate app icon; keep both slots populated when possible.
            if (pictureB64 == null && iconB64 != null && looksLikePersonOrMediaContext(src, sender, title, body)) {
                // Treat lone bitmap as avatar/preview for messaging-style notifications.
                pictureB64 = iconB64;
            }
            if (iconB64 != null) payload.put("icon_b64", iconB64);
            if (pictureB64 != null) payload.put("picture_b64", pictureB64);
            // Preserve Bangle-specific notification metadata (reply/actions) for transparency/debug.
            if (bangleMsg.has("reply")) payload.put("bangle_reply", bangleMsg.optBoolean("reply", false));
            if (bangleMsg.has("actions")) payload.put("bangle_actions", bangleMsg.opt("actions"));
            log(LogStore.CAT_NOTIFICATION, "Bangle notify id=" + id + " src=" + src + " title=" + title
                    + " sender=" + sender
                    + " icon=" + (iconB64 != null)
                    + " picture=" + (pictureB64 != null)
                    + " reply=" + bangleMsg.optBoolean("reply", false)
                    + " actions=" + (bangleMsg.optJSONArray("actions") != null ? bangleMsg.optJSONArray("actions").length() : 0));
            NotificationHelper.showFromPayload(WatchForegroundService.this, payload);
        }

        @Override
        public void onBangleNotifyRemove(JSONObject bangleMsg) throws Exception {
            int id = bangleMsg.optInt("id", -1);
            if (id >= 0) {
                NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm != null) nm.cancel(id);
                log(LogStore.CAT_NOTIFICATION, "Bangle notify- dismissed id=" + id);
            }
        }

        @Override
        public void onBangleMusicInfo(JSONObject bangleMsg) throws Exception {
            // Store in the same structure used by MusicActivity/UI.
            JSONObject p = new JSONObject();
            p.put("artist", bangleMsg.optString("artist", ""));
            p.put("album", bangleMsg.optString("album", ""));
            p.put("track", bangleMsg.optString("track", ""));
            p.put("dur", bangleMsg.optInt("dur", 0));
            p.put("track_count", bangleMsg.optInt("c", 0));
            p.put("track_nr", bangleMsg.optInt("n", 0));
            lastMusicInfo = p;
            log(LogStore.CAT_GENERAL, "Bangle musicinfo: " + p.optString("track", "") + " - " + p.optString("artist", ""));
            updateMediaSessionMetadataFromMusic();
        }

        @Override
        public void onBangleMusicState(JSONObject bangleMsg) throws Exception {
            JSONObject p = new JSONObject();
            // Keep GB's original state string ("play"/"pause"/"stop"/"") for truthful logging/display.
            String state = bangleMsg.optString("state", "");
            p.put("state", state);
            p.put("position", bangleMsg.optInt("position", 0));
            p.put("shuffle", bangleMsg.optInt("shuffle", 0));
            p.put("repeat", bangleMsg.optInt("repeat", 0));
            lastMusicState = p;
            log(LogStore.CAT_GENERAL, "Bangle musicstate received: " + state
                    + " pos=" + p.optInt("position", 0)
                    + " raw=" + bangleMsg);
            updateMediaSessionMetadataFromMusic();
        }

        @Override
        public void onBangleCall(JSONObject bangleMsg) throws Exception {
            // Map to local notification/state; no fake call actions.
            String cmd = bangleMsg.optString("cmd", "");
            String name = bangleMsg.optString("name", "");
            String number = bangleMsg.optString("number", "");
            log(LogStore.CAT_GENERAL, "Bangle call cmd=" + cmd + " name=" + name + " number=" + number);
            String c = cmd == null ? "" : cmd.trim().toLowerCase(java.util.Locale.US);
            if ("audiostate".equals(c)) {
                String source = bangleMsg.optString("source", "unknown");
                boolean muted = bangleMsg.optBoolean("muted", false);
                String reason = bangleMsg.optString("reason", "");
                log(LogStore.CAT_GENERAL, "Bangle call audiostate source=" + source + " muted=" + muted + " reason=" + reason);
                try {
                    com.m99.customwatchapp.call.CallUiActivity.updateAudioState(WatchForegroundService.this, source, muted, reason);
                } catch (Exception e) {
                    log(LogStore.CAT_GENERAL, "CallUiActivity.updateAudioState failed: " + e.getMessage());
                }
                return;
            }
            if ("incoming".equals(c) || "outgoing".equals(c) || "start".equals(c) || "accept".equals(c)) {
                JSONObject payload = new JSONObject();
                payload.put("id", 900001);
                payload.put("app_name", "Phone");
                String who = (name != null && !name.trim().isEmpty()) ? name : ((number != null && !number.trim().isEmpty()) ? number : "Chiamata");
                String title;
                String stateLabel;
                if ("incoming".equals(c)) { title = "Chiamata in arrivo: " + who; stateLabel = "Chiamata in arrivo…"; }
                else if ("outgoing".equals(c)) { title = "Chiamata in uscita: " + who; stateLabel = "Composizione in corso…"; }
                else if ("start".equals(c) || "accept".equals(c)) { title = "Chiamata in corso: " + who; stateLabel = "Chiamata in corso"; }
                else { title = "Chiamata: " + who; stateLabel = "Chiamata"; }
                payload.put("title", title);
                payload.put("body", number != null ? number : "");
                payload.put("ts", System.currentTimeMillis());
                NotificationHelper.showFromPayload(WatchForegroundService.this, payload);
                try {
                    com.m99.customwatchapp.call.CallUiActivity.show(WatchForegroundService.this, who, number != null ? number : "", stateLabel, c);
                } catch (Exception ignored) { }
            } else if ("end".equals(c) || "reject".equals(c) || "missed".equals(c) || "undefined".equals(c)) {
                try {
                    android.app.NotificationManager nm = (android.app.NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
                    if (nm != null) nm.cancel(900001);
                } catch (Exception ignored) { }
                try { com.m99.customwatchapp.call.CallUiActivity.dismiss(WatchForegroundService.this); } catch (Exception ignored) { }
            }
        }

        @Override
        public void onBangleFind(boolean start) throws Exception {
            JSONObject p = new JSONObject();
            p.put("start", start);
            handleFindDevice(p);
            // Bangle protocol does not define ack; we keep local behavior.
        }

        @Override
        public void onBangleVibrate(int durationMs) throws Exception {
            try {
                android.os.Vibrator v = (android.os.Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
                if (v != null) {
                    long ms = durationMs > 0 ? durationMs : 300;
                    if (android.os.Build.VERSION.SDK_INT >= 26) {
                        v.vibrate(android.os.VibrationEffect.createOneShot(ms, android.os.VibrationEffect.DEFAULT_AMPLITUDE));
                    } else {
                        v.vibrate(ms);
                    }
                }
            } catch (Exception e) {
                log(LogStore.CAT_GENERAL, "Bangle vibrate failed: " + e.getMessage());
            }
        }

        @Override
        public void onBangleAlarmSync(JSONArray alarms) throws Exception {
            JSONObject payload = new JSONObject();
            JSONArray out = new JSONArray();
            if (alarms != null) {
                for (int i = 0; i < alarms.length(); i++) {
                    JSONObject a = alarms.optJSONObject(i);
                    if (a == null) continue;
                    JSONObject o = new JSONObject();
                    o.put("position", a.has("position") ? a.optInt("position", i) : i);
                    o.put("hour", a.optInt("h", 0));
                    o.put("minute", a.optInt("m", 0));
                    o.put("enabled", a.optBoolean("on", false));
                    o.put("repetition", a.optInt("rep", 0));
                    o.put("snooze", true);
                    out.put(o);
                }
            }
            payload.put("alarms", out);
            lastAlarmSyncPayload = payload;
            handleAlarmSync(payload);
            log(LogStore.CAT_ALARM, "Bangle alarm sync mapped count=" + out.length());
        }

        @Override
        public void onBangleCalendarAdd(JSONObject bangleMsg) throws Exception {
            // Map single event to internal calendar_sync. Preserve original payload shape/fields.
            JSONObject payload = new JSONObject();
            JSONObject ev = bangleMsg != null ? new JSONObject(bangleMsg.toString()) : new JSONObject();
            // Ensure a stable string id if present in numeric form.
            String id = optIdString(ev, "id", "event_id");
            if (id == null) id = optIdString(bangleMsg, "id", "event_id");
            if (id != null) ev.put("id", id);
            if (!ev.has("type") && bangleMsg != null && bangleMsg.has("type")) {
                ev.put("type", bangleMsg.opt("type"));
            }
            // Normalize timestamp fields for local storage/UI but keep original values in rawJson.
            long ts = ev.optLong("timestamp", ev.optLong("start", 0L));
            if (ts > 0 && ts < 100000000000L) ev.put("timestamp", ts * 1000L);
            int dur = ev.optInt("durationInSeconds", 0);
            if (dur > 0 && ev.has("timestamp") && !ev.has("end_timestamp")) {
                ev.put("end_timestamp", ev.optLong("timestamp") + (dur * 1000L));
            }
            payload.put("t", "calendar");
            payload.put("event", ev);
            if (id != null) payload.put("id", id);
            if (ev.has("type")) payload.put("type", ev.opt("type"));
            handleCalendarSync(payload);
            log(LogStore.CAT_GENERAL, "Bangle calendar add id=" + id);
        }

        @Override
        public void onBangleCalendarRemove(JSONObject bangleMsg) throws Exception {
            try {
                JSONObject payload = bangleMsg != null ? new JSONObject(bangleMsg.toString()) : new JSONObject();
                payload.put("t", "calendar-");
                payload.put("action", "delete");
                String eventId = optIdString(payload, "id", "event_id");
                String type = normalizeCalendarType(optStringOrNull(payload, "type"));
                // Some implementations may include nested event object
                JSONObject nested = payload.optJSONObject("event");
                if (eventId == null && nested != null) eventId = optIdString(nested, "id", "event_id");
                if (type == null && nested != null) type = normalizeCalendarType(optStringOrNull(nested, "type"));
                if (eventId != null) payload.put("id", eventId);
                if (type != null) payload.put("type", type);

                ProtocolHandler.ProtocolResult result = handleCalendarSync(payload);
                log(LogStore.CAT_GENERAL, "Bangle calendar remove applied id=" + eventId + " type=" + type
                        + " ok=" + (result != null && result.ok));
            } catch (Exception e) {
                log(LogStore.CAT_GENERAL, "Bangle calendar remove failed: " + e.getMessage());
            }
        }

        @Override
        public void onBangleWeather(JSONObject bangleMsg) throws Exception {
            // Store as-is; WeatherActivity can display v1 fields. v2 is kept for debug.
            JSONObject p = new JSONObject(bangleMsg.toString());
            p.put("received_at", System.currentTimeMillis());
            lastWeatherPayload = p;
            persistWeatherPayload(p);
            log(LogStore.CAT_GENERAL, "Bangle weather stored keys=" + p.length());
        }

        @Override
        public void onBangleSetTime(long epochSeconds, float tzHours) throws Exception {
            JSONObject p = new JSONObject();
            p.put("ts", epochSeconds);
            p.put("tz", tzHours);
            handleTimeSync(p);
        }

        @Override
        public void onBangleIsGpsActive() throws Exception {
            // Honest response: no GPS provider exposed by this app.
            if (bangleJsCompat != null) bangleJsCompat.sendGpsPower(false);
        }

        @Override
        public void onBangleGps(JSONObject bangleMsg) throws Exception {
            // GPS from phone is accepted but not used (no navigation engine integration here).
            log(LogStore.CAT_GENERAL, "Bangle gps packet received (ignored; no GPS consumer)");
        }

        @Override
        public void onBangleActFetch(JSONObject bangleMsg) throws Exception {
            long requestedTs = bangleMsg != null ? bangleMsg.optLong("ts", 0L) : 0L;
            if (!actFetchActive.compareAndSet(false, true)) {
                log(LogStore.CAT_GENERAL, "Bangle actfetch busy, ignored ts=" + requestedTs);
                return;
            }
            actFetchCancel.set(false);
            // Export our own stored samples (vendor Hisport DB is app-private and unreadable).
            // Runs on a dedicated executor: DB read + many TX messages must not block BLE callbacks.
            log(LogStore.CAT_GENERAL, "Bangle actfetch requested ts=" + requestedTs);
            actFetchExecutor.execute(() -> exportActivityHistory(requestedTs));
        }

        // --------------------- Bangle.js recorder / workout-track export ---------------------
        // GB asks for the list of recorder logs ("listRecs"), then fetches each log one by one
        // ("fetchRec"). All work runs on recFetchExecutor so BLE callbacks are never blocked.

        @Override
        public void onBangleListRecs(JSONObject bangleMsg) throws Exception {
            recFetchExecutor.execute(() -> {
                try {
                    List<ActivitySessionEntity> recent = db != null
                            ? db.watchDao().getRecentActivitySessions(20) : null;
                    List<ActivitySessionEntity> closed = new ArrayList<>();
                    if (recent != null) {
                        for (ActivitySessionEntity s : recent) {
                            if (s != null && "closed".equalsIgnoreCase(s.state)
                                    && s.endTs > 0L && s.startTs > 0L) {
                                closed.add(s);
                            }
                        }
                    }

                    // The map is the single source of truth for the IDs we advertise, so a
                    // fetchRec for an unknown/stale id can be answered with an empty end packet.
                    recSessions.clear();
                    Set<String> usedIds = new HashSet<>();
                    JSONArray list = new JSONArray();
                    for (ActivitySessionEntity s : closed) {
                        String logId = buildRecLogId(s, usedIds);
                        recSessions.put(logId, s);
                        list.put(logId);
                    }

                    JSONObject out = new JSONObject();
                    out.put("t", "actTrksList");
                    out.put("list", list);
                    boolean sent = bangleJsCompat != null && bangleJsCompat.sendJson(out);
                    log(LogStore.CAT_GENERAL, "Bangle listRecs -> " + list.length() + " tracks"
                            + (sent ? "" : " (TX not ready)"));
                } catch (Exception e) {
                    Log.w(TAG, "listRecs failed", e);
                    log(LogStore.CAT_GENERAL, "Bangle listRecs failed: " + e.getMessage());
                    // Always answer, otherwise GB keeps its busy task until the 5s timeout.
                    try {
                        JSONObject out = new JSONObject();
                        out.put("t", "actTrksList");
                        out.put("list", new JSONArray());
                        if (bangleJsCompat != null) bangleJsCompat.sendJson(out);
                    } catch (Exception ignored) { }
                }
            });
        }

        /** Stable ID: yyyyMMdd from session start + one letter derived from the session id. */
        private String buildRecLogId(ActivitySessionEntity session, Set<String> usedIds) {
            String day;
            try {
                day = new SimpleDateFormat("yyyyMMdd", Locale.US).format(new Date(session.startTs));
            } catch (Exception e) {
                day = "19700101";
            }
            char primary = (char) ('a' + (int) Math.floorMod(session.id, 26L));
            String id = day + primary;
            if (usedIds.add(id)) return id;
            // Collision on the same day: walk forward to the next free letter.
            for (int i = 1; i < 26; i++) {
                char c = (char) ('a' + (int) ((primary - 'a' + i) % 26));
                id = day + c;
                if (usedIds.add(id)) return id;
            }
            return day + primary; // unreachable with the 20-session limit
        }

        @Override
        public void onBangleFetchRec(JSONObject bangleMsg) throws Exception {
            final String logId = bangleMsg != null ? bangleMsg.optString("id", "") : "";
            log(LogStore.CAT_GENERAL, "Bangle fetchRec id=" + logId);
            recFetchExecutor.execute(() -> exportActivityTrack(logId));
        }

        /**
         * Builds a GB-recorder-compatible CSV (Time,Heartrate,Steps) from the samples stored
         * for one activity session and streams it in ordered chunks, always ending with a
         * "lines"-less packet so GB closes the log and clears its busy task.
         */
        private void exportActivityTrack(String logId) {
            int chunkCnt = 0;
            try {
                ActivitySessionEntity session = (logId == null || logId.isEmpty())
                        ? null : recSessions.get(logId);
                if (session == null) {
                    // finally still sends the terminating packet with cnt=0.
                    log(LogStore.CAT_GENERAL, "Bangle fetchRec id=" + logId + " no session -> empty end");
                    return;
                }

                long startTs = session.startTs;
                long now = System.currentTimeMillis();
                long endTs = session.endTs > 0L ? session.endTs : now;
                if (endTs <= startTs) endTs = startTs + 1000L;
                if (endTs > now) endTs = now;

                List<SampleEntity> samples = db != null
                        ? db.watchDao().getSamplesInRangeForSensors(
                                startTs, endTs, Arrays.asList("heart_rate", "steps"), 2000)
                        : null;

                // Steps are a cumulative counter: subtract the last value BEFORE the session
                // so GB does not add the whole daily total to this track.
                long prevSteps = 0L;
                long prevDay = -1L;
                try {
                    SampleEntity base = db != null
                            ? db.watchDao().getLatestSampleBefore("steps", startTs) : null;
                    if (base != null && base.valueNum != null && base.valueNum > 0) {
                        prevSteps = Math.round(base.valueNum);
                        prevDay = localDayKey(base.ts);
                        log(LogStore.CAT_GENERAL, "Bangle fetchRec id=" + logId
                                + " step baseline=" + prevSteps + " ts=" + base.ts);
                    }
                } catch (Exception ignored) { }

                final long bucketMs = 60_000L;
                // [hrSum, hrCount, stepDelta]
                TreeMap<Long, int[]> buckets = new TreeMap<>();
                if (samples != null) {
                    for (SampleEntity s : samples) {
                        if (s == null || s.ts <= 0L) continue;
                        long key = (s.ts / bucketMs) * bucketMs;
                        int[] b = buckets.get(key);
                        if (b == null) {
                            b = new int[3];
                            buckets.put(key, b);
                        }
                        String sensor = s.sensor == null ? "" : s.sensor;
                        if ("heart_rate".equals(sensor)) {
                            if (s.valueNum != null && s.valueNum >= 20 && s.valueNum <= 250) {
                                b[0] += (int) Math.round(s.valueNum);
                                b[1]++;
                            }
                        } else if ("steps".equals(sensor) && s.valueNum != null && s.valueNum > 0) {
                            long cur = Math.round(s.valueNum);
                            long day = localDayKey(s.ts);
                            long delta = (day == prevDay) ? cur - prevSteps : cur;
                            if (delta < 0L || delta > 10_000L) delta = 0L; // reset/suspicious
                            b[2] += (int) Math.min(delta, Integer.MAX_VALUE);
                            prevSteps = cur;
                            prevDay = day;
                        }
                    }
                }

                // The header goes out once, in the first chunk: GB appends chunks verbatim to
                // recorder.log<id>.csv and uses the first line as the CSV header.
                StringBuilder pending = new StringBuilder("Time,Heartrate,Steps\n");
                int linesInChunk = 0;
                int rows = 0;
                for (Map.Entry<Long, int[]> e : buckets.entrySet()) {
                    int[] b = e.getValue();
                    int hr = b[1] > 0 ? Math.round((float) b[0] / b[1]) : 0;
                    long tsMs = e.getKey();
                    if (tsMs < startTs) tsMs = startTs;
                    if (tsMs > endTs) tsMs = endTs;
                    pending.append(tsMs / 1000L).append(',').append(hr).append(',')
                            .append(b[2]).append('\n');
                    rows++;
                    linesInChunk++;
                    if (linesInChunk >= 20) {
                        if (!sendActTrkChunk(logId, chunkCnt, pending.toString())) {
                            log(LogStore.CAT_GENERAL, "Bangle fetchRec id=" + logId
                                    + " TX failed at chunk " + chunkCnt);
                            pending.setLength(0);
                            break; // final packet is still sent below
                        }
                        chunkCnt++;
                        pending.setLength(0);
                        linesInChunk = 0;
                        try {
                            Thread.sleep(100L);
                        } catch (InterruptedException ie) {
                            Thread.currentThread().interrupt();
                            break;
                        }
                    }
                }
                if (pending.length() > 0 && linesInChunk > 0) {
                    if (sendActTrkChunk(logId, chunkCnt, pending.toString())) chunkCnt++;
                    else log(LogStore.CAT_GENERAL, "Bangle fetchRec id=" + logId
                            + " TX failed at final chunk " + chunkCnt);
                }
                log(LogStore.CAT_GENERAL, "Bangle fetchRec id=" + logId
                        + " rows=" + rows + " chunks=" + chunkCnt);
            } catch (Exception e) {
                Log.w(TAG, "fetchRec export failed", e);
                log(LogStore.CAT_GENERAL, "Bangle fetchRec id=" + logId + " failed: " + e.getMessage());
            } finally {
                // GB requires cnt == last chunk index + 1 and no "lines" to finish the log.
                sendActTrkEnd(logId, chunkCnt);
            }
        }

        private boolean sendActTrkChunk(String logId, int cnt, String lines) {
            try {
                JSONObject o = new JSONObject();
                o.put("t", "actTrk");
                o.put("log", logId);
                o.put("cnt", cnt);
                o.put("lines", lines);
                return bangleJsCompat != null && bangleJsCompat.sendJson(o);
            } catch (Exception e) {
                return false;
            }
        }

        private void sendActTrkEnd(String logId, int cnt) {
            try {
                JSONObject o = new JSONObject();
                o.put("t", "actTrk");
                o.put("log", logId);
                o.put("cnt", cnt);
                if (bangleJsCompat == null || !bangleJsCompat.sendJson(o)) {
                    log(LogStore.CAT_GENERAL, "Bangle actTrk end NOT delivered id=" + logId
                            + " cnt=" + cnt);
                }
            } catch (Exception e) {
                log(LogStore.CAT_GENERAL, "Bangle actTrk end failed id=" + logId + ": " + e.getMessage());
            }
        }

        private boolean sendActFetchStateResult(String state) {
            try {
                JSONObject o = new JSONObject();
                o.put("t", "actfetch");
                o.put("state", state);
                return bangleJsCompat != null && bangleJsCompat.sendJson(o);
            } catch (Exception ignored) { return false; }
        }

        private void sendActFetchState(String state) {
            if (!sendActFetchStateResult(state)) {
                log(LogStore.CAT_GENERAL, "Bangle actfetch " + state + " NOT delivered (TX not ready)");
            }
        }

        /** Bucketed history export: heart-rate average + step deltas + movement per bucket. */
        private void exportActivityHistory(long requestedTs) {
            final long BUCKET_MS = 180_000L;          // > GB's +/-120s merge window
            final int MAX_ROWS = 3000;
            final int MAX_BUCKETS = 400;
            final long MAX_AGE_MS = 7L * 24L * 60L * 60L * 1000L;
            final long SEND_INTERVAL_MS = 100L;       // throttle BLE notifications

            try {
                long now = System.currentTimeMillis();
                long from = requestedTs;
                if (from <= 0L || from > now) from = now - 24L * 60L * 60L * 1000L;
                // GB saves lastSync = now-60s; keep a little overlap to avoid boundary gaps.
                if (from > SEND_INTERVAL_MS) from -= 60_000L;
                if (from < now - MAX_AGE_MS) from = now - MAX_AGE_MS;

                List<SampleEntity> rows = db != null
                        ? db.watchDao().getSamplesInRangeForSensors(
                                from, now,
                                Arrays.asList("heart_rate", "steps", "activity"),
                                MAX_ROWS)
                        : null;

                if (rows == null || rows.isEmpty()) {
                    log(LogStore.CAT_GENERAL, "Bangle actfetch: no samples in range (" + from + ".." + now + ")");
                    return;
                }
                if (!sendActFetchStateResult("start")) {
                    log(LogStore.CAT_GENERAL, "Bangle actfetch: cannot send start (TX not ready)");
                    return;
                }

                // Accumulate per time bucket while walking rows oldest-first.
                // b = [hrSum, hrCount, stepDelta, mov]
                TreeMap<Long, int[]> buckets = new TreeMap<>();

                // CRITICAL: steps are a cumulative daily counter. If the window starts mid-day,
                // the first sample must be a DELTA from the last value BEFORE the window,
                // otherwise GB sums the whole daily total again on every fetch.
                long prevSteps = 0L;
                long prevDay = -1L;
                try {
                    SampleEntity base = db != null ? db.watchDao().getLatestSampleBefore("steps", from) : null;
                    if (base != null && base.valueNum != null && base.valueNum > 0) {
                        prevSteps = Math.round(base.valueNum);
                        prevDay = localDayKey(base.ts);
                        log(LogStore.CAT_GENERAL, "Bangle actfetch step baseline=" + prevSteps + " ts=" + base.ts);
                    }
                } catch (Exception ignored) { }

                for (SampleEntity s : rows) {
                    if (actFetchCancel.get()) break;
                    if (s == null || s.ts <= 0L) continue;
                    long key = (s.ts / BUCKET_MS) * BUCKET_MS;
                    int[] b = buckets.get(key);
                    if (b == null) {
                        b = new int[4];
                        buckets.put(key, b);
                    }
                    String sensor = s.sensor == null ? "" : s.sensor;
                    if ("heart_rate".equals(sensor)) {
                        if (s.valueNum != null && s.valueNum >= 20 && s.valueNum <= 250) {
                            b[0] += (int) Math.round(s.valueNum);
                            b[1]++;
                        }
                    } else if ("steps".equals(sensor)) {
                        if (s.valueNum != null && s.valueNum > 0) {
                            long cur = Math.round(s.valueNum);
                            long day = localDayKey(s.ts);
                            long delta = (day == prevDay) ? cur - prevSteps : cur;
                            if (delta < 0L || delta > 10_000L) delta = 0L; // reset/suspicious
                            b[2] += (int) Math.min(delta, Integer.MAX_VALUE);
                            prevSteps = cur;
                            prevDay = day;
                        }
                    } else if ("activity".equals(sensor) && s.valueText != null) {
                        String st = s.valueText.toLowerCase();
                        int mov = st.contains("run") ? 200 : st.contains("walk") ? 120 : st.contains("still") ? 20 : 50;
                        b[3] = Math.max(b[3], mov);
                    }
                }

                int sent = 0;
                for (Map.Entry<Long, int[]> e : buckets.entrySet()) {
                    if (actFetchCancel.get() || sent >= MAX_BUCKETS) break;
                    int[] b = e.getValue();
                    int hr = b[1] > 0 ? Math.round((float) b[0] / b[1]) : 0;
                    // Deterministic anchor: repeated exports of the same bucket must hit the
                    // same GB sample (upsert within +/-120s) instead of creating duplicates.
                    long ts = e.getKey() + BUCKET_MS / 2L;
                    if (ts > now) ts = now;
                    if (hr == 0 && b[2] == 0 && b[3] == 0) continue;
                    if (bangleJsCompat == null || !bangleJsCompat.sendActivityAt(hr, b[2], b[3], ts)) {
                        log(LogStore.CAT_GENERAL, "Bangle actfetch: TX failed at " + ts);
                        break;
                    }
                    sent++;
                    try { Thread.sleep(SEND_INTERVAL_MS); } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
                log(LogStore.CAT_GENERAL, "Bangle actfetch exported rows=" + rows.size()
                        + " buckets=" + sent + " cancelled=" + actFetchCancel.get()
                        + " from=" + from + " to=" + now);
            } catch (Exception e) {
                Log.w(TAG, "actfetch export failed", e);
                log(LogStore.CAT_GENERAL, "Bangle actfetch export failed: " + e.getMessage());
            } finally {
                sendActFetchState("end");
                actFetchCancel.set(false);
                actFetchActive.set(false);
            }
        }

        @Override
        public void onBangleActRealtimeConfig(JSONObject bangleMsg) throws Exception {
            // GB sends hrm/stp as JSON booleans (true/false). org.json optInt() returns default for
            // booleans, so accept bool/int/string to avoid silently ignoring realtime enable.
            bangleRealtimeHrm = optBoolish(bangleMsg, "hrm");
            bangleRealtimeStep = optBoolish(bangleMsg, "stp");
            log(LogStore.CAT_GENERAL, "Bangle realtime config hrm=" + bangleRealtimeHrm + " stp=" + bangleRealtimeStep
                    + " (raw hrm=" + (bangleMsg != null ? bangleMsg.opt("hrm") : null)
                    + " stp=" + (bangleMsg != null ? bangleMsg.opt("stp") : null) + ")");
            // Send an immediate snapshot so GB gets data without waiting for next sensor tick.
            if (bangleJsCompat != null && (bangleRealtimeHrm || bangleRealtimeStep)) {
                bangleJsCompat.sendActivityRealtime(lastBangleHr, lastBangleSteps, 0);
            }
        }

        @Override
        public void onBangleAccelSender(JSONObject bangleMsg) throws Exception {
            // Accelerometer streaming to SleepAsAndroid not implemented in this build.
            log(LogStore.CAT_GENERAL, "Bangle accelsender requested (not implemented)");
        }

        @Override
        public void onBangleHttp(JSONObject bangleMsg) throws Exception {
            // We do not proxy HTTP requests. If GB sends an HTTP response (t:http,id,resp/err), log it.
            if (bangleMsg != null && (bangleMsg.has("resp") || bangleMsg.has("err"))) {
                String id = bangleMsg.optString("id", "");
                String err = bangleMsg.optString("err", "");
                String resp = bangleMsg.optString("resp", "");
                String preview = err != null && !err.isEmpty() ? ("err=" + err) : ("respLen=" + (resp != null ? resp.length() : 0));
                log(LogStore.CAT_GENERAL, "Bangle http response received id=" + id + " " + preview);
            } else {
                String url = bangleMsg != null ? bangleMsg.optString("url", "") : "";
                log(LogStore.CAT_GENERAL, "Bangle http request received (proxy not supported, no network fetch performed) url=" + url);
            }
        }

        @Override
        public void onBangleCannedMessages(JSONArray messages) throws Exception {
            int count = (messages != null ? messages.length() : 0);
            long now = System.currentTimeMillis();
            try {
                JSONArray safe = messages != null ? messages : new JSONArray();
                lastCannedMessagesPayload = safe;
                lastCannedMessagesTs = now;
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                        .putString(PREF_LAST_CANNED_JSON, safe.toString())
                        .putLong(PREF_LAST_CANNED_TS, now)
                        .apply();
            } catch (Exception e) {
                log(LogStore.CAT_GENERAL, "Bangle canned responses store failed: " + e.getMessage());
            }
            log(LogStore.CAT_GENERAL, "Bangle canned responses received/stored count=" + count);
        }

        @Override
        public void onBangleLoyaltyCards(JSONArray cards) throws Exception {
            // Gadgetbridge sends the full supported set in one message (Catima/FossWallet),
            // so this is a snapshot replace, not an incremental merge.
            long now = System.currentTimeMillis();
            try {
                if (cards == null) {
                    // Malformed/missing "d": do not wipe existing cards.
                    log(LogStore.CAT_GENERAL, "Bangle cards received without d array (ignored)");
                    return;
                }
                List<LoyaltyCardEntity> stored = new java.util.ArrayList<>();
                for (int i = 0; i < cards.length(); i++) {
                    JSONObject card = cards.optJSONObject(i);
                    if (card == null) continue;
                    LoyaltyCardEntity e = new LoyaltyCardEntity();
                    e.cardId = optStringOrNull(card, "id");
                    e.name = optStringOrNull(card, "name");
                    e.value = optStringOrNull(card, "value");
                    e.type = optStringOrNull(card, "type");
                    e.expiration = optLongObj(card, "expiration");
                    if (card.has("color") && !card.isNull("color")) e.color = card.optInt("color");
                    e.balance = optStringOrNull(card, "balance");
                    e.note = optStringOrNull(card, "note");
                    e.rawJson = card.toString();
                    e.updatedTs = now;
                    stored.add(e);
                }
                db.watchDao().replaceAllLoyaltyCards(stored);

                JSONObject payload = new JSONObject();
                payload.put("t", "cards");
                payload.put("d", cards);
                payload.put("received_at", now);
                lastLoyaltyCardsPayload = payload;

                log(LogStore.CAT_GENERAL, "Bangle loyalty cards stored=" + stored.size());
            } catch (Exception e) {
                Log.w(TAG, "Bangle loyalty cards persist failed", e);
                log(LogStore.CAT_GENERAL, "Bangle loyalty cards persist failed: " + e.getMessage());
            }
        }

        @Override
        public void onBangleContacts(JSONArray contacts) throws Exception {
            // Full replace sync from Gadgetbridge: parse/validate and sync to the watch
            // system ContactsProvider ONLY. Do NOT persist to the app internal DB.
            long now = System.currentTimeMillis();
            try {
                if (contacts == null) {
                    // Malformed/missing "d": do not wipe/modify system contacts.
                    log(LogStore.CAT_GENERAL, "Bangle contacts received without d array (ignored, no system changes)");
                    return;
                }
                List<ContactEntity> parsed = new java.util.ArrayList<>();
                for (int i = 0; i < contacts.length(); i++) {
                    JSONObject obj = contacts.optJSONObject(i);
                    if (obj == null) continue;
                    String name = optStringOrNull(obj, "name");
                    String number = optStringOrNull(obj, "number");
                    boolean emptyName = (name == null || name.trim().isEmpty());
                    boolean emptyNumber = (number == null || number.trim().isEmpty());
                    if (emptyName && emptyNumber) continue;
                    ContactEntity e = new ContactEntity();
                    e.contactId = optStringOrNull(obj, "id");
                    if (e.contactId == null) e.contactId = optStringOrNull(obj, "contactId");
                    e.name = name;
                    e.number = number;
                    e.rawJson = obj.toString();
                    e.updatedTs = now;
                    parsed.add(e);
                }
                log(LogStore.CAT_GENERAL, "Bangle contacts received=" + contacts.length() + " valid=" + parsed.size() + " (system ContactsProvider only, no internal DB)");
                if (parsed.isEmpty()) {
                    // Conservative: never wipe system contacts on an empty/fully-invalid payload.
                    log(LogStore.CAT_GENERAL, "Bangle contacts: no valid contacts to sync; leaving system contacts unchanged");
                    return;
                }
                // Sync to system contacts so they appear in the watch/device native Contacts app.
                syncContactsToSystemProvider(parsed);
            } catch (Exception e) {
                Log.w(TAG, "Bangle contacts sync failed", e);
                log(LogStore.CAT_GENERAL, "Bangle contacts sync failed: " + e.getMessage());
            }
        }

        @Override
        public void onBangleNav(JSONObject bangleMsg) throws Exception {
            // Same shape as our existing navigation payload (GB sends t:"nav", instr, distance, action, eta)
            JSONObject p = new JSONObject(bangleMsg.toString());
            p.put("received_at", System.currentTimeMillis());
            lastNavigationPayload = p;
            persistNavigationPayload(p);
            log(LogStore.CAT_GENERAL, "Bangle nav stored: " + p.optString("instr", ""));
        }

        @Override
        public void onBangleIsNavigationActive() throws Exception {
            boolean active = isNavigationActiveState();
            if (bangleJsCompat != null) bangleJsCompat.sendNavigationActive(active);
            log(LogStore.CAT_GENERAL, "Bangle is_navigation_active requested -> " + active);
        }

        @Override
        public void onBangleAudio(double volume) throws Exception {
            lastPhoneVolume = volume;
            log(LogStore.CAT_GENERAL, "Bangle audio volume stored: " + volume);
            applyPhoneVolumeBestEffort(volume);
        }

        @Override
        public void onBangleCallAudioRequest(String source) throws Exception {
            String s = source == null ? "watch" : source.trim().toLowerCase(java.util.Locale.US);
            // Request from phone/GB to route call audio on watch side.
            // Watch cannot route phone-call audio locally; real routing is on the phone.
            // Never open Bluetooth settings automatically.
            log(LogStore.CAT_GENERAL, "Bangle callaudio request received source=" + s
                    + " (no local watch-side routing; real routing is on phone; no BT settings opened)");
        }

        @Override
        public void onBangleClipboard(String text) throws Exception {
            final String clip = text == null ? "" : text;
            if (clip.trim().isEmpty()) {
                log(LogStore.CAT_GENERAL, "Bangle clipboard received: empty text, ignored");
                return;
            }
            try {
                android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("shared text", clip));
                    log(LogStore.CAT_GENERAL, "Bangle clipboard copied to watch clipboard (" + clip.length() + " chars)");
                    new android.os.Handler(android.os.Looper.getMainLooper()).post(() ->
                            android.widget.Toast.makeText(WatchForegroundService.this, "Testo copiato negli appunti", android.widget.Toast.LENGTH_SHORT).show());
                } else {
                    log(LogStore.CAT_GENERAL, "Bangle clipboard ERROR: ClipboardManager unavailable");
                }
            } catch (Exception e) {
                log(LogStore.CAT_GENERAL, "Bangle clipboard ERROR: " + e.getMessage());
            }
        }

        @Override
        public void onBangleRawCommand(String command) throws Exception {
            log(LogStore.CAT_GENERAL, "Bangle raw command ignored: " + command);
        }

        @Override
        public void onBangleLog(String msg) {
            LogStore.getInstance().add(LogStore.CAT_GENERAL, msg);
        }
    }

    private void syncContactsToSystemProvider(List<ContactEntity> contacts) {
        // SOLE persistence target for contacts: upsert into the watch native/system contacts
        // (ContactsContract) so they appear in the device's Contacts app.
        // Conservative/non-destructive: never deletes existing system contacts.
        // Empty/null list => no-op (never wipe system contacts destructively).
        if (contacts == null || contacts.isEmpty()) {
            log(LogStore.CAT_GENERAL, "Bangle contacts system sync skipped (empty/null list; system contacts left unchanged)");
            return;
        }
        try {
            android.content.ContentResolver cr = getContentResolver();
            int inserted = 0;
            int updated = 0;
            int skipped = 0;
            java.util.HashSet<String> seenKeys = new java.util.HashSet<>();
            for (ContactEntity c : contacts) {
                if (c == null) continue;
                String name = c.name != null ? c.name.trim() : "";
                String number = c.number != null ? c.number.trim() : "";
                if (name.isEmpty() && number.isEmpty()) {
                    skipped++;
                    continue;
                }
                // Dedupe within this sync payload to avoid double-inserts.
                String dedupeKey = !number.isEmpty() ? ("num:" + number) : ("name:" + name.toLowerCase());
                if (!seenKeys.add(dedupeKey)) {
                    skipped++;
                    continue;
                }

                Long existingRawContactId = null;
                if (!number.isEmpty()) {
                    // Match by exact number (best-effort; numbers are usually synced in a stable format).
                    android.database.Cursor cur = cr.query(
                            android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                            new String[]{android.provider.ContactsContract.CommonDataKinds.Phone.RAW_CONTACT_ID},
                            android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER + "=?",
                            new String[]{number},
                            null);
                    if (cur != null) {
                        try {
                            if (cur.moveToFirst()) existingRawContactId = cur.getLong(0);
                        } finally {
                            cur.close();
                        }
                    }
                } else {
                    // No number: fall back to display-name match to avoid duplicates across syncs.
                    android.database.Cursor cur = cr.query(
                            android.provider.ContactsContract.Data.CONTENT_URI,
                            new String[]{android.provider.ContactsContract.Data.RAW_CONTACT_ID},
                            android.provider.ContactsContract.Data.MIMETYPE + "=? AND " +
                                    android.provider.ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME + "=?",
                            new String[]{android.provider.ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE, name},
                            null);
                    if (cur != null) {
                        try {
                            if (cur.moveToFirst()) existingRawContactId = cur.getLong(0);
                        } finally {
                            cur.close();
                        }
                    }
                }

                if (existingRawContactId != null) {
                    // Update display name on existing raw contact when we have one.
                    if (!name.isEmpty()) {
                        android.content.ContentValues cv = new android.content.ContentValues();
                        cv.put(android.provider.ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, name);
                        int rows = cr.update(android.provider.ContactsContract.Data.CONTENT_URI, cv,
                                android.provider.ContactsContract.Data.RAW_CONTACT_ID + "=? AND " +
                                        android.provider.ContactsContract.Data.MIMETYPE + "=?",
                                new String[]{String.valueOf(existingRawContactId),
                                        android.provider.ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE});
                        if (rows == 0) {
                            // Existing raw contact had no structured name row; add one.
                            android.content.ContentValues ins = new android.content.ContentValues();
                            ins.put(android.provider.ContactsContract.Data.RAW_CONTACT_ID, existingRawContactId);
                            ins.put(android.provider.ContactsContract.Data.MIMETYPE,
                                    android.provider.ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE);
                            ins.put(android.provider.ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, name);
                            cr.insert(android.provider.ContactsContract.Data.CONTENT_URI, ins);
                        }
                        updated++;
                    } else {
                        skipped++;
                    }
                    continue;
                }

                // Insert new local (device) raw contact + name + number.
                android.content.ContentValues raw = new android.content.ContentValues();
                raw.put(android.provider.ContactsContract.RawContacts.ACCOUNT_TYPE, (String) null);
                raw.put(android.provider.ContactsContract.RawContacts.ACCOUNT_NAME, (String) null);
                android.net.Uri rawUri = cr.insert(android.provider.ContactsContract.RawContacts.CONTENT_URI, raw);
                if (rawUri == null) {
                    skipped++;
                    continue;
                }
                long rawId = android.content.ContentUris.parseId(rawUri);

                if (!name.isEmpty()) {
                    android.content.ContentValues cv = new android.content.ContentValues();
                    cv.put(android.provider.ContactsContract.Data.RAW_CONTACT_ID, rawId);
                    cv.put(android.provider.ContactsContract.Data.MIMETYPE,
                            android.provider.ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE);
                    cv.put(android.provider.ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, name);
                    cr.insert(android.provider.ContactsContract.Data.CONTENT_URI, cv);
                }
                if (!number.isEmpty()) {
                    android.content.ContentValues cv = new android.content.ContentValues();
                    cv.put(android.provider.ContactsContract.Data.RAW_CONTACT_ID, rawId);
                    cv.put(android.provider.ContactsContract.Data.MIMETYPE,
                            android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE);
                    cv.put(android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER, number);
                    cv.put(android.provider.ContactsContract.CommonDataKinds.Phone.TYPE,
                            android.provider.ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE);
                    cr.insert(android.provider.ContactsContract.Data.CONTENT_URI, cv);
                }
                inserted++;
            }
            log(LogStore.CAT_GENERAL, "Bangle contacts synced to system provider: inserted=" + inserted
                    + " updated=" + updated + " skipped=" + skipped + " total=" + contacts.size());
        } catch (SecurityException se) {
            log(LogStore.CAT_GENERAL, "Bangle contacts system sync failed (permission): " + se.getMessage());
        } catch (Exception e) {
            Log.w(TAG, "Bangle contacts system sync failed", e);
            log(LogStore.CAT_GENERAL, "Bangle contacts system sync failed: " + e.getMessage());
        }
    }

    private static boolean optBoolish(JSONObject o, String key) {
        if (o == null) return false;
        Object v = o.opt(key);
        if (v == null || v == JSONObject.NULL) return false;
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof Number) return ((Number) v).intValue() != 0;
        if (v instanceof String) {
            String s = ((String) v).trim().toLowerCase();
            return "1".equals(s) || "true".equals(s) || "yes".equals(s);
        }
        return false;
    }

    /**
     * Convert cumulative daily step counter to a per-sample delta for stored GB act (rt=0).
     * GB sums sample steps; sending cumulative would inflate totals (e.g. 974 sent 29x = 28246).
     * Baseline is persisted so service restarts do not resend the full day cumulative.
     */
    private int computeBangleStoredStepDelta(int cumulativeSteps, long nowMs) {
        long day = localDayKey(nowMs);
        int cur = Math.max(0, cumulativeSteps);
        loadBangleStoredStepBaselineIfNeeded(day);
        int delta;
        if (lastBangleStoredStepsDay == Long.MIN_VALUE) {
            // First time ever (no persisted baseline): seed baseline, don't resend full cumulative.
            delta = 0;
        } else if (day != lastBangleStoredStepsDay) {
            // Local day boundary / counter reset: cumulative is already "steps since midnight".
            delta = cur;
        } else {
            long d = (long) cur - (long) lastBangleStoredStepsCumulative;
            if (d < 0 || d > 100000L) {
                // Counter reset or suspicious jump.
                delta = cur;
            } else {
                delta = (int) d;
            }
        }
        lastBangleStoredStepsCumulative = cur;
        lastBangleStoredStepsDay = day;
        persistBangleStoredStepBaseline();
        return Math.max(0, delta);
    }

    private void loadBangleStoredStepBaselineIfNeeded(long day) {
        if (lastBangleStoredStepsDay != Long.MIN_VALUE) return;
        try {
            android.content.SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
            long savedDay = p.getLong("bangle_act_steps_day", Long.MIN_VALUE);
            int savedCum = p.getInt("bangle_act_steps_cum", -1);
            if (savedDay == day && savedCum >= 0) {
                lastBangleStoredStepsDay = savedDay;
                lastBangleStoredStepsCumulative = savedCum;
            }
        } catch (Exception ignored) {}
    }

    private void persistBangleStoredStepBaseline() {
        try {
            android.content.SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
            p.edit()
                    .putLong("bangle_act_steps_day", lastBangleStoredStepsDay)
                    .putInt("bangle_act_steps_cum", lastBangleStoredStepsCumulative)
                    .apply();
        } catch (Exception ignored) {}
    }

    private static long localDayKey(long tsMs) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(tsMs);
        int y = c.get(java.util.Calendar.YEAR);
        int d = c.get(java.util.Calendar.DAY_OF_YEAR);
        return ((long) y * 1000L) + (long) d;
    }

    private void sendBangleRealtimeForReading(SensorReading reading) {
        if (bangleJsCompat == null || reading == null || reading.sensor == null) return;
        try {
            if ("battery".equals(reading.sensor) && reading.valueNum != null) {
                int pct = (int) Math.round(reading.valueNum);
                boolean chg = batteryCollector != null && batteryCollector.isCharging();
                bangleJsCompat.sendStatus(pct, chg);
                return;
            }
            boolean changed = false;
            if ("heart_rate".equals(reading.sensor) && reading.valueNum != null) {
                lastBangleHr = (int) Math.round(reading.valueNum);
                if (bangleRealtimeHrm) bangleJsCompat.sendActivityRealtime(lastBangleHr, lastBangleSteps, 0);
                changed = lastBangleHr > 0;
            } else if ("steps".equals(reading.sensor) && reading.valueNum != null) {
                lastBangleSteps = (int) Math.round(reading.valueNum);
                if (bangleRealtimeStep) bangleJsCompat.sendActivityRealtime(lastBangleHr, lastBangleSteps, 0);
                changed = lastBangleSteps > 0;
            } else if ("activity".equals(reading.sensor) && reading.state != null) {
                // Map simple activity state to movement-ish value (0..255) for Bangle.js act.
                int mov = 0;
                String st = reading.state.toLowerCase();
                if (st.contains("run")) mov = 200;
                else if (st.contains("walk")) mov = 120;
                else if (st.contains("still")) mov = 20;
                else mov = 50;
                bangleJsCompat.sendActivityRealtime(lastBangleHr, lastBangleSteps, mov);
                changed = true;
            } else {
                return;
            }

            // Also emit a throttled non-realtime activity sample so Gadgetbridge stores it in DB
            // (GB persists act samples only when rt!=1). Realtime alone is not enough for history.
            if (changed) {
                long now = System.currentTimeMillis();
                if (now - lastBangleStoredActMs >= BANGLE_STORED_ACT_INTERVAL_MS) {
                    lastBangleStoredActMs = now;
                    int stepDelta = computeBangleStoredStepDelta(lastBangleSteps, now);
                    bangleJsCompat.sendActivity(lastBangleHr, stepDelta, 0, false);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Bangle realtime send failed", e);
        }
    }

    private PendingIntent mediaActionPendingIntent(String action) {
        Intent i = new Intent(this, WatchForegroundService.class).setAction(action);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getService(this, action.hashCode(), i, flags);
    }

    private void updateMusicNotification() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm == null) return;
            nm.notify(NOTIF_ID, buildNotification("droidwatch-sync running"));
        } catch (Exception e) {
            Log.w(TAG, "updateMusicNotification failed", e);
        }
    }

    private Notification buildNotification(String text) {
        // If we have MediaSession, show a media-style notification with transport controls.
        try {
            if (mediaSession != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                String title = "Nessuna traccia";
                String artist = "";
                boolean playing = false;
                JSONObject info = lastMusicInfo;
                JSONObject st = lastMusicState;
                if (info != null) {
                    String tr = info.optString("track", "").trim();
                    String ar = info.optString("artist", "").trim();
                    if (!tr.isEmpty()) title = tr;
                    if (!ar.isEmpty()) artist = ar;
                }
                if (st != null) {
                    Object raw = st.opt("state");
                    if (raw == null) raw = st.opt("playback_state");
                    if (raw instanceof Number) playing = (((Number) raw).intValue() == 1);
                    else if (raw != null) {
                        String sv = String.valueOf(raw).trim().toLowerCase(java.util.Locale.US);
                        playing = sv.equals("play") || sv.equals("playing") || sv.equals("1") || sv.equals("true");
                    }
                }
                Notification.Action prev = new Notification.Action.Builder(
                        android.R.drawable.ic_media_previous, "Prev", mediaActionPendingIntent(ACTION_MEDIA_PREV)).build();
                Notification.Action playPause = new Notification.Action.Builder(
                        playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                        playing ? "Pausa" : "Play",
                        mediaActionPendingIntent(ACTION_MEDIA_PLAYPAUSE)).build();
                Notification.Action next = new Notification.Action.Builder(
                        android.R.drawable.ic_media_next, "Next", mediaActionPendingIntent(ACTION_MEDIA_NEXT)).build();

                Notification.Builder b = new Notification.Builder(this, CHANNEL_ID)
                        .setContentTitle(title)
                        .setContentText(artist.isEmpty() ? text : artist)
                        .setSubText("M99 Music")
                        .setSmallIcon(android.R.drawable.ic_media_play)
                        .setOngoing(true)
                        .setVisibility(Notification.VISIBILITY_PUBLIC)
                        .setOnlyAlertOnce(true)
                        .addAction(prev)
                        .addAction(playPause)
                        .addAction(next)
                        .setStyle(new Notification.MediaStyle()
                                .setMediaSession(mediaSession.getSessionToken())
                                .setShowActionsInCompactView(0, 1, 2));
                return b.build();
            }
        } catch (Exception e) {
            Log.w(TAG, "build media notification failed, fallback", e);
        }
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("droidwatch-sync")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setOngoing(true)
                .build();
    }
}
