package com.m99.customwatchapp.alarms;

import android.content.Intent;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.TimePicker;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.m99.customwatchapp.R;
import com.m99.customwatchapp.db.AlarmEntity;
import com.m99.customwatchapp.db.WatchDao;
import com.m99.customwatchapp.db.WatchDatabase;
import com.m99.customwatchapp.debug.LogStore;

import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Create/edit a local alarm. */
public class AlarmEditActivity extends AppCompatActivity {
    private static final int REQ_RINGTONE = 501;

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private long alarmId = -1L;
    private AlarmEntity loaded;

    private TimePicker timePicker;
    private EditText labelEdit;
    private CheckBox vibrateCb;
    private CheckBox[] dayCbs;
    private TextView snoozeValue;
    private TextView ringtoneValue;
    private String ringtoneUri;
    private int snoozeMinutes = 5;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        alarmId = getIntent().getLongExtra(AlarmScheduler.EXTRA_ALARM_ID, -1L);
        setContentView(buildUi());
        if (alarmId >= 0) {
            loadAlarm();
        } else {
            loaded = null;
            applyDefaults();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        io.shutdownNow();
    }

    private ScrollView buildUi() {
        float d = getResources().getDisplayMetrics().density;
        int pad = (int) (14 * d);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, (int) (24 * d));
        root.setBackgroundColor(ContextCompat.getColor(this, R.color.gbw_background));

        TextView title = new TextView(this);
        title.setText(alarmId >= 0 ? "Edit alarm" : "New alarm");
        title.setTextSize(18);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_primary));
        root.addView(title);

        timePicker = new TimePicker(this);
        timePicker.setIs24HourView(true);
        root.addView(timePicker);

        root.addView(label("Label"));
        labelEdit = new EditText(this);
        labelEdit.setHint("Alarm label");
        labelEdit.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_primary));
        labelEdit.setHintTextColor(ContextCompat.getColor(this, R.color.gbw_text_secondary));
        root.addView(labelEdit);

        root.addView(label("Repeat days"));
        String[] names = {"Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"};
        dayCbs = new CheckBox[7];
        for (int i = 0; i < 7; i++) {
            CheckBox cb = new CheckBox(this);
            cb.setText(names[i]);
            cb.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_secondary));
            dayCbs[i] = cb;
            root.addView(cb);
        }

        vibrateCb = new CheckBox(this);
        vibrateCb.setText("Vibrate");
        vibrateCb.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_secondary));
        vibrateCb.setChecked(true);
        root.addView(vibrateCb);

        root.addView(label("Snooze minutes"));
        LinearLayout snoozeRow = new LinearLayout(this);
        snoozeRow.setOrientation(LinearLayout.HORIZONTAL);
        Button minus = new Button(this); minus.setText("-");
        Button plus = new Button(this); plus.setText("+");
        snoozeValue = new TextView(this);
        snoozeValue.setText("5m");
        snoozeValue.setTextSize(16);
        snoozeValue.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_primary));
        snoozeValue.setPadding((int)(12*d), 0, (int)(12*d), 0);
        minus.setOnClickListener(v -> { snoozeMinutes = Math.max(1, snoozeMinutes - 1); updateSnoozeLabel(); });
        plus.setOnClickListener(v -> { snoozeMinutes = Math.min(30, snoozeMinutes + 1); updateSnoozeLabel(); });
        snoozeRow.addView(minus);
        snoozeRow.addView(snoozeValue);
        snoozeRow.addView(plus);
        root.addView(snoozeRow);

        root.addView(label("Ringtone"));
        ringtoneValue = new TextView(this);
        ringtoneValue.setText("Default alarm");
        ringtoneValue.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_secondary));
        root.addView(ringtoneValue);
        LinearLayout rtRow = new LinearLayout(this);
        rtRow.setOrientation(LinearLayout.HORIZONTAL);
        Button pickRt = new Button(this); pickRt.setText("Pick");
        pickRt.setOnClickListener(v -> pickRingtone());
        Button clearRt = new Button(this); clearRt.setText("Default");
        clearRt.setOnClickListener(v -> { ringtoneUri = null; ringtoneValue.setText("Default alarm"); });
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        rp.setMarginEnd((int)(4*d));
        rtRow.addView(pickRt, rp);
        LinearLayout.LayoutParams rp2 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        rtRow.addView(clearRt, rp2);
        root.addView(rtRow);

        Button save = new Button(this);
        save.setText("Save");
        save.setOnClickListener(v -> save());
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sp.topMargin = (int) (16 * d);
        root.addView(save, sp);

        Button cancel = new Button(this);
        cancel.setText("Cancel");
        cancel.setOnClickListener(v -> finish());
        root.addView(cancel);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(ContextCompat.getColor(this, R.color.gbw_background));
        scroll.addView(root);
        return scroll;
    }

    private TextView label(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(13);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setTextColor(ContextCompat.getColor(this, R.color.gbw_accent));
        t.setPadding(0, dp(10), 0, dp(2));
        return t;
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    private void applyDefaults() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.add(java.util.Calendar.MINUTE, 1);
        timePicker.setHour(c.get(java.util.Calendar.HOUR_OF_DAY));
        timePicker.setMinute(c.get(java.util.Calendar.MINUTE));
        snoozeMinutes = 5;
        updateSnoozeLabel();
    }

    private void loadAlarm() {
        io.execute(() -> {
            try {
                AlarmEntity a = WatchDatabase.getInstance(getApplicationContext()).watchDao().getAlarmById(alarmId);
                loaded = a;
                runOnUiThread(() -> {
                    if (a == null) { finish(); return; }
                    timePicker.setHour(a.hour);
                    timePicker.setMinute(a.minute);
                    labelEdit.setText(a.label != null ? a.label : "");
                    vibrateCb.setChecked(a.vibrate);
                    snoozeMinutes = a.snoozeMinutes > 0 ? a.snoozeMinutes : 5;
                    ringtoneUri = a.ringtoneUri;
                    updateSnoozeLabel();
                    updateRingtoneLabel();
                    for (int i = 0; i < 7; i++) dayCbs[i].setChecked((a.daysMask & (1 << i)) != 0);
                });
            } catch (Exception e) {
                LogStore.getInstance().add(LogStore.CAT_GENERAL, "Alarm load failed: " + e.getMessage());
                runOnUiThread(this::finish);
            }
        });
    }

    private void updateSnoozeLabel() { snoozeValue.setText(String.format(Locale.US, "%dm", snoozeMinutes)); }

    private void updateRingtoneLabel() {
        if (ringtoneUri == null || ringtoneUri.trim().isEmpty()) {
            ringtoneValue.setText("Default alarm");
            return;
        }
        try {
            Uri uri = Uri.parse(ringtoneUri);
            android.media.Ringtone r = RingtoneManager.getRingtone(this, uri);
            ringtoneValue.setText(r != null ? r.getTitle(this) : "Custom ringtone");
        } catch (Exception e) {
            ringtoneValue.setText("Custom ringtone");
        }
    }

    private void pickRingtone() {
        Intent intent = new Intent(RingtoneManager.ACTION_RINGTONE_PICKER);
        intent.putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM);
        intent.putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true);
        intent.putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false);
        Uri existing = (ringtoneUri != null && !ringtoneUri.trim().isEmpty()) ? Uri.parse(ringtoneUri) : RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
        intent.putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, existing);
        try {
            startActivityForResult(intent, REQ_RINGTONE);
        } catch (Exception e) {
            LogStore.getInstance().add(LogStore.CAT_GENERAL, "Ringtone picker failed: " + e.getMessage());
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_RINGTONE && resultCode == RESULT_OK && data != null) {
            Uri uri = data.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI);
            ringtoneUri = uri != null ? uri.toString() : null;
            updateRingtoneLabel();
        }
    }

    private void save() {
        final int hour = timePicker.getHour();
        final int minute = timePicker.getMinute();
        final String labelStr = labelEdit.getText() != null ? labelEdit.getText().toString().trim() : "";
        final boolean vibrate = vibrateCb.isChecked();
        int mask = 0;
        for (int i = 0; i < 7; i++) if (dayCbs[i].isChecked()) mask |= (1 << i);
        final int daysMask = mask;
        final int snooze = Math.max(1, snoozeMinutes);
        final String rt = ringtoneUri;

        io.execute(() -> {
            try {
                WatchDao dao = WatchDatabase.getInstance(getApplicationContext()).watchDao();
                AlarmEntity a = alarmId >= 0 ? dao.getAlarmById(alarmId) : null;
                boolean isNew = (a == null);
                if (a == null) {
                    a = new AlarmEntity();
                    a.createdTs = System.currentTimeMillis();
                    a.enabled = true;
                }
                a.hour = hour;
                a.minute = minute;
                a.label = labelStr;
                a.vibrate = vibrate;
                a.daysMask = daysMask;
                a.snoozeMinutes = snooze;
                a.ringtoneUri = rt;
                if (isNew) {
                    long id = dao.insertAlarm(a);
                    a.id = id;
                } else {
                    dao.updateAlarm(a);
                }
                if (a.enabled) AlarmScheduler.schedule(getApplicationContext(), a);
                else AlarmScheduler.cancel(getApplicationContext(), a.id);
                LogStore.getInstance().add(LogStore.CAT_GENERAL, "Alarm saved id=" + a.id + " " + String.format(Locale.US, "%02d:%02d", a.hour, a.minute));
                runOnUiThread(this::finish);
            } catch (Exception e) {
                LogStore.getInstance().add(LogStore.CAT_GENERAL, "Alarm save failed: " + e.getMessage());
            }
        });
    }
}
