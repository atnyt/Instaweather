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
    private volatile int heartbeatGen = -1;
    private PowerManager.WakeLock wakeLock;
    private long wakeLockAcquiredAt = 0;
    private BroadcastReceiver screenReceiver;

    public static void start(Context ctx) { start(ctx, "server"); }
    // v3.72 panel Always-on automatic bad: emergency/server
    // automatic pothe panel service kokhonoi launch hobe na.
    // Emergency listener coordinator-e, server-down listener
    // health-e chole. Manual/test dormant rollback thake.
    static boolean manualOpen(Context ctx) {
        SharedPreferences pr = prefs(ctx);
        return "manual".equals(pr.getString("alwaysOnReason", ""))
            && pr.getLong("alwaysOnEmergencyUntil", 0)
                > System.currentTimeMillis();
    }
    static boolean testOpen(Context ctx) {
        SharedPreferences pr = prefs(ctx);
        long now = System.currentTimeMillis();
        if (pr.getLong("alwaysOnTestUntil", 0) > now) return true;
        return "test".equals(pr.getString("alwaysOnReason", ""))
            && pr.getLong("alwaysOnEmergencyUntil", 0) > now;
    }
    static boolean manualOrTestOpen(Context ctx) {
        return manualOpen(ctx) || testOpen(ctx);
    }
    // Automatic paths NEVER launch the panel, not even
    // inside a manual/test window (only manual/test
    // themselves launch), and never stop a manual/test
    // service that is already running.
    static void automaticNoLaunch(Context ctx) {
        prefs(ctx).edit()
            .putLong("alwaysOnServerUntil", 0).apply();
        if (!manualOrTestOpen(ctx)) {
            prefs(ctx).edit().putLong("alwaysOnUntil", 0).apply();
            stop(ctx);
        } else syncUntil(ctx);
    }
    public static void start(Context ctx, String reason) {
        if ("emergency".equals(reason))
            EmergencyCoordinator.onSev3(ctx, "", "alwayson-redirect");
        automaticNoLaunch(ctx);
    }

    // Fresh confirmed-down: panel na, listener health dayitto.
    public static void startServerConfirmed(Context ctx) {
        automaticNoLaunch(ctx);
    }

    // alwaysOnUntil stays as the display/back-compat deadline:
    // max of the live separate deadlines, nothing stale.
    static void syncUntil(Context ctx) {
        SharedPreferences pr = prefs(ctx);
        long emerg = pr.getLong("alwaysOnEmergencyUntil", 0);
        long test = pr.getLong("alwaysOnTestUntil", 0);
        long server = ServerWatch.isServerDown(ctx)
            ? pr.getLong("alwaysOnServerUntil", 0) : 0;
        pr.edit().putLong("alwaysOnUntil",
            Math.max(Math.max(emerg, test), server)).apply();
    }

    // Live reason, never a stale stored pref: server only with
    // a fresh flag inside its deadline, else emergency/test.
    static String liveReason(Context ctx) {
        SharedPreferences pr = prefs(ctx);
        long now = System.currentTimeMillis();
        if (ServerWatch.isServerDown(ctx)
                && pr.getLong("alwaysOnServerUntil", 0) > now)
            return "server";
        if (manualOpen(ctx)) return "manual";
        if (testOpen(ctx)) return "test";
        if (pr.getLong("alwaysOnEmergencyUntil", 0) > now)
            return "emergency";
        return "off";
    }

    // Pure migration cap (unit-tested): stale flag gets no
    // deadline; fresh flag capped at confirmation + 60 min.
    static long migrationServerUntilPure(boolean fresh, long downAt,
            long existingUntil, long now) {
        if (!fresh || downAt <= 0) return 0;
        long cap = downAt + WINDOW_MS;
        if (existingUntil <= 0 || existingUntil > cap) return cap;
        return existingUntil;
    }

    // Manual ON/OFF (Settings button, authorised): ON opens a
    // bounded 60-min manual window (emergency deadline slot,
    // reason manual, auto-off at deadline); OFF closes the
    // manual/emergency window and stops the service. A fresh
    // confirmed server-down window is separate and may revive
    // for local alerts; status reason stays truthful.
    public static void startManual(Context ctx) {
        SharedPreferences pr = prefs(ctx);
        pr.edit().putLong("alwaysOnEmergencyUntil",
                System.currentTimeMillis() + WINDOW_MS)
            .putString("alwaysOnReason", "manual").apply();
        syncUntil(ctx);
        launch(ctx);
    }
    public static void stopManual(Context ctx) {
        SharedPreferences pr = prefs(ctx);
        // Manual OFF is absolute: clear the test window
        // too, or revive() relaunched the panel inside a
        // still-open test window after the user turned
        // Always-on OFF.
        pr.edit().putLong("alwaysOnEmergencyUntil", 0)
            .putLong("alwaysOnTestUntil", 0)
            .putString("alwaysOnReason", "off").commit();
        syncUntil(ctx);
        stop(ctx);
    }

    // Background test: artificial emergency window ending at
    // the test end (never shortening a real emergency window),
    // committed to disk, then the same launch path as a real
    // emergency. Server deadline untouched (capped, not renewed).
    public static void startTest(Context ctx, long until) {
        SharedPreferences pr = prefs(ctx);
        // The test rides ONLY in its own deadline slot:
        // it never extends the manual/emergency window
        // (the old max() pushed the panel deadline out
        // to the test end) and never overwrites a manual
        // reason. testOpen() reads the test slot alone.
        if (manualOpen(ctx)) {
            pr.edit().putLong("alwaysOnTestUntil", until)
                .commit();
        } else {
            pr.edit().putString("alwaysOnReason", "test")
                .putLong("alwaysOnTestUntil", until).commit();
        }
        ensureDeadline(ctx);
        syncUntil(ctx);
        launch(ctx);
    }

    // Revival only (alarm chain / net return / boot / task
    // removed): restart the service WITHOUT renewing the
    // emergency window or changing the reason. Renewing here
    // would make the bounded 60-min emergency window endless,
    // because the 3-minute alarm chain revives forever.
    public static void revive(Context ctx) {
        // v3.72: automatic revival panel na. Shudhu manual/test
        // window khola thakle dormant rollback service jagbe.
        // Listener self-heal prottek wake-e try hoy, jate hut
        // kore bondho kahini na shunte hoy.
        try { EmergencyCoordinator.maybeRebind(ctx); }
        catch (Exception ignored) {}
        // v5.01-A: a killed manual/test service revives via
        // boot/net/alarm while its window is still valid
        // (without renewing it). Automatic revival with no
        // manual/test window stays blocked and stops.
        if (manualOrTestOpen(ctx)) {
            if (!isReallyOn(ctx)) launch(ctx);
        } else stop(ctx);
    }

    // Pure deadline decision for tests (v3.61).
    static boolean windowOpen(boolean serverDown, long emergencyUntil,
            long deadline, long now) {
        return deadline > now && (serverDown || emergencyUntil > now);
    }
    static long deadlineOf(Context ctx) {
        ensureDeadline(ctx);
        return prefs(ctx).getLong("alwaysOnUntil", 0);
    }
    // Migration (v3.62): a pre-v3.62 window has no separate
    // server deadline. A stale serverDown flag gets NO fresh
    // 60 min (the 18:50 false-positive bug): it is cleared and
    // only a still-open emergency window survives. A fresh
    // flag is capped at serverDownAt + 60 min.
    static void ensureDeadline(Context ctx) {
        SharedPreferences pr = prefs(ctx);
        // v3.72 automatic panel bad: server window migrate/
        // revive hobe na, listener-i dayitto.
        if (!manualOrTestOpen(ctx)) {
            if (pr.getLong("alwaysOnServerUntil", 0) != 0
                    || pr.getLong("alwaysOnUntil", 0) != 0)
                pr.edit().putLong("alwaysOnServerUntil", 0)
                    .putLong("alwaysOnUntil", 0).apply();
            return;
        }
        boolean fresh = ServerWatch.isServerDown(ctx);
        if (fresh && pr.getLong("alwaysOnServerUntil", 0) <= 0) {
            long serverUntil = migrationServerUntilPure(true,
                pr.getLong("serverDownAt", 0),
                pr.getLong("alwaysOnUntil", 0),
                System.currentTimeMillis());
            pr.edit().putLong("alwaysOnServerUntil", serverUntil).apply();
        }
        syncUntil(ctx);
    }

    // Should Always-on be running right now? Emergency window
    // open, or fresh server-down inside its own deadline.
    static boolean shouldBeOn(Context ctx) {
        // v3.72 shudhu manual/test panel window.
        return manualOrTestOpen(ctx);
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
    private synchronized void startHeartbeatThread() {
        // A live heartbeat from an older generation exits on its
        // own (gen mismatch); returning here left the new loop
        // with no heartbeat at all. Restart on generation change.
        if (heartbeatThread != null && heartbeatThread.isAlive()
                && heartbeatGen == generation) return;
        if (heartbeatThread != null) heartbeatThread.interrupt();
        final Context app = getApplicationContext();
        final int gen = generation;
        heartbeatGen = gen;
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
            .putLong("alwaysOnUntil", 0)
            .putLong("alwaysOnServerUntil", 0).apply();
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
                .putLong("alwaysOnUntil", 0)
                .putLong("alwaysOnServerUntil", 0).apply();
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
                    // v3.62: healthy clears serverDown always,
                    // even inside emergency (reason goes live
                    // emergency/test); service breaks only when
                    // emergency is also over. Unknown decides
                    // nothing; TTL expires a stale flag.
                    if (ServerWatch.healthState(app, "always-on")
                            == ServerWatch.HEALTHY) {
                        try { Thread.sleep(5000); }
                        catch (InterruptedException e) { break; }
                        if (ServerWatch.healthState(app, "always-on")
                                == ServerWatch.HEALTHY
                                && System.currentTimeMillis() >= prefs(app)
                                    .getLong("alwaysOnEmergencyUntil", 0)
                                && !testOpen(app))
                            break; // server back + window over: off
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
                        if (ServerWatch.isServerDown(app))
                            PendingAlerts.flushLocal(app,
                                System.currentTimeMillis(),
                                PendingAlerts.interactive(app));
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
                        .putLong("alwaysOnUntil", 0)
                        .putLong("alwaysOnServerUntil", 0).apply();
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
