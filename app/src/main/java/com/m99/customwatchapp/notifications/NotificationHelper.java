package com.m99.customwatchapp.notifications;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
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
            detailIntent.putExtra(NotificationDetailActivity.EXTRA_GB_ID, id);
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

            // Prefer real source app icon when provided; fallback to picture/avatar, then generic.
            Bitmap smallBitmap = appIcon != null ? appIcon : picture;
            if (smallBitmap != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                b.setSmallIcon(androidx.core.graphics.drawable.IconCompat.createWithBitmap(smallBitmap));
            } else {
                b.setSmallIcon(R.drawable.ic_notif);
            }

            // Large icon: messaging/person avatar or media preview when provided; app logo fallback.
            Bitmap largeIcon = picture != null ? picture : (appIcon != null ? appIcon : buildSourceBadge(appName));
            if (largeIcon != null) {
                b.setLargeIcon(largeIcon);
            }
            if (appName != null && !appName.isEmpty()) {
                b.setSubText(appName);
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
        if (b64 == null) return null;
        String s = b64.trim();
        if (s.isEmpty() || "null".equalsIgnoreCase(s)) return null;
        try {
            // Tolerate data URLs and whitespace/newlines from GB payloads.
            int comma = s.indexOf(',');
            if (s.startsWith("data:") && comma >= 0) {
                s = s.substring(comma + 1);
            }
            s = s.replaceAll("\\s+", "");
            // URL-safe base64 is occasionally used.
            byte[] bytes;
            try {
                bytes = Base64.decode(s, Base64.DEFAULT);
            } catch (IllegalArgumentException e) {
                bytes = Base64.decode(s, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
            }
            if (bytes == null || bytes.length == 0) return null;
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
            int sample = 1;
            int maxDim = Math.max(bounds.outWidth, bounds.outHeight);
            while (maxDim / sample > 512) sample *= 2;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
            opts.inSampleSize = Math.max(1, sample);
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
        } catch (Exception e) {
            Log.w(TAG, "decodeBase64Bitmap failed: " + e.getMessage());
            return null;
        }
    }

    /** Fallback source icon so we don't show the watch app logo for phone notifications. */
    private static Bitmap buildSourceBadge(String appName) {
        try {
            String label = (appName == null ? "" : appName.trim());
            String letter = label.isEmpty() ? "?" : label.substring(0, 1).toUpperCase();
            int size = 96;
            Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(bmp);
            Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
            bg.setColor(colorForName(label));
            c.drawCircle(size / 2f, size / 2f, size / 2f, bg);
            Paint fg = new Paint(Paint.ANTI_ALIAS_FLAG);
            fg.setColor(Color.WHITE);
            fg.setTextSize(44f);
            fg.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
            fg.setTextAlign(Paint.Align.CENTER);
            Paint.FontMetrics fm = fg.getFontMetrics();
            float y = (size / 2f) - ((fm.ascent + fm.descent) / 2f);
            c.drawText(letter, size / 2f, y, fg);
            return bmp;
        } catch (Exception e) {
            return null;
        }
    }

    private static int colorForName(String name) {
        String n = name == null ? "" : name.toLowerCase();
        if (n.contains("whatsapp")) return Color.parseColor("#25D366");
        if (n.contains("telegram")) return Color.parseColor("#2AABEE");
        if (n.contains("gmail") || n.contains("mail")) return Color.parseColor("#D93025");
        if (n.contains("sms") || n.contains("messag")) return Color.parseColor("#1A73E8");
        if (n.contains("phone") || n.contains("call")) return Color.parseColor("#34A853");
        if (n.contains("calendar")) return Color.parseColor("#4285F4");
        int hash = n.hashCode();
        int[] palette = {0xFF546E7A, 0xFF6D4C41, 0xFF00897B, 0xFF5E35B1, 0xFF039BE5, 0xFF43A047, 0xFFFB8C00};
        return palette[Math.abs(hash % palette.length)];
    }
}
