package com.m99.customwatchapp.tools;

import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Space;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.m99.customwatchapp.R;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/** Simple local clock + world clock screen with real timezone data. */
public class WorldClockActivity extends AppCompatActivity {
    private static final String[][] WORLD_CLOCKS = new String[][]{
            {"UTC", "UTC"},
            {"London", "Europe/London"},
            {"Paris", "Europe/Paris"},
            {"New York", "America/New_York"},
            {"Los Angeles", "America/Los_Angeles"},
            {"Tokyo", "Asia/Tokyo"},
            {"Sydney", "Australia/Sydney"}
    };

    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView localTimeView;
    private TextView localDateView;
    private TextView localZoneView;
    private final TextView[] worldTimeViews = new TextView[WORLD_CLOCKS.length];
    private final TextView[] worldOffsetViews = new TextView[WORLD_CLOCKS.length];

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            render();
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildUi());
    }

    @Override protected void onResume() { super.onResume(); handler.post(tick); }
    @Override protected void onPause() { super.onPause(); handler.removeCallbacks(tick); }

    private ScrollView buildUi() {
        int pad = dp(14);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, dp(24));
        root.setBackgroundColor(ContextCompat.getColor(this, R.color.gbw_background));

        root.addView(title("Clock"));
        root.addView(space(dp(8)));

        LinearLayout localCard = card();
        localTimeView = bold("--:--:--", 34);
        localTimeView.setGravity(Gravity.CENTER_HORIZONTAL);
        localDateView = normal("", 13);
        localDateView.setGravity(Gravity.CENTER_HORIZONTAL);
        localZoneView = normal("", 12);
        localZoneView.setGravity(Gravity.CENTER_HORIZONTAL);
        localCard.addView(localTimeView);
        localCard.addView(localDateView);
        localCard.addView(localZoneView);
        root.addView(localCard);

        root.addView(section("World clock"));
        LinearLayout worldCard = card();
        for (int i = 0; i < WORLD_CLOCKS.length; i++) {
            worldCard.addView(buildWorldRow(i, WORLD_CLOCKS[i][0], WORLD_CLOCKS[i][1]));
            if (i < WORLD_CLOCKS.length - 1) {
                Space divider = space(dp(6));
                worldCard.addView(divider);
            }
        }
        root.addView(worldCard);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(ContextCompat.getColor(this, R.color.gbw_background));
        scroll.addView(root);
        return scroll;
    }

    private LinearLayout buildWorldRow(int index, String label, String zoneId) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        TextView name = bold(label, 14);
        TextView offset = normal(zoneId, 11);
        worldOffsetViews[index] = offset;
        left.addView(name);
        left.addView(offset);

        TextView time = bold("--:--", 18);
        time.setGravity(Gravity.END);
        worldTimeViews[index] = time;

        LinearLayout.LayoutParams lpLeft = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams lpRight = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        row.addView(left, lpLeft);
        row.addView(time, lpRight);
        return row;
    }

    private void render() {
        Date now = new Date();

        TimeZone localTz = TimeZone.getDefault();
        SimpleDateFormat timeFmt = new SimpleDateFormat("HH:mm:ss", Locale.getDefault());
        SimpleDateFormat dateFmt = new SimpleDateFormat("EEE, dd MMM yyyy", Locale.getDefault());
        timeFmt.setTimeZone(localTz);
        dateFmt.setTimeZone(localTz);

        localTimeView.setText(timeFmt.format(now));
        localDateView.setText(dateFmt.format(now));
        localZoneView.setText(localTz.getID() + " (UTC" + formatOffset(localTz, now.getTime()) + ")");

        SimpleDateFormat worldFmt = new SimpleDateFormat("HH:mm", Locale.getDefault());
        SimpleDateFormat worldDateFmt = new SimpleDateFormat("dd MMM", Locale.getDefault());
        for (int i = 0; i < WORLD_CLOCKS.length; i++) {
            TimeZone tz = TimeZone.getTimeZone(WORLD_CLOCKS[i][1]);
            worldFmt.setTimeZone(tz);
            worldDateFmt.setTimeZone(tz);
            worldTimeViews[i].setText(worldFmt.format(now));
            String off = "UTC" + formatOffset(tz, now.getTime()) + " • " + worldDateFmt.format(now);
            worldOffsetViews[i].setText(off);
        }
    }

    private static String formatOffset(TimeZone tz, long whenMs) {
        int offsetMs = tz.getOffset(whenMs);
        int totalMin = Math.abs(offsetMs) / 60000;
        int hours = totalMin / 60;
        int minutes = totalMin % 60;
        String sign = offsetMs >= 0 ? "+" : "-";
        if (minutes == 0) return String.format(Locale.US, "%s%d", sign, hours);
        return String.format(Locale.US, "%s%d:%02d", sign, hours, minutes);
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

    private Space space(int h) { Space s = new Space(this); s.setMinimumHeight(h); return s; }
    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }
}
