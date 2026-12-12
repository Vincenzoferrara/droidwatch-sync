package com.m99.customwatchapp.notifications;

import android.graphics.Bitmap;
import android.os.Bundle;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.m99.customwatchapp.R;
import com.m99.customwatchapp.sync.WatchForegroundService;

/** Scrollable detail view for a notification (opened only when user taps notification). */
public class NotificationDetailActivity extends AppCompatActivity {
    public static final String EXTRA_TITLE = "title";
    public static final String EXTRA_BODY = "body";
    public static final String EXTRA_APP = "app";
    public static final String EXTRA_GB_ID = "gb_notification_id";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        float d = getResources().getDisplayMetrics().density;

        LinearLayout root = com.m99.customwatchapp.ui.WatchUi.root(this);

        String app = getIntent().getStringExtra(EXTRA_APP);
        String title = getIntent().getStringExtra(EXTRA_TITLE);
        String body = getIntent().getStringExtra(EXTRA_BODY);
        int gbId = getIntent().getIntExtra(EXTRA_GB_ID, -1);

        // Real user action: opened notification detail on watch -> report OPEN to GB (Bangle protocol).
        if (gbId >= 0 && savedInstanceState == null) {
            WatchForegroundService svc = WatchForegroundService.getInstance();
            if (svc != null) svc.sendBangleNotifyOpen(gbId);
        }

        root.addView(com.m99.customwatchapp.ui.WatchUi.sectionTitle(this, "Notification"));
        LinearLayout card = com.m99.customwatchapp.ui.WatchUi.card(this);

        TextView appView = com.m99.customwatchapp.ui.WatchUi.label(this, (app != null && !app.trim().isEmpty()) ? app : "Phone");
        appView.setTextColor(com.m99.customwatchapp.ui.WatchUi.color(this, R.color.gbw_accent));
        card.addView(appView);

        TextView titleView = new TextView(this);
        titleView.setTextSize(18);
        titleView.setPadding(0, (int) (6 * d), 0, (int) (10 * d));
        titleView.setTextColor(com.m99.customwatchapp.ui.WatchUi.color(this, R.color.gbw_text_primary));
        titleView.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        titleView.setText(title != null ? title : "");
        card.addView(titleView);

        Bitmap pic = NotificationHelper.getLastPicture();
        if (pic != null) {
            ImageView iv = new ImageView(this);
            iv.setAdjustViewBounds(true);
            iv.setMaxHeight((int) (160 * d));
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            iv.setPadding(0, 0, 0, (int) (10 * d));
            iv.setImageBitmap(pic);
            card.addView(iv);
        }

        TextView bodyView = com.m99.customwatchapp.ui.WatchUi.body(this, body != null ? body : "", 15);
        bodyView.setTextColor(com.m99.customwatchapp.ui.WatchUi.color(this, R.color.gbw_text_primary));
        bodyView.setLineSpacing((int)(2*d), 1.1f);
        bodyView.setTextIsSelectable(true);
        card.addView(bodyView);
        root.addView(card);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setBackgroundColor(com.m99.customwatchapp.ui.WatchUi.color(this, R.color.gbw_background));
        scroll.addView(root);
        setContentView(scroll);
    }
}
