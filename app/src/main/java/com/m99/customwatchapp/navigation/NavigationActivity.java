package com.m99.customwatchapp.navigation;

import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Space;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.m99.customwatchapp.R;
import com.m99.customwatchapp.sync.WatchForegroundService;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Displays last navigation payload received from Gadgetbridge (set_navigation).
 * No fake data: shows "no navigation data" when absent.
 */
public class NavigationActivity extends AppCompatActivity {

    private TextView summaryView;
    private TextView detailsView;
    private TextView rawView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildUi());
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
    }

    private ScrollView buildUi() {
        int pad = dp(14);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, dp(24));
        root.setBackgroundColor(ContextCompat.getColor(this, R.color.gbw_background));

        root.addView(title("Navigation"));
        root.addView(normal("Last turn-by-turn payload from Gadgetbridge (set_navigation). No fake data.", 12));
        root.addView(space(dp(8)));

        LinearLayout card = card();
        summaryView = bold("No navigation data", 18);
        summaryView.setGravity(Gravity.CENTER_HORIZONTAL);
        detailsView = normal("", 13);
        detailsView.setGravity(Gravity.START);
        card.addView(summaryView);
        card.addView(space(dp(4)));
        card.addView(detailsView);
        root.addView(card);

        root.addView(section("Raw payload"));
        LinearLayout rawCard = card();
        rawView = normal("No navigation data", 11);
        rawView.setTypeface(Typeface.MONOSPACE);
        rawCard.addView(rawView);
        root.addView(rawCard);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(ContextCompat.getColor(this, R.color.gbw_background));
        scroll.addView(root);
        return scroll;
    }

    private void render() {
        JSONObject payload = getPayload();
        long receivedTs = getReceivedTs();
        if (payload == null || payload.length() == 0) {
            summaryView.setText("No navigation data");
            detailsView.setText(receivedTs > 0
                    ? "Last received: " + formatTs(receivedTs) + "\nPayload was empty."
                    : "No navigation payload has been received yet.");
            rawView.setText("No navigation data");
            return;
        }

        summaryView.setText(buildSummary(payload));
        detailsView.setText(buildDetails(payload, receivedTs));
        try {
            rawView.setText(payload.toString(2));
        } catch (Exception e) {
            rawView.setText(payload.toString());
        }
    }

    private JSONObject getPayload() {
        WatchForegroundService svc = WatchForegroundService.getInstance();
        if (svc != null && svc.getLastNavigationPayload() != null) {
            return svc.getLastNavigationPayload();
        }
        try {
            String json = getSharedPreferences(WatchForegroundService.PREFS, MODE_PRIVATE)
                    .getString("last_navigation_json", null);
            if (json != null && !json.trim().isEmpty()) return new JSONObject(json);
        } catch (Exception ignored) { }
        return null;
    }

    private long getReceivedTs() {
        WatchForegroundService svc = WatchForegroundService.getInstance();
        if (svc != null) {
            long ts = svc.getLastNavigationReceivedTs();
            if (ts > 0) return ts;
        }
        return getSharedPreferences(WatchForegroundService.PREFS, MODE_PRIVATE)
                .getLong("last_navigation_received_ts", 0L);
    }

    private String buildSummary(JSONObject p) {
        String instruction = optString(p, "instruction");
        String distance = optString(p, "distance_to_turn");
        StringBuilder sb = new StringBuilder();
        if (instruction != null) sb.append(instruction);
        if (distance != null) {
            if (sb.length() > 0) sb.append("\n");
            sb.append(distance);
        }
        if (sb.length() == 0) return "Navigation data received";
        return sb.toString();
    }

    private String buildDetails(JSONObject p, long receivedTs) {
        StringBuilder sb = new StringBuilder();
        if (receivedTs > 0) sb.append("Received: ").append(formatTs(receivedTs)).append("\n");
        appendField(sb, "Instruction", optString(p, "instruction"));
        appendField(sb, "Distance to turn", optString(p, "distance_to_turn"));
        appendField(sb, "Distance to turn (m)", optNumber(p, "distance_to_turn_meters"));
        appendField(sb, "Next action", formatNextAction(p));
        appendField(sb, "ETA", optString(p, "eta"));
        appendField(sb, "Distance to target", optString(p, "distance_to_target"));
        appendField(sb, "Distance to target (m)", optNumber(p, "distance_to_target_meters"));
        appendField(sb, "Total time to destination", optString(p, "total_time_to_destination"));
        appendField(sb, "Completion %", optNumber(p, "completion_percent"));
        if (sb.length() == 0) sb.append("Navigation payload received, but no recognized fields to display.");
        return sb.toString().trim();
    }

    private String formatNextAction(JSONObject p) {
        if (!p.has("next_action") || p.isNull("next_action")) return null;
        Object v = p.opt("next_action");
        if (v instanceof Number) {
            int code = ((Number) v).intValue();
            String name = nextActionName(code);
            return name != null ? code + " (" + name + ")" : String.valueOf(code);
        }
        String s = String.valueOf(v).trim();
        return s.isEmpty() || "null".equalsIgnoreCase(s) ? null : s;
    }

    private static String nextActionName(int code) {
        switch (code) {
            case 0: return "continue";
            case 1: return "turn left";
            case 2: return "turn right";
            case 3: return "turn slightly left";
            case 4: return "turn slightly right";
            case 5: return "turn sharply left";
            case 6: return "turn sharply right";
            case 7: return "keep left";
            case 8: return "keep right";
            case 9: return "u-turn left";
            case 10: return "u-turn right";
            case 11: return "off route";
            case 12: return "roundabout right";
            case 13: return "roundabout left";
            case 14: return "roundabout straight";
            case 15: return "roundabout slight right";
            case 16: return "roundabout slight left";
            case 17: return "roundabout sharp right";
            case 18: return "roundabout sharp left";
            case 19: return "merge";
            case 20: return "finish";
            case 21: return "beeline";
            default: return null;
        }
    }

    private static void appendField(StringBuilder sb, String label, String value) {
        if (value == null) return;
        String v = value.trim();
        if (v.isEmpty() || "null".equalsIgnoreCase(v)) return;
        if (sb.length() > 0) sb.append("\n");
        sb.append(label).append(": ").append(v);
    }

    private static String optString(JSONObject o, String key) {
        if (o == null || !o.has(key) || o.isNull(key)) return null;
        String v = String.valueOf(o.opt(key)).trim();
        return v.isEmpty() || "null".equalsIgnoreCase(v) ? null : v;
    }

    private static String optNumber(JSONObject o, String key) {
        if (o == null || !o.has(key) || o.isNull(key)) return null;
        Object v = o.opt(key);
        if (v instanceof Number) {
            double d = ((Number) v).doubleValue();
            if (Math.abs(d - Math.rint(d)) < 0.0001d) return String.format(Locale.US, "%.0f", d);
            return String.format(Locale.US, "%.1f", d);
        }
        String s = String.valueOf(v).trim();
        return s.isEmpty() || "null".equalsIgnoreCase(s) ? null : s;
    }

    private static String formatTs(long ts) {
        try {
            return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(new Date(ts));
        } catch (Exception e) {
            return String.valueOf(ts);
        }
    }

    private LinearLayout card() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        int p = dp(10);
        l.setPadding(p, p, p, p);
        l.setBackgroundColor(ContextCompat.getColor(this, R.color.gbw_card_background));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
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
