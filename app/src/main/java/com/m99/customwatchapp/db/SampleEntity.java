package com.m99.customwatchapp.db;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.Index;
import androidx.room.PrimaryKey;

/** Normalized sensor sample - append-only source of truth. */
@Entity(tableName = "samples", indices = {
        @Index(value = {"sensor", "ts"}),
        @Index(value = {"synced"}),
        @Index(value = {"ts"})
})
public class SampleEntity {
    @PrimaryKey(autoGenerate = true)
    public long id;

    @NonNull
    public String sensor = "";

    public long ts;

    public Double valueNum;
    public String valueText;

    public String unit;
    public String accuracy;
    public Double confidence;

    /** sensor_manager | vendor_intent | derived | sysfs | manual */
    public String source;

    /** ok | estimated | invalid */
    public String quality;

    public String rawJson;

    /** Optional session fields (activity sessions, etc.). */
    public Long startTs;
    public Long endTs;
    public Long durationMs;
    public String state;

    public boolean synced;
}
