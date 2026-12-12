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
import com.m99.customwatchapp.contacts.ContactsActivity;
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
    private TextView spo2ValueView;
    private TextView spo2LastView;
    private TextView bpValueView;
    private TextView bpLastView;
    private TextView hsHrValueView;
    private TextView hsHrLastView;
    private TextView hrIntervalView;
    private TextView capsView;
    private TextView logView;
    private Button httpToggleBtn;
    private LinearLayout homeContainer;
    private LinearLayout logsContainer;
    private Button tabHomeBtn;
    private Button tabLogsBtn;


    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService dbExec = Executors.newSingleThreadExecutor();
    private volatile String latestHrText = "--";
    private volatile String latestHrMeta = "no data";
    private volatile String latestStepsText = "--";
    private volatile String latestStepsMeta = "no data";
    private volatile String latestSpo2Text = "--";
    private volatile String latestSpo2Meta = "no data";
    private volatile String latestBpText = "--";
    private volatile String latestBpMeta = "no data";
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
        LinearLayout root = com.m99.customwatchapp.ui.WatchUi.root(this);

        // --- Status / header ---
        TextView title = com.m99.customwatchapp.ui.WatchUi.title(this, "Gadgetbridge Watch");
        title.setTextColor(com.m99.customwatchapp.ui.WatchUi.color(this, R.color.gbw_text_primary));
        root.addView(title);
        statusView = com.m99.customwatchapp.ui.WatchUi.body(this, "Starting...", 13);
        statusView.setPadding(0, dp(4), 0, 0);
        root.addView(statusView);

        // --- Tabs ---
        LinearLayout tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabRow.setPadding(0, dp(10), 0, dp(6));
        tabHomeBtn = com.m99.customwatchapp.ui.WatchUi.primaryButton(this, "Home");
        tabHomeBtn.setTextSize(14);
        tabHomeBtn.setOnClickListener(v -> showTab(false));
        tabLogsBtn = com.m99.customwatchapp.ui.WatchUi.secondaryButton(this, "Log");
        tabLogsBtn.setTextSize(14);
        tabLogsBtn.setOnClickListener(v -> showTab(true));
        LinearLayout.LayoutParams tLp1 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tLp1.setMarginEnd(dp(8));
        tabRow.addView(tabHomeBtn, tLp1);
        tabRow.addView(tabLogsBtn, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(tabRow);

        homeContainer = new LinearLayout(this);
        homeContainer.setOrientation(LinearLayout.VERTICAL);
        logsContainer = new LinearLayout(this);
        logsContainer.setOrientation(LinearLayout.VERTICAL);
        root.addView(homeContainer);
        root.addView(logsContainer);

        // --- Home tab ---
        LinearLayout homeTop = new LinearLayout(this);
        homeTop.setOrientation(LinearLayout.HORIZONTAL);
        homeTop.setPadding(0, dp(4), 0, 0);
        Button refreshBtn = com.m99.customwatchapp.ui.WatchUi.secondaryButton(this, "Refresh");
        refreshBtn.setTextSize(14);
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
        homeTop.addView(refreshBtn, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        homeContainer.addView(homeTop);

        // --- Live metrics ---
        homeContainer.addView(sectionTitle("Live metrics"));
        LinearLayout metricsCard = card();
        // Heart rate (primary)
        hrMetaView = metricLabel("HEART RATE");
        hrValueView = metricValueBig("--");
        hrLastView = metricMeta("no data");
        metricsCard.addView(hrMetaView);
        metricsCard.addView(hrValueView);
        metricsCard.addView(metricMeta("bpm"));
        metricsCard.addView(hrLastView);
        com.m99.customwatchapp.ui.WatchUi.addDivider(this, metricsCard);
        // Steps (primary)
        stepsMetaView = metricLabel("STEPS");
        stepsValueView = metricValueBig("--");
        stepsLastView = metricMeta("no data");
        metricsCard.addView(stepsMetaView);
        metricsCard.addView(stepsValueView);
        metricsCard.addView(metricMeta("total today"));
        metricsCard.addView(stepsLastView);
        com.m99.customwatchapp.ui.WatchUi.addDivider(this, metricsCard);
        // Secondary metrics row-like blocks
        TextView hsHrMetaView = metricLabel("HR (HSYSTEM)");
        hsHrValueView = metricValueSmall("--");
        hsHrLastView = metricMeta("no data");
        metricsCard.addView(hsHrMetaView);
        metricsCard.addView(hsHrValueView);
        metricsCard.addView(metricMeta("bpm · read-only"));
        metricsCard.addView(hsHrLastView);
        com.m99.customwatchapp.ui.WatchUi.addDivider(this, metricsCard);
        TextView spo2Title = metricLabel("SpO2 / OSSIGENO");
        spo2ValueView = metricValueSmall("--");
        spo2LastView = metricMeta("no data");
        metricsCard.addView(spo2Title);
        metricsCard.addView(spo2ValueView);
        metricsCard.addView(metricMeta("% (quando disponibile)"));
        metricsCard.addView(spo2LastView);
        com.m99.customwatchapp.ui.WatchUi.addDivider(this, metricsCard);
        TextView bpTitle = metricLabel("PRESSIONE SANGUIGNA");
        bpValueView = metricValueSmall("--");
        bpLastView = metricMeta("no data");
        metricsCard.addView(bpTitle);
        metricsCard.addView(bpValueView);
        metricsCard.addView(metricMeta("mmHg · non disponibile"));
        metricsCard.addView(bpLastView);
        homeContainer.addView(metricsCard);

        // --- Quick actions ---
        homeContainer.addView(sectionTitle("Quick actions"));
        LinearLayout actions = card();
        Button alarmModeBtn = com.m99.customwatchapp.ui.WatchUi.secondaryButton(this, "Alarm sync");
        alarmModeBtn.setOnClickListener(v -> startActivity(new Intent(MainActivity.this, com.m99.customwatchapp.alarms.AlarmClockChooserActivity.class)));
        actions.addView(alarmModeBtn, fullWidthBtnLp(0));

        Button alarmsBtn = com.m99.customwatchapp.ui.WatchUi.secondaryButton(this, "Open alarms");
        alarmsBtn.setOnClickListener(v -> openSystemIntent(new Intent(AlarmClock.ACTION_SHOW_ALARMS), "alarms"));
        actions.addView(alarmsBtn, fullWidthBtnLp(8));

        Button alarmResyncBtn = com.m99.customwatchapp.ui.WatchUi.secondaryButton(this, "Resync alarms now");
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
        actions.addView(alarmResyncBtn, fullWidthBtnLp(8));
        homeContainer.addView(actions);

        // --- Tools ---
        homeContainer.addView(sectionTitle("Tools"));
        LinearLayout toolsCard = card();
        Button weatherBtn = toolBtn("Weather");
        weatherBtn.setOnClickListener(v -> startActivity(new Intent(MainActivity.this, WeatherActivity.class)));
        toolsCard.addView(weatherBtn, fullWidthBtnLp(0));
        Button musicBtn = toolBtn("Music");
        musicBtn.setOnClickListener(v -> startActivity(new Intent(MainActivity.this, MusicActivity.class)));
        toolsCard.addView(musicBtn, fullWidthBtnLp(8));
        Button loyaltyBtn = toolBtn("Loyalty cards");
        loyaltyBtn.setOnClickListener(v -> startActivity(new Intent(MainActivity.this, LoyaltyCardsActivity.class)));
        toolsCard.addView(loyaltyBtn, fullWidthBtnLp(8));
        Button contactsBtn = toolBtn("Contacts");
        contactsBtn.setOnClickListener(v -> startActivity(new Intent(MainActivity.this, ContactsActivity.class)));
        toolsCard.addView(contactsBtn, fullWidthBtnLp(8));
        Button cannedBtn = toolBtn("Canned messages");
        cannedBtn.setOnClickListener(v -> startActivity(new Intent(MainActivity.this, com.m99.customwatchapp.notifications.CannedMessagesActivity.class)));
        toolsCard.addView(cannedBtn, fullWidthBtnLp(8));
        Button remindersBtn = toolBtn("Reminders");
        remindersBtn.setOnClickListener(v -> openInstalledApp(new String[]{"com.srsm.calendar","com.android.calendar"}, "reminders"));
        toolsCard.addView(remindersBtn, fullWidthBtnLp(8));
        Button calendarBtn = toolBtn("Calendar");
        calendarBtn.setOnClickListener(v -> openCalendarApp());
        toolsCard.addView(calendarBtn, fullWidthBtnLp(8));
        homeContainer.addView(toolsCard);

        // --- Settings ---
        homeContainer.addView(sectionTitle("Settings"));
        LinearLayout settings = card();
        settings.addView(metricLabelLeft("Sensor interval"));
        settings.addView(com.m99.customwatchapp.ui.WatchUi.body(this, "No steps. Range 30s–24h.", 12));
        LinearLayout hrRow = new LinearLayout(this);
        hrRow.setOrientation(LinearLayout.HORIZONTAL);
        hrRow.setGravity(Gravity.CENTER_VERTICAL);
        hrRow.setPadding(0, dp(8), 0, 0);
        Button minus = com.m99.customwatchapp.ui.WatchUi.secondaryButton(this, "−");
        minus.setTextSize(20);
        Button plus = com.m99.customwatchapp.ui.WatchUi.secondaryButton(this, "+");
        plus.setTextSize(20);
        hrIntervalView = com.m99.customwatchapp.ui.WatchUi.metricValueSmall(this, "60s");
        hrIntervalView.setGravity(Gravity.CENTER);
        hrIntervalView.setTextSize(22);
        minus.setOnClickListener(v -> adjustHrInterval(-1));
        plus.setOnClickListener(v -> adjustHrInterval(1));
        LinearLayout.LayoutParams pm = new LinearLayout.LayoutParams(dp(56), dp(48));
        hrRow.addView(minus, pm);
        LinearLayout.LayoutParams ivLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        hrRow.addView(hrIntervalView, ivLp);
        hrRow.addView(plus, new LinearLayout.LayoutParams(dp(56), dp(48)));
        settings.addView(hrRow);
        settings.addView(com.m99.customwatchapp.ui.WatchUi.space(this, 10));
        settings.addView(metricLabelLeft("Theme"));
        Button themeBtn = com.m99.customwatchapp.ui.WatchUi.secondaryButton(this, "Theme: " + themeLabel(getSavedThemeMode()));
        themeBtn.setOnClickListener(v -> toggleThemeMode());
        settings.addView(themeBtn, fullWidthBtnLp(6));
        settings.addView(com.m99.customwatchapp.ui.WatchUi.space(this, 10));
        settings.addView(metricLabelLeft("System"));
        Button engBtn = com.m99.customwatchapp.ui.WatchUi.secondaryButton(this, "Open Engineering Mode");
        engBtn.setOnClickListener(v -> openEngineeringMode());
        settings.addView(engBtn, fullWidthBtnLp(6));
        homeContainer.addView(settings);

        // --- Sensors / capabilities ---
        homeContainer.addView(sectionTitle("Sensors / capabilities"));
        LinearLayout capsCard = card();
        capsView = com.m99.customwatchapp.ui.WatchUi.body(this, "-", 13);
        capsView.setLineSpacing(dp(2), 1f);
        capsCard.addView(capsView);
        Button probeBtn = com.m99.customwatchapp.ui.WatchUi.secondaryButton(this, "Probe steps");
        probeBtn.setOnClickListener(v -> runStepsProbe());
        capsCard.addView(probeBtn, fullWidthBtnLp(10));
        Button probeSourcesBtn = com.m99.customwatchapp.ui.WatchUi.secondaryButton(this, "Probe step sources");
        probeSourcesBtn.setOnClickListener(v -> runStepSourcesProbe());
        capsCard.addView(probeSourcesBtn, fullWidthBtnLp(8));
        homeContainer.addView(capsCard);

        // --- Logs tab ---
        logsContainer.addView(sectionTitle("HTTP server"));
        LinearLayout httpCard = card();
        httpCard.addView(com.m99.customwatchapp.ui.WatchUi.body(this, "Server locale per debug/log (usato anche dall'IA).", 12));
        httpToggleBtn = com.m99.customwatchapp.ui.WatchUi.primaryButton(this, "Start HTTP");
        httpToggleBtn.setTextSize(14);
        httpToggleBtn.setOnClickListener(v -> toggleHttpServer());
        httpCard.addView(httpToggleBtn, fullWidthBtnLp(8));
        logsContainer.addView(httpCard);

        logsContainer.addView(sectionTitle("Diagnostics / log"));
        LinearLayout logCard = card();
        logCard.addView(metricLabelLeft("Log categories"));
        logCard.addView(com.m99.customwatchapp.ui.WatchUi.body(this, "Enable only what you need on watch.", 12));
        logCard.addView(buildLogCategoryCheckboxes());
        Button clear = com.m99.customwatchapp.ui.WatchUi.secondaryButton(this, "Clear log");
        clear.setOnClickListener(v -> { LogStore.getInstance().clear(); render(); });
        logCard.addView(clear, fullWidthBtnLp(8));
        logView = com.m99.customwatchapp.ui.WatchUi.body(this, "", 12);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setPadding(0, dp(10), 0, 0);
        logCard.addView(logView);
        logsContainer.addView(logCard);

        TextView versionView = com.m99.customwatchapp.ui.WatchUi.body(this,
                "v" + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")", 12);
        versionView.setGravity(Gravity.CENTER_HORIZONTAL);
        versionView.setPadding(0, dp(8), 0, dp(10));
        root.addView(versionView);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setBackgroundColor(com.m99.customwatchapp.ui.WatchUi.color(this, R.color.gbw_background));
        scroll.addView(root);
        showTab(false);
        return scroll;
    }

    private TextView hrMetaView2(String text) {
        return metricMeta(text);
    }

    private TextView metricLabel(String text) {
        TextView t = com.m99.customwatchapp.ui.WatchUi.metricLabel(this, text);
        t.setTextColor(com.m99.customwatchapp.ui.WatchUi.color(this, R.color.gbw_text_secondary));
        return t;
    }

    private TextView metricLabelLeft(String text) {
        TextView t = com.m99.customwatchapp.ui.WatchUi.label(this, text);
        t.setTextSize(14);
        t.setTextColor(com.m99.customwatchapp.ui.WatchUi.color(this, R.color.gbw_text_primary));
        return t;
    }

    private TextView metricValueBig(String text) {
        TextView t = com.m99.customwatchapp.ui.WatchUi.metricValue(this, text);
        t.setTextSize(34);
        return t;
    }

    private TextView metricValueSmall(String text) {
        return com.m99.customwatchapp.ui.WatchUi.metricValueSmall(this, text);
    }

    private TextView metricMeta(String text) {
        return com.m99.customwatchapp.ui.WatchUi.metricMeta(this, text);
    }

    private Button toolBtn(String text) {
        Button b = com.m99.customwatchapp.ui.WatchUi.secondaryButton(this, text);
        b.setGravity(Gravity.CENTER);
        return b;
    }

    private LinearLayout.LayoutParams fullWidthBtnLp(int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topDp);
        return lp;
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

    private void showTab(boolean logs) {
        if (homeContainer != null) homeContainer.setVisibility(logs ? android.view.View.GONE : android.view.View.VISIBLE);
        if (logsContainer != null) logsContainer.setVisibility(logs ? android.view.View.VISIBLE : android.view.View.GONE);
        if (tabHomeBtn != null) {
            tabHomeBtn.setBackgroundResource(logs ? R.drawable.gbw_btn_secondary : R.drawable.gbw_btn_primary);
            tabHomeBtn.setTextColor(ContextCompat.getColor(this, logs ? R.color.gbw_text_primary : R.color.gbw_background));
        }
        if (tabLogsBtn != null) {
            tabLogsBtn.setBackgroundResource(logs ? R.drawable.gbw_btn_primary : R.drawable.gbw_btn_secondary);
            tabLogsBtn.setTextColor(ContextCompat.getColor(this, logs ? R.color.gbw_background : R.color.gbw_text_primary));
        }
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
            cb.setTextSize(14);
            cb.setMinHeight(dp(48));
            cb.setPadding(dp(6), dp(8), dp(6), dp(8));
            cb.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_primary));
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
            String spo2 = "--", spo2Meta = "no data";
            String bp = "--", bpMeta = "no data";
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
                    // SpO2: prefer explicit spo2 sensor, fallback to legacy/raw "blood" only if source indicates spo2
                    SampleEntity spS = svc.getDatabase().watchDao().getLatestSample("spo2");
                    SampleEntity legacy = (spS == null) ? svc.getDatabase().watchDao().getLatestSample("blood") : null;
                    SampleEntity chosen = spS != null ? spS : legacy;
                    if (chosen != null && chosen.valueNum != null) {
                        double bv = chosen.valueNum;
                        spo2 = String.format(Locale.US, "%.0f%%", bv);
                        spo2Meta = "last: " + age(chosen.ts) + " ago";
                        if (chosen.source != null && !chosen.source.isEmpty()) spo2Meta += " · " + chosen.source;
                    } else {
                        spo2Meta = "non disponibile";
                    }
                    // Blood pressure: separate sensor (not available on this watch currently)
                    SampleEntity bpS = svc.getDatabase().watchDao().getLatestSample("blood_pressure");
                    if (bpS != null && bpS.valueNum != null) {
                        bp = String.format(Locale.US, "%.0f mmHg", bpS.valueNum);
                        bpMeta = "last: " + age(bpS.ts) + " ago";
                        if (bpS.source != null && !bpS.source.isEmpty()) bpMeta += " · " + bpS.source;
                    } else {
                        bpMeta = "non disponibile";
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
            latestSpo2Text = spo2; latestSpo2Meta = spo2Meta;
            latestBpText = bp; latestBpMeta = bpMeta;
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
        spo2ValueView.setText(latestSpo2Text);
        spo2LastView.setText(latestSpo2Meta);
        bpValueView.setText(latestBpText);
        bpLastView.setText(latestBpMeta);
        hrIntervalView.setText(formatIntervalSec(hrSec));
        capsView.setText(capsText);
        logView.setText(LogStore.getInstance().tail(25));
    }
    // --- UI helpers (Night Instrument / watch-safe) ---
    private LinearLayout card() { return com.m99.customwatchapp.ui.WatchUi.card(this); }
    private TextView sectionTitle(String s) { return com.m99.customwatchapp.ui.WatchUi.sectionTitle(this, s); }
    private TextView boldText(String s, int size) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(Math.max(14, size));
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_primary));
        return t;
    }
    private TextView normalText(String s, int size) { return com.m99.customwatchapp.ui.WatchUi.body(this, s, Math.max(12, size)); }
    private Button smallBtn(String s) { return com.m99.customwatchapp.ui.WatchUi.smallButton(this, s); }
    private Space space(int h) { return com.m99.customwatchapp.ui.WatchUi.space(this, Math.max(4, (int)(h / Math.max(1f, getResources().getDisplayMetrics().density)))); }
    private int dp(int v) { return com.m99.customwatchapp.ui.WatchUi.dp(this, v); }

    private void requestBasePermissions() {
        List<String> missing = new java.util.ArrayList<>();
        List<String> perms = new java.util.ArrayList<>();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            perms.add(Manifest.permission.BLUETOOTH_CONNECT);
            perms.add(Manifest.permission.BLUETOOTH_ADVERTISE);
        }
        perms.add(Manifest.permission.ACCESS_FINE_LOCATION);
        perms.add(Manifest.permission.BODY_SENSORS);
        perms.add(Manifest.permission.READ_CONTACTS);
        perms.add(Manifest.permission.WRITE_CONTACTS);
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
