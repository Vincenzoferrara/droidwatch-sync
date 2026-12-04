package com.m99.customwatchapp.db;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.Ignore;
import androidx.room.PrimaryKey;

/** Simple key/value device state (last_sync_id, caps, clock_offset...). */
@Entity(tableName = "device_state")
public class DeviceStateEntity {
    @PrimaryKey
    @NonNull
    public String key = "";

    public String value;

    public DeviceStateEntity() {}

    @Ignore
    public DeviceStateEntity(@NonNull String key, String value) {
        this.key = key;
        this.value = value;
    }
}
