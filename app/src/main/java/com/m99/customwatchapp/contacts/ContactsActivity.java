package com.m99.customwatchapp.contacts;

import android.Manifest;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.provider.ContactsContract;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.m99.customwatchapp.R;
import com.m99.customwatchapp.debug.LogStore;
import com.m99.customwatchapp.sync.WatchForegroundService;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Read-only contacts view backed by the watch native/system contacts (ContactsContract).
 *
 * <p>Contacts are synced from Gadgetbridge (Bangle.js) directly into the system
 * ContactsProvider (no internal app DB). This screen reads and displays them.</p>
 */
public class ContactsActivity extends AppCompatActivity {
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private LinearLayout content;
    private boolean showingDetail = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildRoot());
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!showingDetail) reload();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        io.shutdownNow();
    }

    @Override
    public void onBackPressed() {
        if (showingDetail) {
            reload();
            return;
        }
        super.onBackPressed();
    }

    private ScrollView buildRoot() {
        content = com.m99.customwatchapp.ui.WatchUi.root(this);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setBackgroundColor(com.m99.customwatchapp.ui.WatchUi.color(this, R.color.gbw_background));
        scroll.addView(content);
        return scroll;
    }

    private void reload() {
        io.execute(() -> {
            List<ContactRow> contacts;
            String error = null;
            try {
                contacts = loadSystemContacts();
            } catch (SecurityException se) {
                LogStore.getInstance().add(LogStore.CAT_GENERAL, "Contacts read permission missing: " + se.getMessage());
                contacts = Collections.emptyList();
                error = "permission";
            } catch (Exception e) {
                LogStore.getInstance().add(LogStore.CAT_GENERAL, "Contacts load failed: " + e.getMessage());
                contacts = Collections.emptyList();
                error = "error";
            }
            final List<ContactRow> finalContacts = contacts;
            final String finalError = error;
            runOnUiThread(() -> renderList(finalContacts, finalError));
        });
    }

    /**
     * Reads contacts from the native/system ContactsProvider (sole source of truth).
     * Returns one row per phone number; contacts without numbers are included once.
     */
    private List<ContactRow> loadSystemContacts() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS)
                != PackageManager.PERMISSION_GRANTED) {
            throw new SecurityException("READ_CONTACTS not granted");
        }

        List<ContactRow> rows = new ArrayList<>();
        // Prefer phone rows so we have a number to show/call/copy.
        Cursor cur = getContentResolver().query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                new String[]{
                        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY,
                        ContactsContract.CommonDataKinds.Phone.NUMBER,
                        ContactsContract.CommonDataKinds.Phone.CONTACT_ID
                },
                null,
                null,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY + " COLLATE NOCASE ASC, "
                        + ContactsContract.CommonDataKinds.Phone.CONTACT_ID + " ASC");
        if (cur != null) {
            try {
                int nameIdx = cur.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY);
                int numIdx = cur.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER);
                int idIdx = cur.getColumnIndex(ContactsContract.CommonDataKinds.Phone.CONTACT_ID);
                while (cur.moveToNext()) {
                    String name = nameIdx >= 0 ? cur.getString(nameIdx) : null;
                    String number = numIdx >= 0 ? cur.getString(numIdx) : null;
                    long contactId = idIdx >= 0 ? cur.getLong(idIdx) : -1L;
                    if (!nonEmpty(name) && !nonEmpty(number)) continue;
                    rows.add(new ContactRow(contactId, name, number));
                }
            } finally {
                cur.close();
            }
        }

        // Also include name-only contacts (no phone number) so they are visible.
        Map<Long, String> namesWithoutNumber = new LinkedHashMap<>();
        Cursor cur2 = getContentResolver().query(
                ContactsContract.Contacts.CONTENT_URI,
                new String[]{
                        ContactsContract.Contacts._ID,
                        ContactsContract.Contacts.DISPLAY_NAME_PRIMARY,
                        ContactsContract.Contacts.HAS_PHONE_NUMBER
                },
                ContactsContract.Contacts.HAS_PHONE_NUMBER + "=0",
                null,
                ContactsContract.Contacts.DISPLAY_NAME_PRIMARY + " COLLATE NOCASE ASC");
        if (cur2 != null) {
            try {
                int idIdx = cur2.getColumnIndex(ContactsContract.Contacts._ID);
                int nameIdx = cur2.getColumnIndex(ContactsContract.Contacts.DISPLAY_NAME_PRIMARY);
                while (cur2.moveToNext()) {
                    long id = idIdx >= 0 ? cur2.getLong(idIdx) : -1L;
                    String name = nameIdx >= 0 ? cur2.getString(nameIdx) : null;
                    if (id >= 0 && nonEmpty(name)) namesWithoutNumber.put(id, name);
                }
            } finally {
                cur2.close();
            }
        }
        for (Map.Entry<Long, String> e : namesWithoutNumber.entrySet()) {
            rows.add(new ContactRow(e.getKey(), e.getValue(), null));
        }

        return rows;
    }

    private void renderList(List<ContactRow> contacts, String error) {
        if (content == null) return;
        showingDetail = false;
        content.removeAllViews();

        content.addView(titleText("Contacts"));
        content.addView(subtitleText("System contacts (synced from Gadgetbridge)."));

        if ("permission".equals(error)) {
            TextView msg = normalText(
                    "READ_CONTACTS permission not granted.\n\n"
                            + "Grant Contacts permission to DroidWatch Sync to show contacts here. "
                            + "Contacts are still saved to the watch system Contacts app.",
                    13,
                    R.color.gbw_text_secondary);
            msg.setPadding(0, dp(8), 0, 0);
            content.addView(msg);

            android.widget.Button openSettings = com.m99.customwatchapp.ui.WatchUi.secondaryButton(this, "Open app settings");
            openSettings.setOnClickListener(v -> {
                try {
                    Intent i = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                    i.setData(Uri.parse("package:" + getPackageName()));
                    startActivity(i);
                } catch (Exception e) {
                    Toast.makeText(this, "Cannot open settings", Toast.LENGTH_SHORT).show();
                }
            });
            content.addView(openSettings);
            return;
        }

        if (contacts == null || contacts.isEmpty()) {
            TextView empty = normalText(
                    "No system contacts found.\n\n"
                            + "Sync contacts from Gadgetbridge (DroidWatch Sync / Bangle.js). "
                            + "Synced contacts are saved to the watch native Contacts app.",
                    13,
                    R.color.gbw_text_secondary);
            empty.setPadding(0, dp(8), 0, 0);
            content.addView(empty);
            return;
        }

        for (ContactRow c : contacts) {
            content.addView(buildRow(c));
        }
    }

    private LinearLayout buildRow(ContactRow c) {
        LinearLayout row = com.m99.customwatchapp.ui.WatchUi.card(this);
        row.setClickable(true);
        row.setForeground(ContextCompat.getDrawable(this, android.R.drawable.list_selector_background));
        row.setOnClickListener(v -> showDetail(c));

        String name = nonEmpty(c.name) ? c.name.trim() : "(unnamed)";
        TextView nameView = normalText(name, 17, R.color.gbw_text_primary);
        nameView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        row.addView(nameView);

        String number = nonEmpty(c.number) ? c.number.trim() : "(no number)";
        TextView numberView = normalText(number, 14, R.color.gbw_text_secondary);
        numberView.setPadding(0, dp(4), 0, 0);
        row.addView(numberView);

        return row;
    }

    private void showDetail(ContactRow c) {
        if (content == null) return;
        showingDetail = true;
        content.removeAllViews();

        TextView back = normalText("< Back", 13, R.color.gbw_accent);
        back.setTypeface(Typeface.DEFAULT_BOLD);
        back.setPadding(0, 0, 0, dp(8));
        back.setClickable(true);
        back.setOnClickListener(v -> reload());
        content.addView(back);

        String name = nonEmpty(c.name) ? c.name.trim() : "(unnamed)";
        String number = nonEmpty(c.number) ? c.number.trim() : "";

        content.addView(titleText(name));

        TextView numberLabel = normalText("Number", 11, R.color.gbw_text_secondary);
        numberLabel.setTypeface(Typeface.DEFAULT_BOLD);
        numberLabel.setPadding(0, dp(10), 0, 0);
        content.addView(numberLabel);

        TextView numberView = normalText(nonEmpty(number) ? number : "(no number)", 20, R.color.gbw_text_primary);
        numberView.setTypeface(Typeface.MONOSPACE);
        numberView.setTextIsSelectable(true);
        numberView.setPadding(0, dp(4), 0, dp(10));
        content.addView(numberView);

        android.widget.Button copyBtn = com.m99.customwatchapp.ui.WatchUi.secondaryButton(this, "Copy number");
        copyBtn.setOnClickListener(v -> {
            if (!nonEmpty(number)) {
                Toast.makeText(this, "No number to copy", Toast.LENGTH_SHORT).show();
                return;
            }
            try {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("contact number", number));
                    Toast.makeText(this, "Number copied", Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, "Clipboard unavailable", Toast.LENGTH_SHORT).show();
                }
            } catch (Exception e) {
                Toast.makeText(this, "Copy failed", Toast.LENGTH_SHORT).show();
            }
        });
        content.addView(copyBtn);

        android.widget.Button dialBtn = com.m99.customwatchapp.ui.WatchUi.primaryButton(this, "Call");
        LinearLayout.LayoutParams dialLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        dialLp.topMargin = dp(8);
        dialBtn.setLayoutParams(dialLp);
        dialBtn.setOnClickListener(v -> {
            if (!nonEmpty(number)) {
                Toast.makeText(this, "No number to call", Toast.LENGTH_SHORT).show();
                return;
            }
            WatchForegroundService svc = WatchForegroundService.getInstance();
            if (svc != null && svc.isBangleBridgeConnected()) {
                // Default = phone (SIM telefono) via Gadgetbridge. Secondary = local watch SIM.
                new android.app.AlertDialog.Builder(this)
                        .setTitle("Chiamare con")
                        .setMessage(number)
                        .setPositiveButton("Telefono (default)", (d, w) -> {
                            WatchForegroundService s2 = WatchForegroundService.getInstance();
                            if (s2 != null && s2.isBangleBridgeConnected()) {
                                boolean ok = s2.sendBangleCallStart(number);
                                if (ok) {
                                    Toast.makeText(this, "Richiesta chiamata al telefono...", Toast.LENGTH_SHORT).show();
                                } else {
                                    Toast.makeText(this, "Errore: richiesta chiamata non inviata", Toast.LENGTH_SHORT).show();
                                }
                            } else {
                                Toast.makeText(this, "GB disconnesso: apro dialer locale", Toast.LENGTH_SHORT).show();
                                openLocalDialer(number);
                            }
                        })
                        .setNeutralButton("SIM watch", (d, w) -> openLocalDialer(number))
                        .setNegativeButton("Annulla", null)
                        .show();
                return;
            }
            // Not connected to Gadgetbridge: use classic system dialer.
            openLocalDialer(number);
        });
        content.addView(dialBtn);
    }

    private void openLocalDialer(String number) {
        try {
            Intent dial = new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(number)));
            dial.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            android.content.pm.PackageManager pm = getPackageManager();
            java.util.List<android.content.pm.ResolveInfo> res = pm.queryIntentActivities(dial, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
            android.content.pm.ResolveInfo chosen = null;
            for (android.content.pm.ResolveInfo r : res) {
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
            Toast.makeText(this, "Impossibile aprire dialer", Toast.LENGTH_SHORT).show();
        }
    }

    // -------------------- UI helpers --------------------

    private static boolean nonEmpty(String s) {
        return s != null && !s.trim().isEmpty();
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density);
    }

    private TextView titleText(String text) {
        TextView tv = normalText(text, 20, R.color.gbw_text_primary);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tv.setPadding(0, 0, 0, dp(2));
        return tv;
    }

    private TextView subtitleText(String text) {
        TextView tv = normalText(text, 13, R.color.gbw_text_secondary);
        tv.setPadding(0, 0, 0, dp(10));
        return tv;
    }

    private TextView normalText(String text, int sp, int colorRes) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(sp);
        tv.setTextColor(ContextCompat.getColor(this, colorRes));
        tv.setLineSpacing(0f, 1.1f);
        return tv;
    }

    private static final class ContactRow {
        final long contactId;
        final String name;
        final String number;

        ContactRow(long contactId, String name, String number) {
            this.contactId = contactId;
            this.name = name;
            this.number = number;
        }
    }
}
