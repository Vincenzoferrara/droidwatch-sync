package com.m99.customwatchapp.weather;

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

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Iterator;
import java.util.Locale;

/**
 * Displays last weather payload received from Gadgetbridge (set_weather).
 * No fake data: shows "no weather data" when absent. Also shows time sync status.
 */
public class WeatherActivity extends AppCompatActivity {

    private TextView weatherSummaryView;
    private TextView weatherDetailsView;
    private TextView weatherRawView;
    private TextView timeSyncView;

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

        root.addView(title("Weather"));
        root.addView(normal("Last payload received from Gadgetbridge (set_weather). No fake data.", 12));
        root.addView(space(dp(8)));

        LinearLayout weatherCard = card();
        weatherSummaryView = bold("No weather data", 18);
        weatherSummaryView.setGravity(Gravity.CENTER_HORIZONTAL);
        weatherDetailsView = normal("", 13);
        weatherDetailsView.setGravity(Gravity.START);
        weatherCard.addView(weatherSummaryView);
        weatherCard.addView(space(dp(4)));
        weatherCard.addView(weatherDetailsView);
        root.addView(weatherCard);

        root.addView(section("Raw payload"));
        LinearLayout rawCard = card();
        weatherRawView = normal("No weather data", 11);
        weatherRawView.setTypeface(Typeface.MONOSPACE);
        rawCard.addView(weatherRawView);
        root.addView(rawCard);

        root.addView(section("Time sync status"));
        LinearLayout tsCard = card();
        tsCard.addView(normal("Shows last time_sync received and ack status. System clock is not set by this app.", 11));
        timeSyncView = normal("No time_sync received yet", 12);
        timeSyncView.setPadding(0, dp(6), 0, 0);
        tsCard.addView(timeSyncView);
        root.addView(tsCard);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(ContextCompat.getColor(this, R.color.gbw_background));
        scroll.addView(root);
        return scroll;
    }

    private void render() {
        renderWeather();
        renderTimeSync();
    }

    private void renderWeather() {
        JSONObject payload = getWeatherPayload();
        long receivedTs = getWeatherReceivedTs();
        if (payload == null || payload.length() == 0) {
            weatherSummaryView.setText("No weather data");
            weatherDetailsView.setText(receivedTs > 0
                    ? "Last received: " + formatTs(receivedTs) + "\nPayload was empty."
                    : "No weather payload has been received yet.");
            weatherRawView.setText("No weather data");
            return;
        }

        String summary = buildWeatherSummary(payload);
        String details = buildWeatherDetails(payload, receivedTs);
        weatherSummaryView.setText(summary);
        weatherDetailsView.setText(details);
        try {
            weatherRawView.setText(payload.toString(2));
        } catch (Exception e) {
            weatherRawView.setText(payload.toString());
        }
    }

    private void renderTimeSync() {
        JSONObject status = getTimeSyncStatus();
        if (status == null || status.length() == 0) {
            timeSyncView.setText("No time_sync received yet");
            return;
        }
        StringBuilder sb = new StringBuilder();
        long receivedAt = status.optLong("received_at_ms", 0L);
        if (receivedAt > 0) sb.append("Received at: ").append(formatTs(receivedAt)).append("\n");
        if (status.has("received_ts")) sb.append("Payload ts: ").append(status.opt("received_ts")).append("\n");
        if (status.has("tz")) sb.append("Timezone: ").append(status.optString("tz", "")).append("\n");
        sb.append("Ack OK: ").append(status.optBoolean("ack_ok", false)).append("\n");
        sb.append("Applied: ").append(status.optBoolean("applied", false)).append("\n");
        if (status.has("reason")) sb.append("Reason: ").append(status.optString("reason", "")).append("\n");
        sb.append("\nSystem clock was not set by this app.");
        timeSyncView.setText(sb.toString().trim());
    }

    private JSONObject getWeatherPayload() {
        WatchForegroundService svc = WatchForegroundService.getInstance();
        if (svc != null && svc.getLastWeatherPayload() != null) {
            return svc.getLastWeatherPayload();
        }
        try {
            String json = getSharedPreferences(WatchForegroundService.PREFS, MODE_PRIVATE)
                    .getString("last_weather_json", null);
            if (json != null && !json.trim().isEmpty()) return new JSONObject(json);
        } catch (Exception ignored) { }
        return null;
    }

    private long getWeatherReceivedTs() {
        WatchForegroundService svc = WatchForegroundService.getInstance();
        if (svc != null) {
            long ts = svc.getLastWeatherReceivedTs();
            if (ts > 0) return ts;
        }
        return getSharedPreferences(WatchForegroundService.PREFS, MODE_PRIVATE)
                .getLong("last_weather_received_ts", 0L);
    }

    private JSONObject getTimeSyncStatus() {
        WatchForegroundService svc = WatchForegroundService.getInstance();
        if (svc != null && svc.getLastTimeSyncStatus() != null) {
            return svc.getLastTimeSyncStatus();
        }
        try {
            String json = getSharedPreferences(WatchForegroundService.PREFS, MODE_PRIVATE)
                    .getString("last_time_sync_status_json", null);
            if (json != null && !json.trim().isEmpty()) return new JSONObject(json);
        } catch (Exception ignored) { }
        return null;
    }

    private String buildWeatherSummary(JSONObject p) {
        String location = optStringAny(p, "location", "place", "name");
        String condition = optStringAny(p, "currentCondition", "condition", "weatherCondition", "currentConditionCode");
        String temp = optTempString(p, "currentTemp", "temp", "temperature", "currentTemperature");
        StringBuilder sb = new StringBuilder();
        if (temp != null) sb.append(temp);
        if (condition != null) {
            if (sb.length() > 0) sb.append(" • ");
            sb.append(condition);
        }
        if (location != null) {
            if (sb.length() > 0) sb.append("\n");
            sb.append(location);
        }
        if (sb.length() == 0) return "Weather data received";
        return sb.toString();
    }

    private String buildWeatherDetails(JSONObject p, long receivedTs) {
        StringBuilder sb = new StringBuilder();
        if (receivedTs > 0) sb.append("Received: ").append(formatTs(receivedTs)).append("\n");

        appendField(sb, "Location", optStringAny(p, "location", "place", "name"));
        appendField(sb, "Condition", optStringAny(p, "currentCondition", "condition", "weatherCondition"));
        appendField(sb, "Current temp", optTempString(p, "currentTemp", "temp", "temperature", "currentTemperature"));
        appendField(sb, "Feels like", optTempString(p, "feelsLikeTemp", "feelsLike", "apparentTemperature"));
        appendField(sb, "Today min", optTempString(p, "todayMinTemp", "minTemp", "todayMin", "low"));
        appendField(sb, "Today max", optTempString(p, "todayMaxTemp", "maxTemp", "todayMax", "high"));
        appendField(sb, "Humidity", optNumberString(p, "humidity", "currentHumidity"));
        appendField(sb, "Wind", optNumberString(p, "windSpeed", "wind", "currentWindSpeed"));
        appendField(sb, "Precip.", optNumberString(p, "precipProbability", "precipitationProbability", "precipChance"));
        appendField(sb, "UV index", optNumberString(p, "uvIndex", "uv"));
        if (p.has("timestamp")) appendField(sb, "Payload timestamp", String.valueOf(p.opt("timestamp")));

        JSONArray forecasts = optArrayAny(p, "forecasts", "dailyForecasts", "forecast", "daily", "locations");
        if (forecasts != null && forecasts.length() > 0) {
            sb.append("\nForecasts: ").append(forecasts.length()).append(" item(s)\n");
            int max = Math.min(forecasts.length(), 4);
            for (int i = 0; i < max; i++) {
                JSONObject f = forecasts.optJSONObject(i);
                if (f == null) continue;
                String line = formatForecastItem(f);
                if (line != null && !line.trim().isEmpty()) sb.append("• ").append(line).append("\n");
            }
        }

        // If we only got received time, still show that payload has unknown fields.
        if (sb.length() == 0) sb.append("Weather payload received, but no recognized fields to display.");
        else if (sb.toString().trim().equals("Received: " + formatTs(receivedTs))) {
            sb.append("No recognized weather fields; see raw payload below.");
        }
        return sb.toString().trim();
    }

    private String formatForecastItem(JSONObject f) {
        String when = optStringAny(f, "date", "day", "time", "timestamp", "dt");
        String cond = optStringAny(f, "condition", "currentCondition", "weatherCondition");
        String min = optTempString(f, "minTemp", "todayMinTemp", "low", "min");
        String max = optTempString(f, "maxTemp", "todayMaxTemp", "high", "max");
        String temp = optTempString(f, "temp", "currentTemp", "temperature");
        StringBuilder sb = new StringBuilder();
        if (when != null) sb.append(when);
        if (cond != null) { if (sb.length() > 0) sb.append(" "); sb.append(cond); }
        String range = null;
        if (min != null && max != null) range = min + "/" + max;
        else if (max != null) range = max;
        else if (min != null) range = min;
        else if (temp != null) range = temp;
        if (range != null) { if (sb.length() > 0) sb.append(" "); sb.append(range); }
        if (sb.length() == 0) {
            // Fallback: show a couple of scalar fields
            Iterator<String> keys = f.keys();
            int n = 0;
            while (keys.hasNext() && n < 3) {
                String k = keys.next();
                Object v = f.opt(k);
                if (v instanceof JSONObject || v instanceof JSONArray) continue;
                if (sb.length() > 0) sb.append(", ");
                sb.append(k).append("=").append(v);
                n++;
            }
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    private void appendField(StringBuilder sb, String label, String value) {
        if (value == null) return;
        String v = value.trim();
        if (v.isEmpty() || "null".equalsIgnoreCase(v)) return;
        if (sb.length() > 0) sb.append("\n");
        sb.append(label).append(": ").append(v);
    }

    private static String optStringAny(JSONObject o, String... keys) {
        for (String k : keys) {
            if (o.has(k) && !o.isNull(k)) {
                String v = String.valueOf(o.opt(k)).trim();
                if (!v.isEmpty() && !"null".equalsIgnoreCase(v)) return v;
            }
        }
        return null;
    }

    private static JSONArray optArrayAny(JSONObject o, String... keys) {
        for (String k : keys) {
            JSONArray a = o.optJSONArray(k);
            if (a != null) return a;
        }
        return null;
    }

    private static String optNumberString(JSONObject o, String... keys) {
        for (String k : keys) {
            if (o.has(k) && !o.isNull(k)) {
                Object v = o.opt(k);
                if (v instanceof Number) {
                    double d = ((Number) v).doubleValue();
                    if (Math.abs(d - Math.rint(d)) < 0.0001d) return String.format(Locale.US, "%.0f", d);
                    return String.format(Locale.US, "%.1f", d);
                }
                String s = String.valueOf(v).trim();
                if (!s.isEmpty() && !"null".equalsIgnoreCase(s)) return s;
            }
        }
        return null;
    }

    private static String optTempString(JSONObject o, String... keys) {
        for (String k : keys) {
            if (o.has(k) && !o.isNull(k)) {
                Object v = o.opt(k);
                if (v instanceof Number) {
                    double d = ((Number) v).doubleValue();
                    // Gadgetbridge may send Kelvin*100? Usually sends temp in Kelvin or Celsius depending; do not guess.
                    // Display raw numeric value as received, with degree sign only as formatting hint.
                    if (Math.abs(d - Math.rint(d)) < 0.0001d) return String.format(Locale.US, "%.0f", d);
                    return String.format(Locale.US, "%.1f", d);
                }
                String s = String.valueOf(v).trim();
                if (!s.isEmpty() && !"null".equalsIgnoreCase(s)) return s;
            }
        }
        return null;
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
