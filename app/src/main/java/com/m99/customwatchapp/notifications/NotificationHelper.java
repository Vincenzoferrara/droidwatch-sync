package com.m99.customwatchapp.notifications;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Build;
import android.util.Base64;
import android.util.Log;

import androidx.core.app.NotificationCompat;

import com.m99.customwatchapp.R;

import org.json.JSONObject;

import java.util.concurrent.atomic.AtomicInteger;

/** Shows notifications received from Gadgetbridge on the watch. */
public class NotificationHelper {
    private static final String TAG = "GBW/Notif";
    private static final String CHANNEL_ID = "gbw_phone_notifications";
    private static final AtomicInteger NOTIF_ID = new AtomicInteger(2000);

    // Simple in-memory cache for detail view (avoids huge Intent extras)
    private static volatile String lastTitle;
    private static volatile String lastBody;
    private static volatile String lastAppName;
    private static volatile Bitmap lastPicture;

    public static void init(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "Phone notifications",
                    NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription("Notifications forwarded from phone via Gadgetbridge");
            NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    public static void showFromPayload(Context context, JSONObject payload) {
        if (payload == null) return;
        try {
            int id = payload.optInt("id", NOTIF_ID.incrementAndGet());
            String title = payload.optString("title", "");
            String body = payload.optString("body", "");
            String sender = payload.optString("sender", "");
            String appId = payload.optString("app_id", "");
            String appName = payload.optString("app_name", appId);
            String iconB64 = payload.optString("icon_b64", null);
            String pictureB64 = payload.optString("picture_b64", null);

            String displayTitle = (title == null || title.isEmpty()) ? appName : title;
            String displayBody = body == null ? "" : body;
            if (sender != null && !sender.isEmpty() && !displayBody.startsWith(sender)) {
                // keep body as-is; sender is already in title sometimes
            }

            Bitmap appIcon = decodeBase64Bitmap(iconB64);
            Bitmap picture = decodeBase64Bitmap(pictureB64);

            lastTitle = displayTitle;
            lastBody = displayBody;
            lastAppName = appName;
            lastPicture = picture;

            Intent detailIntent = new Intent(context, NotificationDetailActivity.class);
            detailIntent.putExtra(NotificationDetailActivity.EXTRA_TITLE, displayTitle);
            detailIntent.putExtra(NotificationDetailActivity.EXTRA_BODY, displayBody);
            detailIntent.putExtra(NotificationDetailActivity.EXTRA_APP, appName);
            detailIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent pi = PendingIntent.getActivity(context, id, detailIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));

            Intent dismissIntent = new Intent(context, NotificationDismissReceiver.class);
            dismissIntent.setAction(NotificationDismissReceiver.ACTION);
            dismissIntent.putExtra(NotificationDismissReceiver.EXTRA_GB_ID, id);
            PendingIntent deletePi = PendingIntent.getBroadcast(context, id, dismissIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));

            NotificationCompat.Builder b = new NotificationCompat.Builder(context, CHANNEL_ID)
                    .setContentTitle(displayTitle)
                    .setContentText(displayBody)
                    .setWhen(payload.optLong("ts", System.currentTimeMillis()))
                    .setShowWhen(true)
                    .setAutoCancel(true)
                    .setOnlyAlertOnce(false)
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                    .setContentIntent(pi)
                    .setDeleteIntent(deletePi)
                    .setStyle(new NotificationCompat.BigTextStyle().bigText(displayBody).setBigContentTitle(displayTitle));

            // App icon (WhatsApp/etc.) as notification small icon.
            if (appIcon != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                b.setSmallIcon(androidx.core.graphics.drawable.IconCompat.createWithBitmap(appIcon));
            } else {
                b.setSmallIcon(R.drawable.ic_notif);
            }
            // Compact notification like WhatsApp: app icon small (left), sender/profile photo large (right).
            // Do not use BigPictureStyle here: attachments would render as a huge image.
            if (picture != null) {
                b.setLargeIcon(picture);
            }

            Notification n = b.build();
            NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.notify(id, n);
                Log.i(TAG, "Notification shown id=" + id + " app=" + appName + " title=" + displayTitle);
            }
        } catch (Exception e) {
            Log.e(TAG, "showFromPayload failed", e);
        }
    }

    public static Bitmap getLastPicture() { return lastPicture; }

    private static Bitmap decodeBase64Bitmap(String b64) {
        if (b64 == null || b64.isEmpty()) return null;
        try {
            byte[] bytes = Base64.decode(b64, Base64.DEFAULT);
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
        } catch (Exception e) {
            Log.w(TAG, "decodeBase64Bitmap failed: " + e.getMessage());
            return null;
        }
    }
}
