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
        int pad = dp(14);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, dp(24));
        root.setBackgroundColor(ContextCompat.getColor(this, R.color.gbw_background));

        TextView title = new TextView(this);
        title.setText("Canned messages");
        title.setTextSize(20);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_primary));
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("Messages synced from Gadgetbridge (Bangle.js canned_responses_sync). Read-only.");
        sub.setTextSize(12);
        sub.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_secondary));
        sub.setPadding(0, dp(4), 0, dp(10));
        root.addView(sub);

        statusView = new TextView(this);
        statusView.setTextSize(12);
        statusView.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_secondary));
        statusView.setPadding(dp(12), dp(10), dp(12), dp(10));
        statusView.setBackgroundColor(ContextCompat.getColor(this, R.color.gbw_card_background));
        root.addView(statusView);

        listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        listContainer.setPadding(0, dp(10), 0, 0);
        root.addView(listContainer);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(ContextCompat.getColor(this, R.color.gbw_background));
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
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundColor(ContextCompat.getColor(this, R.color.gbw_card_background));
        int p = dp(12);
        card.setPadding(p, p, p, p);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        card.setLayoutParams(lp);

        TextView header = new TextView(this);
        header.setText("Message " + index);
        header.setTextSize(11);
        header.setTextColor(ContextCompat.getColor(this, R.color.gbw_accent));
        card.addView(header);

        TextView body = new TextView(this);
        body.setText((text != null && !text.trim().isEmpty()) ? text : "(empty)");
        body.setTextSize(16);
        body.setTypeface(null, Typeface.BOLD);
        body.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_primary));
        body.setPadding(0, dp(4), 0, 0);
        card.addView(body);

        if (disp != null && !disp.trim().isEmpty() && !disp.equals(text)) {
            TextView dispView = new TextView(this);
            dispView.setText("Display: " + disp);
            dispView.setTextSize(12);
            dispView.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_secondary));
            dispView.setPadding(0, dp(4), 0, 0);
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
