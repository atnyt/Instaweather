package com.asif.abohawa;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.IBinder;
import android.os.BatteryManager;

// Always-on (v3.39), limited use only: normally OFF, no panel
// notification, no battery cost. Started automatically when the
// watchdog push (type=server_down) arrives or the app itself sees
// the server down on open; stopped automatically when the server
// is healthy again (server_ok push, or two healthy health checks
// in a row here). While on, local weather checks run every
// 3 minutes with the same rules/data as the server, so alerts
// keep coming even though the server is down. A false alarm
// therefore turns itself off within a few minutes.
// Hidden-inside-app (Asif, 22 Dec): the FGS notification uses a
// new IMPORTANCE_MIN silent channel (no sound/vibration/badge,
// lock-screen secret), priority min, visibility secret, deferred
// behaviour and ongoing=false, so it sits at the very bottom of
// the shade and can be swiped away while the service keeps
// running; the real status lives inside the app (Safe page).
// Limits: Android does not allow a foreground service with no
// notification at all; IMPORTANCE_MIN still shows below the fold
// in the shade and stock Android may add its own "app running in
// background" note. HarmonyOS container behaviour must be proven
// on Asif's phone. Battery rises while on; force-stopped app
// cannot be started by push.
public class AlwaysOnService extends Service {
    static final String CHANNEL = "alwayson_hidden";
    static final int NOTIF_ID = 777;
    static final long LOOP_MS = 3 * 60 * 1000L;
    static final long MAX_MS = 48 * 3600 * 1000L;
    private volatile boolean running = false;
    private Thread thread;

    public static void start(Context ctx) { start(ctx, "server"); }
    public static void start(Context ctx, String reason) {
        SharedPreferences pr = prefs(ctx);
        // Emergency renews a bounded 60-min window; server reason wins.
        long until = "emergency".equals(reason)
            ? System.currentTimeMillis() + 60*60*1000L
            : pr.getLong("alwaysOnEmergencyUntil", 0);
        String keep = pr.getBoolean("serverDown", false) ? "server" : reason;
        pr.edit().putString("alwaysOnReason", keep)
            .putLong("alwaysOnEmergencyUntil", until).apply();
        try {
            Intent i = new Intent(ctx, AlwaysOnService.class);
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i);
            else ctx.startService(i);
        } catch (Exception e) {
            prefs(ctx).edit().putString("alwaysOnErr",
                e.getClass().getSimpleName()).apply();
        }
    }

    public static void stop(Context ctx) {
        try { ctx.stopService(new Intent(ctx, AlwaysOnService.class)); }
        catch (Exception ignored) {}
        prefs(ctx).edit().putBoolean("alwaysOn", false).apply();
    }

    // Battery/load: no wakelock held between checks; low battery
    // (<20%, not charging) stretches the loop 3 -> 5 minutes.
    static long loopMs(Context ctx) {
        try {
            BatteryManager bm = (BatteryManager) ctx.getSystemService(
                Context.BATTERY_SERVICE);
            int lvl = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
            boolean charging = bm.isCharging();
            if (lvl >= 0 && lvl < 20 && !charging) return 5*60*1000L;
        } catch (Exception ignored) {}
        return LOOP_MS;
    }
    static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(WeatherEngine.PREFS, Context.MODE_PRIVATE);
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        ensureChannel(this);
        PendingIntent open = PendingIntent.getActivity(this, 0,
            new Intent(this, MainActivity.class),
            PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
            ? new Notification.Builder(this, CHANNEL)
            : new Notification.Builder(this);
        if (Build.VERSION.SDK_INT >= 31)
            b.setForegroundServiceBehavior(
                Notification.FOREGROUND_SERVICE_DEFERRED);
        Notification n = b
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("Instaweather Always-on")
            .setContentText("Local alerts are on")
            .setContentIntent(open)
            .setOngoing(false)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setPriority(Notification.PRIORITY_MIN)
            .setVisibility(Notification.VISIBILITY_SECRET)
            .setCategory(Notification.CATEGORY_SERVICE)
.build();
        try { startForeground(NOTIF_ID, n); }
        catch (Exception e) { stopSelf(); return START_NOT_STICKY; }
        prefs(this).edit().putBoolean("alwaysOn", true)
            .putLong("alwaysOnSince", System.currentTimeMillis())
            .remove("alwaysOnErr").apply();
        Scheduler.schedule(this); // local check chain on
        if (!running) {
            running = true;
            final Context app = getApplicationContext();
            thread = new Thread(new Runnable() { public void run() {
                int healthy = 0;
                long started = System.currentTimeMillis();
                while (running) {
                    try { WeatherEngine.check(app, true); }
                    catch (Exception ignored) {}
                    boolean emerg = System.currentTimeMillis()
                        < prefs(app).getLong("alwaysOnEmergencyUntil", 0);
                    if (ServerWatch.serverHealthy(app) && !emerg) {
                        healthy++;
                        if (healthy >= 2) break; // back + emergency over: off
                    } else healthy = 0;
                    if (System.currentTimeMillis() - started > MAX_MS) break;
                    try { Thread.sleep(loopMs(app)); }
                    catch (InterruptedException e) { break; }
                }
                running = false;
                prefs(app).edit().putBoolean("alwaysOn", false).apply();
                stopSelf();
            }});
            thread.start();
        }
        return START_STICKY;
    }

    @Override public void onDestroy() {
        running = false;
        if (thread != null) thread.interrupt();
        prefs(this).edit().putBoolean("alwaysOn", false).apply();
        super.onDestroy();
    }

    static void ensureChannel(Context ctx) {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager)
                ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                // Old visible channel from the first v3.39 build:
                // remove it so only the hidden one remains. A new
                // channel id is required because Android will not
                // let an app lower an existing channel's importance
                // after the user/system has seen it.
                try { nm.deleteNotificationChannel("alwayson"); }
                catch (Exception ignored) {}
                if (nm.getNotificationChannel(CHANNEL) == null) {
                    NotificationChannel ch = new NotificationChannel(CHANNEL,
                        "Always-on", NotificationManager.IMPORTANCE_MIN);
                    ch.setDescription("Silent, inside the app only");
                    ch.setShowBadge(false);
                    ch.setSound(null, null);
                    ch.enableVibration(false);
                    ch.enableLights(false);
                    ch.setLockscreenVisibility(
                        Notification.VISIBILITY_SECRET);
                    nm.createNotificationChannel(ch);
                }
            }
        }
    }
}
