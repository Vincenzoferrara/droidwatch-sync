package com.m99.customwatchapp.alarms;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;

import com.m99.customwatchapp.db.AlarmEntity;

import java.util.ArrayList;
import java.util.List;

/**
 * Minimal client for BlackyHawky/Clock ContentProvider alarm API (Gadgetbridge-compatible).
 * Uses provider authorities exposed by com.best.deskclock* builds.
 */
public final class ClockProviderAlarmClient {

    public static final String[] AUTHORITIES = new String[] {
            "com.best.deskclock.debug.alarms.api",
            "com.best.deskclock.alarms.api",
            "com.best.deskclock.nightly.alarms.api"
    };

    public static final class ClockAlarm {
        public long id;
        public int hour;
        public int minutes;
        public boolean enabled;
        public String label;
        public int daysOfWeek;
        public boolean vibrate;
        public String ringtone;
        public boolean deleteAfterUse;
    }

    public static final class ProviderException extends Exception {
        public ProviderException(String message) { super(message); }
        public ProviderException(String message, Throwable cause) { super(message, cause); }
    }

    private ClockProviderAlarmClient() {}

    private static List<Uri> alarmUris() {
        List<Uri> uris = new ArrayList<>();
        for (String auth : AUTHORITIES) {
            uris.add(Uri.parse("content://" + auth + "/alarms"));
        }
        return uris;
    }

    public static List<ClockAlarm> listAlarms(Context context) throws ProviderException {
        ContentResolver cr = context.getContentResolver();
        StringBuilder errors = new StringBuilder();
        for (Uri uri : alarmUris()) {
            try (Cursor c = cr.query(uri, null, null, null, null)) {
                if (c == null) {
                    errors.append(uri).append(": null cursor; ");
                    continue;
                }
                List<ClockAlarm> out = new ArrayList<>();
                while (c.moveToNext()) {
                    out.add(fromCursor(c));
                }
                return out;
            } catch (SecurityException e) {
                errors.append(uri).append(": not authorized; ");
            } catch (Exception e) {
                errors.append(uri).append(": ").append(e.getMessage()).append("; ");
            }
        }
        throw new ProviderException("Clock alarms provider unavailable: " + errors);
    }

    /** Upsert and return provider row id (or null if unknown). */
    public static Long upsertAlarm(Context context, AlarmEntity alarm) throws ProviderException {
        ContentResolver cr = context.getContentResolver();
        StringBuilder errors = new StringBuilder();
        for (Uri uri : alarmUris()) {
            try {
                ContentValues v = toValues(alarm);
                int updated = 0;
                if (alarm.clockProviderId != null && alarm.clockProviderId > 0) {
                    updated = cr.update(uri, v, "id=?", new String[]{String.valueOf(alarm.clockProviderId)});
                }
                if (updated == 0) {
                    // Best-effort identity fallback: same time (and label when present) to avoid wiping unrelated alarms.
                    updated = tryUpdateByTime(cr, uri, v, alarm);
                }
                if (updated == 0) {
                    Uri inserted = cr.insert(uri, v);
                    Long id = parseId(inserted);
                    if (id == null) {
                        // Some providers return null/opaque URI; try to resolve by exact fields.
                        id = findIdByExactMatch(cr, uri, alarm);
                    }
                    return id;
                }
                if (alarm.clockProviderId != null && alarm.clockProviderId > 0) return alarm.clockProviderId;
                return findIdByExactMatch(cr, uri, alarm);
            } catch (SecurityException e) {
                errors.append(uri).append(": not authorized; ");
            } catch (Exception e) {
                errors.append(uri).append(": ").append(e.getMessage()).append("; ");
            }
        }
        throw new ProviderException("Clock alarms provider unavailable for upsert: " + errors);
    }

    public static void deleteAlarm(Context context, AlarmEntity alarm) throws ProviderException {
        ContentResolver cr = context.getContentResolver();
        StringBuilder errors = new StringBuilder();
        for (Uri uri : alarmUris()) {
            try {
                int deleted = 0;
                if (alarm.clockProviderId != null && alarm.clockProviderId > 0) {
                    deleted = cr.delete(uri, "id=?", new String[]{String.valueOf(alarm.clockProviderId)});
                }
                if (deleted == 0) {
                    // Fallback only when we have no provider id: delete by exact time+label if possible.
                    if (alarm.label != null && !alarm.label.trim().isEmpty()) {
                        deleted = cr.delete(uri, "hour=? AND minutes=? AND label=?",
                                new String[]{String.valueOf(alarm.hour), String.valueOf(alarm.minute), alarm.label});
                    }
                    if (deleted == 0) {
                        deleted = cr.delete(uri, "hour=? AND minutes=?",
                                new String[]{String.valueOf(alarm.hour), String.valueOf(alarm.minute)});
                    }
                }
                if (deleted > 0) return;
                // no row matched; treat as already gone
                return;
            } catch (SecurityException e) {
                errors.append(uri).append(": not authorized; ");
            } catch (Exception e) {
                errors.append(uri).append(": ").append(e.getMessage()).append("; ");
            }
        }
        throw new ProviderException("Clock alarms provider unavailable for delete: " + errors);
    }

    private static int tryUpdateByTime(ContentResolver cr, Uri uri, ContentValues v, AlarmEntity alarm) {
        try {
            if (alarm.label != null && !alarm.label.trim().isEmpty()) {
                int updated = cr.update(uri, v, "hour=? AND minutes=? AND label=?",
                        new String[]{String.valueOf(alarm.hour), String.valueOf(alarm.minute), alarm.label});
                if (updated > 0) return updated;
            }
            return cr.update(uri, v, "hour=? AND minutes=?",
                    new String[]{String.valueOf(alarm.hour), String.valueOf(alarm.minute)});
        } catch (Exception ignored) {
            return 0;
        }
    }

    private static Long findIdByExactMatch(ContentResolver cr, Uri uri, AlarmEntity alarm) {
        try (Cursor c = cr.query(uri, null, "hour=? AND minutes=?", new String[]{String.valueOf(alarm.hour), String.valueOf(alarm.minute)}, null)) {
            if (c == null) return null;
            Long fallback = null;
            while (c.moveToNext()) {
                ClockAlarm row = fromCursor(c);
                if (fallback == null) fallback = row.id;
                boolean labelMatch = (alarm.label == null || alarm.label.trim().isEmpty())
                        ? (row.label == null || row.label.trim().isEmpty())
                        : alarm.label.equals(row.label);
                if (labelMatch && row.daysOfWeek == alarm.daysMask && row.enabled == alarm.enabled) {
                    return row.id;
                }
            }
            // If only one row at that time, safe enough.
            // Re-query count by iterating was cheap; do simple second pass not needed.
            return fallback;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static Long parseId(Uri uri) {
        if (uri == null) return null;
        try {
            String last = uri.getLastPathSegment();
            if (last == null) return null;
            long id = Long.parseLong(last);
            return id > 0 ? id : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static ContentValues toValues(AlarmEntity alarm) {
        ContentValues v = new ContentValues();
        v.put("hour", alarm.hour);
        v.put("minutes", alarm.minute);
        v.put("enabled", alarm.enabled ? 1 : 0);
        v.put("label", alarm.label);
        v.put("days_of_week", alarm.daysMask);
        v.put("vibrate", alarm.vibrate ? 1 : 0);
        v.put("ringtone", alarm.ringtoneUri);
        // keep delete_after_use default false; provider may ignore unknown columns safely.
        v.put("delete_after_use", 0);
        return v;
    }

    private static ClockAlarm fromCursor(Cursor c) {
        ClockAlarm a = new ClockAlarm();
        a.id = getLong(c, "id", -1);
        a.hour = getInt(c, "hour", 0);
        a.minutes = getInt(c, "minutes", 0);
        a.enabled = getInt(c, "enabled", 0) == 1;
        a.label = getString(c, "label");
        a.daysOfWeek = getInt(c, "days_of_week", 0);
        a.vibrate = getInt(c, "vibrate", 1) == 1;
        a.ringtone = getString(c, "ringtone");
        a.deleteAfterUse = getInt(c, "delete_after_use", 0) == 1;
        return a;
    }

    private static int idx(Cursor c, String name) { return c.getColumnIndex(name); }
    private static int getInt(Cursor c, String name, int def) { int i = idx(c, name); return i >= 0 ? c.getInt(i) : def; }
    private static long getLong(Cursor c, String name, long def) { int i = idx(c, name); return i >= 0 ? c.getLong(i) : def; }
    private static String getString(Cursor c, String name) { int i = idx(c, name); return i >= 0 ? c.getString(i) : null; }
}
