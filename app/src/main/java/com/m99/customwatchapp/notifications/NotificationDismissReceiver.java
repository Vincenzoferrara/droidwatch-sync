package com.m99.customwatchapp.notifications;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import com.m99.customwatchapp.sync.WatchForegroundService;

/** Sends watch->phone notification_dismiss when a forwarded notification is dismissed on watch. */
public class NotificationDismissReceiver extends BroadcastReceiver {
    private static final String TAG = "GBW/NotifDismiss";
    public static final String ACTION = "com.m99.customwatchapp.action.NOTIFICATION_DISMISSED";
    public static final String EXTRA_GB_ID = "gb_notification_id";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !ACTION.equals(intent.getAction())) return;
        int id = intent.getIntExtra(EXTRA_GB_ID, -1);
        if (id < 0) return;
        WatchForegroundService svc = WatchForegroundService.getInstance();
        if (svc != null) {
            boolean ok = svc.sendNotificationDismissToPhone(id, "dismiss");
            Log.i(TAG, "Forwarded notification_dismiss id=" + id + " ok=" + ok);
        } else {
            Log.w(TAG, "Service not running; cannot forward notification_dismiss id=" + id);
        }
    }
}
