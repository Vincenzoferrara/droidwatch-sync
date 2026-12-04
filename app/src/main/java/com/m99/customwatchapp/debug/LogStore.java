package com.m99.customwatchapp.debug;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Small in-memory ring buffer for app logs, readable via UI and debug HTTP server. */
public class LogStore {
    public static final String CAT_STEPS = "steps";
    public static final String CAT_HEART_RATE = "heart_rate";
    public static final String CAT_BATTERY = "battery";
    public static final String CAT_ACTIVITY = "activity";
    public static final String CAT_SLEEP = "sleep";
    public static final String CAT_BLE = "ble";
    public static final String CAT_NOTIFICATION = "notification";
    public static final String CAT_LIGHT = "light";
    public static final String CAT_PROXIMITY = "proximity";
    public static final String CAT_ROTARY = "rotary_encoder";
    public static final String CAT_SENSOR = "sensor";
    public static final String CAT_ALARM = "alarm";
    public static final String CAT_GENERAL = "general";

    public static final String[] ALL_CATEGORIES = {
            CAT_STEPS, CAT_HEART_RATE, CAT_BATTERY, CAT_ACTIVITY, CAT_SLEEP, CAT_BLE, CAT_NOTIFICATION,
            CAT_LIGHT, CAT_PROXIMITY, CAT_ROTARY, CAT_SENSOR, CAT_ALARM, CAT_GENERAL
    };

    private static final String PREFS = "gbw_log_prefs";
    private static final String PREF_PREFIX = "log_cat_";
    private static final int MAX_LINES = 500;
    private static final LogStore INSTANCE = new LogStore();

    private final Deque<String> lines = new ArrayDeque<>();
    private final SimpleDateFormat fmt = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);
    private final Map<String, Boolean> enabled = new LinkedHashMap<>();
    private volatile boolean prefsLoaded = false;

    private LogStore() {
        for (String c : ALL_CATEGORIES) enabled.put(c, Boolean.TRUE);
    }

    public static LogStore getInstance() { return INSTANCE; }

    /** Load enabled/disabled category preferences. Safe to call multiple times. */
    public synchronized void init(Context context) {
        if (context == null) return;
        try {
            SharedPreferences sp = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            for (String c : ALL_CATEGORIES) {
                enabled.put(c, sp.getBoolean(PREF_PREFIX + c, true));
            }
            prefsLoaded = true;
        } catch (Exception ignored) {
        }
    }

    public synchronized boolean isEnabled(String category) {
        Boolean v = enabled.get(normalizeCategory(category));
        return v == null || v;
    }

    public synchronized void setEnabled(Context context, String category, boolean on) {
        String c = normalizeCategory(category);
        enabled.put(c, on);
        if (context != null) {
            try {
                SharedPreferences sp = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
                sp.edit().putBoolean(PREF_PREFIX + c, on).apply();
                prefsLoaded = true;
            } catch (Exception ignored) {
            }
        }
    }

    public synchronized Map<String, Boolean> getCategoryStates() {
        LinkedHashMap<String, Boolean> copy = new LinkedHashMap<>();
        for (String c : ALL_CATEGORIES) {
            Boolean v = enabled.get(c);
            copy.put(c, v == null || v);
        }
        return Collections.unmodifiableMap(copy);
    }

    /** Backward-compatible: defaults to GENERAL category. */
    public void add(String msg) {
        add(CAT_GENERAL, msg);
    }

    public synchronized void add(String category, String msg) {
        String c = normalizeCategory(category);
        if (!isEnabled(c)) return;
        String line = fmt.format(new Date()) + " [" + c + "] " + (msg == null ? "null" : msg);
        if (lines.size() >= MAX_LINES) {
            lines.removeFirst();
        }
        lines.addLast(line);
    }

    public synchronized List<String> snapshot() {
        return new ArrayList<>(lines);
    }

    public synchronized String tail(int n) {
        List<String> all = new ArrayList<>(lines);
        int from = Math.max(0, all.size() - Math.max(0, n));
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < all.size(); i++) {
            sb.append(all.get(i)).append('\n');
        }
        return sb.toString();
    }

    public synchronized void clear() {
        lines.clear();
    }

    public synchronized int size() { return lines.size(); }

    private static String normalizeCategory(String category) {
        if (category == null) return CAT_GENERAL;
        for (String c : ALL_CATEGORIES) {
            if (c.equals(category)) return c;
        }
        return CAT_GENERAL;
    }
}
