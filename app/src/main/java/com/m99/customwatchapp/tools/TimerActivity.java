package com.m99.customwatchapp.tools;

import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Space;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.m99.customwatchapp.R;

import java.util.Locale;

/** Local countdown timer with set/start/pause/reset and finish alert. */
public class TimerActivity extends AppCompatActivity {
    private final Handler handler = new Handler(Looper.getMainLooper());

    private TextView timeView;
    private TextView statusView;
    private TextView hoursView;
    private TextView minutesView;
    private TextView secondsView;
    private Button startPauseBtn;

    private int setHours = 0;
    private int setMinutes = 1;
    private int setSeconds = 0;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            render();
            handler.postDelayed(this, 250);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        long dur = TimerState.getDurationMs();
        setHours = (int) ((dur / 3600000L) % 100);
        setMinutes = (int) ((dur / 60000L) % 60);
        setSeconds = (int) ((dur / 1000L) % 60);
        setContentView(buildUi());
        render();
    }

    @Override protected void onResume() { super.onResume(); handler.post(tick); }
    @Override protected void onPause() { super.onPause(); handler.removeCallbacks(tick); }

    private ScrollView buildUi() {
        int pad = dp(14);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, dp(24));
        root.setBackgroundColor(ContextCompat.getColor(this, R.color.gbw_background));

        root.addView(title("Timer"));
        root.addView(space(dp(8)));

        LinearLayout card = card();
        timeView = bold("01:00", 34);
        timeView.setGravity(Gravity.CENTER_HORIZONTAL);
        card.addView(timeView);
        statusView = normal("Ready", 12);
        statusView.setGravity(Gravity.CENTER_HORIZONTAL);
        card.addView(statusView);

        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER);
        controls.setPadding(0, dp(10), 0, 0);
        startPauseBtn = smallBtn("Start");
        startPauseBtn.setOnClickListener(v -> {
            if (TimerState.isFinished()) {
                TimerState.clearFinishedFlag();
            }
            if (TimerState.isRunning()) {
                TimerState.pause(this);
            } else {
                if (TimerState.getRemainingMs() <= 0L) {
                    TimerState.reset(this);
                }
                TimerState.start(this);
            }
            render();
        });
        Button resetBtn = smallBtn("Reset");
        resetBtn.setOnClickListener(v -> {
            TimerState.reset(this);
            render();
        });
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        bp.setMarginEnd(dp(4));
        LinearLayout.LayoutParams bp2 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        controls.addView(startPauseBtn, bp);
        controls.addView(resetBtn, bp2);
        card.addView(controls);
        root.addView(card);

        root.addView(section("Set duration"));
        LinearLayout setCard = card();
        setCard.addView(buildDurationEditor());
        Button applyBtn = smallBtn("Apply duration");
        applyBtn.setOnClickListener(v -> {
            if (TimerState.isRunning()) return;
            long ms = ((long) setHours * 3600L + (long) setMinutes * 60L + (long) setSeconds) * 1000L;
            if (ms <= 0L) ms = 1000L;
            TimerState.setDurationMs(ms);
            TimerState.reset(this);
            render();
        });
        setCard.addView(space(dp(6)));
        setCard.addView(applyBtn);
        setCard.addView(normal("Duration can be changed while timer is stopped.", 11));
        root.addView(setCard);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(ContextCompat.getColor(this, R.color.gbw_background));
        scroll.addView(root);
        return scroll;
    }

    private LinearLayout buildDurationEditor() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);

        LinearLayout hoursCol = numberColumn("H", () -> setHours, v -> setHours = clamp(v, 0, 23), () -> hoursView);
        LinearLayout minCol = numberColumn("M", () -> setMinutes, v -> setMinutes = clamp(v, 0, 59), () -> minutesView);
        LinearLayout secCol = numberColumn("S", () -> setSeconds, v -> setSeconds = clamp(v, 0, 59), () -> secondsView);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        row.addView(hoursCol, lp);
        row.addView(minCol, lp);
        row.addView(secCol, lp);
        return row;
    }

    private interface IntGetter { int get(); }
    private interface IntSetter { void set(int v); }
    private interface ViewGetter { TextView get(); }

    private LinearLayout numberColumn(String label, IntGetter getter, IntSetter setter, ViewGetter viewGetter) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.addView(normal(label, 12));
        Button plus = smallBtn("+");
        Button minus = smallBtn("-");
        TextView value = bold(String.format(Locale.US, "%02d", getter.get()), 20);
        value.setGravity(Gravity.CENTER_HORIZONTAL);
        if ("H".equals(label)) hoursView = value;
        if ("M".equals(label)) minutesView = value;
        if ("S".equals(label)) secondsView = value;

        plus.setOnClickListener(v -> {
            setter.set(getter.get() + 1);
            viewGetter.get().setText(String.format(Locale.US, "%02d", getter.get()));
        });
        minus.setOnClickListener(v -> {
            setter.set(getter.get() - 1);
            viewGetter.get().setText(String.format(Locale.US, "%02d", getter.get()));
        });
        col.addView(plus);
        col.addView(value);
        col.addView(minus);
        return col;
    }

    private int clamp(int v, int min, int max) {
        if (v < min) return max;
        if (v > max) return min;
        return v;
    }

    private void render() {
        if (timeView == null) return;
        long remaining = TimerState.getRemainingMs();
        boolean running = TimerState.isRunning();
        boolean finished = TimerState.isFinished();

        if (running && remaining <= 0L && !finished) {
            // Expired while UI is visible; alert here too.
            if (TimerState.markFinished(this)) {
                TimerAlertReceiver.showAlert(this);
            }
            running = false;
            finished = true;
            remaining = 0L;
        }
        if (!running && remaining <= 0L && !finished) {
            if (TimerState.markFinished(this)) {
                TimerAlertReceiver.showAlert(this);
            }
            finished = true;
        }

        if (finished) {
            timeView.setText("00:00");
            statusView.setText("Finished");
            startPauseBtn.setText("Start");
        } else {
            timeView.setText(TimerState.format(remaining));
            statusView.setText(running ? "Running" : "Paused/Ready");
            startPauseBtn.setText(running ? "Pause" : "Start");
        }

        if (hoursView != null) hoursView.setText(String.format(Locale.US, "%02d", setHours));
        if (minutesView != null) minutesView.setText(String.format(Locale.US, "%02d", setMinutes));
        if (secondsView != null) secondsView.setText(String.format(Locale.US, "%02d", setSeconds));
    }

    private LinearLayout card() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        int p = dp(10);
        l.setPadding(p, p, p, p);
        l.setBackgroundColor(ContextCompat.getColor(this, R.color.gbw_card_background));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        l.setLayoutParams(lp);
        return l;
    }

    private TextView section(String s) {
        TextView t = bold(s, 13);
        t.setPadding(0, dp(8), 0, dp(4));
        t.setTextColor(ContextCompat.getColor(this, R.color.gbw_accent));
        return t;
    }

    private TextView title(String s) { return bold(s, 18); }

    private TextView bold(String s, int size) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_primary));
        return t;
    }

    private TextView normal(String s, int size) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_secondary));
        return t;
    }

    private Button smallBtn(String s) {
        Button b = new Button(this);
        b.setText(s);
        b.setTextSize(12);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(dp(10), dp(6), dp(10), dp(6));
        return b;
    }

    private Space space(int h) { Space s = new Space(this); s.setMinimumHeight(h); return s; }
    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }
}
