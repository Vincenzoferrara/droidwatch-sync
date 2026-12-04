package com.m99.customwatchapp.finddevice;

import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.m99.customwatchapp.R;
import com.m99.customwatchapp.sync.WatchForegroundService;

/** Full-screen overlay shown when phone requests find_device. No fake state. */
public class FindDeviceActivity extends AppCompatActivity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean userDismissed = false;

    private final Runnable pollRunnable = new Runnable() {
        @Override public void run() {
            WatchForegroundService svc = WatchForegroundService.getInstance();
            if (!userDismissed && (svc == null || !svc.isFindDeviceActive())) {
                finish();
                return;
            }
            handler.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        applyWakeFlags();
        setContentView(buildUi());
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(pollRunnable);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(pollRunnable);
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(pollRunnable);
        if (!userDismissed) {
            // Activity dismissed by system/back while still active: treat as user stop.
            WatchForegroundService svc = WatchForegroundService.getInstance();
            if (svc != null && svc.isFindDeviceActive()) {
                svc.stopFindDeviceFromUser();
            }
        }
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        dismissAndStop();
    }

    private void applyWakeFlags() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        } else {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                    | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private LinearLayout buildUi() {
        int pad = dp(20);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setPadding(pad, pad, pad, pad);
        root.setBackgroundColor(ContextCompat.getColor(this, R.color.gbw_background));

        TextView title = new TextView(this);
        title.setText("Find device");
        title.setTextSize(24);
        title.setTypeface(title.getTypeface(), android.graphics.Typeface.BOLD);
        title.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_primary));
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        TextView msg = new TextView(this);
        msg.setText("Your phone is looking for this watch.");
        msg.setTextSize(14);
        msg.setTextColor(ContextCompat.getColor(this, R.color.gbw_text_secondary));
        msg.setGravity(Gravity.CENTER);
        msg.setPadding(0, dp(12), 0, dp(24));
        root.addView(msg);

        Button stopBtn = new Button(this);
        stopBtn.setText("Stop / Found");
        stopBtn.setTextSize(16);
        stopBtn.setMinHeight(dp(56));
        stopBtn.setPadding(dp(20), dp(12), dp(20), dp(12));
        stopBtn.setOnClickListener(v -> dismissAndStop());
        root.addView(stopBtn);

        return root;
    }

    private void dismissAndStop() {
        if (userDismissed) {
            finish();
            return;
        }
        userDismissed = true;
        WatchForegroundService svc = WatchForegroundService.getInstance();
        if (svc != null) {
            svc.stopFindDeviceFromUser();
        }
        finish();
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }
}
