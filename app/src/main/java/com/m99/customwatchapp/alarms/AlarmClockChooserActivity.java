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
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);

        WatchForegroundService svc = WatchForegroundService.getInstance();
        String mode = svc != null ? svc.getAlarmSyncMode() : getSharedPreferences(WatchForegroundService.PREFS, MODE_PRIVATE)
                .getString(WatchForegroundService.PREF_ALARM_SYNC_MODE, WatchForegroundService.ALARM_SYNC_MODE_INTENT);

        TextView title = new TextView(this);
        title.setText("Modalità sync sveglie");
        title.setTextSize(18);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("Scegli come applicare le sveglie ricevute da Gadgetbridge/Bangle.js.\n"
                + "Clock ContentProvider API = come GB (consigliato con BlackyHawky Clock).\n"
                + "Intent AlarmClock = compatibilità, ma delete/update non affidabili.");
        sub.setPadding(0, dp(6), 0, dp(10));
        root.addView(sub);

        TextView modeView = new TextView(this);
        modeView.setText("Modalità attuale: " + modeLabel(mode));
        modeView.setPadding(0, 0, 0, dp(10));
        root.addView(modeView);

        Button providerBtn = new Button(this);
        providerBtn.setAllCaps(false);
        providerBtn.setText("Usa Clock ContentProvider API (BlackyHawky Clock)");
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

        TextView providerHint = new TextView(this);
        providerHint.setText("Richiede app Clock compatibile con provider (com.best.deskclock(.debug/.nightly)). Nessun intent AlarmClock inviato in questa modalità.");
        providerHint.setPadding(0, dp(4), 0, dp(14));
        root.addView(providerHint);

        TextView intentTitle = new TextView(this);
        intentTitle.setText("Modalità Intent AlarmClock (legacy)");
        intentTitle.setTextSize(15);
        root.addView(intentTitle);

        TextView intentHint = new TextView(this);
        intentHint.setText("Seleziona l'app orologio target per gli intent SET_ALARM (usata solo in modalità intent).");
        intentHint.setPadding(0, dp(4), 0, dp(8));
        root.addView(intentHint);

        Intent q = new Intent(AlarmClock.ACTION_SET_ALARM);
        List<ResolveInfo> list = getPackageManager().queryIntentActivities(q, 0);
        if (list == null || list.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("Nessuna app orologio trovata per intent AlarmClock.");
            root.addView(empty);
        } else {
            for (ResolveInfo ri : list) {
                if (ri == null || ri.activityInfo == null) continue;
                final ComponentName cn = new ComponentName(ri.activityInfo.packageName, ri.activityInfo.name);
                CharSequence label = ri.loadLabel(getPackageManager());
                Button b = new Button(this);
                b.setText((label != null ? label : cn.getPackageName()) + "\n" + cn.flattenToShortString());
                b.setAllCaps(false);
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

        Button auto = new Button(this);
        auto.setText("Intent mode: Auto (preferisci Clock debug)");
        auto.setAllCaps(false);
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
