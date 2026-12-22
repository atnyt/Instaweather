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
import android.os.PowerManager;
import android.content.pm.ServiceInfo;
import android.content.BroadcastReceiver;
import android.content.IntentFilter;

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
// FGS type is specialUse (not dataSync): no 6-hour dataSync cap
// for a long server outage, subtype declared in the manifest.
// stopWithTask=false + onTaskRemoved revival alarm: swiping the
// app from recents must not silently end local alerts while the
// server is down / emergency window runs. A heartbeat timestamp
// (alwaysOnHeartbeatAt, each loop + loop start) is the truth
// Safe/Self-test show: ON only when fresh (<7 min), else
// starting/stale - a stale alwaysOn flag never claims ON.
// Limits: Android does not allow a foreground service with no
// notification at all; IMPORTANCE_MIN still shows below the fold
// in the shade and stock Android may add its own "app running in
// background" note. HarmonyOS container behaviour must be proven
// on Asif's phone. Battery rises while on; force-stopped app
// cannot be started by push.
public class AlwaysOnService extends Service {
    static final String CHANNEL = "alwayson_panel";
    static final int NOTIF_ID = 777;
    static final long LOOP_MS = 3 * 60 * 1000L;
    static final long MAX_MS = 48 * 3600 * 1000L;
    static final long WINDOW_MS = 60 * 60 * 1000L; // hard deadline per start
    static final long HEARTBEAT_FRESH_MS = 90 * 1000L;
    static final long HEARTBEAT_MS = 20 * 1000L;
    static final long WAKELOCK_MS = 10 * 60 * 1000L;
    private volatile boolean running = false;
    private volatile int generation = 0;
    private Thread thread;
    private Thread bgBeatThread;
    private Thread heartbeatThread;
    private PowerManager.WakeLock wakeLock;
    private long wakeLockAcquiredAt = 0;
    private BroadcastReceiver screenReceiver;

    public static void start(Context ctx) { start(ctx, "server"); }
    public static void start(Context ctx, String reason) {
        SharedPreferences pr = prefs(ctx);
        long now = System.currentTimeMillis();
        // Emergency renews a bounded 60-min window; server reason wins.
        long until = "emergency".equals(reason)
            ? now + WINDOW_MS
            : pr.getLong("alwaysOnEmergencyUntil", 0);
        String keep = pr.getBoolean("serverDown", false) ? "server" : reason;
        // v3.61 hard deadline: emergency = its window; confirmed
        // server-down = 60 min from this fresh confirmation. An
        // already-open later deadline is never shortened.
        long deadline = Math.max(pr.getLong("alwaysOnUntil", 0),
            Math.max(until, now + WINDOW_MS));
        if ("emergency".equals(reason) && !pr.getBoolean("serverDown", false))
            deadline = Math.max(until,
                Math.min(pr.getLong("alwaysOnUntil", 0), until));
        pr.edit().putString("alwaysOnReason", keep)
            .putLong("alwaysOnEmergencyUntil", until)
            .putLong("alwaysOnUntil", deadline).apply();
        launch(ctx);
    }

    // Background test: artificial emergency window ending at
    // the test end (never shortening a real emergency window),
    // committed to disk, then the same launch path as a real
    // emergency. Reason stays "server" if the server is down.
    public static void startTest(Context ctx, long until) {
        SharedPreferences pr = prefs(ctx);
        long keep = Math.max(until,
            pr.getLong("alwaysOnEmergencyUntil", 0));
        String reason = pr.getBoolean("serverDown", false)
            ? "server" : "test";
        // v3.61: test deadline = test end, unless a real
        // emergency/server window already runs longer.
        long deadline = Math.max(keep,
            pr.getBoolean("serverDown", false)
                ? pr.getLong("alwaysOnUntil", 0) : 0);
        pr.edit().putString("alwaysOnReason", reason)
            .putLong("alwaysOnEmergencyUntil", keep)
            .putLong("alwaysOnUntil", deadline).commit();
        launch(ctx);
    }

    // Revival only (alarm chain / net return / boot / task
    // removed): restart the service WITHOUT renewing the
    // emergency window or changing the reason. Renewing here
    // would make the bounded 60-min emergency window endless,
    // because the 3-minute alarm chain revives forever.
    public static void revive(Context ctx) {
        // v3.61: no revival beyond the deadline. Past it, clear
        // the flag and stop any zombie service instead.
        if (!shouldBeOn(ctx)) { stop(ctx); return; }
        launch(ctx);
    }

    // Pure deadline decision for tests (v3.61).
    static boolean windowOpen(boolean serverDown, long emergencyUntil,
            long deadline, long now) {
        return deadline > now && (serverDown || emergencyUntil > now);
    }
    static long deadlineOf(Context ctx) {
        return prefs(ctx).getLong("alwaysOnUntil", 0);
    }
    // Legacy migration: a window opened before v3.61 has no
    // deadline. Give it one (emergency end, or 60 min for a
    // known server-down) instead of killing it on update - but
    // a stale emergency/test window already past gets none.
    static void ensureDeadline(Context ctx) {
        SharedPreferences pr = prefs(ctx);
        if (pr.getLong("alwaysOnUntil", 0) > 0) return;
        long now = System.currentTimeMillis();
        long emerg = pr.getLong("alwaysOnEmergencyUntil", 0);
        long deadline = 0;
        if (emerg > now) deadline = emerg;
        else if (pr.getBoolean("serverDown", false)
                && pr.getBoolean("alwaysOn", false))
            deadline = now + WINDOW_MS;
        if (deadline > 0)
            pr.edit().putLong("alwaysOnUntil", deadline).apply();
    }

    // Should Always-on be running right now? Only inside its
    // hard deadline AND (known server down or emergency/test
    // window still open). Past the deadline: never.
    static boolean shouldBeOn(Context ctx) {
        ensureDeadline(ctx);
        SharedPreferences pr = prefs(ctx);
        return windowOpen(pr.getBoolean("serverDown", false),
            pr.getLong("alwaysOnEmergencyUntil", 0),
            pr.getLong("alwaysOnUntil", 0),
            System.currentTimeMillis());
    }

    // Truth for Safe/Self-test: really ON only when the service
    // flag is set AND the loop heartbeat is fresh (<7 min: loop
    // is 3 min, 5 min on low battery). Pure helper for tests.
    static boolean heartbeatFresh(long heartbeatAt, long now) {
        return heartbeatAt > 0 && now >= heartbeatAt
            && now - heartbeatAt < HEARTBEAT_FRESH_MS;
    }
    static boolean isReallyOn(Context ctx) {
        SharedPreferences pr = prefs(ctx);
        return shouldBeOn(ctx)
            && pr.getBoolean("alwaysOn", false)
            && heartbeatFresh(pr.getLong("alwaysOnHeartbeatAt", 0),
                System.currentTimeMillis());
    }
    static void beat(Context ctx) {
        try {
            SharedPreferences pr = prefs(ctx);
            pr.edit().putLong("alwaysOnHeartbeatAt",
                System.currentTimeMillis())
                .putLong("alwaysOnHeartbeatCount",
                    pr.getLong("alwaysOnHeartbeatCount", 0) + 1)
                .apply();
            ApiTest.onBeat(ctx);
        } catch (Exception ignored) {}
    }
    // Continuous partial wake lock while Always-on runs: a
    // foreground service alone does not keep the CPU awake
    // with the screen off, and the old code released the lock
    // across the 3-minute sleep. Held (renewed by the 20s
    // heartbeat thread) only while the bounded emergency/test
    // window or a known server outage keeps Always-on on;
    // released on destroy/loop end. Battery cost is the price.
    private synchronized void holdWakeLock() {
        if (!running) return;
        try {
            if (wakeLock == null) {
                PowerManager pm = (PowerManager) getSystemService(
                    Context.POWER_SERVICE);
                if (pm == null) return;
                wakeLock = pm.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "abohawa:alwayson-continuous");
                wakeLock.setReferenceCounted(false);
            }
            long now = System.currentTimeMillis();
            // Renew before the 10-minute timeout expires: a held
            // lock silently lapsing at timeout would leave a gap
            // the heartbeat thread cannot see from isHeld() alone
            // after the fact. Reacquire at 8 minutes.
            if (wakeLock.isHeld() && wakeLockAcquiredAt > 0
                    && now - wakeLockAcquiredAt > 8 * 60 * 1000L) {
                try { wakeLock.release(); } catch (Exception ignored) {}
            }
            if (!wakeLock.isHeld()) {
                wakeLock.acquire(WAKELOCK_MS);
                wakeLockAcquiredAt = now;
            }
            prefs(this).edit().putBoolean("alwaysOnWakeLockHeld",
                wakeLock.isHeld())
                .putLong("alwaysOnWakeLockAt", now).apply();
        } catch (Exception ignored) {}
    }
    private synchronized void releaseWakeLock() {
        try { if (wakeLock != null && wakeLock.isHeld()) wakeLock.release(); }
        catch (Exception ignored) {}
        wakeLockAcquiredAt = 0;
        try { prefs(this).edit().putBoolean("alwaysOnWakeLockHeld", false)
            .putLong("alwaysOnWakeLockAt", System.currentTimeMillis()).apply(); }
        catch (Exception ignored) {}
    }
    private void startHeartbeatThread() {
        if (heartbeatThread != null && heartbeatThread.isAlive()) return;
        final Context app = getApplicationContext();
        final int gen = generation;
        heartbeatThread = new Thread(new Runnable() { public void run() {
            while (running && gen == generation) {
                // v3.61 auto-off at deadline even if the loop
                // thread is stuck/dead: heartbeat must not keep
                // a past-window service (and wake lock) alive.
                if (!shouldBeOn(app)) {
                    running = false;
                    releaseWakeLock();
                    prefs(app).edit().putBoolean("alwaysOn", false).apply();
                    stopSelf();
                    break;
                }
                holdWakeLock();
                beat(app);
                try { Thread.sleep(HEARTBEAT_MS); }
                catch (InterruptedException e) { break; }
            }
        }});
        heartbeatThread.start();
    }

    private static void launch(Context ctx) {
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
        prefs(ctx).edit().putBoolean("alwaysOn", false)
            .putLong("alwaysOnUntil", 0).apply();
    }

    // Battery/load: continuous wake lock held while on (see
    // holdWakeLock); low battery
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
                Notification.FOREGROUND_SERVICE_IMMEDIATE);
        Notification n = b
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("Instaweather Always-on")
            .setContentText("Local alerts are on")
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setPriority(Notification.PRIORITY_LOW)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_SERVICE)
.build();
        try {
            // specialUse type must be named at runtime on
            // Android 14+ (target 34); older systems take the
            // manifest declaration via the 2-arg call.
            if (Build.VERSION.SDK_INT >= 34)
                startForeground(NOTIF_ID, n,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            else startForeground(NOTIF_ID, n);
        } catch (Exception e) {
            // One plain retry before giving up (container ROMs
            // may reject the typed call): the hidden MIN channel
            // notification is the same either way.
            try { startForeground(NOTIF_ID, n); }
            catch (Exception e2) {
            prefs(this).edit().putBoolean("alwaysOn", false)
                .putString("alwaysOnErr", e2.getClass().getSimpleName()).apply();
            stopSelf(startId); return START_NOT_STICKY;
            }
        }
        // v3.61: started past the deadline (stale revival,
        // START_STICKY restart after window, task-removed alarm
        // firing late) = stop at once, never run. startForeground
        // above already satisfied the FGS contract.
        if (!shouldBeOn(this)) {
            running = false;
            releaseWakeLock();
            prefs(this).edit().putBoolean("alwaysOn", false)
                .putLong("alwaysOnUntil", 0).apply();
            try { stopForeground(true); } catch (Exception ignored) {}
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        prefs(this).edit().putBoolean("alwaysOn", true)
            .putLong("alwaysOnSince", System.currentTimeMillis())
            .remove("alwaysOnErr").apply();
        PendingAlerts.ensureRegistered(this);
        Scheduler.schedule(this); // local check chain on
        try { NetJobService.schedule(this); } catch (Exception ignored) {}
        startBgTestObservers();
        // Restart the loop if it died (Error / system kill left
        // running=true with a dead thread = zombie service).
        if (!running || thread == null || !thread.isAlive()) {
            running = true;
            holdWakeLock();
            beat(this); // loop (re)start heartbeat; loop beats too
            final int gen = ++generation;
            final int sid = startId;
            final Context app = getApplicationContext();
            thread = new Thread(new Runnable() { public void run() {
                long started = System.currentTimeMillis();
                while (running && gen == generation) {
                    // v3.61 hard deadline first, whatever the
                    // reason/health: window over = off.
                    if (!shouldBeOn(app)) break;
                    beat(app);
                    // Iteration wakelock (the continuous lock
                    // above already covers the sleep too).
                    PowerManager.WakeLock wl = null;
                    try {
                        PowerManager pm = (PowerManager) app
                            .getSystemService(Context.POWER_SERVICE);
                        if (pm != null) {
                            wl = pm.newWakeLock(
                                PowerManager.PARTIAL_WAKE_LOCK,
                                "abohawa:alwayson");
                            wl.setReferenceCounted(false);
                            wl.acquire(120000);
                        }
                    } catch (Exception ignored) { wl = null; }
                    try {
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
                    // No duplicate fetch: a successful check in
                    // the last 2 min (alarm chain / the sev-3
                    // alert that started this window) already
                    // has fresh data; next loop checks again.
                    long lastOk = prefs(app).getLong("lastCheck", 0);
                    boolean didCheck = false;
                    if (System.currentTimeMillis() - lastOk > 2*60*1000L) {
                        didCheck = true;
                        try { WeatherEngine.check(app, true); }
                        catch (Throwable ignored) {} // Error must not zombify
                    }
                    // v3.56: Always-on loop wake = pending flush.
                    // Local queue always; server fetch only when
                    // server not known down (no timeout delay).
                    try {
                        if (prefs(app).getBoolean("serverDown", false))
                            PendingAlerts.flushLocal(app,
                                System.currentTimeMillis());
                        else PendingAlerts.flush(app, "always-on wake");
                    } catch (Exception ignored) {}
                    BgTest.recordLoop(app, didCheck); BgTest.recoverIfExpired(app);
                    beat(app);
                    } finally {
                        try { if (wl != null && wl.isHeld()) wl.release(); }
                        catch (Exception ignored) {}
                    }
                    // v3.61: sleep never crosses the hard
                    // deadline; wake at it and break above. The
                    // old until>started condition let a thread
                    // restarted after the window run forever.
                    long remain = deadlineOf(app)
                        - System.currentTimeMillis();
                    if (remain <= 0) break;
                    long sleepMs = Math.min(loopMs(app), remain);
                    try { Thread.sleep(sleepMs); }
                    catch (InterruptedException e) { break; }
                }
                // Only the current generation may clear state/stop:
                // a stale thread must not kill a newer service.
                if (gen == generation) {
                    running = false;
                    releaseWakeLock();
                    prefs(app).edit().putBoolean("alwaysOn", false)
                        .putLong("alwaysOnUntil", 0).apply();
                    try { stopForeground(true); } catch (Exception ignored) {}
                    stopSelf(sid);
                }
            }});
            thread.start();
            startHeartbeatThread();
        }
        if (running) { holdWakeLock(); startHeartbeatThread(); }
        return START_STICKY;
    }

    // Recents swipe: stopWithTask=false keeps the service, but
    // HarmonyOS/container hosts may still kill it. If Always-on
    // should be running, arm an immediate revival alarm (exact
    // when allowed) plus the normal 3-min chain; heartbeat prefs
    // stay truthful (no fake beat: if the loop died, Safe shows
    // starting/stale until revival beats again).
    @Override public void onTaskRemoved(Intent rootIntent) {
        try {
            prefs(this).edit().putLong("alwaysOnTaskRemovedAt",
                System.currentTimeMillis()).commit();
            BgTest.recordTaskRemoved(this);
            // During a Background test the immediate revival is
            // deliberately NOT armed: the first 60s are pure
            // survival evidence, then the pre-scheduled watchdog
            // alarms revive on a stale heartbeat. Production
            // (no test) keeps the immediate revival below.
            if (shouldBeOn(this) && !BgTest.survivalPhase(this)) {
                Scheduler.scheduleRevival(this);
                Scheduler.schedule(this);
                try { NetJobService.schedule(this); }
                catch (Exception ignored) {}
            }
        } catch (Exception ignored) {}
        super.onTaskRemoved(rootIntent);
    }

    // Background-test observers: screen-off event receiver +
    // 10-second heartbeat log thread. Observation only: no
    // wakelock is held for heartbeats and the production
    // 3-minute check loop is unchanged, so the test does not
    // make the service stronger than a real emergency run.
    private void startBgTestObservers() {
        if (!BgTest.activeOrJustEnded(this)) return;
        if (screenReceiver == null) {
            screenReceiver = new BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent i) {
                    if (Intent.ACTION_SCREEN_OFF.equals(i.getAction()))
                        BgTest.recordScreenOff(c);
                    BgTest.beat(c);
                }
            };
            try {
                IntentFilter f = new IntentFilter();
                f.addAction(Intent.ACTION_SCREEN_OFF);
                f.addAction(Intent.ACTION_SCREEN_ON);
                registerReceiver(screenReceiver, f);
            } catch (Exception ignored) { screenReceiver = null; }
        }
        if (bgBeatThread == null || !bgBeatThread.isAlive()) {
            final Context app = getApplicationContext();
            bgBeatThread = new Thread(new Runnable() { public void run() {
                while (BgTest.activeOrJustEnded(app)) {
                    BgTest.beat(app);
                    try { Thread.sleep(BgTest.BEAT_MS); }
                    catch (InterruptedException e) { break; }
                }
            }});
            bgBeatThread.start();
        }
    }

    @Override public void onDestroy() {
        if (screenReceiver != null) {
            try { unregisterReceiver(screenReceiver); }
            catch (Exception ignored) {}
            screenReceiver = null;
        }
        if (bgBeatThread != null) bgBeatThread.interrupt();
        if (heartbeatThread != null) heartbeatThread.interrupt();
        releaseWakeLock();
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
                try { nm.deleteNotificationChannel("alwayson"); nm.deleteNotificationChannel("alwayson_hidden"); }
                catch (Exception ignored) {}
                if (nm.getNotificationChannel(CHANNEL) == null) {
                    NotificationChannel ch = new NotificationChannel(CHANNEL,
                        "Always-on", NotificationManager.IMPORTANCE_LOW);
                    ch.setDescription("Visible panel note while local alerts run");
                    ch.setShowBadge(false);
                    ch.setSound(null, null);
                    ch.enableVibration(false);
                    ch.enableLights(false);
                    ch.setLockscreenVisibility(
                        Notification.VISIBILITY_PUBLIC);
                    nm.createNotificationChannel(ch);
                }
            }
        }
    }
}
