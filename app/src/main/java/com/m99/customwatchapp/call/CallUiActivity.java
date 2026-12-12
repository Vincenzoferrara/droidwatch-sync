package com.m99.customwatchapp.call;

import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Space;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.m99.customwatchapp.R;
import com.m99.customwatchapp.ui.WatchUi;

import java.util.Locale;

/**
 * On-watch call-like screen for calls placed on the paired phone (phone SIM).
 * This is not real watch telephony (the call is not on the watch SIM), but it gives
 * a familiar call UI with clear state and big end/answer actions.
 */
public class CallUiActivity extends AppCompatActivity {
    public static final String EXTRA_TITLE = "title";
    public static final String EXTRA_NUMBER = "number";
    public static final String EXTRA_STATE = "state";
    public static final String EXTRA_RAW_CMD = "raw_cmd";

    private TextView stateView;
    private TextView titleView;
    private TextView numberView;
    private TextView timerView;
    private LinearLayout actionsRow;
    private Button answerButton;
    private Button endButton;

    private final Handler timerHandler = new Handler(Looper.getMainLooper());
    private long timerBaseElapsed = 0L;
    private boolean timerRunning = false;
    private String currentState = "";
    private String currentCmd = "";

    // Call audio routing is best-effort: the actual call is on the PHONE SIM and
    // real routing is controlled by the phone. "Watch" only works if the watch is
    // connected as a BT HFP handsfree device to the phone (not guaranteed).
    private static final String[] AUDIO_LABELS = {"Telefono", "Vivavoce", "Bluetooth", "Watch (BT)"};
    private static final String[] AUDIO_SOURCES = {"phone", "speaker", "bluetooth", "watch"};
    private int audioSourceIndex = -1; // selected index for next manual request; UI label comes from reported real state
    private Button audioButton;
    private Button muteButton;
    private static volatile CallUiActivity currentInstance;
    private static volatile String reportedAudioSource = "unknown";
    private static volatile boolean reportedMuted = false;
    private static volatile String reportedAudioReason = "";

    private final Runnable timerTick = new Runnable() {
        @Override
        public void run() {
            if (!timerRunning) return;
            long elapsedSec = Math.max(0L, (SystemClock.elapsedRealtime() - timerBaseElapsed) / 1000L);
            long mm = elapsedSec / 60L;
            long ss = elapsedSec % 60L;
            if (timerView != null) {
                timerView.setText(String.format(Locale.US, "%02d:%02d", mm, ss));
                timerView.setVisibility(View.VISIBLE);
            }
            timerHandler.postDelayed(this, 1000L);
        }
    };

    public static void show(Context context, String title, String number, String state) {
        show(context, title, number, state, null);
    }

    public static void show(Context context, String title, String number, String state, String rawCmd) {
        Intent i = new Intent(context, CallUiActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        i.putExtra(EXTRA_TITLE, title);
        i.putExtra(EXTRA_NUMBER, number);
        i.putExtra(EXTRA_STATE, state);
        if (rawCmd != null) i.putExtra(EXTRA_RAW_CMD, rawCmd);
        context.startActivity(i);
    }

    public static void dismiss(Context context) {
        Intent i = new Intent(context, CallUiActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        i.putExtra("dismiss", true);
        context.startActivity(i);
    }

    public static void updateAudioState(Context context, String source, boolean muted, String reason) {
        reportedAudioSource = source == null ? "unknown" : source.trim().toLowerCase(Locale.US);
        reportedMuted = muted;
        reportedAudioReason = reason == null ? "" : reason;
        CallUiActivity inst = currentInstance;
        if (inst != null) {
            inst.runOnUiThread(inst::renderAudioState);
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        int padH = WatchUi.dp(this, 14);
        int padV = WatchUi.dp(this, 16);
        root.setPadding(padH, padV, padH, WatchUi.dp(this, 10));
        root.setBackgroundColor(ContextCompat.getColor(this, R.color.gbw_background));

        TextView header = new TextView(this);
        header.setText("TELEFONO");
        header.setAllCaps(true);
        header.setLetterSpacing(0.12f);
        header.setGravity(Gravity.CENTER_HORIZONTAL);
        header.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_secondary));
        header.setTextSize(11);
        root.addView(header);

        stateView = new TextView(this);
        stateView.setTextColor(ContextCompat.getColor(this, R.color.gbw_accent));
        stateView.setTextSize(13);
        stateView.setGravity(Gravity.CENTER_HORIZONTAL);
        stateView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        stateView.setPadding(0, WatchUi.dp(this, 6), 0, 0);
        root.addView(stateView);

        titleView = new TextView(this);
        titleView.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_primary));
        titleView.setTextSize(24);
        titleView.setGravity(Gravity.CENTER_HORIZONTAL);
        titleView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        titleView.setPadding(0, WatchUi.dp(this, 14), 0, 0);
        titleView.setMaxLines(2);
        root.addView(titleView);

        numberView = new TextView(this);
        numberView.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_secondary));
        numberView.setTextSize(14);
        numberView.setGravity(Gravity.CENTER_HORIZONTAL);
        numberView.setPadding(0, WatchUi.dp(this, 4), 0, 0);
        numberView.setMaxLines(1);
        root.addView(numberView);

        timerView = new TextView(this);
        timerView.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_secondary));
        timerView.setTextSize(16);
        timerView.setGravity(Gravity.CENTER_HORIZONTAL);
        timerView.setTypeface(Typeface.MONOSPACE);
        timerView.setPadding(0, WatchUi.dp(this, 8), 0, 0);
        timerView.setText("00:00");
        timerView.setVisibility(View.INVISIBLE);
        root.addView(timerView);

        Space spacer = new Space(this);
        LinearLayout.LayoutParams spacerLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        spacer.setLayoutParams(spacerLp);
        root.addView(spacer);

        actionsRow = new LinearLayout(this);
        actionsRow.setOrientation(LinearLayout.HORIZONTAL);
        actionsRow.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = WatchUi.dp(this, 10);
        rowLp.bottomMargin = WatchUi.dp(this, 8);
        actionsRow.setLayoutParams(rowLp);

        answerButton = makeRoundActionButton("Rispondi", R.color.gbw_accent, R.color.gbw_button_text_on_accent);
        answerButton.setOnClickListener(v -> sendCallCommand("accept"));

        endButton = makeRoundActionButton("Termina", R.color.gbw_danger, R.color.gbw_button_text_on_accent);
        endButton.setOnClickListener(v -> {
            sendCallCommand("end");
            finish();
        });

        actionsRow.addView(endButton);
        root.addView(actionsRow);

        LinearLayout audioRow = new LinearLayout(this);
        audioRow.setOrientation(LinearLayout.HORIZONTAL);
        audioRow.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams audioRowLp = WatchUi.fullWidthLp(this, 2);
        audioRowLp.topMargin = WatchUi.dp(this, 2);
        root.addView(audioRow, audioRowLp);

        audioButton = WatchUi.smallButton(this, audioLabel());
        audioButton.setTextSize(11);
        audioButton.setMinHeight(WatchUi.dp(this, 42));
        audioButton.setMinimumHeight(WatchUi.dp(this, 42));
        audioButton.setAllCaps(false);
        audioButton.setOnClickListener(v -> cycleAudioSource());
        LinearLayout.LayoutParams audioLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        audioLp.setMarginEnd(WatchUi.dp(this, 4));
        audioRow.addView(audioButton, audioLp);

        muteButton = WatchUi.smallButton(this, muteLabel());
        muteButton.setTextSize(11);
        muteButton.setMinHeight(WatchUi.dp(this, 42));
        muteButton.setMinimumHeight(WatchUi.dp(this, 42));
        muteButton.setAllCaps(false);
        muteButton.setOnClickListener(v -> toggleMute());
        LinearLayout.LayoutParams muteLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        muteLp.setMarginStart(WatchUi.dp(this, 4));
        audioRow.addView(muteButton, muteLp);

        TextView hint = new TextView(this);
        hint.setText("Audio/muto: best-effort dal telefono (reale solo se supportato).");
        hint.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_secondary));
        hint.setTextSize(9);
        hint.setGravity(Gravity.CENTER_HORIZONTAL);
        hint.setPadding(0, WatchUi.dp(this, 2), 0, WatchUi.dp(this, 2));
        root.addView(hint);

        // Fossify/system dialer shortcut disabled (was causing/confusing HFP flow; remote call uses this UI).

        Button close = WatchUi.smallButton(this, "Nascondi");
        close.setTextSize(12);
        close.setMinHeight(WatchUi.dp(this, 40));
        close.setMinimumHeight(WatchUi.dp(this, 40));
        close.setOnClickListener(v -> finish());
        LinearLayout.LayoutParams closeLp = WatchUi.fullWidthLp(this, 2);
        root.addView(close, closeLp);

        setContentView(root);
        applyIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        applyIntent(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        currentInstance = this;
        syncTimerState();
        renderAudioState();
        requestAudioStateFromPhone();
    }

    @Override
    protected void onPause() {
        super.onPause();
        stopTimer();
        if (currentInstance == this) currentInstance = null;
    }

    @Override
    protected void onDestroy() {
        stopTimer();
        if (currentInstance == this) currentInstance = null;
        super.onDestroy();
    }

    private void openPhoneDialer() {
        try {
            android.content.pm.PackageManager pm = getPackageManager();
            Intent dial = new Intent(Intent.ACTION_DIAL);
            android.content.pm.ResolveInfo chosen = null;
            for (android.content.pm.ResolveInfo r : pm.queryIntentActivities(dial, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)) {
                if (r.activityInfo == null) continue;
                String pkg = r.activityInfo.packageName;
                if ("org.fossify.phone".equals(pkg)) { chosen = r; break; }
                if (chosen == null && !getPackageName().equals(pkg)) chosen = r;
            }
            if (chosen != null) {
                dial.setClassName(chosen.activityInfo.packageName, chosen.activityInfo.name);
            } else {
                dial = pm.getLaunchIntentForPackage("org.fossify.phone");
            }
            if (dial == null) {
                android.widget.Toast.makeText(this, "Nessuna app Telefono trovata", android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
            dial.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(dial);
        } catch (Exception e) {
            android.widget.Toast.makeText(this, "Impossibile aprire Telefono", android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    private void applyIntent(Intent intent) {
        if (intent == null) return;
        if (intent.getBooleanExtra("dismiss", false)) {
            finish();
            return;
        }
        String title = intent.getStringExtra(EXTRA_TITLE);
        String number = intent.getStringExtra(EXTRA_NUMBER);
        String state = intent.getStringExtra(EXTRA_STATE);
        String rawCmd = intent.getStringExtra(EXTRA_RAW_CMD);

        currentState = state == null ? "" : state;
        currentCmd = rawCmd == null ? "" : rawCmd.trim().toLowerCase(Locale.US);

        if (titleView != null) titleView.setText(title == null || title.trim().isEmpty() ? "Chiamata" : title.trim());
        if (numberView != null) {
            String n = number == null ? "" : number.trim();
            numberView.setText(n);
            numberView.setVisibility(n.isEmpty() ? View.GONE : View.VISIBLE);
        }
        if (stateView != null) stateView.setText(currentState.isEmpty() ? "Chiamata" : currentState);

        configureActionsForState();
        syncTimerState();
        renderAudioState();
        requestAudioStateFromPhone();
    }

    private void configureActionsForState() {
        boolean incoming = isIncoming();
        boolean active = isActive();

        // Rebuild actions row for clarity.
        actionsRow.removeAllViews();

        if (incoming) {
            // Incoming: keep answer, but use "Termina" (end) so it works both to reject ringing and to hang up if auto-answered by HFP.
            Button decline = makeRoundActionButton("Termina", R.color.gbw_danger, R.color.gbw_button_text_on_accent);
            decline.setOnClickListener(v -> {
                sendCallCommand("end");
                finish();
            });
            Button answer = makeRoundActionButton("Rispondi", R.color.gbw_accent, R.color.gbw_button_text_on_accent);
            answer.setOnClickListener(v -> sendCallCommand("accept"));

            LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(WatchUi.dp(this, 92), WatchUi.dp(this, 92));
            lp1.setMarginEnd(WatchUi.dp(this, 14));
            LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(WatchUi.dp(this, 92), WatchUi.dp(this, 92));
            actionsRow.addView(decline, lp1);
            actionsRow.addView(answer, lp2);
        } else {
            // Single big end button
            Button end = makeRoundActionButton(active ? "Termina" : "Termina", R.color.gbw_danger, R.color.gbw_button_text_on_accent);
            end.setOnClickListener(v -> {
                sendCallCommand("end");
                finish();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(WatchUi.dp(this, 104), WatchUi.dp(this, 104));
            actionsRow.addView(end, lp);
        }
    }

    private boolean isIncoming() {
        if ("incoming".equals(currentCmd)) return true;
        String s = currentState.toLowerCase(Locale.ROOT);
        return s.contains("arrivo");
    }

    private boolean isActive() {
        if ("start".equals(currentCmd) || "accept".equals(currentCmd)) return true;
        String s = currentState.toLowerCase(Locale.ROOT);
        return s.contains("corso");
    }

    private boolean shouldShowTimer() {
        // Show timer for outgoing/active calls; not for ringing incoming.
        if (isIncoming()) return false;
        if ("outgoing".equals(currentCmd) || "start".equals(currentCmd) || "accept".equals(currentCmd)) return true;
        String s = currentState.toLowerCase(Locale.ROOT);
        return s.contains("uscita") || s.contains("composiz") || s.contains("corso");
    }

    private void syncTimerState() {
        if (shouldShowTimer()) {
            startTimerIfNeeded();
        } else {
            stopTimer();
            if (timerView != null) {
                timerView.setText(isIncoming() ? "" : "00:00");
                timerView.setVisibility(isIncoming() ? View.INVISIBLE : View.INVISIBLE);
            }
        }
    }

    private void startTimerIfNeeded() {
        if (timerRunning) return;
        // Keep counting from when this screen was first shown for this visible call.
        if (timerBaseElapsed == 0L) timerBaseElapsed = SystemClock.elapsedRealtime();
        timerRunning = true;
        timerHandler.removeCallbacks(timerTick);
        timerHandler.post(timerTick);
    }

    private void stopTimer() {
        timerRunning = false;
        timerHandler.removeCallbacks(timerTick);
    }

    private void sendCallCommand(String action) {
        try {
            com.m99.customwatchapp.sync.WatchForegroundService svc =
                    com.m99.customwatchapp.sync.WatchForegroundService.getInstance();
            if (svc != null) {
                svc.sendBangleCallCommand(action);
            }
        } catch (Exception ignored) {
        }
    }

    private String audioLabel() {
        String src = reportedAudioSource == null ? "unknown" : reportedAudioSource;
        switch (src) {
            case "phone":
            case "earpiece":
                return "Audio: Tel";
            case "speaker":
                return "Audio: Vivav.";
            case "bluetooth":
            case "bt":
            case "watch":
                return "Audio: BT";
            default:
                return "Audio: ?";
        }
    }

    private String muteLabel() {
        return reportedMuted ? "Muto: ON" : "Muto: OFF";
    }

    private void renderAudioState() {
        if (audioButton != null) audioButton.setText(audioLabel());
        if (muteButton != null) muteButton.setText(muteLabel());
    }

    private void requestAudioStateFromPhone() {
        try {
            com.m99.customwatchapp.sync.WatchForegroundService svc =
                    com.m99.customwatchapp.sync.WatchForegroundService.getInstance();
            if (svc != null) svc.requestBangleCallAudioState();
        } catch (Exception ignored) { }
    }

    private void cycleAudioSource() {
        // Only change/send on explicit user tap. No automatic route selection on call start.
        // Cycle target request; displayed label is updated only from real reported phone state.
        audioSourceIndex = (audioSourceIndex + 1) % AUDIO_SOURCES.length;
        String source = AUDIO_SOURCES[audioSourceIndex];
        String label = AUDIO_LABELS[audioSourceIndex];

        boolean sent = false;
        try {
            com.m99.customwatchapp.sync.WatchForegroundService svc =
                    com.m99.customwatchapp.sync.WatchForegroundService.getInstance();
            if (svc != null) {
                sent = svc.sendBangleCallAudio(source);
            }
        } catch (Exception ignored) {
        }

        if (!sent) {
            Toast.makeText(this, "Servizio non pronto", Toast.LENGTH_SHORT).show();
        }
        // Ask for actual state after request; GB will also push audiostate.
        requestAudioStateFromPhone();
        renderAudioState();
    }

    private void toggleMute() {
        boolean target = !reportedMuted;
        boolean sent = false;
        try {
            com.m99.customwatchapp.sync.WatchForegroundService svc =
                    com.m99.customwatchapp.sync.WatchForegroundService.getInstance();
            if (svc != null) {
                sent = svc.sendBangleCallMute(target, false);
            }
        } catch (Exception ignored) { }
        if (!sent) {
            Toast.makeText(this, "Servizio non pronto", Toast.LENGTH_SHORT).show();
        }
        requestAudioStateFromPhone();
    }

    private Button makeRoundActionButton(String label, int bgColorRes, int textColorRes) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(label);
        b.setTextSize(13);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setTextColor(ContextCompat.getColor(this, textColorRes));
        b.setGravity(Gravity.CENTER);
        b.setMinWidth(0);
        b.setMinHeight(0);
        b.setMinimumWidth(0);
        b.setMinimumHeight(0);
        b.setPadding(WatchUi.dp(this, 6), WatchUi.dp(this, 6), WatchUi.dp(this, 6), WatchUi.dp(this, 6));
        b.setStateListAnimator(null);

        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(ContextCompat.getColor(this, bgColorRes));
        b.setBackground(bg);
        return b;
    }
}
