package com.asif.abohawa;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.os.Build;

// Server push test (v3.35): direct FCM registration through the
// Google services already on the phone (microG/container), with no
// extra library and no extra app. The token is stored only in this
// phone's private prefs; Asif copies it from Settings -> Safe into
// the Cloudflare DEVICE_TOKEN secret himself. Never send it to
// chat/GitHub. Sender ID is the Firebase project number (config,
// not a secret). No API key is needed or included.
public class PushReceiver extends BroadcastReceiver {
    public static final String SENDER_ID = "177175403292";
    public static final String CHANNEL = "alerts";

    public static void ensureChannel(Context ctx) {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager)
                ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL) == null) {
                NotificationChannel ch = new NotificationChannel(CHANNEL,
                    "Server alerts", NotificationManager.IMPORTANCE_HIGH);
                ch.setDescription("Sound + popup alerts from the Instaweather server");
                ch.setSound(RingtoneManager.getDefaultUri(
                        RingtoneManager.TYPE_NOTIFICATION),
                    new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build());
                ch.enableVibration(true);
                ch.setVibrationPattern(new long[]{0, 250, 120, 250});
                ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
                nm.createNotificationChannel(ch);
            }
        }
    }

    // Ask Google services on the phone for a push token.
    // Result arrives in onReceive (REGISTRATION).
    public static void register(Context ctx) {
        try {
            ensureChannel(ctx);
            Intent intent = new Intent("com.google.android.c2dm.intent.REGISTER");
            intent.setPackage("com.google.android.gms");
            PendingIntent app = PendingIntent.getBroadcast(ctx, 0,
                new Intent().setPackage(ctx.getPackageName()),
                PendingIntent.FLAG_IMMUTABLE);
            intent.putExtra("app", app);
            // Full legacy registration extras (microG/GMS): v3.34
            // sent only "sender" and got SERVICE_NOT_AVAILABLE.
            // scope/subscription/subtype must all carry the sender
            // ID, exactly as the Firebase/GCM client libraries do.
            intent.putExtra("scope", "GCM");
            intent.putExtra("sender", SENDER_ID);
            intent.putExtra("subscription", SENDER_ID);
            intent.putExtra("subtype", SENDER_ID);
            intent.putExtra("X-subscription", SENDER_ID);
            intent.putExtra("X-subtype", SENDER_ID);
            ctx.startService(intent);
            prefs(ctx).edit().putLong("fcmRegisterAt",
                System.currentTimeMillis()).apply();
        } catch (Exception e) {
            prefs(ctx).edit().putString("fcmError",
                "no Google services: " + e.getClass().getSimpleName()).apply();
        }
    }

    static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(WeatherEngine.PREFS, Context.MODE_PRIVATE);
    }

    @Override public void onReceive(Context ctx, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if ("com.google.android.c2dm.intent.REGISTRATION".equals(action)) {
            String token = intent.getStringExtra("registration_id");
            String error = intent.getStringExtra("error");
            SharedPreferences.Editor ed = prefs(ctx).edit();
            if (token != null && token.length() > 0) {
                ed.putString("fcmToken", token).remove("fcmError")
                  .putLong("fcmTokenAt", System.currentTimeMillis());
            } else {
                ed.putString("fcmError", error != null ? error : "no token");
                int tries = prefs(ctx).getInt("fcmTries", 0) + 1;
                ed.putInt("fcmTries", tries);
                ed.apply();
                if ("SERVICE_NOT_AVAILABLE".equals(error) && tries < 4) {
                    final Context app = ctx.getApplicationContext();
                    final long wait = tries == 1 ? 5000 : tries == 2 ? 15000 : 45000;
                    new Thread(new Runnable() { public void run() {
                        try { Thread.sleep(wait); } catch (Exception ignored) {}
                        register(app);
                    }}).start();
                }
                return;
            }
            ed.remove("fcmTries");
            ed.apply();
            return;
        }
        if ("com.google.android.c2dm.intent.RECEIVE".equals(action)) {
            String title = first(intent, "gcm.notification.title", "title");
            String body = first(intent, "gcm.notification.body", "body");
            if (title == null) title = "Instaweather";
            if (body == null) body = "";
            prefs(ctx).edit().putLong("fcmLastPushAt",
                System.currentTimeMillis()).apply();
            // Reuse the proven alert path (sound + popup, channel
            // health check). Worker also sets channel_id "alerts"
            // for system-displayed notifications when app is killed.
            WeatherEngine.notifyAlert(ctx, title, body,
                (int) (System.currentTimeMillis() % 100000));
        }
    }

    static String first(Intent intent, String a, String b) {
        String v = intent.getStringExtra(a);
        if (v == null || v.length() == 0) v = intent.getStringExtra(b);
        return v;
    }
}
