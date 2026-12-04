package com.m99.customwatchapp.db;

import androidx.room.Entity;
import androidx.room.Index;
import androidx.room.PrimaryKey;

/** Calendar event synced from companion. Minimal local storage/display. */
@Entity(tableName = "calendar_events", indices = {
        @Index(value = {"eventId"}),
        @Index(value = {"startTs"})
})
public class CalendarEventEntity {
    @PrimaryKey(autoGenerate = true)
    public long id;

    /** Remote event identifier from companion, if provided. */
    public String eventId;

    /** Event type from companion (e.g. calendar type), if provided. */
    public String type;

    public String title;
    public String description;
    public String location;

    /** Epoch millis start/end, if provided. */
    public Long startTs;
    public Long endTs;

    public Boolean allDay;

    /** Raw JSON payload for the event object (for debugging/future fields). */
    public String rawJson;

    public long updatedTs;
}
