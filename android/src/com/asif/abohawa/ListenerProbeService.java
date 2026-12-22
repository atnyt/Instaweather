package com.asif.abohawa;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

// Listener probe test (v3.57, Asif's authorised probe):
// does a NotificationListenerService keep the process alive
// in the HarmonyOS container after remove + lock, so the
// screen-on receiver fires at unlock and pending flushes?
// PRIVACY-SAFE BY DESIGN: other apps' notifications are
// never read, stored or logged. onNotificationPosted only
// checks the package name and returns immediately unless it
// is Instaweather itself; even then only the time is kept,
// never title/body/extras. The listener exists only as a
// process anchor + screen-on ear for the probe.
public class ListenerProbeService extends NotificationListenerService {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private BroadcastReceiver screenReceiver;
    private boolean beating = false;

    static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(WeatherEngine.PREFS,
            Context.MODE_PRIVATE);
    }

    // Grant check: is this component in the system's enabled
    // notification listeners list?
    static boolean isGranted(Context ctx) {
        try {
            String flat = Settings.Secure.getString(
                ctx.getContentResolver(),
                "enabled_notification_listeners");
            if (flat == null) return false;
            ComponentName me = new ComponentName(ctx,
                ListenerProbeService.class);
            for (String part : flat.split(":")) {
                ComponentName cn =
                    ComponentName.unflattenFromString(part);
                if (me.equals(cn)) return true;
            }
        } catch (Exception ignored) {}
        return false;
    }

    @Override public void onListenerConnected() {
        super.onListenerConnected();
        final Context app = getApplicationContext();
        prefs(app).edit()
            .putLong("listenerConnectedAt",
                System.currentTimeMillis())
            .putBoolean("listenerConnected", true).apply();
        // Screen-on ear inside the listener process anchor.
        try {
            if (screenReceiver == null) {
                screenReceiver = new BroadcastReceiver() {
                    @Override public void onReceive(Context c,
                            Intent i) {
                        String a = i.getAction();
                        if (Intent.ACTION_SCREEN_ON.equals(a)
                                || Intent.ACTION_USER_PRESENT
                                    .equals(a)) {
                            prefs(app).edit().putLong(
                                "listenerScreenOnAt",
                                System.currentTimeMillis())
                                .putString("listenerScreenOnAction",
                                    a).apply();
                            // Pending flush at screen-on, no
                            // stale gate (same path as v3.56).
                            PendingAlerts.onScreenOn(app, a);
                        }
                    }
                };
                IntentFilter f = new IntentFilter();
                f.addAction(Intent.ACTION_SCREEN_ON);
                f.addAction(Intent.ACTION_USER_PRESENT);
                registerReceiver(screenReceiver, f);
            }
        } catch (Exception ignored) {}
        try { PendingAlerts.ensureRegistered(app); }
        catch (Exception ignored) {}
        startHeartbeat(app);
    }

    @Override public void onListenerDisconnected() {
        super.onListenerDisconnected();
        beating = false;
        try {
            prefs(getApplicationContext()).edit()
                .putLong("listenerDisconnectedAt",
                    System.currentTimeMillis())
                .putBoolean("listenerConnected", false).apply();
        } catch (Exception ignored) {}
    }

    // Heartbeat every 20s while connected: proof the listener
    // process stayed alive through remove + lock (gap = death).
    private void startHeartbeat(final Context app) {
        if (beating) return;
        beating = true;
        handler.post(new Runnable() { public void run() {
            if (!beating) return;
            try {
                SharedPreferences pr = prefs(app);
                long now = System.currentTimeMillis();
                long last = pr.getLong("listenerHeartbeatAt", 0);
                long gap = last > 0 ? now - last : 0;
                long maxGap = pr.getLong("listenerMaxGapMs", 0);
                pr.edit().putLong("listenerHeartbeatAt", now)
                    .putLong("listenerHeartbeatCount",
                        pr.getLong("listenerHeartbeatCount", 0) + 1)
                    .putLong("listenerMaxGapMs",
                        Math.max(maxGap, gap)).apply();
            } catch (Exception ignored) {}
            handler.postDelayed(this, 20 * 1000L);
        }});
    }

    @Override public void onNotificationPosted(
            StatusBarNotification sbn) {
        // Privacy: package name only. Other apps: return at
        // once, nothing read, nothing stored. Own app: time
        // only, never content.
        try {
            if (sbn == null) return;
            if (!getPackageName().equals(sbn.getPackageName()))
                return;
            SharedPreferences pr = prefs(getApplicationContext());
            pr.edit().putLong("listenerOwnNotifAt",
                    System.currentTimeMillis())
                .putLong("listenerOwnNotifCount",
                    pr.getLong("listenerOwnNotifCount", 0) + 1)
                .apply();
        } catch (Exception ignored) {}
    }

    @Override public void onNotificationRemoved(
            StatusBarNotification sbn) {
        // Nothing read or stored, for any app.
    }

    static String statusText(Context ctx) {
        SharedPreferences pr = prefs(ctx);
        java.text.SimpleDateFormat tf =
            new java.text.SimpleDateFormat("HH:mm:ss",
                java.util.Locale.US);
        StringBuilder sb = new StringBuilder();
        sb.append("Listener access: ")
          .append(isGranted(ctx) ? "GRANTED" : "NOT granted");
        sb.append("\nListener connected: ")
          .append(pr.getBoolean("listenerConnected", false)
              ? "yes" : "no");
        long hb = pr.getLong("listenerHeartbeatAt", 0);
        if (hb > 0) sb.append("\nHeartbeat: ")
            .append((System.currentTimeMillis() - hb) / 1000)
            .append("s ago, count ")
            .append(pr.getLong("listenerHeartbeatCount", 0))
            .append(", max gap ")
            .append(pr.getLong("listenerMaxGapMs", 0) / 1000)
            .append("s");
        else sb.append("\nHeartbeat: none yet");
        long so = pr.getLong("listenerScreenOnAt", 0);
        sb.append("\nLast screen-on heard by listener: ")
          .append(so > 0 ? tf.format(new java.util.Date(so))
                         : "never");
        long own = pr.getLong("listenerOwnNotifAt", 0);
        sb.append("\nOwn notifications seen: ")
          .append(pr.getLong("listenerOwnNotifCount", 0));
        if (own > 0) sb.append(" (last ")
            .append(tf.format(new java.util.Date(own)))
            .append(")");
        sb.append("\nPrivacy: other apps' notifications are "
            + "never read or stored. Only Instaweather's own "
            + "notification time is kept.");
        return sb.toString();
    }
}
