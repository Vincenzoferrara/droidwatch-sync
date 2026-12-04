package com.m99.customwatchapp.db;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.Index;
import androidx.room.PrimaryKey;

/**
 * Detected activity session (start/end). Source of truth for on-device activity recognition.
 * Sessions are emitted to GB as protocol samples (sensor="activity") when they close.
 */
@Entity(tableName = "activity_sessions", indices = {
        @Index(value = {"type", "startTs"}),
        @Index(value = {"endTs"}),
        @Index(value = {"synced"}),
        @Index(value = {"startTs"})
})
public class ActivitySessionEntity {
    @PrimaryKey(autoGenerate = true)
    public long id;

    /** walking | running | still | unknown (extensible). */
    @NonNull
    public String type = "unknown";

    public long startTs;
    /** 0 while session is ongoing. */
    public long endTs;

    /** 0..1 heuristic confidence, or null if unavailable. */
    public Double confidence;

    /** derived_accel | sensor_manager | play_services | manual */
    public String source;

    /** open | closed */
    @NonNull
    public String state = "open";

    /** Optional note/debug (e.g. reason, thresholds). */
    public String notes;

    public boolean synced;
}
