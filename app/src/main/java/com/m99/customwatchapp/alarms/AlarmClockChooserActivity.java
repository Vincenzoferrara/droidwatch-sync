package com.m99.customwatchapp.alarms;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.os.Bundle;
import android.provider.AlarmClock;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.m99.customwatchapp.sync.WatchForegroundService;

import java.util.List;

/**
 * Alarm sync backend chooser.
 * - Clock ContentProvider API (BlackyHawky Clock): supports real upsert/delete via provider.
 * - System AlarmClock intent: legacy fallback (no reliable delete/update by id).
 */
public class AlarmClockChooserActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setBackgroundColor(com.m99.customwatchapp.ui.WatchUi.color(this, com.m99.customwatchapp.R.color.gbw_background));
        LinearLayout root = com.m99.customwatchapp.ui.WatchUi.root(this);

        WatchForegroundService svc = WatchForegroundService.getInstance();
        String mode = svc != null ? svc.getAlarmSyncMode() : getSharedPreferences(WatchForegroundService.PREFS, MODE_PRIVATE)
                .getString(WatchForegroundService.PREF_ALARM_SYNC_MODE, WatchForegroundService.ALARM_SYNC_MODE_INTENT);

        root.addView(com.m99.customwatchapp.ui.WatchUi.title(this, "Alarm sync mode"));

        TextView sub = com.m99.customwatchapp.ui.WatchUi.body(this,
                "Scegli come applicare le sveglie ricevute da Gadgetbridge/Bangle.js.\n"
                + "Clock ContentProvider API = come GB (consigliato con BlackyHawky Clock).\n"
                + "Intent AlarmClock = compatibilità, ma delete/update non affidabili.", 13);
        sub.setPadding(0, dp(6), 0, dp(10));
        root.addView(sub);

        TextView modeView = com.m99.customwatchapp.ui.WatchUi.label(this, "Modalità attuale: " + modeLabel(mode));
        modeView.setTextColor(com.m99.customwatchapp.ui.WatchUi.color(this, com.m99.customwatchapp.R.color.gbw_accent));
        modeView.setPadding(0, 0, 0, dp(10));
        root.addView(modeView);

        Button providerBtn = com.m99.customwatchapp.ui.WatchUi.primaryButton(this, "Usa Clock ContentProvider API");
        providerBtn.setAllCaps(false);
        LinearLayout.LayoutParams full = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        full.topMargin = dp(4);
        providerBtn.setLayoutParams(full);
        providerBtn.setOnClickListener(v -> {
            if (svc != null) {
                svc.setAlarmSyncMode(WatchForegroundService.ALARM_SYNC_MODE_CLOCK_PROVIDER);
                svc.resyncAlarmsToClock();
            } else {
                getSharedPreferences(WatchForegroundService.PREFS, MODE_PRIVATE)
                        .edit().putString(WatchForegroundService.PREF_ALARM_SYNC_MODE, WatchForegroundService.ALARM_SYNC_MODE_CLOCK_PROVIDER).apply();
            }
            finish();
        });
        root.addView(providerBtn);

        TextView providerHint = com.m99.customwatchapp.ui.WatchUi.body(this, "Richiede app Clock compatibile con provider (com.best.deskclock). Nessun intent AlarmClock inviato in questa modalità.", 12);
        providerHint.setPadding(0, dp(6), 0, dp(14));
        root.addView(providerHint);

        root.addView(com.m99.customwatchapp.ui.WatchUi.sectionTitle(this, "Intent AlarmClock (legacy)"));

        TextView intentHint = com.m99.customwatchapp.ui.WatchUi.body(this, "Seleziona l'app orologio target per gli intent SET_ALARM (usata solo in modalità intent).", 12);
        intentHint.setPadding(0, dp(2), 0, dp(8));
        root.addView(intentHint);

        Intent q = new Intent(AlarmClock.ACTION_SET_ALARM);
        List<ResolveInfo> list = getPackageManager().queryIntentActivities(q, 0);
        if (list == null || list.isEmpty()) {
            TextView empty = com.m99.customwatchapp.ui.WatchUi.body(this, "Nessuna app orologio trovata per intent AlarmClock.", 14);
            root.addView(empty);
        } else {
            for (ResolveInfo ri : list) {
                if (ri == null || ri.activityInfo == null) continue;
                final ComponentName cn = new ComponentName(ri.activityInfo.packageName, ri.activityInfo.name);
                CharSequence label = ri.loadLabel(getPackageManager());
                Button b = com.m99.customwatchapp.ui.WatchUi.secondaryButton(this, (label != null ? label : cn.getPackageName()) + "\n" + cn.flattenToShortString());
                b.setAllCaps(false);
                b.setTextSize(13);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                lp.topMargin = dp(8);
                b.setLayoutParams(lp);
                b.setOnClickListener(v -> {
                    if (svc != null) {
                        svc.setPreferredAlarmClockComponent(cn.flattenToString());
                        svc.setAlarmSyncMode(WatchForegroundService.ALARM_SYNC_MODE_INTENT);
                        svc.resyncAlarmsToClock();
                    } else {
                        getSharedPreferences(WatchForegroundService.PREFS, MODE_PRIVATE)
                                .edit()
                                .putString(WatchForegroundService.PREF_ALARM_CLOCK_COMPONENT, cn.flattenToString())
                                .putString(WatchForegroundService.PREF_ALARM_SYNC_MODE, WatchForegroundService.ALARM_SYNC_MODE_INTENT)
                                .apply();
                    }
                    finish();
                });
                root.addView(b);
            }
        }

        Button auto = com.m99.customwatchapp.ui.WatchUi.secondaryButton(this, "Intent mode: Auto (preferisci Clock debug)");
        auto.setAllCaps(false);
        auto.setTextSize(13);
        LinearLayout.LayoutParams full2 = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        full2.topMargin = dp(10);
        auto.setLayoutParams(full2);
        auto.setOnClickListener(v -> {
            if (svc != null) {
                svc.setPreferredAlarmClockComponent("auto");
                svc.setAlarmSyncMode(WatchForegroundService.ALARM_SYNC_MODE_INTENT);
                svc.resyncAlarmsToClock();
            } else {
                getSharedPreferences(WatchForegroundService.PREFS, MODE_PRIVATE)
                        .edit()
                        .putString(WatchForegroundService.PREF_ALARM_CLOCK_COMPONENT, "auto")
                        .putString(WatchForegroundService.PREF_ALARM_SYNC_MODE, WatchForegroundService.ALARM_SYNC_MODE_INTENT)
                        .apply();
            }
            finish();
        });
        root.addView(auto);

        scroll.addView(root);
        setContentView(scroll);
    }

    private String modeLabel(String mode) {
        if (WatchForegroundService.ALARM_SYNC_MODE_CLOCK_PROVIDER.equals(mode)) {
            return "Clock ContentProvider API";
        }
        return "Intent AlarmClock";
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }
}
