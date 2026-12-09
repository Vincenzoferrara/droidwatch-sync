package com.m99.customwatchapp;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Space;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import android.provider.AlarmClock;
import com.m99.customwatchapp.db.SampleEntity;
import com.m99.customwatchapp.debug.LogStore;
import com.m99.customwatchapp.loyaltycards.LoyaltyCardsActivity;
import com.m99.customwatchapp.music.MusicActivity;
import com.m99.customwatchapp.sync.WatchForegroundService;
import com.m99.customwatchapp.weather.WeatherActivity;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity {
    private static final int REQ_PERMS = 100;
    private static final String PREF_THEME_MODE = "theme_mode"; // system|light|dark

    private TextView statusView;
    private TextView hrValueView;
    private TextView hrMetaView;
    private TextView hrLastView;
    private TextView stepsValueView;
    private TextView stepsMetaView;
    private TextView stepsLastView;
    private TextView bloodValueView;
    private TextView bloodMetaView;
    private TextView bloodLastView;
    private TextView hsHrValueView;
    private TextView hsHrLastView;
    private TextView hrIntervalView;
    private TextView capsView;
    private TextView logView;
    private Button httpToggleBtn;
    private Button bloodSourceBtn;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService dbExec = Executors.newSingleThreadExecutor();
    private volatile String latestHrText = "--";
    private volatile String latestHrMeta = "no data";
    private volatile String latestStepsText = "--";
    private volatile String latestStepsMeta = "no data";
    private volatile String latestBloodText = "--";
    private volatile String latestBloodMeta = "no data";
    private volatile String latestHsHrText = "--";
    private volatile String latestHsHrMeta = "no data";
    private volatile String capsText = "-";

    private final Runnable refreshRunnable = new Runnable() {
        @Override public void run() {
            refreshAsync();
            handler.postDelayed(this, 2000);
        }
    };

    private long lastMediaKeyMs = 0L;
    private String lastMediaKeyCmd = null;

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event != null && event.getAction() == KeyEvent.ACTION_DOWN) {
            if (event.getRepeatCount() > 0) return true;
            String cmd = null;
            switch (event.getKeyCode()) {
                case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                case KeyEvent.KEYCODE_HEADSETHOOK:
                case KeyEvent.KEYCODE_MEDIA_PLAY:
                case KeyEvent.KEYCODE_MEDIA_PAUSE:
                case KeyEvent.KEYCODE_MEDIA_STOP:
                    cmd = "playpause"; break;
                case KeyEvent.KEYCODE_MEDIA_NEXT: cmd = "next"; break;
                case KeyEvent.KEYCODE_MEDIA_PREVIOUS: cmd = "previous"; break;
                case KeyEvent.KEYCODE_VOLUME_UP: cmd = "volumeup"; break;
                case KeyEvent.KEYCODE_VOLUME_DOWN: cmd = "volumedown"; break;
                default: break;
            }
            if (cmd != null) {
                long now = System.currentTimeMillis();
                if (now - lastMediaKeyMs < 350 && cmd.equals(lastMediaKeyCmd)) return true;
                lastMediaKeyMs = now;
                lastMediaKeyCmd = cmd;
                WatchForegroundService svc = WatchForegroundService.getInstance();
                if (svc != null) {
                    svc.sendMusicCmdToPhone(cmd, null);
                    LogStore.getInstance().add(LogStore.CAT_GENERAL, "MainActivity media key -> " + cmd + " keyCode=" + event.getKeyCode());
                }
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        applySavedThemeMode();
        LogStore.getInstance().init(this);
        setContentView(buildUi());
        requestBasePermissions();
        WatchForegroundService.start(this);
        render();
    }

    @Override protected void onResume() { super.onResume(); handler.post(refreshRunnable); }
    @Override protected void onPause() { super.onPause(); handler.removeCallbacks(refreshRunnable); }
    @Override protected void onDestroy() { super.onDestroy(); dbExec.shutdownNow(); }

    private ScrollView buildUi() {
        int pad = dp(14);
        int padBottom = dp(24);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, padBottom);
        root.setBackgroundColor(ContextCompat.getColor(this, R.color.gbw_background));

        // --- Top buttons ---
        TextView title = boldText("Gadgetbridge Watch", 18);
        root.addView(title);
        statusView = normalText("Starting...", 13);
        root.addView(statusView);
        root.addView(space(dp(8)));

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        httpToggleBtn = new Button(this);
        httpToggleBtn.setTextSize(12);
        httpToggleBtn.setOnClickListener(v -> toggleHttpServer());
        Button clockBtn = new Button(this);
        clockBtn.setTextSize(12);
        clockBtn.setText("Alarm sync");
        clockBtn.setOnClickListener(v -> startActivity(new Intent(MainActivity.this, com.m99.customwatchapp.alarms.AlarmClockChooserActivity.class)));
        Button refreshBtn = new Button(this);
        refreshBtn.setTextSize(12);
        refreshBtn.setText("Refresh");
        refreshBtn.setOnClickListener(v -> {
            Intent refreshIntent = new Intent(MainActivity.this, WatchForegroundService.class);
            refreshIntent.setAction(WatchForegroundService.ACTION_REFRESH);
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(refreshIntent);
                } else {
                    startService(refreshIntent);
                }
            } catch (Exception e) {
                WatchForegroundService svc = WatchForegroundService.getInstance();
                if (svc != null) svc.refreshAll();
            }
            refreshAsync();
        });
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        bp.setMarginEnd(dp(4));
        btnRow.addView(httpToggleBtn, bp);
        LinearLayout.LayoutParams bp2 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        btnRow.addView(refreshBtn, bp2);
        LinearLayout.LayoutParams bp3 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        btnRow.addView(clockBtn, bp3);
        root.addView(btnRow);

        root.addView(sectionTitle("Live metrics (compare with GB)"));
        LinearLayout metrics = card();
        hrMetaView = normalText("Heart rate (HR)", 12);
        hrMetaView.setGravity(Gravity.CENTER_HORIZONTAL);
        hrValueView = boldText("--", 30);
        hrValueView.setGravity(Gravity.CENTER_HORIZONTAL);
        hrLastView = normalText("no data", 11);
        hrLastView.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView hsHrMetaView = normalText("HR (HSystem type 5)", 12);
        hsHrMetaView.setGravity(Gravity.CENTER_HORIZONTAL);
        hsHrValueView = boldText("--", 24);
        hsHrValueView.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView hsHrUnitView = hrMetaView2("bpm (hsystemassist_binder, read-only)");
        hsHrLastView = normalText("no data", 11);
        hsHrLastView.setGravity(Gravity.CENTER_HORIZONTAL);
        stepsMetaView = normalText("Steps", 12);
        stepsMetaView.setGravity(Gravity.CENTER_HORIZONTAL);
        stepsValueView = boldText("--", 30);
        stepsValueView.setGravity(Gravity.CENTER_HORIZONTAL);
        stepsLastView = normalText("no data", 11);
        stepsLastView.setGravity(Gravity.CENTER_HORIZONTAL);
        bloodMetaView = normalText("Blood (hsystem type 6)", 12);
        bloodMetaView.setGravity(Gravity.CENTER_HORIZONTAL);
        bloodValueView = boldText("--", 30);
        bloodValueView.setGravity(Gravity.CENTER_HORIZONTAL);
        bloodLastView = normalText("no data", 11);
        bloodLastView.setGravity(Gravity.CENTER_HORIZONTAL);
        metrics.addView(hrMetaView);
        metrics.addView(hrValueView);
        metrics.addView(hrMetaView2("bpm"));
        metrics.addView(hrLastView);
        metrics.addView(space(dp(6)));
        metrics.addView(hsHrMetaView);
        metrics.addView(hsHrValueView);
        metrics.addView(hsHrUnitView);
        metrics.addView(hsHrLastView);
        metrics.addView(space(dp(8)));
        metrics.addView(stepsMetaView);
        metrics.addView(stepsValueView);
        metrics.addView(hrMetaView2("total steps"));
        metrics.addView(stepsLastView);
        metrics.addView(space(dp(8)));
        metrics.addView(bloodMetaView);
        metrics.addView(bloodValueView);
        metrics.addView(hrMetaView2("raw value, unit unknown"));
        metrics.addView(bloodLastView);
        root.addView(metrics);

        root.addView(sectionTitle("Settings"));
        LinearLayout settings = card();
        settings.addView(normalText("Sensor interval (no steps, 30s-24h)", 13));
        LinearLayout hrRow = new LinearLayout(this);
        hrRow.setOrientation(LinearLayout.HORIZONTAL);
        hrRow.setGravity(Gravity.CENTER_VERTICAL);
        Button minus = smallBtn("-");
        Button plus = smallBtn("+");
        hrIntervalView = boldText("60s", 18);
        hrIntervalView.setGravity(Gravity.CENTER);
        hrIntervalView.setPadding(dp(12), 0, dp(12), 0);
        minus.setOnClickListener(v -> adjustHrInterval(-1));
        plus.setOnClickListener(v -> adjustHrInterval(1));
        hrRow.addView(minus);
        hrRow.addView(hrIntervalView);
        hrRow.addView(plus);
        settings.addView(hrRow);
        settings.addView(normalText("Presets: 30s..24h. Steps excluded.", 11));
        settings.addView(space(dp(8)));
        settings.addView(normalText("Blood/oxygen source", 13));
        bloodSourceBtn = smallBtn("Blood source: --");
        bloodSourceBtn.setOnClickListener(v -> toggleBloodSource());
        settings.addView(bloodSourceBtn);
        settings.addView(normalText("Default: hsystemassist (existing). Raw: best-effort read-only sysfs probe, no fake data.", 11));
        settings.addView(space(dp(8)));
        settings.addView(normalText("Theme", 13));
        Button themeBtn = smallBtn("Theme: " + themeLabel(getSavedThemeMode()));
        themeBtn.setOnClickListener(v -> toggleThemeMode());
        settings.addView(themeBtn);
        settings.addView(space(dp(8)));
        settings.addView(normalText("System", 13));
        Button engBtn = smallBtn("Open Engineering Mode");
        engBtn.setOnClickListener(v -> openEngineeringMode());
        settings.addView(engBtn);
        settings.addView(space(dp(8)));
        settings.addView(normalText("Alarms", 13));
        Button alarmsBtn = smallBtn("Open Alarms");
        alarmsBtn.setOnClickListener(v -> openSystemIntent(new Intent(AlarmClock.ACTION_SHOW_ALARMS), "alarms"));
        settings.addView(alarmsBtn);
        Button alarmModeBtn = smallBtn("Alarm sync mode");
        alarmModeBtn.setOnClickListener(v -> startActivity(new Intent(MainActivity.this, com.m99.customwatchapp.alarms.AlarmClockChooserActivity.class)));
        settings.addView(alarmModeBtn);
        Button alarmResyncBtn = smallBtn("Resync alarms now");
        alarmResyncBtn.setOnClickListener(v -> {
            WatchForegroundService svc = WatchForegroundService.getInstance();
            if (svc != null) {
                svc.resyncAlarmsToClock();
                android.widget.Toast.makeText(this, "Resync sveglie avviato (" + (svc.isClockProviderMode() ? "Clock API" : "Intent") + ")", android.widget.Toast.LENGTH_SHORT).show();
            } else {
                android.widget.Toast.makeText(this, "Service non attivo", android.widget.Toast.LENGTH_SHORT).show();
            }
            render();
        });
        settings.addView(alarmResyncBtn);
        root.addView(settings);

        root.addView(sectionTitle("Tools"));
        LinearLayout toolsCard = card();
        LinearLayout toolsRow = new LinearLayout(this);
        toolsRow.setOrientation(LinearLayout.HORIZONTAL);
        Button stopwatchBtn = smallBtn("Stopwatch");
        stopwatchBtn.setOnClickListener(v -> openClockAppFallback("stopwatch"));
        Button timerBtn = smallBtn("Timer");
        timerBtn.setOnClickListener(v -> openSystemIntent(new Intent(AlarmClock.ACTION_SHOW_TIMERS), "timer"));
        Button clockToolBtn = smallBtn("Clock");
        clockToolBtn.setOnClickListener(v -> openClockAppFallback("world clock"));
        LinearLayout.LayoutParams toolLp1 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        toolLp1.setMarginEnd(dp(4));
        LinearLayout.LayoutParams toolLp2 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        toolLp2.setMarginEnd(dp(4));
        LinearLayout.LayoutParams toolLp3 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        toolsRow.addView(stopwatchBtn, toolLp1);
        toolsRow.addView(timerBtn, toolLp2);
        toolsRow.addView(clockToolBtn, toolLp3);
        toolsCard.addView(toolsRow);

        LinearLayout toolsRow2 = new LinearLayout(this);
        toolsRow2.setOrientation(LinearLayout.HORIZONTAL);
        toolsRow2.setPadding(0, dp(6), 0, 0);
        Button weatherBtn = smallBtn("Weather");
        weatherBtn.setOnClickListener(v -> startActivity(new Intent(MainActivity.this, WeatherActivity.class)));
        Button musicBtn = smallBtn("Music");
        musicBtn.setOnClickListener(v -> startActivity(new Intent(MainActivity.this, MusicActivity.class)));
        LinearLayout.LayoutParams toolLp4 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        toolLp4.setMarginEnd(dp(4));
        LinearLayout.LayoutParams toolLp5 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        toolsRow2.addView(weatherBtn, toolLp4);
        toolsRow2.addView(musicBtn, toolLp5);
        toolsCard.addView(toolsRow2);

        LinearLayout toolsRow3 = new LinearLayout(this);
        toolsRow3.setOrientation(LinearLayout.HORIZONTAL);
        toolsRow3.setPadding(0, dp(6), 0, 0);
        Button remindersBtn = smallBtn("Reminders");
        remindersBtn.setOnClickListener(v -> openInstalledApp(new String[]{"com.srsm.calendar","com.android.calendar"}, "reminders"));
        Button calendarBtn = smallBtn("Calendar");
        calendarBtn.setOnClickListener(v -> openCalendarApp());
        LinearLayout.LayoutParams toolLp6 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        toolLp6.setMarginEnd(dp(4));
        LinearLayout.LayoutParams toolLp7 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        toolsRow3.addView(remindersBtn, toolLp6);
        toolsRow3.addView(calendarBtn, toolLp7);
        toolsCard.addView(toolsRow3);

        LinearLayout toolsRow4 = new LinearLayout(this);
        toolsRow4.setOrientation(LinearLayout.HORIZONTAL);
        toolsRow4.setPadding(0, dp(6), 0, 0);
        Button loyaltyBtn = smallBtn("Loyalty cards");
        loyaltyBtn.setOnClickListener(v -> startActivity(new Intent(MainActivity.this, LoyaltyCardsActivity.class)));
        Button cannedBtn = smallBtn("Canned msgs");
        cannedBtn.setOnClickListener(v -> startActivity(new Intent(MainActivity.this, com.m99.customwatchapp.notifications.CannedMessagesActivity.class)));
        LinearLayout.LayoutParams toolLp8 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        toolLp8.setMarginEnd(dp(4));
        LinearLayout.LayoutParams toolLp9 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        toolsRow4.addView(loyaltyBtn, toolLp8);
        toolsRow4.addView(cannedBtn, toolLp9);
        toolsCard.addView(toolsRow4);
        root.addView(toolsCard);

        root.addView(sectionTitle("Sensors / capabilities"));
        LinearLayout capsCard = card();
        capsView = normalText("-", 12);
        capsCard.addView(capsView);
        Button probeBtn = smallBtn("Probe steps");
        probeBtn.setOnClickListener(v -> runStepsProbe());
        capsCard.addView(probeBtn);
        Button probeSourcesBtn = smallBtn("Probe step sources");
        probeSourcesBtn.setOnClickListener(v -> runStepSourcesProbe());
        capsCard.addView(probeSourcesBtn);
        root.addView(capsCard);

        root.addView(sectionTitle("Log"));
        LinearLayout logCard = card();
        logCard.addView(normalText("Log categories:", 12));
        logCard.addView(buildLogCategoryCheckboxes());
        Button clear = smallBtn("Clear log");
        clear.setOnClickListener(v -> { LogStore.getInstance().clear(); render(); });
        logCard.addView(clear);
        logView = normalText("", 11);
        logCard.addView(logView);
        root.addView(logCard);

        TextView versionView = normalText(
                "v" + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")",
                11);
        versionView.setGravity(Gravity.CENTER_HORIZONTAL);
        versionView.setPadding(0, dp(4), 0, dp(8));
        root.addView(versionView);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setBackgroundColor(ContextCompat.getColor(this, R.color.gbw_background));
        scroll.addView(root);
        return scroll;
    }

    private TextView hrMetaView2(String text) {
        TextView t = normalText(text, 11);
        t.setGravity(Gravity.CENTER_HORIZONTAL);
        return t;
    }

    private void applySavedThemeMode() {
        String mode = getSavedThemeMode();
        int nightMode;
        if ("light".equals(mode)) nightMode = AppCompatDelegate.MODE_NIGHT_NO;
        else if ("dark".equals(mode)) nightMode = AppCompatDelegate.MODE_NIGHT_YES;
        else nightMode = AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
        if (AppCompatDelegate.getDefaultNightMode() != nightMode) {
            AppCompatDelegate.setDefaultNightMode(nightMode);
        }
    }

    private String getSavedThemeMode() {
        return getSharedPreferences(WatchForegroundService.PREFS, MODE_PRIVATE)
                .getString(PREF_THEME_MODE, "system");
    }

    private String themeLabel(String mode) {
        if ("light".equals(mode)) return "Light";
        if ("dark".equals(mode)) return "Dark";
        return "System";
    }

    private void toggleThemeMode() {
        String cur = getSavedThemeMode();
        String next;
        if ("system".equals(cur)) next = "dark";
        else if ("dark".equals(cur)) next = "light";
        else next = "system";
        getSharedPreferences(WatchForegroundService.PREFS, MODE_PRIVATE).edit().putString(PREF_THEME_MODE, next).apply();
        LogStore.getInstance().add(LogStore.CAT_GENERAL, "Theme mode set: " + next);
        applySavedThemeMode();
        recreate();
    }

    private void openEngineeringMode() {
        try {
            Intent intent = new Intent(Intent.ACTION_MAIN);
            intent.setComponent(new android.content.ComponentName(
                    "com.sprd.engineermode",
                    "com.sprd.engineermode.EngineerModeActivity"));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
            LogStore.getInstance().add(LogStore.CAT_GENERAL, "Opened Engineering Mode (com.sprd.engineermode/.EngineerModeActivity)");
        } catch (Exception e) {
            LogStore.getInstance().add(LogStore.CAT_GENERAL, "Open Engineering Mode failed: " + e.getMessage());
            android.widget.Toast.makeText(this, "Engineering Mode not available: " + e.getMessage(), android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    private static final int[] SENSOR_INTERVAL_PRESETS_SEC = new int[]{30, 60, 300, 900, 3600, 21600, 86400};

    private void adjustHrInterval(int delta) {
        WatchForegroundService svc = WatchForegroundService.getInstance();
        int cur = svc != null ? svc.getHrIntervalSec() : WatchForegroundService.DEFAULT_HR_INTERVAL_SEC;
        int next = nextIntervalPreset(cur, delta);
        if (svc != null) {
            svc.setHrIntervalSec(next);
            svc.setBloodIntervalSec(next);
        } else {
            getSharedPreferences(WatchForegroundService.PREFS, MODE_PRIVATE).edit()
                    .putInt(WatchForegroundService.PREF_HR_INTERVAL_SEC, next)
                    .putInt(WatchForegroundService.PREF_BLOOD_INTERVAL_SEC, next)
                    .apply();
        }
        render();
    }

    private static int nextIntervalPreset(int current, int delta) {
        int idx = 0;
        int bestDist = Integer.MAX_VALUE;
        for (int i = 0; i < SENSOR_INTERVAL_PRESETS_SEC.length; i++) {
            int d = Math.abs(SENSOR_INTERVAL_PRESETS_SEC[i] - current);
            if (d < bestDist) { bestDist = d; idx = i; }
        }
        int nextIdx = idx + (delta >= 0 ? 1 : -1);
        if (nextIdx < 0) nextIdx = 0;
        if (nextIdx >= SENSOR_INTERVAL_PRESETS_SEC.length) nextIdx = SENSOR_INTERVAL_PRESETS_SEC.length - 1;
        return SENSOR_INTERVAL_PRESETS_SEC[nextIdx];
    }

    private static String formatIntervalSec(int sec) {
        if (sec % 86400 == 0) return (sec / 86400) + "d";
        if (sec % 3600 == 0) return (sec / 3600) + "h";
        if (sec % 60 == 0) return (sec / 60) + "m";
        return sec + "s";
    }

    private void toggleBloodSource() {
        WatchForegroundService svc = WatchForegroundService.getInstance();
        String cur;
        if (svc != null) {
            cur = svc.getBloodSource();
        } else {
            cur = getSharedPreferences(WatchForegroundService.PREFS, MODE_PRIVATE)
                    .getString(WatchForegroundService.PREF_BLOOD_SOURCE, WatchForegroundService.BLOOD_SOURCE_HSYSTEMASSIST);
        }
        String next = WatchForegroundService.BLOOD_SOURCE_HSYSTEMASSIST.equals(cur)
                ? WatchForegroundService.BLOOD_SOURCE_RAW
                : WatchForegroundService.BLOOD_SOURCE_HSYSTEMASSIST;
        if (svc != null) {
            svc.setBloodSource(next);
        } else {
            getSharedPreferences(WatchForegroundService.PREFS, MODE_PRIVATE).edit()
                    .putString(WatchForegroundService.PREF_BLOOD_SOURCE, next).apply();
            LogStore.getInstance().add(LogStore.CAT_SENSOR, "Blood source pref set (service not running): " + next);
        }
        render();
    }

    private String bloodSourceLabel(String source) {
        return WatchForegroundService.BLOOD_SOURCE_RAW.equalsIgnoreCase(source)
                ? "Raw sysfs (best-effort)"
                : "HSystemAssist (default)";
    }

    private void toggleHttpServer() {
        WatchForegroundService svc = WatchForegroundService.getInstance();
        if (svc == null) { WatchForegroundService.start(this); render(); return; }
        if (svc.isHttpServerRunning()) svc.stopHttpServer(); else svc.startHttpServer();
        render();
    }

    private LinearLayout buildLogCategoryCheckboxes() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        String[][] cats = new String[][]{
                {LogStore.CAT_STEPS, "Steps"},
                {LogStore.CAT_HEART_RATE, "Heart rate"},
                {LogStore.CAT_BATTERY, "Battery"},
                {LogStore.CAT_ACTIVITY, "Activity"},
                {LogStore.CAT_SLEEP, "Sleep"},
                {LogStore.CAT_BLE, "BLE/Sync"},
                {LogStore.CAT_NOTIFICATION, "Notifications"},
                {LogStore.CAT_LIGHT, "Light"},
                {LogStore.CAT_PROXIMITY, "Proximity"},
                {LogStore.CAT_ROTARY, "Rotary"},
                {LogStore.CAT_SENSOR, "Sensor(debug)"},
                {LogStore.CAT_ALARM, "Alarm"},
                {LogStore.CAT_GENERAL, "General"}
        };
        for (String[] c : cats) {
            final String cat = c[0];
            CheckBox cb = new CheckBox(this);
            cb.setText(c[1]);
            cb.setTextSize(12);
            cb.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_secondary));
            cb.setChecked(LogStore.getInstance().isEnabled(cat));
            cb.setOnCheckedChangeListener((buttonView, isChecked) -> {
                LogStore.getInstance().setEnabled(MainActivity.this, cat, isChecked);
            });
            box.addView(cb);
        }
        return box;
    }

    private void runStepsProbe() {
        LogStore.getInstance().add(LogStore.CAT_STEPS, "UI: Probe steps requested");
        WatchForegroundService svc = WatchForegroundService.getInstance();
        if (svc != null) {
            svc.probeSteps();
        } else {
            dbExec.execute(() -> {
                try {
                    com.m99.customwatchapp.sensors.RawStepProbe.ProbeResult r =
                            com.m99.customwatchapp.sensors.RawStepProbe.probe(getApplicationContext());
                    LogStore.getInstance().add(LogStore.CAT_STEPS, "RawStepProbe: " + r.summary);
                } catch (Exception e) {
                    LogStore.getInstance().add(LogStore.CAT_STEPS, "RawStepProbe failed: " + e.getMessage());
                }
            });
        }
    }

    private void runStepSourcesProbe() {
        LogStore.getInstance().add(LogStore.CAT_STEPS, "UI: Probe step sources requested");
        WatchForegroundService svc = WatchForegroundService.getInstance();
        if (svc != null) {
            svc.probeStepSources();
        } else {
            dbExec.execute(() -> {
                try {
                    com.m99.customwatchapp.sensors.VendorStepSourceProbe.ProbeResult r =
                            com.m99.customwatchapp.sensors.VendorStepSourceProbe.probe(getApplicationContext());
                    LogStore.getInstance().add(LogStore.CAT_STEPS, "VendorStepSourceProbe: " + r.summary);
                } catch (Exception e) {
                    LogStore.getInstance().add(LogStore.CAT_STEPS, "VendorStepSourceProbe failed: " + e.getMessage());
                }
            });
        }
    }

    private void refreshAsync() {
        dbExec.execute(() -> {
            WatchForegroundService svc = WatchForegroundService.getInstance();
            String hr = "--", hrMeta = "no data";
            String steps = "--", stepsMeta = "no data";
            String blood = "--", bloodMeta = "no data";
            String hsHr = "--", hsHrMeta = "no data";
            String caps = "-";
            try {
                if (svc != null && svc.getDatabase() != null) {
                    SampleEntity hrS = svc.getDatabase().watchDao().getLatestSample("heart_rate");
                    if (hrS != null && hrS.valueNum != null) {
                        hr = String.format(Locale.US, "%.0f", hrS.valueNum);
                        hrMeta = "last: " + age(hrS.ts) + " ago";
                    }
                    SampleEntity stS = svc.getDatabase().watchDao().getLatestSample("steps");
                    if (stS != null && stS.valueNum != null) {
                        steps = String.format(Locale.US, "%.0f", stS.valueNum);
                        stepsMeta = "last: " + age(stS.ts) + " ago";
                    }
                    SampleEntity blS = svc.getDatabase().watchDao().getLatestSample("blood");
                    if (blS != null && blS.valueNum != null) {
                        double bv = blS.valueNum;
                        if (Math.abs(bv - Math.rint(bv)) < 0.0001d) {
                            blood = String.format(Locale.US, "%.0f", bv);
                        } else {
                            blood = String.format(Locale.US, "%.2f", bv);
                        }
                        bloodMeta = "last: " + age(blS.ts) + " ago";
                    }
                    SampleEntity hsHrS = svc.getDatabase().watchDao().getLatestSample("hsystem_heart_rate");
                    if (hsHrS != null && hsHrS.valueNum != null) {
                        hsHr = String.format(Locale.US, "%.0f", hsHrS.valueNum);
                        hsHrMeta = "last: " + age(hsHrS.ts) + " ago";
                    }
                }
                if (svc != null && svc.getCapabilities() != null) {
                    StringBuilder sb = new StringBuilder();
                    for (com.m99.customwatchapp.sensors.SensorCapability c : svc.getCapabilities()) {
                        sb.append(c.supported ? "● " : "○ ").append(c.sensor);
                        if (c.supported) sb.append(" (").append(c.source).append(")");
                        sb.append("\n");
                    }
                    caps = sb.length() == 0 ? "-" : sb.toString().trim();
                }
            } catch (Exception ignored) { }
            latestHrText = hr; latestHrMeta = hrMeta;
            latestStepsText = steps; latestStepsMeta = stepsMeta;
            latestBloodText = blood; latestBloodMeta = bloodMeta;
            latestHsHrText = hsHr; latestHsHrMeta = hsHrMeta;
            capsText = caps;
            handler.post(this::render);
        });
    }

    private String age(long ts) {
        long d = Math.max(0, System.currentTimeMillis() - ts) / 1000;
        if (d < 60) return d + "s";
        if (d < 3600) return (d / 60) + "m";
        return (d / 3600) + "h";
    }

    private void render() {
        WatchForegroundService svc = WatchForegroundService.getInstance();
        boolean httpRunning = svc != null && svc.isHttpServerRunning();
        int hrSec = svc != null ? svc.getHrIntervalSec() : getSharedPreferences(WatchForegroundService.PREFS, MODE_PRIVATE).getInt(WatchForegroundService.PREF_HR_INTERVAL_SEC, WatchForegroundService.DEFAULT_HR_INTERVAL_SEC);
        String bloodSource = svc != null ? svc.getBloodSource()
                : getSharedPreferences(WatchForegroundService.PREFS, MODE_PRIVATE)
                .getString(WatchForegroundService.PREF_BLOOD_SOURCE, WatchForegroundService.BLOOD_SOURCE_HSYSTEMASSIST);

        StringBuilder st = new StringBuilder();
        st.append(svc != null ? "Service: ON" : "Service: OFF");
        st.append(" | BLE: ").append(svc != null && svc.isBleStarted() ? "ON" : "OFF");
        st.append("\nHTTP: ").append(httpRunning ? "ON " + getLocalIpv4() + ":" + svc.getHttpPort() : "OFF");
        if (svc != null) st.append("\nLast: ").append(svc.getLastLog());
        statusView.setText(st.toString());
        httpToggleBtn.setText(httpRunning ? "Stop HTTP" : "Start HTTP");

        hrValueView.setText(latestHrText);
        hrLastView.setText(latestHrMeta);
        if (hsHrValueView != null) hsHrValueView.setText(latestHsHrText);
        if (hsHrLastView != null) hsHrLastView.setText(latestHsHrMeta);
        stepsValueView.setText(latestStepsText);
        stepsLastView.setText(latestStepsMeta);
        bloodValueView.setText(latestBloodText);
        bloodLastView.setText(latestBloodMeta);
        hrIntervalView.setText(formatIntervalSec(hrSec));
        if (bloodSourceBtn != null) {
            bloodSourceBtn.setText("Blood source: " + bloodSourceLabel(bloodSource));
        }
        if (bloodMetaView != null) {
            if (WatchForegroundService.BLOOD_SOURCE_RAW.equalsIgnoreCase(bloodSource)) {
                bloodMetaView.setText("Blood (raw sysfs probe)");
            } else {
                bloodMetaView.setText("Blood (hsystem type 6)");
            }
        }
        capsView.setText(capsText);
        logView.setText(LogStore.getInstance().tail(25));
    }

    // --- UI helpers ---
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
    private TextView sectionTitle(String s) {
        TextView t = boldText(s, 13);
        t.setPadding(0, dp(8), 0, dp(4));
        t.setTextColor(ContextCompat.getColor(this, R.color.gbw_accent));
        return t;
    }
    private TextView boldText(String s, int size) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_primary));
        return t;
    }
    private TextView normalText(String s, int size) {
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

    private void requestBasePermissions() {
        List<String> missing = new java.util.ArrayList<>();
        String[] perms;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            perms = new String[] { Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.BODY_SENSORS };
        } else {
            perms = new String[] { Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.BODY_SENSORS };
        }
        for (String p : perms) if (ContextCompat.checkSelfPermission(this, p) != PackageManager.PERMISSION_GRANTED) missing.add(p);
        if (!missing.isEmpty()) ActivityCompat.requestPermissions(this, missing.toArray(new String[0]), REQ_PERMS);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERMS) { WatchForegroundService.start(this); render(); }
    }

    private String getLocalIpv4() {
        try {
            for (NetworkInterface nif : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nif.isUp() || nif.isLoopback()) continue;
                for (InetAddress addr : Collections.list(nif.getInetAddresses())) {
                    if (!addr.isLoopbackAddress() && addr instanceof Inet4Address) return addr.getHostAddress();
                }
            }
        } catch (Exception ignored) { }
        return "<watch-ip>";
    }

    private void openSystemIntent(Intent intent, String label) {
        try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception e) {
            android.widget.Toast.makeText(this, "No system app for " + label, android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    /** No standard Android intent exists for stopwatch/world clock; launch installed clock app without local UI fallback. */
    private void openClockAppFallback(String label) {
        Intent[] candidates = new Intent[] {
                new Intent(AlarmClock.ACTION_SHOW_ALARMS),
                getPackageManager().getLaunchIntentForPackage("com.android.deskclock"),
                getPackageManager().getLaunchIntentForPackage("com.android.timerclock")
        };
        for (Intent i : candidates) {
            if (i == null) continue;
            try {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
                return;
            } catch (Exception ignored) { }
        }
        android.widget.Toast.makeText(this, "No system clock app for " + label, android.widget.Toast.LENGTH_SHORT).show();
    }

    private void openCalendarApp() {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setData(android.net.Uri.parse("content://com.android.calendar/time/" + System.currentTimeMillis()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            return;
        } catch (Exception ignored) { }
        openInstalledApp(new String[]{"com.srsm.calendar", "com.android.calendar"}, "calendar");
    }

    private void openInstalledApp(String[] packages, String label) {
        for (String pkg : packages) {
            try {
                Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
                if (i == null) continue;
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
                return;
            } catch (Exception ignored) { }
        }
        android.widget.Toast.makeText(this, "No system app for " + label, android.widget.Toast.LENGTH_SHORT).show();
    }
}
