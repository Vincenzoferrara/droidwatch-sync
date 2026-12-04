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

import java.util.List;
import java.util.Locale;

/** Local stopwatch with start/stop/reset/lap. */
public class StopwatchActivity extends AppCompatActivity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView timeView;
    private Button startStopBtn;
    private Button lapBtn;
    private LinearLayout lapsContainer;
    private int lastLapCount = -1;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            render();
            handler.postDelayed(this, 100);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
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

        root.addView(title("Stopwatch"));
        root.addView(space(dp(8)));

        LinearLayout card = card();
        timeView = bold("00:00.00", 34);
        timeView.setGravity(Gravity.CENTER_HORIZONTAL);
        card.addView(timeView);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        row.setPadding(0, dp(10), 0, 0);

        startStopBtn = smallBtn("Start");
        startStopBtn.setOnClickListener(v -> {
            if (StopwatchState.isRunning()) StopwatchState.stop();
            else StopwatchState.start();
            render();
        });
        lapBtn = smallBtn("Lap");
        lapBtn.setOnClickListener(v -> {
            if (StopwatchState.isRunning() || StopwatchState.getElapsedMs() > 0) {
                StopwatchState.lap();
                renderLaps(true);
            }
        });
        Button resetBtn = smallBtn("Reset");
        resetBtn.setOnClickListener(v -> {
            StopwatchState.reset();
            render();
            renderLaps(true);
        });

        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        bp.setMarginEnd(dp(4));
        LinearLayout.LayoutParams bp2 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        bp2.setMarginEnd(dp(4));
        LinearLayout.LayoutParams bp3 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        row.addView(startStopBtn, bp);
        row.addView(lapBtn, bp2);
        row.addView(resetBtn, bp3);
        card.addView(row);
        root.addView(card);

        root.addView(section("Laps"));
        LinearLayout lapsCard = card();
        lapsContainer = new LinearLayout(this);
        lapsContainer.setOrientation(LinearLayout.VERTICAL);
        lapsCard.addView(lapsContainer);
        root.addView(lapsCard);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(ContextCompat.getColor(this, R.color.gbw_background));
        scroll.addView(root);
        return scroll;
    }

    private void render() {
        if (timeView == null) return;
        timeView.setText(StopwatchState.format(StopwatchState.getElapsedMs()));
        boolean running = StopwatchState.isRunning();
        startStopBtn.setText(running ? "Stop" : "Start");
        lapBtn.setEnabled(running || StopwatchState.getElapsedMs() > 0);
        renderLaps(false);
    }

    private void renderLaps(boolean force) {
        List<Long> laps = StopwatchState.getLaps();
        if (!force && laps.size() == lastLapCount) return;
        lastLapCount = laps.size();
        lapsContainer.removeAllViews();
        if (laps.isEmpty()) {
            lapsContainer.addView(normal("No laps", 12));
            return;
        }
        for (int i = 0; i < laps.size(); i++) {
            long lapTotal = laps.get(i);
            long prevTotal = (i + 1 < laps.size()) ? laps.get(i + 1) : 0L;
            long lapDelta = Math.max(0L, lapTotal - prevTotal);
            int lapNumber = laps.size() - i;
            TextView tv = normal(String.format(Locale.US, "Lap %d  %s  (+%s)",
                    lapNumber, StopwatchState.format(lapTotal), StopwatchState.format(lapDelta)), 12);
            tv.setPadding(0, dp(2), 0, dp(2));
            lapsContainer.addView(tv);
        }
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

    private TextView title(String s) {
        TextView t = bold(s, 18);
        return t;
    }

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
