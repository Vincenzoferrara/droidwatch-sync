package com.m99.customwatchapp.notifications;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.m99.customwatchapp.R;
import com.m99.customwatchapp.sync.WatchForegroundService;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Displays canned responses/messages received from Gadgetbridge via Bangle.js
 * (t:"canned_responses_sync"). Read-only, shows stored payload from prefs.
 */
public class CannedMessagesActivity extends AppCompatActivity {

    private TextView statusView;
    private LinearLayout listContainer;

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
        LinearLayout root = com.m99.customwatchapp.ui.WatchUi.root(this);

        root.addView(com.m99.customwatchapp.ui.WatchUi.title(this, "Canned messages"));
        TextView sub = com.m99.customwatchapp.ui.WatchUi.body(this, "Synced from Gadgetbridge. Read-only.", 13);
        sub.setPadding(0, dp(4), 0, 0);
        root.addView(sub);

        LinearLayout statusCard = com.m99.customwatchapp.ui.WatchUi.card(this);
        statusView = com.m99.customwatchapp.ui.WatchUi.body(this, "", 13);
        statusView.setLineSpacing(dp(2), 1f);
        statusCard.addView(statusView);
        root.addView(statusCard);

        listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        root.addView(listContainer);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setBackgroundColor(com.m99.customwatchapp.ui.WatchUi.color(this, R.color.gbw_background));
        scroll.addView(root);
        return scroll;
    }

    private void render() {
        JSONArray arr = loadMessages();
        long ts = loadTs();
        int count = arr != null ? arr.length() : 0;

        StringBuilder status = new StringBuilder();
        status.append("Stored messages: ").append(count);
        if (ts > 0) {
            status.append("\nLast received: ").append(formatTs(ts));
        } else {
            status.append("\nLast received: never");
        }
        statusView.setText(status.toString());

        listContainer.removeAllViews();
        if (arr == null || arr.length() == 0) {
            TextView empty = new TextView(this);
            empty.setText("No canned messages received yet.\n\nIn Gadgetbridge, configure canned replies for the Bangle.js device and sync them to the watch.");
            empty.setTextSize(14);
            empty.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_secondary));
            empty.setPadding(dp(4), dp(8), dp(4), dp(8));
            listContainer.addView(empty);
            return;
        }

        for (int i = 0; i < arr.length(); i++) {
            JSONObject obj = arr.optJSONObject(i);
            String text = "";
            String disp = null;
            if (obj != null) {
                text = obj.optString("text", obj.optString("msg", ""));
                if (obj.has("disp") && !obj.isNull("disp")) disp = obj.optString("disp", null);
            } else {
                Object raw = arr.opt(i);
                text = raw != null ? String.valueOf(raw) : "";
            }
            listContainer.addView(buildMessageCard(i + 1, text, disp));
        }
    }

    private LinearLayout buildMessageCard(int index, String text, String disp) {
        LinearLayout card = com.m99.customwatchapp.ui.WatchUi.card(this);

        TextView header = com.m99.customwatchapp.ui.WatchUi.label(this, "MESSAGE " + index);
        header.setTextColor(com.m99.customwatchapp.ui.WatchUi.color(this, R.color.gbw_accent));
        card.addView(header);

        TextView body = new TextView(this);
        body.setText((text != null && !text.trim().isEmpty()) ? text : "(empty)");
        body.setTextSize(17);
        body.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        body.setTextColor(com.m99.customwatchapp.ui.WatchUi.color(this, R.color.gbw_text_primary));
        body.setPadding(0, dp(6), 0, 0);
        body.setLineSpacing(dp(2), 1f);
        card.addView(body);

        if (disp != null && !disp.trim().isEmpty() && !disp.equals(text)) {
            TextView dispView = com.m99.customwatchapp.ui.WatchUi.body(this, "Display: " + disp, 13);
            dispView.setPadding(0, dp(6), 0, 0);
            card.addView(dispView);
        }

        return card;
    }

    private JSONArray loadMessages() {
        WatchForegroundService svc = WatchForegroundService.getInstance();
        if (svc != null) {
            try {
                JSONArray arr = svc.getLastCannedMessagesPayload();
                if (arr != null) return arr;
            } catch (Exception ignored) { }
        }
        try {
            SharedPreferences sp = getSharedPreferences(WatchForegroundService.PREFS, Context.MODE_PRIVATE);
            String json = sp.getString("bangle_canned_messages_json", null);
            if (json == null || json.trim().isEmpty()) return null;
            return new JSONArray(json);
        } catch (Exception ignored) {
            return null;
        }
    }

    private long loadTs() {
        WatchForegroundService svc = WatchForegroundService.getInstance();
        if (svc != null) {
            long ts = svc.getLastCannedMessagesTs();
            if (ts > 0) return ts;
        }
        try {
            SharedPreferences sp = getSharedPreferences(WatchForegroundService.PREFS, Context.MODE_PRIVATE);
            return sp.getLong("bangle_canned_messages_ts", 0L);
        } catch (Exception ignored) {
            return 0L;
        }
    }

    private static String formatTs(long ts) {
        try {
            return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(new Date(ts));
        } catch (Exception e) {
            return String.valueOf(ts);
        }
    }

    private int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }
}
