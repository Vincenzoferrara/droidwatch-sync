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
        int padH = (int) (16 * d);
        int padV = (int) (14 * d);
        int padBottom = (int) (28 * d); // extra bottom margin for small/round screens

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(padH, padV, padH, padBottom);
        root.setBackgroundColor(ContextCompat.getColor(this, R.color.gbw_background));

        String app = getIntent().getStringExtra(EXTRA_APP);
        String title = getIntent().getStringExtra(EXTRA_TITLE);
        String body = getIntent().getStringExtra(EXTRA_BODY);
        int gbId = getIntent().getIntExtra(EXTRA_GB_ID, -1);

        // Real user action: opened notification detail on watch -> report OPEN to GB (Bangle protocol).
        if (gbId >= 0 && savedInstanceState == null) {
            WatchForegroundService svc = WatchForegroundService.getInstance();
            if (svc != null) svc.sendBangleNotifyOpen(gbId);
        }

        TextView appView = new TextView(this);
        appView.setTextSize(12);
        appView.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_secondary));
        appView.setText(app != null ? app : "");
        appView.setPadding(0, 0, 0, (int) (2 * d));
        root.addView(appView);

        TextView titleView = new TextView(this);
        titleView.setTextSize(15);
        titleView.setPadding(0, (int) (4 * d), 0, (int) (8 * d));
        titleView.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_primary));
        titleView.setText(title != null ? title : "");
        root.addView(titleView);

        Bitmap pic = NotificationHelper.getLastPicture();
        if (pic != null) {
            ImageView iv = new ImageView(this);
            iv.setAdjustViewBounds(true);
            iv.setMaxHeight((int) (140 * d));
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            iv.setPadding(0, 0, 0, (int) (8 * d));
            iv.setImageBitmap(pic);
            root.addView(iv);
        }

        TextView bodyView = new TextView(this);
        bodyView.setTextSize(14);
        bodyView.setLineSpacing(0f, 1.15f);
        bodyView.setTextIsSelectable(true);
        bodyView.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_primary));
        bodyView.setText(body != null ? body : "");
        root.addView(bodyView);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setBackgroundColor(ContextCompat.getColor(this, R.color.gbw_background));
        scroll.addView(root);
        setContentView(scroll);
    }
}
