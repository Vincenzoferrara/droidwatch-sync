package com.m99.customwatchapp.protocol;

/** Protocol message types (v0/v1, backward compatible). */
public final class MessageType {
    private MessageType() {}

    public static final String HELLO = "hello";
    public static final String CAPS = "caps";
    public static final String SAMPLE = "sample";
    public static final String SAMPLE_BATCH = "sample_batch";
    public static final String SYNC_REQ = "sync_req";
    public static final String SYNC_ACK = "sync_ack";
    public static final String CMD = "cmd";
    public static final String CMD_ACK = "cmd_ack";
    public static final String ERROR = "error";
    public static final String PING = "ping";
    public static final String PONG = "pong";
    public static final String CHUNK = "chunk";
    public static final String NOTIFICATION = "notification";

    // v1+ extensions (capability-gated, no fake behavior)
    public static final String MUSIC_INFO = "music_info";
    public static final String MUSIC_STATE = "music_state";
    public static final String MUSIC_CMD = "music_cmd";           // watch -> phone
    public static final String SET_WEATHER = "set_weather";
    public static final String SET_NAVIGATION = "set_navigation"; // phone -> watch
    public static final String FIND_DEVICE = "find_device";       // phone -> watch
    public static final String DEVICE_FOUND = "device_found";     // watch -> phone
    public static final String TIME_SYNC = "time_sync";
    public static final String NOTIFICATION_DISMISS = "notification_dismiss"; // watch -> phone
    public static final String ALARM_SYNC = "alarm_sync";         // phone -> watch full-list sync
    public static final String REMINDER_SYNC = "reminder_sync";   // scaffold
    public static final String CALENDAR_SYNC = "calendar_sync";   // scaffold
}
