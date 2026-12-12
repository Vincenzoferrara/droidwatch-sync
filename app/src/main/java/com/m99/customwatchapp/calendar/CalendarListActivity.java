package com.m99.customwatchapp.calendar;

import android.app.AlertDialog;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.m99.customwatchapp.R;
import com.m99.customwatchapp.db.CalendarEventEntity;
import com.m99.customwatchapp.db.WatchDatabase;
import com.m99.customwatchapp.debug.LogStore;

import java.text.DateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Simple read-only list of calendar events synced from companion. */
public class CalendarListActivity extends AppCompatActivity {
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
        title.setText("Calendar");
        title.setTextSize(18);
        title.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_primary));
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("Synced from companion (receive/store/list, minimal UI).");
        subtitle.setTextSize(12);
        subtitle.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_secondary));
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        subLp.bottomMargin = (int) (8 * d);
        root.addView(subtitle, subLp);

        emptyView = new TextView(this);
        emptyView.setText("No calendar events synced.");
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
            List<CalendarEventEntity> events;
            try {
                events = WatchDatabase.getInstance(getApplicationContext()).watchDao().getAllCalendarEvents();
            } catch (Exception e) {
                LogStore.getInstance().add(LogStore.CAT_GENERAL, "Calendar list load failed: " + e.getMessage());
                events = Collections.emptyList();
            }
            final List<CalendarEventEntity> finalEvents = events;
            runOnUiThread(() -> render(finalEvents));
        });
    }

    private void render(List<CalendarEventEntity> events) {
        listContainer.removeAllViews();
        emptyView.setVisibility(events == null || events.isEmpty() ? TextView.VISIBLE : TextView.GONE);
        if (events == null) return;
        float d = getResources().getDisplayMetrics().density;
        for (CalendarEventEntity e : events) {
            listContainer.addView(buildRow(e, d));
        }
    }

    private LinearLayout buildRow(CalendarEventEntity e, float d) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        int p = (int) (10 * d);
        card.setPadding(p, p, p, p);
        card.setBackgroundColor(ContextCompat.getColor(this, R.color.gbw_card_background));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = (int) (8 * d);
        card.setLayoutParams(lp);

        TextView title = new TextView(this);
        String t = (e.title == null || e.title.trim().isEmpty()) ? "(untitled event)" : e.title.trim();
        title.setText(t);
        title.setTextSize(15);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_primary));
        card.addView(title);

        TextView meta = new TextView(this);
        meta.setText(formatMeta(e));
        meta.setTextSize(12);
        meta.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_secondary));
        card.addView(meta);

        if (e.location != null && !e.location.trim().isEmpty()) {
            TextView loc = new TextView(this);
            loc.setText("Location: " + e.location.trim());
            loc.setTextSize(12);
            loc.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_secondary));
            card.addView(loc);
        }
        if (e.description != null && !e.description.trim().isEmpty()) {
            TextView desc = new TextView(this);
            String dsc = e.description.trim();
            if (dsc.length() > 120) dsc = dsc.substring(0, 117) + "...";
            desc.setText(dsc);
            desc.setTextSize(12);
            desc.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_secondary));
            card.addView(desc);
        }

        card.setOnClickListener(v -> showDetails(e));
        card.setOnLongClickListener(v -> {
            confirmDeleteLocal(e);
            return true;
        });

        return card;
    }

    private void showDetails(CalendarEventEntity e) {
        if (e == null) return;
        StringBuilder sb = new StringBuilder();
        sb.append(formatMeta(e));
        if (e.location != null && !e.location.trim().isEmpty()) sb.append("\n\nLocation:\n").append(e.location.trim());
        if (e.description != null && !e.description.trim().isEmpty()) sb.append("\n\nDescription:\n").append(e.description.trim());
        if (e.eventId != null && !e.eventId.trim().isEmpty()) sb.append("\n\nEvent ID: ").append(e.eventId.trim());
        if (e.type != null && !e.type.trim().isEmpty()) sb.append("\nType: ").append(e.type.trim());
        new AlertDialog.Builder(this)
                .setTitle((e.title == null || e.title.trim().isEmpty()) ? "(untitled event)" : e.title.trim())
                .setMessage(sb.toString())
                .setPositiveButton("Close", null)
                .setNeutralButton("Delete local", (d, w) -> confirmDeleteLocal(e))
                .show();
    }

    private void confirmDeleteLocal(CalendarEventEntity e) {
        if (e == null) return;
        String label = (e.title == null || e.title.trim().isEmpty()) ? "this event" : e.title.trim();
        new AlertDialog.Builder(this)
                .setTitle("Delete local event?")
                .setMessage("Remove " + label + " from watch storage only. Companion may resync it.")
                .setPositiveButton("Delete", (d, w) -> deleteLocal(e))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void deleteLocal(CalendarEventEntity e) {
        final String eventId = e != null ? e.eventId : null;
        final String type = e != null ? e.type : null;
        final long rowId = e != null ? e.id : -1L;
        io.execute(() -> {
            try {
                if (eventId != null && !eventId.trim().isEmpty()) {
                    WatchDatabase.getInstance(getApplicationContext()).watchDao().deleteCalendarEventRobust(eventId, type);
                } else if (rowId > 0) {
                    // No stable eventId: remove by reloading+best effort not available; ignore.
                    LogStore.getInstance().add(LogStore.CAT_GENERAL, "Calendar local delete skipped: missing eventId rowId=" + rowId);
                }
                runOnUiThread(() -> {
                    Toast.makeText(this, "Local calendar event removed", Toast.LENGTH_SHORT).show();
                    reload();
                });
            } catch (Exception ex) {
                LogStore.getInstance().add(LogStore.CAT_GENERAL, "Calendar local delete failed: " + ex.getMessage());
                runOnUiThread(() -> Toast.makeText(this, "Delete failed", Toast.LENGTH_SHORT).show());
            }
        });
    }

    private String formatMeta(CalendarEventEntity e) {
        StringBuilder sb = new StringBuilder();
        DateFormat df = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, Locale.getDefault());
        if (e.startTs != null && e.startTs > 0) {
            sb.append(df.format(new Date(e.startTs)));
            if (e.endTs != null && e.endTs > e.startTs) {
                sb.append(" - ").append(df.format(new Date(e.endTs)));
            }
        } else {
            sb.append("No start time");
        }
        if (Boolean.TRUE.equals(e.allDay)) sb.append(" · all day");
        if (e.type != null && !e.type.trim().isEmpty()) sb.append(" · type=").append(e.type.trim());
        if (e.eventId != null && !e.eventId.trim().isEmpty()) sb.append(" · id=").append(e.eventId.trim());
        return sb.toString();
    }
}
