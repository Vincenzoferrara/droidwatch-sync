package com.m99.customwatchapp.db;

import androidx.room.Entity;
import androidx.room.Index;
import androidx.room.PrimaryKey;

/** Reminder synced from companion. Stored locally for simple list display. */
@Entity(tableName = "reminders", indices = {
        @Index(value = {"reminderId"}),
        @Index(value = {"timestamp"})
})
public class ReminderEntity {
    @PrimaryKey(autoGenerate = true)
    public long id;

    /** Remote reminder identifier from companion, if provided. */
    public String reminderId;

    public String message;

    /** Epoch millis timestamp, if provided by companion. */
    public Long timestamp;

    /** Raw date string from companion, if provided. */
    public String date;

    /** Repetition rule/value from companion, stored as string for flexibility. */
    public String repetition;

    /** Raw JSON payload for the reminder object (for debugging/future fields). */
    public String rawJson;

    public long updatedTs;
}
