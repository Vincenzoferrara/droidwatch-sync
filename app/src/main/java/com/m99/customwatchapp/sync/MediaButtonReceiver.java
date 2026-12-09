package com.m99.customwatchapp.sync;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.view.KeyEvent;

import com.m99.customwatchapp.debug.LogStore;

/**
 * Receives system MEDIA_BUTTON intents (hardware/integrated Android buttons) and forwards them
 * to WatchForegroundService so the watch can relay music commands to Gadgetbridge/phone.
 */
public class MediaButtonReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        if (!Intent.ACTION_MEDIA_BUTTON.equals(intent.getAction())) return;
        try {
            KeyEvent ev = intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
            LogStore.getInstance().add(LogStore.CAT_GENERAL,
                    "MediaButtonReceiver ACTION_MEDIA_BUTTON key=" + (ev != null ? ev.getKeyCode() : -1)
                            + " action=" + (ev != null ? ev.getAction() : -1));
            Intent svc = new Intent(context, WatchForegroundService.class);
            svc.setAction(Intent.ACTION_MEDIA_BUTTON);
            if (ev != null) svc.putExtra(Intent.EXTRA_KEY_EVENT, ev);
            // Service is already a foreground service in normal use; startService is safe for delivering the intent.
            context.startService(svc);
        } catch (Exception e) {
            LogStore.getInstance().add(LogStore.CAT_GENERAL, "MediaButtonReceiver forward failed: " + e.getMessage());
        }
    }
}
