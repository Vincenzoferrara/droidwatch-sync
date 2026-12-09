package com.m99.customwatchapp.db;

import androidx.room.Dao;
import androidx.room.Delete;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;
import androidx.room.Transaction;
import androidx.room.Update;

import java.util.List;

@Dao
public interface WatchDao {

    @Insert
    long insertSample(SampleEntity sample);

    @Insert
    void insertOutbox(OutboxEntity outbox);

    @Transaction
    default long insertSampleWithOutbox(SampleEntity sample) {
        long sampleId = insertSample(sample);
        OutboxEntity outbox = new OutboxEntity();
        outbox.sampleId = sampleId;
        outbox.createdTs = sample.ts;
        outbox.acked = false;
        insertOutbox(outbox);
        return sampleId;
    }

    @Query("SELECT * FROM samples WHERE id > :sinceId ORDER BY id ASC LIMIT :limit")
    List<SampleEntity> getSamplesSince(long sinceId, int limit);

    @Query("SELECT * FROM samples WHERE id > :sinceId AND sensor IN (:sensors) ORDER BY id ASC LIMIT :limit")
    List<SampleEntity> getSamplesSinceForSensors(long sinceId, List<String> sensors, int limit);

    /** Activity history export (actfetch): rows in a timestamp window, oldest first. */
    @Query("SELECT * FROM samples WHERE sensor IN (:sensors) AND ts >= :fromTs AND ts <= :toTs ORDER BY ts ASC, id ASC LIMIT :limit")
    List<SampleEntity> getSamplesInRangeForSensors(long fromTs, long toTs, List<String> sensors, int limit);

    /** Baseline for step deltas when an actfetch window starts mid-day. */
    @Query("SELECT * FROM samples WHERE sensor = :sensor AND ts < :beforeTs ORDER BY ts DESC, id DESC LIMIT 1")
    SampleEntity getLatestSampleBefore(String sensor, long beforeTs);

    @Query("UPDATE samples SET synced = 1 WHERE id <= :ackedToId AND synced = 0")
    void markSamplesSynced(long ackedToId);

    @Query("UPDATE outbox SET acked = 1 WHERE sampleId <= :ackedToId AND acked = 0")
    void markOutboxAcked(long ackedToId);

    @Query("DELETE FROM outbox WHERE acked = 1 AND sampleId <= :ackedToId")
    void deleteAckedOutboxThrough(long ackedToId);

    @Transaction
    default void applySyncAck(long ackedToId) {
        markSamplesSynced(ackedToId);
        markOutboxAcked(ackedToId);
        deleteAckedOutboxThrough(ackedToId);
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void putState(DeviceStateEntity state);

    @Query("SELECT value FROM device_state WHERE `key` = :key LIMIT 1")
    String getState(String key);

    @Query("SELECT COUNT(*) FROM samples")
    long countSamples();

    @Query("SELECT COUNT(*) FROM outbox WHERE acked = 0")
    long countPendingOutbox();

    @Query("SELECT * FROM samples WHERE sensor = :sensor ORDER BY ts DESC LIMIT 1")
    SampleEntity getLatestSample(String sensor);

    @Query("SELECT * FROM samples ORDER BY id DESC LIMIT :limit")
    List<SampleEntity> getRecentSamples(int limit);

    // --- Activity sessions ---

    @Insert
    long insertActivitySession(ActivitySessionEntity session);

    @Query("UPDATE activity_sessions SET endTs = :endTs, state = 'closed', confidence = :confidence, notes = :notes, synced = 0 WHERE id = :id AND state = 'open'")
    int closeActivitySession(long id, long endTs, Double confidence, String notes);

    @Query("SELECT * FROM activity_sessions WHERE state = 'open' ORDER BY startTs DESC LIMIT 1")
    ActivitySessionEntity getOpenActivitySession();

    @Query("SELECT * FROM activity_sessions WHERE state = 'open' AND type = :type ORDER BY startTs DESC LIMIT 1")
    ActivitySessionEntity getOpenActivitySessionByType(String type);

    @Query("SELECT * FROM activity_sessions ORDER BY startTs DESC LIMIT :limit")
    List<ActivitySessionEntity> getRecentActivitySessions(int limit);

    @Query("UPDATE activity_sessions SET synced = 1 WHERE id = :id")
    void markActivitySessionSynced(long id);

    // --- Alarms (local watch only) ---

    @Insert
    long insertAlarm(AlarmEntity alarm);

    @Update
    void updateAlarm(AlarmEntity alarm);

    @Delete
    void deleteAlarm(AlarmEntity alarm);

    @Query("DELETE FROM alarms WHERE id = :id")
    void deleteAlarmById(long id);

    @Query("SELECT * FROM alarms ORDER BY hour ASC, minute ASC, id ASC")
    List<AlarmEntity> getAllAlarms();

    @Query("SELECT * FROM alarms WHERE enabled = 1 ORDER BY hour ASC, minute ASC, id ASC")
    List<AlarmEntity> getEnabledAlarms();

    @Query("SELECT * FROM alarms WHERE id = :id LIMIT 1")
    AlarmEntity getAlarmById(long id);

    @Query("SELECT * FROM alarms WHERE gbPosition = :gbPosition LIMIT 1")
    AlarmEntity getAlarmByGbPosition(int gbPosition);

    @Query("SELECT * FROM alarms WHERE gbPosition IS NOT NULL ORDER BY gbPosition ASC")
    List<AlarmEntity> getGbManagedAlarms();

    // --- Reminders (synced from companion) ---

    @Insert
    long insertReminder(ReminderEntity reminder);

    @Update
    void updateReminder(ReminderEntity reminder);

    @Query("SELECT * FROM reminders WHERE reminderId = :reminderId LIMIT 1")
    ReminderEntity getReminderByReminderId(String reminderId);

    @Query("SELECT * FROM reminders ORDER BY CASE WHEN timestamp IS NULL THEN 1 ELSE 0 END, timestamp ASC, updatedTs DESC, id DESC")
    List<ReminderEntity> getAllReminders();

    @Query("DELETE FROM reminders WHERE reminderId = :reminderId")
    void deleteReminderByReminderId(String reminderId);

    @Query("DELETE FROM reminders")
    void deleteAllReminders();

    @Transaction
    default void upsertReminderByReminderId(ReminderEntity reminder) {
        if (reminder == null) return;
        if (reminder.reminderId != null && !reminder.reminderId.trim().isEmpty()) {
            ReminderEntity existing = getReminderByReminderId(reminder.reminderId);
            if (existing != null) {
                reminder.id = existing.id;
                updateReminder(reminder);
                return;
            }
        }
        insertReminder(reminder);
    }

    // --- Calendar events (synced from companion) ---

    @Insert
    long insertCalendarEvent(CalendarEventEntity event);

    @Update
    void updateCalendarEvent(CalendarEventEntity event);

    @Query("SELECT * FROM calendar_events WHERE eventId = :eventId AND ((:type IS NULL AND type IS NULL) OR type = :type) LIMIT 1")
    CalendarEventEntity getCalendarEventByEventIdAndType(String eventId, String type);

    @Query("SELECT * FROM calendar_events ORDER BY CASE WHEN startTs IS NULL THEN 1 ELSE 0 END, startTs ASC, updatedTs DESC, id DESC")
    List<CalendarEventEntity> getAllCalendarEvents();

    @Query("DELETE FROM calendar_events WHERE eventId = :eventId AND ((:type IS NULL AND type IS NULL) OR type = :type)")
    void deleteCalendarEventByEventIdAndType(String eventId, String type);

    @Query("DELETE FROM calendar_events")
    void deleteAllCalendarEvents();

    @Transaction
    default void upsertCalendarEventByEventId(CalendarEventEntity event) {
        if (event == null) return;
        if (event.eventId != null && !event.eventId.trim().isEmpty()) {
            CalendarEventEntity existing = getCalendarEventByEventIdAndType(event.eventId, event.type);
            if (existing != null) {
                event.id = existing.id;
                updateCalendarEvent(event);
                return;
            }
        }
        insertCalendarEvent(event);
    }

    // --- Loyalty cards (synced from companion) ---

    @Insert
    long insertLoyaltyCard(LoyaltyCardEntity card);

    @Query("SELECT * FROM loyalty_cards ORDER BY CASE WHEN name IS NULL THEN 1 ELSE 0 END, name COLLATE NOCASE ASC, id ASC")
    List<LoyaltyCardEntity> getAllLoyaltyCards();

    @Query("SELECT * FROM loyalty_cards WHERE id = :id LIMIT 1")
    LoyaltyCardEntity getLoyaltyCardById(long id);

    @Query("DELETE FROM loyalty_cards")
    void deleteAllLoyaltyCards();

    /**
     * Gadgetbridge sends the full supported card set in one {@code {"t":"cards","d":[...]}}
     * message, so a sync replaces local state rather than merging it.
     */
    @Transaction
    default void replaceAllLoyaltyCards(List<LoyaltyCardEntity> cards) {
        deleteAllLoyaltyCards();
        if (cards == null) return;
        for (LoyaltyCardEntity card : cards) {
            if (card != null) insertLoyaltyCard(card);
        }
    }
}
