package com.m99.customwatchapp.alarms;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.m99.customwatchapp.R;
import com.m99.customwatchapp.db.AlarmEntity;
import com.m99.customwatchapp.db.WatchDatabase;
import com.m99.customwatchapp.debug.LogStore;

import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Full-screen alarm ringing UI. Plays ringtone and vibrates until dismissed/snoozed. */
public class AlarmRingActivity extends AppCompatActivity {
    public static final String EXTRA_LABEL = "alarm_label";
    public static final String EXTRA_TIME_TEXT = "alarm_time_text";
    public static final String EXTRA_SNOOZE_MINUTES = "snooze_minutes";

    private static volatile AlarmRingActivity ACTIVE;

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private Ringtone ringtone;
    private Vibrator vibrator;
    private long alarmId = -1L;
    private int snoozeMinutes = 5;
    private boolean stopping = false;

    public static void requestStop() {
        AlarmRingActivity a = ACTIVE;
        if (a != null) {
            try { a.runOnUiThread(a::stopRingingAndFinish); } catch (Exception ignored) { }
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ACTIVE = this;
        wakeScreen();
        alarmId = getIntent().getLongExtra(AlarmScheduler.EXTRA_ALARM_ID, -1L);
        snoozeMinutes = getIntent().getIntExtra(EXTRA_SNOOZE_MINUTES, 5);
        String label = getIntent().getStringExtra(EXTRA_LABEL);
        String timeText = getIntent().getStringExtra(EXTRA_TIME_TEXT);

        setContentView(buildUi(label, timeText));
        LogStore.getInstance().add(LogStore.CAT_GENERAL, "AlarmRingActivity opened id=" + alarmId);
        startRinging(label);
    }

    @Override
    protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        stopRinging();
        if (ACTIVE == this) ACTIVE = null;
        io.shutdownNow();
    }

    private void wakeScreen() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                setShowWhenLocked(true);
                setTurnScreenOn(true);
            } else {
                getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                        | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                        | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            }
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } catch (Exception ignored) { }
    }

    private LinearLayout buildUi(String label, String timeText) {
        float d = getResources().getDisplayMetrics().density;
        int pad = (int) (16 * d);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(pad, (int) (24 * d), pad, pad);
        root.setBackgroundColor(ContextCompat.getColor(this, R.color.gbw_background));

        TextView timeView = new TextView(this);
        timeView.setText(timeText != null ? timeText : "--:--");
        timeView.setTextSize(36);
        timeView.setGravity(Gravity.CENTER_HORIZONTAL);
        timeView.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_primary));
        root.addView(timeView);

        TextView labelView = new TextView(this);
        String lbl = (label == null || label.trim().isEmpty()) ? "Alarm" : label.trim();
        labelView.setText(lbl);
        labelView.setTextSize(16);
        labelView.setGravity(Gravity.CENTER_HORIZONTAL);
        labelView.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_secondary));
        labelView.setPadding(0, (int) (8 * d), 0, (int) (24 * d));
        root.addView(labelView);

        Button snoozeBtn = new Button(this);
        snoozeBtn.setText("Snooze (" + Math.max(1, snoozeMinutes) + "m)");
        snoozeBtn.setOnClickListener(v -> snooze());
        root.addView(snoozeBtn, fullWidthLp());

        Button dismissBtn = new Button(this);
        dismissBtn.setText("Dismiss");
        dismissBtn.setOnClickListener(v -> dismiss());
        LinearLayout.LayoutParams dlp = fullWidthLp();
        dlp.topMargin = (int) (8 * d);
        root.addView(dismissBtn, dlp);

        return root;
    }

    private LinearLayout.LayoutParams fullWidthLp() {
        return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private void startRinging(String fallbackLabel) {
        io.execute(() -> {
            AlarmEntity alarm = null;
            try {
                if (alarmId >= 0) alarm = WatchDatabase.getInstance(getApplicationContext()).watchDao().getAlarmById(alarmId);
            } catch (Exception ignored) { }
            final AlarmEntity a = alarm;
            runOnUiThread(() -> {
                if (isFinishing() || stopping) return;
                if (a != null) snoozeMinutes = a.snoozeMinutes > 0 ? a.snoozeMinutes : 5;
                startSound(a);
                startVibration(a);
            });
        });
    }

    private void startSound(AlarmEntity alarm) {
        try {
            Uri uri = null;
            if (alarm != null && alarm.ringtoneUri != null && !alarm.ringtoneUri.trim().isEmpty()) {
                uri = Uri.parse(alarm.ringtoneUri);
            }
            if (uri == null) uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
            if (uri == null) uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
            if (uri == null) return;
            ringtone = RingtoneManager.getRingtone(getApplicationContext(), uri);
            if (ringtone != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    ringtone.setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build());
                } else {
                    ringtone.setStreamType(AudioManager.STREAM_ALARM);
                }
                ringtone.play();
            }
        } catch (Exception e) {
            LogStore.getInstance().add(LogStore.CAT_GENERAL, "Alarm ringtone failed: " + e.getMessage());
        }
    }

    private void startVibration(AlarmEntity alarm) {
        boolean vib = alarm == null || alarm.vibrate;
        if (!vib) return;
        try {
            vibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (vibrator == null || !vibrator.hasVibrator()) return;
            long[] pattern = new long[]{0, 800, 400, 800, 400};
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createWaveform(pattern, 0),
                        new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build());
            } else {
                vibrator.vibrate(pattern, 0);
            }
        } catch (Exception e) {
            LogStore.getInstance().add(LogStore.CAT_GENERAL, "Alarm vibrate failed: " + e.getMessage());
        }
    }

    private void stopRinging() {
        try { if (ringtone != null && ringtone.isPlaying()) ringtone.stop(); } catch (Exception ignored) { }
        try { if (vibrator != null) vibrator.cancel(); } catch (Exception ignored) { }
    }

    private void stopRingingAndFinish() {
        if (stopping) return;
        stopping = true;
        stopRinging();
        AlarmNotifications.cancel(getApplicationContext(), alarmId);
        finish();
    }

    private void dismiss() {
        LogStore.getInstance().add(LogStore.CAT_GENERAL, "Alarm dismissed from UI id=" + alarmId);
        stopRinging();
        AlarmNotifications.cancel(getApplicationContext(), alarmId);
        io.execute(() -> {
            try {
                if (alarmId >= 0) {
                    AlarmEntity alarm = WatchDatabase.getInstance(getApplicationContext()).watchDao().getAlarmById(alarmId);
                    if (alarm != null && alarm.isRepeating() && alarm.enabled) {
                        AlarmScheduler.schedule(getApplicationContext(), alarm);
                    }
                }
            } catch (Exception ignored) { }
        });
        stopping = true;
        finish();
    }

    private void snooze() {
        LogStore.getInstance().add(LogStore.CAT_GENERAL, "Alarm snoozed from UI id=" + alarmId);
        stopRinging();
        AlarmNotifications.cancel(getApplicationContext(), alarmId);
        if (alarmId >= 0) AlarmScheduler.scheduleSnooze(getApplicationContext(), alarmId, snoozeMinutes);
        stopping = true;
        finish();
    }
}
