package com.m99.customwatchapp.db;

import androidx.room.Entity;
import androidx.room.Index;
import androidx.room.PrimaryKey;

/**
 * Contact synced from Gadgetbridge (DroidWatch Sync device, Bangle-compatible protocol).
 * Full-replace sync on each contacts message (simple and deterministic).
 */
@Entity(tableName = "contacts", indices = {
        @Index(value = {"contactId"}),
        @Index(value = {"name"})
})
public class ContactEntity {
    @PrimaryKey(autoGenerate = true)
    public long id;

    /** Remote contact identifier (optional, if provided by sender). */
    public String contactId;

    public String name;
    public String number;

    /** Raw JSON object for this contact (debug/future fields). */
    public String rawJson;

    public long updatedTs;
}
