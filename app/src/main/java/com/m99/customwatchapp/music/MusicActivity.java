package com.m99.customwatchapp.music;

import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.KeyEvent;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Space;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.m99.customwatchapp.R;
import com.m99.customwatchapp.sync.WatchForegroundService;

import org.json.JSONObject;

/** Simple music control UI. Shows last music_info/music_state from the phone; no fake data. */
public class MusicActivity extends AppCompatActivity {
    private final Handler handler = new Handler(Looper.getMainLooper());

    private TextView trackView;
    private TextView artistView;
    private TextView albumView;
    private TextView stateView;
    private TextView metaView;
    private TextView statusView;

    // Debounce UI media-key handling to avoid duplicate dispatches on some watch ROMs.
    private volatile long lastUiMediaKeyMs = 0L;
    private volatile String lastUiMediaKeyCmd = null;

    private final Runnable refreshRunnable = new Runnable() {
        @Override public void run() {
            render();
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildUi());
        render();
    }

    @Override protected void onResume() { super.onResume(); handler.post(refreshRunnable); }
    @Override protected void onPause() { super.onPause(); handler.removeCallbacks(refreshRunnable); }

    private ScrollView buildUi() {
        LinearLayout root = com.m99.customwatchapp.ui.WatchUi.root(this);

        root.addView(com.m99.customwatchapp.ui.WatchUi.title(this, "Music"));
        statusView = com.m99.customwatchapp.ui.WatchUi.body(this, "No music info received yet", 13);
        statusView.setGravity(Gravity.CENTER_HORIZONTAL);
        statusView.setPadding(0, dp(4), 0, 0);
        root.addView(statusView);

        LinearLayout infoCard = card();
        infoCard.addView(sectionLabel("TRACK"));
        trackView = bold("--", 24);
        trackView.setGravity(Gravity.CENTER_HORIZONTAL);
        trackView.setPadding(0, dp(4), 0, 0);
        infoCard.addView(trackView);
        infoCard.addView(space(dp(10)));
        infoCard.addView(sectionLabel("ARTIST"));
        artistView = normal("--", 16);
        artistView.setGravity(Gravity.CENTER_HORIZONTAL);
        infoCard.addView(artistView);
        infoCard.addView(space(dp(8)));
        infoCard.addView(sectionLabel("ALBUM"));
        albumView = normal("--", 14);
        albumView.setGravity(Gravity.CENTER_HORIZONTAL);
        infoCard.addView(albumView);
        infoCard.addView(space(dp(10)));
        stateView = normal("State: --", 14);
        stateView.setGravity(Gravity.CENTER_HORIZONTAL);
        stateView.setTextColor(com.m99.customwatchapp.ui.WatchUi.color(this, R.color.gbw_accent));
        infoCard.addView(stateView);
        metaView = normal("", 12);
        metaView.setGravity(Gravity.CENTER_HORIZONTAL);
        metaView.setPadding(0, dp(4), 0, 0);
        infoCard.addView(metaView);
        root.addView(infoCard);

        root.addView(section("Controls"));
        LinearLayout controls = card();

        Button playPauseBtn = com.m99.customwatchapp.ui.WatchUi.primaryButton(this, "Play / Pause");
        playPauseBtn.setOnClickListener(v -> sendCmd("playpause"));
        controls.addView(playPauseBtn, fullWidthBtnLp(0));

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setPadding(0, dp(8), 0, 0);
        Button prevBtn = controlBtn("Prev");
        prevBtn.setOnClickListener(v -> sendCmd("previous"));
        Button nextBtn = controlBtn("Next");
        nextBtn.setOnClickListener(v -> sendCmd("next"));
        addWeighted(row1, prevBtn);
        addWeighted(row1, nextBtn);
        controls.addView(row1);

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setPadding(0, dp(8), 0, 0);
        Button volDownBtn = controlBtn("Vol −");
        volDownBtn.setOnClickListener(v -> sendCmd("volumedown"));
        Button volUpBtn = controlBtn("Vol +");
        volUpBtn.setOnClickListener(v -> sendCmd("volumeup"));
        addWeighted(row2, volDownBtn);
        addWeighted(row2, volUpBtn);
        controls.addView(row2);

        TextView hint = normal("Commands are sent to phone over BLE. No fake playback data.", 12);
        hint.setGravity(Gravity.CENTER_HORIZONTAL);
        hint.setPadding(0, dp(10), 0, 0);
        controls.addView(hint);
        root.addView(controls);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setBackgroundColor(com.m99.customwatchapp.ui.WatchUi.color(this, R.color.gbw_background));
        scroll.addView(root);
        return scroll;
    }

    private void sendCmd(String action) {
        WatchForegroundService svc = WatchForegroundService.getInstance();
        if (svc == null) {
            statusView.setText("Service not running");
            return;
        }
        boolean ok = svc.sendMusicCmdToPhone(action, null);
        statusView.setText(ok ? "Sent: " + action : "Failed to send: " + action);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event != null && event.getAction() == KeyEvent.ACTION_DOWN) {
            if (event.getRepeatCount() > 0) return true; // ignore long-press repeats
            String cmd = mapMediaKey(event.getKeyCode());
            if (cmd != null) {
                // Debounce UI key path too (some ROMs emit rapid duplicates).
                long now = System.currentTimeMillis();
                if (now - lastUiMediaKeyMs < 350 && cmd.equals(lastUiMediaKeyCmd)) return true;
                lastUiMediaKeyMs = now;
                lastUiMediaKeyCmd = cmd;
                sendCmd(cmd);
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    private String mapMediaKey(int keyCode) {
        switch (keyCode) {
            // Treat play/pause-like hardware keys as toggle to avoid inverted behavior on M99 ROMs.
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_HEADSETHOOK:
            case KeyEvent.KEYCODE_MEDIA_PLAY:
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_STOP:
                return "playpause";
            case KeyEvent.KEYCODE_MEDIA_NEXT:
                return "next";
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
                return "previous";
            default:
                return null;
        }
    }

    private void render() {
        WatchForegroundService svc = WatchForegroundService.getInstance();
        if (svc == null) {
            statusView.setText("Service not running");
            showNoMusic();
            return;
        }

        JSONObject info = svc.getLastMusicInfo();
        JSONObject state = svc.getLastMusicState();
        boolean hasInfo = info != null && info.length() > 0;
        boolean hasState = state != null && state.length() > 0;

        if (!hasInfo && !hasState) {
            statusView.setText("No music info received yet");
            showNoMusic();
            return;
        }

        statusView.setText("Showing last received music data");

        if (hasInfo) {
            trackView.setText(displayOrDash(info, "track", "title"));
            artistView.setText(displayOrDash(info, "artist"));
            albumView.setText(displayOrDash(info, "album"));
        } else {
            trackView.setText("--");
            artistView.setText("--");
            albumView.setText("--");
        }

        stateView.setText("State: " + formatState(state));
        metaView.setText(buildMeta(info, state));
    }

    private void showNoMusic() {
        trackView.setText("--");
        artistView.setText("--");
        albumView.setText("--");
        stateView.setText("State: --");
        metaView.setText("");
    }

    private String displayOrDash(JSONObject obj, String... keys) {
        if (obj == null) return "--";
        for (String k : keys) {
            if (k == null) continue;
            String v = obj.optString(k, null);
            if (v != null) {
                v = v.trim();
                if (!v.isEmpty() && !"null".equalsIgnoreCase(v)) return v;
            }
        }
        return "--";
    }

    private String formatState(JSONObject state) {
        if (state == null || state.length() == 0) return "--";
        // GB may send string ("play"/"pause"/"stop") or numeric state.
        Object raw = state.opt("state");
        if (raw == null) {
            raw = state.opt("playback_state");
        }
        if (raw == null) return "--";
        // Handle numeric (or numeric-string) values first.
        Integer n = null;
        if (raw instanceof Number) {
            n = ((Number) raw).intValue();
        } else {
            String s0 = String.valueOf(raw).trim();
            if (!s0.isEmpty() && !"null".equalsIgnoreCase(s0)) {
                try { n = Integer.parseInt(s0); } catch (Exception ignored) {}
            }
        }
        if (n != null) {
            if (n == 1) return "Play";
            if (n == 2) return "Pausa";
            return "--"; // 0/3(stop)/unknown -> nessuna traccia
        }
        String s = String.valueOf(raw).trim().toLowerCase(java.util.Locale.US);
        if (s.isEmpty() || "null".equalsIgnoreCase(s)) return "--";
        if (s.equals("play") || s.equals("playing") || s.equals("true")) return "Play";
        if (s.equals("pause") || s.equals("paused") || s.equals("false")) return "Pausa";
        return "--"; // stop/unknown/altro -> nessuna traccia
    }

    private String buildMeta(JSONObject info, JSONObject state) {
        StringBuilder sb = new StringBuilder();
        if (state != null) {
            if (state.has("position") && !state.isNull("position")) {
                sb.append("pos=").append(state.opt("position"));
            }
        }
        if (info != null) {
            if (info.has("duration") && !info.isNull("duration")) {
                if (sb.length() > 0) sb.append("  ");
                sb.append("dur=").append(info.opt("duration"));
            }
            if (info.has("trackNr") && !info.isNull("trackNr")) {
                if (sb.length() > 0) sb.append("  ");
                sb.append("track=").append(info.opt("trackNr"));
                if (info.has("trackCount") && !info.isNull("trackCount")) {
                    sb.append("/").append(info.opt("trackCount"));
                }
            }
        }
        return sb.toString();
    }

    private void addWeighted(LinearLayout row, Button b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMarginEnd(dp(8));
        lp.height = dp(48);
        if (row.getChildCount() > 0) {
            // last item gets no end margin; handled by caller layout simplicity
        }
        row.addView(b, lp);
        // remove end margin on last child
        if (row.getChildCount() > 0) {
            View last = row.getChildAt(row.getChildCount() - 1);
            LinearLayout.LayoutParams llp = (LinearLayout.LayoutParams) last.getLayoutParams();
            llp.setMarginEnd(0);
            last.setLayoutParams(llp);
            if (row.getChildCount() > 1) {
                View prev = row.getChildAt(row.getChildCount() - 2);
                LinearLayout.LayoutParams plp = (LinearLayout.LayoutParams) prev.getLayoutParams();
                plp.setMarginEnd(dp(8));
                prev.setLayoutParams(plp);
            }
        }
    }

    private LinearLayout card() { return com.m99.customwatchapp.ui.WatchUi.card(this); }
    private TextView section(String s) { return com.m99.customwatchapp.ui.WatchUi.sectionTitle(this, s); }
    private TextView sectionLabel(String s) { return com.m99.customwatchapp.ui.WatchUi.metricLabel(this, s); }
    private TextView title(String s) { return com.m99.customwatchapp.ui.WatchUi.title(this, s); }
    private TextView bold(String s, int size) {
        TextView t = new TextView(this); t.setText(s); t.setTextSize(Math.max(16, size));
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setTextColor(com.m99.customwatchapp.ui.WatchUi.color(this, R.color.gbw_text_primary)); return t;
    }
    private TextView normal(String s, int size) { return com.m99.customwatchapp.ui.WatchUi.body(this, s, Math.max(12, size)); }
    private Button controlBtn(String s) { return com.m99.customwatchapp.ui.WatchUi.smallButton(this, s); }
    private Space space(int h) { return com.m99.customwatchapp.ui.WatchUi.space(this, Math.max(4, (int)(h / Math.max(1f, getResources().getDisplayMetrics().density)))); }
    private LinearLayout.LayoutParams fullWidthBtnLp(int topDp) { return com.m99.customwatchapp.ui.WatchUi.fullWidthLp(this, topDp); }
    private int dp(int v) { return com.m99.customwatchapp.ui.WatchUi.dp(this, v); }
}
