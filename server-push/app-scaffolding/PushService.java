package com.asif.abohawa;

// SCAFFOLDING — not compiled yet. Needs firebase-messaging AAR + google-services values.
// When config arrives: move into android/src/com/asif/abohawa/, add manifest service,
// extend build.sh to dex the Firebase AARs, then publish as normal update.

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.os.Build;
import androidx.core.app.NotificationCompat;
import com.google.firebase.messaging.FirebaseMessagingService;
import com.google.firebase.messaging.RemoteMessage;

public class PushService extends FirebaseMessagingService {
    public static final String CHANNEL = "alerts"; // must match Worker channel_id

    @Override public void onNewToken(String token) {
        // Store locally; The owner copies it from Settings -> Safe into Cloudflare DEVICE_TOKEN secret.
        // Never send token to chat/GitHub.
        getSharedPreferences("push", MODE_PRIVATE).edit().putString("fcmToken", token).apply();
    }

    @Override public void onMessageReceived(RemoteMessage msg) {
        String title = msg.getNotification() != null ? msg.getNotification().getTitle() : "Instaweather";
        String body = msg.getNotification() != null ? msg.getNotification().getBody() : "";
        showAlert(this, title, body);
    }

    public static void showAlert(Context ctx, String title, String body) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "Weather alerts",
                    NotificationManager.IMPORTANCE_HIGH);
            ch.setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                    new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).build());
            ch.enableVibration(true);
            nm.createNotificationChannel(ch);
        }
        Intent open = new Intent(ctx, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(ctx, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        NotificationCompat.Builder b = new NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_alert) // replace with app icon
                .setContentTitle(title).setContentText(body)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setDefaults(NotificationCompat.DEFAULT_ALL)
                .setContentIntent(pi).setAutoCancel(true);
        nm.notify((int) (System.currentTimeMillis() % 100000), b.build());
    }
}
