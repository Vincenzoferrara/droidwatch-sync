package com.m99.customwatchapp.alarms;

import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.m99.customwatchapp.R;
import com.m99.customwatchapp.db.AlarmEntity;
import com.m99.customwatchapp.db.WatchDao;
import com.m99.customwatchapp.db.WatchDatabase;
import com.m99.customwatchapp.debug.LogStore;

import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Simple list UI for local watch alarms. */
public class AlarmListActivity extends AppCompatActivity {
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private LinearLayout listContainer;
    private TextView emptyView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildUi());
    }

    @Override
    protected void onResume() {
        super.onResume();
        reload();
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
        title.setText("Alarms");
        title.setTextSize(18);
        title.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_primary));
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        root.addView(title);

        Button addBtn = new Button(this);
        addBtn.setText("+ Add alarm");
        addBtn.setOnClickListener(v -> {
            Intent i = new Intent(this, AlarmEditActivity.class);
            startActivity(i);
        });
        LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        addLp.topMargin = (int) (8 * d);
        addLp.bottomMargin = (int) (8 * d);
        root.addView(addBtn, addLp);

        emptyView = new TextView(this);
        emptyView.setText("No alarms. Local alarms and Gadgetbridge-synced alarms appear here.");
        emptyView.setTextSize(13);
        emptyView.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_secondary));
        root.addView(emptyView);

        listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        root.addView(listContainer);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(ContextCompat.getColor(this, R.color.gbw_background));
        scroll.addView(root);
        return scroll;
    }

    private void reload() {
        io.execute(() -> {
            List<AlarmEntity> alarms;
            try {
                alarms = WatchDatabase.getInstance(getApplicationContext()).watchDao().getAllAlarms();
            } catch (Exception e) {
                LogStore.getInstance().add(LogStore.CAT_GENERAL, "Alarm list load failed: " + e.getMessage());
                alarms = Collections.emptyList();
            }
            final List<AlarmEntity> finalAlarms = alarms;
            runOnUiThread(() -> render(finalAlarms));
        });
    }

    private void render(List<AlarmEntity> alarms) {
        listContainer.removeAllViews();
        emptyView.setVisibility(alarms == null || alarms.isEmpty() ? TextView.VISIBLE : TextView.GONE);
        if (alarms == null) return;
        float d = getResources().getDisplayMetrics().density;
        for (AlarmEntity a : alarms) {
            listContainer.addView(buildAlarmRow(a, d));
        }
    }

    private LinearLayout buildAlarmRow(AlarmEntity a, float d) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        int p = (int) (10 * d);
        card.setPadding(p, p, p, p);
        card.setBackgroundColor(ContextCompat.getColor(this, R.color.gbw_card_background));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = (int) (8 * d);
        card.setLayoutParams(lp);

        TextView time = new TextView(this);
        time.setText(String.format(Locale.US, "%02d:%02d", a.hour, a.minute));
        time.setTextSize(24);
        time.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        time.setTextColor(ContextCompat.getColor(this, a.enabled ? R.color.gbw_text_primary : R.color.gbw_text_secondary));
        card.addView(time);

        TextView meta = new TextView(this);
        String lbl = (a.label == null || a.label.trim().isEmpty()) ? "Alarm" : a.label.trim();
        String src = a.gbPosition != null ? " · GB#" + a.gbPosition : "";
        meta.setText(lbl + " · " + AlarmScheduler.daysMaskLabel(a.daysMask) + src + (a.enabled ? "" : " · OFF"));
        meta.setTextSize(12);
        meta.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_secondary));
        card.addView(meta);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        bp.setMarginEnd((int) (4 * d));

        Button toggle = new Button(this);
        toggle.setText(a.enabled ? "Disable" : "Enable");
        toggle.setOnClickListener(v -> toggleAlarm(a));
        btnRow.addView(toggle, bp);

        Button edit = new Button(this);
        edit.setText("Edit");
        edit.setOnClickListener(v -> {
            Intent i = new Intent(this, AlarmEditActivity.class);
            i.putExtra(AlarmScheduler.EXTRA_ALARM_ID, a.id);
            startActivity(i);
        });
        LinearLayout.LayoutParams bp2 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        btnRow.addView(edit, bp2);

        card.addView(btnRow);

        Button delete = new Button(this);
        delete.setText("Delete");
        delete.setOnClickListener(v -> deleteAlarm(a));
        LinearLayout.LayoutParams delLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        delLp.topMargin = (int) (4 * d);
        card.addView(delete, delLp);

        return card;
    }

    private void toggleAlarm(AlarmEntity a) {
        io.execute(() -> {
            try {
                WatchDao dao = WatchDatabase.getInstance(getApplicationContext()).watchDao();
                AlarmEntity fresh = dao.getAlarmById(a.id);
                if (fresh == null) return;
                fresh.enabled = !fresh.enabled;
                dao.updateAlarm(fresh);
                if (fresh.enabled) AlarmScheduler.schedule(getApplicationContext(), fresh);
                else AlarmScheduler.cancel(getApplicationContext(), fresh.id);
                LogStore.getInstance().add(LogStore.CAT_GENERAL, "Alarm " + (fresh.enabled ? "enabled" : "disabled") + " id=" + fresh.id);
            } catch (Exception e) {
                LogStore.getInstance().add(LogStore.CAT_GENERAL, "Alarm toggle failed: " + e.getMessage());
            }
            runOnUiThread(this::reload);
        });
    }

    private void deleteAlarm(AlarmEntity a) {
        io.execute(() -> {
            try {
                AlarmScheduler.cancel(getApplicationContext(), a.id);
                WatchDatabase.getInstance(getApplicationContext()).watchDao().deleteAlarmById(a.id);
                LogStore.getInstance().add(LogStore.CAT_GENERAL, "Alarm deleted id=" + a.id);
            } catch (Exception e) {
                LogStore.getInstance().add(LogStore.CAT_GENERAL, "Alarm delete failed: " + e.getMessage());
            }
            runOnUiThread(this::reload);
        });
    }
}
