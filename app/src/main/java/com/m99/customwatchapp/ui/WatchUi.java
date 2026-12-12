package com.m99.customwatchapp.ui;

import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Space;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import com.m99.customwatchapp.R;

/** Small watch UI helpers: consistent Night Instrument styling, watch-safe touch targets. */
public final class WatchUi {
    private WatchUi() {}

    public static int dp(Context c, int v) {
        return (int) (v * c.getResources().getDisplayMetrics().density);
    }

    public static Space space(Context c, int hDp) {
        Space s = new Space(c);
        s.setMinimumHeight(dp(c, hDp));
        return s;
    }

    public static LinearLayout root(Context c) {
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(c, 12);
        root.setPadding(pad, dp(c, 10), pad, dp(c, 28));
        root.setBackgroundColor(color(c, R.color.gbw_background));
        return root;
    }

    public static LinearLayout card(Context c) {
        return card(c, 10, 10, 10, 10);
    }

    public static LinearLayout card(Context c, int padL, int padT, int padR, int padB) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(c, padL), dp(c, padT), dp(c, padR), dp(c, padB));
        l.setBackground(ContextCompat.getDrawable(c, R.drawable.gbw_card_bg));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(c, 10);
        l.setLayoutParams(lp);
        return l;
    }

    public static LinearLayout cardAlt(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        int p = dp(c, 10);
        l.setPadding(p, p, p, p);
        l.setBackground(ContextCompat.getDrawable(c, R.drawable.gbw_card_bg_alt));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(c, 8);
        l.setLayoutParams(lp);
        return l;
    }

    public static TextView sectionTitle(Context c, String s) {
        TextView t = new TextView(c);
        t.setText(s.toUpperCase());
        t.setTextSize(12);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setLetterSpacing(0.08f);
        t.setTextColor(color(c, R.color.gbw_accent));
        t.setPadding(dp(c, 2), dp(c, 10), dp(c, 2), dp(c, 6));
        return t;
    }

    public static TextView title(Context c, String s) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(20);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setTextColor(color(c, R.color.gbw_text_primary));
        return t;
    }

    public static TextView body(Context c, String s) { return body(c, s, 14); }

    public static TextView body(Context c, String s, int sizeSp) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(Math.max(12, sizeSp));
        t.setTextColor(color(c, R.color.gbw_text_secondary));
        t.setLineSpacing(dp(c, 2), 1f);
        return t;
    }

    public static TextView label(Context c, String s) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(12);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setLetterSpacing(0.04f);
        t.setTextColor(color(c, R.color.gbw_text_secondary));
        return t;
    }

    public static TextView metricValue(Context c, String s) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(30);
        t.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        t.setTextColor(color(c, R.color.gbw_text_primary));
        t.setGravity(Gravity.CENTER_HORIZONTAL);
        return t;
    }

    public static TextView metricValueSmall(Context c, String s) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(24);
        t.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        t.setTextColor(color(c, R.color.gbw_text_primary));
        t.setGravity(Gravity.CENTER_HORIZONTAL);
        return t;
    }

    public static TextView metricLabel(Context c, String s) {
        TextView t = label(c, s);
        t.setGravity(Gravity.CENTER_HORIZONTAL);
        return t;
    }

    public static TextView metricMeta(Context c, String s) {
        TextView t = body(c, s, 12);
        t.setGravity(Gravity.CENTER_HORIZONTAL);
        t.setTextColor(color(c, R.color.gbw_text_secondary));
        return t;
    }

    public static Button primaryButton(Context c, String s) {
        Button b = baseButton(c, s);
        b.setBackground(ContextCompat.getDrawable(c, R.drawable.gbw_btn_primary));
        b.setTextColor(color(c, R.color.gbw_button_text_on_accent));
        return b;
    }

    public static Button secondaryButton(Context c, String s) {
        Button b = baseButton(c, s);
        b.setBackground(ContextCompat.getDrawable(c, R.drawable.gbw_btn_secondary));
        b.setTextColor(color(c, R.color.gbw_button_text));
        return b;
    }

    public static Button dangerButton(Context c, String s) {
        Button b = baseButton(c, s);
        b.setBackground(ContextCompat.getDrawable(c, R.drawable.gbw_btn_danger));
        b.setTextColor(color(c, R.color.gbw_danger));
        return b;
    }

    public static Button smallButton(Context c, String s) {
        // "Small" in layout only; still watch-safe touch target.
        Button b = secondaryButton(c, s);
        b.setMinHeight(dp(c, 48));
        b.setMinimumHeight(dp(c, 48));
        b.setTextSize(14);
        return b;
    }

    private static Button baseButton(Context c, String s) {
        Button b = new Button(c);
        b.setAllCaps(false);
        b.setText(s);
        b.setTextSize(15);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setMinHeight(dp(c, 48));
        b.setMinimumHeight(dp(c, 48));
        int padH = dp(c, 14);
        int padV = dp(c, 10);
        b.setPadding(padH, padV, padH, padV);
        b.setStateListAnimator(null);
        return b;
    }

    public static LinearLayout.LayoutParams fullWidthLp(Context c, int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(c, topDp);
        return lp;
    }

    public static LinearLayout.LayoutParams fullWidthLp(Context c) {
        return fullWidthLp(c, 8);
    }

    public static void styleMetricCard(LinearLayout card, TextView label, TextView value, TextView meta, String labelText) {
        label.setText(labelText);
        label.setGravity(Gravity.CENTER_HORIZONTAL);
        value.setGravity(Gravity.CENTER_HORIZONTAL);
        meta.setGravity(Gravity.CENTER_HORIZONTAL);
    }

    public static void addDivider(Context c, LinearLayout parent) {
        View v = new View(c);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(c, 1));
        lp.topMargin = dp(c, 8);
        lp.bottomMargin = dp(c, 8);
        v.setLayoutParams(lp);
        v.setBackgroundColor(color(c, R.color.gbw_border));
        parent.addView(v);
    }

    public static int color(Context c, int res) {
        return ContextCompat.getColor(c, res);
    }
}
