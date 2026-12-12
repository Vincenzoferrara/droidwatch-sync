package com.m99.customwatchapp.contacts;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.m99.customwatchapp.R;
import com.m99.customwatchapp.sync.WatchForegroundService;
import com.m99.customwatchapp.ui.WatchUi;

import java.util.List;

/**
 * Intercepts dial/call intents from system Contacts/Phone UI.
 *
 * If Gadgetbridge bridge is connected, asks the user where to place the call:
 * - Phone (SIM telefono, DEFAULT) -> forwards request to paired phone via Gadgetbridge.
 * - SIM watch (secondary) -> classic local dialer on the watch (Fossify/system).
 *
 * If NOT connected to Gadgetbridge, falls back to classic local dialer directly.
 */
public class DialRedirectActivity extends Activity {
    private String number;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        number = extractNumber(getIntent());
        if (number != null) number = number.trim();
        if (number == null || number.isEmpty()) {
            Toast.makeText(this, "Nessun numero da chiamare", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        WatchForegroundService svc = WatchForegroundService.getInstance();
        boolean gbConnected = svc != null && svc.isBangleBridgeConnected();
        if (!gbConnected) {
            // Not connected to Gadgetbridge: use classic system dialer immediately.
            openLocalDialer(number);
            finish();
            return;
        }

        // Connected: let user choose (default = phone via GB).
        setContentView(buildChooserUi(number));
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // A new dial intent replaces the current choice.
        String n = extractNumber(intent);
        if (n != null) n = n.trim();
        if (n == null || n.isEmpty()) return;
        number = n;
        WatchForegroundService svc = WatchForegroundService.getInstance();
        boolean gbConnected = svc != null && svc.isBangleBridgeConnected();
        if (!gbConnected) {
            openLocalDialer(number);
            finish();
            return;
        }
        setContentView(buildChooserUi(number));
    }

    private ScrollView buildChooserUi(String num) {
        LinearLayout root = WatchUi.root(this);

        TextView title = WatchUi.title(this, "Chiamata");
        root.addView(title);

        TextView sub = WatchUi.body(this, "Scegli dove chiamare:\n" + num, 14);
        sub.setPadding(0, WatchUi.dp(this, 4), 0, WatchUi.dp(this, 10));
        root.addView(sub);

        android.widget.Button phoneBtn = WatchUi.primaryButton(this, "Telefono (default)");
        phoneBtn.setOnClickListener(v -> {
            WatchForegroundService svc = WatchForegroundService.getInstance();
            if (svc != null && svc.isBangleBridgeConnected()) {
                boolean ok = svc.sendBangleCallStart(num);
                if (ok) {
                    Toast.makeText(this, "Chiamata sul telefono: " + num, Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, "Errore: richiesta non inviata", Toast.LENGTH_SHORT).show();
                }
            } else {
                Toast.makeText(this, "GB disconnesso: uso dialer locale", Toast.LENGTH_SHORT).show();
                openLocalDialer(num);
            }
            finish();
        });
        root.addView(phoneBtn);

        TextView hint = WatchUi.body(this, "Usa la SIM del telefono collegato (via Gadgetbridge).", 11);
        hint.setTextColor(WatchUi.color(this, R.color.gbw_text_secondary));
        hint.setPadding(0, WatchUi.dp(this, 2), 0, WatchUi.dp(this, 10));
        root.addView(hint);

        android.widget.Button watchSimBtn = WatchUi.secondaryButton(this, "SIM watch (secondaria)");
        watchSimBtn.setOnClickListener(v -> {
            openLocalDialer(num);
            finish();
        });
        root.addView(watchSimBtn);

        TextView hint2 = WatchUi.body(this, "Usa dialer/Fossify sul watch (SIM watch).", 11);
        hint2.setTextColor(WatchUi.color(this, R.color.gbw_text_secondary));
        hint2.setPadding(0, WatchUi.dp(this, 2), 0, WatchUi.dp(this, 10));
        root.addView(hint2);

        android.widget.Button cancel = WatchUi.smallButton(this, "Annulla");
        cancel.setOnClickListener(v -> finish());
        root.addView(cancel);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setBackgroundColor(WatchUi.color(this, R.color.gbw_background));
        scroll.addView(root);
        return scroll;
    }

    private void openLocalDialer(String num) {
        try {
            Intent dial = new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(num)));
            dial.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            PackageManager pm = getPackageManager();
            List<ResolveInfo> res = pm.queryIntentActivities(dial, PackageManager.MATCH_DEFAULT_ONLY);
            // Prefer Fossify, else any non-self dialer.
            ResolveInfo chosen = null;
            for (ResolveInfo r : res) {
                if (r.activityInfo == null) continue;
                String pkg = r.activityInfo.packageName;
                if (getPackageName().equals(pkg)) continue;
                if ("org.fossify.phone".equals(pkg)) { chosen = r; break; }
                if (chosen == null) chosen = r;
            }
            if (chosen != null) {
                dial.setClassName(chosen.activityInfo.packageName, chosen.activityInfo.name);
            }
            startActivity(dial);
        } catch (Exception e) {
            Toast.makeText(this, "Impossibile aprire dialer di sistema", Toast.LENGTH_SHORT).show();
        }
    }

    private static String extractNumber(Intent intent) {
        if (intent == null) return null;
        Uri data = intent.getData();
        if (data != null) {
            String scheme = data.getScheme();
            if ("tel".equalsIgnoreCase(scheme) || "voicemail".equalsIgnoreCase(scheme)) {
                String ssp = data.getSchemeSpecificPart();
                if (ssp != null) return Uri.decode(ssp);
            }
        }
        String extra = intent.getStringExtra(Intent.EXTRA_PHONE_NUMBER);
        if (extra != null && !extra.trim().isEmpty()) return extra;
        return null;
    }
}
