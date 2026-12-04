package com.m99.customwatchapp.db;

import androidx.room.Entity;
import androidx.room.Index;
import androidx.room.PrimaryKey;

/** Outbox row for incremental sync. Deleted only after sync_ack. */
@Entity(tableName = "outbox", indices = {
        @Index(value = {"sampleId"}),
        @Index(value = {"acked"}),
        @Index(value = {"createdTs"})
})
public class OutboxEntity {
    @PrimaryKey(autoGenerate = true)
    public long id;

    public long sampleId;
    public long createdTs;
    public boolean acked;
}
