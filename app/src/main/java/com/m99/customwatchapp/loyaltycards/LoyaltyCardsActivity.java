package com.m99.customwatchapp.loyaltycards;

import android.graphics.Typeface;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.m99.customwatchapp.R;
import com.m99.customwatchapp.db.LoyaltyCardEntity;
import com.m99.customwatchapp.db.WatchDatabase;
import com.m99.customwatchapp.debug.LogStore;

import java.text.DateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Read-only loyalty cards received from Gadgetbridge (Catima / FossWallet via Bangle.js).
 *
 * <p>Shows a list and a detail view. Barcode images are not rendered in this build; the
 * raw barcode value is shown so it can be read/entered manually.</p>
 */
public class LoyaltyCardsActivity extends AppCompatActivity {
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
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(14);
        content.setPadding(pad, pad, pad, dp(24));
        content.setBackgroundColor(ContextCompat.getColor(this, R.color.gbw_background));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(ContextCompat.getColor(this, R.color.gbw_background));
        scroll.addView(content);
        return scroll;
    }

    private void reload() {
        io.execute(() -> {
            List<LoyaltyCardEntity> cards;
            try {
                cards = WatchDatabase.getInstance(getApplicationContext()).watchDao().getAllLoyaltyCards();
            } catch (Exception e) {
                LogStore.getInstance().add(LogStore.CAT_GENERAL, "Loyalty cards load failed: " + e.getMessage());
                cards = Collections.emptyList();
            }
            final List<LoyaltyCardEntity> finalCards = cards;
            runOnUiThread(() -> renderList(finalCards));
        });
    }

    // -------------------- List --------------------

    private void renderList(List<LoyaltyCardEntity> cards) {
        if (content == null) return;
        showingDetail = false;
        content.removeAllViews();

        content.addView(titleText("Loyalty cards"));
        content.addView(subtitleText("Synced from Gadgetbridge (Catima / FossWallet)."));

        if (cards == null || cards.isEmpty()) {
            TextView empty = normalText(
                    "No loyalty cards synced.\n\n"
                            + "In Gadgetbridge open the Bangle.js settings, then Apps > Loyalty cards "
                            + "and sync cards from Catima or FossWallet. Only barcode formats supported "
                            + "by Bangle.js are forwarded.",
                    13,
                    R.color.gbw_text_secondary);
            empty.setPadding(0, dp(8), 0, 0);
            content.addView(empty);
            return;
        }

        for (LoyaltyCardEntity card : cards) {
            content.addView(buildRow(card));
        }
    }

    private LinearLayout buildRow(LoyaltyCardEntity card) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        int p = dp(10);
        row.setPadding(p, p, p, p);
        row.setBackgroundColor(ContextCompat.getColor(this, R.color.gbw_card_background));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        row.setLayoutParams(lp);
        row.setClickable(true);
        row.setOnClickListener(v -> showDetail(card));

        String name = nonEmpty(card.name) ? card.name.trim() : "(unnamed card)";
        TextView nameView = normalText(name, 15, R.color.gbw_text_primary);
        nameView.setTypeface(Typeface.DEFAULT_BOLD);
        row.addView(nameView);

        StringBuilder meta = new StringBuilder();
        meta.append(nonEmpty(card.type) ? card.type.trim() : "unknown type");
        String preview = previewValue(card.value);
        if (nonEmpty(preview)) meta.append(" · ").append(preview);
        TextView metaView = normalText(meta.toString(), 12, R.color.gbw_text_secondary);
        row.addView(metaView);

        if (nonEmpty(card.balance)) {
            row.addView(normalText("Balance: " + card.balance.trim(), 12, R.color.gbw_text_secondary));
        }

        return row;
    }

    // -------------------- Detail --------------------

    private void showDetail(LoyaltyCardEntity card) {
        if (content == null) return;
        showingDetail = true;
        content.removeAllViews();

        TextView back = normalText("< Back", 13, R.color.gbw_accent);
        back.setTypeface(Typeface.DEFAULT_BOLD);
        back.setPadding(0, 0, 0, dp(8));
        back.setClickable(true);
        back.setOnClickListener(v -> reload());
        content.addView(back);

        String name = nonEmpty(card.name) ? card.name.trim() : "(unnamed card)";
        content.addView(titleText(name));

        addField("Type", nonEmpty(card.type) ? card.type.trim() : "unknown");
        addField("Barcode value", nonEmpty(card.value) ? card.value.trim() : "(not provided)", true);
        addField("Expiration", formatExpiration(card.expiration));
        if (nonEmpty(card.balance)) addField("Balance", card.balance.trim());
        if (nonEmpty(card.note)) addField("Note", card.note.trim());
        if (card.color != null) addColorField(card.color);
        if (nonEmpty(card.cardId)) addField("Card id", card.cardId.trim());

        TextView hint = normalText(
                "Barcode images are not rendered in this build. Use the value above at checkout.",
                12,
                R.color.gbw_text_secondary);
        hint.setPadding(0, dp(10), 0, 0);
        content.addView(hint);

        if (nonEmpty(card.rawJson)) {
            addField("Raw payload", card.rawJson.trim(), false);
        }
    }

    private void addField(String label, String value) {
        addField(label, value, false);
    }

    private void addField(String label, String value, boolean monospace) {
        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);
        block.setPadding(0, dp(8), 0, 0);

        TextView labelView = normalText(label, 11, R.color.gbw_text_secondary);
        labelView.setTypeface(Typeface.DEFAULT_BOLD);
        block.addView(labelView);

        TextView valueView = normalText(value, monospace ? 14 : 13, R.color.gbw_text_primary);
        if (monospace) {
            valueView.setTypeface(Typeface.MONOSPACE);
            valueView.setTextIsSelectable(true);
        }
        block.addView(valueView);
        content.addView(block);
    }

    private void addColorField(int argb) {
        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.HORIZONTAL);
        block.setPadding(0, dp(8), 0, 0);

        View swatch = new View(this);
        LinearLayout.LayoutParams swatchLp = new LinearLayout.LayoutParams(dp(16), dp(16));
        swatchLp.rightMargin = dp(8);
        swatch.setLayoutParams(swatchLp);
        // Force opaque for the swatch; some providers store RGB with a zero alpha byte.
        swatch.setBackgroundColor(argb | 0xFF000000);
        block.addView(swatch);

        TextView value = normalText(String.format(Locale.US, "#%06X", argb & 0xFFFFFF), 13, R.color.gbw_text_primary);
        block.addView(value);
        content.addView(block);
    }

    private String formatExpiration(Long seconds) {
        if (seconds == null || seconds <= 0) return "None";
        // Gadgetbridge sends seconds; tolerate a millisecond value from future senders.
        long millis = seconds > 100000000000L ? seconds : seconds * 1000L;
        String formatted = DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.getDefault())
                .format(new Date(millis));
        if (millis < System.currentTimeMillis()) {
            return formatted + " (expired)";
        }
        return formatted;
    }

    private String previewValue(String value) {
        if (!nonEmpty(value)) return "";
        String v = value.trim();
        if (v.length() > 20) return v.substring(0, 17) + "...";
        return v;
    }

    // -------------------- Helpers --------------------

    private TextView titleText(String text) {
        TextView t = normalText(text, 18, R.color.gbw_text_primary);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private TextView subtitleText(String text) {
        TextView t = normalText(text, 12, R.color.gbw_text_secondary);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        t.setLayoutParams(lp);
        return t;
    }

    private TextView normalText(String text, float size, int colorRes) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(size);
        t.setTextColor(ContextCompat.getColor(this, colorRes));
        return t;
    }

    private int dp(float value) {
        return (int) (value * getResources().getDisplayMetrics().density);
    }

    private static boolean nonEmpty(String s) {
        return s != null && !s.trim().isEmpty();
    }
}
