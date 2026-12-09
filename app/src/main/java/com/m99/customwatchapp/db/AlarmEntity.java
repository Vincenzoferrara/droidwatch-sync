package com.m99.customwatchapp.db;

import androidx.room.Entity;
import androidx.room.PrimaryKey;

/** Local watch alarm. daysMask bits: 0=Mon,1=Tue,2=Wed,3=Thu,4=Fri,5=Sat,6=Sun. 0 = one-shot. */
@Entity(tableName = "alarms")
public class AlarmEntity {
    @PrimaryKey(autoGenerate = true)
    public long id;

    public int hour;   // 0-23
    public int minute; // 0-59
    public boolean enabled;
    public String label;
    /** Bitmask for repeat days, 0 means one-shot. */
    public int daysMask;
    public boolean vibrate;
    /** Content URI string for ringtone; null/empty = default alarm sound. */
    public String ringtoneUri;
    public int snoozeMinutes;
    public long createdTs;
    /**
     * Gadgetbridge alarm position for GB-managed alarms; null for local watch-only alarms.
     * Used as stable identity for alarm_sync full-list semantics.
     */
    public Integer gbPosition;

    /** Clock ContentProvider alarm id when using Clock provider API mode. */
    public Long clockProviderId;

    public boolean isRepeating() {
        return daysMask != 0;
    }

    public boolean repeatsOnDay(int dayBit) {
        return (daysMask & (1 << dayBit)) != 0;
    }
}
