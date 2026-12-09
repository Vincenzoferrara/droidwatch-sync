package com.m99.customwatchapp.music;

import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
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
        int pad = dp(14);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, dp(24));
        root.setBackgroundColor(ContextCompat.getColor(this, R.color.gbw_background));

        root.addView(title("Music"));
        statusView = normal("No music info received yet", 12);
        statusView.setGravity(Gravity.CENTER_HORIZONTAL);
        root.addView(statusView);
        root.addView(space(dp(8)));

        LinearLayout infoCard = card();
        infoCard.addView(sectionLabel("Track"));
        trackView = bold("--", 20);
        trackView.setGravity(Gravity.CENTER_HORIZONTAL);
        infoCard.addView(trackView);
        infoCard.addView(space(dp(6)));
        infoCard.addView(sectionLabel("Artist"));
        artistView = normal("--", 15);
        artistView.setGravity(Gravity.CENTER_HORIZONTAL);
        infoCard.addView(artistView);
        infoCard.addView(space(dp(6)));
        infoCard.addView(sectionLabel("Album"));
        albumView = normal("--", 14);
        albumView.setGravity(Gravity.CENTER_HORIZONTAL);
        infoCard.addView(albumView);
        infoCard.addView(space(dp(8)));
        stateView = normal("State: --", 13);
        stateView.setGravity(Gravity.CENTER_HORIZONTAL);
        infoCard.addView(stateView);
        metaView = normal("", 11);
        metaView.setGravity(Gravity.CENTER_HORIZONTAL);
        infoCard.addView(metaView);
        root.addView(infoCard);

        root.addView(section("Controls"));
        LinearLayout controls = card();

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setGravity(Gravity.CENTER);
        Button prevBtn = controlBtn("Prev");
        prevBtn.setOnClickListener(v -> sendCmd("previous"));
        Button playPauseBtn = controlBtn("Play/Pause");
        playPauseBtn.setOnClickListener(v -> sendCmd("playpause"));
        Button nextBtn = controlBtn("Next");
        nextBtn.setOnClickListener(v -> sendCmd("next"));
        addWeighted(row1, prevBtn);
        addWeighted(row1, playPauseBtn);
        addWeighted(row1, nextBtn);
        controls.addView(row1);

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setGravity(Gravity.CENTER);
        row2.setPadding(0, dp(6), 0, 0);
        Button volDownBtn = controlBtn("Vol-");
        volDownBtn.setOnClickListener(v -> sendCmd("volumedown"));
        Button volUpBtn = controlBtn("Vol+");
        volUpBtn.setOnClickListener(v -> sendCmd("volumeup"));
        addWeighted(row2, volDownBtn);
        addWeighted(row2, volUpBtn);
        controls.addView(row2);

        TextView hint = normal("Commands are sent to phone over BLE. No fake playback data.", 11);
        hint.setGravity(Gravity.CENTER_HORIZONTAL);
        hint.setPadding(0, dp(8), 0, 0);
        controls.addView(hint);
        root.addView(controls);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(ContextCompat.getColor(this, R.color.gbw_background));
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
        lp.setMarginEnd(dp(4));
        row.addView(b, lp);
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

    private TextView sectionLabel(String s) {
        TextView t = normal(s, 11);
        t.setGravity(Gravity.CENTER_HORIZONTAL);
        t.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_secondary));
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

    private Button controlBtn(String s) {
        Button b = new Button(this);
        b.setText(s);
        b.setTextSize(12);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(dp(8), dp(8), dp(8), dp(8));
        return b;
    }

    private Space space(int h) { Space s = new Space(this); s.setMinimumHeight(h); return s; }
    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }
}
