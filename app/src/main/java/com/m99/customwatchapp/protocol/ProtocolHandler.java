package com.m99.customwatchapp.protocol;

import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * Minimal protocol v0 router. Parses envelope and dispatches by type.
 * Transport-agnostic: caller provides a sender callback.
 */
public class ProtocolHandler {
    private static final String TAG = "GBW/Protocol";

    public interface Sender {
        void send(Envelope envelope);
    }

    public interface CommandListener {
        /** Return cmd_ack extra payload or null. Throw/return false via ProtocolResult for errors. */
        ProtocolResult onCommand(String cmd, JSONObject payload, Envelope request) throws Exception;
    }

    public interface SyncListener {
        void onSyncReq(JSONObject payload, Envelope request) throws Exception;
        void onSyncAck(JSONObject payload, Envelope request) throws Exception;
    }

    public interface NotificationListener {
        void onNotification(JSONObject payload, Envelope request) throws Exception;
    }

    /** Optional listener for v1+ extension message types. */
    public interface ExtensionListener {
        /** Handle an extension message. Return a ProtocolResult; null/ok sends cmd_ack. */
        ProtocolResult onMessage(String type, JSONObject payload, Envelope request) throws Exception;
    }

    public static class ProtocolResult {
        public final boolean ok;
        public final JSONObject extra;
        public final String errorCode;
        public final String errorMessage;

        private ProtocolResult(boolean ok, JSONObject extra, String errorCode, String errorMessage) {
            this.ok = ok;
            this.extra = extra;
            this.errorCode = errorCode;
            this.errorMessage = errorMessage;
        }

        public static ProtocolResult ok(JSONObject extra) { return new ProtocolResult(true, extra, null, null); }
        public static ProtocolResult ok() { return new ProtocolResult(true, null, null, null); }
        public static ProtocolResult error(String code, String message) { return new ProtocolResult(false, null, code, message); }
    }

    private final Sender sender;
    private final CommandListener commandListener;
    private final SyncListener syncListener;
    private final NotificationListener notificationListener;
    private final ExtensionListener extensionListener;

    public ProtocolHandler(Sender sender, CommandListener commandListener, SyncListener syncListener) {
        this(sender, commandListener, syncListener, null, null);
    }

    public ProtocolHandler(Sender sender, CommandListener commandListener, SyncListener syncListener, NotificationListener notificationListener) {
        this(sender, commandListener, syncListener, notificationListener, null);
    }

    public ProtocolHandler(Sender sender, CommandListener commandListener, SyncListener syncListener,
                           NotificationListener notificationListener, ExtensionListener extensionListener) {
        this.sender = sender;
        this.commandListener = commandListener;
        this.syncListener = syncListener;
        this.notificationListener = notificationListener;
        this.extensionListener = extensionListener;
    }

    public void handleLine(String line) {
        try {
            Envelope env = ProtocolCodec.decode(line);
            handleEnvelope(env);
        } catch (Exception e) {
            Log.w(TAG, "Invalid message: " + line, e);
            try {
                sender.send(ProtocolCodec.error(null, "bad_message", e.getMessage()));
            } catch (Exception ignored) { }
        }
    }

    public void handleEnvelope(Envelope env) {
        if (env == null || env.type == null) {
            sendError(null, "bad_message", "Missing envelope/type");
            return;
        }
        try {
            switch (env.type) {
                case MessageType.PING:
                    sender.send(ProtocolCodec.pong(env.msgId));
                    break;
                case MessageType.CMD:
                    handleCmd(env);
                    break;
                case MessageType.SYNC_REQ:
                    if (syncListener != null) syncListener.onSyncReq(env.payload, env);
                    else sendError(env.msgId, "unsupported", "sync not configured");
                    break;
                case MessageType.SYNC_ACK:
                    if (syncListener != null) syncListener.onSyncAck(env.payload, env);
                    break;
                case MessageType.NOTIFICATION:
                    if (notificationListener != null) {
                        notificationListener.onNotification(env.payload, env);
                        sender.send(ProtocolCodec.cmdAck(env.msgId, true, null));
                    } else {
                        sendError(env.msgId, "unsupported", "notification not configured");
                    }
                    break;
                case MessageType.MUSIC_INFO:
                case MessageType.MUSIC_STATE:
                case MessageType.SET_WEATHER:
                case MessageType.SET_NAVIGATION:
                case MessageType.FIND_DEVICE:
                case MessageType.TIME_SYNC:
                case MessageType.ALARM_SYNC:
                case MessageType.REMINDER_SYNC:
                case MessageType.CALENDAR_SYNC:
                    handleExtension(env);
                    break;
                case MessageType.HELLO:
                case MessageType.CAPS:
                    // Phone->watch hello/caps: acknowledge minimally; real impl may store peer state.
                    sender.send(ProtocolCodec.cmdAck(env.msgId, true, null));
                    break;
                default:
                    // Unknown but maybe extension listener wants it? Keep backward compatible: unsupported.
                    if (extensionListener != null) {
                        handleExtension(env);
                    } else {
                        Log.i(TAG, "Unhandled type: " + env.type);
                        sendError(env.msgId, "unsupported_type", "Unsupported type: " + env.type);
                    }
            }
        } catch (Exception e) {
            Log.e(TAG, "Handler error for type=" + env.type, e);
            sendError(env.msgId, "handler_error", e.getMessage());
        }
    }

    private void handleCmd(Envelope env) throws Exception {
        String cmd = env.payload != null ? env.payload.optString("cmd", null) : null;
        if (cmd == null) {
            sendError(env.msgId, "bad_command", "Missing cmd");
            return;
        }
        if (MessageType.PING.equals(cmd) || "ping".equals(cmd)) {
            sender.send(ProtocolCodec.pong(env.msgId));
            return;
        }
        if (commandListener == null) {
            sendError(env.msgId, "unsupported_command", "No command listener");
            return;
        }
        ProtocolResult result = commandListener.onCommand(cmd, env.payload, env);
        if (result == null || result.ok) {
            sender.send(ProtocolCodec.cmdAck(env.msgId, true, result != null ? result.extra : null));
        } else {
            sender.send(ProtocolCodec.error(env.msgId,
                    result.errorCode != null ? result.errorCode : "command_failed",
                    result.errorMessage != null ? result.errorMessage : "Command failed"));
        }
    }

    private void handleExtension(Envelope env) throws Exception {
        if (extensionListener == null) {
            sendError(env.msgId, "unsupported_type", "No extension handler for type: " + env.type);
            return;
        }
        ProtocolResult result = extensionListener.onMessage(env.type, env.payload, env);
        if (result == null || result.ok) {
            sender.send(ProtocolCodec.cmdAck(env.msgId, true, result != null ? result.extra : null));
        } else {
            sender.send(ProtocolCodec.error(env.msgId,
                    result.errorCode != null ? result.errorCode : "command_failed",
                    result.errorMessage != null ? result.errorMessage : "Extension message failed"));
        }
    }

    private void sendError(String forMsgId, String code, String message) {
        try {
            sender.send(ProtocolCodec.error(forMsgId, code, message));
        } catch (JSONException e) {
            Log.e(TAG, "Failed to send error", e);
        }
    }
}
