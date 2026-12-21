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
    private volatile int generation = 0;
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
            // FGS start refused (background-start limit / container):
            // local alerts must not die with it. Arm the alarm chain
            // + net-return job, which also retry Always-on (see
            // AlarmReceiver / NetJobService revival).
            prefs(ctx).edit().putString("alwaysOnErr",
                e.getClass().getSimpleName()).apply();
            try { Scheduler.schedule(ctx); } catch (Exception ignored) {}
            try { NetJobService.schedule(ctx); } catch (Exception ignored) {}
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
        catch (Exception e) {
            prefs(this).edit().putBoolean("alwaysOn", false)
                .putString("alwaysOnErr", e.getClass().getSimpleName()).apply();
            stopSelf(startId); return START_NOT_STICKY;
        }
        prefs(this).edit().putBoolean("alwaysOn", true)
            .putLong("alwaysOnSince", System.currentTimeMillis())
            .remove("alwaysOnErr").apply();
        Scheduler.schedule(this); // local check chain on
        try { NetJobService.schedule(this); } catch (Exception ignored) {}
        // Restart the loop if it died (Error / system kill left
        // running=true with a dead thread = zombie service).
        if (!running || thread == null || !thread.isAlive()) {
            running = true;
            final int gen = ++generation;
            final int sid = startId;
            final Context app = getApplicationContext();
            thread = new Thread(new Runnable() { public void run() {
                long started = System.currentTimeMillis();
                while (running && gen == generation) {
                    boolean emerg = System.currentTimeMillis()
                        < prefs(app).getLong("alwaysOnEmergencyUntil", 0);
                    // False alarm / stale server_down push: if the
                    // server is in fact healthy (twice, 5s apart)
                    // and no emergency window is running, turn off
                    // in seconds instead of after two 3-min loops.
                    if (!emerg && ServerWatch.serverHealthy(app)) {
                        try { Thread.sleep(5000); }
                        catch (InterruptedException e) { break; }
                        emerg = System.currentTimeMillis()
                            < prefs(app).getLong("alwaysOnEmergencyUntil", 0);
                        if (!emerg && ServerWatch.serverHealthy(app))
                            break; // server back + emergency over: off
                    }
                    try { WeatherEngine.check(app, true); }
                    catch (Throwable ignored) {} // Error must not zombify
                    // No hard 48h stop while the server is still
                    // down: that would silently end local alerts in
                    // a long outage. MAX_MS only ends an emergency-
                    // only run whose window somehow never expired.
                    if (System.currentTimeMillis() - started > MAX_MS
                            && !prefs(app).getBoolean("serverDown", false)
                            && System.currentTimeMillis()
                                >= prefs(app).getLong("alwaysOnEmergencyUntil", 0))
                        break;
                    try { Thread.sleep(loopMs(app)); }
                    catch (InterruptedException e) { break; }
                }
                // Only the current generation may clear state/stop:
                // a stale thread must not kill a newer service.
                if (gen == generation) {
                    running = false;
                    prefs(app).edit().putBoolean("alwaysOn", false).apply();
                    stopSelf(sid);
                }
            }});
            thread.start();
        }
        return START_STICKY;
    }

    @Override public void onDestroy() {
        generation++; // invalidate any loop thread still in check()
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
