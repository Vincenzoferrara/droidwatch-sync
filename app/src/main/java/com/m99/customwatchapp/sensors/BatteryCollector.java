package com.m99.customwatchapp.sensors;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.util.Log;

import com.m99.customwatchapp.debug.LogStore;

import java.util.ArrayList;
import java.util.List;

/** Battery collector via ACTION_BATTERY_CHANGED. Source: battery_manager. */
public class BatteryCollector implements SensorCollector {
    private static final String TAG = "GBW/Battery";
    private static final long MIN_INTERVAL_MS = 60_000L;

    public interface ChargingListener {
        void onChargingStateChanged(boolean charging);
    }

    private final Context context;
    private final SensorManagerCollector.ReadingListener listener;
    private BroadcastReceiver receiver;
    private long lastEmitMs = 0;
    private volatile Boolean lastCharging = null;
    private volatile int lastLevel = -1;
    private volatile ChargingListener chargingListener;

    public BatteryCollector(Context context, SensorManagerCollector.ReadingListener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    public void setChargingListener(ChargingListener chargingListener) {
        this.chargingListener = chargingListener;
        Boolean current = lastCharging;
        if (current != null && chargingListener != null) {
            chargingListener.onChargingStateChanged(current);
        }
    }

    public boolean isCharging() {
        Boolean current = lastCharging;
        return current != null && current;
    }

    public int getLastLevel() {
        return lastLevel;
    }

    @Override
    public String getSourceName() { return "battery_manager"; }

    @Override
    public List<SensorCapability> getCapabilities() {
        List<SensorCapability> caps = new ArrayList<>();
        caps.add(new SensorCapability("battery", true, true, true, false, getSourceName()));
        return caps;
    }

    @Override
    public void start() {
        if (receiver != null) return;
        receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context ctx, Intent intent) {
                handleIntent(intent);
            }
        };
        IntentFilter filter = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
        Intent sticky = context.registerReceiver(receiver, filter);
        if (sticky != null) handleIntent(sticky);
        Log.i(TAG, "BatteryCollector started");
    }

    @Override
    public void stop() {
        if (receiver != null) {
            try { context.unregisterReceiver(receiver); } catch (Exception ignored) { }
            receiver = null;
        }
    }

    @Override
    public boolean hasAnySupportedCapability() { return true; }

    @Override
    public void requestRefresh() {
        Log.i(TAG, "Refresh requested");
        LogStore.getInstance().add(LogStore.CAT_BATTERY, "BatteryCollector: refresh requested");
        try {
            Intent sticky = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (sticky == null) {
                Log.w(TAG, "Refresh: no sticky ACTION_BATTERY_CHANGED intent");
                LogStore.getInstance().add(LogStore.CAT_BATTERY, "BatteryCollector: no sticky battery intent available");
                return;
            }
            lastEmitMs = 0; // bypass throttle for user-triggered refresh
            handleIntent(sticky);
            LogStore.getInstance().add(LogStore.CAT_BATTERY, "BatteryCollector: refreshed from battery intent");
        } catch (Exception e) {
            Log.w(TAG, "Refresh failed", e);
            LogStore.getInstance().add(LogStore.CAT_BATTERY, "BatteryCollector: refresh failed: " + e.getMessage());
        }
    }

    private void handleIntent(Intent intent) {
        if (intent == null) return;

        int plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
        int status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        boolean charging = plugged != 0
                || status == BatteryManager.BATTERY_STATUS_CHARGING
                || status == BatteryManager.BATTERY_STATUS_FULL;
        Boolean prev = lastCharging;
        if (prev == null || prev != charging) {
            lastCharging = charging;
            Log.i(TAG, "Charging state: " + charging + " plugged=" + plugged + " status=" + status);
            ChargingListener cl = chargingListener;
            if (cl != null) {
                try {
                    cl.onChargingStateChanged(charging);
                } catch (Exception e) {
                    Log.w(TAG, "ChargingListener failed", e);
                }
            }
        }

        long now = System.currentTimeMillis();
        if (now - lastEmitMs < MIN_INTERVAL_MS) return;
        int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
        if (level < 0 || scale <= 0) return;
        lastEmitMs = now;
        int pct = Math.round((level * 100.0f) / scale);
        lastLevel = pct;
        SensorReading r = new SensorReading();
        r.sensor = "battery";
        r.ts = now;
        r.unit = "%";
        r.source = getSourceName();
        r.quality = "ok";
        r.accuracy = "high";
        r.valueNum = (double) pct;
        if (listener != null) listener.onReading(r);
    }
}
