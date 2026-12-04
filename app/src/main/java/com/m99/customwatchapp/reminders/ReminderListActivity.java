package com.m99.customwatchapp.reminders;

import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.m99.customwatchapp.R;
import com.m99.customwatchapp.db.ReminderEntity;
import com.m99.customwatchapp.db.WatchDatabase;
import com.m99.customwatchapp.debug.LogStore;

import java.text.DateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Simple read-only list of reminders synced from companion. */
public class ReminderListActivity extends AppCompatActivity {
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
        title.setText("Reminders");
        title.setTextSize(18);
        title.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_primary));
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("Synced from companion (receive/store/list).");
        subtitle.setTextSize(12);
        subtitle.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_secondary));
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        subLp.bottomMargin = (int) (8 * d);
        root.addView(subtitle, subLp);

        emptyView = new TextView(this);
        emptyView.setText("No reminders synced.");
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
            List<ReminderEntity> reminders;
            try {
                reminders = WatchDatabase.getInstance(getApplicationContext()).watchDao().getAllReminders();
            } catch (Exception e) {
                LogStore.getInstance().add(LogStore.CAT_GENERAL, "Reminder list load failed: " + e.getMessage());
                reminders = Collections.emptyList();
            }
            final List<ReminderEntity> finalReminders = reminders;
            runOnUiThread(() -> render(finalReminders));
        });
    }

    private void render(List<ReminderEntity> reminders) {
        listContainer.removeAllViews();
        emptyView.setVisibility(reminders == null || reminders.isEmpty() ? TextView.VISIBLE : TextView.GONE);
        if (reminders == null) return;
        float d = getResources().getDisplayMetrics().density;
        for (ReminderEntity r : reminders) {
            listContainer.addView(buildRow(r, d));
        }
    }

    private LinearLayout buildRow(ReminderEntity r, float d) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        int p = (int) (10 * d);
        card.setPadding(p, p, p, p);
        card.setBackgroundColor(ContextCompat.getColor(this, R.color.gbw_card_background));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = (int) (8 * d);
        card.setLayoutParams(lp);

        TextView msg = new TextView(this);
        String message = (r.message == null || r.message.trim().isEmpty()) ? "(no message)" : r.message.trim();
        msg.setText(message);
        msg.setTextSize(15);
        msg.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        msg.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_primary));
        card.addView(msg);

        TextView meta = new TextView(this);
        meta.setText(formatMeta(r));
        meta.setTextSize(12);
        meta.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_secondary));
        card.addView(meta);

        return card;
    }

    private String formatMeta(ReminderEntity r) {
        StringBuilder sb = new StringBuilder();
        if (r.timestamp != null && r.timestamp > 0) {
            sb.append(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, Locale.getDefault())
                    .format(new Date(r.timestamp)));
        } else if (r.date != null && !r.date.trim().isEmpty()) {
            sb.append(r.date.trim());
        } else {
            sb.append("No time");
        }
        if (r.repetition != null && !r.repetition.trim().isEmpty() && !"0".equals(r.repetition.trim())) {
            sb.append(" · rep=").append(r.repetition.trim());
        }
        if (r.reminderId != null && !r.reminderId.trim().isEmpty()) {
            sb.append(" · id=").append(r.reminderId.trim());
        }
        return sb.toString();
    }
}
