package com.m99.customwatchapp.db;

import android.content.Context;
import android.database.Cursor;

import androidx.annotation.NonNull;
import androidx.room.Database;
import androidx.room.Room;
import androidx.room.RoomDatabase;
import androidx.room.migration.Migration;
import androidx.sqlite.db.SupportSQLiteDatabase;

@Database(
        entities = {SampleEntity.class, OutboxEntity.class, DeviceStateEntity.class, ActivitySessionEntity.class, AlarmEntity.class, ReminderEntity.class, CalendarEventEntity.class, LoyaltyCardEntity.class, ContactEntity.class},
        version = 8,
        exportSchema = false
)
public abstract class WatchDatabase extends RoomDatabase {
    private static volatile WatchDatabase INSTANCE;

    /**
     * Schema 1 -> 2:
     * - adds the optional session columns to {@code samples} (startTs, endTs, durationMs, state);
     * - creates the {@code activity_sessions} table and its indices.
     *
     * <p>Existing {@code samples}/{@code outbox}/{@code device_state} rows are preserved.
     * The column/index definitions mirror exactly what Room generates for the current
     * entities, so Room's post-migration schema validation passes.</p>
     */
    public static final Migration MIGRATION_1_2 = new Migration(1, 2) {
        @Override
        public void migrate(@NonNull SupportSQLiteDatabase db) {
            addColumnIfMissing(db, "samples", "startTs", "INTEGER");
            addColumnIfMissing(db, "samples", "endTs", "INTEGER");
            addColumnIfMissing(db, "samples", "durationMs", "INTEGER");
            addColumnIfMissing(db, "samples", "state", "TEXT");

            // These indices already existed in v1; IF NOT EXISTS keeps old/dev installs valid.
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_samples_sensor_ts` ON `samples` (`sensor`, `ts`)");
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_samples_synced` ON `samples` (`synced`)");
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_samples_ts` ON `samples` (`ts`)");

            db.execSQL("CREATE TABLE IF NOT EXISTS `activity_sessions` ("
                    + "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, "
                    + "`type` TEXT NOT NULL, "
                    + "`startTs` INTEGER NOT NULL, "
                    + "`endTs` INTEGER NOT NULL, "
                    + "`confidence` REAL, "
                    + "`source` TEXT, "
                    + "`state` TEXT NOT NULL, "
                    + "`notes` TEXT, "
                    + "`synced` INTEGER NOT NULL)");
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_activity_sessions_type_startTs` ON `activity_sessions` (`type`, `startTs`)");
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_activity_sessions_endTs` ON `activity_sessions` (`endTs`)");
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_activity_sessions_synced` ON `activity_sessions` (`synced`)");
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_activity_sessions_startTs` ON `activity_sessions` (`startTs`)");
        }
    };

    /**
     * Schema 2 -> 3: adds local watch alarms table.
     */
    public static final Migration MIGRATION_2_3 = new Migration(2, 3) {
        @Override
        public void migrate(@NonNull SupportSQLiteDatabase db) {
            db.execSQL("CREATE TABLE IF NOT EXISTS `alarms` ("
                    + "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, "
                    + "`hour` INTEGER NOT NULL, "
                    + "`minute` INTEGER NOT NULL, "
                    + "`enabled` INTEGER NOT NULL, "
                    + "`label` TEXT, "
                    + "`daysMask` INTEGER NOT NULL, "
                    + "`vibrate` INTEGER NOT NULL, "
                    + "`ringtoneUri` TEXT, "
                    + "`snoozeMinutes` INTEGER NOT NULL, "
                    + "`createdTs` INTEGER NOT NULL)");
        }
    };

    /**
     * Schema 3 -> 4: adds reminders and calendar events synced from companion.
     */
    public static final Migration MIGRATION_3_4 = new Migration(3, 4) {
        @Override
        public void migrate(@NonNull SupportSQLiteDatabase db) {
            db.execSQL("CREATE TABLE IF NOT EXISTS `reminders` ("
                    + "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, "
                    + "`reminderId` TEXT, "
                    + "`message` TEXT, "
                    + "`timestamp` INTEGER, "
                    + "`date` TEXT, "
                    + "`repetition` TEXT, "
                    + "`rawJson` TEXT, "
                    + "`updatedTs` INTEGER NOT NULL)");
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_reminders_reminderId` ON `reminders` (`reminderId`)");
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_reminders_timestamp` ON `reminders` (`timestamp`)");

            db.execSQL("CREATE TABLE IF NOT EXISTS `calendar_events` ("
                    + "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, "
                    + "`eventId` TEXT, "
                    + "`type` TEXT, "
                    + "`title` TEXT, "
                    + "`description` TEXT, "
                    + "`location` TEXT, "
                    + "`startTs` INTEGER, "
                    + "`endTs` INTEGER, "
                    + "`allDay` INTEGER, "
                    + "`rawJson` TEXT, "
                    + "`updatedTs` INTEGER NOT NULL)");
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_calendar_events_eventId` ON `calendar_events` (`eventId`)");
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_calendar_events_startTs` ON `calendar_events` (`startTs`)");
        }
    };

    /**
     * Schema 4 -> 5: adds gbPosition to alarms for Gadgetbridge alarm_sync (stable position mapping).
     */
    public static final Migration MIGRATION_4_5 = new Migration(4, 5) {
        @Override
        public void migrate(@NonNull SupportSQLiteDatabase db) {
            addColumnIfMissing(db, "alarms", "gbPosition", "INTEGER");
        }
    };

    /**
     * Schema 5 -> 6: stores Clock provider alarm id for provider-API sync mode.
     */
    public static final Migration MIGRATION_5_6 = new Migration(5, 6) {
        @Override
        public void migrate(@NonNull SupportSQLiteDatabase db) {
            addColumnIfMissing(db, "alarms", "clockProviderId", "INTEGER");
        }
    };

    /**
     * Schema 6 -> 7: adds loyalty cards synced from Gadgetbridge (Catima / FossWallet).
     */
    public static final Migration MIGRATION_6_7 = new Migration(6, 7) {
        @Override
        public void migrate(@NonNull SupportSQLiteDatabase db) {
            db.execSQL("CREATE TABLE IF NOT EXISTS `loyalty_cards` ("
                    + "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, "
                    + "`cardId` TEXT, "
                    + "`name` TEXT, "
                    + "`value` TEXT, "
                    + "`type` TEXT, "
                    + "`expiration` INTEGER, "
                    + "`color` INTEGER, "
                    + "`balance` TEXT, "
                    + "`note` TEXT, "
                    + "`rawJson` TEXT, "
                    + "`updatedTs` INTEGER NOT NULL)");
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_loyalty_cards_cardId` ON `loyalty_cards` (`cardId`)");
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_loyalty_cards_name` ON `loyalty_cards` (`name`)");
        }
    };

    /**
     * Schema 7 -> 8: adds contacts synced from Gadgetbridge (new DroidWatch protocol, Bangle-compatible).
     */
    public static final Migration MIGRATION_7_8 = new Migration(7, 8) {
        @Override
        public void migrate(@NonNull SupportSQLiteDatabase db) {
            db.execSQL("CREATE TABLE IF NOT EXISTS `contacts` ("
                    + "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, "
                    + "`contactId` TEXT, "
                    + "`name` TEXT, "
                    + "`number` TEXT, "
                    + "`rawJson` TEXT, "
                    + "`updatedTs` INTEGER NOT NULL)");
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_contacts_contactId` ON `contacts` (`contactId`)");
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_contacts_name` ON `contacts` (`name`)");
        }
    };

    private static void addColumnIfMissing(SupportSQLiteDatabase db, String table, String column, String type) {
        if (!hasColumn(db, table, column)) {
            db.execSQL("ALTER TABLE `" + table + "` ADD COLUMN `" + column + "` " + type);
        }
    }

    private static boolean hasColumn(SupportSQLiteDatabase db, String table, String column) {
        try (Cursor cursor = db.query("PRAGMA table_info(`" + table + "`)")) {
            int nameIndex = cursor.getColumnIndex("name");
            if (nameIndex < 0) return false;
            while (cursor.moveToNext()) {
                if (column.equals(cursor.getString(nameIndex))) return true;
            }
        }
        return false;
    }

    public abstract WatchDao watchDao();

    public static WatchDatabase getInstance(Context context) {
        if (INSTANCE == null) {
            synchronized (WatchDatabase.class) {
                if (INSTANCE == null) {
                    INSTANCE = Room.databaseBuilder(
                                    context.getApplicationContext(),
                                    WatchDatabase.class,
                                    "gadgetbridge_watch.db")
                            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8)
                            .build();
                }
            }
        }
        return INSTANCE;
    }
}
